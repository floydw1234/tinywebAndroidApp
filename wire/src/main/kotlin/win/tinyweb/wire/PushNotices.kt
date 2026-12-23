package win.tinyweb.wire

/** One thing that happened, as the family's box words it: [title] is the family or neighborhood. */
data class PushNotice(val id: Long, val title: String, val text: String)

/** The box's answer: what is new, oldest first, and the number to ask after next time. */
data class PushNotices(val notices: List<PushNotice>, val latest: Long)
