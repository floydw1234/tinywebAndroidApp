package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import win.tinyweb.wire.Identity
import java.io.File

/**
 * shim-familystore-fatal-visible: a present-but-unreadable on-disk family
 * store is fatal — it never decodes to an empty/partial substitute, and
 * the app gate blocks instead of falling back to an in-memory store.
 */
class FamilyStoreFatalTest {

    private fun source(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("$fileName not found from ${File("").absolutePath}")
    }

    private fun slice(text: String, startMarker: String, endMarker: String): String {
        val start = text.indexOf(startMarker)
        assertTrue("start marker not found: $startMarker", start >= 0)
        val end = text.indexOf(endMarker, start)
        assertTrue("end marker not found after $startMarker: $endMarker", end > start)
        return text.substring(start, end)
    }

    private fun family(): Family = Family(
        Identity.generate("Amy").copy(enrolled = true, nodeBaseUrl = "https://box-a.test/api"),
        null,
    )

    private fun expectFatal(line: String) {
        try {
            FamilyLineCodec.decode(line)
            fail("malformed line must fail the open, got a family back: ${line.take(60)}")
        } catch (e: FamilyStoreOpenException) {
            assertEquals(FamilyStoreOpenException.BLOCKING_MESSAGE, e.message)
        }
    }

    @Test
    fun validLineStillRoundTrips() {
        val fam = family()
        val decoded = FamilyLineCodec.decode(FamilyLineCodec.encode(fam))
        assertEquals(fam.id, decoded.id)
        assertEquals("https://box-a.test/api", decoded.identity.nodeBaseUrl)
    }

    @Test
    fun shortLineFailsOpenInsteadOfBeingDropped() {
        expectFatal("only|three|fields")
        expectFatal("")
    }

    @Test
    fun badHexKeyFailsOpen() {
        val fields = FamilyLineCodec.encode(family()).split("|").toMutableList()
        fields[0] = "zz-not-hex"
        expectFatal(fields.joinToString("|"))
        fields[0] = FamilyLineCodec.encode(family()).split("|")[0]
        fields[1] = "abc" // odd-length hex
        expectFatal(fields.joinToString("|"))
    }

    @Test
    fun badBase64OwnTextFailsOpen() {
        val fields = FamilyLineCodec.encode(family()).split("|").toMutableList()
        fields[10] = "note=!!!not-base64!!!"
        expectFatal(fields.joinToString("|"))
    }

    @Test
    fun malformedMissedCallEntryFailsOpen() {
        val fields = FamilyLineCodec.encode(family()).split("|").toMutableList()
        fields[22] = "no-equals-sign"
        expectFatal(fields.joinToString("|"))
        try {
            MissedCallNotesCodec.decode("aa".repeat(32) + "=deadbeef:notanumber:1")
            fail("malformed missed-call entry must throw")
        } catch (e: FamilyStoreOpenException) {
            assertEquals(FamilyStoreOpenException.BLOCKING_MESSAGE, e.message)
        }
    }

    @Test
    fun absentTrailingFieldsStillLoadWithDefaults() {
        // Tolerance is only for trailing fields an older build never wrote.
        val fam = family()
        val fields = FamilyLineCodec.encode(fam).split("|")
        val decoded = FamilyLineCodec.decode(fields.dropLast(1).joinToString("|"))
        assertEquals(fam.id, decoded.id)
        assertEquals(null, decoded.householdName)
        val oldest = FamilyLineCodec.decode(fields.take(10).joinToString("|"))
        assertEquals(LocationModes.OFF, oldest.locationMode)
    }

    @Test
    fun storeDecryptNeverSwallowsToAbsentOrEmpty() {
        val store = source("FamilyStore.kt")
        assertFalse("decrypt failure must not return null", store.contains("catch (e: Exception) { null }"))
        assertFalse("no family line may be silently dropped", store.contains("mapNotNull"))
        assertTrue(store.contains("throw FamilyStoreOpenException"))
        assertTrue(store.contains("only partly saved"))

        val identityStore = source("IdentityStore.kt")
        assertFalse("legacy load must not swallow failures to null", identityStore.contains("} catch (e: Exception) {\n            null\n        }"))
        assertTrue(identityStore.contains("throw FamilyStoreOpenException"))

        val missed = source("MissedCallNotesCodec.kt")
        assertFalse("malformed missed-call entries must not be skipped", missed.contains("return@forEach"))
    }

