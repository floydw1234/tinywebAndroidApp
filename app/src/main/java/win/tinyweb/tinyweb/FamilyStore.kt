package win.tinyweb.tinyweb

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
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
 */
class FamilyStoreOpenException(message: String = BLOCKING_MESSAGE, cause: Throwable? = null) :
    Exception(message, cause) {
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
    /** House intercom: the dismissed announcement id for this family (device-only; absent = none). */
    val dismissedAnnouncementId: String? = null,
    /** Where this family's dataset lives; defaults to its own box (see [FamilyKind]). */
    val kind: FamilyKind = FamilyKind.HOME,
    /** Node-side household name from `GET /household/config`, cached per family for the switcher. */
    val householdName: String? = null,
) {
    val id: String get() = identity.memberHex()

    /** List caption for non-home families; null for home families (iOS kindCaption). */
    val kindCaption: String? get() = kind.kindCaption

    /** Trimmed household name, or null when the box has none (it sends `""` until set). */
    val displayHouseholdName: String? get() = householdName?.trim()?.takeIf { it.isNotEmpty() }

    /** Switcher title: the household name when known, else this member's display name. */
    val switcherTitle: String get() = displayHouseholdName ?: identity.displayName
}

/**
 * One family's positional persisted line (fields joined by `|`, parsed by
 * index with defaults for trailing fields). Extracted from [FamilyStore] so
 * the format can be unit-tested without the Android Keystore; no field may
 * contain `|` or a newline. The dismissed announcement id owns index 25,
 * kind index 26 and the cached household name index 27: lines without
 * them load with the defaults, and saves always write all three.
 *
 * Absence tolerance is exactly one case: an index beyond the line (an
 * older build never wrote that field) loads with its default. A present
 * field must be in the domain [encode] writes — longs parse, coordinates
 * are finite doubles (empty still encodes null), booleans are `0`/`1`,
 * and every `lastEntered`/`ownTexts` sub-entry has both halves — or the
 * open fails with [FamilyStoreOpenException]. The one designed exception
 * is [FamilyKind], whose tolerant decode is its own tested contract.
 */
object FamilyLineCodec {
    private const val SEP = "|"

    fun encode(f: Family): String {
        val i = f.identity
        return listOf(
            Hex.encode(i.memberPubkey), Hex.encode(i.memberSecret), Hex.encode(i.devicePubkey), Hex.encode(i.deviceSecret),
            i.displayName, i.deviceLabel, if (i.enrolled) "1" else "0", i.nodeBaseUrl,
            f.recoverySecretHex ?: "", f.lastEntered.entries.joinToString(",") { "${it.key}=${it.value}" },
            f.ownTexts.entries.joinToString(",") { "${it.key}=${java.util.Base64.getEncoder().encodeToString(it.value.toByteArray(Charsets.UTF_8))}" },
            f.pairingCode ?: "",
            f.pairingCertHex ?: "",
            f.locationMode,
            if (f.locationPrecise) "1" else "0",
            f.locationStamp.toString(),
            f.locLastLat?.toString() ?: "",
            f.locLastLon?.toString() ?: "",
            f.locLastPublishedAt.toString(),
            f.watchStamp.toString(),
            f.parentInviteId ?: "",
            f.parentInviteCreatedAt.toString(),
            MissedCallNotesCodec.encode(f.missedCalls),
            f.tlsCertSha256 ?: "",
            if (f.hasJoinedLobbyOnce) "1" else "0",
            f.dismissedAnnouncementId ?: "",
            f.kind.wire,
            f.householdName ?: "",
        ).joinToString(SEP)
    }

    fun decode(line: String): Family {
        val p = line.split(SEP)
        if (p.size < 10) throw FamilyStoreOpenException(
            FamilyStoreOpenException.BLOCKING_MESSAGE,
            IllegalArgumentException("family line has ${p.size} fields, expected at least 10"),
        )
        return try {
        val identity = Identity(Hex.decode(p[0]), Hex.decode(p[1]), Hex.decode(p[2]), Hex.decode(p[3]), p[4], p[5], presentBool(p, 6, "enrolled", false), p[7])
        val last = parseLastEntered(p[9])
        val own = parseOwnTexts(p.getOrNull(10) ?: "")
        return Family(
            identity, p[8].takeIf { it.isNotEmpty() }, last, own,
            p.getOrNull(11)?.takeIf { it.isNotEmpty() }, p.getOrNull(12)?.takeIf { it.isNotEmpty() },
            locationMode = p.getOrNull(13)?.takeIf { it.isNotEmpty() } ?: LocationModes.OFF,
            locationPrecise = presentBool(p, 14, "locationPrecise", true),
            locationStamp = presentLong(p, 15, "locationStamp"),
            locLastLat = presentDoubleOrNull(p, 16, "locLastLat"),
            locLastLon = presentDoubleOrNull(p, 17, "locLastLon"),
            locLastPublishedAt = presentLong(p, 18, "locLastPublishedAt"),
            watchStamp = presentLong(p, 19, "watchStamp"),
            parentInviteId = p.getOrNull(20)?.takeIf { it.isNotEmpty() },
            parentInviteCreatedAt = presentLong(p, 21, "parentInviteCreatedAt"),
            missedCalls = MissedCallNotesCodec.decode(p.getOrNull(22) ?: ""),
            tlsCertSha256 = p.getOrNull(23)?.takeIf { it.isNotEmpty() },
            hasJoinedLobbyOnce = presentBool(p, 24, "hasJoinedLobbyOnce", false),
            dismissedAnnouncementId = p.getOrNull(25)?.takeIf { it.isNotEmpty() },
            kind = FamilyKind.fromWire(p.getOrNull(26)),
            householdName = p.getOrNull(27)?.takeIf { it.isNotEmpty() },
        )
        } catch (e: FamilyStoreOpenException) {
            throw e
        } catch (e: Exception) {
            throw FamilyStoreOpenException(FamilyStoreOpenException.BLOCKING_MESSAGE, e)
        }
    }

