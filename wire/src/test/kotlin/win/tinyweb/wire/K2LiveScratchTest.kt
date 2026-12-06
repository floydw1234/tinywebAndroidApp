package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** K2 live check against a SCRATCH node only (TW_LIVE_BASE_URL, port 8001). */
class K2LiveScratchTest {

    @Test
    fun bulletinReactReplyAndEvent() {
        val baseUrl = System.getenv("TW_LIVE_BASE_URL")
        assumeTrue("TW_LIVE_BASE_URL not set; skipping live check", !baseUrl.isNullOrBlank())
        val client = NodeClient(baseUrl!!)
        val (fresh, count) = client.setupStatus()
        assertTrue("scratch node must start fresh (fresh=$fresh count=$count)", fresh && count == 0)

        // Same presence-proof enrollment as the K1 LiveScratchTest:
        // founder mints challenge, joiner device signs TWPRESENCE, founder approves.
        val founder = Identity.generate("Founder")
        val (recoveryPub, _) = Crypto.generateEd25519Keypair()
        client.setupFounder(founder, recoveryPub)
        val joiner = Identity.generate("Kid")
        val begin = client.enrollBegin(joiner)
        val pending = client.enrollPending(founder, begin.code)
        val certHash = pending.certHashHex ?: error("missing cert_hash")
        val (nonce, _) = client.presenceChallenge(founder, begin.code)
        val presenceSig = client.presenceSign(joiner, nonce, begin.code, founder.deviceHex())
        client.enrollApprove(founder, begin.code, joiner.memberHex(), joiner.deviceHex(), certHash, nonce, presenceSig)
        assertEquals("approved", client.enrollStatus(begin.code).status)
        assertEquals(2, client.users(founder).size)

        // Bulletin group with all members.
        val users = client.users(founder)
        val group = client.createGroup(founder, "Living Room", users.map { it.pubkeyHex })
        val groupId = Hex.decode(group.groupIdHex)

        // Founder starts a sender session and distributes shares.
        val founderSessions = GroupSessions(founder); val joinerSessions = GroupSessions(joiner)
        val (session, root) = founderSessions.createOwn(groupId)
        val recipients = client.groupShareRecipients(founder, group.groupIdHex)
        assertTrue("expected share recipients, got $recipients", recipients.devices.isNotEmpty())
        val now = System.currentTimeMillis() / 1000
        for ((mHex, dHex) in recipients.devices) {
            client.submitContent(founder, Chat.buildShareEnvelope(founder, Hex.decode(mHex), Hex.decode(dHex), groupId, session.sessionId, root, now))
        }
        // Joiner accepts its share.
        val shares = client.contentRecent(joiner, joiner.deviceHex(), ContentTypes.GROUP_KEY_SHARE, 200)
        var accepted = 0
        for (f in shares) { if (joinerSessions.acceptShare(f.envelope) != null) accepted++ }
        assertTrue("joiner should accept a share", accepted >= 1)

        // Founder posts to the bulletin; joiner decrypts it.
        val msg = Chat.buildSessionMessage(founder, session, users.map { Hex.decode(it.pubkeyHex) }, "hello bulletin", now + 1)
        client.submitMessage(founder, msg)
        val itemId = ThreadIds.itemId(msg)
        val ctx = ThreadIds.groupContext(group.groupIdHex)
        val joinerRecent = client.recentMessages(joiner, joiner.memberHex(), 100)
            .filter { it.sessionId.isNotEmpty() && Hex.encode(it.header.groupId).equals(group.groupIdHex, true) }
        assertTrue("joiner should see bulletin message", joinerRecent.isNotEmpty())
        val texts = joinerRecent.mapNotNull { joinerSessions.decrypt(it) }
        assertTrue("joiner should decrypt bulletin, got $texts", texts.contains("hello bulletin"))

        // Joiner reacts; founder reads it back via GET /reactions.
        client.submitContent(joiner, Records.buildReactionEnvelope(joiner, itemId, ctx, "❤️", false, now + 2))
        val reactions = client.reactions(founder, ctx, itemId)
        assertTrue("founder should read reaction, got $reactions", reactions.any { it.emoji == "❤️" && it.actorHex.equals(joiner.memberHex(), true) })

        // Founder replies (payload v2); joiner reads reply_to back.
        val replyPayload = PayloadV2.encode("replying here", itemId)
        val reply = Chat.buildSessionMessage(founder, session, users.map { Hex.decode(it.pubkeyHex) }, replyPayload, now + 3)
        client.submitMessage(founder, reply)
        val joinerRecent2 = client.recentMessages(joiner, joiner.memberHex(), 100)
            .filter { it.sessionId.isNotEmpty() && Hex.encode(it.header.groupId).equals(group.groupIdHex, true) }
            .sortedWith(compareBy({ it.header.timestamp }, { it.messageIndex }))
        // Rebuild joiner receiver in order (fresh instance replays cleanly).
        val replay = GroupSessions(joiner)
        for (f in client.contentRecent(joiner, joiner.deviceHex(), ContentTypes.GROUP_KEY_SHARE, 200)) replay.acceptShare(f.envelope)
        val parsed = joinerRecent2.mapNotNull { replay.decrypt(it)?.let { t -> PayloadV2.parse(t) } }
        assertTrue("joiner should read reply text, got $parsed", parsed.any { it.text == "replying here" && it.replyTo == itemId })

        // Founder creates a calendar event; joiner lists it.
        val ev = Records.newEvent(founder, "Family dinner", now + 3600, now + 7200, now + 4)
        client.submitContent(founder, Records.buildEventEnvelope(founder, ev))
        val events = client.events(joiner)
        assertTrue("joiner should list event, got $events", events.any { it.title == "Family dinner" })

        // Household config readable by any member.
        val cfg = client.householdConfig(joiner)
        assertTrue("household config should list apps, got $cfg", cfg != null && cfg.contains("calendar"))
    }
}
