package win.tinyweb.wire

// Mirrors TinyWebC/src/proto — only the chat-path messages are implemented.

data class DeviceCertificate(
    val memberPubkey: ByteArray,
    val devicePubkey: ByteArray,
    val label: String,
    val issuedAt: Long,
    val expiresAt: Long,
    val signature: ByteArray,
) {
    fun serialize(): ByteArray = ProtoWriter.concat(
        ProtoWriter.bytesField(1, memberPubkey),
        ProtoWriter.bytesField(2, devicePubkey),
        ProtoWriter.stringField(3, label),
        ProtoWriter.varintField(4, issuedAt),
        ProtoWriter.varintField(5, expiresAt),
        ProtoWriter.bytesField(6, signature),
    )

    companion object {
        fun parse(bytes: ByteArray): DeviceCertificate {
            var member = ByteArray(0); var device = ByteArray(0)
            var label = ""; var issued = 0L; var expires = 0L
            var sig = ByteArray(0)
            val r = ProtoReader(bytes)
            while (true) {
                val (field, wt) = r.nextTag() ?: break
                when (field) {
                    1 -> member = r.readBytes()
                    2 -> device = r.readBytes()
                    3 -> label = String(r.readBytes(), Charsets.UTF_8)
                    4 -> issued = r.readVarintValue()
                    5 -> expires = r.readVarintValue()
                    6 -> sig = r.readBytes()
                    else -> r.skip(wt)
                }
            }
            return DeviceCertificate(member, device, label, issued, expires, sig)
        }
    }
}

data class EnvelopeHeader(
    val version: Int = 1,
    val contentType: Int = 0,
    val schemaVersion: Int = 1,
    val timestamp: Long = 0L,
    val senderPubkey: ByteArray = ByteArray(0),
    val recipientsPubkey: List<ByteArray> = emptyList(),
    val groupId: ByteArray = ByteArray(0),
) {
    fun serialize(): ByteArray {
        var out = ProtoWriter.concat(
            ProtoWriter.varintField(1, version.toLong()),
            ProtoWriter.varintField(2, contentType.toLong()),
            ProtoWriter.varintField(3, schemaVersion.toLong()),
            ProtoWriter.varintField(4, timestamp),
            ProtoWriter.bytesField(5, senderPubkey),
        )
        for (r in recipientsPubkey) out += ProtoWriter.bytesField(6, r)
        out += ProtoWriter.bytesField(7, groupId)
        return out
    }
}

data class RecipientKeyWrap(
    val recipientPubkey: ByteArray,
    val keyNonce: ByteArray,
    val wrappedKey: ByteArray,
) {
    fun serialize(): ByteArray = ProtoWriter.concat(
        ProtoWriter.bytesField(1, recipientPubkey),
        ProtoWriter.bytesField(2, keyNonce),
        ProtoWriter.bytesField(3, wrappedKey),
    )

    companion object {
        fun parse(bytes: ByteArray): RecipientKeyWrap {
            var pk = ByteArray(0); var nonce = ByteArray(0); var wrapped = ByteArray(0)
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> pk = r.readBytes()
                    2 -> nonce = r.readBytes()
                    3 -> wrapped = r.readBytes()
                    else -> r.skip(wt)
                }
            }
            return RecipientKeyWrap(pk, nonce, wrapped)
        }
    }
}

