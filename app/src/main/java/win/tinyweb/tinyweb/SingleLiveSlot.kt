package win.tinyweb.tinyweb

/**
 * At most one live holder in the whole app process, with a generation
 * number per claim.
 *
 * The joiner's Bluetooth presence GATT server is the case it exists for:
 * every family's screen state has its own [PresenceAdvertiser], and Android
 * lets each of them open a GATT server with the same service. An iPhone
 * nearby then reaches whichever server it finds first, which after an
 * abandoned join was the old one, answering with the old enrollment's
 * identity and no signer. So a join [claim]s the slot: the previous holder
 * is handed back to be shut down, and only the current generation may
 * answer ([isCurrent]). A holder that ends its join [release]s its own
 * generation; a release from a holder that was already taken over does
 * nothing, so a late stop from an old screen cannot end a newer join.
 */
class SingleLiveSlot<T : Any> {
    private var live: T? = null
    private var generation = 0L

    /** A claim: this holder's generation, and the holder it took over (to shut down), if any. */
    data class Claim<T>(val generation: Long, val previous: T?)

    @Synchronized
    fun claim(owner: T): Claim<T> {
        val previous = live?.takeIf { it !== owner }
        generation += 1
        live = owner
        return Claim(generation, previous)
    }

    /** True only for the latest claim, while it has not been released. */
    @Synchronized
    fun isCurrent(generation: Long): Boolean = live != null && generation == this.generation

    /** Ends [generation]'s claim; returns false (and changes nothing) if it is no longer current. */
    @Synchronized
    fun release(generation: Long): Boolean {
        if (live == null || generation != this.generation) return false
        live = null
        return true
    }

    @Synchronized
    fun holder(): T? = live
}

/** The one joiner presence GATT server slot of this app process. */
object JoinerPresenceSlot {
    val slot = SingleLiveSlot<PresenceAdvertiser>()
}