    /** A present-but-malformed field fails the open (wrapped as fatal by [decode]). */
    private fun malformed(field: String, value: String): IllegalArgumentException =
        IllegalArgumentException("malformed family line field $field: ${value.take(40)}")

    /** Absent index (older line) loads 0; a present field must parse as a long. */
    private fun presentLong(p: List<String>, index: Int, field: String): Long {
        val raw = p.getOrNull(index) ?: return 0L
        return raw.toLongOrNull() ?: throw malformed(field, raw)
    }

    /** Absent index or empty (how [encode] writes null) loads null; a present value must be a finite double. */
    private fun presentDoubleOrNull(p: List<String>, index: Int, field: String): Double? {
        val raw = p.getOrNull(index) ?: return null
        if (raw.isEmpty()) return null
        val value = raw.toDoubleOrNull() ?: throw malformed(field, raw)
        if (!value.isFinite()) throw malformed(field, raw)
        return value
    }

    /** Absent index loads [absentDefault]; a present field must be exactly `0` or `1`. */
    private fun presentBool(p: List<String>, index: Int, field: String, absentDefault: Boolean): Boolean =
        when (p.getOrNull(index)) {
            null -> absentDefault
            "0" -> false
            "1" -> true
            else -> throw malformed(field, p[index])
        }

    /** Every `key=long` entry must have both halves; no entry is skipped or defaulted. */
    private fun parseLastEntered(raw: String): MutableMap<String, Long> {
        val out = mutableMapOf<String, Long>()
        if (raw.isEmpty()) return out
        raw.split(",").forEach { entry ->
            val parts = entry.split("=")
            if (parts.size != 2 || parts[0].isEmpty()) throw malformed("lastEntered", entry)
            out[parts[0]] = parts[1].toLongOrNull() ?: throw malformed("lastEntered", entry)
        }
        return out
    }

    /** Every `key=base64` entry must have a key and valid Base64; no entry is skipped. */
    private fun parseOwnTexts(raw: String): MutableMap<String, String> {
        val out = mutableMapOf<String, String>()
        if (raw.isEmpty()) return out
        raw.split(",").forEach { entry ->
            val eq = entry.indexOf('=')
            if (eq <= 0) throw malformed("ownTexts", entry)
            out[entry.substring(0, eq)] = String(java.util.Base64.getDecoder().decode(entry.substring(eq + 1)), Charsets.UTF_8)
        }
        return out
    }
}

/**
 * Multi-family store: all families encrypted under one Keystore AES-GCM
 * key (same scheme as K1 IdentityStore). Per-family state (keys, node URL,
 * last-entered, own group texts) never leaks across families.
 */
class FamilyStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val legacy = IdentityStore(context)

    /**
     * Opens the on-disk store. Absent store (fresh install, or after the
     * explicit clear) loads as an empty list. A present-but-unreadable
     * store — partial IV/ciphertext, decrypt failure, or any malformed
     * family line — throws [FamilyStoreOpenException]; no line is dropped
     * and no empty/partial substitute is returned.
     */
    fun loadAll(): List<Family> {
        val plain = decrypt() ?: run {
            // Migrate K1 single identity, if present. A present-but-corrupt
            // legacy identity throws from IdentityStore.load() instead of
            // masquerading as "no identity yet".
            val id = legacy.load() ?: return emptyList()
            val f = listOf(Family(id, legacy.recoverySecretHex()))
            saveAll(f, 0); return f
        }
        if (plain.isBlank()) return emptyList()
        return plain.split("\n").filter { it.isNotBlank() }.map { FamilyLineCodec.decode(it) }
    }

    fun activeIndex(): Int = prefs.getInt(KEY_ACTIVE, 0)

    fun saveAll(families: List<Family>, active: Int) {
        val plain = families.joinToString("\n") { FamilyLineCodec.encode(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION); cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        prefs.edit().putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString(KEY_CT, Base64.encodeToString(cipher.doFinal(plain.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP))
            .putInt(KEY_ACTIVE, active).apply()
    }

    fun clear() { prefs.edit().clear().apply(); legacy.clear() }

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
        private const val PREFS = "tinyweb_families"
        private const val KEY_IV = "iv"; private const val KEY_CT = "ct"; private const val KEY_ACTIVE = "active"
        private const val ALIAS = "tinyweb_identity_key"; private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
