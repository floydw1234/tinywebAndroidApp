package win.tinyweb.tinyweb

/** Device-local missed-call sticky notes serialized inside [FamilyStore] (field 22). */
object MissedCallNotesCodec {
    fun encode(notes: Map<String, MissedCallNote>): String =
        notes.values.joinToString(",") { n ->
            val key = n.memberHex.lowercase()
            "${key}=${n.memberHex}:${n.atSeconds}:${if (n.isVideo) 1 else 0}"
        }

    fun decode(raw: String): MutableMap<String, MissedCallNote> {
        if (raw.isEmpty()) return mutableMapOf()
        val out = mutableMapOf<String, MissedCallNote>()
        raw.split(",").forEach { kv ->
            val eq = kv.indexOf('=')
            if (eq <= 0) throw malformed(kv)
            val key = kv.substring(0, eq)
            val parts = kv.substring(eq + 1).split(":", limit = 3)
            if (parts.size != 3) throw malformed(kv)
            val memberHex = parts[0]
            val at = parts[1].toLongOrNull() ?: throw malformed(kv)
            val video = when (parts[2]) {
                "1" -> true
                "0" -> false
                else -> throw malformed(kv)
            }
            out[key.lowercase()] = MissedCallNote(memberHex, at, video)
        }
        return out
    }

    /** A present-but-malformed entry fails the store open; never dropped. */
    private fun malformed(entry: String): FamilyStoreOpenException =
        FamilyStoreOpenException(
            FamilyStoreOpenException.BLOCKING_MESSAGE,
            IllegalArgumentException("malformed missed-call entry: ${entry.take(40)}"),
        )
}