package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class HumanErrorTest {

    private fun assertPlain(out: String) {
        assertFalse("must not contain HTML: $out", out.contains('<') || out.contains('>'))
        assertFalse("must not contain a status code: $out", Regex("""\b\d{3}\b""").containsMatchIn(out))
        assertFalse("must not name an exception: $out", out.contains("Exception"))
        assertFalse("must not contain HTTP wording: $out", out.contains("HTTP"))
        assertFalse("must not contain JSON: $out", out.contains('{') || out.contains('}'))
        assertTrue("must not be blank", out.isNotBlank())
    }

    @Test
    fun htmlErrorPageBodyBecomesBoxNotAnswering() {
        val html = "<!DOCTYPE html><html><head><title>502 Bad Gateway</title></head>" +
            "<body><h1>Bad Gateway</h1><p>cloudflare</p></body></html>"
        val out = HumanError.forHttp(502, html)
        assertEquals(HumanError.BOX_NOT_ANSWERING, out)
        assertPlain(out)
        // Same page arriving inside a legacy exception message.
        val viaThrowable = HumanError.forThrowable(IllegalStateException("content submit failed: HTTP 502: $html"))
        assertEquals(HumanError.BOX_NOT_ANSWERING, viaThrowable)
        assertPlain(viaThrowable)
    }

    @Test
    fun jsonErrorBodyShowsOnlyThePlainReason() {
        val out = HumanError.forHttp(400, """{"error":"That name is already taken."}""")
        assertEquals("That name is already taken.", out)
        assertPlain(out)
        // A JSON body whose reason is technical must not leak through.
        val technical = HumanError.forHttp(400, """{"error":"IllegalStateException at Node.submit line 42"}""")
        assertPlain(technical)
    }

    @Test
    fun status502And503BecomeBoxNotAnswering() {
        for (code in listOf(502, 503, 504, 500)) {
            val out = HumanError.forHttp(code, "Service Unavailable")
            assertEquals(HumanError.BOX_NOT_ANSWERING, out)
            assertPlain(out)
        }
        val viaThrowable = HumanError.forThrowable(IllegalStateException("turn credentials failed: HTTP 503"))
        assertEquals(HumanError.BOX_NOT_ANSWERING, viaThrowable)
        assertPlain(viaThrowable)
    }

    @Test
    fun status403And401BecomeNotAMember() {
        for (code in listOf(401, 403)) {
            val out = HumanError.forHttp(code, "Forbidden")
            assertEquals(HumanError.NOT_A_MEMBER, out)
            assertPlain(out)
        }
        val html403 = HumanError.forHttp(403, "<html><body>Forbidden</body></html>")
        assertEquals(HumanError.NOT_A_MEMBER, html403)
        assertPlain(html403)
        val viaThrowable = HumanError.forThrowable(IllegalStateException("users failed: HTTP 403: Forbidden"))
        assertEquals(HumanError.NOT_A_MEMBER, viaThrowable)
        assertPlain(viaThrowable)
        // Structured node failures classify by their status too.
        val structured = HumanError.forThrowable(NodeHttpException("users", 403, """{"error":"forbidden"}"""))
        assertEquals(HumanError.NOT_A_MEMBER, structured)
        assertPlain(structured)
    }

    @Test
    fun specificPlainRefusalReasonIsShown() {
        val out = HumanError.forHttp(403, """{"error":"Only a parent can change that."}""")
        assertEquals("Only a parent can change that.", out)
        assertPlain(out)
    }

    @Test
    fun connectionFailuresBecomeCantReachTheBox() {
        val cases = listOf(
            ConnectException("Failed to connect to /192.168.1.10:443"),
            UnknownHostException("Unable to resolve host dev.tinyweb.win"),
            SocketTimeoutException("timeout"),
            java.io.IOException("Connection refused"),
        )
        for (e in cases) {
            val out = HumanError.forThrowable(e)
            assertEquals(HumanError.NO_CONNECTION, out)
            assertPlain(out)
        }
        // Wrapped as a cause, still a connection failure.
        val wrapped = HumanError.forThrowable(RuntimeException("load failed", ConnectException("Connection refused")))
        assertEquals(HumanError.NO_CONNECTION, wrapped)
        assertPlain(wrapped)
    }

    @Test
    fun unknownErrorsBecomeSomethingWentWrong() {
        val cases = listOf(
            NullPointerException(),
            RuntimeException("java.lang.IllegalStateException: boom at Foo.bar(Baz.kt:99)"),
            IllegalStateException("weird internal state 12345 at Foo.bar(Baz.kt:99)"),
            RuntimeException(),
        )
        for (e in cases) {
            val out = HumanError.forThrowable(e)
            assertEquals(HumanError.SOMETHING_WRONG, out)
            assertPlain(out)
        }
        assertEquals(HumanError.SOMETHING_WRONG, HumanError.forThrowable(null))
        assertPlain(HumanError.forThrowable(null))
    }

    @Test
    fun plainLocalWordingPassesThrough() {
        // Our own short plain validation wording stays as written.
        assertEquals("Enter your name first.", HumanError.forThrowable(IllegalArgumentException("Enter your name first.")))
        assertEquals(
            "This join request is no longer open. Ask them to try again.",
            HumanError.forThrowable(IllegalStateException("This join request is no longer open. Ask them to try again.")),
        )
    }

    @Test
    fun presenceRefusalsKeepTheirPlainWording() {
        val stale = HumanError.forThrowable(NodeHttpException("enroll approve", 403, """{"error":"Presence challenge expired"}"""))
        assertEquals(PresenceFailure.TOO_LONG_MESSAGE, stale)
        assertPlain(stale)
        val together = HumanError.forThrowable(NodeHttpException("enroll approve", 403, """{"error":"Invalid presence signature"}"""))
        assertEquals(PresenceFailure.NOT_TOGETHER_MESSAGE, together)
        assertPlain(together)
    }

    @Test
    fun detailCarriesTechnicalFactsForTheLog() {
        val d = HumanError.detail(NodeHttpException("users", 502, "<html>Bad Gateway</html>"))
        assertTrue(d.contains("502"))
        assertTrue(d.contains("NodeHttpException"))
        val d2 = HumanError.detail(503, "Service Unavailable")
        assertTrue(d2.contains("503"))
    }
}
