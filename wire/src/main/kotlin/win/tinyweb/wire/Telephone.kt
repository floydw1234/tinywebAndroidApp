package win.tinyweb.wire

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/**
 * Drawing telephone: the party game, mirroring the iOS
 * wire module. Each player owns a book; books pass hand
 * to hand, phrases become drawings become phrases. There
 * is no winner — when every book has been through every
 * hand it comes home, and the books are the fun.
 */
object Telephone {
    const val MIN_PLAYERS = 3
    /** The box seats at most 6 players at any game table. */
    const val MAX_PLAYERS = 6
    const val MAX_PHRASE_LENGTH = 140

    const val ACTION_PHRASE = 1
    const val ACTION_DRAWING = 2

    fun encodePhrase(text: String): ByteArray =
        byteArrayOf(ACTION_PHRASE.toByte()) + text.toByteArray(Charsets.UTF_8)

    fun encodeDrawing(blobId: ByteArray): ByteArray =
        byteArrayOf(ACTION_DRAWING.toByte()) + blobId
}

/** One entry in a book: who made it, and what it is. */
data class TelephoneEntry(
    val seat: Int,
    val isDrawing: Boolean,
    val text: String? = null,
    val blobIdHex: String? = null,
)

/**
 * The folded books. In round r, book b sits with seat
 * (b + r) mod N, where r is how many entries the book
 * already has — so the holder of every book is always
 * determined, entries can land in any order, and each
 * (book, round) has exactly one rightful author.
 */
data class TelephoneState(
    val playerCount: Int,
    val books: List<List<TelephoneEntry>> =
        List(playerCount.coerceAtLeast(0)) { emptyList() },
) {
    val isComplete: Boolean
        get() = playerCount >= Telephone.MIN_PLAYERS &&
            books.all { it.size >= playerCount }

    /**
     * The book waiting in [seat]'s hands, if any: the
     * lowest-indexed unfinished book whose next entry is
     * theirs to make. Deterministic, so the phone showing
     * the book and the fold crediting the entry agree.
     */
    fun bookInHand(seat: Int): Int? {
        if (playerCount < Telephone.MIN_PLAYERS || playerCount > Telephone.MAX_PLAYERS) {
            return null
        }
        for (b in books.indices) {
            if (books[b].size < playerCount && (b + books[b].size) % playerCount == seat) {
                return b
            }
        }
        return null
    }

    /** Books alternate phrase, drawing, phrase… */
    fun expectedIsDrawing(book: Int): Boolean = books[book].size % 2 == 1

    /**
     * Apply one entry payload from [seat]; returns the new
     * state, or null when it is not their book, not the
     * right kind for the round, or malformed.
     */
    fun applyAction(payload: ByteArray, seat: Int): TelephoneState? {
        if (playerCount < Telephone.MIN_PLAYERS || playerCount > Telephone.MAX_PLAYERS) {
            return null
        }
        if (seat < 0 || seat >= playerCount) return null
        val book = bookInHand(seat) ?: return null
        val wantDrawing = expectedIsDrawing(book)
        if (payload.isEmpty()) return null
        return when (payload[0].toInt() and 0xFF) {
            Telephone.ACTION_PHRASE -> {
                if (wantDrawing) return null
                val text = decodeUtf8Strict(payload, 1, payload.size - 1) ?: return null
                if (text.isBlank()) return null
                if (text.codePointCount(0, text.length) > Telephone.MAX_PHRASE_LENGTH) {
                    return null
                }
                copy(books = books.mapIndexed { idx, entries ->
                    if (idx == book) entries + TelephoneEntry(seat, false, text = text) else entries
                })
            }
            Telephone.ACTION_DRAWING -> {
                if (!wantDrawing || payload.size != 33) return null
                val blobHex = Hex.encode(payload.copyOfRange(1, 33))
                copy(books = books.mapIndexed { idx, entries ->
                    if (idx == book) entries + TelephoneEntry(seat, true, blobIdHex = blobHex) else entries
                })
            }
            else -> null
        }
    }

    private fun decodeUtf8Strict(bytes: ByteArray, offset: Int, length: Int): String? {
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, offset, length))
                .toString()
        } catch (e: Exception) {
            null
        }
    }
}
