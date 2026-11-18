package win.tinyweb.tinyweb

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
     */
    fun decide(
        signals: List<CallSignalRow>,
        nowSeconds: Long,
        activeCallIdHex: String?,
    ): Decision {
        val live = signals
            .filter { it.kind == Calls.KIND_INVITE }
            .filter { it.payload.isNotEmpty() && CallFingerprint.matches(it.mediaFingerprint, it.payload) }
            .filter { row ->
                row.createdAt <= 0L ||
                    (nowSeconds - row.createdAt).coerceAtLeast(0L) <= CallStateMachine.RING_TIMEOUT_SECONDS
            }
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
}

/**
 * Process-wide record of the call currently being presented, shared by
 * the foreground polling path (AppViewModel) and the push path (the
 * FCM service, same process). This is the runtime half of the
 * no-double-ring guard that [CallWake.decide] expresses purely.
 */
object ActiveCallRegistry {
    @Volatile
    var activeCallIdHex: String? = null
        private set

    @Synchronized
    fun markActive(callIdHex: String) {
        if (callIdHex.isNotBlank()) activeCallIdHex = callIdHex
    }

    @Synchronized
    fun clear(callIdHex: String? = null) {
        if (callIdHex == null || activeCallIdHex.equals(callIdHex, ignoreCase = true)) {
            activeCallIdHex = null
        }
    }
}

/** Pure registration gate + log-safe token rendering (K24). */
object PushRegistrationLogic {
    /** Only an enrolled phone (identity + node) with a real token registers. */
    fun shouldRegister(enrolled: Boolean, token: String?): Boolean =
        enrolled && !token.isNullOrBlank()

    /** First 8 characters for logs; never log a full push token. */
    fun tokenPrefix(token: String?): String = token?.take(8) ?: ""
}
