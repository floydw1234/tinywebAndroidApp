package win.tinyweb.tinyweb

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import win.tinyweb.wire.Hex
import win.tinyweb.wire.Identity

/**
 * Where a family's dataset lives: `home` is the family's own box, `hosted`
 * means this family's dataset lives on another family's box, and `clan` is a
 * clan record. Nothing creates `hosted`/`clan` records yet — the field exists
 * so those records need no storage migration later (mirrors iOS FamilyKind).
 */
/**
 * The on-disk family store is present but cannot be opened or parsed.
 * This is fatal, never an empty store: the caller must show
 * [BLOCKING_MESSAGE] and must not write over the unreadable record or
 * act on an assumed identity. Technical detail stays in the log (cause).
 * Subtype of [FamilyCodecException]: codec catches see it, gate catches
 * distinguish it.
 */
class FamilyStoreOpenException(message: String = BLOCKING_MESSAGE, cause: Throwable? = null) :
    FamilyCodecException(message, cause) {
    companion object {
        const val BLOCKING_MESSAGE: String =
            "TinyWeb can't open the saved families on this phone. Nothing was erased. " +
                "Try again — if this keeps showing, erase the saved families and join again."
    }
}

enum class FamilyKind(val wire: String) {
    HOME("home"), HOSTED("hosted"), CLAN("clan");

    val kindCaption: String? get() = when (this) {
        HOME -> null
        HOSTED -> "Hosted family"
        CLAN -> "Clan"
    }

    companion object {
        /** Tolerant wire decode: unknown or absent values load as [HOME]. */
        fun fromWire(value: String?): FamilyKind =
            entries.firstOrNull { it.wire == value?.trim()?.lowercase() } ?: HOME

        /** Dataset name of a hosted base (`.../d/<name>`), or null for a home base. */
        fun hostedDatasetName(nodeBaseUrl: String?): String? {
            val path = nodeBaseUrl?.trim()?.trimEnd('/') ?: return null
            val marker = "/d/"
            val idx = path.indexOf(marker)
            if (idx < 0) return null
            val name = path.substring(idx + marker.length).substringBefore('/').substringBefore('?')
            return name.takeIf { it.isNotEmpty() }
        }

        /** Kind implied by a node base: a `/d/<name>` base is a hosted family. */
        fun fromNodeBase(nodeBaseUrl: String?): FamilyKind =
            if (hostedDatasetName(nodeBaseUrl) != null) HOSTED else HOME
    }
}

/** One enrolled (or pending) family: identity + node + local per-family state. */
data class Family(
    val identity: Identity,
    val recoverySecretHex: String?,
    val lastEntered: MutableMap<String, Long> = mutableMapOf(),
    val ownTexts: MutableMap<String, String> = mutableMapOf(),
    /** Live pairing code while pending (never shown as something to type; drives BLE + polling). */
    val pairingCode: String? = null,
    /** Device cert hex captured at enroll-begin (what the node holds; shown in the join QR). */
    val pairingCertHex: String? = null,
    // K4 location sharing, per family: off | while_using | always.
    val locationMode: String = LocationModes.OFF,
    val locationPrecise: Boolean = true,
    /** Last updated_at handed out by this family's monotonic stamper. */
    val locationStamp: Long = 0L,
    /** Last published raw fix (publish-policy state only; never sent when approximate). */
    val locLastLat: Double? = null,
    val locLastLon: Double? = null,
    val locLastPublishedAt: Long = 0L,
    // K5 watch: last updated_at handed out by this family's progress stamper.
    val watchStamp: Long = 0L,
    /** K18: this family's current parent invite (not a secret) and when it was minted. */
    val parentInviteId: String? = null,
    val parentInviteCreatedAt: Long = 0L,
    /** K7: local missed-call banners per member (device-only; not synced). */
    val missedCalls: MutableMap<String, MissedCallNote> = mutableMapOf(),
    /** SHA-256 (hex) of the family box TLS certificate; pins HTTPS API traffic. */
    val tlsCertSha256: String? = null,
    /** Game Room redesign: the voice-lobby explanation shows only until a join lands for this family. */
    val hasJoinedLobbyOnce: Boolean = false,
    /** Intercom messages closed on this phone (only those the box still lists are kept). */
    val dismissedAnnouncementIds: Set<String> = emptySet(),
    /** Where this family's dataset lives; defaults to its own box (see [FamilyKind]). */
    val kind: FamilyKind = FamilyKind.HOME,
    /** Node-side household name from `GET /household/config`, cached per family for the switcher. */
    val householdName: String? = null,
    /** The neighborhoods this family belongs to; see [NeighborhoodMembership]. */
    val neighborhoods: List<NeighborhoodMembership> = emptyList(),
) {
    val id: String get() = identity.memberHex()

    /** List caption for non-home families; null for home families (iOS kindCaption). */
    val kindCaption: String? get() = kind.kindCaption

    /** Trimmed household name, or null when the box has none (it sends `""` until set). */
    val displayHouseholdName: String? get() = householdName?.trim()?.takeIf { it.isNotEmpty() }

    /** Switcher title: the household name when known, else this member's display name. */
    val switcherTitle: String get() = displayHouseholdName ?: identity.displayName

    /**
     * A copy whose maps are its own, so a change made to it in place (as
     * several controllers do) never reaches this record until it is kept.
     */
    fun deepCopy(): Family = copy(
        lastEntered = lastEntered.toMutableMap(),
        ownTexts = ownTexts.toMutableMap(),
        missedCalls = missedCalls.toMutableMap(),
        neighborhoods = neighborhoods.map { it.copy(lastEntered = it.lastEntered.toMutableMap()) },
    )
}

