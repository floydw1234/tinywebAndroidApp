package win.tinyweb.wire

import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Proxy
import java.net.URL
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection

data class NodeUser(val pubkeyHex: String, val username: String)

data class NodeGroup(
    val groupIdHex: String,
    val name: String,
    val creatorHex: String,
    val membersHex: List<String>,
    /**
     * True for the dataset's bulletin: the one group the box owns
     * (the family's Living Room chat, the neighborhood's Group
     * Chat). Its members follow the family or the neighborhood
     * roster and the box is their only writer. False from boxes
     * that predate it.
     */
    val isBulletin: Boolean = false,
)

/**
 * The node's share distribution for one group (GET /groups/:id/share-recipients):
 * trusted member devices plus the family box's reader pubkeys. Each box reader
 * receives a session share addressed to its pubkey as both member and device
 * (webui ShareRecipientSet in api.ts).
 */
data class ShareRecipientSet(
    val devices: List<Pair<String, String>>,
    val boxReaderPubkeys: List<String>,
    /** What shows each of [devices] is its member's, as the box sent it; an older box sends none. */
    val vouchers: Map<Pair<String, String>, PhoneVoucher> = emptyMap(),
    /** Members the box listed a phone for that they never signed for. It is in no list here. */
    val refused: List<String> = emptyList(),
) {
    /** Every (member, device) share target: device shares first, then one per box reader. */
    val shareTargets: List<Pair<String, String>>
        get() = devices + boxReaderPubkeys.map { it to it }

    /** Device shares plus box-reader shares the node expects for a new sender session. */
    val attemptedShareCount: Int
        get() = devices.size + boxReaderPubkeys.size

    /**
     * A new group session must hand the root key to someone. Zero targets means
     * the box returned an empty B4 distribution — sending would encrypt for nobody.
     */
    fun requireNonEmptyCryptoAudience() {
        if (attemptedShareCount == 0) {
            throw IllegalStateException(
                "The family box returned no one who can receive the group encryption key. The message was not sent.",
            )
        }
    }
}

data class BeginResult(
    val code: String,
    val expiresAt: Long,
    val status: String = "pending",
    val certHex: String = "",
    /** The pin [NodeTlsPin] learned from the enroll handshake — not a raw reply hash. */
    val tlsCertSha256: String? = null,
)
data class EnrollStatusResult(
    val status: String, val memberHex: String?, val deviceHex: String?, val expiresAt: Long?,
    /** With `approved`: true for a fledgling joining a family where parents read a kid's chats. False from an older box. */
    val parentsReadChats: Boolean = false,
)
data class PendingInfo(
    val status: String,
    val displayName: String?,
    val deviceLabel: String?,
    val memberHex: String?,
    val deviceHex: String?,
    val certHashHex: String?,
    val tlsCertSha256: String? = null,
    val expiresAt: Long?,
    val code: String? = null,
    val inviteId: String? = null,
    val codeHash: String? = null,
    /** Box `pending_entry`: true only when the joiner began as a fledgling. */
    val isFledgling: Boolean = false,
    /** Box `pending_entry`: the fledgling sponsor, only on fledgling pendings. */
    val fledglingSponsorMemberPubkey: String? = null,
) {
    /** True when this pending is identified by its code hash alone (no raw code). */
    val isHashIdentified: Boolean
        get() = code.isNullOrBlank() && !codeHash.isNullOrBlank()

    /** Map key for this pending: the raw code when it has one, else its code hash. */
    fun pendingKey(): String? =
        code?.takeIf { it.isNotBlank() } ?: codeHash?.trim()?.lowercase()?.takeIf { it.isNotBlank() }

    /** Watched enrollment for BLE matching, usable with a raw code or a code hash. Null when it carries neither. */
    fun watchedEnrollment(): WatchedEnrollment? {
        if (code.isNullOrBlank() && codeHash.isNullOrBlank()) return null
        return WatchedEnrollment(
            code = code?.takeIf { it.isNotBlank() },
            inviteId = inviteId,
            codeHash = codeHash?.trim()?.lowercase()?.takeIf { it.isNotBlank() },
        )
    }
}

/** Reply of `GET /setup/status`; an older box never asks for a code. */
data class SetupStatus(val fresh: Boolean, val memberCount: Int, val needsCode: Boolean = false)

data class FetchedEnvelope(val contentType: Int, val timestamp: Long, val envelope: Envelope)

/** An HTTP failure from the family box: status plus raw body, for the log. The screen only ever sees [HumanError]. */
class NodeHttpException(
    val operation: String,
    val statusCode: Int,
    val responseBody: String,
) : Exception("$operation failed (HTTP $statusCode)") {
    val serverError: String? get() = NodeClient.extractJsonString(responseBody, "error")
}

/** Why the family's address was not changed, in words for the person changing it. */
class BoxAddressException(message: String) : Exception(message) {
    companion object {
        const val NOT_AN_ADDRESS = "That isn't an address phones can use. It should look like https://family.example.com"
        const val NOT_THERE = "Your family's box doesn't answer at that address yet. Set the address up first, then try again. Nothing was changed."
        const val OLD_BOX = "Your family's box needs an update before its address can be changed."
    }
}

/**
 * Node HTTP client. Pure JVM (HttpURLConnection) so JVM tests and the
 * live-check harness use exactly the code the app ships.
 */
