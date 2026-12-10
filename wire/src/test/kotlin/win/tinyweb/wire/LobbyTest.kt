package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Contract tests for the 177/178 lobby protocol. Expected digests
 * and signatures below were computed from `lobby.rs` (Rust spec:
 * SHA256 over the domain + length-prefixed fields, Ed25519 by the
 * device key over that digest) with an independent Python
 * implementation — not from the Kotlin code under test.
 *
 * Device identity used for signatures: seed 0x42*32, whose public
 * key is 2152f8d1…881db12 (derived independently).
 */
class LobbyTest {

    private val memberBytes = ByteArray(32) { it.toByte() } // 00..1f
    private val memberHex = "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f"
    private val devicePubHex = "2152f8d19b791d24453242e15f2eab6cb7cffa7b6a5ed30097960e069881db12"
    private val deviceSeed = ByteArray(32) { 0x42.toByte() }
    private val identity = Identity(
        memberPubkey = memberBytes,
        memberSecret = ByteArray(32) { 0x07.toByte() },
        devicePubkey = Hex.decode(devicePubHex),
        deviceSecret = deviceSeed,
        displayName = "Tester",
        deviceLabel = "android-test",
        enrolled = true,
    )

    @Test fun contentTypesAre177And178() {
        assertEquals(177, ContentTypes.LOBBY_PRESENCE)
        assertEquals(178, ContentTypes.LOBBY_SIGNAL)
        assertEquals("game-room", Lobby.ROOM_NAME)
        assertEquals(6, Lobby.MAX_OCCUPANTS)
        assertEquals(20L, Lobby.HEARTBEAT_INTERVAL_SECONDS)
        assertEquals(3L, Lobby.POLL_INTERVAL_SECONDS)
    }

    @Test fun presenceDigestMatchesRustSpec() {
        // member 00..1f, device 20..3f (raw ranges), computed in Python from lobby.rs.
        val deviceRange = ByteArray(32) { (32 + it).toByte() }
        val digest = Digests.lobbyPresenceDigest("game-room", "join", 1_700_000_000L, memberBytes, deviceRange)
        assertEquals("972ab457641ecf8d65c90cb808c788102c99e2e09c1c02867dbcfa9eaebdebb2", Hex.encode(digest))
    }

    @Test fun signalDigestMatchesRustSpec() {
        val toDevice = ByteArray(32) { (64 + it).toByte() }
        val toMember = ByteArray(32) { (96 + it).toByte() }
        val fromMember = ByteArray(32) { (128 + it).toByte() }
        val fromDevice = ByteArray(32) { (160 + it).toByte() }
        val digest = Digests.lobbySignalDigest(
            "game-room", toDevice, toMember, "offer", "v=0 o=- 1 1 IN IP4 127.0.0.1",
            1_700_000_100L, fromMember, fromDevice,
        )
        assertEquals("6054a4e6f4143a6a09bc0558ef688bebe4851e3c402fda8889839a07255b28ae", Hex.encode(digest))
    }

    @Test fun presenceEnvelopeCarriesExactJsonAndFixedSignature() {
        val envelope = LobbyRecords.buildPresenceEnvelope(identity, "join", now = 1_700_000_000L)
        assertEquals(177, envelope.header.contentType)
        assertEquals(1_700_000_000L, envelope.header.timestamp)
        assertEquals(devicePubHex, Hex.encode(envelope.header.senderPubkey))
        val expectedJson =
            """{"action":"join","actor_device_pubkey":"$devicePubHex","actor_member_pubkey":"$memberHex","room":"game-room","signature":"9015c9506266ba5f2d06101a482a68909722f5c105e7265a0a79b44313bf0f1c060071a0b38e2bda900883270b5abd8f2d8e98e4e40125537847377be1ad2406","ts":1700000000}"""
        assertEquals(expectedJson, String(envelope.payloadCiphertext, Charsets.UTF_8))
        val parsed = LobbyRecords.presencePayloadInEnvelope(envelope)
        assertTrue(LobbyRecords.verifyPresence(parsed))
        assertEquals(
            "6abfa8862f0e8b8b4f2216b6bdb16ad8eefc81ef152a1cec9cebf519699f429c",
            Hex.encode(Digests.lobbyPresenceDigest(parsed.room, parsed.action, parsed.ts, Hex.decode(parsed.actorMemberPubkey), Hex.decode(parsed.actorDevicePubkey))),
        )
        // Envelope signature verifies under the device key.
        assertTrue(Crypto.ed25519Verify(envelope.signature, Digests.envelopeDigest(envelope.header, envelope.payloadCiphertext), envelope.header.senderPubkey))
    }

