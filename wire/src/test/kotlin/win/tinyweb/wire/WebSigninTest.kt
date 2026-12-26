package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSigninTest {
    private val browserHex = "01".repeat(32)
    private val requestHex = "02".repeat(16)

    /** What the page's signinQrText makes (URLSearchParams encoding). */
    private val code = "tinyweb://web-signin?box=https%3A%2F%2Fandroid.tinyweb.win&request=$requestHex&browser=$browserHex&label=Chrome+on+Mac"

    @Test fun thePassDigestIsTheBoxsAndThePagesVector() {
        // Pinned in rust/src/api/tests.rs and webui/src/utils/webSignin.test.ts too.
        val digest = WebSignin.passDigest(
            ByteArray(32) { 3 }, ByteArray(32) { 1 }, "living-room-uploads", "Firefox on Linux", 1_800_000_000L, 1_802_592_000L,
        )
        assertEquals("68ff548c0681cb8d2194c90d120bf47a849abd21a87a8c8193a8cc2f57716d7d", Hex.encode(digest))
    }

    @Test fun theHouseholdPassDigestIsTheBoxsAndThePagesVector() {
        // Pinned in rust/src/api/tests.rs and webui/src/utils/webSession.test.ts too.
        val digest = WebSignin.passDigest(
            ByteArray(32) { 3 }, ByteArray(32) { 1 }, "household", "Firefox on Linux", 1_800_000_000L, 1_802_592_000L,
        )
        assertEquals("8680ad89f89ffa16f8f5c96997f2268575551847c27e6cb686f15e85a265ca31", Hex.encode(digest))
    }

    @Test fun aSignInCodeNamesItsBoxRequestKeyAndLabel() {
        assertTrue(WebSignin.isSigninCode(code))
        val request = WebSignin.parse(code)!!
        assertEquals("https://android.tinyweb.win", request.box)
        assertEquals(requestHex, request.requestIdHex)
        assertEquals(browserHex, request.browserPubkeyHex)
        assertEquals("Chrome on Mac", request.label)
        assertEquals("android.tinyweb.win", WebSignin.boxHost(request))
    }

    @Test fun anIncompleteOrStrangeCodeIsNotOne() {
        assertFalse(WebSignin.isSigninCode("tinyweb://setup?x=1"))
        assertNull(WebSignin.parse(code.replace("&browser=$browserHex", "")))
        assertNull(WebSignin.parse(code.replace(requestHex, "zz".repeat(16))))
        assertNull(WebSignin.parse(code.replace("https%3A%2F%2Fandroid.tinyweb.win", "javascript%3Aalert(1)")))
        assertNull(WebSignin.parse(code.replace("Chrome+on+Mac", "x".repeat(81))))
    }

    @Test fun theCodeMustBeForThisFamilysBox() {
        val request = WebSignin.parse(code)!!
        assertTrue(WebSignin.isForBox(request, "https://android.tinyweb.win"))
        assertTrue(WebSignin.isForBox(request, "https://ANDROID.tinyweb.win:443/"))
        assertFalse(WebSignin.isForBox(request, "https://devbox.tinyweb.win"))
        assertFalse(WebSignin.isForBox(request, "https://android.tinyweb.win:8443"))
        assertFalse(WebSignin.isForBox(request, "http://android.tinyweb.win"))
    }

    @Test fun theApprovalCarriesAPassSignedWithTheMemberKeyForThirtyDays() {
        val id = Identity.generate("Will")
        val request = WebSignin.parse(code)!!
        val body = WebSignin.approveBody(id, request, 1_800_000_000L)
        val expires = NodeClient.extractJsonLong(body, "expires_at")!!
        assertEquals(1_800_000_000L + 30L * 24 * 60 * 60, expires)
        assertEquals("living-room-uploads", NodeClient.extractJsonString(body, "scope"))
        assertEquals(requestHex, NodeClient.extractJsonString(body, "request_id"))
        val digest = WebSignin.passDigest(id.memberPubkey, Hex.decode(browserHex), "living-room-uploads", "Chrome on Mac", 1_800_000_000L, expires)
        assertTrue(Crypto.ed25519Verify(Hex.decode(NodeClient.extractJsonString(body, "signature")!!), digest, id.memberPubkey))
    }

    @Test fun passesAreRead() {
        val rows = WebSignin.parsePasses("""{"passes":[{"browser_pubkey":"$browserHex","label":"Chrome on Mac","scope":"living-room-uploads","issued_at":5,"expires_at":9},{"browser_pubkey":"$browserHex","label":"Edge","scope":"household","issued_at":5,"expires_at":9},{"browser_pubkey":"$browserHex","label":"Later","scope":"something-new","issued_at":5,"expires_at":9}]}""")
        assertEquals(
            listOf(
                WebPassRow(browserHex, "Chrome on Mac", 5, 9, WebPassScope.LIVING_ROOM_UPLOADS),
                WebPassRow(browserHex, "Edge", 5, 9, WebPassScope.HOUSEHOLD),
                // Still listed, so it can be signed out.
                WebPassRow(browserHex, "Later", 5, 9, null),
            ),
            rows,
        )
    }

    @Test fun aCodeAsksForTheWholeHouseByName() {
        // A code from the first pages names no scope and asks for uploads.
        assertEquals(WebPassScope.LIVING_ROOM_UPLOADS, WebSignin.parse(code)!!.scope)
        assertEquals(WebPassScope.HOUSEHOLD, WebSignin.parse("$code&scope=household")!!.scope)
        assertEquals(WebPassScope.LIVING_ROOM_UPLOADS, WebSignin.parse("$code&scope=living-room-uploads")!!.scope)
        // A scope this phone doesn't know is never signed as another.
        assertNull(WebSignin.parse("$code&scope=everything"))
        assertNull(WebSignin.parse("$code&scope="))
    }

    @Test fun theHouseholdPassIsSignedForTheHouseholdScope() {
        val id = Identity.generate("Will")
        val request = WebSignin.parse("$code&scope=household")!!
        val body = WebSignin.approveBody(id, request, 1_800_000_000L)
        assertEquals("household", NodeClient.extractJsonString(body, "scope"))
        val expires = NodeClient.extractJsonLong(body, "expires_at")!!
        val digest = WebSignin.passDigest(id.memberPubkey, Hex.decode(browserHex), "household", "Chrome on Mac", 1_800_000_000L, expires)
        assertTrue(Crypto.ed25519Verify(Hex.decode(NodeClient.extractJsonString(body, "signature")!!), digest, id.memberPubkey))
    }

    @Test fun thePersonIsToldWhatTheComputerCanAndCantDo() {
        val house = WebPassScope.HOUSEHOLD
        for (room in listOf("Kitchen", "Game Room", "Living Room", "photo wall", "family photos")) assertTrue(room, house.canDo.contains(room))
        for (never in listOf("messages", "group chats", "calls", "let anyone or any phone into the family")) assertTrue(never, house.cannotDo.contains(never))
        assertTrue(!house.cannotDo.contains("photos"))
        assertTrue(WebPassScope.LIVING_ROOM_UPLOADS.canDo.contains("movies and shows"))
        assertTrue(WebPassScope.LIVING_ROOM_UPLOADS.cannotDo.contains("messages"))
    }
}
