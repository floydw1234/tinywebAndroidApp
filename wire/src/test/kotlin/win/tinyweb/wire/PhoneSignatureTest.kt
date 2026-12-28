package win.tinyweb.wire

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** The phone's own signature beside the person's, which lets the box shut one phone out. */
class PhoneSignatureTest {
    private class Asked(val method: String, val target: String, val headers: Map<String, String>, val body: ByteArray)

    /** Answers every request with [reply] and keeps what was asked. */
    private class Box(val status: String = "200 OK", val reply: String = "{}") {
        val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${socket.localPort}"
        val asked = CopyOnWriteArrayList<Asked>()

        init {
            thread(isDaemon = true) {
                while (!socket.isClosed) {
                    try {
                        socket.accept().use { client ->
                            val input = client.getInputStream().buffered()
                            fun line(): String {
                                val out = StringBuilder()
                                while (true) {
                                    val c = input.read()
                                    if (c < 0 || c == '\n'.code) return out.toString().trimEnd('\r')
                                    out.append(c.toChar())
                                }
                            }
                            val first = line().split(" ")
                            val headers = generateSequence { line().ifEmpty { null } }
                                .associate { it.substringBefore(":").lowercase() to it.substringAfter(":").trim() }
                            val body = ByteArray(headers["content-length"]?.toInt() ?: 0) { input.read().toByte() }
                            asked.add(Asked(first[0], first[1], headers, body))
                            client.getOutputStream().apply {
                                write("HTTP/1.1 $status\r\nContent-Length: ${reply.length}\r\nConnection: close\r\n\r\n$reply".toByteArray())
                                flush()
                            }
                        }
                    } catch (e: Exception) {
                        return@thread
                    }
                }
            }
        }
    }

    private val me = Identity.generate("Will", "Pixel")

    /** What the box checks: the person's signature over the request, then the phone's over that and the dataset. */
    private fun assertBothSigned(asked: Asked, path: String, query: String, dataset: String) {
        val digest = Digests.requestDigest(
            asked.method, path, query, asked.headers.getValue("x-timestamp"), me.memberPubkey, asked.body,
            Hex.decode(asked.headers.getValue("x-nonce")),
        )
        assertTrue(Crypto.ed25519Verify(Hex.decode(asked.headers.getValue("x-signature")), digest, me.memberPubkey))
        assertEquals(me.deviceHex(), asked.headers["x-device-pubkey"])
        val proof = Hex.decode(asked.headers.getValue("x-device-signature"))
        assertEquals(64, proof.size)
        assertTrue(Crypto.ed25519Verify(proof, Digests.phoneDigest(digest, me.devicePubkey, dataset), me.devicePubkey))
        assertFalse(Crypto.ed25519Verify(proof, Digests.phoneDigest(digest, me.devicePubkey, "$dataset/x"), me.devicePubkey))
    }

    @Test
    fun theKnownAnswerOfTheBox() {
        val person = ByteArray(32) { 0x11 }
        val phone = ByteArray(32) { 0x22 }
        val digest = Digests.requestDigest(
            "POST", "/messages/submit", "", "1798490000", person, "hello".toByteArray(), ByteArray(16) { it.toByte() },
        )
        assertEquals("b22655e8fd17198772d19831182704ade095c2dc0d398c6f56f518efc4ad211e", Hex.encode(digest))
        assertEquals("8853845e447237e4c6e7bbac674440eec6c99bfa47a49109440ced5c277c36d9", Hex.encode(Digests.phoneDigest(digest, phone, "")))
        assertEquals("f5ef2a44eea2ed98c65b937c04d9eb85ba6cc9bfaca6eecb0e15b439a84a2da4", Hex.encode(Digests.phoneDigest(digest, phone, "/d/hood")))
    }

    @Test
    fun theDatasetIsWhatTheAddressNamesHoweverTheBoxIsReached() {
        for (own in listOf(
            "https://home.example", " https://home.example:8000/ ", "https://home.example/api", "https://home.example/api/",
            "https://d/hood", "https://home.example/d", "https://home.example/d/",
        )) assertEquals(own, "", NodeClient.datasetPath(own))
        for (hood in listOf(
            "https://home.example/d/hood", "https://tinyweb-1a2b3c4d5e6f.local:8000/d/hood/",
            "https://home.example/api/d/hood", "https://home.example/api/d/hood/",
        )) assertEquals(hood, "/d/hood", NodeClient.datasetPath(hood))
        // The box compares the name as it stood in the address: nothing is decoded.
        assertEquals("/d/our%20street", NodeClient.datasetPath("https://home.example/d/our%20street"))
    }