data class Envelope(
    val header: EnvelopeHeader,
    val payloadNonce: ByteArray,
    val ephemeralPubkey: ByteArray,
    val payloadCiphertext: ByteArray,
    val keywraps: List<RecipientKeyWrap>,
    val signature: ByteArray,
) {
    fun serialize(): ByteArray {
        var out = ProtoWriter.concat(
            ProtoWriter.bytesField(1, header.serialize()),
            ProtoWriter.bytesField(2, payloadNonce),
            ProtoWriter.bytesField(3, ephemeralPubkey),
            ProtoWriter.bytesField(4, payloadCiphertext),
        )
        for (k in keywraps) out += ProtoWriter.bytesField(5, k.serialize())
        out += ProtoWriter.bytesField(6, signature)
        return out
    }

    companion object {
        fun parse(bytes: ByteArray): Envelope {
            var header: EnvelopeHeader? = null
            var nonce = ByteArray(0); var eph = ByteArray(0)
            var ct = ByteArray(0); var sig = ByteArray(0)
            val wraps = mutableListOf<RecipientKeyWrap>()
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> header = parseHeader(r.readBytes())
                    2 -> nonce = r.readBytes()
                    3 -> eph = r.readBytes()
                    4 -> ct = r.readBytes()
                    5 -> wraps.add(RecipientKeyWrap.parse(r.readBytes()))
                    6 -> sig = r.readBytes()
                    else -> r.skip(wt)
                }
            }
            return Envelope(header ?: EnvelopeHeader(), nonce, eph, ct, wraps, sig)
        }

        fun parseHeader(bytes: ByteArray): EnvelopeHeader {
            var version = 0; var ct = 0; var schema = 0
            var ts = 0L; var sender = ByteArray(0)
            val recips = mutableListOf<ByteArray>(); var group = ByteArray(0)
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> version = r.readVarintValue().toInt()
                    2 -> ct = r.readVarintValue().toInt()
                    3 -> schema = r.readVarintValue().toInt()
                    4 -> ts = r.readVarintValue()
                    5 -> sender = r.readBytes()
                    6 -> recips.add(r.readBytes())
                    7 -> group = r.readBytes()
                    else -> r.skip(wt)
                }
            }
            return EnvelopeHeader(version, ct, schema, ts, sender, recips, group)
        }
    }
}

data class MessageHeader(
    val version: Int = 1,
    val timestamp: Long = 0L,
    val senderPubkey: ByteArray = ByteArray(0),
    val recipientsPubkey: List<ByteArray> = emptyList(),
    val groupId: ByteArray = ByteArray(0),
) {
    fun serialize(): ByteArray {
        var out = ProtoWriter.concat(
            ProtoWriter.varintField(1, version.toLong()),
            ProtoWriter.varintField(2, timestamp),
            ProtoWriter.bytesField(3, senderPubkey),
        )
        for (r in recipientsPubkey) out += ProtoWriter.bytesField(4, r)
        out += ProtoWriter.bytesField(5, groupId)
        return out
    }
}

data class MessageRecipientKeyWrap(
    val recipientPubkey: ByteArray,
    val keyNonce: ByteArray,
    val wrappedKey: ByteArray,
) {
    fun serialize(): ByteArray = ProtoWriter.concat(
        ProtoWriter.bytesField(1, recipientPubkey),
        ProtoWriter.bytesField(2, keyNonce),
        ProtoWriter.bytesField(3, wrappedKey),
    )

    companion object {
        fun parse(bytes: ByteArray): MessageRecipientKeyWrap {
            var pk = ByteArray(0); var n = ByteArray(0); var w = ByteArray(0)
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> pk = r.readBytes()
                    2 -> n = r.readBytes()
                    3 -> w = r.readBytes()
                    else -> r.skip(wt)
                }
            }
            return MessageRecipientKeyWrap(pk, n, w)
        }
    }
}

