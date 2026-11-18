package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * K6 live check against a SCRATCH node only (TW_LIVE_BASE_URL, e.g. port
 * 8010 with a temp data dir). Skipped unless the env var is set. Never
 * point at the live dev node. Proves: turn the TV on with a library
 * item and read it back, take a seat and see it on the couch, post a
 * chat line and fetch it, pause as holder, a stale publish is refused
 * and a non-holder non-parent publish is refused (403), then turn off
 * and leave the room tidy.
 */
class K6LiveScratchTest {

    @Test
    fun tvOnSeatChatPauseStaleNonHolderRefusedAndOff() {
        val baseUrl = System.getenv("TW_LIVE_BASE_URL")
        assumeTrue("TW_LIVE_BASE_URL not set; skipping live check", !baseUrl.isNullOrBlank())
        val client = NodeClient(baseUrl!!)
        val (fresh, count) = client.setupStatus()
        assertTrue("scratch node must start fresh (fresh=$fresh count=$count)", fresh && count == 0)

        val founder = Identity.generate("Founder")
        val (recoveryPub, _) = Crypto.generateEd25519Keypair()
        client.setupFounder(founder, recoveryPub)
        val now = System.currentTimeMillis() / 1000
        val stamper = MonotonicStamper(0)

        // A second enrolled member (presence approval, as in K3) who is
        // neither the remote holder nor a parent.
        val guest = Identity.generate("Guest")
        val begin = client.enrollBegin(guest)
        val pending = client.enrollPending(founder, begin.code)
        val certHash = pending.certHashHex!!
        val (nonce, _) = client.presenceChallenge(founder, begin.code)
        val presenceSig = client.presenceSign(guest, nonce, begin.code, founder.deviceHex())
        client.enrollApprove(founder, begin.code, guest.memberHex(), guest.deviceHex(), certHash, nonce, presenceSig)
        assertEquals("approved", client.enrollStatus(begin.code).status)
        val guestEnrolled = guest.copy(enrolled = true)

        // Library item (announce + upload + item), as in K5.
        val mediaBytes = ByteArray(2048) { i -> ((i * 17 + 3) % 241).toByte() }
        val mediaBlobId = Crypto.sha256(mediaBytes)
        client.submitContent(founder, Watch.buildLibraryBlobEnvelope(founder, mediaBlobId, mediaBytes.size.toLong(), "video", "clip.mp4", now, now))
        client.putBlob(founder, Hex.encode(mediaBlobId), mediaBytes)
        val itemId = Crypto.randomBytes(16)
        client.submitContent(founder, Watch.buildWatchItemEnvelope(founder, WatchLibraryItem(
            itemId = itemId, title = "Scratch TV Clip", kind = "movie",
            runtimeSeconds = 120, mediaBlobId = mediaBlobId, format = "mp4", createdAt = now, updatedAt = now,
        )))
        assertEquals(1, client.watchItems(founder).size)

        // TV starts off (documented off shape).
        var tv = client.watchTv(founder)
        assertEquals("off", tv.status); assertEquals("", tv.itemIdHex)

        // Turn the TV on with the item: founder becomes the remote holder.
        val sessionId = Crypto.randomBytes(16)
        val tOn = stamper.next(System.currentTimeMillis() / 1000)
        client.submitContent(founder, Tv.buildTvStateEnvelope(founder, TvState(
            itemId = itemId, status = "playing", positionSeconds = 10, stampedAt = tOn,
            sessionId = sessionId, updatedAt = tOn,
        )))
        tv = client.watchTv(founder)
        assertEquals("playing", tv.status)
        assertEquals(Hex.encode(itemId), tv.itemIdHex)
        assertEquals(Hex.encode(sessionId), tv.sessionIdHex)
        assertEquals(founder.memberHex(), tv.remoteMemberHex)
        assertEquals(founder.deviceHex(), tv.remoteDeviceHex)
        assertEquals(10L, tv.positionSeconds)

        // Guest reads the TV and takes a seat; the couch shows them.
        assertEquals("playing", client.watchTv(guestEnrolled).status)
        val tSeat = stamper.next(System.currentTimeMillis() / 1000)
        // The guest seats with their own clock; seat versions are per member+session.
        client.submitContent(guestEnrolled, Tv.buildCouchSeatEnvelope(guestEnrolled, sessionId, true, tSeat))
        var couch = client.watchCouch(founder)
        assertEquals(1, couch.size)
        assertEquals(guest.memberHex(), couch[0].memberHex)

        // Post a chat line and a remote request; fetch them back in order.
        val tChat = stamper.next(System.currentTimeMillis() / 1000)
        client.submitContent(guestEnrolled, Tv.buildCouchChatEnvelope(guestEnrolled, sessionId, Crypto.randomBytes(16), "text", "hello couch", tChat))
        client.submitContent(guestEnrolled, Tv.buildCouchChatEnvelope(guestEnrolled, sessionId, Crypto.randomBytes(16), "remote_request", "remote please", tChat + 1))
        val lines = client.watchChat(founder, Hex.encode(sessionId), 0)
        assertEquals(2, lines.size)
        assertEquals("hello couch", lines[0].text)
        assertEquals("remote_request", lines[1].kind)
        assertEquals(guest.memberHex(), lines[0].memberHex)
        assertEquals(1, client.watchChat(founder, Hex.encode(sessionId), tChat).size) // since is exclusive

        // Pause as holder.
        val tPause = stamper.next(System.currentTimeMillis() / 1000)
        client.submitContent(founder, Tv.buildTvStateEnvelope(founder, TvState(
            itemId = itemId, status = "paused", positionSeconds = 25, stampedAt = tPause,
            sessionId = sessionId, updatedAt = tPause,
        )))
        tv = client.watchTv(guestEnrolled)
        assertEquals("paused", tv.status); assertEquals(25L, tv.positionSeconds)

        // A stale publish (older updated_at) is refused 403 and changes nothing.
        val (staleCode, staleBody) = client.submitContentRaw(founder, Tv.buildTvStateEnvelope(founder, TvState(
            itemId = itemId, status = "playing", positionSeconds = 99, stampedAt = tOn,
            sessionId = sessionId, updatedAt = tOn,
        )))
        assertTrue("stale publish must be refused, got $staleCode: $staleBody", staleCode == 403)
        assertTrue(staleBody.contains("stale", ignoreCase = true))
        assertEquals("paused", client.watchTv(founder).status)

        // A non-holder non-parent publish is refused 403 and changes nothing.
        val tGuest = stamper.next(System.currentTimeMillis() / 1000)
        val (guestCode, guestBody) = client.submitContentRaw(guestEnrolled, Tv.buildTvStateEnvelope(guestEnrolled, TvState(
            itemId = itemId, status = "playing", positionSeconds = 77, stampedAt = tGuest,
            remoteMemberPubkey = guest.memberPubkey, remoteDevicePubkey = guest.devicePubkey,
            sessionId = sessionId, updatedAt = tGuest,
        )))
        assertTrue("non-holder publish must be refused, got $guestCode: $guestBody", guestCode == 403)
        assertTrue(guestBody.contains("remote holder", ignoreCase = true))
        tv = client.watchTv(founder)
        assertEquals("paused", tv.status); assertEquals(25L, tv.positionSeconds)
        assertEquals(founder.memberHex(), tv.remoteMemberHex)

        // Turn off as holder and leave the room tidy: couch empties with the TV off.
        val tOff = stamper.next(System.currentTimeMillis() / 1000)
        client.submitContent(founder, Tv.buildTvStateEnvelope(founder, TvState(
            status = "off", positionSeconds = 0, stampedAt = tOff,
            remoteMemberPubkey = founder.memberPubkey, remoteDevicePubkey = founder.devicePubkey,
            sessionId = ByteArray(0), updatedAt = tOff,
        )))
        tv = client.watchTv(founder)
        assertEquals("off", tv.status); assertEquals("", tv.itemIdHex)
        assertTrue("couch must be empty when the TV is off", client.watchCouch(founder).isEmpty())
        assertFalse(client.watchChat(founder, Hex.encode(sessionId), 0).isEmpty()) // lines are kept per session
    }
}
