package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/** Single-writer queue: FIFO serialization, flush barrier (read-your-writes), failure surfacing. */
class FamilyStoreWriterTest {

    private fun source(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("$fileName not found from ${File("").absolutePath}")
    }

    @Test
    fun tasksRunFifoOnOneThread() {
        val queue = FamilyWriteQueue()
        try {
            val order = Collections.synchronizedList(mutableListOf<Int>())
            val active = AtomicInteger(0)
            val maxActive = AtomicInteger(0)
            for (i in 0 until 50) {
                queue.enqueue {
                    val now = active.incrementAndGet()
                    maxActive.accumulateAndGet(now) { a, b -> maxOf(a, b) }
                    Thread.sleep((i % 3).toLong())
                    order.add(i)
                    active.decrementAndGet()
                }
            }
            queue.flush()
            assertEquals((0 until 50).toList(), order.toList())
            assertEquals(1, maxActive.get())
        } finally {
            queue.shutdown()
        }
    }

    @Test
    fun flushWaitsForEnqueuedWrites() {
        val queue = FamilyWriteQueue()
        try {
            var saved: String? = null
            queue.enqueue { Thread.sleep(30); saved = "written" }
            queue.flush()
            // The loadAll barrier: after flush the enqueued save is visible.
            assertEquals("written", saved)
            queue.flush()
        } finally {
            queue.shutdown()
        }
    }

    @Test
    fun writeFailureSurfacesAtFlushAndQueueContinues() {
        val queue = FamilyWriteQueue()
        try {
            val ran = Collections.synchronizedList(mutableListOf<String>())
            queue.enqueue { ran.add("before") }
            queue.enqueue { throw FamilyCodecException("simulated write failure") }
            queue.enqueue { ran.add("after") }
            try {
                queue.flush()
                fail("flush must rethrow the queued write failure")
            } catch (e: FamilyCodecException) {
                assertEquals("simulated write failure", e.message)
            }
            assertEquals(listOf("before", "after"), ran.toList())
            // Reported once: a second flush has nothing pending and does not rethrow.
            queue.flush()
        } finally {
            queue.shutdown()
        }
    }

    @Test(timeout = 10_000)
    fun flushFromWriterThreadDoesNotDeadlock() {
        val queue = FamilyWriteQueue()
        try {
            var ran = false
            queue.enqueue {
                queue.flush()
                ran = true
            }
            queue.flush()
            assertTrue(ran)
        } finally {
            queue.shutdown()
        }
    }

    @Test
    fun everyWriteFunnelsThroughTheQueue() {
        val store = source("FamilyStore.kt")
        assertTrue(store.contains("FamilyWriteQueue"))
        assertFalse(store.contains("fun saveAll("))
        val vm = source("AppViewModel.kt")
        assertFalse(vm.contains(".saveAll("))
        assertFalse("a family's model never saves the list itself", vm.contains(".enqueueSave("))
        assertTrue(source("PhoneModel.kt").contains("store.enqueueSave("))
        val loc = source("LocationSharing.kt")
        assertFalse(loc.contains(".saveAll("))
        assertTrue(loc.contains(".enqueueSave("))
    }
}
