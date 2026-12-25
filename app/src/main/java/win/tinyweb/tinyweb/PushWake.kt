package win.tinyweb.tinyweb

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import win.tinyweb.wire.CallFingerprint
import win.tinyweb.wire.CallSignalRow
import win.tinyweb.wire.CallStateMachine
import win.tinyweb.wire.Calls

/** Log tag for every FCM push line (token prefixes only, never full tokens). */
internal const val PUSH_LOG_TAG = "TinyWebPush"

/**
 * Pure FCM wake logic (K24), split from the Android/Firebase glue so it
 * is unit-tested on the JVM. The hosted control plane's entire data
 * payload is {"kind":"call-wake"} — no caller name, no content — so a
 * wake only ever means "ask the family box whether a call is waiting".
 */
object CallWake {
    const val DATA_KIND_KEY = "kind"
    const val DATA_KIND_CALL_WAKE = "call-wake"

    fun isCallWake(data: Map<String, String>): Boolean =
        data[DATA_KIND_KEY] == DATA_KIND_CALL_WAKE

    sealed interface Decision {
        /** A live invite is waiting: raise the incoming call for it. */
        data class Ring(val invite: CallSignalRow) : Decision

        /** Nothing live is waiting: do nothing visible. */
        data object NoLiveInvite : Decision

        /**
         * A call is already being handled (ringing, connecting or in a
         * call). When [callIdHex] is the waiting invite's own id this is
         * the no-double-ring guard: the foreground polling path and the
         * push path must never ring the same call twice.
         */
        data class AlreadyHandling(val callIdHex: String) : Decision
    }

    /**
     * Decide what a wake means from the box's pending call signals.
     * A live invite is an `invite` signal inside the ring window whose
     * signed fingerprint matches its SDP — exactly the checks the call
     * state machine applies before it rings, so a wake can never show a
     * call the machine would refuse or a fake call of its own.
     *
     * Liveness is judged from the list itself (the caller fetches the
     * full list for this device, without the foreground poll cursor):
     * an invite with a later decline/end/accept for the same call_id
     * is no longer waiting, even when it is still inside the ring
     * window.
     */
    private fun terminatorsOf(signals: List<CallSignalRow>): List<CallSignalRow> = signals.filter {
        it.kind == Calls.KIND_DECLINE || it.kind == Calls.KIND_END || it.kind == Calls.KIND_ACCEPT
    }

    /** True when [invite] is still waiting under the same rules [decide] applies. */
    private fun isLiveInvite(
        invite: CallSignalRow,
        terminators: List<CallSignalRow>,
        nowSeconds: Long,
    ): Boolean {
        if (invite.kind != Calls.KIND_INVITE) return false
        if (invite.payload.isEmpty() || !CallFingerprint.matches(invite.mediaFingerprint, invite.payload)) return false
        if (invite.createdAt > 0L &&
            (nowSeconds - invite.createdAt).coerceAtLeast(0L) > CallStateMachine.RING_TIMEOUT_SECONDS
        ) return false
        return terminators.none { term ->
            term.callIdHex.equals(invite.callIdHex, ignoreCase = true) && term.createdAt >= invite.createdAt
        }
    }

    /**
     * [overCallIds] are calls this phone already answered, turned down or
     * hung up. This phone's own accept, decline or end goes to the caller,
     * never into its own list, so without them a call it has just finished
     * still looks like it is ringing, and any wake in the next half minute
     * (a text, say) rang it again.
     */
    fun decide(
        signals: List<CallSignalRow>,
        nowSeconds: Long,
        activeCallIdHex: String?,
        overCallIds: Set<String> = emptySet(),
    ): Decision {
        val terminators = terminatorsOf(signals)
        val live = signals
            .filter { isLiveInvite(it, terminators, nowSeconds) }
            .filter { it.callIdHex.lowercase() !in overCallIds }
            .maxByOrNull { it.createdAt }
            ?: return Decision.NoLiveInvite
        val active = activeCallIdHex?.takeIf { it.isNotBlank() }
        if (active != null) {
            return if (active.equals(live.callIdHex, ignoreCase = true)) {
                Decision.AlreadyHandling(live.callIdHex)
            } else {
                Decision.AlreadyHandling(active)
            }
        }
        return Decision.Ring(live)
    }

    /**
     * The only rows the wake-open path (notification tap / full-screen
     * intent) may feed to the call state machine for the tapped call
     * [callIdHex]: that call's own invite when it is still live under
     * the [decide] rules, followed by that call's own ICE candidates
     * in arrival order (the machine queues them until Answer). Every
     * other row in the box's history is left out on purpose: replaying
     * the full history lets an earlier invite claim the machine first
     * and the machine then busy-declines this call — the K31 bug, in
     * which tapping the ringing notification hung up the caller. An
     * empty result means this call is no longer waiting (stale,
     * terminated, or mismatched): show nothing and send nothing.
     */
    fun wakeOpenRows(
        signals: List<CallSignalRow>,
        callIdHex: String,
        nowSeconds: Long,
    ): List<CallSignalRow> {
        if (callIdHex.isBlank()) return emptyList()
        val terminators = terminatorsOf(signals)
        val invite = signals
            .filter { it.callIdHex.equals(callIdHex, ignoreCase = true) }
            .filter { isLiveInvite(it, terminators, nowSeconds) }
            .maxByOrNull { it.createdAt }
            ?: return emptyList()
        val candidates = signals
            .filter {
                it.kind == Calls.KIND_CANDIDATE && it.callIdHex.equals(callIdHex, ignoreCase = true)
            }
            .sortedBy { it.createdAt }
        return listOf(invite) + candidates
    }

