package win.tinyweb.wire

import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Paths
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/** Remote invites: field-for-field vs api.rs + identity.rs vectors (same vectors as iOS RemoteInviteTests). */
class RemoteInviteTest {

    private val founderHex = "aa".repeat(32)
    private val sponsorHex = "ee".repeat(32)

    // -- Crypto vectors (computed independently with python3 hashlib) --

    @Test
    fun wordKeyAndVerifierVectors() {
        val invite = Hex.decode("000102030405060708090a0b0c0d0e0f")
        val key = RemoteInvite.wordKey(invite, "apple banana cherry")
        assertEquals("5b66c78d72f400ddd4e95f1deef86a1d12f189a911bda044a1b5e93ca034b732", Hex.encode(key))
        assertEquals(
            "11b8ce271c5cb9b26a5252c10a546289a750cf09667eeb9ed17522f635ba1cc1",
            Hex.encode(RemoteInvite.verifierHash(key)),
        )
        val viaWords = RemoteInvite.wordKey("000102030405060708090a0b0c0d0e0f", listOf(" Apple ", "BANANA", "cherry"))
        assertEquals(Hex.encode(key), Hex.encode(viaWords))
    }

    @Test
    fun founderDigestVector() {
        val invite = Hex.decode("000102030405060708090a0b0c0d0e0f")
        val verifier = Hex.decode("11b8ce271c5cb9b26a5252c10a546289a750cf09667eeb9ed17522f635ba1cc1")
        val digest = RemoteInvite.founderDigest(
            invite, "user", ByteArray(32) { 0xAA.toByte() }, "resident", "household-test", 1_700_086_400L, verifier,
        )
        assertEquals("f98373546827d48cf0f00d31dec5c83f8eb0b0285103cb89b60e87f5bbf8ded7", Hex.encode(digest))
        val other = RemoteInvite.founderDigest(
            invite, "fledgling", ByteArray(32) { 0xAA.toByte() }, "helper", "household-test", 1_700_086_400L, verifier,
        )
        assertFalse(Hex.encode(other) == Hex.encode(digest))
    }

    @Test
    fun normalization() {
        assertEquals("apple banana cherry", RemoteInviteWords.normalize("  Apple   BANANA \n cherry "))
        assertEquals("one two three", RemoteInviteWords.normalize(listOf(" One", "TWO ", " three ")))
        assertEquals("", RemoteInviteWords.normalize(""))
        // Capitals, commas and extra spaces don't count; the word key comes out the same.
        assertEquals("apple banana cherry", RemoteInviteWords.normalize("Apple, Banana,cherry,"))
        assertEquals(listOf("apple", "banana", "cherry"), RemoteInviteWords.split(" APPLE ,  banana\tCherry "))
        val id = "000102030405060708090a0b0c0d0e0f"
        assertArrayEquals(
            RemoteInvite.wordKey(id, listOf("apple", "banana", "cherry")),
            RemoteInvite.wordKey(id, listOf("Apple,", "BANANA", " cherry")),
        )
    }

    @Test
    fun wordListResource() {
        val list = RemoteInviteWords.wordList
        assertEquals(816, list.size)
        assertEquals(816, list.toSet().size)
        assertEquals("ability", list.first())
        assertEquals("zoo", list.last())
        for (word in list) assertTrue("bad word: $word", word.matches(Regex("^[a-z]{2,8}$")))
        for (odd in listOf("aal", "tambuki")) assertFalse(odd in list)
        // The very file the iPhone uses: one word per line, in order, a newline at the end.
        val bytes = RemoteInviteWords::class.java.getResourceAsStream("/remote-words.txt")!!.readBytes()
        assertEquals("b7a35def5f54d75d1dd6fbfd0175b3731ef3755d378727d0b6c0dd2aeacf42c8", Hex.encode(Crypto.sha256(bytes)))
        assertEquals(3, RemoteInviteWords.pick(list, listOf(0, 1, 2)).size)
        assertEquals(3, RemoteInviteWords.pickThree().size)
    }

