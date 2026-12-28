package win.tinyweb.tinyweb

/**
 * The phones each member of a family is known to use, so a new one is
 * noticed. The box says which phones get a group chat's keys, and nothing
 * else on this phone would show it if one were slipped into the list.
 *
 * Kept as `<member>:<device>` lines, one set per family, with
 * `in:<group>:<member>` for who was in each chat.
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
     * member, or a family seen for the first time, is no surprise. [me] is
     * known from the start, though the box lists only this person's others.
     */
    @Synchronized
    fun newPhonesOf(familyId: String, listed: List<Pair<String, String>>, me: String = ""): List<String> {
        val known = store.read(familyId)
        val seen = listed.map { (member, device) -> "${member.lowercase()}:${device.lowercase()}" }.toSet()
        val fresh = seen - known
        if (fresh.isEmpty()) return emptyList()
        store.write(familyId, known + fresh)
        val phonesKnown = known.filterNot { it.startsWith(IN_CHAT) }
        if (phonesKnown.isEmpty()) return emptyList()
        val membersKnown = phonesKnown.map { it.substringBefore(':') }.toSet() + me.lowercase()
        return fresh.map { it.substringBefore(':') }.distinct().filter { it in membersKnown }
    }

    /**
     * Remembers who the box lists in one chat and returns whoever is there
     * for the first time, once anyone was known. A box could otherwise add a
     * person of its own making, whose phone checks out as theirs.
     */
    @Synchronized
    fun newPeopleIn(familyId: String, groupIdHex: String, members: List<String>, me: String): List<String> {
        val known = store.read(familyId)
        val chat = "$IN_CHAT${groupIdHex.lowercase()}:"
        val fresh = members.map { it.lowercase() }.distinct().filter { "$chat$it" !in known && it != me.lowercase() }
        if (fresh.isEmpty()) return emptyList()
        store.write(familyId, known + fresh.map { "$chat$it" })
        return if (known.none { it.startsWith(chat) }) emptyList() else fresh
    }

    companion object {
        private const val IN_CHAT = "in:"

        /** What the person reads. Null when nobody has a new phone. */
        fun notice(names: List<String>): String? = when (names.size) {
            0 -> null
            1 -> "${names[0]} has a new phone in this family. If you didn't expect that, ask them."
            else -> "${together(names)} have new phones in this family. If you didn't expect that, ask them."
        }

        /** Everything new about who can read a chat, in words; null for nothing. */
        fun notice(phonesOf: List<String>, people: List<String>, refused: List<String>, me: String, name: (String) -> String): String? {
            val mine = me.lowercase()
            fun named(members: List<String>) = members.map { if (it == mine) "you" else name(it) }
            return listOfNotNull(
                named(refused).takeIf { it.isNotEmpty() }?.let {
                    "The family box listed a phone for ${together(it)} that they never approved. It did not get this chat's key. Tell whoever runs the box."
                },
                "A new phone of yours can read this chat. If you didn't add one, have the founder revoke it.".takeIf { mine in phonesOf },
                notice(named(phonesOf - mine - people.toSet())),
                named(people).takeIf { it.isNotEmpty() }?.let { "${together(it)} can now read this chat. If you don't know them, ask the founder." },
            ).joinToString(" ").ifEmpty { null }
        }

        private fun together(names: List<String>): String =
            if (names.size < 2) names.joinToString("") else "${names.dropLast(1).joinToString(", ")} and ${names.last()}"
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

/** [win.tinyweb.wire.BoxVouching] in the phone's preferences, kept until the family is forgotten. */
class PrefsBoxVouching(private val context: android.content.Context, private val familyId: String) : win.tinyweb.wire.BoxVouching {
    private val prefs get() = context.getSharedPreferences(FamilyStateManifest.KNOWN_PHONES_PREFS, android.content.Context.MODE_PRIVATE)
    override var seen: Boolean
        get() = prefs.getBoolean(FamilyStateManifest.boxVouchesKey(familyId), false)
        set(value) {
            if (value != seen) prefs.edit().putBoolean(FamilyStateManifest.boxVouchesKey(familyId), value).apply()
        }
}
