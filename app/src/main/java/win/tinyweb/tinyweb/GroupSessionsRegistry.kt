package win.tinyweb.tinyweb

import win.tinyweb.wire.GroupSessions
import win.tinyweb.wire.Identity

/**
 * One [GroupSessions] per family, bound by family id — never one shared
 * instance swapped to whichever family is on screen. Android holds group
 * sessions in memory only (rebuilt from the box's GROUP_KEY_SHARE content),
 * so there is no key file to adopt; the ownership rule is the same as
 * iOS's per-family key files: a family's sessions are created from its own
 * identity, kept across family switches, and dropped only when that
 * family is forgotten.
 */
class FamilyGroupSessions {
    private val byFamily = mutableMapOf<String, GroupSessions>()

    @Synchronized
    fun forFamily(familyId: String, identity: Identity): GroupSessions =
        byFamily.getOrPut(familyId) { GroupSessions(identity) }

    @Synchronized
    fun peek(familyId: String): GroupSessions? = byFamily[familyId]

    @Synchronized
    fun forget(familyId: String) {
        byFamily.remove(familyId)
    }

    @Synchronized
    fun clear() = byFamily.clear()
}
