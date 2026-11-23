package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Crypto
import win.tinyweb.wire.Digests
import win.tinyweb.wire.Hex
import win.tinyweb.wire.Identity

/** TWREQUEST nonce (spec /tmp/nonce-spec.md): fresh X-Nonce per signed request, covered by the signature. */
class RequestNonceTest {

    @Test
    fun twoSignaturesOfSameRequestDiffer() {
        val identity = Identity.generate("Bob")
        val body = "payload".toByteArray(Charsets.UTF_8)
        val first = identity.signedHeaders("POST", "/messages", "user=ab", 1700000000L, body)
        val second = identity.signedHeaders("POST", "/messages", "user=ab", 1700000000L, body)
        assertNotEquals(first.getValue("X-Nonce"), second.getValue("X-Nonce"))
        assertNotEquals(first.getValue("X-Signature"), second.getValue("X-Signature"))
    }

    @Test
    fun nonceHeaderIs16BytesLowercaseHexAndCoveredBySignature() {
        val identity = Identity.generate("Bob")
        val body = "payload".toByteArray(Charsets.UTF_8)
        val headers = identity.signedHeaders("POST", "/messages", "user=ab", 1700000000L, body)
        val nonceHex = headers.getValue("X-Nonce")
        assertEquals(32, nonceHex.length)
        assertTrue(nonceHex.all { it in '0'..'9' || it in 'a'..'f' })
        val nonce = Hex.decode(nonceHex)
        assertEquals(16, nonce.size)

        val sig = Hex.decode(headers.getValue("X-Signature"))
        val digestWithNonce = Digests.requestDigest(
            "POST", "/messages", "user=ab", "1700000000", identity.memberPubkey, body, nonce,
        )
        assertTrue(Crypto.ed25519Verify(sig, digestWithNonce, identity.memberPubkey))
        // A signature computed without the nonce must not verify when X-Nonce is present.
        val legacyDigest = Digests.requestDigest(
            "POST", "/messages", "user=ab", "1700000000", identity.memberPubkey, body,
        )
        assertFalse(Crypto.ed25519Verify(sig, legacyDigest, identity.memberPubkey))
    }
}
