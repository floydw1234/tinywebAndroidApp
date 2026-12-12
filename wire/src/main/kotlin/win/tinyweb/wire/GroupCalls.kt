package win.tinyweb.wire

/**
 * Group calls (K30, mesh v1): a group call belongs to a group
 * conversation. Starting one posts a signed [GroupCallNote] (content
 * type 173, TWGCALL) announcing the call with a fresh group call id;
 * that note is the roster anchor. Anyone in the group can join while
 * the call stands by posting a `joined` note; leaving posts `left`;
 * the starter ending the call, or the last person leaving, posts
 * `ended` and the room keeps a plain summary line.
 *
 * Media is pairwise mesh: every pair of participants runs the
 * existing 1:1 call machinery (signed signals, fingerprint binding,
 * relay fallback, ICE restart, stats) with call ids derived from the
 * group call id plus the pair's member keys ([GroupCallMesh]), so
 * each pair's state is independent. Group calls never ring phones:
 * the room shows "Group call going on — Join" while one is live.
 */

/**
 * GroupCallNote (content.proto fields 1-9 plus the iOS extension field 10),
 * signed-not-encrypted record. Field 10 (`media`, start notes only) is not in
 * the box proto and is excluded from the TWGCALL digest (fields 1-8), so the
 * box and older readers skip it and verify the note exactly as before.
 */
data class GroupCallNote(
    val groupId: ByteArray = ByteArray(0),
    val groupCallId: ByteArray = ByteArray(0),
    val kind: String = "",
    val actorMemberPubkey: ByteArray = ByteArray(0),
    val actorDevicePubkey: ByteArray = ByteArray(0),
    val createdAt: Long = 0L,
    val participantCount: Long = 0L,
    val durationSeconds: Long = 0L,
    val signature: ByteArray = ByteArray(0),
    val media: String = "",
) {
    fun serialize(): ByteArray = ProtoWriter.concat(
        ProtoWriter.bytesField(1, groupId),
        ProtoWriter.bytesField(2, groupCallId),
        ProtoWriter.stringField(3, kind),
        ProtoWriter.bytesField(4, actorMemberPubkey),
        ProtoWriter.bytesField(5, actorDevicePubkey),
        ProtoWriter.varintField(6, createdAt),
        ProtoWriter.varintField(7, participantCount),
        ProtoWriter.varintField(8, durationSeconds),
        ProtoWriter.bytesField(9, signature),
        ProtoWriter.stringField(10, media),
    )

    companion object {
        fun parse(bytes: ByteArray): GroupCallNote {
            var group = ByteArray(0); var call = ByteArray(0); var kind = ""
            var am = ByteArray(0); var ad = ByteArray(0)
            var created = 0L; var count = 0L; var duration = 0L; var sig = ByteArray(0)
            var media = ""
            val r = ProtoReader(bytes)
            while (true) {
                val (f, wt) = r.nextTag() ?: break
                when (f) {
                    1 -> group = r.readBytes()
                    2 -> call = r.readBytes()
                    3 -> kind = String(r.readBytes(), Charsets.UTF_8)
                    4 -> am = r.readBytes()
                    5 -> ad = r.readBytes()
                    6 -> created = r.readVarintValue()
                    7 -> count = r.readVarintValue()
                    8 -> duration = r.readVarintValue()
                    9 -> sig = r.readBytes()
                    10 -> media = String(r.readBytes(), Charsets.UTF_8)
                    else -> r.skip(wt)
                }
            }
            return GroupCallNote(group, call, kind, am, ad, created, count, duration, sig, media)
        }
    }
}

object GroupCalls {
    const val KIND_STARTED: String = "started"
    const val KIND_JOINED: String = "joined"
    const val KIND_LEFT: String = "left"
    const val KIND_ENDED: String = "ended"
    val KINDS: Set<String> = setOf(KIND_STARTED, KIND_JOINED, KIND_LEFT, KIND_ENDED)

    const val MEDIA_VOICE: String = "voice"
    const val MEDIA_VIDEO: String = "video"

