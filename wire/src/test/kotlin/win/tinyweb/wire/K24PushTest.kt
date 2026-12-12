package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** K24: FCM push-token registration request shapes for the family box. */
class K24PushTest {

    private val deviceHex = "ab".repeat(32)

    @Test
    fun registerBodyIsPlatformTokenEnvironmentAndDevice() {
        assertEquals(
            """{"platform":"fcm","token":"abc12345token","environment":"production","device_pubkey":"$deviceHex"}""",
            NodeClient.pushRegisterBody("abc12345token", deviceHex, "production"),
        )
    }

    @Test
    fun registerBodyEscapesTokenQuotesAndBackslashes() {
        assertEquals(
            """{"platform":"fcm","token":"a\"b\\c","environment":"sandbox","device_pubkey":"$deviceHex"}""",
            NodeClient.pushRegisterBody("""a"b\c""", deviceHex, "sandbox"),
        )
    }

    @Test
    fun registerBodyOmitsEmptyDeviceLikeIos() {
        assertEquals(
            """{"platform":"fcm","token":"abc12345token","environment":"sandbox"}""",
            NodeClient.pushRegisterBody("abc12345token", "", "sandbox"),
        )
    }

    @Test
    fun unregisterBodyIsPlatformAndDeviceOnly() {
        val body = NodeClient.pushUnregisterBody(deviceHex)
        assertEquals("""{"platform":"fcm","device_pubkey":"$deviceHex"}""", body)
        assertFalse("unregister must not carry a token", body.contains("token"))
    }

    @Test
    fun unregisterBodyOmitsEmptyDeviceLikeIos() {
        assertEquals("""{"platform":"fcm"}""", NodeClient.pushUnregisterBody(""))
    }
}