    @Test
    fun appBlocksOnFatalAndNeverPersistsOverUnreadableStore() {
        val vm = modelSources()
        assertTrue(vm.contains("storeFatalMessage"))
        assertTrue(vm.contains("enterStoreFatal"))
        assertTrue(vm.contains("retryStoreOpen"))
        val phone = source("PhoneModel.kt")
        assertFalse("persist merge must not fall back to an empty stored list", phone.contains("store.loadAll() } catch (e: Exception) { emptyList() }"))
        assertTrue(phone.contains("catch (e: FamilyStoreOpenException) { storeBecameFatal(e); return }"))
        assertTrue(vm.contains("if (phone.storeIsFatal) throw FamilyStoreOpenException()"))

        val main = screenSources()
        assertTrue(main.contains("storeFatalMessage"))
        assertTrue(main.contains("StoreFatalScreen"))
        assertTrue(main.contains("vm.retryStoreOpen()"))
        assertTrue(main.contains("vm.resetAll()"))
    }

    @Test
    fun tombstoneOpensStoreBeforePublishing() {
        // Blocker A: publishTombstone must open the store first (the onFix
        // load-first pattern in the same owner) and refuse on the fatal,
        // so no tombstone goes to the wire on an unreadable store.
        val body = slice(source("LocationSharing.kt"), "fun publishTombstone", "private fun publish(")
        val load = body.indexOf("store.loadAll()")
        val publishCall = body.indexOf("publish(family,")
        val save = body.indexOf("store.enqueueSave(")
        assertTrue("tombstone must open the store", load >= 0)
        assertTrue("tombstone must still publish when the store opens", publishCall >= 0)
        assertTrue("store must open before any publish", load < publishCall)
        assertTrue("tombstone state is saved only after a successful publish", save > publishCall)
        assertFalse("tombstone must not go out before the store-open check", body.contains("the tombstone went out"))
        val fatalCatch = body.indexOf("catch (e: FamilyStoreOpenException)")
        assertTrue("fatal catch must guard the publish", fatalCatch in load until publishCall)
    }

    @Test
    fun enterStoreFatalGatesBothPollersAndUnregistersWhileListener() {
        // Blocker B: the one foreground gate owns both pollers. Stopping
        // only pollJob leaves callPollJob ticking on the gated client().
        val vm = modelSources()
        val phone = source("PhoneModel.kt")
        val gate = slice(vm, "private fun stopEngines()", "private var retiredRecord") +
            slice(phone, "fun storeBecameFatal", "fun updateFamily") +
            slice(source("JoiningController.kt"), "internal fun stop()", "\n") +
            slice(source("LettingInController.kt"), "fun closeParentInvite()", "private fun startInvitePolling()")
        assertTrue("gate must reach both", gate.contains("joining.stop()") && gate.contains("lettingIn.closeParentInvite()"))
        assertTrue("gate must retire every family", gate.contains("stopping.forEach { it.retire() }"))
        assertTrue("gate must stop the pending-enrollment poller", gate.contains("stopJoinerPresence(); stopPolling()"))
        assertTrue("gate must stop the call poller", gate.contains("stopCallPolling()"))
        assertTrue("gate must unregister the while-using location listener", gate.contains("unregisterWhileListener()"))
        // The helpers the gate delegates to are the poller/listener owners.
        assertTrue(slice(vm, "private fun stopPolling()", "fun abandonJoin()").contains("pollJob?.cancel()"))
        assertTrue(slice(vm, "fun stopCallPolling()", "fun handleCallWake").contains("callPollJob?.cancel()"))
        assertTrue(slice(phone, "private fun unregisterWhileListener()", "@Suppress(\"MissingPermission\")").contains("removeUpdates(whileListener)"))
    }

