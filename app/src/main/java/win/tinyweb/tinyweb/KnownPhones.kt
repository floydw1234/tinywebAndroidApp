package win.tinyweb.tinyweb

/**
 * The phones each member of a family is known to use, so a new one is
 * noticed. The box says which phones get a group chat's keys, and nothing
 * else on this phone would show it if one were slipped into the list.
 *
 * Kept as `<member>:<device>` lines, one set per family.
 */
class KnownPhones(private val store: Store) {
    interface Store {
        fun read(familyId: String): Set<String>
        fun write(familyId: String, phones: Set<String>)
    }

    /**
     * Remembers the phones in [listed] (member to device, hex) and returns
     * the members who have one this phone had not seen, while others of
     * theirs were known. A member's first phones are learned quietly: a new
     * member, or a family seen for the first time, is no surprise.
     */
    @Synchronized
    fun newPhonesOf(familyId: String, listed: List<Pair<String, String>>): List<String> {
        val known = store.read(familyId)
        val seen = listed.map { (member, device) -> "${member.lowercase()}:${device.lowercase()}" }.toSet()
        val fresh = seen - known
        if (fresh.isEmpty()) return emptyList()
        store.write(familyId, known + fresh)
        val membersKnown = known.map { it.substringBefore(':') }.toSet()
        return fresh.map { it.substringBefore(':') }.distinct().filter { it in membersKnown }
    }

    companion object {
        /** What the person reads. Null when nobody has a new phone. */
        fun notice(names: List<String>): String? = when (names.size) {
            0 -> null
            1 -> "${names[0]} has a new phone in this family. If you didn't expect that, ask them."
            else -> "${names.dropLast(1).joinToString(", ")} and ${names.last()} have new phones in this family. If you didn't expect that, ask them."
        }
    }
}

/** [KnownPhones.Store] in the phone's preferences. */
class PrefsKnownPhones(private val prefs: android.content.SharedPreferences) : KnownPhones.Store {
    override fun read(familyId: String): Set<String> =
        prefs.getStringSet(FamilyStateManifest.knownPhonesKey(familyId), null)?.toSet() ?: emptySet()
    override fun write(familyId: String, phones: Set<String>) {
        prefs.edit().putStringSet(FamilyStateManifest.knownPhonesKey(familyId), phones).apply()
    }
}
