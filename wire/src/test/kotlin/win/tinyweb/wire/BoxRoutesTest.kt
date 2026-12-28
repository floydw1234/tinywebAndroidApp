package win.tinyweb.wire

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/**
 * A phone and its box over real TLS: the paid address stops, something
 * else answers there, it comes back, or the family moves. The address has
 * its own certificate, as behind a tunnel; the box's own is only met at
 * its local name.
 */
class BoxRoutesTest {
    private class Cert(val ssl: SSLContext, val pin: String)

    /** One listening place. [answer] plays whoever is there now. */
    private class Place(cert: Cert, var answer: (HttpExchange, ByteArray) -> Unit) {
        val seen = CopyOnWriteArrayList<String>()
        val server: HttpsServer = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            httpsConfigurator = HttpsConfigurator(cert.ssl)
            createContext("/") { ex ->
                val body = ex.requestBody.readBytes()
                if (ex.requestURI.path != BoxPlaces.PATH) seen += "${ex.requestMethod} ${ex.requestURI.path}"
                answer(ex, body)
                ex.close()
            }
            start()
        }
        val base = "https://127.0.0.1:${server.address.port}"
    }

    /** A box with its own key, saying where it is. */
    private class Box(seed: Int, val cert: Cert) {
        private val secret = ByteArray(32) { seed.toByte() }
        val key = Hex.encode(Crypto.ed25519PublicFromSeed(secret))
        var places = BoxPlaces(key, null, null, cert.pin, 1)

        fun answers(ex: HttpExchange, body: ByteArray) {
            if (ex.requestMethod == "POST" && ex.requestURI.path == BoxPlaces.PATH) {
                places = places.copy(address = NodeClient.extractJsonString(body.decodeToString(), "address"), updatedAt = places.updatedAt + 1)
            }
            val text = if (ex.requestURI.path == BoxPlaces.PATH) statement() else """{"from":"$key"}"""
            ex.responseHeaders.add(BoxPlaces.HEADER, key)
            reply(ex, 200, text)
        }

        fun statement(): String {
            val p = places
            val signature = Hex.encode(Crypto.ed25519Sign(BoxPlaces.digest(p), secret))
            fun quoted(s: String?) = s?.let { "\"$it\"" } ?: "null"
            return """{"box_key":"$key","address":${quoted(p.address)},"local":${quoted(p.local)},""" +
                """"tls_cert_sha256":"${p.tlsCertSha256}","updated_at":${p.updatedAt},"signature":"$signature"}"""
        }
    }

    private val me = Identity.generate("Pat", "phone")
    private val open = mutableListOf<Place>()
    private var now = 1_000_000L
    private val learned = mutableListOf<BoxPlaces>()
    private val moves = mutableListOf<Triple<String, String, String>>()
    private val routes = BoxRoutes(clock = { now }, background = Executor { it.run() }).apply {
        keeper = object : BoxRoutes.Keeper {
            override fun learned(box: String, places: BoxPlaces) { this@BoxRoutesTest.learned += places }
            override fun moved(from: String, to: String, pin: String) { moves += Triple(from, to, pin) }
        }
    }

    private fun place(cert: Cert, answer: (HttpExchange, ByteArray) -> Unit) = Place(cert, answer).also { open += it }

    @After fun close() { open.forEach { it.server.stop(0) } }

    private val box = Box(7, boxCert)
    private val address = place(frontCert, box::answers)
    private val home = place(boxCert, box::answers)

    init { box.places = box.places.copy(address = address.base, local = home.base) }

    private fun client(base: String = address.base) = NodeClient(base, "", frontCert.pin, routes)
    private fun NodeClient.read() = health()
    private fun NodeClient.write() = putBlob(me, "ab", byteArrayOf(1, 2, 3))

    /** The phone has opened the app while the address worked. */
    private fun known() = client().also { it.read(); assertEquals(1, learned.size) }

    @Test fun whileTheAddressWorksNothingGoesElsewhere() {
        val c = known()
        c.read(); c.write()
        assertEquals(3, address.seen.size)
        assertTrue(home.seen.isEmpty())
        assertFalse(routes.isLocal(address.base))
    }

    @Test fun aBoxTooOldToSayWhereItIsWorksAsBefore() {
        address.answer = { ex, _ -> if (ex.requestURI.path == BoxPlaces.PATH) reply(ex, 404, "{}") else reply(ex, 200, "old") }
        val c = client()
        assertEquals("old", c.read())
        assertTrue(learned.isEmpty())
        address.server.stop(0)
        try { c.read(); fail("no box, no answer") } catch (e: java.net.ConnectException) { }
    }

    @Test fun whenTheAddressIsGoneReadsAndWritesGoToTheBoxAtHome() {
        val c = known()
        address.server.stop(0)
        assertTrue(c.read().contains(box.key))
        assertTrue(routes.isLocal(address.base))
        c.write()
        assertEquals(listOf("GET /health", "PUT /blobs/ab"), home.seen)
    }

    @Test fun theVeryFirstWriteAfterTheAddressIsGoneArrivesOnce() {
        val c = known()
        address.server.stop(0)
        c.write()
        assertEquals(listOf("PUT /blobs/ab"), home.seen)
    }

    @Test fun aTunnelWithNoBoxBehindItCountsAsGone() {
        val c = known()
        address.answer = { ex, _ -> reply(ex, 530, "error code: 1033") }
        c.write()
        assertEquals(listOf("PUT /blobs/ab"), home.seen)
    }

    @Test fun someoneElsesPageAtTheOldAddressIsNotTheBox() {
        val c = known()
        address.answer = { ex, _ -> reply(ex, 200, "<html>This name is for sale</html>") }
        assertTrue(c.read().contains(box.key))
        assertEquals(listOf("GET /health"), home.seen)
    }

    @Test fun aWriteThatMayHaveArrivedIsNotSentTwice() {
        val c = known()
        address.answer = { ex, _ -> reply(ex, 502, "bad gateway") }
        try { c.write(); fail("must be reported") } catch (e: NodeHttpException) { assertEquals(502, e.statusCode) }
        assertTrue(home.seen.isEmpty())
        // The next one goes straight to the box.
        c.write()
        assertEquals(listOf("PUT /blobs/ab"), home.seen)
    }

    @Test fun anErrorTheBoxItselfGivesStaysItsAnswer() {
        val c = known()
        address.answer = { ex, _ -> ex.responseHeaders.add(BoxPlaces.HEADER, box.key); reply(ex, 503, "busy") }
        try { c.read(); fail("must be reported") } catch (e: NodeHttpException) { assertEquals(503, e.statusCode) }
        assertTrue(home.seen.isEmpty())
    }

    @Test fun anotherBoxAtTheAddressOrOnTheHomeNetworkGetsNothing() {
        val c = known()
        val stranger = Box(8, frontCert)
        address.answer = stranger::answers
        home.answer = stranger::answers
        for (ask in listOf({ c.read() }, { c.write() })) {
            try { ask(); fail("a stranger's answer was taken") } catch (e: TlsPinException) { }
            now += 60_000
        }
        assertTrue(home.seen.isEmpty())
    }

    @Test fun atHomeOnlyTheBoxsOwnCertificateWillDo() {
        // Someone on the Wi-Fi repeats what the box signed, but can't show its certificate.
        val copycat = place(frontCert) { ex, _ -> ex.responseHeaders.add(BoxPlaces.HEADER, box.key); reply(ex, 200, box.statement()) }
        box.places = box.places.copy(local = copycat.base)
        val c = known()
        address.server.stop(0)
        try { c.read(); fail("a copy of the box was believed") } catch (e: java.net.ConnectException) { }
        assertTrue(copycat.seen.isEmpty())
        assertFalse(routes.isLocal(address.base))
    }

    @Test fun backToTheAddressOnceItWorksAgain() {
        val c = known()
        address.answer = { ex, _ -> reply(ex, 530, "") }
        c.read()
        c.read()
        assertTrue(routes.isLocal(address.base))
        address.answer = box::answers
        address.seen.clear()
        now += 61_000
        c.read()
        assertFalse(routes.isLocal(address.base))
        assertEquals(1, address.seen.size)
    }

    @Test fun theBoxsOwnCertificateIsEnoughAtItsAddress() {
        // The tunnel's certificate is what the phone saved; now the address leads straight to the box.
        val direct = place(boxCert, box::answers)
        box.places = box.places.copy(address = direct.base)
        routes.know(direct.base, box.places)
        val c = client(direct.base)
        c.read()
        direct.seen.clear()
        c.read(); c.write()
        assertEquals(listOf("GET /health", "PUT /blobs/ab"), direct.seen)
        assertTrue(home.seen.isEmpty())
    }

    @Test fun awayFromHomeTheSameFailureShowsAsToday() {
        val c = known()
        address.server.stop(0); home.server.stop(0)
        try { c.read(); fail("no box, no answer") } catch (e: java.net.ConnectException) { }
        assertFalse(routes.isLocal(address.base))
    }

    @Test fun aNewAddressIsFollowedOnceTheBoxProvesItselfThere() {
        val c = known()
        val next = place(boxCert, box::answers)
        box.places = box.places.copy(address = next.base, updatedAt = 2)
        c.read()
        assertTrue("asked again only now and then", moves.isEmpty())
        now += 11 * 60_000
        c.read()
        assertEquals(listOf(Triple(address.base, next.base, boxCert.pin)), moves)
        // Even before the family's record names it, the old address may go.
        address.server.stop(0)
        next.seen.clear()
        c.read()
        assertEquals(listOf("GET /health"), next.seen)
        assertTrue(home.seen.isEmpty())
        assertTrue(client(next.base).read().contains(box.key))
        // And the new address has the same way home.
        now += 1
        next.server.stop(0)
        assertTrue(client(next.base).read().contains(box.key))
        assertTrue(routes.isLocal(next.base))
    }

    @Test fun aNewAddressIsLearnedAtHomeAfterTheOldOneStopped() {
        val c = known()
        address.server.stop(0)
        c.read()
        val next = place(boxCert, box::answers)
        box.places = box.places.copy(address = next.base, updatedAt = 2)
        now += 11 * 60_000
        c.read()
        assertEquals(listOf(Triple(address.base, next.base, boxCert.pin)), moves)
    }

    @Test fun aNewAddressWhereTheBoxIsNotIsNotFollowed() {
        val c = known()
        val stranger = Box(8, boxCert)
        val wrong = place(boxCert, stranger::answers)
        box.places = box.places.copy(address = wrong.base, updatedAt = 2)
        now += 11 * 60_000
        assertTrue(c.read().contains(box.key))
        assertTrue(moves.isEmpty())
    }

    @Test fun theFounderMovesTheFamilyAndThisPhoneGoesAtOnce() {
        val c = known()
        val next = place(boxCert, box::answers)
        assertEquals(next.base, c.changeBoxAddress(me, " ${next.base.removePrefix("https://")}/ ").address)
        assertEquals(listOf(Triple(address.base, next.base, boxCert.pin)), moves)
    }

    @Test fun anAddressWithoutTheBoxIsRefusedBeforeAnythingChanges() {
        val c = known()
        val stranger = place(boxCert, Box(8, boxCert)::answers)
        for ((typed, why) in listOf(
            stranger.base to BoxAddressException.NOT_THERE,
            "https://127.0.0.1:1" to BoxAddressException.NOT_THERE,
            "http://johnsons.example" to BoxAddressException.NOT_AN_ADDRESS,
            "my house" to BoxAddressException.NOT_AN_ADDRESS,
            "" to BoxAddressException.NOT_AN_ADDRESS,
            "https://tinyweb-1a2b3c4d5e6f.local:8000" to BoxAddressException.NOT_AN_ADDRESS,
        )) {
            try { c.changeBoxAddress(me, typed); fail(typed) } catch (e: BoxAddressException) { assertEquals(why, e.message) }
        }
        assertEquals(address.base, box.places.address)
        assertTrue(moves.isEmpty())
    }

    @Test fun aNeighborhoodOnTheBoxGoesWithIt() {
        known()
        address.server.stop(0)
        client(address.base + "/d/oak-street").read()
        assertEquals(listOf("GET /d/oak-street/health"), home.seen)
        assertEquals(home.base + "/d/oak-street/blobs/ab?stream_token=t", client(address.base + "/d/oak-street").blobStreamUrl("ab", "t"))
    }

    @Test fun whereverTheBoxIsTheRequestCarriesThisPhonesOwnProof() {
        known()
        val proofs = mutableListOf<Pair<String, String?>>()
        fun watch(place: Place) {
            place.answer = { ex, body ->
                val h = ex.requestHeaders
                val signed = h.getFirst("X-Nonce")?.let { nonce ->
                    Digests.requestDigest(
                        ex.requestMethod, "/blobs/ab", "", h.getFirst("X-Timestamp"), me.memberPubkey, body, Hex.decode(nonce),
                    )
                }
                val proof = h.getFirst("X-Device-Signature")
                // Which dataset the proof is for, as the box checks it.
                val dataset = listOf("", "/d/oak").firstOrNull { d ->
                    signed != null && proof != null && h.getFirst("X-Device-Pubkey") == me.deviceHex() &&
                        Crypto.ed25519Verify(Hex.decode(proof), Digests.phoneDigest(signed, me.devicePubkey, d), me.devicePubkey)
                }
                proofs += "${ex.requestMethod} ${ex.requestURI.path}" to (dataset ?: proof)
                box.answers(ex, body)
            }
        }
        watch(home)
        address.server.stop(0)
        for (base in listOf("", "/api", "/d/oak", "/api/d/oak")) client(address.base + base).write()
        val written = proofs.filter { it.first.startsWith("PUT") }
        assertEquals(listOf("", "", "/d/oak", "/d/oak"), written.map { it.second })
        assertEquals(listOf("/blobs/ab", "/blobs/ab", "/d/oak/blobs/ab", "/d/oak/blobs/ab"), written.map { it.first.removePrefix("PUT ") })
        // Asking a place whether the box is there tells it nothing of this phone.
        val asked = proofs.filter { it.first == "GET ${BoxPlaces.PATH}" }
        assertTrue(asked.isNotEmpty() && asked.all { it.second == null })
    }

    @Test fun whatThePhoneSavedIsEnoughToFindTheBoxAtTheNextStart() {
        address.server.stop(0)
        routes.know(address.base, BoxPlaces.fromStored(box.places.stored())!!)
        assertTrue(client().read().contains(box.key))
        assertEquals(listOf("GET /health"), home.seen)
    }

    @Test fun aBoxOnlyEverMeetsItsOwnFamiliesRecord() {
        routes.know(address.base, box.places)
        val stranger = Box(8, boxCert)
        routes.know(address.base, stranger.places.copy(updatedAt = 99))
        assertEquals(box.places, routes.placesOf(address.base))
        assertNull(routes.placesOf("https://other.example"))
    }

    companion object {
        private val boxCert = cert("box")
        private val frontCert = cert("front")

        private fun reply(ex: HttpExchange, code: Int, text: String) {
            val bytes = text.toByteArray()
            ex.sendResponseHeaders(code, bytes.size.toLong())
            ex.responseBody.write(bytes)
        }

        private fun cert(name: String): Cert {
            val file = Files.createTempDirectory("tw-box-routes").resolve("$name.p12")
            val word = "changeit"
            val made = ProcessBuilder(
                System.getProperty("java.home") + "/bin/keytool", "-genkeypair", "-alias", name, "-keyalg", "EC",
                "-dname", "CN=$name.example", "-validity", "2", "-storetype", "PKCS12", "-keystore", "$file", "-storepass", word,
            ).redirectErrorStream(true).start()
            val said = made.inputStream.readBytes().decodeToString()
            assertEquals(said, 0, made.waitFor())
            val keys = KeyStore.getInstance("PKCS12").apply { Files.newInputStream(file).use { load(it, word.toCharArray()) } }
            val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, word.toCharArray()) }
            val ssl = SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) }
            return Cert(ssl, NodeTlsPin.sha256Hex(keys.getCertificate(name) as X509Certificate))
        }
    }
}
