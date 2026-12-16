package win.tinyweb.tinyweb

/**
 * Device-local missed-call sticky notes serialized inside [FamilyStore] (field 22).
 * Single owner of that sub-format, held to the family codec's rule: encode never
 * emits an entry decode would reject, and decode throws on any malformed present
 * entry instead of dropping it.
 */
object MissedCallNotesCodec {
    fun encode(notes: Map<String, MissedCallNote>): String {
        val seen = mutableSetOf<String>()
        val entries = mutableListOf<String>()
        for (n in notes.values) {
            if (n.memberHex.isEmpty() || n.memberHex.any {
                    it == ',' || it == '=' || it == ':' || it == '|' || it == '\n' || it == '\r'
                }) {
                throw FamilyCodecException("missed-call member hex cannot be stored in the family record")
            }
            if (n.atSeconds < 0) {
                throw FamilyCodecException("missed-call timestamp cannot be stored in the family record")
            }
            val key = n.memberHex.lowercase()
            if (!seen.add(key)) {
                throw FamilyCodecException("duplicate missed-call entry in the family record")
            }
            entries.add("${key}=${n.memberHex}:${n.atSeconds}:${if (n.isVideo) 1 else 0}")
        }
        return entries.joinToString(",")
    }

    fun decode(raw: String): MutableMap<String, MissedCallNote> {
        if (raw.isEmpty()) return mutableMapOf()
        val out = mutableMapOf<String, MissedCallNote>()
        for (entry in raw.split(",")) {
            val eq = entry.indexOf('=')
            if (eq <= 0) throw malformed()
            val key = entry.substring(0, eq)
            val parts = entry.substring(eq + 1).split(":")
            if (parts.size != 3) throw malformed()
            val memberHex = parts[0]
            if (memberHex.isEmpty() || key != memberHex.lowercase()) throw malformed()
            val at = parts[1].toLongOrNull() ?: throw malformed()
            if (at < 0) throw malformed()
            val video = when (parts[2]) {
                "1" -> true
                "0" -> false
                else -> throw malformed()
            }
            if (out.put(key.lowercase(), MissedCallNote(memberHex, at, video)) != null) {
                throw malformed()
            }
        }
        return out
    }

    /** A present-but-malformed entry fails the store open; never dropped. */
    private fun malformed(): FamilyStoreOpenException =
        FamilyStoreOpenException(
            FamilyStoreOpenException.BLOCKING_MESSAGE,
            IllegalArgumentException("malformed missed-call entry in the saved family record"),
        )
}
