package win.tinyweb.tinyweb

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import win.tinyweb.wire.HumanError
import win.tinyweb.wire.ParentExchangeStep
import java.io.File

/**
 * The in-person "let them in" exchange retries radio trouble quietly,
 * gives up after a small bound, never retries what cannot change, and
 * names what actually went wrong.
 */
class PresenceExchangeRetryTest {

    private fun mainSource(name: String): String =
        listOf("src/main/java/win/tinyweb/tinyweb", "app/src/main/java/win/tinyweb/tinyweb")
            .map(::File).first { it.isDirectory }.resolve(name).readText()

    private fun failure(kind: ExchangeFailureKind) = PresenceExchangeException(kind, "test")

    /** Runs [ExchangeRetry.run] with attempts that fail with [kinds] in turn, then succeed. */
    private fun runWith(vararg kinds: ExchangeFailureKind): Triple<Result<String>, Int, List<Long>> {
        var calls = 0
        val pauses = mutableListOf<Long>()
        val result = runCatching {
            runBlocking {
                ExchangeRetry.run(pause = { pauses += it }) { attempt ->
                    calls++
                    assertEquals(calls, attempt)
                    kinds.getOrNull(attempt - 1)?.let { throw failure(it) }
                    "signed"
                }
            }
        }
        return Triple(result, calls, pauses)
    }

    @Test
    fun aDroppedConnectionIsRetriedQuietlyAndTheSecondTrySucceeds() {
        // The Dec 25 6:13 PM case: first Accept failed, second worked.
        val (result, calls, pauses) = runWith(ExchangeFailureKind.COULD_NOT_CONNECT)
        assertEquals("signed", result.getOrThrow())
        assertEquals(2, calls)
        assertEquals(listOf(ExchangeRetry.BACKOFF_MS[0]), pauses)
    }

    @Test
    fun everyRadioFailureIsRetried() {
        for (kind in listOf(
            ExchangeFailureKind.COULD_NOT_CONNECT, ExchangeFailureKind.CONNECTION_DROPPED,
            ExchangeFailureKind.CLOSED_BY_THEM, ExchangeFailureKind.STOPPED_ANSWERING,
            ExchangeFailureKind.SETUP_FAILED, ExchangeFailureKind.BLUETOOTH_BUSY,
        )) {
            assertTrue("$kind should be retried", kind.retry)
            val (result, calls, _) = runWith(kind, kind)
            assertEquals("$kind", "signed", result.getOrThrow())
            assertEquals("$kind", 3, calls)
        }
    }

    @Test
    fun givesUpAfterTheBoundAndShowsTheLastFailure() {
        val (result, calls, pauses) = runWith(
            ExchangeFailureKind.COULD_NOT_CONNECT, ExchangeFailureKind.BLUETOOTH_BUSY,
            ExchangeFailureKind.CONNECTION_DROPPED, ExchangeFailureKind.COULD_NOT_CONNECT,
        )
        assertEquals(ExchangeRetry.MAX_ATTEMPTS, calls)
        assertEquals(ExchangeRetry.BACKOFF_MS, pauses)
        val e = result.exceptionOrNull() as PresenceExchangeException
        assertEquals(ExchangeFailureKind.CONNECTION_DROPPED, e.kind)
    }

    @Test
    fun failuresThatCannotChangeAreNeverRetried() {
        for (kind in listOf(
            ExchangeFailureKind.NOT_WAITING, ExchangeFailureKind.THEY_ANSWERED_WITH_ERROR,
            ExchangeFailureKind.REQUEST_CHANGED, ExchangeFailureKind.NOT_FOUND,
            ExchangeFailureKind.BLUETOOTH_OFF, ExchangeFailureKind.NO_PERMISSION,
            ExchangeFailureKind.UNSUPPORTED,
        )) {
            assertFalse("$kind should not be retried", kind.retry)
            val (result, calls, pauses) = runWith(kind)
            assertEquals("$kind", 1, calls)
            assertTrue("$kind", pauses.isEmpty())
            assertEquals(kind, (result.exceptionOrNull() as PresenceExchangeException).kind)
        }
    }

    @Test
    fun aPermanentFailureDuringARetryStopsAtOnce() {
        // Bluetooth turned off while retrying: no third attempt.
        val (result, calls, _) = runWith(ExchangeFailureKind.CONNECTION_DROPPED, ExchangeFailureKind.BLUETOOTH_OFF)
        assertEquals(2, calls)
        assertEquals(ExchangeFailureKind.BLUETOOTH_OFF, (result.exceptionOrNull() as PresenceExchangeException).kind)
    }

    @Test
    fun otherErrorsAreNotSwallowedOrRetried() {
        var calls = 0
        val boom = IllegalArgumentException("not a radio failure")
        val result = runCatching { runBlocking { ExchangeRetry.run<String>(pause = { }) { calls++; throw boom } } }
        assertEquals(1, calls)
        assertSame(boom, result.exceptionOrNull())
    }

    @Test
    fun theRetryOnlyWrapsTheExchangeNotTheApproval() {
        // Retrying is safe only because the approval is sent after the
        // exchange returns. Keep runExchange free of any box call.
        val ble = mainSource("Ble.kt")
        val body = ble.substringAfter("suspend fun runExchange(").substringBefore("\n}\n")
        assertFalse(body.contains("enrollApprove"))
        val controller = mainSource("LettingInController.kt")
        assertTrue(controller.indexOf("bleScanner.runExchange(") < controller.indexOf("c.enrollApprove("))
    }

