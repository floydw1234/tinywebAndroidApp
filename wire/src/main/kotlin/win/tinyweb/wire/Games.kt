package win.tinyweb.wire

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/**
 * Games (K35): a game is a chain of signed [GameRecord]s
 * (content type 174, TWGAME). A "setout" record (seq 0) sets
 * the game out on the table naming the game kind and the
 * players in seat order; "move" records chain on one seq at
 * a time; "resign" and "finish" close the game. The board
 * state is the records replayed. Match chat is a [GameChat]
 * stream (content type 175, TWGCHAT) scoped to the game id —
 * the couch-chat pattern. Signed, not encrypted: a family's
 * games are the family's business, visible inside the house.
 * The node verifies both signatures and enrollment, and
 * enforces the chain rule at submit (one setout per game,
 * next seq only, players only).
 */

/** GameRecord (content.proto fields 1-10), signed-not-encrypted. */
data class GameRecord(
    val gameId: ByteArray = ByteArray(0),
    val seq: Long = 0L,
    val kind: String = "",
    val gameKind: String = "",
    val actorMemberPubkey: ByteArray = ByteArray(0),
    val actorDevicePubkey: ByteArray = ByteArray(0),
    val players: List<ByteArray> = emptyList(),
    val payload: ByteArray = ByteArray(0),
    val createdAt: Long = 0L,
    val signature: ByteArray = ByteArray(0),
) {
    fun serialize(): ByteArray {
        val parts = mutableListOf(
            ProtoWriter.bytesField(1, gameId),
            ProtoWriter.varintField(2, seq),
            ProtoWriter.stringField(3, kind),
            ProtoWriter.stringField(4, gameKind),
            ProtoWriter.bytesField(5, actorMemberPubkey),
            ProtoWriter.bytesField(6, actorDevicePubkey),
        )
        for (p in players) parts.add(ProtoWriter.bytesField(7, p))
        parts.add(ProtoWriter.bytesField(8, payload))
        parts.add(ProtoWriter.varintField(9, createdAt))
        parts.add(ProtoWriter.bytesField(10, signature))
        return ProtoWriter.concat(*parts.toTypedArray())
    }

    companion object {
        val KINDS = setOf("setout", "move", "resign", "finish")

        fun parse(bytes: ByteArray): GameRecord {
            var gameId = ByteArray(0); var seq = 0L; var kind = ""; var gameKind = ""
            var am = ByteArray(0); var ad = ByteArray(0); val players = mutableListOf<ByteArray>()
            var payload = ByteArray(0); var created = 0L; var sig = ByteArray(0)
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> gameId = r.readBytes()
                    2 -> seq = r.readVarintValue()
                    3 -> kind = String(r.readBytes(), Charsets.UTF_8)
                    4 -> gameKind = String(r.readBytes(), Charsets.UTF_8)
                    5 -> am = r.readBytes()
                    6 -> ad = r.readBytes()
                    7 -> players.add(r.readBytes())
                    8 -> payload = r.readBytes()
                    9 -> created = r.readVarintValue()
                    10 -> sig = r.readBytes()
                    else -> r.skip(wt)
                }
            }
            return GameRecord(gameId, seq, kind, gameKind, am, ad, players, payload, created, sig)
        }
    }
}

/** GameChat (content.proto fields 1-7), signed-not-encrypted. */
data class GameChat(
    val gameId: ByteArray = ByteArray(0),
    val chatId: ByteArray = ByteArray(0),
    val actorMemberPubkey: ByteArray = ByteArray(0),
    val actorDevicePubkey: ByteArray = ByteArray(0),
    val createdAt: Long = 0L,
    val text: String = "",
    val signature: ByteArray = ByteArray(0),
) {
    fun serialize(): ByteArray = ProtoWriter.concat(
        ProtoWriter.bytesField(1, gameId),
        ProtoWriter.bytesField(2, chatId),
        ProtoWriter.bytesField(3, actorMemberPubkey),
        ProtoWriter.bytesField(4, actorDevicePubkey),
        ProtoWriter.varintField(5, createdAt),
        ProtoWriter.stringField(6, text),
        ProtoWriter.bytesField(7, signature),
    )

    companion object {
        fun parse(bytes: ByteArray): GameChat {
            var gameId = ByteArray(0); var chatId = ByteArray(0)
            var am = ByteArray(0); var ad = ByteArray(0)
            var created = 0L; var text = ""; var sig = ByteArray(0)
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> gameId = r.readBytes()
                    2 -> chatId = r.readBytes()
                    3 -> am = r.readBytes()
                    4 -> ad = r.readBytes()
                    5 -> created = r.readVarintValue()
                    6 -> text = String(r.readBytes(), Charsets.UTF_8)
                    7 -> sig = r.readBytes()
                    else -> r.skip(wt)
                }
            }
            return GameChat(gameId, chatId, am, ad, created, text, sig)
        }
    }
}