data class TinyMessage(
    val header: MessageHeader,
    val payloadNonce: ByteArray,
    val ephemeralPubkey: ByteArray,
    val payloadCiphertext: ByteArray,
    val keywraps: List<MessageRecipientKeyWrap>,
    val signature: ByteArray,
    val sessionId: ByteArray = ByteArray(0),
    val messageIndex: Long = 0L,
    /**
     * A one-on-one message's key, locked once more for each person who
     * reads the chat without being in it ([ChatReaders]). Set, even when
     * empty, on everything this app sends to one person; never on what
     * the box sends back. No part of the signature.
     */
    val oversight: List<MessageRecipientKeyWrap>? = null,
) {
    fun serialize(): ByteArray {
        var out = ProtoWriter.concat(
            ProtoWriter.bytesField(1, header.serialize()),
            ProtoWriter.bytesField(2, payloadNonce),
            ProtoWriter.bytesField(3, ephemeralPubkey),
            ProtoWriter.bytesField(4, payloadCiphertext),
        )
        for (k in keywraps) out += ProtoWriter.bytesField(5, k.serialize())
        out += ProtoWriter.bytesField(6, signature)
        out += ProtoWriter.bytesField(7, sessionId)
        out += ProtoWriter.varintField(8, messageIndex)
        if (oversight != null) {
            var copies = ByteArray(0)
            for (k in oversight) copies += ProtoWriter.bytesField(1, k.serialize())
            out += ProtoWriter.messageField(9, copies)
        }
        return out
    }

    companion object {
        fun parse(bytes: ByteArray): TinyMessage {
            var header: MessageHeader? = null
            var nonce = ByteArray(0); var eph = ByteArray(0)
            var ct = ByteArray(0); var sig = ByteArray(0)
            var session = ByteArray(0); var idx = 0L
            val wraps = mutableListOf<MessageRecipientKeyWrap>()
            var oversight: List<MessageRecipientKeyWrap>? = null
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> header = parseMessageHeader(r.readBytes())
                    2 -> nonce = r.readBytes()
                    3 -> eph = r.readBytes()
                    4 -> ct = r.readBytes()
                    5 -> wraps.add(MessageRecipientKeyWrap.parse(r.readBytes()))
                    6 -> sig = r.readBytes()
                    7 -> session = r.readBytes()
                    8 -> idx = r.readVarintValue()
                    9 -> oversight = parseCopies(r.readBytes())
                    else -> r.skip(wt)
                }
            }
            return TinyMessage(header ?: MessageHeader(), nonce, eph, ct, wraps, sig, session, idx, oversight)
        }

        /** OversightCopies { repeated MessageRecipientKeyWrap keywraps = 1; } */
        private fun parseCopies(bytes: ByteArray): List<MessageRecipientKeyWrap> {
            val wraps = mutableListOf<MessageRecipientKeyWrap>()
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                if (f == 1) wraps.add(MessageRecipientKeyWrap.parse(r.readBytes())) else r.skip(wt)
            }
            return wraps
        }

        fun parseMessageHeader(bytes: ByteArray): MessageHeader {
            var version = 0; var ts = 0L; var sender = ByteArray(0)
            val recips = mutableListOf<ByteArray>(); var group = ByteArray(0)
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> version = r.readVarintValue().toInt()
                    2 -> ts = r.readVarintValue()
                    3 -> sender = r.readBytes()
                    4 -> recips.add(r.readBytes())
                    5 -> group = r.readBytes()
                    else -> r.skip(wt)
                }
            }
            return MessageHeader(version, ts, sender, recips, group)
        }

        fun parseList(bytes: ByteArray): List<TinyMessage> = MessageList.parse(bytes).messages
    }
}

/** MessageList { repeated Message messages = 1; uint32 total_count = 2; ChatReaders readers = 3; } */
class MessageList(
    val messages: List<TinyMessage>,
    /** Who else reads the chat: sent with the messages between two people, by a box that knows. */
    val readers: ChatReaders = ChatReaders(),
    /**
     * Where the page before this one ends, to ask for it with. Empty when
     * this one reaches the chat's beginning, and from a box that knows no pages.
     */
    val older: String = "",
) {
    companion object {
        fun parse(bytes: ByteArray): MessageList {
            var older = ""
            val msgs = mutableListOf<TinyMessage>()
            var readers = ChatReaders()
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> msgs.add(TinyMessage.parse(r.readBytes()))
                    2 -> r.readVarintValue()
                    3 -> readers = ChatReaders.parse(r.readBytes())
                    4 -> older = String(r.readBytes(), Charsets.UTF_8)
                    else -> r.skip(wt)
                }
            }
            return MessageList(msgs, readers, older)
        }
    }
}