    // ---- What went wrong, in plain words ----

    @Test
    fun aDisconnectBeforeConnectingIsDistanceAfterConnectingIsADrop() {
        for (status in listOf(GattStatus.GATT_ERROR, GattStatus.CONN_FAILED_ESTABLISH, GattStatus.CONN_TIMEOUT_147)) {
            assertEquals(ExchangeFailureKind.COULD_NOT_CONNECT, ExchangeFailures.disconnected(ParentExchangeStep.CONNECTING, status))
        }
        assertEquals(ExchangeFailureKind.CONNECTION_DROPPED, ExchangeFailures.disconnected(ParentExchangeStep.DISCOVERING, GattStatus.CONNECTION_TIMEOUT))
        assertEquals(ExchangeFailureKind.CONNECTION_DROPPED, ExchangeFailures.disconnected(ParentExchangeStep.READING_RESPONSE, GattStatus.GATT_ERROR))
        assertEquals(ExchangeFailureKind.CONNECTION_DROPPED, ExchangeFailures.disconnected(ParentExchangeStep.WRITING_CHALLENGE, GattStatus.LOCAL_TERMINATED))
        assertEquals(ExchangeFailureKind.CLOSED_BY_THEM, ExchangeFailures.disconnected(ParentExchangeStep.READING_IDENTITY, GattStatus.REMOTE_TERMINATED))
    }

    @Test
    fun aTimeoutSaysHowFarItGot() {
        assertEquals(ExchangeFailureKind.COULD_NOT_CONNECT, ExchangeFailures.timedOut(ParentExchangeStep.CONNECTING))
        assertEquals(ExchangeFailureKind.COULD_NOT_CONNECT, ExchangeFailures.timedOut(ParentExchangeStep.IDLE))
        for (step in listOf(ParentExchangeStep.DISCOVERING, ParentExchangeStep.READING_IDENTITY, ParentExchangeStep.WRITING_CHALLENGE, ParentExchangeStep.READING_RESPONSE)) {
            assertEquals(ExchangeFailureKind.STOPPED_ANSWERING, ExchangeFailures.timedOut(step))
        }
    }

    @Test
    fun anErrorAnswerFromTheirPhoneIsNotMistakenForRadioTrouble() {
        // The joiner's GATT server answers a challenge it cannot sign with GATT_FAILURE (257).
        assertEquals(ExchangeFailureKind.THEY_ANSWERED_WITH_ERROR, ExchangeFailures.operationFailed(257))
        assertEquals(ExchangeFailureKind.THEY_ANSWERED_WITH_ERROR, ExchangeFailures.operationFailed(3))
        // GATT_ERROR is this phone's stack losing the link under the operation.
        assertEquals(ExchangeFailureKind.CONNECTION_DROPPED, ExchangeFailures.operationFailed(GattStatus.GATT_ERROR))
    }

    @Test
    fun discoveryFailureIsRetriedAMissingServiceMeansTheyStoppedWaiting() {
        assertEquals(ExchangeFailureKind.SETUP_FAILED, ExchangeFailures.discovered(GattStatus.GATT_ERROR, hasService = false, hasChallengeAndResponse = false))
        assertEquals(ExchangeFailureKind.NOT_WAITING, ExchangeFailures.discovered(GattStatus.SUCCESS, hasService = false, hasChallengeAndResponse = false))
        assertEquals(ExchangeFailureKind.NOT_WAITING, ExchangeFailures.discovered(GattStatus.SUCCESS, hasService = true, hasChallengeAndResponse = false))
        assertNull(ExchangeFailures.discovered(GattStatus.SUCCESS, hasService = true, hasChallengeAndResponse = true))
    }

    @Test
    fun onlyDistanceCausesSayMoveCloser() {
        val closer = ExchangeFailureKind.values().filter { it.message.contains("Move closer") }.toSet()
        assertEquals(setOf(ExchangeFailureKind.COULD_NOT_CONNECT, ExchangeFailureKind.CONNECTION_DROPPED), closer)
    }

    @Test
    fun theOldCatchAllSentenceIsGone() {
        assertTrue(ExchangeFailureKind.values().none { it.message.contains("could not talk to their phone", ignoreCase = true) })
        assertFalse(mainSource("Ble.kt").contains("could not talk to their phone"))
    }

    @Test
    fun eachCauseHasItsOwnMessage() {
        val messages = ExchangeFailureKind.values().map { it.message }
        assertEquals(messages.size, messages.toSet().size)
    }

    @Test
    fun theScreenShowsExactlyTheCauseMessage() {
        // The letting-in row shows HumanError.forThrowable(e); it must pass each line through unchanged.
        for (kind in ExchangeFailureKind.values()) {
            val shown = HumanError.forThrowable(PresenceExchangeException(kind, "status=133 step=CONNECTING attempt=3"))
            assertEquals("$kind", kind.message, shown)
        }
    }

    @Test
    fun technicalDetailStaysOutOfTheMessage() {
        val e = PresenceExchangeException(ExchangeFailureKind.CONNECTION_DROPPED, "disconnected status=8 step=READING_RESPONSE")
        assertEquals(ExchangeFailureKind.CONNECTION_DROPPED.message, e.message)
        assertTrue(e.detail.contains("status=8"))
        if (e.message!!.any { it.isDigit() }) fail("message shows a number: ${e.message}")
    }
}
