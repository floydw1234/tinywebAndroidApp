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
            if (eq <= 0) return@forEach
            val key = kv.substring(0, eq)
            val parts = kv.substring(eq + 1).split(":", limit = 3)
            if (parts.size != 3) return@forEach
            val memberHex = parts[0]
            val at = parts[1].toLongOrNull() ?: return@forEach
            val video = parts[2] == "1"
            out[key.lowercase()] = MissedCallNote(memberHex, at, video)
        }
        return out
    }
}