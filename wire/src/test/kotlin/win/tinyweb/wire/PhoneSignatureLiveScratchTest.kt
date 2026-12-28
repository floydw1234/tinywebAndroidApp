package win.tinyweb.wire

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/**
 * Taking a phone off, against a SCRATCH box only: TW_LIVE_BASE_URL without
 * `/api`, and TW_LIVE_TLS_PIN with its certificate's SHA-256. The box must be
 * fresh, check which phone asks, and be started with TINYWEB_SETUP_CODE=off
 * and a --bench-dir (only a box that serves pages answers under `/api`).
 * Never point this at a real box.
 */
class PhoneSignatureLiveScratchTest {
    private val pin = System.getenv("TW_LIVE_TLS_PIN")
    private fun client(base: String) = NodeClient(base, "", pin)

    private fun refusal(work: () -> Unit): NodeHttpException? =
        runCatching(work).exceptionOrNull().let { if (it == null) null else it as? NodeHttpException ?: throw it }

    /** The same request as an app from before the phone's proof, or with a proof for another [dataset]. */
    private fun askRoles(base: String, who: Identity, dataset: String?): Int {
        val headers = who.signedHeaders("GET", "/family/roles", "", System.currentTimeMillis() / 1000, dataset = dataset.orEmpty())
        val conn = URL("$base/family/roles").openConnection() as HttpURLConnection
        if (conn is HttpsURLConnection) NodeTlsPin.apply(conn, pin, conn.url.host)
        for ((k, v) in headers) if (dataset != null || !k.startsWith("X-Device")) conn.setRequestProperty(k, v)
        return conn.responseCode
    }

    private fun letIn(client: NodeClient, founder: Identity, phone: Identity) {
        val begin = client.enrollBegin(phone)
        val pending = client.enrollPending(founder, begin.code)
        val (nonce, _) = client.presenceChallenge(founder, begin.code)
        val sig = client.presenceSign(phone, nonce, begin.code, founder.deviceHex())
        client.enrollApprove(founder, begin.code, phone.memberHex(), phone.deviceHex(), pending.certHashHex!!, nonce, sig)
        assertEquals("approved", client.enrollStatus(begin.code).status)
    }

    private fun anotherPhoneOf(who: Identity): Identity {
        val (pub, sec) = Crypto.generateEd25519Keypair()
        return who.copy(devicePubkey = pub, deviceSecret = sec, deviceLabel = "second")
    }

    /** Sets up another phone from a backup file, as the app does. */
    private fun fromBackup(client: NodeClient, phone: Identity, backupSec: ByteArray) {
        client.backupApprove(BackupBlessing.make(phone.memberPubkey, phone.devicePubkey, phone.deviceLabel, System.currentTimeMillis() / 1000, backupSec))
    }

    private fun backup(client: NodeClient, who: Identity): ByteArray {
        val keys = Crypto.generateEd25519Keypair()
        client.registerBackupKey(who, BackupKeyRegistration.make(who, keys.first, System.currentTimeMillis() / 1000))
        return keys.second
    }

    @Test
    fun aPhoneThatIsTakenOffIsShutOutAndTheOthersAreNot() {
        val base = System.getenv("TW_LIVE_BASE_URL")
        assumeTrue("TW_LIVE_BASE_URL not set; skipping live check", !base.isNullOrBlank())
        val root = base!!.trimEnd('/')
        val client = client(root)
        assertTrue("scratch box must start fresh", client.setupStatus().first)
        val founder = Identity.generate("Founder")
        client.setupFounder(founder, Crypto.generateEd25519Keypair().first)
        val kid = Identity.generate("Kid")
        letIn(client, founder, kid)
        val hood = client.foundNeighborhood(
            founder,
            NeighborhoodFounding.foundBody(
                founder, "Our street", NeighborhoodFounding.familyId(client, founder, System.currentTimeMillis() / 1000),
                client.nodeInfo().nodePubkey!!, System.currentTimeMillis() / 1000,
            ),
        ).dataset

        // Every way of reaching the box, for reading and for sending a file.
        val file = ByteArray(5_000) { it.toByte() }
        val id = Hex.encode(Crypto.sha256(file))
        client.submitContent(kid, Photos.buildBlobAnnouncementEnvelope(kid, file, "photo", "a.jpg", System.currentTimeMillis() / 1000))
        for (at in listOf(root, "$root/", "$root/api", "$root/api/")) {
            assertEquals(at, 2, client(at).familyRoles(founder).size)
            client(at).putBlob(kid, id, file)
            assertArrayEquals(at, file, client(at).getBlob(founder, id))
        }
        for (at in listOf("$root/d/$hood", "$root/api/d/$hood", "$root/api/d/$hood/")) {
            assertNotNull(at, client(at).householdConfigFull(founder))
            assertTrue(at, client(at).neighborhoodMembers(founder).members.isNotEmpty())
        }
        // A proof for another dataset is refused, never overlooked.
        assertEquals(200, askRoles(root, founder, ""))
        assertEquals(401, askRoles("$root/api", founder, "/api"))
        assertEquals(401, askRoles(root, founder, "/d/$hood"))

        // The kid gets a second phone, then loses the first.
        val backupSec = backup(client, kid)
        val second = anotherPhoneOf(kid)
        fromBackup(client, second, backupSec)
        assertEquals(2, client.familyRoles(second).size)
        val taken = client.revokeDevice(founder, kid.memberHex(), kid.deviceHex())
        assertNotNull("the box says there is a backup", taken.backupKeyUpdatedAt)
        for (at in listOf(root, "$root/api", "$root/d/$hood", "$root/api/d/$hood")) {
            val no = refusal { client(at).familyRoles(kid) }
            assertEquals(at, HumanError.PHONE_TAKEN_OFF, HumanError.forThrowable(no))
        }
        // Only the status: this JVM keeps back the body of a 401 to a streamed upload.
        assertEquals(401, refusal { client.putBlob(kid, id, file) }?.statusCode)
        assertEquals("the other phone goes on", 2, client.familyRoles(second).size)
        assertEquals("leaving the proof out does not help", 401, askRoles(root, kid, null))

        // The backup could still bring them back, until it is cleared.
        client.clearBackupKey(founder, kid.memberHex())
        assertTrue(refusal { fromBackup(client, anotherPhoneOf(kid), backupSec) }!!.statusCode in 400..499)
        assertEquals(2, client.familyRoles(second).size)

        // The founder takes off a phone of their own, never the one in hand.
        val ownSec = backup(client, founder)
        val foundersOther = anotherPhoneOf(founder)
        fromBackup(client, foundersOther, ownSec)
        assertEquals(2, client.familyRoles(foundersOther).size)
        assertTrue(Capability.REVOKE_DEVICES in client.familyRoles(founder).first { it.memberHex.equals(founder.memberHex(), true) }.can)
        val inHand = refusal { client.revokeDevice(founder, founder.memberHex(), founder.deviceHex()) }
        assertEquals(403, inHand?.statusCode)
        assertEquals("phone_in_hand", NodeClient.extractJsonString(inHand!!.responseBody, "code"))
        client.revokeDevice(founder, founder.memberHex(), foundersOther.deviceHex())
        assertEquals(HumanError.PHONE_TAKEN_OFF, HumanError.forThrowable(refusal { client.familyRoles(foundersOther) }))
        assertNull(refusal { client.familyRoles(founder) })
    }
}
