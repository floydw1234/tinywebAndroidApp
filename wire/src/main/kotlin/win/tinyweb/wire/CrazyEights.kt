package win.tinyweb.wire

/**
 * Crazy Eights rules and the commit-reveal deck protocol,
 * mirroring the iOS wire module. Both players commit a
 * salt, both reveal, and the deck is shuffled from the two
 * salts together — neither side chose or knew the deck
 * before both were locked in. A reveal that does not match
 * its commitment is a caught cheat, like battleship.
 *
 * Cards are 0–51: suit = id / 13 (♠♥♦♣), rank = id % 13
 * (0 = A … 12 = K). Hands live in the fold (computed from
 * the deck); the app shows only your own, the same
 * family-box trust model as dominoes.
 */
object CrazyEights {
    const val HAND_SIZE = 7

    const val ACTION_COMMIT = 1
    const val ACTION_REVEAL = 2
    const val ACTION_PLAY = 3
    const val ACTION_DRAW = 4
    const val ACTION_PASS = 5

    /** Salt commitment: SHA256("TWSALT\0" || gameId || member || salt). */
    fun saltCommitment(gameId: ByteArray, member: ByteArray, salt: ByteArray): ByteArray {
        val input = "TWSALT\u0000".toByteArray(Charsets.UTF_8) + gameId + member + salt
        return Digests.sha256(input)
    }

    fun encodeCommit(hash: ByteArray): ByteArray = byteArrayOf(ACTION_COMMIT.toByte()) + hash

    fun encodeReveal(salt: ByteArray): ByteArray = byteArrayOf(ACTION_REVEAL.toByte()) + salt

    fun encodePlay(card: Int, declaredSuit: Int?): ByteArray =
        byteArrayOf(ACTION_PLAY.toByte(), card.toByte(), (declaredSuit ?: 255).toByte())

    fun encodeDraw(): ByteArray = byteArrayOf(ACTION_DRAW.toByte())

    fun encodePass(): ByteArray = byteArrayOf(ACTION_PASS.toByte())

    fun suit(card: Int): Int = card / 13

    fun rank(card: Int): Int = card % 13

    fun isEight(card: Int): Boolean = rank(card) == 7

    /**
     * The shuffle: cards 0–51 Fisher-Yates'd by the byte
     * stream of SHA256(seed || counter u32le) blocks, four
     * bytes (big-endian) per swap — byte-for-byte the iOS
     * shuffle, so both phones deal the same deck.
     */
    fun shuffledDeck(seed: ByteArray): List<Int> {
        val bytes = ArrayList<Byte>(512)
        var counter = 0
        while (bytes.size < 512) {
            val input = seed + byteArrayOf(
                (counter and 0xff).toByte(),
                ((counter shr 8) and 0xff).toByte(),
                ((counter shr 16) and 0xff).toByte(),
                ((counter shr 24) and 0xff).toByte(),
            )
            Digests.sha256(input).forEach { bytes.add(it) }
            counter++
        }
        val deck = (0 until 52).toMutableList()
        var cursor = 0
        for (i in 51 downTo 1) {
            var value = 0L
            repeat(4) {
                value = (value shl 8) or (bytes[cursor].toInt() and 0xFF).toLong()
                cursor++
            }
            val j = (value % (i + 1)).toInt()
            val tmp = deck[i]
            deck[i] = deck[j]
            deck[j] = tmp
        }
        return deck
    }

    /** The deck seed once both salts are revealed. */
    fun deckSeed(gameId: ByteArray, salt0: ByteArray, salt1: ByteArray): ByteArray =
        Digests.sha256(gameId + salt0 + salt1)

    /**
     * A new stock from the discard pile under its top card,
     * when the stock runs out. The order is the shuffle of
     * SHA256("TWRESHUFFLE\0" || deck seed || the cards, in
     * pile order) — nobody chooses it, both phones compute the
     * same one, and each reshuffle differs because the pile
     * it comes from does. Byte-for-byte the iOS reshuffle.
     */
    fun reshuffled(deckSeed: ByteArray, cards: List<Int>): List<Int> {
        val input = "TWRESHUFFLE\u0000".toByteArray(Charsets.UTF_8) + deckSeed +
            ByteArray(cards.size) { cards[it].toByte() }
        val order = shuffledDeck(Digests.sha256(input))
        val keep = cards.toSet()
        return order.filter { it in keep }
    }

    fun canPlay(card: Int, currentSuit: Int, topRank: Int): Boolean =
        isEight(card) || suit(card) == currentSuit || rank(card) == topRank
}

/**
 * The folded card table. Hands are full card lists (the
 * fold knows the deck); the UI filters to your own hand.
 * Commits and salts are stored as hex, like battleship.
 */
