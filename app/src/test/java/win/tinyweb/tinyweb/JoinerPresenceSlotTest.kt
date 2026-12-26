package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Only one joiner presence GATT server may answer in the app. The bug:
 * a join abandoned on one family's screen left its server open, and the
 * next join (another family's screen, so another advertiser) opened a
 * second one; the iPhone read the old server's identity and got "could not
 * answer the challenge" on every try until the app restarted.
 */
class JoinerPresenceSlotTest {

    /** A stand-in for one family's advertiser and the GATT server it opens. */
    private class FakeJoin(val slot: SingleLiveSlot<FakeJoin>, val identity: String) {
        var serverOpen = false
        var generation = 0L
        fun start() {
            val claim = slot.claim(this)
            claim.previous?.stop()
            generation = claim.generation
            serverOpen = true
        }
        fun stop() {
            serverOpen = false
            slot.release(generation)
        }
        /** What this join's server answers, if its callback is still allowed to. */
        fun answer(): String? = if (serverOpen && slot.isCurrent(generation)) identity else null
    }

    /** Every server the phone still has open, as an iPhone nearby could reach them. */
    private fun reachable(vararg joins: FakeJoin) = joins.mapNotNull { it.answer() }

    @Test
    fun aSecondJoinAfterAnAbandonedOneIsAnsweredByTheNewEnrollment() {
        val slot = SingleLiveSlot<FakeJoin>()
        val first = FakeJoin(slot, "old enrollment")
        val second = FakeJoin(slot, "new enrollment")

        first.start()          // first try, then abandoned: no stop() ever called
        second.start()         // the retry, from another family's screen

        assertFalse("the abandoned join's server is closed", first.serverOpen)
        assertEquals(listOf("new enrollment"), reachable(first, second))
    }

    @Test
    fun aLateStopFromTheOldJoinDoesNotEndTheNewOne() {
        val slot = SingleLiveSlot<FakeJoin>()
        val first = FakeJoin(slot, "old")
        val second = FakeJoin(slot, "new")
        first.start(); second.start()

        first.stop()           // the old screen closes later

        assertEquals(listOf("new"), reachable(first, second))
        assertSame(second, slot.holder())
    }

    @Test
    fun stopThenStartOnTheSameScreenIgnoresTheOldServersCallbacks() {
        val slot = SingleLiveSlot<FakeJoin>()
        val join = FakeJoin(slot, "join")
        join.start()
        val oldGeneration = join.generation
        join.stop(); join.start()

        assertFalse("a late callback from the first server is ignored", slot.isCurrent(oldGeneration))
        assertTrue(slot.isCurrent(join.generation))
    }

    @Test
    fun aFinishedJoinLeavesNoServerAnswering() {
        val slot = SingleLiveSlot<FakeJoin>()
        val join = FakeJoin(slot, "join")
        join.start(); join.stop()

        assertTrue(reachable(join).isEmpty())
        assertNull(slot.holder())
        assertFalse(slot.release(join.generation))
    }

    @Test
    fun theAdvertiserUsesTheSlotAndClosesItsServerWhenAJoinEnds() {
        val ble = readSource(
            "src/main/java/win/tinyweb/tinyweb/Ble.kt",
            "app/src/main/java/win/tinyweb/tinyweb/Ble.kt",
        )
        val start = ble.substringAfter("fun start(displayName: String").substringBefore("private fun startLegacyAdvertising")
        val stop = ble.substringAfter("fun stop(reason: String").substringBefore("fun close()")
        // Each start takes the one slot over, shuts the previous holder down
        // and opens a fresh server; no reusing an old server.
        assertTrue(start.contains("JoinerPresenceSlot.slot.claim(this)"))
        assertTrue(start.contains("prev.stop("))
        assertTrue(start.contains("closeGattServer("))
        assertFalse(start.contains("reusing it"))
        // Every callback of that server checks it is still the current one.
        val callbacks = Regex("override fun on\\w+\\(").findAll(start).count()
        assertEquals(callbacks, Regex("if \\(!current\\(\"on\\w+\"\\)\\) return").findAll(start).count())
        assertTrue(callbacks >= 10)
        // Stopping a join closes its server and releases only its own claim.
        assertTrue(stop.contains("closeGattServer(reason = reason)"))
        assertTrue(stop.contains("JoinerPresenceSlot.slot.release(generation)"))
    }

    private fun readSource(vararg candidates: String): String {
        val file = candidates.map { java.io.File(it) }.firstOrNull { it.isFile }
            ?: error("source not found from ${java.io.File("").absolutePath}")
        return file.readText()
    }
}
