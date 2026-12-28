package win.tinyweb.wire

/**
 * What the box says this person may do, sent with the data each screen
 * already loads. The box decides and checks again on every action; this
 * only decides which controls to show. Anything the box did not say yes
 * to reads as not allowed.
 */
data class Capabilities(
    val granted: Set<Capability> = emptySet(),
    /** Roles this person may give: to one member, or to someone joining. */
    val assignableRoles: List<String> = emptyList(),
) {
    operator fun contains(capability: Capability): Boolean = capability in granted

    val isEmpty: Boolean get() = granted.isEmpty() && assignableRoles.isEmpty()

    companion object {
        val NONE = Capabilities()

        /** The `capabilities` of [json] itself, never those of a row inside it. */
        fun parse(json: String): Capabilities {
            val own = ownObject(json, "capabilities") ?: return NONE
            return Capabilities(
                Capability.entries.filter { NodeClient.extractJsonBool(own, it.wire) == true }.toSet(),
                NodeClient.extractJsonStringArrayGeneric(own, "assignable_roles"),
            )
        }

        /** The object under [key] at the top level of [json], or null. */
        internal fun ownObject(json: String, key: String): String? {
            var depth = 0
            var i = 0
            var start = -1
            while (i < json.length) {
                when (json[i]) {
                    '"' -> {
                        val end = stringEnd(json, i)
                        if (depth == 1 && start < 0 && json.substring(i + 1, end) == key) {
                            val colon = skipSpace(json, end + 1)
                            val value = if (json.getOrNull(colon) == ':') skipSpace(json, colon + 1) else -1
                            if (json.getOrNull(value) == '{') start = value
                        }
                        i = end
                    }
                    '{', '[' -> depth++
                    '}', ']' -> {
                        depth--
                        if (depth == 1 && start >= 0) return json.substring(start, i + 1)
                    }
                }
                i++
            }
            return null
        }

        /** Index of the quote that closes the string opened at [open]. */
        private fun stringEnd(json: String, open: Int): Int {
            var i = open + 1
            while (i < json.length && json[i] != '"') i += if (json[i] == '\\') 2 else 1
            return minOf(i, json.length)
        }

        private fun skipSpace(json: String, from: Int): Int {
            var i = from
            while (i < json.length && json[i].isWhitespace()) i++
            return i
        }
    }
}

/** One yes-or-no the box sends, by its name on the wire. */
enum class Capability(val wire: String) {
    POST("can_post"),
    MANAGE("can_manage"),
    MARK_DONE("can_mark_done"),
    EDIT("can_edit"),
    REPRESENT_FAMILY("can_represent_family"),
    CHANGE("can_change"),
    USE("can_use"),
    INVITE("can_invite"),
    APPROVE("can_approve"),
    REMOVE("can_remove"),
    REVOKE_DEVICES("can_revoke_devices"),
    MONITOR("can_monitor"),
    CLEAR("can_clear"),
    DELETE("can_delete"),
    APPROVE_FAMILIES("can_approve_families"),
    WITHDRAW("can_withdraw"),
    DECIDE("can_decide"),
    END("can_end"),
    TAKE_REMOTE("can_take_remote"),
}

/** A list the box sent, with what this person may do to the list as a whole. */
data class Listed<T>(val rows: List<T>, val can: Capabilities)