    @Test
    fun sealUnsealRoundTripIvPrepended() {
        val invite = Hex.decode("000102030405060708090a0b0c0d0e0f")
        val key = RemoteInvite.wordKey(invite, "apple banana cherry")
        val payload = RemoteSealedPayload(
            inviteId = Hex.encode(invite), householdId = "household-test",
            role = "user", membershipKind = "resident",
            sponsor = "a".repeat(64), issuer = "b".repeat(64),
            expiresAt = 1_700_086_400L, signature = "c".repeat(128),
        )
        val iv = ByteArray(12) { 0x07 }
        val sealed = RemoteInvite.seal(payload, key, iv)
        assertFalse(sealed.contains("=")); assertFalse(sealed.contains("+")); assertFalse(sealed.contains("/"))
        val wire = RemoteInvite.base64UrlDecode(sealed)!!
        assertTrue(wire.copyOfRange(0, 12).contentEquals(iv))
        assertTrue(wire.size > 12 + 16)
        assertEquals(payload, RemoteInvite.unseal(sealed, key))
        val wrong = RemoteInvite.wordKey(invite, "wrong words here")
        try {
            RemoteInvite.unseal(sealed, wrong)
            fail("wrong words must not unseal")
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun unsealsPythonAesGcmVector() {
        // Sealed outside this code (python cryptography AESGCM, IV 0x07 x12, same payload as above).
        val sealed = "BwcHBwcHBwcHBwcHMRHJuUWXciE0sDI3CKuBHlFqflbyddAKbGAdu-9f5w4YGE_jnnMx0VnhVguK5FqBxNEIJJ4rfTkrfABKGGfLW3yBqQt5RJGczcODbyaVTs7Gx5HqfMUfwVteOW0_q9EGIUcE1b6bjGeywwm0ZBNVmm7wwqpAUhuhcFKiUamUMnOOKIagM1w0NNUddFvGPUBHAqbCF1_pZUyFMi8gSyKWrsRyFH2po2EMUytn-vdIdZWtBlKhnoDG18DRE9SY1YtT4WyyPv30AQ9an8i1XLjpoSqxkrpTf-kKqlM80UJWcgDJv8l2pXlp6pp5Jp81gUl8PQxP3vFt9YmF5vnqEuS84KZDK2JK16uLge346HODBRNukIeg1tYp4tXQNTf6wqMxK5qHFoXDmGwTkOr_iCI104KF0zMKEBJNTowbo_ic4fhKVFUi3JYBfNFPfMHV8G0KZZjpx8W4wjamWW22g8JXYQKtRPEwPEELvVpxu_tkOPoQUkKT6WzXbSYxm3sMNd7W3KSXuQbR5hnxkZrgIY32CSUaX_Phq6hXMe9G6WXMQhU-Aay66ZkIRoA3Yjdn7TFry18x6vrNln1Cvafpl8vuGOPKZljCnEg72IUisW_-qeEo"
        val invite = Hex.decode("000102030405060708090a0b0c0d0e0f")
        val key = RemoteInvite.wordKey(invite, "apple banana cherry")
        val opened = RemoteInvite.unseal(sealed, key)
        assertEquals("household-test", opened.householdId)
        assertEquals("user", opened.role)
        assertEquals(1_700_086_400L, opened.expiresAt)
    }

    @Test
    fun linkBuildParse() {
        val id = "000102030405060708090a0b0c0d0e0f"
        // The box's own address, with /join at its root, whatever path the phone uses for it.
        val link = RemoteInviteLinkCodec.buildLink("https://box.example/api/", id)
        assertEquals("https://box.example/join#$id", link)
        assertEquals("https://box.example:8443/join#$id", RemoteInviteLinkCodec.buildLink("https://box.example:8443", id))
        val parsed = RemoteInviteLinkCodec.parse(link)
        assertEquals(RemoteInviteLink("https://box.example", id), parsed)
        assertEquals(parsed, RemoteInviteLinkCodec.parse("  $link  "))
        assertEquals(parsed, RemoteInviteLinkCodec.parse("https://box.example/join/#${id.uppercase()}"))
        // tinyweb://join, for https boxes only.
        assertEquals(parsed, RemoteInviteLinkCodec.parse("tinyweb://join?box=https%3A%2F%2Fbox.example&invite=$id"))
        // Old links still read; the sealed part is not needed.
        assertEquals(RemoteInviteLink("https://box.example/api", id), RemoteInviteLinkCodec.parse("https://box.example/api#/remote/$id/abc_DEF-123"))
        for (bad in listOf(
            "https://example.com/hello", "", "https://box.example/api#/remote/nothex/abc",
            "https://box.example/join#${id.drop(2)}", "https://box.example/join", "https://box.example/joined#$id",
            "tinyweb://join?box=http%3A%2F%2Fbox.example&invite=$id", "tinyweb://join?box=https%3A%2F%2Fbox.example%2Fapi&invite=$id",
            "tinyweb://join?box=https%3A%2F%2Fbox.example", "tinyweb://other?box=https%3A%2F%2Fbox.example&invite=$id",
        )) {
            try { RemoteInviteLinkCodec.parse(bad); fail("bad link must throw: $bad") } catch (e: IllegalArgumentException) { }
        }
    }

    @Test
    fun theBoxsRefusalsInPlainWords() {
        val ask = "Ask the person who invited you for a new link."
        assertEquals("This invite has already been used. $ask", RemoteInviteRefusal.plain("Remote invite already used"))
        assertEquals("This invite was cancelled. $ask", RemoteInviteRefusal.plain("Remote invite cancelled"))
        assertEquals("This invite has expired: invites last 24 hours. $ask", RemoteInviteRefusal.plain("Remote invite expired"))
        assertEquals("This invite no longer works: the words were wrong too many times. $ask",
            RemoteInviteRefusal.plain("Remote invite burned after too many failed attempts; ask the founder to reissue"))
        assertEquals("This invite no longer works: the words were wrong too many times. $ask",
            RemoteInviteRefusal.plain("Wrong invite words. This invite has been burned after 5 failed attempts; ask the founder to reissue."))
        assertEquals("Those aren't the right words. Check them with the person who invited you. (2 of 5 tries used)",
            RemoteInviteRefusal.plain("Wrong invite words (failed attempt 2 of 5)."))
        assertEquals("Something new", RemoteInviteRefusal.plain(" Something new "))
    }

    @Test
    fun wordsNeverTravelInLink() {
        val founder = Identity.generate("Founder")
        val prepared = RemoteInvite.prepareInvite(
            founder, "user", "resident", null, founder.memberHex(), "https://box.example/api",
            nowSeconds = 1_700_000_000L, words = listOf("apple", "banana", "cherry"),
        )
        for (word in prepared.words) assertFalse(prepared.link.contains(word))
        assertEquals("https://box.example/join#${prepared.inviteIdHex}", prepared.link)
        assertFalse(prepared.body.contains("apple"))
        // The sealed payload unseals only with the word key.
        val key = RemoteInvite.wordKey(prepared.inviteIdHex, prepared.words)
        val opened = RemoteInvite.unseal(prepared.sealedPayload, key)
        assertEquals(prepared.inviteIdHex, opened.inviteId)
        assertEquals("user", opened.role)
    }

    // -- Bodies / parsers vs api.rs --

    @Test
    fun remoteAddBodyAndParse() {
        assertEquals("""{"enabled":true}""", RemoteInvite.remoteAddPutBody(true))
        assertEquals("""{"enabled":false}""", RemoteInvite.remoteAddPutBody(false))
        val on = RemoteInvite.parseRemoteAdd("""{"enabled":true,"set_by":"$founderHex","updated_at":1764800000}""")
        assertTrue(on.enabled); assertEquals(founderHex, on.setBy); assertEquals(1764800000L, on.updatedAt)
        val off = RemoteInvite.parseRemoteAdd("""{"enabled":false,"set_by":null,"updated_at":0}""")
        assertFalse(off.enabled); assertNull(off.setBy)
    }

    @Test
    fun issueBodyOmitsSponsorForNonFledgling() {
        val body = RemoteInvite.remoteInviteIssueBody(
            "00".repeat(16), "user", "resident", sponsorHex, 1L, "aa", "h", "bb", "cc",
        )
        assertFalse(body.contains("fledgling_sponsor_member_pubkey"))
        assertTrue(body.contains("\"sealed_payload\":\"cc\""))
        val fledgling = RemoteInvite.remoteInviteIssueBody(
            "00".repeat(16), "fledgling", "resident", sponsorHex, 1L, "aa", "h", "bb", "cc",
        )
        assertTrue(fledgling.contains("\"fledgling_sponsor_member_pubkey\":\"$sponsorHex\""))
    }

    @Test
    fun statusParsesWrapperAndNullInvite() {
        // GET reply shape from handle_remote_invite_get / remote_invite_json.
        val json = """{"invite":{"invite_id":"${"00".repeat(16)}","issuer":"$founderHex","role":"user","sponsor":"$founderHex","membership_kind":"resident","household_id":"$founderHex","expires_at":1700086400,"created_at":1700000000,"signature":"${"c".repeat(128)}","sealed_payload":"abc_DEF-123","failed_attempts":2,"failed_attempts_max":5,"status":"pending","used_at":null},"remote_add_enabled":true,"remote_used_last_24h":1,"remote_per_day_max":3,"household_id":"$founderHex"}"""
        val status = RemoteInvite.parseRemoteInviteStatus(json)
        assertTrue(status.hasInvite)
        assertEquals(2, status.invite!!.failedAttempts)
        assertEquals(5, status.invite!!.failedAttemptsMax)
        assertEquals("abc_DEF-123", status.invite!!.sealedPayload)
        assertTrue(status.remoteAddEnabled)
        assertEquals(1, status.remoteUsedLast24h)
        assertEquals(3, status.remotePerDayMax)
        assertEquals(founderHex, status.householdId)
        val none = RemoteInvite.parseRemoteInviteStatus(
            """{"invite":null,"remote_add_enabled":false,"remote_used_last_24h":0,"remote_per_day_max":3,"household_id":"$founderHex"}""",
        )
        assertFalse(none.hasInvite); assertNull(none.invite)
    }

    @Test
    fun cancelAndRedeemShapes() {
        assertEquals("""{"invite_id":"${"ab".repeat(16)}"}""", RemoteInvite.remoteInviteCancelBody("AB".repeat(16)))
        val cancelled = RemoteInvite.parseRemoteInviteCancel("""{"status":"cancelled","invite_id":"${"ab".repeat(16)}"}""")
        assertEquals("cancelled", cancelled.status)
        val body = RemoteInvite.remoteRedeemBody("00".repeat(16), "ab".repeat(32), founderHex, sponsorHex, " Alex ", "1234")
        assertTrue(body.contains("\"display_name\":\"Alex\""))
        assertTrue(body.contains("\"device_cert\":\"1234\""))
        assertTrue(body.contains("\"word_key\":\"${"ab".repeat(32)}\""))
        val result = RemoteInvite.parseRemoteRedeemResult(
            """{"status":"enrolled","member_pubkey":"$founderHex","device_pubkey":"$sponsorHex","role":"user","membership_kind":"resident","sponsor":"$founderHex","household_id":"h1","remote":true,"remote_added":true}""",
        )
        assertTrue(result.isEnrolled); assertTrue(result.remoteAdded); assertEquals("h1", result.householdId)
        assertFalse("an older box does not say", result.parentsReadChats)
        assertTrue(RemoteInvite.parseRemoteRedeemResult("""{"parents_read_chats":true,"status":"enrolled"}""").parentsReadChats)
        assertFalse(RemoteInvite.parseRemoteRedeemResult("""{"parents_read_chats":null,"status":"enrolled"}""").parentsReadChats)
    }

    @Test
    fun prepareInviteRefusesBadPicksViaEnrollApproval() {
        // CL-4: sponsorless/helper fledglings are refused by the one wire
        // validator, before any invite is sealed or signed.
        val founder = Identity.generate("Founder")
        try {
            RemoteInvite.prepareInvite(
                founder, "fledgling", "resident", null, founder.memberHex(),
                "https://box.example/api", nowSeconds = 1_700_000_000L,
                words = listOf("apple", "banana", "cherry"),
            )
            fail("sponsorless fledgling invite must throw")
        } catch (e: IllegalArgumentException) {
            assertEquals("A fledgling needs a sponsor: pick a sponsor first.", e.message)
        }
        try {
            RemoteInvite.prepareInvite(
                founder, "fledgling", "helper", "ee".repeat(32), founder.memberHex(),
                "https://box.example/api", nowSeconds = 1_700_000_000L,
                words = listOf("apple", "banana", "cherry"),
            )
            fail("helper fledgling invite must throw")
        } catch (e: IllegalArgumentException) {
            assertEquals("Helper members cannot be fledglings.", e.message)
        }
        // roleByte/kindByte delegate to EnrollApproval (unknown now throws).
        assertEquals(EnrollApproval.roleByte("super_user").toInt(), RemoteInvite.roleByte("super_user"))
        assertEquals(EnrollApproval.kindByte("helper").toInt(), RemoteInvite.kindByte("helper"))
    }

    @Test
    fun prepareInviteSignsVerifiableDigest() {
        val founder = Identity.generate("Founder")
        val prepared = RemoteInvite.prepareInvite(
            founder, "fledgling", "resident", sponsorHex, founder.memberHex(),
            "https://box.example/api/", nowSeconds = 1_700_000_000L,
            inviteId = Hex.decode("000102030405060708090a0b0c0d0e0f"),
            words = listOf("apple", "banana", "cherry"), iv = ByteArray(12) { 0x07 },
        )
        assertEquals(1_700_000_000L + RemoteInvite.EXPIRY_SECONDS, prepared.expiresAt)
        assertTrue(prepared.body.contains("\"fledgling_sponsor_member_pubkey\":\"$sponsorHex\""))
        // Signature verifies over the founder digest with the MEMBER key (server verify_remote_invite).
        val key = RemoteInvite.wordKey(prepared.inviteIdHex, prepared.words)
        val verifier = RemoteInvite.verifierHash(key)
        assertTrue(prepared.body.contains("\"verifier_hash\":\"${Hex.encode(verifier)}\""))
        val digest = RemoteInvite.founderDigest(
            Hex.decode(prepared.inviteIdHex), "fledgling", Hex.decode(sponsorHex),
            "resident", founder.memberHex(), prepared.expiresAt, verifier,
        )
        val sig = RemoteInvite.parseSealedPayload(
            RemoteInvite.encodeSealedPayload(RemoteInvite.unseal(prepared.sealedPayload, key)),
        ).signature
        assertTrue(Crypto.ed25519Verify(Hex.decode(sig), digest, founder.memberPubkey))
        assertEquals(prepared.link, RemoteInviteLinkCodec.buildLink("https://box.example/api/", prepared.inviteIdHex))
    }

    @Test
    fun expiryTextIsPlain() {
        assertEquals("This invite has expired.", RemoteInvite.expiryText(100L, 100L))
        assertTrue(RemoteInvite.expiryText(100L + 2 * 3600 + 5 * 60, 100L).contains("2 hours 5 minutes"))
    }

    // -- Client wire over a stub HTTP server --

    private data class Seen(val method: String, val path: String, val body: String, val signature: String?)

    private fun withServer(
        handler: (Seen) -> Pair<Int, String>,
        block: (String, MutableList<Seen>) -> Unit,
    ) {
        val seen = mutableListOf<Seen>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val reqBody = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val entry = Seen(ex.requestMethod, ex.requestURI.path, reqBody, ex.requestHeaders.getFirst("X-Signature"))
            synchronized(seen) { seen.add(entry) }
            val (code, body) = handler(entry)
            val bytes = body.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.set("Content-Type", "application/json")
            ex.sendResponseHeaders(code, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        try { block("http://127.0.0.1:${server.address.port}", seen) } finally { server.stop(0) }
    }

    @Test
    fun clientRemoteAddAndStatusRequestsAreSigned() = withServer(
        handler = { seen ->
            when {
                seen.path.endsWith("/family/remote-add") -> 200 to """{"enabled":true,"set_by":"$founderHex","updated_at":1}"""
                else -> 200 to """{"invite":{"invite_id":"${"00".repeat(16)}","role":"user","membership_kind":"resident","expires_at":1700086400,"failed_attempts":2,"failed_attempts_max":5,"sealed_payload":"abc"},"remote_add_enabled":true,"remote_used_last_24h":0,"remote_per_day_max":3,"household_id":"$founderHex"}"""
            }
        },
    ) { base, seen ->
        val founder = Identity.generate("Founder")
        val client = NodeClient(base)
        assertTrue(client.remoteAdd(founder).enabled)
        val status = client.remoteInviteStatus(founder)
        assertEquals(2, status.invite!!.failedAttempts)
        assertEquals(5, status.invite!!.failedAttemptsMax)
        assertTrue(seen.all { it.method == "GET" })
        assertTrue(seen.all { it.signature != null })
    }

    @Test
    fun clientRedeemRequestIsUnsigned() = withServer(
        handler = { 200 to """{"status":"enrolled","role":"user","membership_kind":"resident","household_id":"h1","remote":true,"remote_added":true}""" },
    ) { base, seen ->
        val joiner = Identity.generate("Alex")
        val result = NodeClient(base).remoteRedeem(joiner, "00".repeat(16), "ab".repeat(32))
        assertTrue(result.isEnrolled); assertEquals("h1", result.householdId)
        assertEquals(1, seen.size)
        assertNull(seen[0].signature)
        assertTrue(seen[0].body.contains("\"invite_id\":\"${"00".repeat(16)}\""))
        assertTrue(seen[0].body.contains("\"display_name\":\"Alex\""))
        assertTrue(seen[0].body.contains("\"device_cert\":"))
    }

    // -- Remote redeem over HTTPS with a self-signed (untrusted) box cert --

    /**
     * Serves `/node/info` and `/enroll/remote-redeem` over HTTPS from a
     * self-signed cert, so every handshake fails system trust. The redeem
     * reply deliberately carries no `tls_cert_sha256`, as the box sends.
     * Hands the block the base URL, the requests seen in order, and the
     * fingerprint of the leaf the server actually presents.
     */
    private fun withHttpsRedeemServer(
        publishedPin: String?,
        block: (String, MutableList<Seen>, String) -> Unit,
    ) {
        val dir = Files.createTempDirectory("tw-redeem-tls-test")
        val ksPath = dir.resolve("server.p12")
        val keytool = Paths.get(System.getProperty("java.home"), "bin", "keytool").toString()
        val gen = ProcessBuilder(
            keytool, "-genkeypair", "-alias", "server", "-keyalg", "RSA", "-keysize", "2048",
            "-validity", "365", "-dname", "CN=localhost", "-ext", "SAN=dns:localhost,ip:127.0.0.1",
            "-keystore", ksPath.toString(), "-storetype", "PKCS12",
            "-storepass", "changeit", "-keypass", "changeit",
        ).redirectErrorStream(true).start()
        val genOut = gen.inputStream.readBytes().toString(Charsets.UTF_8)
        assertEquals("keytool failed: $genOut", 0, gen.waitFor())
        val ks = KeyStore.getInstance("PKCS12")
        Files.newInputStream(ksPath).use { ks.load(it, "changeit".toCharArray()) }
        val presentedPin = NodeTlsPin.sha256Hex(ks.getCertificate("server") as X509Certificate)
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(ks, "changeit".toCharArray())
        val ssl = SSLContext.getInstance("TLS")
        ssl.init(kmf.keyManagers, null, null)

        val seen = mutableListOf<Seen>()
        val server = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.httpsConfigurator = HttpsConfigurator(ssl)
        server.createContext("/") { ex ->
            val reqBody = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val entry = Seen(ex.requestMethod, ex.requestURI.path, reqBody, ex.requestHeaders.getFirst("X-Signature"))
            synchronized(seen) { seen.add(entry) }
            val (code, body) = when (entry.path) {
                "/node/info" -> 200 to if (publishedPin != null) {
                    """{"status":"healthy","service":"tinyweb","tls_cert_sha256":"$publishedPin"}"""
                } else {
                    """{"status":"healthy","service":"tinyweb","tls_cert_sha256":null}"""
                }
                "/enroll/remote-redeem" ->
                    200 to """{"status":"enrolled","role":"user","membership_kind":"resident","household_id":"h1","remote":true,"remote_added":true}"""
                else -> 404 to """{"error":"not found"}"""
            }
            val bytes = body.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.set("Content-Type", "application/json")
            ex.sendResponseHeaders(code, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            block("https://127.0.0.1:${server.address.port}", seen, presentedPin)
        } finally {
            server.stop(0)
        }
    }

    /** Nothing vouches for this box: the invite and the words' key must not reach it. */
    @Test
    fun joiningAnUnknownCertificateIsRefusedBeforeAnythingIsSent() {
        for (published in listOf("a".repeat(64), null)) withHttpsRedeemServer(published) { base, seen, presentedPin ->
            val client = NodeClient(base, "a-developer-key")
            for (send in listOf<() -> Any>(
                { client.remoteRedeem(Identity.generate("Alex"), "00".repeat(16), "ab".repeat(32)) },
                { client.enrollBegin(Identity.generate("Alex")) },
                { client.setupStatus() },
                { client.users(Identity.generate("Alex")) },
            )) {
                try {
                    send()
                    fail("expected TlsPinException")
                } catch (e: TlsPinException) {
                    assertEquals(NodeTlsPin.UNKNOWN_BOX_MESSAGE, e.message)
                }
            }
            assertEquals(emptyList<Seen>(), seen.toList())
            // The certificate was looked at, and is not learned as this family's.
            assertEquals(presentedPin, client.lastObservedTlsCertSha256)
            assertNull(client.tlsPinFromResponse(null))
        }
    }

    /** A family already on a box with its own certificate keeps working: the saved pin vouches for it. */
    @Test
    fun aSavedPinStillReachesABoxWithItsOwnCertificate() {
        withHttpsRedeemServer("a".repeat(64)) { base, seen, presentedPin ->
            var rotated: String? = null
            val client = NodeClient(base, tlsCertSha256 = presentedPin)
            client.onVerifiedPinRotation = { rotated = it }
            assertTrue(client.remoteRedeem(Identity.generate("Alex"), "00".repeat(16), "ab".repeat(32)).isEnrolled)
            assertEquals(presentedPin, client.requireSetupPin(client.tlsPinFromResponse(null)))
            assertEquals(listOf("/enroll/remote-redeem"), seen.map { it.path })
            assertNull("only a certificate the system trusts may replace a pin", rotated)
            try {
                NodeClient(base, tlsCertSha256 = "b".repeat(64)).setupStatus()
                fail("expected TlsPinException")
            } catch (e: TlsPinException) {
                assertEquals(NodeTlsPin.MISMATCH_PLAIN_MESSAGE, e.message)
            }
            assertEquals(1, seen.size)
        }
    }

    @Test
    fun clientIssueAndCancelAreSigned() = withServer(
        handler = { seen ->
            if (seen.path.endsWith("/cancel")) 200 to """{"status":"cancelled","invite_id":"${"00".repeat(16)}"}"""
            else 200 to """{"invite_id":"${"00".repeat(16)}","role":"user","membership_kind":"resident","expires_at":1700086400,"failed_attempts":0,"failed_attempts_max":5,"status":"pending"}"""
        },
    ) { base, seen ->
        val founder = Identity.generate("Founder")
        val client = NodeClient(base)
        val record = client.issueRemoteInvite(founder, """{"invite_id":"${"00".repeat(16)}"}""")
        assertEquals("pending", record.status)
        assertEquals("cancelled", client.cancelRemoteInvite(founder, "00".repeat(16)).status)
        assertTrue(seen.all { it.signature != null })
        assertTrue(seen[1].body.contains("\"invite_id\":"))
    }
}