    /** Mesh v1 cap: beyond this the join button explains plainly instead of joining. */
    const val MAX_PARTICIPANTS: Int = 6

    /** Plain words shown when a group call is at the cap. */
    const val FULL_MESSAGE: String =
        "This group call is full — $MAX_PARTICIPANTS people are already in it. You can join when someone leaves."

    fun newGroupCallId(): ByteArray = Crypto.randomBytes(16)

    /** Build one signed group-call note envelope; actor fields come from [actor]. */
    fun buildNoteEnvelope(actor: Identity, note: GroupCallNote): Envelope {
        require(note.groupId.isNotEmpty()) { "group call note needs a group id" }
        require(note.groupCallId.size == 16) { "group_call_id must be 16 bytes" }
        require(note.kind in KINDS) { "unknown group call note kind: ${note.kind}" }
        // Field 10 rides only on start notes (iOS buildEnvelope); the digest
        // covers fields 1-8, so carrying it never changes the signature.
        if (note.kind == KIND_STARTED) {
            require(note.media.isEmpty() || note.media == MEDIA_VOICE || note.media == MEDIA_VIDEO) {
                "unknown group call media: ${note.media}"
            }
        }
        val filled = note.copy(
            actorMemberPubkey = actor.memberPubkey,
            actorDevicePubkey = actor.devicePubkey,
            media = if (note.kind == KIND_STARTED) note.media else "",
        )
        val sig = Crypto.ed25519Sign(Digests.groupCallDigest(filled), actor.deviceSecret)
        val record = filled.copy(signature = sig)
        val payload = record.serialize()
        val header = EnvelopeHeader(1, ContentTypes.GROUP_CALL_NOTE, 1, record.createdAt, actor.devicePubkey, emptyList(), filled.groupId)
        val envSig = Crypto.ed25519Sign(Digests.envelopeDigest(header, payload), actor.deviceSecret)
        return Envelope(header, ByteArray(24), actor.devicePubkey, payload, emptyList(), envSig)
    }

    fun verifyNote(record: GroupCallNote): Boolean {
        if (record.groupCallId.size != 16) return false
        if (record.kind !in KINDS) return false
        if (record.actorMemberPubkey.size != 32 || record.actorDevicePubkey.size != 32) return false
        if (record.signature.size != 64) return false
        return Crypto.ed25519Verify(record.signature, Digests.groupCallDigest(record), record.actorDevicePubkey)
    }

    /** Deterministic note order for roster replay: time, then started < joined < left < ended, then actor. */
    fun sortNotes(notes: List<GroupCallNote>): List<GroupCallNote> =
        notes.sortedWith(compareBy({ it.createdAt }, { kindRank(it.kind) }, { Hex.encode(it.actorMemberPubkey) }))

    private fun kindRank(kind: String): Int = when (kind) {
        KIND_STARTED -> 0
        KIND_JOINED -> 1
        KIND_LEFT -> 2
        KIND_ENDED -> 3
        else -> 4
    }

    /** Summary kept in the room after a call ends, e.g. "Group call · 24 min · 3 people". */
    fun summaryLine(durationSeconds: Long, people: Int): String {
        val length = if (durationSeconds < 60) "under a minute" else "${durationSeconds / 60} min"
        val who = if (people == 1) "1 person" else "$people people"
        return "Group call · $length · $who"
    }
}

/** Whether [memberHex] may join the call described by [roster]. */
enum class GroupCallJoinCheck { JOINABLE, ALREADY_IN, FULL, NOT_LIVE, ENDED }

fun GroupCallRoster.joinCheck(memberHex: String): GroupCallJoinCheck = when {
    !isLive && ended -> GroupCallJoinCheck.ENDED
    !isLive -> GroupCallJoinCheck.NOT_LIVE
    participants.contains(memberHex.lowercase()) -> GroupCallJoinCheck.ALREADY_IN
    participants.size >= GroupCalls.MAX_PARTICIPANTS -> GroupCallJoinCheck.FULL
    else -> GroupCallJoinCheck.JOINABLE
}