/**
 * A family record that cannot be encoded, or a saved record that cannot be
 * read back. Messages name the field, never its value: values include keys.
 */
open class FamilyCodecException(message: String, cause: Throwable? = null) :
    IllegalArgumentException(message, cause)

/**
 * The one writer for the persisted family record: a FIFO queue on a single
 * writer thread, shared process-wide by every [FamilyStore] instance. Tasks
 * run in enqueue order and never concurrently, so a later save can never be
 * overwritten by an older one that finished encrypting second. [flush] is
 * the read barrier — [FamilyStore.loadAll] waits on it, giving
 * read-your-writes — and it rethrows the first queued failure instead of
 * letting the executor swallow it.
 */
class FamilyWriteQueue {
    private val lock = Any()
    private val pending = mutableListOf<Future<*>>()
    @Volatile private var writerThread: Thread? = null
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "family-store-writer").apply {
            isDaemon = true
            writerThread = this
        }
    }

    fun enqueue(task: () -> Unit) {
        val future = executor.submit(task)
        synchronized(lock) { pending.add(future) }
    }

    fun flush() {
        if (Thread.currentThread() === writerThread) return
        while (true) {
            val batch = synchronized(lock) { pending.toList().also { pending.clear() } }
            if (batch.isEmpty()) return
            var failure: Throwable? = null
            for (future in batch) {
                try {
                    future.get()
                } catch (e: ExecutionException) {
                    if (failure == null) failure = e.cause ?: e
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw FamilyCodecException("interrupted while waiting for the family store writer", e)
                }
            }
            failure?.let { f ->
                throw (f as? RuntimeException) ?: FamilyCodecException("family store write failed", f)
            }
        }
    }

    fun shutdown() {
        executor.shutdown()
    }
}

/**
 * One family's positional persisted line (fields joined by `|`, parsed by
 * index). Extracted from [FamilyStore] so the format can be unit-tested
 * without the Android Keystore. This object is the single owner of the
 * format in both directions: [encode] never emits a line [decode] would
 * reject, and [decode] throws [FamilyStoreOpenException] for the whole
 * line — never a partial family — when a present field is malformed. Only absent trailing fields
 * (legacy lines predating them) load with defaults. Decode also rejects
 * separator characters in present free-text fields (after splitting, only
 * `\r` can survive to that check), so a loaded family can always be
 * re-encoded. The dismissed
 * announcement ids own index 25 (see [ClosedAnnouncementIds]), kind index 26 and the cached household
 * name index 27: lines without them load with the defaults, and saves
 * always write all three. Neighborhoods own index 28, written only when
 * there are any, so a family without one keeps the line it always had.
 */
/**
 * The intercom messages closed on this phone, as one stored value.
 * An id is any text (the app makes it from "member|createdAt|text"
 * when the box sends none), so each is base64: "b64:" then the ids'
 * base64 joined by ",". Empty means none. A value without "b64:" was
 * saved before Dec 26 as one plain id and loads as that one id; a
 * "b64:" value with one id (Dec 26's first fix) loads as that one id.
 */
object ClosedAnnouncementIds {
    const val PREFIX = "b64:"

    fun encode(ids: Set<String>): String =
        if (ids.isEmpty()) "" else PREFIX + ids.sorted().joinToString(",") {
            java.util.Base64.getEncoder().encodeToString(it.toByteArray(Charsets.UTF_8))
        }

