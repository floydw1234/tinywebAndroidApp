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
        val vm = source("AppViewModel.kt")
        assertTrue(vm.contains("storeFatalMessage"))
        assertTrue(vm.contains("enterStoreFatal"))
        assertTrue(vm.contains("retryStoreOpen"))
        assertTrue(vm.contains("restoreFromStore"))
        assertFalse("persist merge must not fall back to an empty stored list", vm.contains("store.loadAll() } catch (e: Exception) { emptyList() }"))
        assertTrue(vm.contains("catch (e: FamilyStoreOpenException) { enterStoreFatal(e); return }"))
        assertTrue(vm.contains("if (_state.value.storeFatalMessage != null) throw FamilyStoreOpenException()"))

        val main = source("MainActivity.kt")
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
        val vm = source("AppViewModel.kt")
        val gate = slice(vm, "private fun enterStoreFatal", "private fun restoreFromStore")
        assertTrue("gate must stop the pending-enrollment poller", gate.contains("stopPolling()"))
        assertTrue("gate must stop the call poller", gate.contains("stopCallPolling()"))
        assertTrue("gate must unregister the while-using location listener", gate.contains("unregisterWhileListener()"))
        // The helpers the gate delegates to are the poller/listener owners.
        assertTrue(slice(vm, "private fun stopPolling()", "fun abandonJoin()").contains("pollJob?.cancel()"))
        assertTrue(slice(vm, "fun stopCallPolling()", "fun handleCallWake").contains("callPollJob?.cancel()"))
        assertTrue(slice(vm, "private fun unregisterWhileListener()", "@Suppress(\"MissingPermission\")").contains("removeUpdates(whileListener)"))
    }

    @Test
    fun pollLoopsRouteFatalToGateInsteadOfSwallowingIt() {
        // Neither poll loop may catch FamilyStoreOpenException in its
        // generic retry catch: the fatal goes to enterStoreFatal (the one
        // gate) and the loop stops instead of ticking forever.
        val vm = source("AppViewModel.kt")

        val pending = slice(vm, "private fun startPolling()", "private fun stopPolling()")
        val pendingFatal = pending.indexOf("catch (e: FamilyStoreOpenException)")
        val pendingGeneric = pending.indexOf("catch (e: Exception)")
        assertTrue("pending poll must catch the fatal specifically", pendingFatal >= 0)
        assertTrue("fatal catch must precede the generic retry catch", pendingFatal < pendingGeneric)
        assertTrue("pending poll must route the fatal to the gate", pending.contains("enterStoreFatal(e)"))

        val call = slice(vm, "fun startCallPolling()", "fun stopCallPolling()")
        // The loop's outer fatal catch must precede its outer generic
        // retry catch (inner tick catches are unrelated to the gated
        // client() call and keep their own best-effort handling).
        val outerFatal = call.indexOf("catch (e: FamilyStoreOpenException) { enterStoreFatal(e); break }")
        val outerGeneric = call.indexOf("catch (e: Exception) { /* next tick retries; calls are best-effort while open */ }")
        assertTrue("call poll must catch the fatal specifically and route it to the gate", outerFatal >= 0)
        assertTrue("outer fatal catch must precede the outer generic retry catch", outerGeneric > outerFatal)
        assertTrue(
            "nested group-notes refresh inside the call poll must rethrow the fatal to the loop's fatal catch",
            call.contains("refreshGroupCallNotesSuspending() } catch (e: FamilyStoreOpenException) { throw e }"),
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