data class GroupKeyShare(
    val groupId: ByteArray,
    val sessionId: ByteArray,
    val senderMemberPubkey: ByteArray,
    val senderDevicePubkey: ByteArray,
    val recipientMemberPubkey: ByteArray,
    val recipientDevicePubkey: ByteArray,
    val createdAt: Long,
    val wrappedKeyHash: ByteArray,
    val signature: ByteArray,
) {
    fun serialize(): ByteArray = ProtoWriter.concat(
        ProtoWriter.bytesField(1, groupId),
        ProtoWriter.bytesField(2, sessionId),
        ProtoWriter.bytesField(3, senderMemberPubkey),
        ProtoWriter.bytesField(4, senderDevicePubkey),
        ProtoWriter.bytesField(5, recipientMemberPubkey),
        ProtoWriter.bytesField(6, recipientDevicePubkey),
        ProtoWriter.varintField(7, createdAt),
        ProtoWriter.bytesField(8, wrappedKeyHash),
        ProtoWriter.bytesField(9, signature),
    )

    companion object {
        fun parse(bytes: ByteArray): GroupKeyShare {
            var g = ByteArray(0); var s = ByteArray(0)
            var sm = ByteArray(0); var sd = ByteArray(0)
            var rm = ByteArray(0); var rd = ByteArray(0)
            var created = 0L; var hash = ByteArray(0); var sig = ByteArray(0)
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> g = r.readBytes()
                    2 -> s = r.readBytes()
                    3 -> sm = r.readBytes()
                    4 -> sd = r.readBytes()
                    5 -> rm = r.readBytes()
                    6 -> rd = r.readBytes()
                    7 -> created = r.readVarintValue()
                    8 -> hash = r.readBytes()
                    9 -> sig = r.readBytes()
                    else -> r.skip(wt)
                }
            }
            return GroupKeyShare(g, s, sm, sd, rm, rd, created, hash, sig)
        }
    }
}

/** GroupMessage (content.proto fields 1-4): group chat plaintext. */
data class GroupMessagePayload(
    val text: String,
    val groupId: ByteArray,
    val mediaRef: ByteArray = ByteArray(0),
    val replyToTimestamp: Long = 0L,
) {
    fun serialize(): ByteArray = ProtoWriter.concat(
        ProtoWriter.stringField(1, text),
        ProtoWriter.bytesField(2, groupId),
        ProtoWriter.bytesField(3, mediaRef),
        ProtoWriter.varintField(4, replyToTimestamp),
    )

    companion object {
        fun parse(bytes: ByteArray): GroupMessagePayload {
            var text = ""; var g = ByteArray(0)
            var media = ByteArray(0); var replyTs = 0L
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> text = String(r.readBytes(), Charsets.UTF_8)
                    2 -> g = r.readBytes()
                    3 -> media = r.readBytes()
                    4 -> replyTs = r.readVarintValue()
                    else -> r.skip(wt)
                }
            }
            return GroupMessagePayload(text, g, media, replyTs)
        }
    }
}

/** ConversationSummary (api.proto fields 1-4): one conversation-list row. */
data class ConversationSummary(
    val partnerPubkey: ByteArray = ByteArray(0),
    val lastMessageTimestamp: Long = 0L,
    val unreadCount: Int = 0,
    val lastMessagePreview: ByteArray = ByteArray(0),
) {
    fun serialize(): ByteArray = ProtoWriter.concat(
        ProtoWriter.bytesField(1, partnerPubkey),
        ProtoWriter.varintField(2, lastMessageTimestamp),
        ProtoWriter.varintField(3, unreadCount.toLong()),
        ProtoWriter.bytesField(4, lastMessagePreview),
    )

    companion object {
        fun parse(bytes: ByteArray): ConversationSummary {
            var partner = ByteArray(0); var ts = 0L; var unread = 0; var preview = ByteArray(0)
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> partner = r.readBytes()
                    2 -> ts = r.readVarintValue()
                    3 -> unread = r.readVarintValue().toInt()
                    4 -> preview = r.readBytes()
                    else -> r.skip(wt)
                }
            }
            return ConversationSummary(partner, ts, unread, preview)
        }
    }
}

/** ConversationList (api.proto): repeated ConversationSummary = 1; uint32 total_count = 2. */
data class ConversationList(
    val conversations: List<ConversationSummary> = emptyList(),
    val totalCount: Int = 0,
) {
    fun serialize(): ByteArray {
        var out = ByteArray(0)
        for (c in conversations) out += ProtoWriter.bytesField(1, c.serialize())
        out += ProtoWriter.varintField(2, totalCount.toLong())
        return out
    }

    companion object {
        fun parse(bytes: ByteArray): ConversationList {
            val convs = mutableListOf<ConversationSummary>(); var total = 0
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> convs.add(ConversationSummary.parse(r.readBytes()))
                    2 -> total = r.readVarintValue().toInt()
                    else -> r.skip(wt)
                }
            }
            return ConversationList(convs, total)
        }

        fun parseList(bytes: ByteArray): List<ConversationSummary> = parse(bytes).conversations
    }
}

