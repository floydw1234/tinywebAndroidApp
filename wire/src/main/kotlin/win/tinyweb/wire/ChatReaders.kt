package win.tinyweb.wire

/**
 * Who reads a one-on-one chat without being in it, as the box says with
 * the chat's messages: the parents of a kid in it who is monitored at
 * full access, and the family's box itself if it checks messages for
 * safety. An older box says nothing, and lets nobody else read.
 */
data class ChatReaders(
    val readers: List<Reader> = emptyList(),
    /** Who of the two in the chat is monitored. */
    val monitoredHex: List<String> = emptyList(),
) {
    data class Reader(val pubkeyHex: String, val isBox: Boolean = false)

    /** Everyone to seal a copy for. */
    val keys: List<ByteArray> get() = readers.map { Hex.decode(it.pubkeyHex) }

    /**
     * What the two in the chat are told, above the message box; null when
     * nobody else reads it. [name] is null for someone who runs the
     * family's box without living in the house. The iPhone's words.
     */
    fun note(name: (String) -> String?): String? {
        val people = readers.filter { !it.isBox }.map { name(it.pubkeyHex) ?: "a family helper" }
        val boxReads = readers.any { it.isBox }
        if (people.isEmpty()) return if (boxReads) "The family box checks this chat for safety." else null
        val names = if (people.size == 1) people[0] else people.dropLast(1).joinToString(", ") + " and " + people.last()
        val sentence = names.replaceFirstChar { it.uppercase() } + " can also read this chat."
        return if (boxReads) "$sentence The family box checks it for safety." else sentence
    }

    companion object {
        /** Said once to a fledgling who joins where parents read a kid's chats (Will's words, Dec 28). */
        const val ON_JOINING: String = "Parents in this family can read chats."

        /** Said when a message was held back because someone new reads the chat. */
        const val CHANGED: String =
            "Not sent. More people can read this chat now. See who above the message box, then try again."

        /** ChatReaders { repeated ChatReader readers = 1; repeated bytes monitored = 2; } */
        fun parse(bytes: ByteArray): ChatReaders {
            val readers = mutableListOf<Reader>()
            val monitored = mutableListOf<String>()
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> readers.add(parseReader(r.readBytes()))
                    2 -> monitored.add(Hex.encode(r.readBytes()))
                    else -> r.skip(wt)
                }
            }
            return ChatReaders(readers, monitored)
        }

        /** ChatReader { bytes pubkey = 1; bool is_box = 2; } */
        private fun parseReader(bytes: ByteArray): Reader {
            var key = ""
            var isBox = false
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> key = Hex.encode(r.readBytes())
                    2 -> isBox = r.readVarintValue() != 0L
                    else -> r.skip(wt)
                }
            }
            return Reader(key, isBox)
        }
    }
}
