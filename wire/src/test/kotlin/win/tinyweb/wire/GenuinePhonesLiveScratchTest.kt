package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Whose phone is whose, who is calling and the setup code, against a SCRATCH
 * box only: TW_LIVE_BASE_URL, and TW_LIVE_TLS_PIN with its certificate's
 * SHA-256. The box must be fresh and send vouchers; TW_LIVE_SETUP_CODE is the
 * code it shows, when it asks for one. Never point this at a real box.
 */
class GenuinePhonesLiveScratchTest {
    @Test
    fun aRealBoxesVouchersAndCallsHoldUp() {
        val base = System.getenv("TW_LIVE_BASE_URL")
        assumeTrue("TW_LIVE_BASE_URL not set; skipping live check", !base.isNullOrBlank())
        val client = NodeClient(base!!, "", System.getenv("TW_LIVE_TLS_PIN"))
        val now = System.currentTimeMillis() / 1000
        val founder = Identity.generate("Founder")
        val recovery = Crypto.generateEd25519Keypair().first
        val code = System.getenv("TW_LIVE_SETUP_CODE").orEmpty()
        assertEquals(code.isNotEmpty(), client.setupStatus().needsCode)
        if (code.isNotEmpty()) {
            for (wrong in listOf(null, "AAAA-AAAA")) {
                val no = runCatching { client.setupFounder(founder, recovery, wrong) }.exceptionOrNull() as NodeHttpException
                assertEquals("setup_code_needed", NodeClient.extractJsonString(no.responseBody, "code"))
                assertTrue(HumanError.forThrowable(no), HumanError.forThrowable(no).contains("setup code"))
            }
        }
        client.setupFounder(founder, recovery, " ${code.lowercase()} ")

        val kid = Identity.generate("Kid")
        val begin = client.enrollBegin(kid)
        val pending = client.enrollPending(founder, begin.code)
        val (nonce, _) = client.presenceChallenge(founder, begin.code)
        client.enrollApprove(
            founder, begin.code, kid.memberHex(), kid.deviceHex(), pending.certHashHex!!, nonce,
            client.presenceSign(kid, nonce, begin.code, founder.deviceHex()),
        )
        // A second phone, set up from a backup file.
        val (backupPub, backupSec) = Crypto.generateEd25519Keypair()
        client.registerBackupKey(kid, BackupKeyRegistration.make(kid, backupPub, now))
        val (pub, sec) = Crypto.generateEd25519Keypair()
        val second = kid.copy(devicePubkey = pub, deviceSecret = sec, deviceLabel = "second")
        client.backupApprove(BackupBlessing.make(second.memberPubkey, second.devicePubkey, second.deviceLabel, now, backupSec))

        val group = client.groups(founder).first { it.isBulletin }.groupIdHex
        fun kidsPhones() = client.groupShareRecipients(founder, group).also { assertTrue("$it", it.refused.isEmpty()) }
            .devices.filter { it.first.equals(kid.memberHex(), true) }.map { it.second.lowercase() }.toSet()
        val both = setOf(kid.deviceHex(), second.deviceHex())
        assertEquals("every phone comes with its member's signature", both, kidsPhones())
        assertTrue("the box did send vouchers", client.vouching.seen)
        client.clearBackupKey(founder, kid.memberHex())
        assertEquals("nothing says the second one is false", both, kidsPhones())

        // A call, to the first phone; every phone of theirs hears of it.
        val sdp = "v=0\r\na=fingerprint:sha-256 AA:BB\r\ns=\"quotes\" and {\"kind\":\"end\"}\r\n"
        fun call(from: Identity, kind: String, to: Identity) = client.submitContent(
            from, Calls.buildCallSignalEnvelope(from, CallSignal(ByteArray(16) { 7 }, kind, toMemberPubkey = to.memberPubkey, toDevicePubkey = to.devicePubkey, mediaFingerprint = "sha-256 AA:BB", payload = sdp, createdAt = now)),
        )
        call(founder, "invite", kid)
        for (phone in listOf(kid, second)) {
            val invite = NodeClient(base, "", System.getenv("TW_LIVE_TLS_PIN")).callSignals(phone).single()
            assertEquals(listOf("invite", founder.memberHex(), sdp), listOf(invite.kind, invite.fromMemberHex, invite.payload))
            assertNotNull(invite.recordHex)
        }
        call(second, "accept", founder)
        assertEquals(second.deviceHex(), client.callSignals(founder).single().fromDeviceHex)
    }
}