object ContentTypes {
    const val GROUP_KEY_SHARE = 25
    const val CALENDAR_EVENT = 162
    const val MESSAGE_REACTION = 163
    const val MEMBER_LOCATION = 164
    const val BLOB_ANNOUNCEMENT = 165
    const val WATCH_LIBRARY_ITEM = 166
    const val WATCH_PROGRESS = 167
    const val CALL_SIGNAL = 168
    const val TV_STATE = 169
    const val COUCH_SEAT = 170
    const val COUCH_CHAT = 171
    const val MISSED_CALL_NOTE = 172
    const val GROUP_CALL_NOTE = 173
    const val GAME_RECORD = 174
    const val GAME_CHAT = 175
    const val PHOTO_COMMENT = 176
    const val LOBBY_PRESENCE = 177
    const val LOBBY_SIGNAL = 178
    const val ANNOUNCEMENT = 179
    const val EVENT_RSVP = 180
    const val CHORE_DEFINITION = 181
    const val CHORE_UPDATE = 182
    const val PHOTO_POST = 184
    /** 185 is spoken for (locked photos). */
    const val SAVED_GROUP_KEY = 186
}

/** MessageReaction (content.proto fields 1-8), signed-not-encrypted record. */
data class MessageReaction(
    val targetId: String,
    val context: String,
    val emoji: String,
    val removed: Boolean = false,
    val updatedAt: Long = 0L,
    val actorMemberPubkey: ByteArray = ByteArray(0),
    val actorDevicePubkey: ByteArray = ByteArray(0),
    val signature: ByteArray = ByteArray(0),
) {
    fun serialize(): ByteArray = ProtoWriter.concat(
        ProtoWriter.stringField(1, targetId),
        ProtoWriter.stringField(2, context),
        ProtoWriter.stringField(3, emoji),
        ProtoWriter.boolField(4, removed),
        ProtoWriter.varintField(5, updatedAt),
        ProtoWriter.bytesField(6, actorMemberPubkey),
        ProtoWriter.bytesField(7, actorDevicePubkey),
        ProtoWriter.bytesField(8, signature),
    )

    companion object {
        fun parse(bytes: ByteArray): MessageReaction {
            var target = ""; var ctx = ""; var emoji = ""
            var removed = false; var updated = 0L
            var am = ByteArray(0); var ad = ByteArray(0); var sig = ByteArray(0)
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> target = String(r.readBytes(), Charsets.UTF_8)
                    2 -> ctx = String(r.readBytes(), Charsets.UTF_8)
                    3 -> emoji = String(r.readBytes(), Charsets.UTF_8)
                    4 -> removed = r.readVarintValue() != 0L
                    5 -> updated = r.readVarintValue()
                    6 -> am = r.readBytes()
                    7 -> ad = r.readBytes()
                    8 -> sig = r.readBytes()
                    else -> r.skip(wt)
                }
            }
            return MessageReaction(target, ctx, emoji, removed, updated, am, ad, sig)
        }
    }
}