    @Test fun signalEnvelopeCarriesExactJsonAndFixedSignature() {
        val toDeviceHex = "404142434445464748494a4b4c4d4e4f505152535455565758595a5b5c5d5e5f"
        val toMemberHex = "606162636465666768696a6b6c6d6e6f707172737475767778797a7b7c7d7e7f"
        // from_member in the fixed digest is the 80..9f range; build the
        // payload directly so the fixed signal digest/signature are pinned.
        val fromMember = ByteArray(32) { (128 + it).toByte() }
        val digest = Digests.lobbySignalDigest(
            "game-room", Hex.decode(toDeviceHex), Hex.decode(toMemberHex), "offer",
            "v=0 o=- 1 1 IN IP4 127.0.0.1", 1_700_000_100L, fromMember, Hex.decode(devicePubHex),
        )
        assertEquals("d028dad860d21bae8e48eba4c195c0ba6bd513ac96ed9e7f2f63fbadc5ece809", Hex.encode(digest))
        val sig = Crypto.ed25519Sign(digest, deviceSeed)
        assertEquals(
            "b026d6fd5fd7d2e33a7a5a16bbe2451d0a7010b227efcf6d5cee9eef7cdbc6bad0761fd60073faf31813605996e5595b34ebce0ffecfd50e6b680851edd6fd08",
            Hex.encode(sig),
        )
        // Full envelope through the builder: from keys come from the identity.
        val envelope = LobbyRecords.buildSignalEnvelope(
            identity, toDeviceHex, toMemberHex, "offer", "v=0 o=- 1 1 IN IP4 127.0.0.1", now = 1_700_000_100L,
        )
        assertEquals(178, envelope.header.contentType)
        val parsed = LobbyRecords.signalPayloadInEnvelope(envelope)
        assertEquals(toDeviceHex, parsed.to)
        assertEquals(toMemberHex, parsed.toMemberPubkey)
        assertEquals(memberHex, parsed.fromMemberPubkey)
        assertEquals(devicePubHex, parsed.fromDevicePubkey)
        assertTrue(LobbyRecords.verifySignal(parsed))
        // A tampered payload no longer verifies.
        assertFalse(LobbyRecords.verifySignal(parsed.copy(data = "tampered")))
    }

    @Test fun presencePayloadParsesBoxKeyOrderAndRejectsBadAction() {
        // Rust `json!` key order (room first), as the box emits/stores it.
        val boxJson =
            """{"room":"game-room","action":"heartbeat","ts":1700000000,"actor_member_pubkey":"$memberHex","actor_device_pubkey":"$devicePubHex","signature":"${"ab".repeat(64)}"}"""
        val parsed = LobbyRecords.parsePresencePayload(boxJson.toByteArray(Charsets.UTF_8))
        assertEquals("heartbeat", parsed.action)
        assertEquals(1_700_000_000L, parsed.ts)
        try {
            LobbyRecords.parsePresencePayload(
                """{"room":"game-room","action":"dance","ts":1,"actor_member_pubkey":"$memberHex","actor_device_pubkey":"$devicePubHex","signature":"${"ab".repeat(64)}"}""".toByteArray(Charsets.UTF_8),
            )
            fail("unknown action must be rejected")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("unknown presence action"))
        }
        try {
            LobbyRecords.buildPresenceEnvelope(identity, "dance")
            fail("builder must reject unknown action")
        } catch (e: IllegalArgumentException) { }
    }

    @Test fun signalPayloadParsesBoxShapeAndRejectsBadKind() {
        val boxJson =
            """{"room":"game-room","to":"${"11".repeat(32)}","kind":"ice","data":"cand","ts":1700000100,"from_member_pubkey":"$memberHex","from_device_pubkey":"$devicePubHex","to_member_pubkey":"${"22".repeat(32)}","signature":"${"cd".repeat(64)}"}"""
        val parsed = LobbyRecords.parseSignalPayload(boxJson.toByteArray(Charsets.UTF_8))
        assertEquals("ice", parsed.kind)
        assertEquals("cand", parsed.data)
        try {
            LobbyRecords.parseSignalPayload(boxJson.replace("\"ice\"", "\"ring\"").toByteArray(Charsets.UTF_8))
            fail("unknown kind must be rejected")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("unknown lobby signal kind"))
        }
    }

    @Test fun presencePresenceRuleMatchesBoxTtl() {
        assertTrue(LobbyRecords.isPresent("join", 1000, 1000))
        assertTrue(LobbyRecords.isPresent("heartbeat", 1000, 1059))
        assertFalse(LobbyRecords.isPresent("heartbeat", 1000, 1060))
        assertFalse(LobbyRecords.isPresent("leave", 1000, 1001))
    }

    @Test fun nodeClientParsesBoxPresenceAndSignalReplies() {
        val presenceJson =
            """{"room":"game-room","members":[{"member_pubkey":"$memberHex","device_pubkey":"$devicePubHex","action":"join","ts":1700000000}],"count":1}"""
        val occupants = NodeClient.parseLobbyPresence(presenceJson)
        assertEquals(1, occupants.size)
        assertEquals(memberHex, occupants[0].memberPubkey)
        assertEquals(devicePubHex, occupants[0].devicePubkey)
        assertEquals(1_700_000_000L, occupants[0].ts)

        val signalsJson =
            """{"signals":[{"room":"game-room","kind":"offer","to":"${"33".repeat(32)}","from_member_pubkey":"$memberHex","from_device_pubkey":"$devicePubHex","data":"sdp","ts":1700000100}],"count":1}"""
        val signals = NodeClient.parseLobbySignals(signalsJson)
        assertEquals(1, signals.size)
        assertEquals("offer", signals[0].kind)
        assertEquals(1_700_000_100L, signals[0].ts)
        assertTrue(signals[0].dedupeKey.isNotEmpty())
    }

    @Test fun pairingPicksExactlyOneOfferer() {
        assertTrue(LobbyPairing.isOfferer("aa", "bb"))
        assertFalse(LobbyPairing.isOfferer("bb", "aa"))
        assertFalse(LobbyPairing.isOfferer("AA", "aa"))
    }
}
