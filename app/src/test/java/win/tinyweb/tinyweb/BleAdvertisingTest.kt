package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BleAdvertisingTest {

    @Test
    fun legacyPacketForPresencePayloadExceeds31Bytes() {
        // Flags (3) + 128-bit service UUID AD (2 + 16) + service-data AD
        // (2 + 16 + 8) = 47 bytes, over the 31-byte legacy limit. This is
        // ADVERTISE_FAILED_DATA_TOO_LARGE (error 1) on the Pixel 7.
        assertEquals(47, legacyAdvertisePacketBytes(serviceDataBytes = 8))
        assertTrue(legacyAdvertisePacketBytes(serviceDataBytes = 8) > LEGACY_ADVERTISE_LIMIT_BYTES)
    }

    @Test
    fun extendedAdvertisingChosenOnlyWhenAdapterSupportsIt() {
        assertTrue(useExtendedAdvertising(extendedSupported = true))
        assertFalse(useExtendedAdvertising(extendedSupported = false))
    }
}