/** CalendarEvent (content.proto fields 1-16), signed-not-encrypted record. */
data class CalendarEvent(
    val eventId: ByteArray,
    val title: String,
    val notes: String = "",
    val location: String = "",
    val startUnix: Long = 0L,
    val endUnix: Long = 0L,
    val timezone: String = "",
    val allDay: Boolean = false,
    val rrule: String = "",
    val createdBy: ByteArray = ByteArray(0),
    val actorMemberPubkey: ByteArray = ByteArray(0),
    val actorDevicePubkey: ByteArray = ByteArray(0),
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val deleted: Boolean = false,
    val signature: ByteArray = ByteArray(0),
) {
    fun serialize(): ByteArray = ProtoWriter.concat(
        ProtoWriter.bytesField(1, eventId),
        ProtoWriter.stringField(2, title),
        ProtoWriter.stringField(3, notes),
        ProtoWriter.stringField(4, location),
        ProtoWriter.varintField(5, startUnix),
        ProtoWriter.varintField(6, endUnix),
        ProtoWriter.stringField(7, timezone),
        ProtoWriter.boolField(8, allDay),
        ProtoWriter.stringField(9, rrule),
        ProtoWriter.bytesField(10, createdBy),
        ProtoWriter.bytesField(11, actorMemberPubkey),
        ProtoWriter.bytesField(12, actorDevicePubkey),
        ProtoWriter.varintField(13, createdAt),
        ProtoWriter.varintField(14, updatedAt),
        ProtoWriter.boolField(15, deleted),
        ProtoWriter.bytesField(16, signature),
    )

    companion object {
        fun parse(bytes: ByteArray): CalendarEvent {
            var id = ByteArray(0); var title = ""; var notes = ""; var loc = ""
            var start = 0L; var end = 0L; var tz = ""; var allDay = false; var rrule = ""
            var cb = ByteArray(0); var am = ByteArray(0); var ad = ByteArray(0)
            var created = 0L; var updated = 0L; var deleted = false; var sig = ByteArray(0)
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> id = r.readBytes()
                    2 -> title = String(r.readBytes(), Charsets.UTF_8)
                    3 -> notes = String(r.readBytes(), Charsets.UTF_8)
                    4 -> loc = String(r.readBytes(), Charsets.UTF_8)
                    5 -> start = r.readVarintValue()
                    6 -> end = r.readVarintValue()
                    7 -> tz = String(r.readBytes(), Charsets.UTF_8)
                    8 -> allDay = r.readVarintValue() != 0L
                    9 -> rrule = String(r.readBytes(), Charsets.UTF_8)
                    10 -> cb = r.readBytes()
                    11 -> am = r.readBytes()
                    12 -> ad = r.readBytes()
                    13 -> created = r.readVarintValue()
                    14 -> updated = r.readVarintValue()
                    15 -> deleted = r.readVarintValue() != 0L
                    16 -> sig = r.readBytes()
                    else -> r.skip(wt)
                }
            }
            return CalendarEvent(id, title, notes, loc, start, end, tz, allDay, rrule, cb, am, ad, created, updated, deleted, sig)
        }
    }
}

/** MemberLocation (content.proto fields 1-8), signed-not-encrypted record. */
data class MemberLocation(
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val accuracy: Double = 0.0,
    val updatedAt: Long = 0L,
    val actorMemberPubkey: ByteArray = ByteArray(0),
    val actorDevicePubkey: ByteArray = ByteArray(0),
    val signature: ByteArray = ByteArray(0),
    val sharingOff: Boolean = false,
) {
    fun serialize(): ByteArray = ProtoWriter.concat(
        ProtoWriter.doubleField(1, latitude),
        ProtoWriter.doubleField(2, longitude),
        ProtoWriter.doubleField(3, accuracy),
        ProtoWriter.varintField(4, updatedAt),
        ProtoWriter.bytesField(5, actorMemberPubkey),
        ProtoWriter.bytesField(6, actorDevicePubkey),
        ProtoWriter.bytesField(7, signature),
        ProtoWriter.boolField(8, sharingOff),
    )

    companion object {
        fun parse(bytes: ByteArray): MemberLocation {
            var lat = 0.0; var lon = 0.0; var acc = 0.0; var updated = 0L
            var am = ByteArray(0); var ad = ByteArray(0); var sig = ByteArray(0); var off = false
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> lat = java.lang.Double.longBitsToDouble(r.readFixed64())
                    2 -> lon = java.lang.Double.longBitsToDouble(r.readFixed64())
                    3 -> acc = java.lang.Double.longBitsToDouble(r.readFixed64())
                    4 -> updated = r.readVarintValue()
                    5 -> am = r.readBytes()
                    6 -> ad = r.readBytes()
                    7 -> sig = r.readBytes()
                    8 -> off = r.readVarintValue() != 0L
                    else -> r.skip(wt)
                }
            }
            return MemberLocation(lat, lon, acc, updated, am, ad, sig, off)
        }
    }
}