/**
 * Roster for one group's group calls, rebuilt by replaying verified
 * notes in [GroupCalls.sortNotes] order. One live call per group at a
 * time (v1): a `started` note for a different call while one is live
 * is ignored, and a `started` note after the previous call ended
 * begins the next call. Duplicate joins, leaves by non-participants,
 * and notes for other groups or other (not-current) calls are ignored.
 */
class GroupCallRoster(val groupIdHex: String) {
    var groupCallIdHex: String = ""
        private set
    var starterMemberHex: String = ""
        private set
    /** Start-note media (field 10): `video` for a video start, else `voice` (iOS fold default). */
    var media: String = GroupCalls.MEDIA_VOICE
        private set
    var startedAt: Long = 0L
        private set
    var endedAt: Long = 0L
        private set
    var ended: Boolean = false
        private set
    /** Set when the last participant left but no `ended` note has been seen yet. */
    var awaitingEndNote: Boolean = false
        private set

    private val _participants = LinkedHashSet<String>()
    /** Member hexes (lowercase) currently in the call, in join order. */
    val participants: Set<String> get() = _participants

    /** Largest roster size reached in the current/last call. */
    var peakParticipants: Int = 0
        private set
    private var endedPeople: Int = 0
    private var endedDurationSeconds: Long = 0L

    val isLive: Boolean get() = groupCallIdHex.isNotEmpty() && !ended && _participants.isNotEmpty()

    /** Apply one verified note. Returns true when it changed the roster. */
    fun apply(note: GroupCallNote): Boolean {
        if (!Hex.encode(note.groupId).equals(groupIdHex, ignoreCase = true)) return false
        if (note.kind !in GroupCalls.KINDS || note.groupCallId.size != 16) return false
        val callHex = Hex.encode(note.groupCallId)
        val actor = Hex.encode(note.actorMemberPubkey).lowercase()
        if (actor.length != 64) return false
        return when (note.kind) {
            GroupCalls.KIND_STARTED -> {
                if (isLive) return false
                // A fresh start (first ever, or after the last call ended).
                groupCallIdHex = callHex
                starterMemberHex = actor
                media = if (note.media == GroupCalls.MEDIA_VIDEO) GroupCalls.MEDIA_VIDEO else GroupCalls.MEDIA_VOICE
                startedAt = note.createdAt
                endedAt = 0L
                ended = false
                awaitingEndNote = false
                endedPeople = 0
                endedDurationSeconds = 0L
                peakParticipants = 0
                _participants.clear()
                addParticipant(actor)
                true
            }
            GroupCalls.KIND_JOINED -> {
                if (!isLive || !callHex.equals(groupCallIdHex, ignoreCase = true)) return false
                if (_participants.contains(actor)) return false
                if (_participants.size >= GroupCalls.MAX_PARTICIPANTS) return false
                addParticipant(actor)
                true
            }
            GroupCalls.KIND_LEFT -> {
                if (groupCallIdHex.isEmpty() || ended) return false
                if (!callHex.equals(groupCallIdHex, ignoreCase = true)) return false
                if (!_participants.remove(actor)) return false
                if (_participants.isEmpty()) {
                    ended = true
                    endedAt = note.createdAt
                    awaitingEndNote = true
                    endedPeople = peakParticipants
                    endedDurationSeconds = (note.createdAt - startedAt).coerceAtLeast(0L)
                }
                true
            }
            GroupCalls.KIND_ENDED -> {
                if (groupCallIdHex.isEmpty() || ended) return false
                if (!callHex.equals(groupCallIdHex, ignoreCase = true)) return false
                ended = true
                endedAt = note.createdAt
                awaitingEndNote = false
                endedPeople = if (note.participantCount > 0) note.participantCount.toInt() else peakParticipants
                endedDurationSeconds = if (note.durationSeconds > 0) note.durationSeconds
                    else (note.createdAt - startedAt).coerceAtLeast(0L)
                _participants.clear()
                true
            }
            else -> false
        }
    }

