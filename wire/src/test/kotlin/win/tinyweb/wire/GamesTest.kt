package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Games (content types 174/175): the TWGAME and TWGCHAT
 * digests are pinned against values computed independently
 * from the spec in SETUP_API.md (the same vectors the server
 * tests use), the codecs round-trip, and envelopes verify.
 */
class GamesTest {

    @Test fun digestKATSetout() {
        val record = GameRecord(
            gameId = ByteArray(16) { it.toByte() },
            seq = 0L,
            kind = "setout",
            gameKind = "checkers",
            actorMemberPubkey = ByteArray(32) { 0x11 },
            actorDevicePubkey = ByteArray(32) { 0x22 },
            players = listOf(ByteArray(32) { 0x11 }, ByteArray(32) { 0x33 }),
            payload = ByteArray(0),
            createdAt = 1_700_000_000L,
        )
        assertEquals(
            "9c0548391fa367875aea68959d26718de431224abfb85823297ffa81d2260e1e",
            Hex.encode(Digests.gameRecordDigest(record)),
        )
    }

    @Test fun digestKATMove() {
        val record = GameRecord(
            gameId = ByteArray(16) { it.toByte() },
            seq = 3L,
            kind = "move",
            gameKind = "",
            actorMemberPubkey = ByteArray(32) { 0x33 },
            actorDevicePubkey = ByteArray(32) { 0x44 },
            players = emptyList(),
            payload = byteArrayOf(11, 15),
            createdAt = 1_700_000_060L,
        )
        assertEquals(
            "cdafa3cb46b158fc3b841ff0ca89030612cee8fedf777cc009116160410943ac",
            Hex.encode(Digests.gameRecordDigest(record)),
        )
    }

    @Test fun digestKATChat() {
        val chat = GameChat(
            gameId = ByteArray(16) { it.toByte() },
            chatId = ByteArray(16) { (it + 16).toByte() },
            actorMemberPubkey = ByteArray(32) { 0x11 },
            actorDevicePubkey = ByteArray(32) { 0x22 },
            createdAt = 1_700_000_000L,
            text = "good game",
        )
        assertEquals(
            "f8e5806040de11f45b533cfa1b43822ff7242ba83a9c1d3ec25ab4c4f9a71625",
            Hex.encode(Digests.gameChatDigest(chat)),
        )
    }

    @Test fun codecRoundTrip() {
        val record = GameRecord(
            gameId = ByteArray(16) { 0x07 },
            seq = 5L,
            kind = "move",
            actorMemberPubkey = ByteArray(32) { 0x11 },
            actorDevicePubkey = ByteArray(32) { 0x22 },
            payload = byteArrayOf(21, 13),
            createdAt = 1_700_000_500L,
            signature = ByteArray(64) { 0x55 },
        )
        val decoded = GameRecord.parse(record.serialize())
        assertEquals(Hex.encode(record.gameId), Hex.encode(decoded.gameId))
        assertEquals(record.seq, decoded.seq)
        assertEquals(record.kind, decoded.kind)
        assertEquals(Hex.encode(record.payload), Hex.encode(decoded.payload))
        assertEquals(record.createdAt, decoded.createdAt)
        assertEquals(Hex.encode(record.signature), Hex.encode(decoded.signature))

        val setout = record.copy(
            seq = 0L, kind = "setout", gameKind = "checkers",
            players = listOf(ByteArray(32) { 0x11 }, ByteArray(32) { 0x33 }),
        )
        val decodedSetout = GameRecord.parse(setout.serialize())
        assertEquals(2, decodedSetout.players.size)
        assertEquals(Hex.encode(setout.players[1]), Hex.encode(decodedSetout.players[1]))
        assertEquals("checkers", decodedSetout.gameKind)
    }

    @Test fun envelopesVerifyAndTamperingFails() {
        val alice = Identity.generate("Alice")
        val bob = Identity.generate("Bob")
        val env = Games.buildRecordEnvelope(
            alice,
            GameRecord(
                gameId = ByteArray(16) { 0x07 },
                kind = "setout",
                gameKind = "checkers",
                players = listOf(alice.memberPubkey, bob.memberPubkey),
                createdAt = 1_700_000_500L,
            ),
        )
        assertEquals(ContentTypes.GAME_RECORD, env.header.contentType)
        assertEquals(174, ContentTypes.GAME_RECORD)
        assertEquals(175, ContentTypes.GAME_CHAT)
        val record = GameRecord.parse(env.payloadCiphertext)
        assertEquals(Hex.encode(alice.memberPubkey), Hex.encode(record.actorMemberPubkey))
        assertTrue(Games.verifyRecord(record))
        assertFalse(Games.verifyRecord(record.copy(payload = byteArrayOf(1))))
        assertFalse(Games.verifyRecord(record.copy(seq = 1L)))

        val chatEnv = Games.buildChatEnvelope(
            bob,
            GameChat(
                gameId = ByteArray(16) { 0x07 },
                chatId = ByteArray(16) { 0x03 },
                createdAt = 1_700_000_600L,
                text = "nice jump",
            ),
        )
        assertEquals(ContentTypes.GAME_CHAT, chatEnv.header.contentType)
        val chat = GameChat.parse(chatEnv.payloadCiphertext)
        assertTrue(Games.verifyChat(chat))
        assertFalse(Games.verifyChat(chat.copy(text = "nice jump!")))
    }
}