    @Test
    fun pollLoopsRouteFatalToGateInsteadOfSwallowingIt() {
        // Neither poll loop may catch FamilyStoreOpenException in its
        // generic retry catch: the fatal goes to enterStoreFatal (the one
        // gate) and the loop stops instead of ticking forever.
        val vm = modelSources()

        val pending = slice(vm, "private fun startPolling()", "private fun stopPolling()")
        val pendingFatal = pending.indexOf("catch (e: FamilyStoreOpenException)")
        val pendingGeneric = pending.indexOf("catch (e: Exception)")
        assertTrue("pending poll must catch the fatal specifically", pendingFatal >= 0)
        assertTrue("fatal catch must precede the generic retry catch", pendingFatal < pendingGeneric)
        assertTrue("pending poll must route the fatal to the gate", pending.contains("host.storeBecameFatal(e); break"))

        val call = slice(vm, "fun startCallPolling()", "fun stopCallPolling()")
        // The loop's outer fatal catch must precede its outer generic
        // retry catch (inner tick catches are unrelated to the gated
        // client() call and keep their own best-effort handling).
        val outerFatal = call.indexOf("catch (e: FamilyStoreOpenException) { host.storeBecameFatal(e); break }")
        val outerGeneric = call.indexOf("catch (e: Exception) { /* next tick retries; calls are best-effort while open */ }")
        assertTrue("call poll must catch the fatal specifically and route it to the gate", outerFatal >= 0)
        assertTrue("outer fatal catch must precede the outer generic retry catch", outerGeneric > outerFatal)
        assertTrue(
            "nested group-notes refresh inside the call poll must rethrow the fatal to the loop's fatal catch",
            call.contains("refreshGroupCallNotesSuspending() } catch (e: FamilyStoreOpenException) { throw e }"),
        )
    }

    // ---- Note 2 (review follow-up): present-but-malformed line fields fail ----

    private fun mutated(index: Int, value: String): String {
        val fields = FamilyLineCodec.encode(family()).split("|").toMutableList()
        fields[index] = value
        return fields.joinToString("|")
    }

    @Test
    fun garbageLongFieldsFailOpenInsteadOfDefaultingToZero() {
        // locationStamp (15), locLastPublishedAt (18), watchStamp (19),
        // parentInviteCreatedAt (21): encode always writes a number, so a
        // present non-numeric or empty field is corruption, not absence.
        for (index in listOf(15, 18, 19, 21)) {
            expectFatal(mutated(index, "not-a-number"))
            expectFatal(mutated(index, "12x"))
            expectFatal(mutated(index, ""))
        }
    }

    @Test
    fun garbageLatLonFailOpenButEmptyStillMeansNull() {
        for (index in listOf(16, 17)) {
            expectFatal(mutated(index, "north"))
            expectFatal(mutated(index, "NaN"))
            expectFatal(mutated(index, "Infinity"))
            // Empty is how encode writes null: still tolerated.
            val decoded = FamilyLineCodec.decode(mutated(index, ""))
            assertEquals(null, if (index == 16) decoded.locLastLat else decoded.locLastLon)
        }
    }

    @Test
    fun garbageBooleanFieldsFailOpenInsteadOfDefaulting() {
        // enrolled (6), locationPrecise (14), hasJoinedLobbyOnce (24) are
        // written as exactly "0"/"1"; anything else present is malformed.
        for (index in listOf(6, 14, 24)) {
            expectFatal(mutated(index, "yes"))
            expectFatal(mutated(index, "2"))
            expectFatal(mutated(index, ""))
        }
    }

    @Test
    fun malformedLastEnteredEntriesFailOpenInsteadOfBeingSkipped() {
        expectFatal(mutated(9, "no-equals-sign"))
        expectFatal(mutated(9, "a=b=c"))
        expectFatal(mutated(9, "=123"))
        expectFatal(mutated(9, "a="))
        expectFatal(mutated(9, "a=soon"))
        expectFatal(mutated(9, "a=1,,b=2"))
        expectFatal(mutated(9, "a=1,"))
    }

    @Test
    fun malformedOwnTextEntriesFailOpenInsteadOfBeingSkipped() {
        expectFatal(mutated(10, "no-equals-sign"))
        expectFatal(mutated(10, "=aGVsbG8="))
        expectFatal(mutated(10, "a=aGVsbG8=,"))
        expectFatal(mutated(10, ",a=aGVsbG8="))
    }

    @Test
    fun garbageMissedCallVideoFlagFailsOpen() {
        val member = "aa".repeat(32)
        expectFatal(mutated(22, "$member=$member:1700000000:yes"))
        expectFatal(mutated(22, "$member=$member:1700000000:2"))
        try {
            MissedCallNotesCodec.decode("$member=$member:1700000000:")
            fail("empty missed-call video flag must throw")
        } catch (e: FamilyStoreOpenException) {
            assertEquals(FamilyStoreOpenException.BLOCKING_MESSAGE, e.message)
        }
    }

