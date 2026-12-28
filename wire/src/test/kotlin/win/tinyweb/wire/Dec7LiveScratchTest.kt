package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Dec 7 mirroring batch live check (photos, backup keys, announcements,
 * monitoring) against a SCRATCH node only (TW_LIVE_BASE_URL).
 * Harness-only proof added for android-lab-live-proof; no production code.
 * Photos runs last because blob upload exercises NodeClient.putBlob.
 */
class Dec7LiveScratchTest {

    private fun enroll(client: NodeClient, founder: Identity, name: String): Identity {
        val joiner = Identity.generate(name)
        val begin = client.enrollBegin(joiner)
        val pending = client.enrollPending(founder, begin.code)
        val certHash = pending.certHashHex ?: error("missing cert_hash")
        val (nonce, _) = client.presenceChallenge(founder, begin.code)
        val presenceSig = client.presenceSign(joiner, nonce, begin.code, founder.deviceHex())
        client.enrollApprove(founder, begin.code, joiner.memberHex(), joiner.deviceHex(), certHash, nonce, presenceSig)
        assertEquals("approved", client.enrollStatus(begin.code).status)
        return joiner.copy(enrolled = true)
    }

    @Test
    fun dec7BatchAgainstScratchNode() {
        val baseUrl = System.getenv("TW_LIVE_BASE_URL")
        assumeTrue("TW_LIVE_BASE_URL not set; skipping live check", !baseUrl.isNullOrBlank())
        val client = NodeClient(baseUrl!!)
        val (fresh, count) = client.setupStatus()
        assertTrue("scratch node must start fresh (fresh=$fresh count=$count)", fresh && count == 0)
        val founder = Identity.generate("Founder")
        val (recoveryPub, _) = Crypto.generateEd25519Keypair()
        client.setupFounder(founder, recoveryPub)
        val kid = enroll(client, founder, "Kid")
        val now = System.currentTimeMillis() / 1000

        // --- Announcements (179): parent posts, member reads, non-parent refused ---
        client.submitAnnouncement(founder, Announcements.buildEnvelope(founder, "Dinner at six", now))
        val anns = client.announcements(kid).rows
        assertTrue("kid should read announcement, got $anns", anns.any { it.text == "Dinner at six" })
        try {
            client.submitAnnouncement(kid, Announcements.buildEnvelope(kid, "kid shout", now + 1))
            fail("non-parent announcement must be refused")
        } catch (e: NodeHttpException) {
            assertTrue("non-parent announce refused with 4xx, got ${e.statusCode}", e.statusCode in 400..499)
        }
        println("DEC7 announcements OK count=${anns.size}")

        // --- Backup keys: register, read, bless a replacement device, delete ---
        val (backupPub, backupSeed) = Crypto.generateEd25519Keypair()
        val reg = BackupKeyRegistration.make(kid, backupPub, now + 2)
        val afterReg = client.registerBackupKey(kid, reg)
        assertTrue("backup key should be registered", afterReg.isRegistered)
        assertEquals(Hex.encode(backupPub), afterReg.backupPubkey?.lowercase())
        val fetched = client.getBackupKey(founder, kid.memberHex())
        assertEquals(Hex.encode(backupPub), fetched.backupPubkey?.lowercase())
        val (newDevicePub, _) = Crypto.generateEd25519Keypair()
        val blessing = BackupBlessing.make(kid.memberPubkey, newDevicePub, "android", now + 3, backupSeed)
        val approved = client.backupApprove(blessing)
        println("DEC7 backup approve status=${approved.status}")
        val devicesAfterBless = client.listDevices(kid, kid.memberHex())
        assertTrue(
            "blessed device should be listed, got $devicesAfterBless",
            devicesAfterBless.any { it.devicePubkey.equals(Hex.encode(newDevicePub), ignoreCase = true) },
        )
        client.deleteBackupKey(kid)
        println("DEC7 backup keys OK")

        // --- Messaging gaps route: conversations list reflects DM traffic ---
        val hello = Chat.buildDirectMessage(founder, kid.memberPubkey, "monitoring hello", now + 4)
        client.submitMessage(founder, hello)
        val reply = Chat.buildDirectMessage(kid, founder.memberPubkey, "monitoring reply", now + 5)
        client.submitMessage(kid, reply)
        val convs = client.conversations(founder, founder.memberHex())
        assertTrue("conversations should list kid, got $convs", convs.any { Hex.encode(it.partnerPubkey).equals(kid.memberHex(), ignoreCase = true) })
        println("DEC7 conversations OK count=${convs.size}")

        // Group traffic so monitoring has a conversation to surface (DMs carry no group_id).
        val users = client.users(founder)
        val group = client.createGroup(founder, "Living Room", users.map { it.pubkeyHex })
        val groupId = Hex.decode(group.groupIdHex)
        val founderSessions = GroupSessions(founder); val kidSessions = GroupSessions(kid)
        val (session, root) = founderSessions.createOwn(groupId)
        val recipients = client.groupShareRecipients(founder, group.groupIdHex)
        for ((mHex, dHex) in recipients.devices) {
            client.submitContent(founder, Chat.buildShareEnvelope(founder, Hex.decode(mHex), Hex.decode(dHex), groupId, session.sessionId, root, now + 6))
        }
        val shares = client.contentRecent(kid, kid.deviceHex(), ContentTypes.GROUP_KEY_SHARE, 200)
        var accepted = 0
        for (f in shares) { if (kidSessions.acceptShare(f.envelope) != null) accepted++ }
        assertTrue("kid should accept a share", accepted >= 1)
        val gmsg = Chat.buildSessionMessage(founder, session, users.map { Hex.decode(it.pubkeyHex) }, "hello monitored group", now + 7)
        client.submitMessage(founder, gmsg)

        // --- Monitoring view: enable, set full visibility, read all four replies ---
        assertTrue(client.setFamilyMonitoring(founder, true).enabled)
        client.setFamilyVisibility(founder, kid.memberHex(), VisibilityLevel.FULL, true)
        val mConvs = client.monitoringConversations(founder, kid.memberHex())
        assertTrue("monitoring conversations should not be empty", mConvs.conversations.isNotEmpty())
        val mMsgs = client.monitoringMessages(founder, kid.memberHex(), 20)
        assertTrue("monitoring messages should not be empty", mMsgs.messages.isNotEmpty())
        val mFlags = client.monitoringFlags(founder, kid.memberHex())
        println("DEC7 monitoring conversations=${mConvs.conversations.size} messages=${mMsgs.messages.size} flags=${mFlags.flags.size} level=${mConvs.level}")
        val chat = MonitoringChat.Group(mConvs.conversations.first().groupId)
        val thread = client.monitoringThread(founder, kid.memberHex(), chat, 20, null)
        assertTrue("monitoring thread should not be empty", thread.messages.isNotEmpty())
        println("DEC7 monitoring thread OK count=${thread.messages.size}")

        // --- Photos (165 announce + PUT + 184 post + 176 comment): runs last ---
        val imageBytes = ByteArray(2048) { i -> ((i * 13 + 5) % 253).toByte() }
        val blobHex = Hex.encode(Crypto.sha256(imageBytes))
        client.submitContent(founder, Photos.buildBlobAnnouncementEnvelope(founder, imageBytes, "photo", "proof.jpg", now + 10))
        client.putBlob(founder, blobHex, imageBytes)
        client.submitPhotoPost(founder, Photos.buildPhotoPostEnvelope(founder, blobHex, "hello wall", now + 11))
        val posts = client.photoPosts(kid)
        assertTrue("kid should read photo post, got $posts", posts.any { it.caption == "hello wall" })
        client.submitPhotoComment(kid, Photos.buildPhotoCommentEnvelope(kid, blobHex, "nice photo", now + 12))
        val comments = client.photoComments(founder, blobHex, 0)
        assertTrue("founder should read photo comment, got $comments", comments.any { it.text == "nice photo" })
        println("DEC7 photos OK posts=${posts.size} comments=${comments.size}")
    }
}