    private fun addParticipant(actor: String) {
        _participants.add(actor)
        if (_participants.size > peakParticipants) peakParticipants = _participants.size
    }

    /** The ended note the last leaver (or the starter ending early) should post. */
    fun endedNoteDuration(nowSeconds: Long): Long = (nowSeconds - startedAt).coerceAtLeast(0L)

    /** Plain summary line for the room once the call has ended; null while live or before any call. */
    fun summaryLine(): String? {
        if (!ended || groupCallIdHex.isEmpty()) return null
        val people = if (endedPeople > 0) endedPeople else peakParticipants
        return GroupCalls.summaryLine(endedDurationSeconds, people)
    }
}

/** Pairwise-mesh derivation: one independent 1:1 call id per pair of participants. */
object GroupCallMesh {
    /** Unsigned lexicographic byte order (member keys sort the same on every phone). */
    fun compareMembers(a: ByteArray, b: ByteArray): Int {
        val n = minOf(a.size, b.size)
        for (i in 0 until n) {
            val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (d != 0) return d
        }
        return a.size - b.size
    }

    /**
     * The 1:1 call id for a pair inside a group call:
     * SHA256("TWGROUPPAIR\0" || groupCallId || lowMember || highMember)[0..16].
     * Order-independent: both members derive the same id for the pair.
     */
    fun pairCallId(groupCallId: ByteArray, memberA: ByteArray, memberB: ByteArray): ByteArray {
        require(groupCallId.size == 16) { "group_call_id must be 16 bytes" }
        require(memberA.size == 32 && memberB.size == 32) { "member keys must be 32 bytes" }
        require(!memberA.contentEquals(memberB)) { "a pair needs two different members" }
        val (lo, hi) = if (compareMembers(memberA, memberB) < 0) memberA to memberB else memberB to memberA
        return Crypto.sha256(
            "TWGROUPPAIR\u0000".toByteArray(Charsets.UTF_8),
            groupCallId, lo, hi,
        ).copyOf(16)
    }

    fun pairCallIdHex(groupCallIdHex: String, memberAHex: String, memberBHex: String): String =
        Hex.encode(pairCallId(Hex.decode(groupCallIdHex), Hex.decode(memberAHex), Hex.decode(memberBHex)))

    /** The lexicographically smaller member initiates the pair, so exactly one side offers. */
    fun isInitiator(myMember: ByteArray, peerMember: ByteArray): Boolean =
        compareMembers(myMember, peerMember) < 0

    data class PairPlan(val peerMemberHex: String, val pairCallIdHex: String, val iInitiate: Boolean)

    /** Every pair [myMemberHex] should hold for [participantsHex]: one per other participant, sorted by peer. */
    fun desiredPairs(myMemberHex: String, groupCallIdHex: String, participantsHex: Collection<String>): List<PairPlan> {
        val me = myMemberHex.lowercase()
        return participantsHex.map { it.lowercase() }
            .filter { it != me }
            .distinct()
            .sorted()
            .map { peer ->
                PairPlan(
                    peerMemberHex = peer,
                    pairCallIdHex = pairCallIdHex(groupCallIdHex, me, peer),
                    iInitiate = isInitiator(Hex.decode(me), Hex.decode(peer)),
                )
            }
    }

    data class PairDiff(val toConnect: List<PairPlan>, val toDisconnect: List<String>)

    /** Diff desired pairs against the peers already connected: joining connects, leaving disconnects. */
    fun diff(desired: List<PairPlan>, existingPeerHexes: Collection<String>): PairDiff {
        val existing = existingPeerHexes.map { it.lowercase() }.toSet()
        val wanted = desired.map { it.peerMemberHex }.toSet()
        return PairDiff(
            toConnect = desired.filter { it.peerMemberHex !in existing },
            toDisconnect = existing.filter { it !in wanted }.sorted(),
        )
    }
}
