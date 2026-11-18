package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BleAdvertisingTest {

    @Test
    fun combinedLegacyPacketForPresencePayloadExceeds31Bytes() {
        // Flags (3) + 128-bit service UUID AD (2 + 16) + service-data AD
        // (2 + 16 + 8) = 47 bytes, over the 31-byte legacy limit. This is
        // why the payload is split across primary + scan response below.
        assertEquals(47, legacyAdvertisePacketBytes(serviceDataBytes = 8))
        assertTrue(legacyAdvertisePacketBytes(serviceDataBytes = 8) > LEGACY_ADVERTISE_LIMIT_BYTES)
    }

    @Test
    fun legacyPrimaryPacketIsUuidOnlyAndFits31Bytes() {
        // Flags (3) + 128-bit service UUID AD structure (2 + 16) = 21 bytes.
        // No device name, no TX power.
        assertEquals(21, legacyPrimaryPacketBytes())
        assertTrue(legacyPrimaryPacketBytes() <= LEGACY_ADVERTISE_LIMIT_BYTES)
    }

    @Test
    fun legacyScanResponsePacketIsServiceDataOnlyAndFits31Bytes() {
        // Service-data AD structure: 2 + 16-byte UUID + 8-byte service data = 26 bytes.
        assertEquals(26, legacyScanResponsePacketBytes(serviceDataBytes = 8))
        assertTrue(legacyScanResponsePacketBytes(serviceDataBytes = 8) <= LEGACY_ADVERTISE_LIMIT_BYTES)
    }

    @Test
    fun extendedFallbackOnlyWhenNotAlreadyTried() {
        assertTrue(shouldTryExtendedFallback(extendedAlreadyTried = false))
        assertFalse(shouldTryExtendedFallback(extendedAlreadyTried = true))
    }

    @Test
    fun bleLogTagIsTinyWebBLE() {
        assertEquals("TinyWebBLE", BLE_LOG_TAG)
    }

    @Test
    fun shortUuidIsFirst8HexChars() {
        assertEquals("8a7f544a", shortUuid(java.util.UUID.fromString("8A7F544A-0001-4000-8000-4A4F494E0001")))
    }

    @Test
    fun hexPrefixNeverShowsFullSignature() {
        assertEquals("<empty>", hexPrefix(null))
        assertEquals("<empty>", hexPrefix(ByteArray(0)))
        assertEquals("00ff", hexPrefix(byteArrayOf(0x00, 0xFF.toByte())))
        // A 64-byte signature is shown as 8 bytes (16 hex chars) plus dots.
        val sig = ByteArray(64) { it.toByte() }
        val shown = hexPrefix(sig)
        assertEquals(19, shown.length)
        assertTrue(shown.endsWith("..."))
    }

    @Test
    fun bleLoggingCoversEveryStepInPlainWords() {
        // K19: nothing silent. Every step the task names must have a log line.
        val source = bleSource()
        for (needle in listOf(
            "advertising settings used (legacy)",
            "advertising settings used (extended fallback)",
            "advertising start success (legacy)",
            "advertising start failure (legacy",
            "advertising stop requested",
            "GATT server: service added",
            "GATT server onConnectionStateChange",
            "GATT server onCharacteristicReadRequest",
            "GATT server onCharacteristicWriteRequest",
            "GATT server sendResponse",
            "responseSent=",
            "parent scan result for our service",
            "parent scan failure: onScanFailed errorCode=",
            "parent connectGatt call (identify)",
            "parent identify onConnectionStateChange",
            "parent identify service discovery result",
            "parent identify identity read value",
            "parent identify match outcome: MATCH",
            "parent identify match outcome: MISMATCH",
            "parent exchange challenge write",
            "parent exchange response read",
            "parent exchange failure:",
        )) assertTrue("missing BLE log: $needle", source.contains(needle))

        val vm = appViewModelSource()
        for (needle in listOf(
            "join flow: enroll begin requested",
            "inviteIdPrefix=",
            "join flow: pending poll result",
            "join flow: parent pending poll result count=",
            "join flow: parent pending poll matched count=",
            "join flow: presence challenge fetch started",
            "join flow: presence challenge fetch succeeded",
            "join flow: approve submission started",
            "join flow: approve submission succeeded",
            "join flow: approve attempt 1 failed",
        )) assertTrue("missing join-flow log: $needle", vm.contains(needle))
        // No secrets on the log: no private keys, no full signatures.
        assertFalse(source.contains("deviceSecret"))
        assertFalse(vm.contains("deviceSecret"))
    }

    private fun appViewModelSource(): String {
        val candidates = listOf(
            java.io.File("src/main/java/win/tinyweb/tinyweb/AppViewModel.kt"),
            java.io.File("app/src/main/java/win/tinyweb/tinyweb/AppViewModel.kt"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("AppViewModel.kt not found from ${java.io.File("").absolutePath}")
        return file.readText()
    }

    @Test
    fun parentMatcherHasNoServiceDataDependency() {
        // The connect-first matcher must never read token bytes out of an
        // advertisement: no getServiceData anywhere in the BLE layer, and
        // the sighting type carries no service-data field.
        val source = bleSource()
        assertFalse(source.contains("getServiceData"))
        assertFalse(BleSighting::class.java.declaredFields.any { it.name == "serviceData" })
    }

    @Test
    fun joinerWaitsForServiceAddedAndParentUsesConnectFirstSettings() {
        val source = bleSource()
        assertTrue(source.contains("onServiceAdded"))
        assertTrue(source.contains("requestMtu(247)"))
        assertTrue(source.contains("CONNECTION_PRIORITY_BALANCED"))
        assertFalse(source.contains("CONNECTION_PRIORITY_HIGH"))
        assertTrue(source.contains("TRANSPORT_LE"))
    }

    private fun bleSource(): String {
        val candidates = listOf(
            java.io.File("src/main/java/win/tinyweb/tinyweb/Ble.kt"),
            java.io.File("app/src/main/java/win/tinyweb/tinyweb/Ble.kt"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Ble.kt not found from ${java.io.File("").absolutePath}")
        return file.readText()
    }
}
