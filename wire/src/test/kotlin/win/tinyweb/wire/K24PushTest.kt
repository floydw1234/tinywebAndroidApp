package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** K24: FCM push-token registration request shapes for the family box. */
class K24PushTest {

    @Test
    fun registerBodyIsExactlyPlatformAndToken() {
        assertEquals(
            """{"platform":"fcm","token":"abc12345token"}""",
            NodeClient.pushRegisterBody("abc12345token"),
        )
    }

    @Test
    fun registerBodyEscapesTokenQuotesAndBackslashes() {
        assertEquals(
            """{"platform":"fcm","token":"a\"b\\c"}""",
            NodeClient.pushRegisterBody("""a"b\c"""),
        )
    }

    @Test
    fun unregisterBodyIsExactlyPlatformOnly() {
        val body = NodeClient.pushUnregisterBody()
        assertEquals("""{"platform":"fcm"}""", body)
        assertFalse("unregister must not carry a token", body.contains("token"))
    }
}