    /** Short decision reason for TinyWebPush logs (no caller data, counts only). */
    fun decisionReason(signals: List<CallSignalRow>, decision: Decision): String = when (decision) {
        is Decision.Ring -> "live invite call=${decision.invite.callIdHex.take(8)}"
        is Decision.AlreadyHandling -> "already handling call=${decision.callIdHex.take(8)}"
        Decision.NoLiveInvite -> {
            val invites = signals.count { it.kind == Calls.KIND_INVITE }
            if (invites == 0) "no invites in list" else "no live invite ($invites invite(s), all stale/terminated/mismatched)"
        }
    }
}

/** What one family's box said about a call wake. */
class WakeAnswer(val family: Family, val signals: List<CallSignalRow>, val decision: CallWake.Decision)

/**
 * A wake does not say which family is calling, so every family's box is
 * asked, all at once: the first with a call waiting answers for the
 * phone, without waiting on a box that cannot be reached. [ask] blocks,
 * and returns null when its box did not answer. Null: nobody is calling.
 */
suspend fun findWaitingCall(
    families: List<Family>,
    nowSeconds: Long,
    ask: (Family) -> List<CallSignalRow>?,
): WakeAnswer? {
    val asking = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val answers = Channel<WakeAnswer?>(Channel.UNLIMITED)
    for (family in families) asking.launch {
        answers.send(
            try {
                ask(family)?.let {
                    val decision = CallWake.decide(
                        it, nowSeconds, ActiveCallRegistry.activeCall(nowSeconds), ActiveCallRegistry.overCalls(nowSeconds),
                    )
                    WakeAnswer(family, it, decision)
                }
            } catch (e: Exception) { null },
        )
    }
    try {
        repeat(families.size) {
            val answer = answers.receive()
            if (answer != null && answer.decision != CallWake.Decision.NoLiveInvite) return answer
        }
        return null
    } finally {
        asking.cancel()
    }
}

/**
 * Process-wide record of the call currently being presented, shared by
 * the families' models and the push path (the FCM service, same
 * process). This is the runtime half of the no-double-ring guard that
 * [CallWake.decide] expresses purely.
 */
object ActiveCallRegistry {
    private var callIdHex: String? = null
    private var until = Long.MAX_VALUE

    @Synchronized
    fun activeCall(nowSeconds: Long): String? = callIdHex.takeIf { nowSeconds < until }

    /** A family's model is presenting [callIdHex], and clears it when the call is over. */
    @Synchronized
    fun markActive(callIdHex: String) {
        if (callIdHex.isNotBlank()) { this.callIdHex = callIdHex; until = Long.MAX_VALUE }
    }

    /**
     * A notification is ringing for [callIdHex]. Nobody may ever open it,
     * so it counts only for as long as a call rings.
     */
    @Synchronized
    fun markRinging(callIdHex: String, nowSeconds: Long) {
        if (callIdHex.isNotBlank()) { this.callIdHex = callIdHex; until = nowSeconds + CallStateMachine.RING_TIMEOUT_SECONDS }
    }

    /** Calls that were presented here and are over, lowercase id to when. */
    private val over = mutableMapOf<String, Long>()

    /**
     * [callIdHex] was presented here and is over: answered and hung up, or
     * turned down. It is never rung again, for as long as its invite could
     * still look live.
     */
    @Synchronized
    fun markOver(callIdHex: String, nowSeconds: Long) {
        if (callIdHex.isBlank()) return
        over.entries.removeAll { nowSeconds - it.value > OVER_KEPT_SECONDS }
        over[callIdHex.lowercase()] = nowSeconds
    }

    @Synchronized
    fun overCalls(nowSeconds: Long): Set<String> =
        over.filterValues { nowSeconds - it <= OVER_KEPT_SECONDS }.keys.toSet()

    /** Longer than any invite stays live, with room for a phone clock that is behind. */
    private const val OVER_KEPT_SECONDS = 10 * 60L

    /** Forget [callIdHex], or with none everything, finished calls too (the phone is reset). */
    @Synchronized
    fun clear(callIdHex: String? = null) {
        if (callIdHex == null) over.clear()
        if (callIdHex == null || this.callIdHex.equals(callIdHex, ignoreCase = true)) this.callIdHex = null
    }
}

/** Pure registration gate + log-safe token rendering (K24). */
object PushRegistrationLogic {
    /** Only an enrolled phone (identity + node) with a real token registers. */
    fun shouldRegister(enrolled: Boolean, token: String?): Boolean =
        enrolled && !token.isNullOrBlank()

    /** First 8 characters for logs; never log a full push token. */
    fun tokenPrefix(token: String?): String = token?.take(8) ?: ""

    /** Box `environment` for a registration, derived from the build like iOS: debug is sandbox, release is production. */
    fun pushEnvironment(isDebug: Boolean): String = if (isDebug) "sandbox" else "production"
}