    /** Throws [IllegalArgumentException] when a "b64:" value does not decode. */
    fun decode(raw: String?): Set<String> {
        if (raw.isNullOrEmpty()) return emptySet()
        if (!raw.startsWith(PREFIX)) return setOf(raw)
        val body = raw.removePrefix(PREFIX)
        require(body.isNotEmpty()) { "no ids after b64:" }
        return body.split(",").map {
            require(it.isNotEmpty()) { "an empty id" }
            String(java.util.Base64.getDecoder().decode(it), Charsets.UTF_8)
        }.toSet()
    }
}

object FamilyLineCodec {
    private const val SEP = "|"
    private const val FIELD_COUNT = 29
    private const val ANY_TEXT_B64 = "b64:"
    private val LOCATION_MODES = setOf(LocationModes.OFF, LocationModes.WHILE_USING, LocationModes.ALWAYS)

    fun encode(f: Family): String {
        val i = f.identity
        return listOfNotNull(
            keyHex("memberPubkey", i.memberPubkey), keyHex("memberSecret", i.memberSecret),
            keyHex("devicePubkey", i.devicePubkey), keyHex("deviceSecret", i.deviceSecret),
            text("displayName", i.displayName), text("deviceLabel", i.deviceLabel),
            if (i.enrolled) "1" else "0", anyText(i.nodeBaseUrl),
            optText("recoverySecretHex", f.recoverySecretHex),
            lastEnteredText(f.lastEntered),
            f.ownTexts.entries.joinToString(",") { "${mapKey("ownTexts", it.key)}=${java.util.Base64.getEncoder().encodeToString(it.value.toByteArray(Charsets.UTF_8))}" },
            f.pairingCode?.let(::anyText) ?: "",
            f.pairingCertHex?.let(::anyText) ?: "",
            modeText(f.locationMode),
            if (f.locationPrecise) "1" else "0",
            stamp("locationStamp", f.locationStamp),
            coordText("locLastLat", f.locLastLat),
            coordText("locLastLon", f.locLastLon),
            stamp("locLastPublishedAt", f.locLastPublishedAt),
            stamp("watchStamp", f.watchStamp),
            f.parentInviteId?.let(::anyText) ?: "",
            stamp("parentInviteCreatedAt", f.parentInviteCreatedAt),
            MissedCallNotesCodec.encode(f.missedCalls),
            optText("tlsCertSha256", f.tlsCertSha256),
            if (f.hasJoinedLobbyOnce) "1" else "0",
            ClosedAnnouncementIds.encode(f.dismissedAnnouncementIds),
            f.kind.wire,
            optText("householdName", f.householdName),
            neighborhoodsText(f.neighborhoods),
        ).joinToString(SEP)
    }

    fun decode(line: String): Family = try {
        decodeStrict(line)
    } catch (e: FamilyStoreOpenException) {
        throw e
    } catch (e: FamilyCodecException) {
        throw FamilyStoreOpenException(FamilyStoreOpenException.BLOCKING_MESSAGE, e)
    }

    private fun decodeStrict(line: String): Family {
        val p = line.split(SEP)
        if (p.size < 10 || p.size > FIELD_COUNT) {
            malformed("record", "expected 10 to $FIELD_COUNT fields, found ${p.size}")
        }
        val identity = Identity(
            keyBytes("memberPubkey", p[0]), keyBytes("memberSecret", p[1]),
            keyBytes("devicePubkey", p[2]), keyBytes("deviceSecret", p[3]),
            textField("displayName", p[4]), textField("deviceLabel", p[5]),
            boolField("enrolled", p[6]), anyTextField("nodeBaseUrl", p[7]),
        )
        return Family(
            identity, optField(p, 8, "recoverySecretHex"), lastEntered(p.getOrNull(9) ?: ""), ownTexts(p.getOrNull(10)),
            optAnyTextField(p, 11, "pairingCode"), optAnyTextField(p, 12, "pairingCertHex"),
            locationMode = modeField(p.getOrNull(13)),
            locationPrecise = optBoolField("locationPrecise", p.getOrNull(14), true),
            locationStamp = stampField("locationStamp", p.getOrNull(15)),
            locLastLat = coordField("locLastLat", p.getOrNull(16)),
            locLastLon = coordField("locLastLon", p.getOrNull(17)),
            locLastPublishedAt = stampField("locLastPublishedAt", p.getOrNull(18)),
            watchStamp = stampField("watchStamp", p.getOrNull(19)),
            parentInviteId = optAnyTextField(p, 20, "parentInviteId"),
            parentInviteCreatedAt = stampField("parentInviteCreatedAt", p.getOrNull(21)),
            missedCalls = p.getOrNull(22)?.let { MissedCallNotesCodec.decode(it) } ?: mutableMapOf(),
            tlsCertSha256 = optField(p, 23, "tlsCertSha256"),
            hasJoinedLobbyOnce = optBoolField("hasJoinedLobbyOnce", p.getOrNull(24), false),
            dismissedAnnouncementIds = dismissedIdsField(p.getOrNull(25)),
            kind = kindField(p.getOrNull(26)),
            householdName = optField(p, 27, "householdName"),
            neighborhoods = neighborhoods(p.getOrNull(28)),
        )
    }