    @Test
    fun everySignedRequestCarriesThePhonesProof() {
        val box = Box()
        NodeClient(box.url).familyRoles(me)
        NodeClient(box.url).getBackupKey(me, me.memberHex())
        NodeClient(box.url).removeFamilyMember(me, "ab".repeat(32))
        NodeClient(box.url).putBlob(me, "cd".repeat(32), ByteArray(70_000) { it.toByte() })
        NodeClient("${box.url}/d/hood/").familyRoles(me)
        NodeClient("${box.url}/api").familyRoles(me)
        NodeClient("${box.url}/api/d/hood").putBlob(me, "cd".repeat(32), ByteArray(3))
        box.socket.close()
        assertBothSigned(box.asked[0], "/family/roles", "", "")
        assertBothSigned(box.asked[1], "/members/backup-key", "member=${me.memberHex()}", "")
        assertBothSigned(box.asked[2], "/family/remove", "", "")
        assertBothSigned(box.asked[3], "/blobs/${"cd".repeat(32)}", "", "")
        assertEquals("/d/hood/family/roles", box.asked[4].target)
        assertBothSigned(box.asked[4], "/family/roles", "", "/d/hood")
        assertEquals("/api/family/roles", box.asked[5].target)
        assertBothSigned(box.asked[5], "/family/roles", "", "")
        assertBothSigned(box.asked[6], "/blobs/${"cd".repeat(32)}", "", "/d/hood")
    }

    @Test
    fun anUnsignedRequestNamesNoPhone() {
        val box = Box()
        NodeClient(box.url).nodeInfo()
        box.socket.close()
        assertNull(box.asked.single().headers["x-device-pubkey"])
        assertNull(box.asked.single().headers["x-user-pubkey"])
    }

    @Test
    fun clearingSomeonesBackupNamesThemAndNotTheCaller() {
        val box = Box()
        val other = "AB".repeat(32)
        NodeClient(box.url).clearBackupKey(me, other)
        box.socket.close()
        assertEquals("DELETE", box.asked.single().method)
        assertEquals("/members/backup-key?member=${other.lowercase()}", box.asked.single().target)
        assertBothSigned(box.asked.single(), "/members/backup-key", "member=${other.lowercase()}", "")
    }

    @Test
    fun aPhoneThatWasTakenOffIsToldSo() {
        val box = Box("401 Unauthorized", """{"error":"This phone's access was taken away"}""")
        val error = runCatching { NodeClient(box.url).familyRoles(me) }.exceptionOrNull()
        box.socket.close()
        assertEquals(HumanError.PHONE_TAKEN_OFF, HumanError.forThrowable(error))
        assertEquals(HumanError.PHONE_TAKEN_OFF, RefreshRetry.bannerText(listOf("chores" to java.io.IOException("x"), "events" to error)))
        assertFalse(RefreshRetry.isRefreshRetryable(error, idempotent = true))
        assertEquals(
            HumanError.PHONE_NEEDS_UPDATE,
            HumanError.forHttp(401, """{"error":"Update Tinyweb on this phone to keep using it"}"""),
        )
    }

    @Test
    fun otherRefusalsKeepTheirWords() {
        assertEquals(HumanError.NOT_A_MEMBER, HumanError.forHttp(401, """{"error":"Invalid signature"}"""))
        val gone = NodeHttpException("events", 404, "{}")
        assertEquals(
            "Some things could not be loaded: events (not found). Pull to refresh to try again.",
            RefreshRetry.bannerText(listOf("events" to gone)),
        )
    }

    @Test
    fun aRevokeSaysWhenTheirLastBackupWasMade() {
        val with = FamilyAdmin.parseRevokeDeviceResult("""{"status":"revoked","member_pubkey":"aa","device_pubkey":"bb","backup_key_updated_at":1798490000}""")
        assertEquals(1798490000L, with.backupKeyUpdatedAt)
        assertNull(FamilyAdmin.parseRevokeDeviceResult("""{"status":"revoked","backup_key_updated_at":null}""").backupKeyUpdatedAt)
        assertNull(FamilyAdmin.parseRevokeDeviceResult("""{"status":"revoked"}""").backupKeyUpdatedAt)
        assertArrayEquals(arrayOf(true), arrayOf(FamilyAdmin.parseRevokeDeviceResult("""{"status":"already_revoked"}""").isAlreadyRevoked))
    }
}