data class CrazyEightsState(
    val commits: List<String?> = listOf(null, null),
    val salts: List<String?> = listOf(null, null),
    val hands: List<List<Int>> = listOf(emptyList(), emptyList()),
    val stock: List<Int> = emptyList(),
    val discard: List<Int> = emptyList(),
    val currentSuit: Int = 0,
    val consecutivePasses: Int = 0,
    val cheatSeat: Int? = null,
    /** Whose turn it is once dealt. Playing or passing
     *  hands it over; drawing keeps it. */
    val turnSeat: Int = 0,
) {
    val bothRevealed: Boolean get() = salts.all { it != null }
    val dealt: Boolean get() = discard.isNotEmpty()
    val topCard: Int? get() = discard.lastOrNull()
    val topRank: Int get() = discard.lastOrNull()?.let { CrazyEights.rank(it) } ?: -1

    /** Drawing is possible while the stock has cards, or the
     *  pile under the top card can be shuffled into a new one. */
    val canDraw: Boolean get() = stock.isNotEmpty() || discard.size > 1

    fun playableCards(seat: Int): List<Int> {
        if (topCard == null) return emptyList()
        return hands[seat].filter { CrazyEights.canPlay(it, currentSuit, topRank) }
    }

    /** Deal once both salts are in. */
    private fun dealt(gameId: ByteArray): CrazyEightsState {
        if (!bothRevealed || dealt || hands[0].isNotEmpty()) return this
        val seed = CrazyEights.deckSeed(
            gameId,
            Hex.decode(salts[0]!!),
            Hex.decode(salts[1]!!),
        )
        val deck = CrazyEights.shuffledDeck(seed)
        return copy(
            hands = listOf(
                deck.subList(0, CrazyEights.HAND_SIZE),
                deck.subList(CrazyEights.HAND_SIZE, 2 * CrazyEights.HAND_SIZE),
            ),
            discard = listOf(deck[2 * CrazyEights.HAND_SIZE]),
            currentSuit = CrazyEights.suit(deck[2 * CrazyEights.HAND_SIZE]),
            stock = deck.drop(2 * CrazyEights.HAND_SIZE + 1),
        )
    }

    /** The top card stays; the rest of the pile becomes the stock. */
    private fun reshuffledUnderTop(gameId: ByteArray): CrazyEightsState {
        val seed = CrazyEights.deckSeed(gameId, Hex.decode(salts[0]!!), Hex.decode(salts[1]!!))
        return copy(
            stock = CrazyEights.reshuffled(seed, discard.dropLast(1)),
            discard = listOf(discard.last()),
        )
    }

    /**
     * Apply one action payload for [seat]; returns the new
     * state, or null when the action is illegal (the fold
     * skips it, seq consumed). A reveal that misses its
     * commitment returns a state with cheatSeat set — the
     * record stands and the fold ends the game.
     */
    fun applyAction(
        payload: ByteArray,
        seat: Int,
        gameId: ByteArray,
        players: List<ByteArray>,
    ): CrazyEightsState? {
        if (seat != 0 && seat != 1) return null
        if (cheatSeat != null) return null
        if (payload.isEmpty()) return null
        return when (payload[0].toInt() and 0xFF) {
            CrazyEights.ACTION_COMMIT -> {
                if (payload.size != 33 || commits[seat] != null) return null
                copy(commits = commits.mapIndexed { idx, c ->
                    if (idx == seat) Hex.encode(payload.copyOfRange(1, 33)) else c
                })
            }
            CrazyEights.ACTION_REVEAL -> {
                val committed = commits[seat] ?: return null
                if (payload.size != 33 || salts[seat] != null) return null
                val salt = payload.copyOfRange(1, 33)
                val expect = CrazyEights.saltCommitment(gameId, players[seat], salt)
                if (!expect.contentEquals(Hex.decode(committed))) {
                    return copy(cheatSeat = seat)
                }
                copy(salts = salts.mapIndexed { idx, s ->
                    if (idx == seat) Hex.encode(salt) else s
                }).dealt(gameId)
            }
            CrazyEights.ACTION_PLAY -> {
                if (payload.size != 3 || !bothRevealed || topCard == null) return null
                val card = payload[1].toInt() and 0xFF
                val declared = payload[2].toInt() and 0xFF
                if (!hands[seat].contains(card)) return null
                if (!CrazyEights.canPlay(card, currentSuit, topRank)) return null
                if (CrazyEights.isEight(card)) {
                    if (declared !in 0..3) return null
                } else if (declared != 255) {
                    return null
                }
                copy(
                    hands = hands.mapIndexed { idx, hand ->
                        if (idx == seat) hand.filter { it != card } else hand
                    },
                    discard = discard + card,
                    currentSuit = if (CrazyEights.isEight(card)) declared else CrazyEights.suit(card),
                    consecutivePasses = 0,
                    turnSeat = 1 - seat,
                )
            }
            CrazyEights.ACTION_DRAW -> {
                if (!bothRevealed || topCard == null || !canDraw) return null
                if (playableCards(seat).isNotEmpty()) return null
                val from = if (stock.isNotEmpty()) this else reshuffledUnderTop(gameId)
                from.copy(
                    hands = from.hands.mapIndexed { idx, hand ->
                        if (idx == seat) hand + from.stock.first() else hand
                    },
                    stock = from.stock.drop(1),
                    consecutivePasses = 0,
                )
            }
            // Passing stays legal on an empty stock, as it always
            // was, so recorded games fold as they did; the boards
            // offer it only when there is nothing left to shuffle.
            CrazyEights.ACTION_PASS -> {
                if (!bothRevealed || topCard == null || stock.isNotEmpty()) return null
                if (playableCards(seat).isNotEmpty()) return null
                copy(consecutivePasses = consecutivePasses + 1, turnSeat = 1 - seat)
            }
            else -> null
        }
    }
}
