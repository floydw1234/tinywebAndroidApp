package win.tinyweb.tinyweb

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.CallSignalRow
import win.tinyweb.wire.CallStateMachine
import win.tinyweb.wire.Identity
import java.util.concurrent.CountDownLatch

/** A push does not say which family is calling; every box is asked at once. */
class FindWaitingCallTest {
    private val now = 1_700_000_100L
    private val print = "AA:".repeat(31) + "AA"
    private val invite = CallSignalRow(
        "22".repeat(16), "invite", "bb".repeat(32), "cc".repeat(32),
        print, "v=0\r\na=fingerprint:sha-256 $print\r\n", now,
    )
    private val families = listOf("Ay", "Bee").map { Family(Identity.generate(it), null) }

    /** Another test may have left a call with the same id ringing or over. */
    @Before fun fresh() = ActiveCallRegistry.clear()
    @After fun tidy() = ActiveCallRegistry.clear()

    @Test
    fun aBoxThatCannotBeReachedDoesNotDelayAnothersCall() {
        val never = CountDownLatch(1)
        try {
            val answer = runBlocking {
                findWaitingCall(families, now) { if (it === families[0]) { never.await(); null } else listOf(invite) }
            }
            assertEquals(families[1].id, answer?.family?.id)
            assertTrue(answer?.decision is CallWake.Decision.Ring)
        } finally { never.countDown() }
    }

    @Test
    fun nobodyCallingAndAFailingBoxRingNothing() = runBlocking {
        assertNull(findWaitingCall(families, now) { if (it === families[0]) error("unreachable") else emptyList() })
        assertNull(findWaitingCall(emptyList(), now) { null })
    }

    /** Ignoring one notification used to silence every later call while the app stayed alive. */
    @Test
    fun anIgnoredRingStopsCountingAfterTheRingingTime() {
        ActiveCallRegistry.markRinging("33".repeat(16), now - CallStateMachine.RING_TIMEOUT_SECONDS + 1)
        fun decision() = runBlocking { findWaitingCall(families, now) { listOf(invite) } }?.decision
        assertTrue(decision() is CallWake.Decision.AlreadyHandling)
        ActiveCallRegistry.markRinging("33".repeat(16), now - CallStateMachine.RING_TIMEOUT_SECONDS)
        assertTrue(decision() is CallWake.Decision.Ring)
    }
}