    @Test
    fun richValidFamilyStillRoundTripsEveryStrictField() {
        val member = "bb".repeat(32)
        val rich = family().copy(
            lastEntered = mutableMapOf("__init__" to 1700000000L, member to 1700000100L),
            ownTexts = mutableMapOf(member to "hello there", "cc".repeat(32) to ""),
            locationStamp = 42L, locLastLat = 51.5074, locLastLon = -0.1278,
            locLastPublishedAt = 1700000200L, watchStamp = 7L,
            parentInviteId = "invite-1", parentInviteCreatedAt = 1700000300L,
            locationPrecise = false, hasJoinedLobbyOnce = true,
        )
        rich.missedCalls[member] = MissedCallNote(member, 1700000400L, true)
        val decoded = FamilyLineCodec.decode(FamilyLineCodec.encode(rich))
        assertEquals(rich.id, decoded.id)
        assertEquals(1700000000L, decoded.lastEntered["__init__"])
        assertEquals(1700000100L, decoded.lastEntered[member])
        assertEquals("hello there", decoded.ownTexts[member])
        assertEquals("", decoded.ownTexts["cc".repeat(32)])
        assertEquals(42L, decoded.locationStamp)
        assertEquals(51.5074, decoded.locLastLat)
        assertEquals(-0.1278, decoded.locLastLon)
        assertEquals(1700000200L, decoded.locLastPublishedAt)
        assertEquals(7L, decoded.watchStamp)
        assertEquals(1700000300L, decoded.parentInviteCreatedAt)
        assertFalse(decoded.locationPrecise)
        assertTrue(decoded.hasJoinedLobbyOnce)
        assertEquals(1700000400L, decoded.missedCalls[member]?.atSeconds)
        assertTrue(decoded.missedCalls[member]?.isVideo == true)
    }

    @Test
    fun absentTrailingFieldsStillLoadWithDefaultsAfterStrictness() {
        // Absence (index beyond the line) is the only tolerant case: a line
        // truncated after locationPrecise (14) loads every later strict
        // field with its default.
        val fields = FamilyLineCodec.encode(family()).split("|")
        val decoded = FamilyLineCodec.decode(fields.take(15).joinToString("|"))
        assertEquals(0L, decoded.locationStamp)
        assertEquals(null, decoded.locLastLat)
        assertEquals(null, decoded.locLastLon)
        assertEquals(0L, decoded.locLastPublishedAt)
        assertEquals(0L, decoded.watchStamp)
        assertEquals(0L, decoded.parentInviteCreatedAt)
        assertTrue(decoded.missedCalls.isEmpty())
        assertFalse(decoded.hasJoinedLobbyOnce)
    }

    // ---- Note 1 (review follow-up): the one gate stops every loop ----

    @Test
    fun enterStoreFatalStopsEveryBackgroundLoopThroughItsOwner() {
        val vm = modelSources()
        val phone = source("PhoneModel.kt")
        val gate = slice(vm, "private fun stopEngines()", "private var retiredRecord") +
            slice(phone, "fun storeBecameFatal", "fun updateFamily") +
            slice(source("JoiningController.kt"), "internal fun stop()", "\n") +
            slice(source("LettingInController.kt"), "fun closeParentInvite()", "private fun startInvitePolling()")
        assertTrue("gate must reach both", gate.contains("joining.stop()") && gate.contains("lettingIn.closeParentInvite()"))
        assertTrue("gate must retire every family", gate.contains("stopping.forEach { it.retire() }"))
        assertTrue("gate must stop the pending-enrollment poller", gate.contains("stopJoinerPresence(); stopPolling()"))
        assertTrue("gate must stop the call poller", gate.contains("stopCallPolling()"))
        assertTrue("gate must stop the TV poll job", gate.contains("stopTvPolling()"))
        assertTrue("gate must stop the game poll job", gate.contains("games.stopPolling()"))
        assertTrue("gate must stop the parent-invite poll job", gate.contains("invitePollJob?.cancel()"))
        assertTrue("gate must cancel the TV auto-off timer", gate.contains("cancelTvAutoOff()"))
        assertTrue("gate must stop joiner BLE advertising", gate.contains("stopJoinerPresence()"))
        assertTrue("gate must stop parent BLE scanning", gate.contains("stopParentPresence()"))
        assertTrue("gate must unregister the while-using location listener", gate.contains("unregisterWhileListener()"))
        assertTrue("gate must stop the Always location service", gate.contains("stopService"))
        // The helpers the gate delegates to are the job/timer owners.
        assertTrue(slice(vm, "fun stopTvPolling()", "fun loadTv()").contains("tvPollJob?.cancel()"))
        assertTrue(slice(source("GamesController.kt"), "fun stopPolling()", "fun refresh()").contains("pollJob?.cancel()"))
        assertTrue(slice(vm, "fun cancelTvAutoOff()", "private fun reconcileTvAutoOff").contains("tvAutoOffJob?.cancel()"))
    }