    /** Index 25; a plain value from before Dec 26 must still pass the separator check. */
    private fun dismissedIdsField(raw: String?): Set<String> {
        if (!raw.isNullOrEmpty() && !raw.startsWith(ClosedAnnouncementIds.PREFIX)) textField("dismissedAnnouncementId", raw)
        return try {
            ClosedAnnouncementIds.decode(raw)
        } catch (e: IllegalArgumentException) {
            malformed("dismissedAnnouncementId", e.message ?: "not valid")
        }
    }

    private fun lastEnteredText(entered: Map<String, Long>): String =
        entered.entries.joinToString(",") { "${mapKey("lastEntered", it.key)}=${stamp("lastEntered", it.value)}" }

    /** `;` between neighborhoods, `,` between their four fields, each base64 so a name may hold anything. */
    private fun neighborhoodsText(all: List<NeighborhoodMembership>): String? =
        all.takeIf { it.isNotEmpty() }?.joinToString(";") { n ->
            if (n.hoodBaseUrl.isEmpty()) malformed("neighborhoods", "address is empty")
            listOf(n.hoodBaseUrl, n.name.orEmpty(), lastEnteredText(n.lastEntered), ClosedAnnouncementIds.encode(n.dismissedAnnouncementIds))
                .joinToString(",") { java.util.Base64.getEncoder().encodeToString(it.toByteArray(Charsets.UTF_8)) }
        }

    private fun neighborhoods(raw: String?): List<NeighborhoodMembership> {
        if (raw.isNullOrEmpty()) return emptyList()
        val all = raw.split(";").map { entry ->
            val parts = entry.split(",").map {
                try { String(java.util.Base64.getDecoder().decode(it), Charsets.UTF_8) }
                catch (e: IllegalArgumentException) { malformed("neighborhoods", "entry is not valid base64") }
            }
            if (parts.size != 4 || parts[0].isEmpty()) malformed("neighborhoods", "malformed entry")
            val closed = try { ClosedAnnouncementIds.decode(parts[3]) } catch (e: IllegalArgumentException) { malformed("neighborhoods", "closed messages: ${e.message}") }
            NeighborhoodMembership(parts[0], parts[1].ifEmpty { null }, lastEntered(parts[2]), closed)
        }
        if (all.distinctBy { it.hoodBaseUrl }.size != all.size) malformed("neighborhoods", "duplicate address")
        return all
    }

    private fun malformed(field: String, detail: String): Nothing =
        throw FamilyCodecException("malformed family record field '$field': $detail")

    /**
     * The single owner of the free-text separator alphabet: `|` joins
     * fields and newline joins lines. [text] and [textField] enforce it in
     * both directions, and name ingress (see `householdNameAdmission` in
     * AppViewModel) defers to it, so a name admitted at ingress can always
     * be encoded and a decoded name can always be re-encoded.
     */
    fun isStorableText(value: String): Boolean =
        value.none { it == '|' || it == '\n' || it == '\r' }

    private fun text(field: String, value: String): String {
        if (!isStorableText(value)) {
            malformed(field, "contains a separator character")
        }
        return value
    }

    private fun textField(field: String, raw: String): String {
        if (!isStorableText(raw)) malformed(field, "contains a separator character")
        return raw
    }

    /**
     * Fields whose text comes from the box or a typed address, so it may
     * hold `|` or a line break. Plain text is written as it always was (an
     * older app still reads it); anything else, or text that itself starts
     * with "b64:", is written as "b64:" + base64.
     */
    private fun anyText(value: String): String =
        if (isStorableText(value) && !value.startsWith(ANY_TEXT_B64)) value
        else ANY_TEXT_B64 + java.util.Base64.getEncoder().encodeToString(value.toByteArray(Charsets.UTF_8))

