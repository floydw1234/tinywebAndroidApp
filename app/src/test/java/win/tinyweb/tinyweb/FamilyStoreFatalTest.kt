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
    fun backgroundReadersRefuseOnFatalInsteadOfAssumingNoFamilies() {
        assertTrue(source("PushRegistrar.kt").contains("catch (e: FamilyStoreOpenException)"))
        assertTrue(source("TinyWebMessagingService.kt").contains("catch (e: FamilyStoreOpenException)"))
        assertTrue(source("LocationService.kt").contains("catch (e: FamilyStoreOpenException)"))
        assertTrue(source("LocationSharing.kt").contains("catch (e: FamilyStoreOpenException)"))
    }
}