    @Test
    fun tvGameAndInvitePollLoopsRouteFatalToGateInsteadOfSwallowingIt() {
        val vm = modelSources()

        val tv = slice(vm, "fun startTvPolling()", "fun stopTvPolling()")
        val tvFatal = tv.indexOf("catch (e: FamilyStoreOpenException)")
        assertTrue("TV poll must catch the fatal specifically", tvFatal >= 0)
        assertTrue("TV fatal catch must precede the generic retry catch", tvFatal < tv.indexOf("catch (e: Exception)"))
        assertTrue("TV poll must route the fatal to the gate and stop", tv.contains("host.storeBecameFatal(e); break"))

        val game = slice(source("GamesController.kt"), "fun startPolling()", "fun stopPolling()")
        assertTrue(
            "every game-refresh step must route the fatal to the gate and stop the loop",
            game.split("catch (e: FamilyStoreOpenException) { host.storeBecameFatal(e); break }").size - 1 >= 3,
        )

        val invite = slice(vm, "private fun startInvitePolling()", "private suspend fun refreshParentInvitePending()")
        val inviteFatal = invite.indexOf("catch (e: FamilyStoreOpenException)")
        assertTrue("parent-invite poll must catch the fatal specifically", inviteFatal >= 0)
        assertTrue("invite fatal catch must precede the generic retry catch", inviteFatal < invite.indexOf("catch (e: Exception)"))
        assertTrue("invite poll must route the fatal to the gate and stop", invite.contains("host.storeBecameFatal(e); break"))
    }

    @Test
    fun pollLoopsDoNotStartWhileFatal() {
        val vm = modelSources()
        val guard = "if (state.storeFatalMessage != null) return"
        assertTrue("TV poll must refuse to start while fatal", slice(vm, "fun startTvPolling()", "fun stopTvPolling()").contains("if (state.storeFatalMessage != null) return"))
        assertTrue("game poll must refuse to start while fatal", slice(source("GamesController.kt"), "fun startPolling()", "fun stopPolling()").contains("if (state.storeFatalMessage != null) return"))
        assertTrue("invite poll must refuse to start while fatal", slice(vm, "private fun startInvitePolling()", "private suspend fun refreshParentInvitePending()").contains(guard))
        assertTrue("pending poll must refuse to start while fatal", slice(vm, "private fun startPolling()", "private fun stopPolling()").contains(guard))
        assertTrue("call poll must refuse to start while fatal", slice(vm, "fun startCallPolling()", "fun stopCallPolling()").contains("if (state.storeFatalMessage != null) return"))
    }