    private fun anyTextField(field: String, raw: String): String {
        if (!raw.startsWith(ANY_TEXT_B64)) return textField(field, raw)
        return try {
            String(java.util.Base64.getDecoder().decode(raw.removePrefix(ANY_TEXT_B64)), Charsets.UTF_8)
        } catch (e: IllegalArgumentException) {
            malformed(field, "not valid base64")
        }
    }

    private fun optAnyTextField(p: List<String>, index: Int, field: String): String? =
        p.getOrNull(index)?.takeIf { it.isNotEmpty() }?.let { anyTextField(field, it) }

    private fun optText(field: String, value: String?): String =
        value?.let { text(field, it) } ?: ""

    private fun keyHex(field: String, bytes: ByteArray): String {
        if (bytes.isEmpty()) malformed(field, "key material is empty")
        return Hex.encode(bytes)
    }

    private fun stamp(field: String, value: Long): String {
        if (value < 0) malformed(field, "negative stamps cannot be stored")
        return value.toString()
    }

    private fun coordText(field: String, value: Double?): String {
        if (value == null) return ""
        if (!value.isFinite()) malformed(field, "non-finite coordinates cannot be stored")
        return value.toString()
    }

    private fun modeText(mode: String): String {
        if (mode !in LOCATION_MODES) malformed("locationMode", "unknown location mode")
        return mode
    }

    private fun mapKey(field: String, key: String): String {
        if (key.isEmpty() || key.any { it == ',' || it == '=' || it == '|' || it == '\n' || it == '\r' }) {
            malformed(field, "map key cannot be stored in the family record")
        }
        return key
    }

    private fun optField(p: List<String>, index: Int, field: String): String? =
        p.getOrNull(index)?.takeIf { it.isNotEmpty() }?.let { textField(field, it) }

    private fun keyBytes(field: String, raw: String): ByteArray {
        if (raw.isEmpty()) malformed(field, "key material is empty")
        return try {
            Hex.decode(raw)
        } catch (e: IllegalArgumentException) {
            malformed(field, "not valid hex")
        }
    }

    private fun boolField(field: String, raw: String): Boolean = when (raw) {
        "1" -> true
        "0" -> false
        else -> malformed(field, "expected 0 or 1")
    }

    private fun optBoolField(field: String, raw: String?, default: Boolean): Boolean =
        if (raw == null) default else boolField(field, raw)

    private fun stampField(field: String, raw: String?): Long {
        if (raw == null) return 0L
        val value = raw.toLongOrNull() ?: malformed(field, "not a valid long")
        if (value < 0) malformed(field, "negative stamps are malformed")
        return value
    }

    private fun coordField(field: String, raw: String?): Double? {
        if (raw.isNullOrEmpty()) return null
        val value = raw.toDoubleOrNull() ?: malformed(field, "not a valid number")
        if (!value.isFinite()) malformed(field, "non-finite coordinates are malformed")
        return value
    }

    private fun modeField(raw: String?): String {
        if (raw == null) return LocationModes.OFF
        if (raw !in LOCATION_MODES) malformed("locationMode", "unknown location mode")
        return raw
    }

    private fun kindField(raw: String?): FamilyKind {
        if (raw.isNullOrEmpty()) return FamilyKind.HOME
        return FamilyKind.entries.firstOrNull { it.wire == raw }
            ?: malformed("kind", "unknown family kind")
    }

    private fun lastEntered(raw: String): MutableMap<String, Long> {
        val out = mutableMapOf<String, Long>()
        if (raw.isEmpty()) return out
        for (entry in raw.split(",")) {
            val parts = entry.split("=", limit = 2)
            if (parts.size != 2 || parts[0].isEmpty()) malformed("lastEntered", "malformed entry")
            mapKey("lastEntered", parts[0])
            val value = parts[1].toLongOrNull() ?: malformed("lastEntered", "entry value is not a valid long")
            if (value < 0) malformed("lastEntered", "entry value is negative")
            if (out.put(parts[0], value) != null) malformed("lastEntered", "duplicate entry key")
        }
        return out
    }

