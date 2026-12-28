package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

/** What a box says of where it is. The known answers are the server's own (boxaddress.rs) and the iPhone app's. */
class BoxPlacesTest {
    private val key = "ea4a6c63e29c520abef5507b132ec5f9954776aebebe7b92421eea691446d22c"
    private val signature =
        "e427ace7158a4a4d33a740bd5af0529d7684ace5f670df2f0a47be9e4ed766646976da168ff7d99427725b9f8b8a0841033ade55ecec16f13d3264a200436201"
    private val places = BoxPlaces(
        key, "https://johnsons.example", "https://tinyweb-1a2b3c4d5e6f.local:8000", "09".repeat(32), 1_798_490_000,
    )

    private fun said(
        address: String? = places.address, at: Long = places.updatedAt, boxKey: String = key, cert: String = places.tlsCertSha256,
    ) = """{"box_key":"$boxKey","address":${address?.let { "\"$it\"" } ?: "null"},"local":"${places.local}",""" +
        """"tls_cert_sha256":"$cert","updated_at":$at,"signature":"$signature"}"""

    @Test fun digestIsTheOneTheBoxSigns() {
        assertEquals("7119fba784eca536ec0437632f321bfcf6264f065ae57e7c0c2d7344056c79ab", Hex.encode(BoxPlaces.digest(places)))
        assertEquals(
            "87930e48128c42a107d550c2ae7ba10880319ff7fdce9eb2bc5bff04c0208499",
            Hex.encode(BoxPlaces.digest(places.copy(address = null, local = null))),
        )
    }

    @Test fun onlyWhatTheBoxSignedIsBelieved() {
        assertEquals(places, BoxPlaces.verified(said()))
        assertNull(BoxPlaces.verified(said(address = "https://someone-else.example")))
        assertNull(BoxPlaces.verified(said(address = null)))
        assertNull(BoxPlaces.verified(said(at = places.updatedAt + 1)))
        assertNull(BoxPlaces.verified(said(cert = "0a".repeat(32))))
        assertNull(BoxPlaces.verified(said(boxKey = "ab".repeat(32))))
        assertNull(BoxPlaces.verified("<html>This name is for sale</html>"))
        assertNull(BoxPlaces.verified("{}"))
    }

    @Test fun onlyTheSameBoxSpeakingLaterReplacesWhatIsKnown() {
        val later = places.copy(address = "https://new.example", updatedAt = places.updatedAt + 1)
        assertEquals(later, places.after(later))
        assertNull(later.after(places))
        assertNull(places.after(places))
        assertNull(places.after(later.copy(boxKeyHex = "ab".repeat(32))))
    }

    @Test fun storedLineComesBackAsItWas() {
        for (p in listOf(places, places.copy(address = null), places.copy(address = null, local = null))) {
            assertEquals(p, BoxPlaces.fromStored(p.stored()))
        }
        for (bad in listOf("", "x", places.stored() + " more", places.stored().replace("https://j", "http://j"), "short " + places.stored().substringAfter(" "))) {
            assertNull(bad, BoxPlaces.fromStored(bad))
        }
    }

    @Test fun anAddressIsTakenApartIntoBoxAndFamily() {
        assertEquals("https://johnsons.example", BoxBase.box("https://johnsons.example/d/oak-street/"))
        assertEquals("https://johnsons.example", BoxBase.box(" https://johnsons.example/api "))
        assertEquals("https://johnsons.example:8443", BoxBase.box("https://johnsons.example:8443"))
        assertEquals("/d/oak-street", BoxBase.dataset("https://johnsons.example/d/oak-street"))
        assertEquals("", BoxBase.dataset("https://johnsons.example"))
        for (good in listOf("https://johnsons.example", "https://box.home.arpa:8443", "https://192.168.1.20:8000")) assertTrue(good, BoxBase.isUsable(good))
        for (bad in listOf("http://a.example", "https://", "https://a.example/d/x", "https://me@a.example", "https://a.example?x=1", "https://a|b.example", "a.example")) {
            assertFalse(bad, BoxBase.isUsable(bad))
        }
    }

    @Test fun aLocalNameIsReadFromTheHomeNetworksAnswer() {
        val host = "tinyweb-1a2b3c4d5e6f.local"
        val question = LocalNames.question(host)
        // The box's answer: the question again, then its name (pointing back at the question) with an IPv4 address.
        val header = byteArrayOf(0, 1, 0x84.toByte(), 0, 0, 1, 0, 1, 0, 0, 0, 0)
        val record = byteArrayOf(0xc0.toByte(), 12, 0, 1, 0, 1, 0, 0, 0, 10, 0, 4, 192.toByte(), 168.toByte(), 1, 20)
        val answer = header + question.copyOfRange(12, question.size) + record
        assertEquals(InetAddress.getByName("192.168.1.20"), LocalNames.address(answer, host))
        assertNull("another box's name", LocalNames.address(answer, "tinyweb-ffffffffffff.local"))
        for (cut in 0 until answer.size) assertNull(LocalNames.address(answer.copyOf(cut), host))
        val loop = header + byteArrayOf(0xc0.toByte(), 12) + ByteArray(20)
        assertNull(LocalNames.address(loop, host))
    }
}