object Games {
    /** The words in a move, from byte [from] on; null when they are not text, and the move does not count. */
    fun textFrom(payload: ByteArray, from: Int): String? = try {
        // A new decoder refuses broken text; String(bytes) would patch it over.
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(payload, from, payload.size - from)).toString()
    } catch (e: CharacterCodingException) {
        null
    }

    /** Build one signed game-record envelope; actor fields come from [actor]. Non-setout records are canonicalized (players and game kind live on the setout only). */
    fun buildRecordEnvelope(actor: Identity, record: GameRecord): Envelope {
        require(record.gameId.size == 16) { "game_id must be 16 bytes" }
        require(record.kind in GameRecord.KINDS) { "unknown game record kind" }
        val filled = record.copy(
            actorMemberPubkey = actor.memberPubkey,
            actorDevicePubkey = actor.devicePubkey,
            players = if (record.kind == "setout") record.players else emptyList(),
            gameKind = if (record.kind == "setout") record.gameKind else "",
        )
        val sig = Crypto.ed25519Sign(Digests.gameRecordDigest(filled), actor.deviceSecret)
        val signed = filled.copy(signature = sig)
        val payload = signed.serialize()
        val header = EnvelopeHeader(1, ContentTypes.GAME_RECORD, 1, signed.createdAt, actor.devicePubkey, emptyList(), ByteArray(0))
        val envSig = Crypto.ed25519Sign(Digests.envelopeDigest(header, payload), actor.deviceSecret)
        return Envelope(header, ByteArray(24), actor.devicePubkey, payload, emptyList(), envSig)
    }

    fun verifyRecord(record: GameRecord): Boolean {
        if (record.gameId.size != 16) return false
        if (record.kind !in GameRecord.KINDS) return false
        if (record.actorMemberPubkey.size != 32 || record.actorDevicePubkey.size != 32) return false
        if (record.signature.size != 64) return false
        if (record.kind == "setout") {
            if (record.seq != 0L || record.gameKind.isEmpty()) return false
            if (record.players.size !in 2..6 || record.players.any { it.size != 32 }) return false
        } else {
            if (record.seq == 0L || record.players.isNotEmpty() || record.gameKind.isNotEmpty()) return false
        }
        return Crypto.ed25519Verify(record.signature, Digests.gameRecordDigest(record), record.actorDevicePubkey)
    }

    /** Build one signed game-chat envelope; actor fields come from [actor]. */
    fun buildChatEnvelope(actor: Identity, chat: GameChat): Envelope {
        require(chat.gameId.size == 16 && chat.chatId.size == 16) { "game_id and chat_id must be 16 bytes" }
        require(chat.text.isNotEmpty()) { "chat text must not be empty" }
        val filled = chat.copy(
            actorMemberPubkey = actor.memberPubkey,
            actorDevicePubkey = actor.devicePubkey,
        )
        val sig = Crypto.ed25519Sign(Digests.gameChatDigest(filled), actor.deviceSecret)
        val signed = filled.copy(signature = sig)
        val payload = signed.serialize()
        val header = EnvelopeHeader(1, ContentTypes.GAME_CHAT, 1, signed.createdAt, actor.devicePubkey, emptyList(), ByteArray(0))
        val envSig = Crypto.ed25519Sign(Digests.envelopeDigest(header, payload), actor.deviceSecret)
        return Envelope(header, ByteArray(24), actor.devicePubkey, payload, emptyList(), envSig)
    }

    fun verifyChat(chat: GameChat): Boolean {
        if (chat.gameId.size != 16 || chat.chatId.size != 16) return false
        if (chat.actorMemberPubkey.size != 32 || chat.actorDevicePubkey.size != 32) return false
        if (chat.signature.size != 64 || chat.text.isEmpty()) return false
        return Crypto.ed25519Verify(chat.signature, Digests.gameChatDigest(chat), chat.actorDevicePubkey)
    }
}