    @Test
    fun lobbyRefreshPropagatesFatalToGameLoopGateInsteadOfSwallowingIt() {
        // The lobby-refresh owner must not swallow the fatal in its
        // generic catch: it rethrows before that catch (the call poll's
        // nested-rethrow rule), so a fatal thrown by client() inside the
        // refresh reaches the game loop's fatal catch and the one gate.
        // Ordinary failures keep their existing handling unchanged.
        val vm = modelSources()

        val refresh = slice(vm, "internal suspend fun refreshLobbyPresenceSuspending()", "fun setLobbyAudioRoute")
        val fatalRethrow = refresh.indexOf("catch (e: FamilyStoreOpenException) { throw e }")
        val generic = refresh.indexOf("catch (e: Exception)")
        assertTrue("lobby refresh must rethrow the fatal specifically", fatalRethrow >= 0)
        assertTrue("fatal rethrow must precede the generic catch", generic > fatalRethrow)
        assertFalse("lobby refresh propagates; the caller owns the gate", refresh.contains("storeBecameFatal"))
        assertTrue(
            "ordinary lobby failures keep their log + lobbyError handling",
            refresh.substring(generic).contains("lobby presence fetch failed") &&
                refresh.substring(generic).contains("lobbyError = HumanError.forThrowable(e)"),
        )

        val game = slice(source("GamesController.kt"), "fun startPolling()", "fun stopPolling()")
        assertTrue(
            "game loop lobby step must route the propagated fatal to the gate and stop",
            game.contains("try { lobby.refreshPresence() } catch (e: FamilyStoreOpenException) { host.storeBecameFatal(e); break }"),
        )

        val wrapper = slice(vm, "fun refreshLobbyPresence() {", "internal suspend fun refreshLobbyPresenceSuspending()")
        assertTrue(
            "one-shot lobby refresh must route the same fatal to the same gate",
            wrapper.contains("catch (e: FamilyStoreOpenException) { host.storeBecameFatal(e) }"),
        )
    }

    @Test
    fun lobbyPollPropagatesFatalToGateInsteadOfSwallowingIt() {
        // The lobbyfix note: poll's signal ingest wrapped the gated
        // clientProvider() in a generic catch, so a fatal raised inside
        // poll never reached the refresh owner's rethrow. The ingest
        // owner now applies the same one rule (rethrow the fatal before
        // its generic catch); LobbySession propagates only — the fatal
        // consequence stays with the one gate in AppViewModel.
        val session = source("LobbySession.kt")

        val poll = slice(session, "suspend fun poll(occupants: List<NodeLobbyOccupant>, asked: Int = visit)", "private fun startHeartbeatLoop()")
        assertTrue("poll must drive the signal ingest", poll.contains("ingestSignals()"))

        val ingest = slice(session, "private suspend fun ingestSignals()", "private suspend fun handle(signal: NodeLobbySignal)")
        val fatalRethrow = ingest.indexOf("catch (e: FamilyStoreOpenException) { throw e }")
        val generic = ingest.indexOf("catch (e: Exception)")
        assertTrue("signal ingest must rethrow the fatal specifically", fatalRethrow >= 0)
        assertTrue("fatal rethrow must precede the generic catch", generic > fatalRethrow)
        assertTrue(
            "ordinary signal failures keep their log + onError handling",
            ingest.substring(generic).contains("lobby: signals fetch failed") &&
                ingest.substring(generic).contains("Could not fetch lobby voice signals"),
        )
        assertFalse("LobbySession propagates; it owns no gate", session.contains("enterStoreFatal"))
        assertFalse("LobbySession owns no fatal state", session.contains("storeFatalMessage"))

        val vm = modelSources()
        val refresh = slice(vm, "internal suspend fun refreshLobbyPresenceSuspending()", "fun setLobbyAudioRoute")
        assertTrue("refresh must drive the lobby poll while joined", refresh.contains("lobbySession.poll(occupants, visit)"))
        assertTrue("refresh rethrows the fatal to its callers", refresh.contains("catch (e: FamilyStoreOpenException) { throw e }"))

        val game = slice(source("GamesController.kt"), "fun startPolling()", "fun stopPolling()")
        assertTrue(
            "game loop lobby step must route the propagated fatal to the gate and stop",
            game.contains("try { lobby.refreshPresence() } catch (e: FamilyStoreOpenException) { host.storeBecameFatal(e); break }"),
        )

        val wrapper = slice(vm, "fun refreshLobbyPresence() {", "internal suspend fun refreshLobbyPresenceSuspending()")
        assertTrue(
            "one-shot lobby refresh must route the same fatal to the same gate",
            wrapper.contains("catch (e: FamilyStoreOpenException) { host.storeBecameFatal(e) }"),
        )
    }

    @Test
    fun backgroundReadersRefuseOnFatalInsteadOfAssumingNoFamilies() {
        assertTrue(source("PushRegistrar.kt").contains("catch (e: FamilyStoreOpenException)"))
        assertTrue(source("TinyWebMessagingService.kt").contains("catch (e: FamilyStoreOpenException)"))
        assertTrue(source("LocationService.kt").contains("catch (e: FamilyStoreOpenException)"))
        assertTrue(source("LocationSharing.kt").contains("catch (e: FamilyStoreOpenException)"))
    }
}
