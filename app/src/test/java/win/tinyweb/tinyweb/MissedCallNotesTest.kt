package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Identity

class MissedCallNotesTest {

    private fun identity(seed: Byte) = Identity(
        ByteArray(32) { seed }, ByteArray(32) { seed },
        ByteArray(32) { (seed + 1).toByte() }, ByteArray(32) { (seed + 1).toByte() },
        "User", "android", enrolled = true, "https://dev.tinyweb.win/api",
    )

    private fun family(seed: Byte) = Family(identity(seed), recoverySecretHex = null)

    @Test
    fun markThenReloadRoundTripsThroughCodec() {
        val fam = family(1)
        val note = MissedCallNote("AbCdEf", 1_700_000_000L, isVideo = true)
        fam.missedCalls[note.memberHex.lowercase()] = note
        val reloaded = MissedCallNotesCodec.decode(MissedCallNotesCodec.encode(fam.missedCalls))
        assertEquals(note, reloaded[note.memberHex.lowercase()])
    }

    @Test
    fun clearRemovesPersistedNote() {
        val fam = family(2)
        val key = "peerff"
        fam.missedCalls[key] = MissedCallNote("peerFF", 42L, isVideo = false)
        fam.missedCalls.remove(key)
        assertTrue(MissedCallNotesCodec.decode(MissedCallNotesCodec.encode(fam.missedCalls)).isEmpty())
    }

    @Test
    fun twoFamiliesStayIsolated() {
        val a = family(3)
        val b = family(4)
        a.missedCalls["aaaa"] = MissedCallNote("aaaa", 1L, false)
        b.missedCalls["bbbb"] = MissedCallNote("bbbb", 2L, true)
        val aReload = MissedCallNotesCodec.decode(MissedCallNotesCodec.encode(a.missedCalls))
        val bReload = MissedCallNotesCodec.decode(MissedCallNotesCodec.encode(b.missedCalls))
        assertEquals(1, aReload.size)
        assertEquals(1, bReload.size)
        assertNull(aReload["bbbb"])
        assertNull(bReload["aaaa"])
    }

    @Test
    fun resetClearsAllFamilyNotes() {
        val families = listOf(family(5), family(6))
        families.forEachIndexed { i, f ->
            f.missedCalls["m$i"] = MissedCallNote("m$i", i.toLong(), i % 2 == 0)
        }
        families.forEach { it.missedCalls.clear() }
        families.forEach { assertTrue(it.missedCalls.isEmpty()) }
    }
}