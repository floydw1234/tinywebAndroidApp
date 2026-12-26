package win.tinyweb.tinyweb

import kotlinx.coroutines.delay
import win.tinyweb.wire.ParentExchangeStep

/**
 * Why one Bluetooth exchange with a joining phone failed, in the words
 * the approver sees. [retry] says whether a fresh connection a moment
 * later can change the outcome: radio trouble can, while a phone that
 * answered with an error, a join request that changed, or Bluetooth
 * that is off or not allowed cannot.
 */
enum class ExchangeFailureKind(val retry: Boolean, val message: String) {
    /** The connection never came up: too far apart, or their radio was busy. */
    COULD_NOT_CONNECT(true, "We could not reach their phone. Move closer together and try again."),

    /** The connection came up and was lost partway. */
    CONNECTION_DROPPED(true, "The Bluetooth connection to their phone dropped. Move closer together and try again."),

    /** Their phone ended the connection itself. */
    CLOSED_BY_THEM(true, "Their phone ended the connection. Ask them to keep their waiting screen open, then try again."),

    /** Connected, then their phone went quiet before the check finished. */
    STOPPED_ANSWERING(true, "Their phone stopped answering. Ask them to keep their waiting screen open, then try again."),

    /** Connected, but listing what their phone offers did not finish. */
    SETUP_FAILED(true, "Their phone did not finish setting up the connection. Try again."),

    /** This phone's Bluetooth would not start the next step. */
    BLUETOOTH_BUSY(true, "Bluetooth on this phone is busy. Wait a moment and try again."),

    /** Their phone no longer offers the in-person check: the waiting screen is closed. */
    NOT_WAITING(false, "Their phone is not waiting to join anymore. Ask them to open their waiting screen, then try again."),

    /** Their phone answered a step of the check with an error. */
    THEY_ANSWERED_WITH_ERROR(false, "Their phone could not answer the in-person check. Ask them to start joining again on their phone."),

    /** Their phone now carries a different join request than the one on this row. */
    REQUEST_CHANGED(false, "Their phone started a new join request. Wait for it to show up here, then tap Allow again."),

    /** The phone on this row cannot be addressed anymore. */
    NOT_FOUND(false, "We could not find them nearby anymore. Ask them to keep their waiting screen open and try again."),

    BLUETOOTH_OFF(false, "Turn on Bluetooth to join in person."),
    NO_PERMISSION(false, "Bluetooth is off for TinyWeb. Open Settings, tap Apps, TinyWeb, Permissions, allow Nearby devices, then try again."),
    UNSUPPORTED(false, "This phone cannot use Bluetooth to approve in person."),
}

/**
 * One failed exchange. The message is the plain line for the screen;
 * [detail] is the technical reason (statuses, step) for the log only.
 */
class PresenceExchangeException(val kind: ExchangeFailureKind, val detail: String) : Exception(kind.message)

/** Android GATT statuses this classification reads; named here so it stays free of android.* classes. */
internal object GattStatus {
    const val SUCCESS = 0
    /** Link supervision timeout: the radios lost each other, usually distance. */
    const val CONNECTION_TIMEOUT = 8
    /** The other side ended the connection. */
    const val REMOTE_TERMINATED = 19
    /** This side ended the connection. */
    const val LOCAL_TERMINATED = 22
    /** Connection could not be established. */
    const val CONN_FAILED_ESTABLISH = 62
    /** GATT_ERROR: the stack's catch-all for a link that failed, most often while connecting. */
    const val GATT_ERROR = 133
    /** The connection attempt itself timed out (some stacks). */
    const val CONN_TIMEOUT_147 = 147
}

/** Pure classification of what the radio reported into an [ExchangeFailureKind]. */
internal object ExchangeFailures {

    /** A disconnect before the exchange finished, at [step]. */
    fun disconnected(step: ParentExchangeStep, status: Int): ExchangeFailureKind = when {
        step == ParentExchangeStep.IDLE || step == ParentExchangeStep.CONNECTING -> ExchangeFailureKind.COULD_NOT_CONNECT
        status == GattStatus.REMOTE_TERMINATED -> ExchangeFailureKind.CLOSED_BY_THEM
        else -> ExchangeFailureKind.CONNECTION_DROPPED
    }

    /** No complete exchange in time; how far it got says why. */
    fun timedOut(step: ParentExchangeStep): ExchangeFailureKind = when (step) {
        ParentExchangeStep.IDLE, ParentExchangeStep.CONNECTING -> ExchangeFailureKind.COULD_NOT_CONNECT
        else -> ExchangeFailureKind.STOPPED_ANSWERING
    }

    /**
     * A read or write their phone completed with a non-success [status].
     * GATT_ERROR comes from this phone's stack when the link fails under
     * the operation; any other status is their phone's own error answer.
     */
    fun operationFailed(status: Int): ExchangeFailureKind =
        if (status == GattStatus.GATT_ERROR) ExchangeFailureKind.CONNECTION_DROPPED
        else ExchangeFailureKind.THEY_ANSWERED_WITH_ERROR

    /** Service discovery finished; a failed discovery is radio trouble, a missing service means they stopped waiting. */
    fun discovered(status: Int, hasService: Boolean, hasChallengeAndResponse: Boolean): ExchangeFailureKind? = when {
        status != GattStatus.SUCCESS -> ExchangeFailureKind.SETUP_FAILED
        !hasService || !hasChallengeAndResponse -> ExchangeFailureKind.NOT_WAITING
        else -> null
    }
}

/**
 * Bounded quiet retry for the in-person exchange. Each attempt is a
 * fresh connection; only failures whose kind can change on a retry are
 * tried again, after a short pause, and only the last failure reaches
 * the person. Retrying is safe because the exchange only reads and
 * signs: approval is sent to the box after it succeeds, never inside it.
 */
internal object ExchangeRetry {
    const val MAX_ATTEMPTS = 3
    /** Pause before attempt 2, attempt 3, ...: gives the stack time to release the closed connection. */
    val BACKOFF_MS: List<Long> = listOf(600L, 1_500L)

    suspend fun <T> run(
        maxAttempts: Int = MAX_ATTEMPTS,
        backoffMs: List<Long> = BACKOFF_MS,
        pause: suspend (Long) -> Unit = { delay(it) },
        onRetry: (attempt: Int, failure: PresenceExchangeException, waitMs: Long) -> Unit = { _, _, _ -> },
        attempt: suspend (attempt: Int) -> T,
    ): T {
        require(maxAttempts >= 1)
        var n = 1
        while (true) {
            try {
                return attempt(n)
            } catch (e: PresenceExchangeException) {
                if (!e.kind.retry || n >= maxAttempts) throw e
                val wait = backoffMs.getOrElse(n - 1) { backoffMs.lastOrNull() ?: 0L }
                onRetry(n, e, wait)
                pause(wait)
                n++
            }
        }
    }
}
