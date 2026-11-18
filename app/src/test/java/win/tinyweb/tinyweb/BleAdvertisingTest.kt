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
}