    private fun ownTexts(raw: String?): MutableMap<String, String> {
        val out = mutableMapOf<String, String>()
        if (raw.isNullOrEmpty()) return out
        for (entry in raw.split(",")) {
            val parts = entry.split("=", limit = 2)
            if (parts.size != 2 || parts[0].isEmpty()) malformed("ownTexts", "malformed entry")
            mapKey("ownTexts", parts[0])
            val decoded = try {
                String(java.util.Base64.getDecoder().decode(parts[1]), Charsets.UTF_8)
            } catch (e: IllegalArgumentException) {
                malformed("ownTexts", "entry value is not valid base64")
            }
            if (out.put(parts[0], decoded) != null) malformed("ownTexts", "duplicate entry key")
        }
        return out
    }
}

/** What [PhoneModel] needs of the saved families; [FamilyStore] is the real one. */
interface FamilyStorage {
    fun loadAll(): List<Family>
    fun activeIndex(): Int
    fun enqueueSave(families: List<Family>, active: Int)
    fun clear()
}

/**
 * Multi-family store: all families encrypted under one Keystore AES-GCM
 * key (same scheme as K1 IdentityStore). Per-family state (keys, node URL,
 * last-entered, own group texts) never leaks across families.
 */
class FamilyStore(context: Context) : FamilyStorage {
    init { BoxMemory.open(context) }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val legacy = IdentityStore(context)

    /**
     * Opens the on-disk store. Absent store (fresh install, or after the
     * explicit clear) loads as an empty list. A present-but-unreadable
     * store — partial IV/ciphertext, decrypt failure, or any malformed
     * family line — throws [FamilyStoreOpenException]; no line is dropped
     * and no empty/partial substitute is returned.
     */
    override fun loadAll(): List<Family> {
        // Read-your-writes barrier: every previously enqueued save is visible
        // here, and a failed queued write surfaces instead of being lost.
        WRITER.flush()
        val plain = decrypt() ?: run {
            // Migrate K1 single identity, if present. A present-but-corrupt
            // legacy identity throws from IdentityStore.load() instead of
            // masquerading as "no identity yet".
            val id = legacy.load() ?: return emptyList()
            val f = listOf(Family(id, legacy.recoverySecretHex()))
            enqueueSave(f, 0); return f
        }
        if (plain.isBlank()) return emptyList()
        return plain.split("\n").filter { it.isNotBlank() }.map { FamilyLineCodec.decode(it) }
    }

    override fun activeIndex(): Int = prefs.getInt(KEY_ACTIVE, 0)

    /**
     * The only save path. The record is encoded (and thereby validated) on
     * the caller's thread, capturing call-time state exactly as a direct
     * save did; the encrypted blob is then written FIFO on the single
     * writer thread shared by every [FamilyStore] instance.
     */
    override fun enqueueSave(families: List<Family>, active: Int) {
        val plain = families.joinToString("\n") { FamilyLineCodec.encode(it) }
        WRITER.enqueue { writePlainNow(plain, active) }
    }

    /** Queued behind every pending save, so a save can never resurrect a cleared store. */
    override fun clear() {
        WRITER.enqueue {
            prefs.edit().clear().apply()
            legacy.clear()
        }
    }

    private fun writePlainNow(plain: String, active: Int) {
        val cipher = Cipher.getInstance(TRANSFORMATION); cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        prefs.edit().putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString(KEY_CT, Base64.encodeToString(cipher.doFinal(plain.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP))
            .putInt(KEY_ACTIVE, active).apply()
    }

    /** Null only when the store is absent (both halves missing). */
    private fun decrypt(): String? {
        val iv = prefs.getString(KEY_IV, null)
        val ct = prefs.getString(KEY_CT, null)
        if (iv == null && ct == null) return null
        if (iv == null || ct == null) throw FamilyStoreOpenException(
            FamilyStoreOpenException.BLOCKING_MESSAGE,
            IllegalStateException("family store is only partly saved (iv present=${iv != null}, ciphertext present=${ct != null})"),
        )
        return try {
            val c = Cipher.getInstance(TRANSFORMATION)
            c.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, Base64.decode(iv, Base64.DEFAULT)))
            String(c.doFinal(Base64.decode(ct, Base64.DEFAULT)), Charsets.UTF_8)
        } catch (e: Exception) {
            throw FamilyStoreOpenException(FamilyStoreOpenException.BLOCKING_MESSAGE, e)
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        return gen.generateKey()
    }

    companion object {
        /** Process-wide single writer shared by every FamilyStore instance. */
        private val WRITER = FamilyWriteQueue()
        private const val PREFS = "tinyweb_families"
        private const val KEY_IV = "iv"; private const val KEY_CT = "ct"; private const val KEY_ACTIVE = "active"
        private const val ALIAS = "tinyweb_identity_key"; private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
