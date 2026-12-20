package win.tinyweb.tinyweb

import win.tinyweb.wire.Lobby
import win.tinyweb.wire.LobbyPairing

/**
 * Whether this phone is still in the voice lobby, by what the box
 * lists and whether it takes our heartbeats (iOS `LobbySession`
 * `poll`/`comeBack`/`sendHeartbeat`). The lobby never shows someone
 * as in it when the others can't hear them: missing from the box's
 * list, we step in once more; missing again, or unheard for a whole
 * presence lifetime, we are out and say so.
 */
internal class LobbyStanding(
    private val lifetimeMillis: Long = Lobby.PRESENCE_TTL_SECONDS * 1000L,
) {
    enum class Step { STAY, COME_BACK, DROP }

    /** The box had dropped us and we have asked to be let back in. */
    var isComingBack: Boolean = false
        private set
    private var lastHeardAt: Long = 0L

    /** The box took a join or heartbeat from us at [at] (ms). */
    fun heard(at: Long) {
        lastHeardAt = at
    }

    /** A new visit: nothing from an earlier one counts. */
    fun reset() {
        isComingBack = false
        lastHeardAt = 0L
    }

    /** The box's latest list arrived; [listed] is whether it names this phone. */
    fun listed(listed: Boolean): Step = when {
        listed -> { isComingBack = false; Step.STAY }
        isComingBack -> Step.DROP
        else -> { isComingBack = true; Step.COME_BACK }
    }

    /** A heartbeat failed at [at] (ms): true when we have been unheard too long to still be listed. */
    fun heartbeatFailedDrops(at: Long): Boolean = at - lastHeardAt >= lifetimeMillis
}

/**
 * When each other person last stepped in, as their join record says
 * (iOS `joinTimes`). A newer join than the one we connected to means
 * their app restarted and the voice we hold reaches nobody: the one
 * who offers starts over, the other waits for the new offer.
 */
internal class LobbyJoinTimes {
    private val joinTimes = mutableMapOf<String, Long>()

    /** True when the voice held for [peerHex] should be hung up so the next poll offers afresh. */
    fun startOver(myHex: String, peerHex: String, action: String, ts: Long, haveVoice: Boolean): Boolean {
        if (action != Lobby.ACTION_JOIN) return false
        val peer = peerHex.lowercase()
        val before = joinTimes[peer]
        joinTimes[peer] = ts
        return haveVoice && before != ts && LobbyPairing.isOfferer(myHex, peer)
    }

    fun forget(peerHex: String) {
        joinTimes.remove(peerHex.lowercase())
    }

    fun clear() = joinTimes.clear()
}
