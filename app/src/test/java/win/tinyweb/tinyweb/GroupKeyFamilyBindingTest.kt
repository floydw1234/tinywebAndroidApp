package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Identity

/** Parity with iOS GroupKeyFileAdoptionTests: group sessions belong to the
 *  family that owns them, not whichever family was active. Android holds
 *  sessions in memory (no key file), so the binding is by family id here. */
class GroupKeyFamilyBindingTest {

    @Test
    fun eachFamilyGetsItsOwnSessions() {
        val registry = FamilyGroupSessions()
        val a = registry.forFamily("fam-a", Identity.generate("A"))
        val b = registry.forFamily("fam-b", Identity.generate("B"))
        assertNotSame(a, b)
        assertSame(a, registry.forFamily("fam-a", Identity.generate("A2")))
    }

    @Test
    fun oneFamilysOwnSessionIsInvisibleToAnother() {
        val registry = FamilyGroupSessions()
        val groupId = ByteArray(32) { it.toByte() }
        val a = registry.forFamily("fam-a", Identity.generate("A"))
        val b = registry.forFamily("fam-b", Identity.generate("B"))
        val (session, _) = a.createOwn(groupId)
        assertEquals(session, a.ownSession("20".repeat(0) + win.tinyweb.wire.Hex.encode(groupId)))
        assertNull(b.ownSession(win.tinyweb.wire.Hex.encode(groupId)))
    }

    @Test
    fun switchingKeepsBothFamiliesSessionsAndForgetDropsOnlyItsOwn() {
        val registry = FamilyGroupSessions()
        val a = registry.forFamily("fam-a", Identity.generate("A"))
        registry.forFamily("fam-b", Identity.generate("B"))
        // A family switch is just peeking the other family's sessions:
        // neither is cleared by looking at the other.
        assertSame(a, registry.peek("fam-a"))
        registry.forget("fam-a")
        assertNull(registry.peek("fam-a"))
        assertTrue(registry.peek("fam-b") != null)
    }
}