class NodeClient(
    var baseUrl: String,
    val apiKey: String = "",
    val tlsCertSha256: String? = null,
    /** Finds the box when its address doesn't reach it. */
    private val routes: BoxRoutes = BoxRoutes.shared,
) {

    /** SHA-256 (hex) of the leaf certificate from the last HTTPS request, if any. */
    var lastObservedTlsCertSha256: String? = null
        private set

    /** Whether the last HTTPS handshake passed system trust for the peer host. */
    var lastSystemTrustPassed: Boolean = false
        private set

    /**
     * The pin record's owner registers here to learn a verified rotation:
     * invoked with the new pin after a completed HTTPS exchange whose leaf
     * passed system trust and differs from the construction pin (through
     * [NodeTlsPin.verifiedRotationPin]). Never invoked for an unverified
     * mismatch — that refusal throws before any exchange completes.
     */
    var onVerifiedPinRotation: ((String) -> Unit)? = null

    private fun notifyVerifiedPinRotation() {
        val candidate = NodeTlsPin.verifiedRotationPin(
            tlsCertSha256, lastObservedTlsCertSha256, lastSystemTrustPassed,
        ) ?: return
        onVerifiedPinRotation?.invoke(candidate)
    }

    /** What this family's box has shown before; its owner gives one that is kept ([BoxVouching]). */
    var vouching: BoxVouching = BoxVouching.ForNow()

    /** The developer's key goes to the developer's own box and to no other. */
    private fun applyApiKey(conn: HttpURLConnection) {
        if (apiKey.isNotBlank() && takesApiKey(conn.url)) conn.setRequestProperty("x-api-key", apiKey)
    }

    private fun usesHttps(): Boolean = baseUrl.trim().startsWith("https://", ignoreCase = true)

    /** Resolve the TLS pin to persist after [body] (optional JSON) on a HTTPS box URL. */
    fun tlsPinFromResponse(body: String?): String? {
        if (!usesHttps()) return null
        val jsonPin = body?.let { extractJsonString(it, "tls_cert_sha256") }
        return NodeTlsPin.pinAfterTlsResponse(
            tlsCertSha256, lastObservedTlsCertSha256, jsonPin, lastSystemTrustPassed,
        )
    }

    /**
     * A first join's learned pin, required on HTTPS: [NodeTlsPin] fails it
     * plainly when neither a system-trusted presented leaf nor the box's
     * published fingerprint was learned. Cleartext has no certificate to
     * learn, so the pin stays null there.
     */
    fun requireSetupPin(learned: String?): String? =
        if (usesHttps()) NodeTlsPin.requireLearnedSetupPin(learned) else learned

    /**
     * The one setup-pin probe, shared by the founder and remote-redeem
     * flows: a pin this client has already learned (a system-trusted
     * presented leaf, or an established pin) stands; otherwise the box's
     * published fingerprint is fetched via `GET /node/info` through this
     * same client and handed to [NodeTlsPin] as the published input.
     * Returns what the owner learned, or null when neither a trusted leaf
     * nor a published fingerprint exists. Cleartext has no certificate to
     * learn, so it probes nothing and returns null.
     */
    fun learnSetupPin(): String? {
        if (!usesHttps()) return null
        var pin = tlsPinFromResponse(null)
        if (pin == null) {
            val info = nodeInfo()
            pin = tlsPinFromResponse("""{"tls_cert_sha256":"${info.tlsCertSha256.orEmpty()}"}""")
        }
        return pin
    }

    /** The box's own answer to one request, wherever the box is now ([BoxRoutes]). */
    private fun openConnection(
        method: String, path: String, query: String,
        identity: Identity?, body: ByteArray?, contentType: String?,
    ): Pair<Int, ByteArray> =
        routes.carry(baseUrl, tlsCertSha256, rereads = method == "GET") { place ->
            exchange(place, method, path, query) { conn ->
                if (identity != null) sign(conn, identity, method, path, query, body ?: ByteArray(0))
                if (body != null) {
                    conn.doOutput = true
                    if (contentType != null) conn.setRequestProperty("Content-Type", contentType)
                    conn.outputStream.use { it.write(body) }
                }
            }
        }.let { it.code to it.bytes }

    private fun sign(conn: HttpURLConnection, identity: Identity, method: String, path: String, query: String, body: ByteArray) {
        val now = System.currentTimeMillis() / 1000
        for ((k, v) in identity.signedHeaders(method, path, query, now, body, datasetPath(baseUrl))) conn.setRequestProperty(k, v)
    }

    /** One request to one [place]. [prepare] adds what is particular to it and writes the body. */
    private fun exchange(
        place: BoxPlace, method: String, path: String, query: String = "",
        readTimeoutMs: Int = 15_000, prepare: (HttpURLConnection) -> Unit = {},
    ): BoxReply {
        val conn = open(place, method, path, query, readTimeoutMs)
        val pinning = (conn as? HttpsURLConnection)?.let { NodeTlsPin.apply(it, place.pin, it.url.host, place.onlyPin) }
        applyApiKey(conn)
        var tlsExchangeCompleted = false
        try {
            // Inside the try: writing opens the connection, and a refused
            // certificate must surface in its own words here too.
            prepare(conn)
            val code = conn.responseCode
            tlsExchangeCompleted = true
            return reply(conn, code)
        } catch (e: Exception) {
            throw pinRefusal(e) ?: e
        } finally {
            // What the box's local name shows is not the address's certificate.
            if (pinning != null && !place.onlyPin) {
                pinning.observedPin?.let { observed -> lastObservedTlsCertSha256 = observed }
                lastSystemTrustPassed = pinning.systemTrustPassed
                if (tlsExchangeCompleted) notifyVerifiedPinRotation()
            }
        }
    }

    private fun jsonEscape(s: String): String = s
        .replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")

    private fun httpFailure(operation: String, bytes: ByteArray, code: Int): NodeHttpException =
        NodeHttpException(operation, code, String(bytes, Charsets.UTF_8))

    // Minimal JSON parsing: enough for the node's flat response shapes.
    companion object {
        private const val PROOF_MS = 4_000

        private fun open(
            place: BoxPlace, method: String, path: String, query: String, readTimeoutMs: Int,
            lookUp: (String) -> InetAddress = LocalNames::recent,
        ): HttpURLConnection {
            var url = URL(requestUrl(place.base, path, query))
            // Android before 12 looks up no `.local` names; the certificate, not the name, says which box this is.
            if (place.onlyPin && LocalNames.isLocal(url.host)) {
                url = URL(url.protocol, lookUp(url.host).hostAddress, url.port, url.file)
            }
            // The home network's own addresses are never a proxy's to reach.
            val conn = (if (place.onlyPin) url.openConnection(Proxy.NO_PROXY) else url.openConnection()) as HttpURLConnection
            conn.requestMethod = method
            conn.connectTimeout = 10_000
            conn.readTimeout = readTimeoutMs
            conn.doInput = true
            return conn
        }

        private fun reply(conn: HttpURLConnection, code: Int): BoxReply {
            val bytes = try {
                (if (code in 200..299) conn.inputStream else conn.errorStream)?.readBytes() ?: ByteArray(0)
            } catch (e: Exception) {
                ByteArray(0)
            }
            return BoxReply(
                code, bytes, conn.getHeaderField(BoxPlaces.HEADER)?.trim()?.lowercase(),
                contentType = conn.getHeaderField("Content-Type"), contentRange = conn.getHeaderField("Content-Range"),
            )
        }

        private fun pinRefusal(e: Exception): TlsPinException? {
            var cur: Throwable? = e
            val seen = mutableSetOf<Throwable>()
            while (cur != null && seen.add(cur)) {
                if (cur is TlsPinException) return cur
                cur = cur.cause
            }
            return null
        }

        /**
         * What the box at [place] says of itself, with its signature
         * checked; null when nothing there can say. Unsigned: nothing of
         * this phone's goes to a place before the box has proved itself.
         * [shown] gets the certificate met there.
         */
        fun boxPlacesAt(place: BoxPlace, shown: (String) -> Unit = {}): BoxPlaces? {
            if (!place.base.trim().startsWith("https://", ignoreCase = true)) return null
            val conn = open(place, "GET", BoxPlaces.PATH, "", PROOF_MS, LocalNames::find)
            conn.connectTimeout = PROOF_MS
            conn.instanceFollowRedirects = false
            val pinning = NodeTlsPin.apply(conn as HttpsURLConnection, place.pin, conn.url.host, place.onlyPin)
            val reply = try { reply(conn, conn.responseCode) } catch (e: Exception) { throw pinRefusal(e) ?: e }
            pinning.observedPin?.let(shown)
            return reply.takeIf { it.code == 200 }?.let { BoxPlaces.verified(String(it.bytes, Charsets.UTF_8)) }
        }

        /** The one box that asks for the developer's key (its developer pages). */
        const val API_KEY_HOST: String = "devbox.tinyweb.win"

        /** [API_KEY_HOST], or a scratch box on this same machine. */
        fun takesApiKey(url: URL): Boolean =
            (url.protocol.equals("https", ignoreCase = true) && url.host.equals(API_KEY_HOST, ignoreCase = true)) ||
                url.host == "127.0.0.1" || url.host.equals("localhost", ignoreCase = true)

        /** The iOS `GET /events` window length: 30 days in seconds. */
        const val EVENTS_WINDOW_SECONDS: Long = 30L * 86_400L

        /**
         * Full request URL for [path] on [baseUrl]. A hosted base
         * (`https://box/d/<name>`) is carried unchanged, so the box's
         * dataset router sees `/d/<name>` + [path] and strips the
         * prefix before dispatch; the signed digest covers the
         * stripped [path] alone, exactly as the box verifies it.
         */
        fun requestUrl(baseUrl: String, path: String, query: String = ""): String =
            baseUrl.trim().trimEnd('/') + path + if (query.isNotEmpty()) "?$query" else ""

        /**
         * The box's dataset that [baseUrl] names, as the phone's proof signs
         * it: `/d/<name>` with the name as it stands in the address, or empty
         * for the family's own. Whatever else the address holds (a host, the
         * `/api` some have) is how the box is reached and not which dataset;
         * the box drops it before it checks.
         */
        fun datasetPath(baseUrl: String): String {
            val segments = URL(baseUrl.trim()).path.split('/').filter { it.isNotEmpty() }
            val at = segments.dropLast(1).indexOf("d")
            return if (at < 0) "" else "/d/${segments[at + 1]}"
        }

        fun extractJsonString(json: String, key: String): String? {
            val needle = "\"$key\""
            // Skip occurrences that are a VALUE, not a key (e.g. "kind":"text"
            // must not satisfy a lookup for "text"): require a colon after.
            var idx = json.indexOf(needle)
            while (idx >= 0) {
                val after = json.substring(idx + needle.length).trimStart()
                if (after.startsWith(":")) break
                idx = json.indexOf(needle, idx + needle.length)
            }
            if (idx < 0) return null
            val colon = json.indexOf(':', idx + needle.length)
            if (colon < 0) return null
            val rest = json.substring(colon + 1).trimStart()
            if (!rest.startsWith("\"")) return null
            val sb = StringBuilder()
            var i = 1
            while (i < rest.length) {
                val c = rest[i]
                if (c == '\\' && i + 1 < rest.length) {
                    when (rest[i + 1]) {
                        'n' -> { sb.append('\n'); i += 2 }
                        'r' -> { sb.append('\r'); i += 2 }
                        't' -> { sb.append('\t'); i += 2 }
                        'b' -> { sb.append('\b'); i += 2 }
                        'f' -> { sb.append('\u000C'); i += 2 }
                        'u' -> {
                            val hex = if (i + 5 < rest.length) rest.substring(i + 2, i + 6) else ""
                            val code = hex.toIntOrNull(16)
                            if (code != null) { sb.append(code.toChar()); i += 6 } else { sb.append('u'); i += 2 }
                        }
                        else -> { sb.append(rest[i + 1]); i += 2 }
                    }
                    continue
                }
                if (c == '"') break
                sb.append(c); i++
            }
            return sb.toString()
        }

        fun extractJsonLong(json: String, key: String): Long? {
            val needle = "\"$key\""
            val idx = json.indexOf(needle)
            if (idx < 0) return null
            val colon = json.indexOf(':', idx + needle.length)
            if (colon < 0) return null
            val rest = json.substring(colon + 1).trimStart()
            val num = rest.takeWhile { it.isDigit() || it == '-' }
            return num.toLongOrNull()
        }

        fun extractJsonDouble(json: String, key: String): Double? {
            val needle = "\"$key\""
            val idx = json.indexOf(needle)
            if (idx < 0) return null
            val colon = json.indexOf(':', idx + needle.length)
            if (colon < 0) return null
            val rest = json.substring(colon + 1).trimStart()
            val num = rest.takeWhile { it.isDigit() || it == '-' || it == '+' || it == '.' || it == 'e' || it == 'E' }
            return num.toDoubleOrNull()
        }

        fun extractJsonBool(json: String, key: String): Boolean? {
            val needle = "\"$key\""
            val idx = json.indexOf(needle)
            if (idx < 0) return null
            val colon = json.indexOf(':', idx + needle.length)
            if (colon < 0) return null
            val rest = json.substring(colon + 1).trimStart()
            return when {
                rest.startsWith("true") -> true
                rest.startsWith("false") -> false
                else -> null
            }
        }

        /** Extract the top-level object texts of a JSON array under [key] (naive brace matching). */
        fun extractJsonObjects(json: String, key: String): List<String> {
            val needle = "\"$key\""
            val idx = json.indexOf(needle)
            if (idx < 0) return emptyList()
            val arrStart = json.indexOf('[', idx)
            if (arrStart < 0) return emptyList()
            val out = mutableListOf<String>()
            var depth = 0; var start = -1; var inStr = false; var esc = false
            var i = arrStart + 1
            while (i < json.length) {
                val c = json[i]
                if (inStr) {
                    if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false
                } else {
                    when (c) {
                        '"' -> inStr = true
                        '{' -> { if (depth == 0) start = i; depth++ }
                        '}' -> { depth--; if (depth == 0 && start >= 0) { out.add(json.substring(start, i + 1)); start = -1 } }
                        ']' -> if (depth == 0) break
                    }
                }
                i++
            }
            return out
        }

        fun jsonEscapeValue(s: String): String = s
            .replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")

        /**
         * Decode a GET /groups/:id/share-recipients reply, keeping the
         * existing device precedence ("recipients" rows first, "devices"
         * as fallback). A missing or absent "box_reader_pubkeys" field
         * decodes as an empty list.
         */
        fun parseShareRecipients(json: String): ShareRecipientSet {
            val devices = mutableListOf<Pair<String, String>>()
            val vouchers = mutableMapOf<Pair<String, String>, PhoneVoucher>()
            fun read(key: String) {
                for (obj in extractJsonObjects(json, key)) {
                    val m = extractJsonString(obj, "member_pubkey")
                    val d = extractJsonString(obj, "device_pubkey")
                    if (m == null || d == null) continue
                    devices.add(m to d)
                    PhoneVoucher.parse(obj, "voucher")?.let { vouchers[m to d] = it }
                }
            }
            read("recipients")
            if (devices.isEmpty()) read("devices")
            return ShareRecipientSet(devices, extractJsonStringArray(json, "box_reader_pubkeys"), vouchers)
        }

        /** Row of a GET /watch/tv reply (box `handle_watch_tv`): hex ids; the off shape is empty ids with status "off". */
        fun parseTvStateRow(json: String): TvStateRow = TvStateRow(
            itemIdHex = extractJsonString(json, "item_id") ?: "",
            status = extractJsonString(json, "status") ?: "off",
            positionSeconds = extractJsonLong(json, "position_seconds") ?: 0,
            stampedAt = extractJsonLong(json, "stamped_at") ?: 0,
            remoteMemberHex = extractJsonString(json, "remote_member_pubkey") ?: "",
            remoteDeviceHex = extractJsonString(json, "remote_device_pubkey") ?: "",
            sessionIdHex = extractJsonString(json, "session_id") ?: "",
            updatedAt = extractJsonLong(json, "updated_at") ?: 0,
            actorMemberHex = extractJsonString(json, "actor_member_pubkey") ?: "",
            actorDeviceHex = extractJsonString(json, "actor_device_pubkey") ?: "",
            playbackRate = TvMath.playbackRateEffective(extractJsonDouble(json, "playback_rate") ?: 0.0),
            can = Capabilities.parse(json),
        )

        /** Rows of a GET /watch/couch reply (box `handle_watch_couch`): seated members of the current session. */
        fun parseCouchSeats(json: String): List<CouchSeatRow> =
            extractJsonObjects(json, "seats").mapNotNull { obj ->
                val pk = extractJsonString(obj, "member_pubkey") ?: return@mapNotNull null
                CouchSeatRow(pk, extractJsonLong(obj, "updated_at") ?: 0)
            }

        /** Rows of a GET /watch/chat reply (box `handle_watch_chat`): lines for one session, ordered. */
        fun parseCouchChat(json: String): List<CouchChatRow> =
            extractJsonObjects(json, "lines").mapNotNull { obj ->
                val id = extractJsonString(obj, "message_id") ?: return@mapNotNull null
                CouchChatRow(
                    messageIdHex = id,
                    memberHex = extractJsonString(obj, "member_pubkey") ?: "",
                    kind = extractJsonString(obj, "kind") ?: "text",
                    text = extractJsonString(obj, "text") ?: "",
                    createdAt = extractJsonLong(obj, "created_at") ?: 0,
                )
            }

        /** Rows of a GET /chores reply, decoded with the box's exact field names. Rows with no chore id are skipped. */
        fun parseChores(json: String): List<NodeChore> =
            extractJsonObjects(json, "chores").mapNotNull { obj ->
                val choreId = extractJsonString(obj, "chore_id") ?: return@mapNotNull null
                NodeChore(
                    choreId = choreId,
                    title = extractJsonString(obj, "title") ?: "",
                    kidPubkey = extractJsonString(obj, "kid_pubkey") ?: "",
                    repeatValue = extractJsonString(obj, "repeat") ?: "none",
                    state = extractJsonString(obj, "state") ?: "open",
                    createdAt = extractJsonLong(obj, "created_at") ?: 0L,
                    creatorPubkey = extractJsonString(obj, "creator_pubkey") ?: "",
                    can = Capabilities.parse(obj),
                )
            }

        /**
         * Rows of a GET /announcements reply, decoded with the box's
         * exact field names. The box sends no `announcement_id`;
         * text, member and created_at are required, a missing
         * device_pubkey reads as "".
         */
        fun parseAnnouncements(json: String): List<NodeAnnouncement> =
            extractJsonObjects(json, "announcements").mapNotNull { obj ->
                val text = extractJsonString(obj, "text") ?: return@mapNotNull null
                val member = extractJsonString(obj, "member_pubkey") ?: return@mapNotNull null
                val createdAt = extractJsonLong(obj, "created_at") ?: return@mapNotNull null
                NodeAnnouncement(
                    text = text,
                    memberPubkey = member,
                    devicePubkey = extractJsonString(obj, "device_pubkey") ?: "",
                    createdAt = createdAt,
                    announcementId = extractJsonString(obj, "announcement_id") ?: "",
                    showUntil = extractJsonLong(obj, "show_until") ?: 0L,
                )
            }

        /** Rows of a GET /family/roles reply (`members`), decoded with the box's exact field names. */
        fun parseFamilyRoles(json: String): List<NodeFamilyRole> = FamilyAdmin.parseFamilyRoles(json)

        /** Rows of a GET /events/rsvps reply, decoded with the box's exact field names. Rows with no member are skipped. */
        fun parseEventRsvps(json: String): List<NodeEventRsvp> =
            extractJsonObjects(json, "rsvps").mapNotNull { obj ->
                val member = extractJsonString(obj, "member_pubkey") ?: return@mapNotNull null
                NodeEventRsvp(
                    eventHex = extractJsonString(obj, "event") ?: "",
                    status = extractJsonString(obj, "status") ?: "",
                    memberHex = member,
                    deviceHex = extractJsonString(obj, "device_pubkey") ?: "",
                    updatedAt = extractJsonLong(obj, "updated_at") ?: 0L,
                )
            }

        /** POST /groups/:id/members body: exactly {"member_pubkey": "<hex>"}. */
        fun addGroupMemberBody(memberHex: String): String =
            "{\"member_pubkey\":\"${jsonEscapeValue(memberHex.trim().lowercase())}\"}"

        /** One group object (GET /groups row or a member add/remove reply, which adds "status"). */
        fun parseGroup(json: String): NodeGroup? {
            val id = extractJsonString(json, "group_id") ?: extractJsonString(json, "id") ?: return null
            return NodeGroup(
                groupIdHex = id,
                name = extractJsonString(json, "name") ?: "Group",
                creatorHex = extractJsonString(json, "creator") ?: "",
                membersHex = extractJsonStringArray(json, "members"),
                isBulletin = extractJsonBool(json, "bulletin") == true,
            )
        }

        /** Rows of a GET /lobby/presence reply (`members`, with `occupants` as a legacy alias). */
        fun parseLobbyPresence(json: String): List<NodeLobbyOccupant> {
            val rows = extractJsonObjects(json, "members").ifEmpty { extractJsonObjects(json, "occupants") }
            return rows.mapNotNull { obj ->
                val member = extractJsonString(obj, "member_pubkey") ?: return@mapNotNull null
                val device = extractJsonString(obj, "device_pubkey") ?: return@mapNotNull null
                NodeLobbyOccupant(
                    memberPubkey = member, devicePubkey = device,
                    action = extractJsonString(obj, "action") ?: "",
                    ts = extractJsonLong(obj, "ts") ?: extractJsonLong(obj, "last_seen") ?: 0L,
                )
            }
        }

        /** Rows of a GET /lobby/signals reply; `created_at` falls back to `ts`. */
        fun parseLobbySignals(json: String): List<NodeLobbySignal> =
            extractJsonObjects(json, "signals").mapNotNull { obj ->
                val fromDevice = extractJsonString(obj, "from_device_pubkey") ?: return@mapNotNull null
                val kind = extractJsonString(obj, "kind") ?: return@mapNotNull null
                NodeLobbySignal(
                    room = extractJsonString(obj, "room") ?: "",
                    fromDevicePubkey = fromDevice,
                    fromMemberPubkey = extractJsonString(obj, "from_member_pubkey") ?: "",
                    toDevicePubkey = extractJsonString(obj, "to") ?: "",
                    kind = kind,
                    data = extractJsonString(obj, "data") ?: "",
                    ts = extractJsonLong(obj, "created_at") ?: extractJsonLong(obj, "ts") ?: 0L,
                )
            }

        /**
         * POST /enroll/begin body, field-for-field with iOS `Client.enrollBegin`:
         * invite_id only when scanned; the box's fledgling marker
         * (`is_fledgling` + sponsor) only from a role — fledgling requires
         * a sponsor, any other named role sends `is_fledgling:false`, and
         * no role sends neither. No `invite_code`: iOS never sends it and
         * the box ignores it.
         */
        fun enrollBeginBody(
            memberHex: String, deviceHex: String, displayName: String, certHex: String,
            inviteId: String? = null,
            role: String? = null,
            fledglingSponsorMemberPubkey: String? = null,
        ): String = buildString {
            append("{")
            append("\"member_pubkey\":\"$memberHex\",")
            append("\"device_pubkey\":\"$deviceHex\",")
            append("\"display_name\":\"${jsonEscapeValue(displayName)}\",")
            append("\"device_cert\":\"$certHex\"")
            if (!inviteId.isNullOrBlank()) append(",\"invite_id\":\"${jsonEscapeValue(inviteId.trim())}\"")
            val normalizedRole = role?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            if (normalizedRole == EnrollApproval.ROLE_FLEDGLING) {
                EnrollApproval.validate(normalizedRole, EnrollApproval.KIND_RESIDENT, fledglingSponsorMemberPubkey)
                append(",\"is_fledgling\":true")
                append(",\"fledgling_sponsor_member_pubkey\":\"${jsonEscapeValue(fledglingSponsorMemberPubkey!!.trim().lowercase())}\"")
            } else if (normalizedRole != null) {
                append(",\"is_fledgling\":false")
            }
            append("}")
        }

        /** One /enroll/pending entry (single lookup or one row of the list). */
        fun parsePendingInfo(json: String): PendingInfo = PendingInfo(
            status = extractJsonString(json, "status") ?: "unknown",
            displayName = extractJsonString(json, "display_name"),
            deviceLabel = extractJsonString(json, "device_label"),
            memberHex = extractJsonString(json, "member_pubkey"),
            deviceHex = extractJsonString(json, "device_pubkey"),
            certHashHex = extractJsonString(json, "cert_hash"),
            tlsCertSha256 = extractJsonString(json, "tls_cert_sha256"),
            expiresAt = extractJsonLong(json, "expires_at"),
            code = extractJsonString(json, "code"),
            inviteId = extractJsonString(json, "invite_id"),
            codeHash = extractJsonString(json, "code_hash")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() },
            isFledgling = extractJsonBool(json, "is_fledgling") ?: false,
            fledglingSponsorMemberPubkey = extractJsonString(json, "fledgling_sponsor_member_pubkey"),
        )

        /** All entries of a /enroll/pending list response ("pending", falling back to "entries"). */
        fun parsePendingList(json: String): List<PendingInfo> {
            val objects = extractJsonObjects(json, "pending").ifEmpty { extractJsonObjects(json, "entries") }
            return objects.map { parsePendingInfo(it) }
        }

        /** True when a pending is identified by [codeHash] alone (no raw [code]). */
        fun isHashIdentified(code: String?, codeHash: String?): Boolean =
            code.isNullOrBlank() && !codeHash.isNullOrBlank()

        /** POST /enroll/presence-challenge body: code_hash for hash-identified pendings, code otherwise. */
        fun presenceChallengeBody(code: String?, codeHash: String?): String =
            if (isHashIdentified(code, codeHash)) {
                "{\"code_hash\":\"${jsonEscapeValue(codeHash!!.trim().lowercase())}\"}"
            } else {
                "{\"code\":\"${jsonEscapeValue(code ?: "")}\"}"
            }

        /**
         * POST /enroll/approve body: code_hash for hash-identified pendings,
         * code otherwise. Version 1 (the default, legacy callers only)
         * sends no version/role/kind/sponsor fields, exactly as before.
         * Version 2 adds `approval_version` + `role` (+ sponsor for a
         * fledgling), as iOS sends it; version 3 also adds
         * `membership_kind`, the box's `approve_v3_as_parent` shape.
         * A helper kind requires version 3 and never rides a fledgling.
         */
        fun enrollApproveBody(
            code: String?, codeHash: String?,
            timestamp: Long, signatureHex: String,
            approverMemberHex: String, approverDeviceHex: String,
            presenceNonceHex: String, presenceSignatureHex: String,
            approvalVersion: Int = 1,
            role: String? = null,
            membershipKind: String? = null,
            fledglingSponsorMemberPubkey: String? = null,
        ): String = buildString {
            require(approvalVersion in 1..3) { "invalid approval_version" }
            val normalizedRole = EnrollApproval.normalizeRole(role)
            val normalizedKind = EnrollApproval.normalizeKind(membershipKind)
            if (approvalVersion >= 2) {
                EnrollApproval.validate(normalizedRole, normalizedKind, fledglingSponsorMemberPubkey)
            }
            require(normalizedKind != EnrollApproval.KIND_HELPER || approvalVersion == 3) {
                "Helper enrollment requires approval_version 3"
            }
            append("{")
            if (isHashIdentified(code, codeHash)) {
                append("\"code_hash\":\"${jsonEscapeValue(codeHash!!.trim().lowercase())}\",")
            } else {
                append("\"code\":\"${jsonEscapeValue(code ?: "")}\",")
            }
            append("\"timestamp\":$timestamp,")
            append("\"signature\":\"$signatureHex\",")
            append("\"approver_member_pubkey\":\"$approverMemberHex\",")
            append("\"approver_device_pubkey\":\"$approverDeviceHex\",")
            append("\"presence_nonce\":\"$presenceNonceHex\",")
            append("\"presence_signature\":\"$presenceSignatureHex\"")
            if (approvalVersion >= 2) {
                append(",\"approval_version\":$approvalVersion")
                append(",\"role\":\"${jsonEscapeValue(normalizedRole)}\"")
                if (normalizedRole == EnrollApproval.ROLE_FLEDGLING) {
                    append(",\"fledgling_sponsor_member_pubkey\":\"${jsonEscapeValue(fledglingSponsorMemberPubkey!!.trim().lowercase())}\"")
                }
            }
            if (approvalVersion == 3) {
                append(",\"membership_kind\":\"${jsonEscapeValue(normalizedKind)}\"")
            }
            append("}")
        }

        /** POST /push/register body: FCM token, environment, and this device's pubkey (K24, iOS PushWake.registerBody shape). Empty device hex omits the key. */
        fun pushRegisterBody(token: String, devicePubkeyHex: String, environment: String): String = buildString {
            append("{\"platform\":\"fcm\",\"token\":\"${jsonEscapeValue(token)}\"")
            append(",\"environment\":\"${jsonEscapeValue(environment)}\"")
            if (devicePubkeyHex.isNotEmpty()) {
                append(",\"device_pubkey\":\"${jsonEscapeValue(devicePubkeyHex)}\"")
            }
            append("}")
        }

        /** POST /push/unregister body: drop this device's FCM registration (K24, iOS PushWake.unregisterBody shape). Empty device hex omits the key. */
        fun pushUnregisterBody(devicePubkeyHex: String): String = buildString {
            append("{\"platform\":\"fcm\"")
            if (devicePubkeyHex.isNotEmpty()) {
                append(",\"device_pubkey\":\"${jsonEscapeValue(devicePubkeyHex)}\"")
            }
            append("}")
        }

        /** POST /push/notices body: [after] is the `latest` of this phone's previous answer, null the first time. */
        fun pushNoticesBody(after: Long?): String = if (after == null) "{}" else "{\"after\":$after}"

        /** Parse POST /push/notices. An answer without its number is not one: null. */
        fun parsePushNotices(json: String): PushNotices? {
            val latest = extractJsonLong(json, "latest") ?: return null
            val notices = extractJsonObjects(json, "notices").mapNotNull { obj ->
                PushNotice(
                    id = extractJsonLong(obj, "id") ?: return@mapNotNull null,
                    title = extractJsonString(obj, "title") ?: return@mapNotNull null,
                    text = extractJsonString(obj, "text") ?: return@mapNotNull null,
                )
            }
            return PushNotices(notices, latest)
        }

        /** Generic string array under [key] (values may contain ':' '/' etc, unlike hex arrays). */
        fun extractJsonStringArrayGeneric(json: String, key: String): List<String> {
            val needle = "\"$key\""
            val idx = json.indexOf(needle)
            if (idx < 0) return emptyList()
            val arrStart = json.indexOf('[', idx)
            if (arrStart < 0) return emptyList()
            val out = mutableListOf<String>()
            var i = arrStart + 1
            while (i < json.length) {
                val c = json[i]
                if (c == ']') break
                if (c == '"') {
                    val sb = StringBuilder(); i++
                    while (i < json.length) {
                        val ch = json[i]
                        if (ch == '\\' && i + 1 < json.length) {
                            when (json[i + 1]) {
                                'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t')
                                else -> sb.append(json[i + 1])
                            }
                            i += 2; continue
                        }
                        if (ch == '"') { i++; break }
                        sb.append(ch); i++
                    }
                    out.add(sb.toString())
                    continue
                }
                i++
            }
            return out
        }

        /** Parse GET /calls/turn-credentials: ice_servers, optional stun_url, fetched_at. */
        fun parseTurnCredentials(json: String): TurnCredentials {
            val servers = extractJsonObjects(json, "ice_servers").mapNotNull { obj ->
                val urls = extractJsonStringArrayGeneric(obj, "urls")
                if (urls.isEmpty()) return@mapNotNull null
                TurnIceServer(
                    urls = urls,
                    username = extractJsonString(obj, "username") ?: "",
                    credential = extractJsonString(obj, "credential") ?: "",
                )
            }
            return TurnCredentials(
                servers,
                extractJsonLong(json, "fetched_at") ?: 0L,
                extractJsonString(json, "stun_url"),
            )
        }

        fun extractJsonStringArray(json: String, key: String): List<String> {
            val needle = "\"$key\""
            val idx = json.indexOf(needle)
            if (idx < 0) return emptyList()
            val arrStart = json.indexOf('[', idx)
            val arrEnd = json.indexOf(']', arrStart)
            if (arrStart < 0 || arrEnd < 0) return emptyList()
            val inner = json.substring(arrStart + 1, arrEnd)
            return Regex("\"([0-9a-fA-F]*)\"").findAll(inner).map { it.groupValues[1] }.toList()
        }
    }

    // ---- Setup / enrollment ----

    /** GET /node/info — unauthenticated box discovery (TLS pin when HTTPS). */
    fun nodeInfo(): NodeInfo {
        val (code, bytes) = openConnection("GET", "/node/info", "", null, null, null)
        if (!(code == 200)) throw httpFailure("node info", bytes, code)
        val text = String(bytes, Charsets.UTF_8)
        tlsPinFromResponse(text)
        return NodeInfo(
            tlsCertSha256 = extractJsonString(text, "tls_cert_sha256"),
            status = extractJsonString(text, "status"),
            service = extractJsonString(text, "service"),
            nodePubkey = extractJsonString(text, "node_pubkey"),
        )
    }

    /** GET /setup/status: whether nobody has founded this box, and whether it asks its founder for the code it shows. */
    fun setupStatus(): SetupStatus {
        val (code, bytes) = openConnection("GET", "/setup/status", "", null, null, null)
        if (!(code == 200)) throw httpFailure("setup/status", bytes, code)
        val text = String(bytes, Charsets.UTF_8)
        return SetupStatus(
            extractJsonBool(text, "fresh") ?: false, (extractJsonLong(text, "member_count") ?: 0).toInt(),
            extractJsonBool(text, "needs_setup_code") ?: false,
        )
    }

    /**
     * POST /setup/founder. Generates a recovery key locally; only its pubkey
     * is sent. The family is founded with its id, made and signed here.
     * [setupCode] is the code a new box shows, for one that asks for it.
     */
    fun setupFounder(identity: Identity, recoveryPubkey: ByteArray, setupCode: String? = null): String {
        val now = System.currentTimeMillis() / 1000
        val cert = identity.deviceCertificate(now)
        val body = buildString {
            append("{")
            append("\"display_name\":\"${jsonEscape(identity.displayName)}\",")
            append("\"device_label\":\"${jsonEscape(identity.deviceLabel)}\",")
            append("\"member_pubkey\":\"${identity.memberHex()}\",")
            append("\"device_pubkey\":\"${identity.deviceHex()}\",")
            append("\"device_cert\":\"${Hex.encode(cert.serialize())}\",")
            for ((field, value) in NeighborhoodFounding.foundingFamilyIdFields(identity, now)) {
                append("\"$field\":${if (value is String) "\"$value\"" else value},")
            }
            if (!setupCode.isNullOrBlank()) append("\"setup_code\":\"${jsonEscape(setupCode.trim())}\",")
            append("\"recovery_pubkey\":\"${Hex.encode(recoveryPubkey)}\"")
            append("}")
        }
        val (code, bytes) = openConnection(
            "POST", "/setup/founder", "", null,
            body.toByteArray(Charsets.UTF_8), "application/json",
        )
        if (!(code == 200)) throw httpFailure("founder setup", bytes, code)
        return String(bytes, Charsets.UTF_8)
    }

    fun enrollBegin(
        identity: Identity, inviteId: String? = null,
        role: String? = null, fledglingSponsorMemberPubkey: String? = null,
    ): BeginResult {
        val cert = identity.deviceCertificate(System.currentTimeMillis() / 1000)
        val body = enrollBeginBody(
            identity.memberHex(), identity.deviceHex(), identity.displayName,
            Hex.encode(cert.serialize()), inviteId, role, fledglingSponsorMemberPubkey,
        )
        val (code, bytes) = openConnection(
            "POST", "/enroll/begin", "", null,
            body.toByteArray(Charsets.UTF_8), "application/json",
        )
        if (!(code == 200)) throw httpFailure("enroll begin", bytes, code)
        val text = String(bytes, Charsets.UTF_8)
        val pairingCode = extractJsonString(text, "code")
            ?: throw IllegalStateException("The family box sent an incomplete reply. Try again.")
        val tlsPin = tlsPinFromResponse(text)
        return BeginResult(
            pairingCode,
            extractJsonLong(text, "expires_at") ?: 0L,
            extractJsonString(text, "status") ?: "pending",
            Hex.encode(cert.serialize()),
            tlsPin,
        )
    }

    fun enrollStatus(code: String): EnrollStatusResult {
        val q = "code=${URLEncoder.encode(code, "UTF-8")}"
        val (http, bytes) = openConnection("GET", "/enroll/status", q, null, null, null)
        if (!(http == 200)) throw httpFailure("enroll status", bytes, http)
        val text = String(bytes, Charsets.UTF_8)
        return EnrollStatusResult(
            status = extractJsonString(text, "status") ?: "unknown",
            memberHex = extractJsonString(text, "member_pubkey"),
            deviceHex = extractJsonString(text, "device_pubkey"),
            expiresAt = extractJsonLong(text, "expires_at"),
            parentsReadChats = extractJsonBool(text, "parents_read_chats") ?: false,
        )
    }

    fun enrollPending(approver: Identity, code: String): PendingInfo {
        val q = "code=${URLEncoder.encode(code, "UTF-8")}"
        val (http, bytes) = openConnection("GET", "/enroll/pending", q, approver, null, null)
        if (!(http == 200)) throw httpFailure("enroll pending", bytes, http)
        return parsePendingInfo(String(bytes, Charsets.UTF_8))
    }

    /** GET /enroll/pending with no code: every pending enrollment, invite_id included when present. */
    fun enrollPendingList(approver: Identity): Listed<PendingInfo> {
        val (http, bytes) = openConnection("GET", "/enroll/pending", "", approver, null, null)
        if (!(http == 200)) throw httpFailure("enroll pending list", bytes, http)
        return String(bytes, Charsets.UTF_8).let { Listed(parsePendingList(it), Capabilities.parse(it)) }
    }

    fun presenceChallenge(approver: Identity, code: String): Pair<String, Long> =
        presenceChallenge(approver, code, null)

    /** Presence challenge for a pending identified by raw code or, when hash-identified, by code_hash. */
    fun presenceChallenge(approver: Identity, code: String?, codeHash: String?): Pair<String, Long> {
        val body = presenceChallengeBody(code, codeHash)
        val (http, bytes) = openConnection(
            "POST", "/enroll/presence-challenge", "", approver,
            body.toByteArray(Charsets.UTF_8), "application/json",
        )
        if (!(http == 200)) throw httpFailure("presence challenge", bytes, http)
        val text = String(bytes, Charsets.UTF_8)
        val nonce = extractJsonString(text, "nonce")
            ?: throw IllegalStateException("The family box sent an incomplete reply. Try again.")
        return nonce to (extractJsonLong(text, "expires_at") ?: 0L)
    }

    fun enrollApprove(
        approver: Identity,
        pairingCode: String,
        joinerMemberHex: String,
        joinerDeviceHex: String,
        certHashHex: String,
        presenceNonceHex: String,
        presenceSignatureHex: String,
    ): String = enrollApprove(
        approver, pairingCode, null,
        joinerMemberHex, joinerDeviceHex, certHashHex, presenceNonceHex, presenceSignatureHex,
    )

    /**
     * Approve a pending identified by raw code or, when hash-identified, by
     * code_hash. The signed role/kind decide the version: a helper kind
     * produces a v3 approval (never a v1/v2 the box rejects), anything
     * else a v2 approval binding role + sponsor, as iOS signs it.
     */
    fun enrollApprove(
        approver: Identity,
        pairingCode: String?,
        codeHash: String?,
        joinerMemberHex: String,
        joinerDeviceHex: String,
        certHashHex: String,
        presenceNonceHex: String,
        presenceSignatureHex: String,
        role: String? = null,
        membershipKind: String? = null,
        fledglingSponsorMemberPubkey: String? = null,
    ): String {
        val now = System.currentTimeMillis() / 1000
        val normalizedRole = EnrollApproval.normalizeRole(role)
        val normalizedKind = EnrollApproval.normalizeKind(membershipKind)
        EnrollApproval.validate(normalizedRole, normalizedKind, fledglingSponsorMemberPubkey)
        val approvalVersion = EnrollApproval.approvalVersionFor(normalizedRole, normalizedKind)
        val sponsorOrZero = EnrollApproval.sponsorOrZero(normalizedRole, fledglingSponsorMemberPubkey)
        val digest = if (approvalVersion == 3) {
            Digests.enrollApproveDigestV3(
                Hex.decode(joinerMemberHex), Hex.decode(joinerDeviceHex),
                Hex.decode(certHashHex), now,
                EnrollApproval.roleByte(normalizedRole), sponsorOrZero,
                EnrollApproval.kindByte(normalizedKind),
            )
        } else {
            Digests.enrollApproveDigestV2(
                Hex.decode(joinerMemberHex), Hex.decode(joinerDeviceHex),
                Hex.decode(certHashHex), now,
                EnrollApproval.roleByte(normalizedRole), sponsorOrZero,
            )
        }
        // Approval signature is by the approver DEVICE key.
        val signature = Crypto.ed25519Sign(digest, approver.deviceSecret)
        val body = enrollApproveBody(
            pairingCode, codeHash, now, Hex.encode(signature),
            approver.memberHex(), approver.deviceHex(), presenceNonceHex, presenceSignatureHex,
            approvalVersion, normalizedRole, normalizedKind, fledglingSponsorMemberPubkey,
        )
        val (http, bytes) = openConnection(
            "POST", "/enroll/approve", "", null,
            body.toByteArray(Charsets.UTF_8), "application/json",
        )
        if (!(http == 200)) throw httpFailure("enroll approve", bytes, http)
        return String(bytes, Charsets.UTF_8)
    }

    /**
     * Raw POST /enroll/approve returning (httpCode, body) without throwing.
     * Null presence fields are omitted, so tests can prove the node refuses
     * approvals with no proof or a wrong proof. Normal callers use [enrollApprove].
     */
    fun enrollApproveRaw(
        approver: Identity,
        pairingCode: String,
        joinerMemberHex: String,
        joinerDeviceHex: String,
        certHashHex: String,
        presenceNonceHex: String?,
        presenceSignatureHex: String?,
    ): Pair<Int, String> {
        val now = System.currentTimeMillis() / 1000
        val digest = Digests.enrollApproveDigest(
            Hex.decode(joinerMemberHex), Hex.decode(joinerDeviceHex), Hex.decode(certHashHex), now,
        )
        val signature = Crypto.ed25519Sign(digest, approver.deviceSecret)
        val body = buildString {
            append("{")
            append("\"code\":\"${jsonEscape(pairingCode)}\",")
            append("\"timestamp\":$now,")
            append("\"signature\":\"${Hex.encode(signature)}\",")
            append("\"approver_member_pubkey\":\"${approver.memberHex()}\",")
            append("\"approver_device_pubkey\":\"${approver.deviceHex()}\"")
            if (presenceNonceHex != null) append(",\"presence_nonce\":\"$presenceNonceHex\"")
            if (presenceSignatureHex != null) append(",\"presence_signature\":\"$presenceSignatureHex\"")
            append("}")
        }
        val (http, bytes) = openConnection(
            "POST", "/enroll/approve", "", null,
            body.toByteArray(Charsets.UTF_8), "application/json",
        )
        return http to String(bytes, Charsets.UTF_8)
    }

    /** The joiner device signs the presence transcript (TWPRESENCE). */
    fun presenceSign(joiner: Identity, nonceHex: String, pairingCode: String, parentDeviceHex: String): String {
        val digest = Presence.transcriptDigest(
            Hex.decode(nonceHex), Presence.enrollmentId(pairingCode), Hex.decode(parentDeviceHex),
        )
        return Hex.encode(Crypto.ed25519Sign(digest, joiner.deviceSecret))
    }

    // ---- Members / groups ----

    fun users(identity: Identity): List<NodeUser> {
        val (code, bytes) = openConnection("GET", "/users", "", identity, null, null)
        if (!(code == 200)) throw httpFailure("users", bytes, code)
        val text = String(bytes, Charsets.UTF_8)
        return extractJsonObjects(text, "users").mapNotNull { obj ->
            val pk = extractJsonString(obj, "pubkey") ?: return@mapNotNull null
            NodeUser(pk, extractJsonString(obj, "username") ?: pk.take(8))
        }
    }

    fun groups(identity: Identity): List<NodeGroup> {
        val (code, bytes) = openConnection("GET", "/groups", "", identity, null, null)
        if (!(code == 200)) throw httpFailure("groups", bytes, code)
        val text = String(bytes, Charsets.UTF_8)
        return extractJsonObjects(text, "groups").mapNotNull { parseGroup(it) }
    }

    fun createGroup(identity: Identity, name: String, memberHexes: List<String>): NodeGroup {
        val membersJson = memberHexes.joinToString(",") { "\"$it\"" }
        val body = "{\"name\":\"${jsonEscape(name)}\",\"members\":[$membersJson]}"
        val (code, bytes) = openConnection(
            "POST", "/groups", "", identity,
            body.toByteArray(Charsets.UTF_8), "application/json",
        )
        if (!(code == 200)) throw httpFailure("create group", bytes, code)
        val text = String(bytes, Charsets.UTF_8)
        return parseGroup(text)?.copy(creatorHex = extractJsonString(text, "creator") ?: identity.memberHex())
            ?: throw IllegalStateException("The family box sent an incomplete reply. Try again.")
    }

    /** POST /groups/:id/members (signed, JSON {"member_pubkey"}). 200 = group JSON + status added/already_member. */
    fun addGroupMember(identity: Identity, groupIdHex: String, memberHex: String): NodeGroup {
        val (code, bytes) = openConnection(
            "POST", "/groups/$groupIdHex/members", "", identity,
            addGroupMemberBody(memberHex).toByteArray(Charsets.UTF_8), "application/json",
        )
        if (!(code == 200)) throw httpFailure("add group member", bytes, code)
        return parseGroup(String(bytes, Charsets.UTF_8))
            ?: throw IllegalStateException("The family box sent an incomplete reply. Try again.")
    }

    /** DELETE /groups/:id/members/:pubkey (signed, no body). Removing yourself is leaving. 200 = group JSON + status removed. */
    fun removeGroupMember(identity: Identity, groupIdHex: String, memberHex: String): NodeGroup {
        val (code, bytes) = openConnection(
            "DELETE", "/groups/$groupIdHex/members/${memberHex.trim().lowercase()}", "", identity, null, null,
        )
        if (!(code == 200)) throw httpFailure("remove group member", bytes, code)
        return parseGroup(String(bytes, Charsets.UTF_8))
            ?: throw IllegalStateException("The family box sent an incomplete reply. Try again.")
    }

    /**
     * GET /groups/:id/share-recipients?sender_device=<hex> -> devices + box
     * reader pubkeys for share distribution, without any phone its member
     * never signed for ([GenuinePhones]).
     */
    fun groupShareRecipients(identity: Identity, groupIdHex: String): ShareRecipientSet {
        val q = "sender_device=${identity.deviceHex()}"
        val (code, bytes) = openConnection("GET", "/groups/$groupIdHex/share-recipients", q, identity, null, null)
        if (!(code == 200)) throw httpFailure("share-recipients", bytes, code)
        return GenuinePhones.sort(parseShareRecipients(String(bytes, Charsets.UTF_8)), vouching, System.currentTimeMillis() / 1000)
    }

    // ---- Content path ----

    fun submitContent(identity: Identity, envelope: Envelope): String {
        val (code, bytes) = openConnection(
            "POST", "/content/submit", "", identity,
            envelope.serialize(), "application/x-protobuf",
        )
        if (!(code == 202 || code == 200)) throw httpFailure("content submit", bytes, code)
        return String(bytes, Charsets.UTF_8)
    }

    /** GET /health (unsigned). Returns the raw body text, as iOS `Client.health`. */
    fun health(): String {
        val (code, bytes) = openConnection("GET", "/health", "", null, null, null)
        if (!(code == 200)) throw httpFailure("health", bytes, code)
        return String(bytes, Charsets.UTF_8)
    }

    /** POST /auth/login (signed, JSON {}): sanity call verifying the signed request, as iOS `Client.login`. */
    fun login(identity: Identity): String {
        val (code, bytes) = openConnection(
            "POST", "/auth/login", "", identity,
            "{}".toByteArray(Charsets.UTF_8), "application/json",
        )
        if (!(code == 200)) throw httpFailure("login", bytes, code)
        return String(bytes, Charsets.UTF_8)
    }

    /** POST /events (signed, protobuf event-envelope body): the direct type-162 create route, as iOS `Client.submitEvent`. */
    fun submitEvent(identity: Identity, envelope: Envelope): String {
        val (code, bytes) = openConnection(
            "POST", "/events", "", identity,
            envelope.serialize(), "application/x-protobuf",
        )
        if (!(code == 202 || code == 200)) throw httpFailure("event create", bytes, code)
        return String(bytes, Charsets.UTF_8)
    }

    /** GET /lobby/presence?room= (signed): occupants of the voice-lobby room. */
    fun getLobbyPresence(identity: Identity, room: String = Lobby.ROOM_NAME): List<NodeLobbyOccupant> {
        val q = "room=${URLEncoder.encode(room, "UTF-8")}"
        val (code, bytes) = openConnection("GET", "/lobby/presence", q, identity, null, null)
        if (code != 200) throw httpFailure("lobby presence", bytes, code)
        return parseLobbyPresence(String(bytes, Charsets.UTF_8))
    }

    /** GET /lobby/signals (signed): pending mesh signals addressed to this device, oldest first. */
    fun getLobbySignals(identity: Identity): List<NodeLobbySignal> {
        val (code, bytes) = openConnection("GET", "/lobby/signals", "", identity, null, null)
        if (code != 200) throw httpFailure("lobby signals", bytes, code)
        return parseLobbySignals(String(bytes, Charsets.UTF_8))
    }

    /** Raw POST /content/submit returning (httpCode, body) without throwing (stale/conflict checks). */
    fun submitContentRaw(identity: Identity, envelope: Envelope): Pair<Int, String> {
        val (code, bytes) = openConnection(
            "POST", "/content/submit", "", identity,
            envelope.serialize(), "application/x-protobuf",
        )
        return code to String(bytes, Charsets.UTF_8)
    }

    // ---- Locations (K4) ----

    data class LocationRow(
        val memberHex: String, val latitude: Double, val longitude: Double,
        val accuracy: Double, val updatedAt: Long,
    )

    /** GET /locations: only members currently sharing; absent means not sharing. */
    fun locations(identity: Identity): List<LocationRow> {
        val (code, bytes) = openConnection("GET", "/locations", "", identity, null, null)
        if (!(code == 200)) throw httpFailure("locations", bytes, code)
        val text = String(bytes, Charsets.UTF_8)
        return extractJsonObjects(text, "locations").mapNotNull { obj ->
            val pk = extractJsonString(obj, "member_pubkey") ?: return@mapNotNull null
            LocationRow(
                pk,
                extractJsonDouble(obj, "latitude") ?: return@mapNotNull null,
                extractJsonDouble(obj, "longitude") ?: return@mapNotNull null,
                extractJsonDouble(obj, "accuracy") ?: 0.0,
                extractJsonLong(obj, "updated_at") ?: 0L,
            )
        }
    }

    // ---- Watch (K5): library items, own progress, stream tokens, blobs ----

    /** GET /watch/items: whole library, ordered by created_at then item_id. */
    fun watchItems(identity: Identity): List<WatchItem> {
        val (code, bytes) = openConnection("GET", "/watch/items", "", identity, null, null)
        if (!(code == 200)) throw httpFailure("watch items", bytes, code)
        val text = String(bytes, Charsets.UTF_8)
        return extractJsonObjects(text, "items").mapNotNull { obj ->
            val id = extractJsonString(obj, "item_id") ?: return@mapNotNull null
            WatchItem(
                itemIdHex = id,
                title = extractJsonString(obj, "title") ?: "",
                kind = extractJsonString(obj, "kind") ?: "movie",
                showTitle = extractJsonString(obj, "show_title") ?: "",
                season = (extractJsonLong(obj, "season") ?: 0).toInt(),
                episode = (extractJsonLong(obj, "episode") ?: 0).toInt(),
                runtimeSeconds = extractJsonLong(obj, "runtime_seconds") ?: 0,
                mediaBlobHex = extractJsonString(obj, "media_blob_id") ?: "",
                posterBlobHex = extractJsonString(obj, "poster_blob_id") ?: "",
                format = extractJsonString(obj, "format") ?: "",
                addedByMemberHex = extractJsonString(obj, "added_by_member_pubkey") ?: "",
                createdAt = extractJsonLong(obj, "created_at") ?: 0,
                updatedAt = extractJsonLong(obj, "updated_at") ?: 0,
                addedByDeviceHex = extractJsonString(obj, "added_by_device_pubkey") ?: "",
                can = Capabilities.parse(obj),
            )
        }
    }

    /** GET /watch/progress: ONLY the caller's own progress rows. */
    fun watchProgress(identity: Identity): List<WatchProgressRow> {
        val (code, bytes) = openConnection("GET", "/watch/progress", "", identity, null, null)
        if (!(code == 200)) throw httpFailure("watch progress", bytes, code)
        val text = String(bytes, Charsets.UTF_8)
        return extractJsonObjects(text, "progress").mapNotNull { obj ->
            val id = extractJsonString(obj, "item_id") ?: return@mapNotNull null
            WatchProgressRow(
                itemIdHex = id,
                memberHex = extractJsonString(obj, "member_pubkey") ?: "",
                positionSeconds = extractJsonLong(obj, "position_seconds") ?: 0,
                watched = extractJsonBool(obj, "watched") ?: false,
                updatedAt = extractJsonLong(obj, "updated_at") ?: 0,
            )
        }
    }

    /** POST /content/submit — the watch-item envelope path (content type 166, TWWATCH). The box holds the item only after its media blob is announced and uploaded. */
    fun submitWatchItem(identity: Identity, envelope: Envelope): String =
        submitContent(identity, envelope)

    /** POST /content/submit — the watch-progress envelope path (content type 167, TWPROG). */
    fun submitWatchProgress(identity: Identity, envelope: Envelope): String =
        submitContent(identity, envelope)

    /**
     * DELETE /watch/items/:id with the signed tombstone envelope in the
     * body (box handle_watch_item_delete: parent-only, tombstone signed
     * by the item adder, id is the item id or a media/poster blob id in
     * hex). 200 returns {"deleted":true,"item_id":...}; any refusal
     * throws, never swallowed.
     */
    fun deleteWatchItem(identity: Identity, itemIdHex: String, envelope: Envelope): String {
        val (code, bytes) = openConnection(
            "DELETE", "/watch/items/${itemIdHex.trim().lowercase()}", "", identity,
            envelope.serialize(), "application/x-protobuf",
        )
        if (!(code == 202 || code == 200)) throw httpFailure("watch item delete", bytes, code)
        return String(bytes, Charsets.UTF_8)
    }

    /** POST /watch/stream-token: (token, expires_at); the token works for this one blob only. */
    fun streamToken(identity: Identity, blobIdHex: String): Pair<String, Long> {
        val body = "{\"blob_id\":\"$blobIdHex\"}"
        val (code, bytes) = openConnection("POST", "/watch/stream-token", "", identity, body.toByteArray(Charsets.UTF_8), "application/json")
        if (!(code == 200)) throw httpFailure("stream token", bytes, code)
        val text = String(bytes, Charsets.UTF_8)
        val token = extractJsonString(text, "stream_token")
            ?: throw IllegalStateException("The family box sent an incomplete reply. Try again.")
        return token to (extractJsonLong(text, "expires_at") ?: 0L)
    }

    /** Playback URL for a player: the stream token rides in the query, the player plays it as-is. */
    fun blobStreamUrl(blobIdHex: String, streamToken: String): String =
        routes.place(baseUrl, tlsCertSha256).base.trimEnd('/') + "/blobs/$blobIdHex?stream_token=$streamToken"

    /**
     * Where the box says it is, asked at this client's own address and
     * believed only with its signature. Null from a box too old to say.
     */
    fun boxPlaces(): BoxPlaces? = boxPlacesAt(BoxPlace(BoxBase.box(baseUrl), tlsCertSha256))

    /**
     * POST /box/address (founder only): moves the family to [typed]. The box
     * must already answer there, so that a slip of the finger sends nobody
     * to a place without it. This phone moves at once, the others when
     * they next hear from the box.
     */
    fun changeBoxAddress(identity: Identity, typed: String): BoxPlaces {
        val address = typed.trim().trimEnd('/').let { if ("://" in it) it else "https://$it" }
        if (!BoxBase.isUsable(address) || LocalNames.isLocal(URL(address).host)) throw BoxAddressException(BoxAddressException.NOT_AN_ADDRESS)
        val box = routes.placesOf(baseUrl) ?: boxPlaces() ?: throw BoxAddressException(BoxAddressException.OLD_BOX)
        val there = try { boxPlacesAt(BoxPlace(address, box.tlsCertSha256)) } catch (e: Exception) { null }
        if (there?.boxKeyHex != box.boxKeyHex) throw BoxAddressException(BoxAddressException.NOT_THERE)
        val body = """{"address":"${jsonEscape(address)}"}"""
        val (code, bytes) = openConnection("POST", BoxPlaces.PATH, "", identity, body.toByteArray(Charsets.UTF_8), "application/json")
        if (code != 200) throw httpFailure("family address", bytes, code)
        val said = BoxPlaces.verified(String(bytes, Charsets.UTF_8))
            ?: throw IllegalStateException("The family box sent an incomplete reply. Try again.")
        routes.heard(baseUrl, said)
        return said
    }

    /** PUT /blobs/:id with honest upload progress (bytes sent / total). */
    fun putBlob(identity: Identity, blobIdHex: String, bytes: ByteArray, onProgress: ((Long, Long) -> Unit)? = null) {
        val path = "/blobs/$blobIdHex"
        val reply = routes.carry(baseUrl, tlsCertSha256, rereads = false) { place ->
            exchange(place, "PUT", path, readTimeoutMs = 120_000) { conn ->
                conn.doOutput = true
                sign(conn, identity, "PUT", path, "", bytes)
                conn.setRequestProperty("Content-Type", "application/octet-stream")
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { out ->
                    var sent = 0L
                    var off = 0
                    while (off < bytes.size) {
                        val n = minOf(64 * 1024, bytes.size - off)
                        out.write(bytes, off, n)
                        off += n; sent += n
                        onProgress?.invoke(sent, bytes.size.toLong())
                    }
                    if (bytes.isEmpty()) onProgress?.invoke(0L, 0L)
                }
            }
        }
        if (reply.code !in 200..299) throw httpFailure("blob upload", reply.bytes, reply.code)
    }

    /** GET /blobs/:id (signed): the raw bytes, e.g. a poster image. */
    fun getBlob(identity: Identity, blobIdHex: String): ByteArray {
        val (code, bytes) = openConnection("GET", "/blobs/$blobIdHex", "", identity, null, null)
        if (!(code == 200)) throw httpFailure("blob download", bytes, code)
        return bytes
    }

    /**
     * Status-aware GET /blobs/<id> for chat media: a 404 means
     * "announced, bytes not yet held" (the bench pending state), so
     * it is reported as (404, null), never thrown. On 200 the bytes
     * are verified against the id (SHA-256) before callers decrypt
     * them. Goes through openConnection, so the NodeTlsPin check
     * applies exactly as in putBlob/rangedBlobGet.
     */
    fun fetchChatBlob(identity: Identity, blobIdHex: String): Pair<Int, ByteArray?> {
        val id = blobIdHex.trim().lowercase()
        val (code, bytes) = openConnection("GET", "/blobs/$id", "", identity, null, null)
        if (code == 404) return 404 to null
        if (code != 200) throw httpFailure("chat blob download", bytes, code)
        if (Hex.encode(Crypto.sha256(bytes)) != id) {
            throw IllegalStateException("blob $id failed its content-hash check")
        }
        return 200 to bytes
    }

    /**
     * Chat-media blob announcements (type 165 via GET /content/recent,
     * newest version per blob id), the same listing the photo wall uses.
     */
    fun blobAnnouncements(identity: Identity): List<BlobAnnouncement> {
        val fetched = contentRecent(identity, identity.memberHex(), ContentTypes.BLOB_ANNOUNCEMENT, 100)
        val newestByBlobId = mutableMapOf<String, BlobAnnouncement>()
        for (item in fetched) {
            if (item.contentType != ContentTypes.BLOB_ANNOUNCEMENT) continue
            val record = try {
                ChatMedia.announcementInEnvelope(item.envelope)
            } catch (e: Exception) {
                continue
            }
            if (record.blobId.size != 32) continue
            val key = Hex.encode(record.blobId)
            val existing = newestByBlobId[key]
            if (existing != null && existing.updatedAt >= record.updatedAt) continue
            newestByBlobId[key] = record
        }
        return newestByBlobId.values.toList()
    }

    data class RangedResult(val code: Int, val bytes: ByteArray, val contentRange: String?, val contentType: String?)

    /** Unauthenticated ranged GET with a stream token (exactly what a player does to seek). */
    fun rangedBlobGet(blobIdHex: String, streamToken: String, rangeHeader: String): RangedResult {
        val reply = routes.carry(baseUrl, tlsCertSha256, rereads = true) { place ->
            exchange(place, "GET", "/blobs/$blobIdHex", "stream_token=$streamToken") { it.setRequestProperty("Range", rangeHeader) }
        }
        return RangedResult(reply.code, reply.bytes, reply.contentRange, reply.contentType)
    }

    // ---- Watch Together (K6): TV state, couch seats, couch chat ----

    /** GET /watch/tv: the held TV state, or the documented off shape. */
    fun watchTv(identity: Identity): TvStateRow {
        val (code, bytes) = openConnection("GET", "/watch/tv", "", identity, null, null)
        if (!(code == 200)) throw httpFailure("watch tv", bytes, code)
        return parseTvStateRow(String(bytes, Charsets.UTF_8))
    }

    /** GET /watch/couch: current-session seats fresh within 120 seconds. */
    fun watchCouch(identity: Identity): List<CouchSeatRow> {
        val (code, bytes) = openConnection("GET", "/watch/couch", "", identity, null, null)
        if (!(code == 200)) throw httpFailure("watch couch", bytes, code)
        return parseCouchSeats(String(bytes, Charsets.UTF_8))
    }

    /** GET /watch/chat?session=<hex>&since=<unix>: lines for the session, ordered. */
    fun watchChat(identity: Identity, sessionIdHex: String, since: Long = 0L): List<CouchChatRow> {
        val q = "session=${URLEncoder.encode(sessionIdHex, "UTF-8")}&since=$since"
        val (code, bytes) = openConnection("GET", "/watch/chat", q, identity, null, null)
        if (!(code == 200)) throw httpFailure("watch chat", bytes, code)
        return parseCouchChat(String(bytes, Charsets.UTF_8))
    }

    // ---- Calls (K7): transient WebRTC signaling relay ----

    /**
     * GET /calls/signals?since=<unix>: only signals addressed to the
     * caller's devices (the node filters by its device registry),
     * oldest first, created_at > since.
     */
    fun callSignals(identity: Identity, since: Long = 0L): List<CallSignalRow> {
        val (code, bytes) = openConnection("GET", "/calls/signals", "since=$since", identity, null, null)
        if (!(code == 200)) throw httpFailure("call signals", bytes, code)
        val text = String(bytes, Charsets.UTF_8)
        val signals = extractJsonObjects(text, "signals").mapNotNull { obj ->
            val id = extractJsonString(obj, "call_id") ?: return@mapNotNull null
            CallSignalRow(
                callIdHex = id,
                kind = extractJsonString(obj, "kind") ?: "",
                fromMemberHex = extractJsonString(obj, "from_member_pubkey") ?: "",
                fromDeviceHex = extractJsonString(obj, "from_device_pubkey") ?: "",
                mediaFingerprint = extractJsonString(obj, "media_fingerprint") ?: "",
                payload = extractJsonString(obj, "payload") ?: "",
                createdAt = extractJsonLong(obj, "created_at") ?: 0L,
                recordHex = extractJsonString(obj, "record"),
                fromVoucher = PhoneVoucher.parse(obj, "from_voucher"),
            )
        }
        // Anything its caller did not sign is dropped here, before it can
        // ring, connect or end a call.
        return GenuinePhones.sort(signals, identity.memberPubkey, vouching, System.currentTimeMillis() / 1000)
    }

    /**
     * GET /calls/turn-credentials (signed member auth): relay servers for
     * one call. Throws on any non-200 (including 503) so callers use an
     * empty ICE server list (host candidates only); credential values are
     * never logged here.
     */
    fun turnCredentials(identity: Identity): TurnCredentials {
        val (code, bytes) = openConnection("GET", "/calls/turn-credentials", "", identity, null, null)
        if (!(code == 200)) throw httpFailure("turn credentials", bytes, code)
        return parseTurnCredentials(String(bytes, Charsets.UTF_8))
    }

    /** POST /calls/stats (signed): one end-of-call summary. Callers treat this as best-effort. */
    fun postCallStats(identity: Identity, summary: CallStatsSummary) {
        val (code, bytes) = openConnection(
            "POST", "/calls/stats", "", identity,
            summary.toJson().toByteArray(Charsets.UTF_8), "application/json",
        )
        if (!(code in 200..299)) throw httpFailure("call stats", bytes, code)
    }

    // ---- Push (K24): FCM token registration for call wake-ups ----

    /** POST /push/register (signed like the other member endpoints). */
    fun pushRegister(identity: Identity, token: String, environment: String) {
        val (code, bytes) = openConnection(
            "POST", "/push/register", "", identity,
            pushRegisterBody(token, identity.deviceHex(), environment).toByteArray(Charsets.UTF_8), "application/json",
        )
        if (!(code in 200..299)) throw httpFailure("push register", bytes, code)
    }

    /** POST /push/unregister (signed): the box stops waking this device. */
    fun pushUnregister(identity: Identity) {
        val (code, bytes) = openConnection(
            "POST", "/push/unregister", "", identity,
            pushUnregisterBody(identity.deviceHex()).toByteArray(Charsets.UTF_8), "application/json",
        )
        if (!(code in 200..299)) throw httpFailure("push unregister", bytes, code)
    }

    /** POST /push/notices (signed): what happened for this person since [after], in the words to show. */
    fun pushNotices(identity: Identity, after: Long?): PushNotices {
        val (code, bytes) = openConnection(
            "POST", "/push/notices", "", identity,
            pushNoticesBody(after).toByteArray(Charsets.UTF_8), "application/json",
        )
        if (code != 200) throw httpFailure("push notices", bytes, code)
        return parsePushNotices(String(bytes, Charsets.UTF_8)) ?: throw java.io.IOException("push notices: unreadable answer")
    }

    fun contentRecent(identity: Identity, forHex: String, contentType: Int, limit: Int = 100, sessions: Collection<String> = emptyList()): List<FetchedEnvelope> {
        // Named sessions are the only group keys that come; an older box takes no notice.
        val named = if (sessions.isEmpty()) "" else "&sessions=${sessions.joinToString(",")}"
        val q = "for=$forHex&content_type=$contentType&limit=$limit$named"
        val (code, bytes) = openConnection("GET", "/content/recent", q, identity, null, null)
        if (!(code == 200)) throw httpFailure("content recent", bytes, code)
        val text = String(bytes, Charsets.UTF_8)
        return extractJsonObjects(text, "envelopes").map { obj ->
            val envHex = extractJsonString(obj, "envelope") ?: ""
            FetchedEnvelope(
                contentType = (extractJsonLong(obj, "content_type") ?: 0).toInt(),
                timestamp = extractJsonLong(obj, "timestamp") ?: 0L,
                envelope = Envelope.parse(Hex.decode(envHex)),
            )
        }
    }

    // ---- Legacy 1:1 messages (message.proto) ----

    fun submitMessage(identity: Identity, message: TinyMessage) {
        val (code, bytes) = openConnection(
            "POST", "/messages/submit", "", identity,
            message.serialize(), "application/x-protobuf",
        )
        if (!(code == 202 || code == 200)) throw httpFailure("message submit", bytes, code)
    }

    /** GET /messages/conversation?user=&with=: the messages between two people, and who else reads them. */
    fun conversation(identity: Identity, userHex: String, withHex: String, before: String = ""): MessageList {
        val q = "user=$userHex&with=$withHex${if (before.isEmpty()) "" else "&before=$before"}"
        val (code, bytes) = openConnection("GET", "/messages/conversation", q, identity, null, null)
        if (!(code == 200)) throw httpFailure("conversation", bytes, code)
        return MessageList.parse(bytes)
    }

    /**
     * GET /messages/group?user=&group=[&before=] (signed, MessageList
     * protobuf): a group's newest messages, newest first, or the page before
     * the one that gave [before] as `older`. Null from an older box.
     */
    fun groupMessages(identity: Identity, userHex: String, groupIdHex: String, before: String = ""): MessageList? {
        val q = "user=$userHex&group=${groupIdHex.lowercase()}${if (before.isEmpty()) "" else "&before=$before"}"
        val (code, bytes) = openConnection("GET", "/messages/group", q, identity, null, null)
        if (code == 404) return null
        if (!(code == 200)) throw httpFailure("group messages", bytes, code)
        return MessageList.parse(bytes)
    }

    /** GET /groups/keys?sessions= (signed): the group keys this person's phones saved. None from an older box. */
    fun savedGroupKeys(identity: Identity, sessions: Collection<String>): List<Envelope> {
        val (code, bytes) = openConnection("GET", "/groups/keys", "sessions=${sessions.joinToString(",")}", identity, null, null)
        if (code in 400..499) return emptyList()
        if (!(code == 200)) throw httpFailure("saved group keys", bytes, code)
        return extractJsonObjects(String(bytes, Charsets.UTF_8), "keys").mapNotNull { row ->
            extractJsonString(row, "envelope")?.let { Envelope.parse(Hex.decode(it)) }
        }
    }

    /** GET /messages/conversations?user= (signed, ConversationList protobuf). The box fixes the limit at 100. */
    fun conversations(identity: Identity, userHex: String): List<ConversationSummary> {
        val q = "user=$userHex"
        val (code, bytes) = openConnection("GET", "/messages/conversations", q, identity, null, null)
        if (!(code == 200)) throw httpFailure("conversations", bytes, code)
        return ConversationList.parseList(bytes)
    }

    // ---- Reactions / events / household config (K2) ----

    data class ReactionRow(val targetId: String, val context: String, val emoji: String, val removed: Boolean, val actorHex: String, val updatedAt: Long)
    data class EventRow(
        val eventIdHex: String, val title: String, val startUnix: Long, val endUnix: Long,
        val createdByHex: String, val deleted: Boolean,
        val notes: String = "", val location: String = "", val timezone: String = "",
        val allDay: Boolean = false, val rrule: String = "",
        val createdAt: Long = 0L, val updatedAt: Long = 0L,
    )

    /** With [since], only those changed then or later, taken away ones too; an older box sends them all. */
    fun reactions(identity: Identity, context: String, targetId: String? = null, since: Long? = null): List<ReactionRow> {
        var q = "context=${URLEncoder.encode(context, "UTF-8")}"
        if (targetId != null) q += "&target_id=${URLEncoder.encode(targetId, "UTF-8")}"
        if (since != null) q += "&include_removed=1&since=$since"
        val (code, bytes) = openConnection("GET", "/reactions", q, identity, null, null)
        if (!(code == 200)) throw httpFailure("reactions", bytes, code)
        val text = String(bytes, Charsets.UTF_8)
        return extractJsonObjects(text, "reactions").map { obj ->
            ReactionRow(
                extractJsonString(obj, "target_id") ?: "", extractJsonString(obj, "context") ?: "",
                extractJsonString(obj, "emoji") ?: "", extractJsonBool(obj, "removed") ?: false,
                extractJsonString(obj, "actor_member_pubkey") ?: "", extractJsonLong(obj, "updated_at") ?: 0L,
            )
        }
    }

    data class MissedNoteRow(val callId: String, val callerMemberPubkey: String, val callerDevicePubkey: String, val calleeMemberPubkey: String, val createdAt: Long, val voiceBlobId: String, val voiceDurationSeconds: Long, val voiceFormat: String)

    data class GameRecordRow(val gameId: String, val seq: Long, val kind: String, val gameKind: String, val actorMemberPubkey: String, val actorDevicePubkey: String, val players: List<String>, val payload: String, val createdAt: Long)

    /** GET /games: every game record held, grouped by game, in seq order. */
    fun games(identity: Identity): List<GameRecordRow> {
        val (code, bytes) = openConnection("GET", "/games", "", identity, null, null)
        if (!(code == 200)) throw httpFailure("games", bytes, code)
        val text = String(bytes, Charsets.UTF_8)
        return extractJsonObjects(text, "records").map { obj ->
            GameRecordRow(
                extractJsonString(obj, "game_id") ?: "", extractJsonLong(obj, "seq") ?: 0L,
                extractJsonString(obj, "kind") ?: "", extractJsonString(obj, "game_kind") ?: "",
                extractJsonString(obj, "actor_member_pubkey") ?: "", extractJsonString(obj, "actor_device_pubkey") ?: "",
                extractJsonStringArray(obj, "players"),
                extractJsonString(obj, "payload") ?: "", extractJsonLong(obj, "created_at") ?: 0L,
            )
        }
    }

    data class GameChatRow(val chatId: String, val memberPubkey: String, val text: String, val createdAt: Long)

    /** GET /game-chat: match-chat lines for one game, oldest first. */
    fun gameChat(identity: Identity, gameIdHex: String, since: Long = 0): List<GameChatRow> {
        val (code, bytes) = openConnection("GET", "/game-chat", "game=$gameIdHex&since=$since", identity, null, null)
        if (!(code == 200)) throw httpFailure("game chat", bytes, code)
        val text = String(bytes, Charsets.UTF_8)
        return extractJsonObjects(text, "lines").map { obj ->
            GameChatRow(
                extractJsonString(obj, "chat_id") ?: "", extractJsonString(obj, "member_pubkey") ?: "",
                extractJsonString(obj, "text") ?: "", extractJsonLong(obj, "created_at") ?: 0L,
            )
        }
    }

    /** GET /missed-notes: only notes addressed to me ever come back, newest first. */
    fun missedNotes(identity: Identity, since: Long = 0): List<MissedNoteRow> {
        val (code, bytes) = openConnection("GET", "/missed-notes", "since=$since", identity, null, null)
        if (!(code == 200)) throw httpFailure("missed notes", bytes, code)
        val text = String(bytes, Charsets.UTF_8)
        return extractJsonObjects(text, "notes").map { obj ->
            MissedNoteRow(
                extractJsonString(obj, "call_id") ?: "", extractJsonString(obj, "caller_member_pubkey") ?: "",
                extractJsonString(obj, "caller_device_pubkey") ?: "", extractJsonString(obj, "callee_member_pubkey") ?: "",
                extractJsonLong(obj, "created_at") ?: 0L, extractJsonString(obj, "voice_blob_id") ?: "",
                extractJsonLong(obj, "voice_duration_seconds") ?: 0L, extractJsonString(obj, "voice_format") ?: "",
            )
        }
    }

    /** GET /events/rsvps?event= (signed). Latest RSVP per member for one event; members with no RSVP are omitted. */
    fun eventRsvps(identity: Identity, eventIdHex: String): List<NodeEventRsvp> {
        val q = "event=${URLEncoder.encode(eventIdHex.trim().lowercase(), "UTF-8")}"
        val (code, bytes) = openConnection("GET", "/events/rsvps", q, identity, null, null)
        if (!(code == 200)) throw httpFailure("event answers", bytes, code)
        return parseEventRsvps(String(bytes, Charsets.UTF_8))
    }

    /** POST /content/submit — the event-RSVP envelope path, same as the other signed records (content type 180). */
    fun submitEventRsvp(identity: Identity, envelope: Envelope): String =
        submitContent(identity, envelope)

    /** GET /chores (signed). The box's folded view of the chart: every chore with its current state. */
    fun chores(identity: Identity): Listed<NodeChore> {
        val (code, bytes) = openConnection("GET", "/chores", "", identity, null, null)
        if (!(code == 200)) throw httpFailure("chores", bytes, code)
        return String(bytes, Charsets.UTF_8).let { Listed(parseChores(it), Capabilities.parse(it)) }
    }

    /** POST /content/submit — the chore-definition envelope path (content type 181). */
    fun submitChoreDefinition(identity: Identity, envelope: Envelope): String =
        submitContent(identity, envelope)

    /** POST /content/submit — the chore-update envelope path (content type 182). */
    fun submitChoreUpdate(identity: Identity, envelope: Envelope): String =
        submitContent(identity, envelope)

    // ---- Photo wall (types 184 + 165 + 176) ----

    /** GET /photo-posts (signed, enrolled). The photo wall feed, newest first; legacy photos have a null post_id. */
    fun photoPosts(identity: Identity): List<NodePhotoPost> {
        val (code, bytes) = openConnection("GET", "/photo-posts", "", identity, null, null)
        if (!(code == 200)) throw httpFailure("photo posts", bytes, code)
        return Photos.parsePhotoPosts(String(bytes, Charsets.UTF_8))
    }

    /** GET /photo-comments?photo=<hex>&since=<u64> (signed). One photo's comments, posting order. */
    fun photoComments(identity: Identity, photoHex: String, since: Long = 0L): List<NodePhotoComment> {
        val q = "photo=${URLEncoder.encode(photoHex.trim().lowercase(), "UTF-8")}&since=$since"
        val (code, bytes) = openConnection("GET", "/photo-comments", q, identity, null, null)
        if (!(code == 200)) throw httpFailure("photo comments", bytes, code)
        return Photos.parsePhotoComments(String(bytes, Charsets.UTF_8))
    }

    /** POST /content/submit — the photo-post envelope path (content type 184). */
    fun submitPhotoPost(identity: Identity, envelope: Envelope): String =
        submitContent(identity, envelope)

    /** POST /content/submit — the photo-comment envelope path (content type 176). */
    fun submitPhotoComment(identity: Identity, envelope: Envelope): String =
        submitContent(identity, envelope)

    /** GET /announcements (signed). House intercom lines, newest first, capped by the node. */
    fun announcements(identity: Identity): Listed<NodeAnnouncement> {
        val (code, bytes) = openConnection("GET", "/announcements", "", identity, null, null)
        if (!(code == 200)) throw httpFailure("announcements", bytes, code)
        return String(bytes, Charsets.UTF_8).let { Listed(parseAnnouncements(it), Capabilities.parse(it)) }
    }

    /** POST /content/submit — the house-announcement envelope path (content type 179). */
    fun submitAnnouncement(identity: Identity, envelope: Envelope): String =
        submitContent(identity, envelope)

    /** GET /family/roles (signed). Every member with their role; parents are founders and super users. */
    fun familyRoles(identity: Identity): List<NodeFamilyRole> {
        val (code, bytes) = openConnection("GET", "/family/roles", "", identity, null, null)
        if (!(code == 200)) throw httpFailure("family roles", bytes, code)
        return parseFamilyRoles(String(bytes, Charsets.UTF_8))
    }

    /** GET /family/neighborhoods (signed). The neighborhoods this member's family is in, on the family's own box. */
    fun familyNeighborhoods(identity: Identity): List<FamilyNeighborhood> {
        val (code, bytes) = openConnection("GET", "/family/neighborhoods", "", identity, null, null)
        if (!(code == 200)) throw httpFailure("family neighborhoods", bytes, code)
        return FamilyNeighborhood.parseList(String(bytes, Charsets.UTF_8))
    }

    /**
     * POST /family/roles (signed) `{member_pubkey, role}` plus
     * `fledgling_sponsor_member_pubkey` when the role is fledgling and
     * `membership_kind` when it changes. The box enforces who may set
     * what; returns the stored row the box confirms.
     */
    fun setFamilyRole(
        identity: Identity, memberHex: String, role: String,
        sponsorHex: String? = null, membershipKind: String? = null,
    ): NodeFamilyRole {
        val body = FamilyAdmin.familyRoleSetBody(memberHex, role, sponsorHex, membershipKind)
        val (code, bytes) = openConnection(
            "POST", "/family/roles", "", identity,
            body.toByteArray(Charsets.UTF_8), "application/json",
        )
        if (!(code == 200)) throw httpFailure("family role set", bytes, code)
        return FamilyAdmin.parseFamilyRole(String(bytes, Charsets.UTF_8))
            ?: throw IllegalStateException("The family box sent an incomplete reply. Try again.")
    }

    /** GET /family/monitoring (signed). Readable by every enrolled member. */
    fun familyMonitoring(identity: Identity): FamilyMonitoring {
        val (code, bytes) = openConnection("GET", "/family/monitoring", "", identity, null, null)
        if (!(code == 200)) throw httpFailure("family monitoring", bytes, code)
        return FamilyAdmin.parseFamilyMonitoring(String(bytes, Charsets.UTF_8))
    }

    /** PUT /family/monitoring (signed) `{enabled}`; founder only on the box. Returns the stored switch. */
    fun setFamilyMonitoring(identity: Identity, enabled: Boolean): FamilyMonitoring {
        val body = FamilyAdmin.familyMonitoringPutBody(enabled)
        val (code, bytes) = openConnection(
            "PUT", "/family/monitoring", "", identity,
            body.toByteArray(Charsets.UTF_8), "application/json",
        )
        if (!(code == 200)) throw httpFailure("family monitoring", bytes, code)
        return FamilyAdmin.parseFamilyMonitoring(String(bytes, Charsets.UTF_8))
    }

    /** POST /family/remove (signed) `{member_pubkey}`. The box enforces who may remove whom. */
    fun removeFamilyMember(identity: Identity, memberHex: String): FamilyRemoveResult {
        val body = FamilyAdmin.familyRemoveBody(memberHex)
        val (code, bytes) = openConnection(
            "POST", "/family/remove", "", identity,
            body.toByteArray(Charsets.UTF_8), "application/json",
        )
        if (!(code == 200)) throw httpFailure("family remove", bytes, code)
        return FamilyAdmin.parseFamilyRemoveResult(String(bytes, Charsets.UTF_8))
    }

    /** GET /household/devices (signed): every member with their devices, read-only. */
    fun householdDevices(identity: Identity): HouseholdDevices {
        val (code, bytes) = openConnection("GET", "/household/devices", "", identity, null, null)
        if (!(code == 200)) throw httpFailure("household devices", bytes, code)
        return FamilyAdmin.parseHouseholdDevices(String(bytes, Charsets.UTF_8))
    }

    /** GET /devices?member= (signed; the member themselves or a recorded parent only). */
    fun listDevices(identity: Identity, memberHex: String): List<NodeDevice> {
        val q = "member=${URLEncoder.encode(memberHex.trim().lowercase(), "UTF-8")}"
        val (code, bytes) = openConnection("GET", "/devices", q, identity, null, null)
        if (!(code == 200)) throw httpFailure("devices", bytes, code)
        return FamilyAdmin.parseDeviceList(String(bytes, Charsets.UTF_8))
    }

    /**
     * POST /devices/revoke — founder only, body-signed like
     * `/enroll/approve`: the founder DEVICE key signs the TWDEVREVOKE
     * digest, so no TWREQUEST headers are sent (identity is null).
     * The box refuses non-founders and the phone that signs with 403
     * (an older one refuses every phone of the founder); those refusals
     * throw [NodeHttpException] so the caller can surface them.
     */
    fun revokeDevice(
        identity: Identity, memberHex: String, deviceHex: String, reason: String = "",
    ): RevokeDeviceResult {
        val now = System.currentTimeMillis() / 1000
        val digest = Digests.deviceRevocationDigest(
            Hex.decode(memberHex.trim().lowercase()), Hex.decode(deviceHex.trim().lowercase()), now, reason,
        )
        val signature = Crypto.ed25519Sign(digest, identity.deviceSecret)
        val body = FamilyAdmin.revokeDeviceBody(
            memberHex, deviceHex, identity.memberHex(), identity.deviceHex(),
            now, Hex.encode(signature), reason,
        )
        val (code, bytes) = openConnection(
            "POST", "/devices/revoke", "", null,
            body.toByteArray(Charsets.UTF_8), "application/json",
        )
        if (!(code == 200)) throw httpFailure("device revoke", bytes, code)
        return FamilyAdmin.parseRevokeDeviceResult(String(bytes, Charsets.UTF_8))
    }

    /** GET /household/config (signed): enabled apps, household name and dataset kind. */
    fun householdConfigFull(identity: Identity): HouseholdConfig {
        val (code, bytes) = openConnection("GET", "/household/config", "", identity, null, null)
        if (!(code == 200)) throw httpFailure("household config", bytes, code)
        return FamilyAdmin.parseHouseholdConfig(String(bytes, Charsets.UTF_8))
    }

    /** POST /household/config (signed) with enabled apps and/or a household name; admin only on the box. */
    fun setHouseholdConfigFull(
        identity: Identity, apps: List<String>?, householdName: String?,
    ): HouseholdConfig {
        val body = FamilyAdmin.householdConfigSetBody(apps, householdName)
        val (code, bytes) = openConnection(
            "POST", "/household/config", "", identity,
            body.toByteArray(Charsets.UTF_8), "application/json",
        )
        if (!(code == 200)) throw httpFailure("household config", bytes, code)
        return FamilyAdmin.parseHouseholdConfig(String(bytes, Charsets.UTF_8))
    }

    // ---- Remote invites (link + 3 words) ----

    /** GET /family/remote-add (signed). Any enrolled member reads the switch. */
    fun remoteAdd(identity: Identity): RemoteAddState {
        val (code, bytes) = openConnection("GET", "/family/remote-add", "", identity, null, null)
        if (!(code == 200)) throw httpFailure("remote add", bytes, code)
        return RemoteInvite.parseRemoteAdd(String(bytes, Charsets.UTF_8))
    }

    /** PUT /family/remote-add (signed) `{enabled}`; founder only on the box. */
    fun setRemoteAdd(identity: Identity, enabled: Boolean): RemoteAddState {
        val body = RemoteInvite.remoteAddPutBody(enabled)
        val (code, bytes) = openConnection(
            "PUT", "/family/remote-add", "", identity,
            body.toByteArray(Charsets.UTF_8), "application/json",
        )
        if (!(code == 200)) throw httpFailure("remote add", bytes, code)
        return RemoteInvite.parseRemoteAdd(String(bytes, Charsets.UTF_8))
    }

    /** POST /enroll/remote-invite (signed, founder only). Returns the stored invite the box confirms. */
    fun issueRemoteInvite(identity: Identity, body: String): RemoteInviteRecord {
        val (code, bytes) = openConnection(
            "POST", "/enroll/remote-invite", "", identity,
            body.toByteArray(Charsets.UTF_8), "application/json",
        )
        if (!(code == 200)) throw httpFailure("remote invite", bytes, code)
        return RemoteInvite.parseRemoteInviteRecord(String(bytes, Charsets.UTF_8))
            ?: throw IllegalStateException("The family box sent an incomplete reply. Try again.")
    }

    /** GET /enroll/remote-invite (signed, household admin). The outstanding invite, if any. */
    fun remoteInviteStatus(identity: Identity): RemoteInviteStatus {
        val (code, bytes) = openConnection("GET", "/enroll/remote-invite", "", identity, null, null)
        if (!(code == 200)) throw httpFailure("remote invite status", bytes, code)
        return RemoteInvite.parseRemoteInviteStatus(String(bytes, Charsets.UTF_8))
    }

    /** POST /enroll/remote-invite/cancel (signed, founder only) `{invite_id}`. */
    fun cancelRemoteInvite(identity: Identity, inviteIdHex: String): RemoteInviteCancelResult {
        val body = RemoteInvite.remoteInviteCancelBody(inviteIdHex)
        val (code, bytes) = openConnection(
            "POST", "/enroll/remote-invite/cancel", "", identity,
            body.toByteArray(Charsets.UTF_8), "application/json",
        )
        if (!(code == 200)) throw httpFailure("remote invite cancel", bytes, code)
        return RemoteInvite.parseRemoteInviteCancel(String(bytes, Charsets.UTF_8))
    }

    /**
     * POST /enroll/remote-redeem (UNSIGNED: the word key is the
     * authorization). The joiner's key is bound here, at redemption;
     * on success this phone is enrolled automatically.
     *
     * The setup pin is learned and required BEFORE this POST, through
     * [learnSetupPin] on this same client: the redeem reply carries no
     * `tls_cert_sha256`, so nothing can be learned from it, and a failure
     * to learn must never strand an already-consumed invite. The result's
     * pin is that pre-learned, owner-resolved pin — never a reply hash.
     */
    fun remoteRedeem(joiner: Identity, inviteIdHex: String, wordKeyHex: String): RemoteRedeemResult {
        val setupPin = requireSetupPin(learnSetupPin())
        val cert = joiner.deviceCertificate(System.currentTimeMillis() / 1000)
        val body = RemoteInvite.remoteRedeemBody(
            inviteIdHex, wordKeyHex, joiner.memberHex(), joiner.deviceHex(),
            joiner.displayName, Hex.encode(cert.serialize()),
        )
        val (code, bytes) = openConnection(
            "POST", "/enroll/remote-redeem", "", null,
            body.toByteArray(Charsets.UTF_8), "application/json",
        )
        if (!(code == 200)) throw httpFailure("remote redeem", bytes, code)
        val text = String(bytes, Charsets.UTF_8)
        return RemoteInvite.parseRemoteRedeemResult(text).copy(tlsCertSha256 = setupPin)
    }

    // ---- Parent monitoring (brief A2, read-only GETs only) + visibility (A3) ----

    /** GET /monitoring/conversations?member=<hex> (signed). 403 means monitoring isn't on for this member. */
    fun monitoringConversations(identity: Identity, memberHex: String): MonitoringConversationsResponse {
        val q = "member=${URLEncoder.encode(memberHex.trim().lowercase(), "UTF-8")}"
        val (code, bytes) = openConnection("GET", "/monitoring/conversations", q, identity, null, null)
        if (!(code == 200)) throw httpFailure("monitoring conversations", bytes, code)
        return Monitoring.parseConversationsResponse(String(bytes, Charsets.UTF_8))
    }

    /**
     * GET /monitoring/thread?member=&group=&limit=&before= (signed, Full only), with `with=` in place of
     * `group=` for a one-on-one chat. `before` is the oldest held row id.
     */
    fun monitoringThread(
        identity: Identity, memberHex: String, chat: MonitoringChat,
        limit: Int = MonitoringLogic.threadPageLimit, before: Long? = null,
    ): MonitoringThreadResponse {
        var q = "member=${URLEncoder.encode(memberHex.trim().lowercase(), "UTF-8")}" +
            when (chat) {
                is MonitoringChat.Group -> "&group=${URLEncoder.encode(chat.groupId.trim().lowercase(), "UTF-8")}"
                is MonitoringChat.Direct -> "&with=${URLEncoder.encode(chat.withHex.trim().lowercase(), "UTF-8")}"
            } + "&limit=$limit"
        if (before != null) q += "&before=$before"
        val (code, bytes) = openConnection("GET", "/monitoring/thread", q, identity, null, null)
        if (!(code == 200)) throw httpFailure("monitoring thread", bytes, code)
        return Monitoring.parseThreadResponse(String(bytes, Charsets.UTF_8))
    }

    /** GET /monitoring/messages?member=&limit= (signed, Full only). Newest first; the search-index feed. */
    fun monitoringMessages(
        identity: Identity, memberHex: String, limit: Int = MonitoringLogic.searchIndexLimit,
    ): MonitoringMessagesResponse {
        val q = "member=${URLEncoder.encode(memberHex.trim().lowercase(), "UTF-8")}&limit=$limit"
        val (code, bytes) = openConnection("GET", "/monitoring/messages", q, identity, null, null)
        if (!(code == 200)) throw httpFailure("monitoring messages", bytes, code)
        return Monitoring.parseMessagesResponse(String(bytes, Charsets.UTF_8))
    }

    /** GET /monitoring/flags?member=<hex> (signed). Newest first; metadata level and up. */
    fun monitoringFlags(identity: Identity, memberHex: String): MonitoringFlagsResponse {
        val q = "member=${URLEncoder.encode(memberHex.trim().lowercase(), "UTF-8")}"
        val (code, bytes) = openConnection("GET", "/monitoring/flags", q, identity, null, null)
        if (!(code == 200)) throw httpFailure("monitoring flags", bytes, code)
        return Monitoring.parseFlagsResponse(String(bytes, Charsets.UTF_8))
    }

    /** GET /family/visibility (signed, list form; admin only on the box). */
    fun familyVisibility(identity: Identity): FamilyVisibilityResponse {
        val (code, bytes) = openConnection("GET", "/family/visibility", "", identity, null, null)
        if (!(code == 200)) throw httpFailure("family visibility", bytes, code)
        return Monitoring.parseFamilyVisibilityResponse(String(bytes, Charsets.UTF_8))
    }

    /** GET /family/visibility?member=<hex> (signed, single form; own row for any member). */
    fun familyVisibilityFor(identity: Identity, memberHex: String): FamilyVisibilityResponse {
        val q = "member=${URLEncoder.encode(memberHex.trim().lowercase(), "UTF-8")}"
        val (code, bytes) = openConnection("GET", "/family/visibility", q, identity, null, null)
        if (!(code == 200)) throw httpFailure("family visibility", bytes, code)
        return Monitoring.parseFamilyVisibilityResponse(String(bytes, Charsets.UTF_8))
    }

    /** PUT /family/visibility (signed); returns the stored values the box confirms. */
    fun setFamilyVisibility(
        identity: Identity, memberHex: String, level: VisibilityLevel, monitored: Boolean? = null,
    ): FamilyVisibilityWriteResult {
        val body = Monitoring.familyVisibilityPutBody(memberHex, level, monitored)
        val (code, bytes) = openConnection(
            "PUT", "/family/visibility", "", identity,
            body.toByteArray(Charsets.UTF_8), "application/json",
        )
        if (!(code == 200)) throw httpFailure("family visibility", bytes, code)
        return Monitoring.parseVisibilityWriteResult(String(bytes, Charsets.UTF_8))
    }

    /**
     * GET /events in the iOS 30-day window [now, now + 30 days) by
     * default, or an explicit [from]/[to] window. The box hides
     * tombstones unless `include_deleted=1`; the local deleted
     * filter is kept so an explicit include-deleted read still
     * shows live rows only, as before.
     */
    fun events(
        identity: Identity,
        from: Long = System.currentTimeMillis() / 1000,
        to: Long = from + EVENTS_WINDOW_SECONDS,
        includeDeleted: Boolean = false,
    ): List<EventRow> {
        var q = "from=$from&to=$to"
        if (includeDeleted) q += "&include_deleted=1"
        val (code, bytes) = openConnection("GET", "/events", q, identity, null, null)
        if (!(code == 200)) throw httpFailure("events", bytes, code)
        val text = String(bytes, Charsets.UTF_8)
        return extractJsonObjects(text, "events").map { obj ->
            EventRow(
                eventIdHex = extractJsonString(obj, "event_id") ?: "",
                title = extractJsonString(obj, "title") ?: "",
                startUnix = extractJsonLong(obj, "start_unix") ?: 0L,
                endUnix = extractJsonLong(obj, "end_unix") ?: 0L,
                createdByHex = extractJsonString(obj, "created_by") ?: "",
                deleted = extractJsonBool(obj, "deleted") ?: false,
                notes = extractJsonString(obj, "notes") ?: "",
                location = extractJsonString(obj, "location") ?: "",
                timezone = extractJsonString(obj, "timezone") ?: "",
                allDay = extractJsonBool(obj, "all_day") ?: false,
                rrule = extractJsonString(obj, "rrule") ?: "",
                createdAt = extractJsonLong(obj, "created_at") ?: 0L,
                updatedAt = extractJsonLong(obj, "updated_at") ?: 0L,
            )
        }.filter { !it.deleted }
    }

    /** PUT /events/:id (signed, protobuf envelope body; same envelope as iOS Client.updateEvent). */
    fun updateEvent(identity: Identity, eventIdHex: String, envelope: Envelope): String {
        val (code, bytes) = openConnection(
            "PUT", "/events/${eventIdHex.trim().lowercase()}", "", identity,
            envelope.serialize(), "application/x-protobuf",
        )
        if (!(code == 202 || code == 200)) throw httpFailure("update event", bytes, code)
        return String(bytes, Charsets.UTF_8)
    }

    /**
     * DELETE /events/:id (signed) with the tombstone envelope in the body.
     * The existing connection helper already writes a body for any method
     * (doOutput + outputStream), so DELETE carries the envelope the same
     * way PUT does — no helper change was needed.
     */
    fun deleteEvent(identity: Identity, eventIdHex: String, envelope: Envelope): String {
        val (code, bytes) = openConnection(
            "DELETE", "/events/${eventIdHex.trim().lowercase()}", "", identity,
            envelope.serialize(), "application/x-protobuf",
        )
        if (!(code == 202 || code == 200)) throw httpFailure("delete event", bytes, code)
        return String(bytes, Charsets.UTF_8)
    }

    /** GET /sync/status: records and blobs on this box, plus per-peer sync state. */
    fun syncStatus(identity: Identity): SyncStatus {
        val (code, bytes) = openConnection("GET", "/sync/status", "", identity, null, null)
        if (!(code == 200)) throw httpFailure("sync status", bytes, code)
        return parseSyncStatus(String(bytes, Charsets.UTF_8))
    }

    /** Returns enabled apps, or null on failure (caller shows all + warning, per contract). */
    fun householdConfig(identity: Identity): List<String>? {
        val (code, bytes) = openConnection("GET", "/household/config", "", identity, null, null)
        if (code != 200) return null
        return FamilyAdmin.parseHouseholdConfig(String(bytes, Charsets.UTF_8)).enabledApps
    }

    // ---- Backup keys (BK2): register / status / remove / bless ----

    /** POST /members/backup-key (signed). An undecodable 200 body yields empty status, as iOS. */
    fun registerBackupKey(identity: Identity, registration: BackupKeyRegistration): BackupKeyStatus {
        val body = BackupKeys.registrationBody(registration)
        val (code, bytes) = openConnection(
            "POST", "/members/backup-key", "", identity,
            body.toByteArray(Charsets.UTF_8), "application/json",
        )
        if (!(code == 200)) throw httpFailure("backup key register", bytes, code)
        return BackupKeys.decodeStatus(String(bytes, Charsets.UTF_8))
    }

    /** GET /members/backup-key?member= (signed). Callers map 404 to none, as iOS does. */
    fun getBackupKey(identity: Identity, memberHex: String): BackupKeyStatus {
        val q = "member=${URLEncoder.encode(memberHex.trim().lowercase(), "UTF-8")}"
        val (code, bytes) = openConnection("GET", "/members/backup-key", q, identity, null, null)
        if (!(code == 200)) throw httpFailure("backup key get", bytes, code)
        return BackupKeys.decodeStatus(String(bytes, Charsets.UTF_8))
    }

    /** DELETE /members/backup-key (signed, NO body, no query): clears the caller's own key. */
    fun deleteBackupKey(identity: Identity) {
        val (code, bytes) = openConnection("DELETE", "/members/backup-key", "", identity, null, null)
        if (!(code == 200)) throw httpFailure("backup key delete", bytes, code)
    }

    /** DELETE /members/backup-key?member= (signed; the founder, for anyone): that person's saved backup files stop working. */
    fun clearBackupKey(identity: Identity, memberHex: String) {
        val q = "member=${URLEncoder.encode(memberHex.trim().lowercase(), "UTF-8")}"
        val (code, bytes) = openConnection("DELETE", "/members/backup-key", q, identity, null, null)
        if (!(code == 200)) throw httpFailure("backup key clear", bytes, code)
    }

    /** POST /enroll/backup-approve (UNSIGNED: the backup signature is the authorization). */
    fun backupApprove(blessing: BackupBlessing): BackupApproveResult {
        val body = BackupKeys.blessingBody(blessing)
        val (code, bytes) = openConnection(
            "POST", "/enroll/backup-approve", "", null,
            body.toByteArray(Charsets.UTF_8), "application/json",
        )
        if (!(code == 200)) throw httpFailure("backup approve", bytes, code)
        return BackupKeys.decodeApproveResult(String(bytes, Charsets.UTF_8))
    }

    /** With [eachChat], also the newest message of every chat that has none among them. */
    fun recentMessages(identity: Identity, userHex: String, limit: Int = 50, eachChat: Boolean = false): List<TinyMessage> {
        val q = "user=$userHex&limit=$limit${if (eachChat) "&each_chat=1" else ""}"
        val (code, bytes) = openConnection("GET", "/messages/recent", q, identity, null, null)
        if (!(code == 200)) throw httpFailure("recent messages", bytes, code)
        return TinyMessage.parseList(bytes)
    }

    // ---- Neighborhood roster + guest visits (hood dataset) ----

    /** GET /neighborhood/clan (signed). */
    fun neighborhoodClan(identity: Identity): NeighborhoodClanResponse {
        val (code, bytes) = openConnection("GET", "/neighborhood/clan", "", identity, null, null)
        if (code != 200) throw httpFailure("neighborhood clan", bytes, code)
        return Neighborhood.parseClanResponse(String(bytes, Charsets.UTF_8))
    }

    /** GET /neighborhood/members (signed). */
    fun neighborhoodMembers(identity: Identity): NeighborhoodMembersResponse {
        val (code, bytes) = openConnection("GET", "/neighborhood/members", "", identity, null, null)
        if (code != 200) throw httpFailure("neighborhood members", bytes, code)
        return Neighborhood.parseMembersResponse(String(bytes, Charsets.UTF_8))
    }

    /** GET /family/id (signed): this family's id, or null until its founder gives it one. */
    fun familyId(identity: Identity): String? {
        val (code, bytes) = openConnection("GET", "/family/id", "", identity, null, null)
        if (code != 200) throw httpFailure("family id", bytes, code)
        return extractJsonString(String(bytes, Charsets.UTF_8), "family_id")?.ifEmpty { null }
    }

    /** POST /family/id (signed; the family's founder, once). Returns the id the box keeps. */
    fun setFamilyId(identity: Identity, body: String): String? =
        extractJsonString(postJson(identity, "/family/id", body, "family id"), "family_id")?.ifEmpty { null }

    /** POST /neighborhoods/create (signed) on the founding family's own box. */
    fun foundNeighborhood(identity: Identity, body: String): NeighborhoodPlace =
        NeighborhoodFounding.parsePlace(postJson(identity, "/neighborhoods/create", body, "found neighborhood"))

    /** POST /neighborhood/invite (signed) on the founding family's own box. */
    fun inviteToNeighborhood(identity: Identity, body: String): NeighborhoodInviteReply =
        NeighborhoodFounding.parseInviteReply(postJson(identity, "/neighborhood/invite", body, "neighborhood invite"))

    /**
     * POST /neighborhood/admit (signed) on the hood dataset: the
     * neighborhood founder admits a household. The admit endpoint
     * is the only writer of the pending admission row. Returns
     * the box's refusal, if any.
     */
    fun admitNeighborhoodMember(identity: Identity, body: String): String? =
        extractJsonString(postJson(identity, "/neighborhood/admit", body, "neighborhood admit"), "error")

    /** POST /neighborhood/remove (signed). Returns the box's refusal, if any; so do the ones below. */
    fun removeNeighborhoodFamily(identity: Identity, body: String): String? =
        extractJsonString(postJson(identity, "/neighborhood/remove", body, "neighborhood remove"), "error")

    /** POST /neighborhood/withdraw (signed). */
    fun withdrawFromNeighborhood(identity: Identity, body: String): String? =
        extractJsonString(postJson(identity, "/neighborhood/withdraw", body, "neighborhood withdraw"), "error")

    /** GET /frontdoor/inbox (signed; family founders only). */
    fun frontDoorInbox(identity: Identity): FrontDoorInbox {
        val (code, bytes) = openConnection("GET", "/frontdoor/inbox", "", identity, null, null)
        if (code != 200) throw httpFailure("front door inbox", bytes, code)
        return NeighborhoodFounding.parseInbox(String(bytes, Charsets.UTF_8))
    }

    /** POST /frontdoor/inbox/accept (signed). */
    fun acceptFrontDoorInvite(identity: Identity, body: String): NeighborhoodPlace =
        NeighborhoodFounding.parsePlace(postJson(identity, "/frontdoor/inbox/accept", body, "front door accept"))

    /** POST /frontdoor/inbox/decline (signed). */
    fun declineFrontDoorInvite(identity: Identity, body: String): NeighborhoodPlace =
        NeighborhoodFounding.parsePlace(postJson(identity, "/frontdoor/inbox/decline", body, "front door decline"))

    /** POST /web/signin/approve (signed): let a computer in with a pass this phone signed. */
    fun approveWebSignin(identity: Identity, body: String) {
        postJson(identity, "/web/signin/approve", body, "web sign-in approve")
    }

    /** GET /web/passes (signed): the computers this member let in. */
    fun webPasses(identity: Identity): List<WebPassRow> {
        val (code, bytes) = openConnection("GET", "/web/passes", "", identity, null, null)
        if (code != 200) throw httpFailure("web passes", bytes, code)
        return WebSignin.parsePasses(String(bytes, Charsets.UTF_8))
    }

    /** POST /web/passes/revoke (signed): sign one computer out. */
    fun revokeWebPass(identity: Identity, browserPubkeyHex: String) {
        postJson(identity, "/web/passes/revoke", "{\"browser_pubkey\":\"${jsonEscapeValue(browserPubkeyHex)}\"}", "web pass revoke")
    }

    private fun postJson(identity: Identity, path: String, body: String, operation: String): String {
        val (code, bytes) = openConnection("POST", path, "", identity, body.toByteArray(Charsets.UTF_8), "application/json")
        if (code != 200) throw httpFailure(operation, bytes, code)
        return String(bytes, Charsets.UTF_8)
    }

    /** POST /neighborhood/visit/knock (signed). Returns the visit row (pending or live). */
    fun neighborhoodVisitKnock(identity: Identity, body: String): NeighborhoodGuestVisit {
        val (code, bytes) = openConnection(
            "POST", "/neighborhood/visit/knock", "", identity,
            body.toByteArray(Charsets.UTF_8), "application/json",
        )
        if (code != 200) throw httpFailure("visit knock", bytes, code)
        return Neighborhood.parseGuestVisit(String(bytes, Charsets.UTF_8))
            ?: throw IllegalStateException("The neighborhood box sent an incomplete visit reply.")
    }

    /** GET /neighborhood/visits?host_household_founder_pubkey= or ?visitor_member_pubkey= (signed). */
    fun neighborhoodVisitsByHost(identity: Identity, hostHouseholdFounderHex: String): List<NeighborhoodGuestVisit> {
        val q = "host_household_founder_pubkey=${URLEncoder.encode(hostHouseholdFounderHex.trim().lowercase(), "UTF-8")}"
        val (code, bytes) = openConnection("GET", "/neighborhood/visits", q, identity, null, null)
        if (code != 200) throw httpFailure("neighborhood visits", bytes, code)
        return Neighborhood.parseVisitsResponse(String(bytes, Charsets.UTF_8))
    }

    /** POST /neighborhood/visit/admit (signed; host approver). */
    fun neighborhoodVisitAdmit(identity: Identity, body: String): NeighborhoodGuestVisit {
        val (code, bytes) = openConnection(
            "POST", "/neighborhood/visit/admit", "", identity,
            body.toByteArray(Charsets.UTF_8), "application/json",
        )
        if (code != 200) throw httpFailure("visit admit", bytes, code)
        return Neighborhood.parseGuestVisit(String(bytes, Charsets.UTF_8))
            ?: throw IllegalStateException("The neighborhood box sent an incomplete visit reply.")
    }

    /** POST /neighborhood/visit/deny (signed; host approver). */
    fun neighborhoodVisitDeny(identity: Identity, visitId: String): NeighborhoodGuestVisit {
        val body = Neighborhood.visitIdBody(visitId)
        val (code, bytes) = openConnection(
            "POST", "/neighborhood/visit/deny", "", identity,
            body.toByteArray(Charsets.UTF_8), "application/json",
        )
        if (code != 200) throw httpFailure("visit deny", bytes, code)
        return Neighborhood.parseGuestVisit(String(bytes, Charsets.UTF_8))
            ?: throw IllegalStateException("The neighborhood box sent an incomplete visit reply.")
    }
}
