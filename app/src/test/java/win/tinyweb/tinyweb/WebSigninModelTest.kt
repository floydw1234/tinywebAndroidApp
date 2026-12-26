package win.tinyweb.tinyweb

import android.app.Application
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Crypto
import win.tinyweb.wire.Hex
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeClient
import win.tinyweb.wire.WebSignin
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/** Signing in on a computer from this phone, as the box sees it. */
class WebSigninModelTest {

    private class Saved(val families: List<Family>) : FamilyStorage {
        override fun loadAll() = families
        override fun activeIndex() = 0
        override fun enqueueSave(families: List<Family>, active: Int) = Unit
        override fun clear() = Unit
    }

    private val browser = "01".repeat(32)
    private val requestId = "02".repeat(16)
    private val answers = ConcurrentHashMap(mapOf(
        "/a/web/signin/approve" to """{"status":"approved","expires_at":1}""",
        "/a/web/passes" to """{"passes":[{"browser_pubkey":"$browser","label":"Chrome on Mac","scope":"living-room-uploads","issued_at":1,"expires_at":4102444800}]}""",
        "/a/web/passes/revoke" to """{"status":"revoked"}""",
    ))
    private val server = LocalBox { answers[it] }
    @After fun stop() = server.stop()

    private val prefs = mutableMapOf<String, SharedPreferences>()
    private val app = object : Application() {
        override fun getSharedPreferences(name: String, mode: Int) = prefs.getOrPut(name) { FamilyStateManifestTest.FakePrefs() }
        override fun getCacheDir() = File(System.getProperty("java.io.tmpdir"), "web-signin-model-test")
    }
    private val me = Family(Identity.generate("Ay").copy(enrolled = true, nodeBaseUrl = "${server.url}/a"), null)

    private fun model() = PhoneModel(app, Saved(listOf(me)), Dispatchers.Unconfined).current.value

    private fun code(box: String) =
        "tinyweb://web-signin?box=${URLEncoder.encode(box, "UTF-8")}&request=$requestId&browser=$browser&label=Chrome+on+Mac"

    private fun eventually(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!check()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    @Test
    fun aComputersCodeWaitsForAYesThenThePhoneSignsItsPass() {
        val model = model()
        model.webSignin.handleScanned(code(server.url))
        val waiting = model.state.value.webSigninRequest
        assertEquals("Chrome on Mac", waiting?.label)
        // Nothing reaches the box until the person says yes.
        assertTrue(server.sent.none { it.first == "/a/web/signin/approve" })

        model.webSignin.approve()
        eventually("approved") { server.sent.any { it.first == "/a/web/signin/approve" } }
        val body = server.sent.first { it.first == "/a/web/signin/approve" }.second
        assertEquals(requestId, NodeClient.extractJsonString(body, "request_id"))
        val issued = NodeClient.extractJsonLong(body, "issued_at")!!
        val expires = NodeClient.extractJsonLong(body, "expires_at")!!
        assertEquals(WebSignin.PASS_SECONDS, expires - issued)
        val digest = WebSignin.passDigest(me.identity.memberPubkey, Hex.decode(browser), "living-room-uploads", "Chrome on Mac", issued, expires)
        assertTrue(Crypto.ed25519Verify(Hex.decode(NodeClient.extractJsonString(body, "signature")!!), digest, me.identity.memberPubkey))
        eventually("listed") { model.state.value.webPasses.isNotEmpty() }
        assertNull(model.state.value.webSigninRequest)

        model.webSignin.signOut(model.state.value.webPasses.single())
        eventually("signed out") { server.sent.any { it.first == "/a/web/passes/revoke" && it.second.contains(browser) } }
    }

    @Test
    fun aCodeForAnotherBoxOrABrokenOneIsRefusedWithTheReason() {
        val model = model()
        model.webSignin.handleScanned(code("https://somewhere-else.example"))
        assertNull(model.state.value.webSigninRequest)
        assertTrue(model.state.value.webSigninMessage!!.contains("somewhere-else.example"))
        model.webSignin.handleScanned("tinyweb://web-signin?box=x")
        assertNull(model.state.value.webSigninRequest)
        assertTrue(model.state.value.webSigninMessage!!.startsWith("That isn't a complete sign-in code"))
        assertTrue(server.sent.none { it.first == "/a/web/signin/approve" })
    }

    @Test
    fun aCodeForTheWholeHouseIsSignedForTheWholeHouse() {
        val model = model()
        model.webSignin.handleScanned(code(server.url) + "&scope=household")
        assertEquals(win.tinyweb.wire.WebPassScope.HOUSEHOLD, model.state.value.webSigninRequest?.scope)
        model.webSignin.approve()
        eventually("approved") { server.sent.any { it.first == "/a/web/signin/approve" } }
        val body = server.sent.first { it.first == "/a/web/signin/approve" }.second
        assertEquals("household", NodeClient.extractJsonString(body, "scope"))
        val issued = NodeClient.extractJsonLong(body, "issued_at")!!
        val expires = NodeClient.extractJsonLong(body, "expires_at")!!
        val digest = WebSignin.passDigest(me.identity.memberPubkey, Hex.decode(browser), "household", "Chrome on Mac", issued, expires)
        assertTrue(Crypto.ed25519Verify(Hex.decode(NodeClient.extractJsonString(body, "signature")!!), digest, me.identity.memberPubkey))
        eventually("told") { model.state.value.notice?.contains("Kitchen, the Game Room, the Living Room and the photo wall") == true }
    }

    @Test
    fun aCodeAskingForSomethingUnknownIsRefused() {
        val model = model()
        model.webSignin.handleScanned(code(server.url) + "&scope=everything")
        assertNull(model.state.value.webSigninRequest)
        assertTrue(model.state.value.webSigninMessage!!.startsWith("That computer is asking for something this version of TinyWeb can't give"))
    }

    @Test
    fun cancellingSendsNothing() {
        val model = model()
        model.webSignin.handleScanned(code(server.url))
        model.webSignin.cancel()
        assertNull(model.state.value.webSigninRequest)
        Thread.sleep(200)
        assertTrue(server.sent.none { it.first == "/a/web/signin/approve" })
    }
}
