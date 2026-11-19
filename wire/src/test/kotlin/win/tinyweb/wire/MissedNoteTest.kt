package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Missed-call notes (content type 172): the TWMISS digest is
 * pinned against values computed independently from the spec
 * in SETUP_API.md (the same vectors the iPhone tests use), the
 * codec round-trips, and envelopes verify.
 */
class MissedNoteTest {

    private fun katRecord(hasVoice: Boolean) = MissedCallRecord(
        callId = ByteArray(16) { it.toByte() },
        callerMemberPubkey = ByteArray(32) { 0x11 },
        callerDevicePubkey = ByteArray(32) { 0x22 },
        calleeMemberPubkey = ByteArray(32) { 0x33 },
        createdAt = 1_700_000_000L,
        voiceBlobId = if (hasVoice) ByteArray(32) { 0x44 } else ByteArray(0),
        voiceDurationSeconds = if (hasVoice) 12L else 0L,
        voiceFormat = if (hasVoice) "m4a" else "",
    )

    @Test fun digestKATWithVoice() {
        assertEquals(
            "8b87805289fd50531c822833da36563f31d2c2623cc6473081b9dc9e63719c2a",
            Hex.encode(Digests.missedNoteDigest(katRecord(true))),
        )
    }

    @Test fun digestKATPlain() {
        assertEquals(
            "4d878590a713a058960056752fc6cf87a227170bfdfa108ca89ac9c9dc844f07",
            Hex.encode(Digests.missedNoteDigest(katRecord(false))),
        )
    }

    @Test fun codecRoundTrip() {
        val withVoice = katRecord(true).copy(signature = ByteArray(64) { 0x55 })
        val decoded = MissedCallRecord.parse(withVoice.serialize())
        assertEquals(Hex.encode(withVoice.callId), Hex.encode(decoded.callId))
        assertEquals(Hex.encode(withVoice.callerMemberPubkey), Hex.encode(decoded.callerMemberPubkey))
        assertEquals(Hex.encode(withVoice.calleeMemberPubkey), Hex.encode(decoded.calleeMemberPubkey))
        assertEquals(withVoice.createdAt, decoded.createdAt)
        assertEquals(Hex.encode(withVoice.voiceBlobId), Hex.encode(decoded.voiceBlobId))
        assertEquals(withVoice.voiceDurationSeconds, decoded.voiceDurationSeconds)
        assertEquals(withVoice.voiceFormat, decoded.voiceFormat)
        assertEquals(Hex.encode(withVoice.signature), Hex.encode(decoded.signature))
        assertTrue(decoded.hasVoice)

        val plain = katRecord(false).copy(signature = ByteArray(64) { 0x55 })
        val decodedPlain = MissedCallRecord.parse(plain.serialize())
        assertFalse(decodedPlain.hasVoice)
        assertEquals(0L, decodedPlain.voiceDurationSeconds)
        assertEquals("", decodedPlain.voiceFormat)
    }

    @Test fun envelopeVerifiesAndTamperingFails() {
        val alice = Identity.generate("Alice")
        val bob = Identity.generate("Bob")
        val env = MissedNotes.buildEnvelope(
            alice,
            MissedCallRecord(
                callId = ByteArray(16) { 0x41 },
                calleeMemberPubkey = bob.memberPubkey,
                createdAt = 1_700_000_500L,
                voiceBlobId = ByteArray(32) { 0x44 },
                voiceDurationSeconds = 12L,
                voiceFormat = "m4a",
            ),
        )
        assertEquals(ContentTypes.MISSED_CALL_NOTE, env.header.contentType)
        assertEquals(172, ContentTypes.MISSED_CALL_NOTE)
        val record = MissedCallRecord.parse(env.payloadCiphertext)
        assertEquals(Hex.encode(alice.memberPubkey), Hex.encode(record.callerMemberPubkey))
        assertEquals(Hex.encode(alice.devicePubkey), Hex.encode(record.callerDevicePubkey))
        assertEquals(Hex.encode(bob.memberPubkey), Hex.encode(record.calleeMemberPubkey))
        assertTrue(MissedNotes.verify(record))
        assertFalse(MissedNotes.verify(record.copy(voiceDurationSeconds = 13L)))
        assertFalse(MissedNotes.verify(record.copy(voiceFormat = "mp3")))
    }
}
