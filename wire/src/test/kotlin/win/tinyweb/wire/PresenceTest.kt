package win.tinyweb.wire

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PresenceTest {

    // Hand-computed independently with python3 hashlib:
    //   enrollment_id = sha256(b"0123456789abcdef0123456789abcdef")
    //   digest = sha256(b"TWPRESENCE\0" + nonce + enrollment_id + parent)
    //   service_data = sha256(enrollment_id)[:8]
    private val code = "0123456789abcdef0123456789abcdef"
    private val nonceHex = "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f"
    private val parentHex = "a0a1a2a3a4a5a6a7a8a9aaabacadaeafb0b1b2b3b4b5b6b7b8b9babbbcbdbebf"

    @Test
    fun presenceTranscriptDigestMatchesHandComputedVector() {
        val enrollmentId = Presence.enrollmentId(code)
        assertEquals("3eb1bd439947eb762998e566ccc2e099c791118b2f40579cc4f7da2b5061b7f9", Hex.encode(enrollmentId))
        val digest = Presence.transcriptDigest(Hex.decode(nonceHex), enrollmentId, Hex.decode(parentHex))
        assertEquals("2bec5d6b3da73b220eebf31584b9d6453124f883ff03cfaaab5474c9297b23c7", Hex.encode(digest))
        // Normalization: trimmed + lowercased code hashes identically.
        assertArrayEquals(enrollmentId, Presence.enrollmentId("  0123456789ABCDEF0123456789ABCDEF "))
    }

    @Test
    fun serviceDataIsFirst8BytesOfEnrollmentHash() {
        assertEquals("ed11014c1d5b43f1", Hex.encode(Presence.serviceDataForCode(code)))
        assertEquals(8, Presence.serviceDataForCode(code).size)
    }

    @Test
    fun presenceSignVerifiesUnderJoinerDeviceKey() {
        val joiner = Identity.generate("Joiner")
        val parent = Identity.generate("Parent")
        val client = NodeClient("http://127.0.0.1:1")
        val sigHex = client.presenceSign(joiner, nonceHex, code, parent.deviceHex())
        val digest = Presence.transcriptDigest(
            Hex.decode(nonceHex), Presence.enrollmentId(code), parent.devicePubkey,
        )
        assertTrue(Crypto.ed25519Verify(Hex.decode(sigHex), digest, joiner.devicePubkey))
        // Wrong parent key in the transcript must not verify against the real digest.
        val otherDigest = Presence.transcriptDigest(Hex.decode(nonceHex), Presence.enrollmentId(code), ByteArray(32))
        assertFalse(Crypto.ed25519Verify(Hex.decode(sigHex), otherDigest, joiner.devicePubkey))
    }

    @Test
    fun identityValueLayoutRoundTrips() {
        val token = Presence.serviceDataForCode(code)
        val value = Presence.identityValue(token, "Kid")
        // Layout: 8 token bytes first, then UTF-8 display name, nothing else.
        assertEquals(8 + 3, value.size)
        assertArrayEquals(token, value.copyOfRange(0, 8))
        assertEquals("Kid", String(value.copyOfRange(8, value.size), Charsets.UTF_8))
        val parsed = Presence.parseIdentity(value)!!
        assertArrayEquals(token, parsed.token)
        assertEquals("Kid", parsed.displayName)
        // Same value built straight from the pairing code.
        assertArrayEquals(value, Presence.identityValueForCode(code, "Kid"))
        // Unicode names survive; token is unchanged.
        val unicode = Presence.parseIdentity(Presence.identityValue(token, "Zoë 🎧"))!!
        assertArrayEquals(token, unicode.token)
        assertEquals("Zoë 🎧", unicode.displayName)
        // Too short to hold a token is not an identity.
        assertNull(Presence.parseIdentity(ByteArray(7)))
        assertNull(Presence.parseIdentity(null))
        // Token-only identity parses with an empty name.
        assertEquals("", Presence.parseIdentity(token)!!.displayName)
    }

    @Test
    fun readSliceHonoursOffsetForLongReads() {
        val signature = ByteArray(64) { it.toByte() }
        assertArrayEquals(signature, Presence.readSlice(signature, 0))
        assertArrayEquals(signature.copyOfRange(20, 64), Presence.readSlice(signature, 20))
        assertEquals(0, Presence.readSlice(signature, 64)!!.size)
        assertNull(Presence.readSlice(signature, 65))
        assertNull(Presence.readSlice(signature, -1))
    }

    @Test
    fun tokenMatcherMatchesIdentityTokenAndFiltersByInvite() {
        val inviteId = "0123456789abcdef0123456789abcdef"
        val otherInvite = "ffffffffffffffffffffffffffffffff"
        val codeB = "fedcba9876543210fedcba9876543210"
        val watched = listOf(
            WatchedEnrollment(code, inviteId),
            WatchedEnrollment(codeB, otherInvite),
        )
        val identityA = Presence.identityValueForCode(code, "Kid")
        val identityB = Presence.identityValueForCode(codeB, "Other")
        // On this screen's invite, only the enrollment carrying it can match.
        assertEquals(code, Presence.matchIdentity(identityA, watched, inviteId)?.code)
        assertNull(Presence.matchIdentity(identityB, watched, inviteId))
        // The other screen's invite flips which one matches.
        assertEquals(codeB, Presence.matchIdentity(identityB, watched, otherInvite)?.code)
        assertNull(Presence.matchIdentity(identityA, watched, otherInvite))
        // Unknown token and truncated values never match.
        assertNull(Presence.matchIdentity(Presence.identityValue(ByteArray(8) { 9 }, "X"), watched, inviteId))
        assertNull(Presence.matchIdentity(ByteArray(4), watched, inviteId))
        assertNull(Presence.matchIdentity(null, watched, inviteId))
    }

    @Test
    fun tokenMatcherNeedsNoAdvertisementServiceData() {
        // The matcher consumes only the GATT identity value and the watched
        // codes: an identity built locally from the code matches without any
        // advertisement bytes ever being involved.
        val inviteId = "0123456789abcdef0123456789abcdef"
        val watched = listOf(WatchedEnrollment(code, inviteId))
        val identity = Presence.identityValueForCode(code, "Kid")
        assertEquals(code, Presence.matchIdentity(identity, watched, inviteId)?.code)
    }

    // SHA256("0123456789abcdef0123456789abcdef"), the fixed code_hash vector.
    private val codeHashHex = "3eb1bd439947eb762998e566ccc2e099c791118b2f40579cc4f7da2b5061b7f9"

    @Test
    fun tokenFromCodeHashEqualsTokenFromRawCodeFixedVector() {
        // Token derived from the code hash equals the token derived from the same raw code.
        assertEquals("ed11014c1d5b43f1", Hex.encode(Presence.serviceDataForCodeHash(codeHashHex)))
        assertArrayEquals(Presence.serviceDataForCode(code), Presence.serviceDataForCodeHash(codeHashHex))
        assertArrayEquals(Presence.serviceDataForCode(code), WatchedEnrollment(code = null, codeHash = codeHashHex).expectedIdentityToken())
        assertArrayEquals(Presence.serviceDataForCode(code), Presence.expectedIdentityToken(WatchedEnrollment(code = null, codeHash = codeHashHex))!!)
    }

    @Test
    fun hashIdentifiedWatchedEnrollmentMatchesIdentityBuiltFromRawCode() {
        val inviteId = "0123456789abcdef0123456789abcdef"
        val watched = listOf(WatchedEnrollment(code = null, inviteId = inviteId, codeHash = codeHashHex))
        assertTrue(watched[0].isHashIdentified)
        assertEquals(codeHashHex, watched[0].pendingKey())
        // The joiner builds its identity from the raw code; the parent watching by hash must match it.
        val identity = Presence.identityValueForCode(code, "Kid")
        val match = Presence.matchIdentity(identity, watched, inviteId)
        assertEquals(codeHashHex, match?.codeHash)
        assertNull(match?.code)
        // Invite filter still applies to hash-identified pendings.
        assertNull(Presence.matchIdentity(identity, watched, "ffffffffffffffffffffffffffffffff"))
    }

    @Test
    fun challengeWriteRoundTripsAndRejectsBadLengths() {
        val nonce = Hex.decode(nonceHex); val parent = Hex.decode(parentHex)
        val value = Presence.challengeWriteValue(nonce, parent)!!
        assertEquals(64, value.size)
        val (n2, p2) = Presence.parseChallengeWrite(value)!!
        assertArrayEquals(nonce, n2); assertArrayEquals(parent, p2)
        assertNull(Presence.parseChallengeWrite(ByteArray(63)))
        assertNull(Presence.parseChallengeWrite(ByteArray(65)))
        assertNull(Presence.challengeWriteValue(ByteArray(31), parent))
        assertNull(Presence.challengeWriteValue(nonce, ByteArray(31)))
    }

    @Test
    fun rssiBandsMatchSpec() {
        assertEquals(RssiBand.VERY_CLOSE, RssiBand.of(-59))
        assertEquals(RssiBand.VERY_CLOSE, RssiBand.of(-1))
        assertEquals(RssiBand.NEARBY, RssiBand.of(-60))
        assertEquals(RssiBand.NEARBY, RssiBand.of(-75))
        assertEquals(RssiBand.WEAK, RssiBand.of(-76))
        assertEquals(RssiBand.WEAK, RssiBand.of(0))
        assertEquals(RssiBand.WEAK, RssiBand.of(127))
        assertEquals("Very close", RssiBand.VERY_CLOSE.label)
        assertEquals("Nearby", RssiBand.NEARBY.label)
        assertEquals("", RssiBand.WEAK.label)
        assertTrue(RssiBand.WEAK.isWeak)
    }

    @Test
    fun presenceFailurePlainWords() {
        assertEquals(PresenceFailure.TOO_LONG_MESSAGE, PresenceFailure.message("Presence challenge expired"))
        assertEquals(PresenceFailure.TOO_LONG_MESSAGE, PresenceFailure.message("No live presence challenge"))
        assertEquals(PresenceFailure.TOO_LONG_MESSAGE, PresenceFailure.message("Presence nonce mismatch"))
        assertEquals(PresenceFailure.NOT_TOGETHER_MESSAGE, PresenceFailure.message("Invalid presence signature"))
        assertNull(PresenceFailure.message("Approver device not trusted"))
        assertTrue(PresenceFailure.isStaleChallenge("Presence challenge already used"))
        assertFalse(PresenceFailure.isStaleChallenge("Invalid presence signature"))
    }

    @Test
    fun entryCodeParsesSetupAndJoin() {
        val setup = EntryCode.setupString("http://192.168.1.20:8000")
        assertEquals(EntryRoute.Setup("http://192.168.1.20:8000"), EntryCode.parse(setup))
        val join = EntryCode.joinString("https://dev.tinyweb.win/api", "abc123")
        assertEquals(EntryRoute.Join("https://dev.tinyweb.win/api", "abc123"), EntryCode.parse(join))
        // Node URL with a path survives the round trip.
        assertEquals(EntryRoute.Setup("http://box.local:8000/api"), EntryCode.parse(EntryCode.setupString("http://box.local:8000/api")))
    }

    @Test
    fun entryCodeParsesRawUnencodedSetupPayload() {
        // The exact payload a real box's setup code carried: the node
        // value is NOT percent-encoded (iOS 675eff2 regression).
        assertEquals(
            EntryRoute.Setup("https://home.tinyweb.win"),
            EntryCode.parse("tinyweb://v1/setup?node=https://home.tinyweb.win"),
        )
    }

    @Test
    fun entryCodeRejectsForeignAndIncompleteCodes() {
        expectError("https://example.com/setup?node=http://x", EntryCodeError.NOT_OUR_CODE)
        expectError("tinyweb://v1/other?node=http://x", EntryCodeError.NOT_OUR_CODE)
        expectError("tinyweb://v1/setup", EntryCodeError.MISSING_NODE)
        expectError("tinyweb://v1/setup?node=notaurl", EntryCodeError.BAD_NODE)
        expectError("tinyweb://v1/join?node=http://192.168.1.20:8000", EntryCodeError.MISSING_INVITE_CODE)
        expectError("", EntryCodeError.EMPTY)
        expectError("   ", EntryCodeError.EMPTY)
    }

    private fun expectError(raw: String, expected: EntryCodeError) {
        try {
            EntryCode.parse(raw); fail("expected $expected for: $raw")
        } catch (e: EntryCodeException) {
            assertEquals(expected, e.error)
            assertTrue(e.error.plainMessage.isNotBlank())
        }
    }

    @Test
    fun joinPayloadRoundTripsAndValidates() {
        val id = Identity.generate("Kid")
        val cert = id.deviceCertificate(1700000000)
        val payload = JoinPayload(
            code, "Kid", "android", id.memberHex(), id.deviceHex(), Hex.encode(cert.serialize()),
        )
        val decoded = JoinPayload.decoded(payload.encodedString())
        assertEquals(payload, decoded)
        assertArrayEquals(Crypto.sha256(cert.serialize()), decoded.certHash())
        // Bare code fallback: parent only needs the code for /enroll/pending.
        assertEquals(code, JoinPayload.decoded(code).code)
        try {
            JoinPayload.decoded("{\"code\":\"$code\"}"); fail("incomplete payload must fail")
        } catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("incomplete")) }
    }

    @Test
    fun joinerMachineSignsOnlyWhileAdvertising() {
        val machine = JoinerPresenceMachine()
        val challenge = Presence.challengeWriteValue(Hex.decode(nonceHex), Hex.decode(parentHex))!!
        var calls = 0
        assertFalse(machine.onChallenge(challenge) { _, _ -> calls++; ByteArray(64) })
        assertEquals(0, calls)
        machine.onStart()
        assertEquals(JoinerPresenceState.ADVERTISING, machine.state)
        assertFalse(machine.onChallenge(ByteArray(10)) { _, _ -> ByteArray(64) })
        assertEquals(JoinerPresenceState.ADVERTISING, machine.state)
        assertTrue(machine.onChallenge(challenge) { n, p ->
            assertArrayEquals(Hex.decode(nonceHex), n); assertArrayEquals(Hex.decode(parentHex), p)
            ByteArray(64) { 0x2A }
        })
        assertEquals(JoinerPresenceState.RESPONDED, machine.state)
        assertEquals(64, machine.signature!!.size)
        machine.onStop()
        assertEquals(JoinerPresenceState.STOPPED, machine.state)
        assertNull(machine.signature)
    }

    @Test
    fun parentMachineWalksTheExchangeInOrder() {
        val m = ParentExchangeMachine()
        assertFalse(m.onResponse(ByteArray(64)))
        assertTrue(m.begin()); assertTrue(m.onConnected())
        assertTrue(m.onDiscovered(hasIdentity = true))
        assertEquals(ParentExchangeStep.READING_IDENTITY, m.step)
        assertFalse(m.onResponse(ByteArray(64)))
        assertTrue(m.onIdentityRead(Presence.identityValueForCode(code, " Kid ")))
        assertEquals("Kid", m.joinerName)
        assertArrayEquals(Presence.serviceDataForCode(code), m.identityToken)
        assertTrue(m.onChallengeWritten())
        assertFalse(m.onResponse(ByteArray(10)))
        assertEquals(ParentExchangeStep.READING_RESPONSE, m.step)
        assertTrue(m.onResponse(ByteArray(64) { 0x11 }))
        assertEquals(ParentExchangeStep.DONE, m.step)
        // Fail after done is a no-op.
        m.fail("late"); assertEquals(ParentExchangeStep.DONE, m.step)

        val noIdentity = ParentExchangeMachine()
        noIdentity.begin(); noIdentity.onConnected()
        assertTrue(noIdentity.onDiscovered(hasIdentity = false))
        assertEquals(ParentExchangeStep.WRITING_CHALLENGE, noIdentity.step)
        noIdentity.fail("gone"); assertEquals(ParentExchangeStep.FAILED, noIdentity.step)
        assertEquals("gone", noIdentity.failure)
    }

    @Test
    fun bluetoothStatePlainWords() {
        assertEquals("Turn on Bluetooth to join in person.", PresenceBluetoothState.BLUETOOTH_OFF.parentMessage())
        assertEquals("Turn on Bluetooth so a parent nearby can approve you.", PresenceBluetoothState.BLUETOOTH_OFF.joinerMessage())
        assertTrue(PresenceBluetoothState.PERMISSION_DENIED.parentMessage()!!.contains("Settings"))
        assertNull(PresenceBluetoothState.READY.parentMessage())
    }
}
