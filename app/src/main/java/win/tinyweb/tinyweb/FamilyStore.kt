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
) {
    val id: String get() = identity.memberHex()
}

/**
 * Multi-family store: all families encrypted under one Keystore AES-GCM
 * key (same scheme as K1 IdentityStore). Per-family state (keys, node URL,
 * last-entered, own group texts) never leaks across families.
 */
class FamilyStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val legacy = IdentityStore(context)

    fun loadAll(): List<Family> {
        val plain = decrypt() ?: run {
            // Migrate K1 single identity, if present.
            val id = legacy.load() ?: return emptyList()
            val f = listOf(Family(id, legacy.recoverySecretHex()))
            saveAll(f, 0); return f
        }
        if (plain.isBlank()) return emptyList()
        return plain.split("\n").filter { it.isNotBlank() }.mapNotNull { line ->
            val p = line.split(SEP); if (p.size < 10) return@mapNotNull null
            val identity = Identity(Hex.decode(p[0]), Hex.decode(p[1]), Hex.decode(p[2]), Hex.decode(p[3]), p[4], p[5], p[6] == "1", p[7])
            val last = mutableMapOf<String, Long>()
            if (p[9].isNotEmpty()) p[9].split(",").forEach { kv -> val kvp = kv.split("="); if (kvp.size == 2) last[kvp[0]] = kvp[1].toLongOrNull() ?: 0L }
            val own = mutableMapOf<String, String>()
            if (p.size > 10 && p[10].isNotEmpty()) p[10].split(",").forEach { kv -> val kvp = kv.split("=", limit = 2); if (kvp.size == 2) own[kvp[0]] = String(Base64.decode(kvp[1], Base64.NO_WRAP), Charsets.UTF_8) }
            Family(
                identity, p[8].takeIf { it.isNotEmpty() }, last, own,
                p.getOrNull(11)?.takeIf { it.isNotEmpty() }, p.getOrNull(12)?.takeIf { it.isNotEmpty() },
                locationMode = p.getOrNull(13)?.takeIf { it.isNotEmpty() } ?: LocationModes.OFF,
                locationPrecise = p.getOrNull(14) != "0",
                locationStamp = p.getOrNull(15)?.toLongOrNull() ?: 0L,
                locLastLat = p.getOrNull(16)?.toDoubleOrNull(),
                locLastLon = p.getOrNull(17)?.toDoubleOrNull(),
                locLastPublishedAt = p.getOrNull(18)?.toLongOrNull() ?: 0L,
                watchStamp = p.getOrNull(19)?.toLongOrNull() ?: 0L,
                parentInviteId = p.getOrNull(20)?.takeIf { it.isNotEmpty() },
                parentInviteCreatedAt = p.getOrNull(21)?.toLongOrNull() ?: 0L,
                missedCalls = MissedCallNotesCodec.decode(p.getOrNull(22) ?: ""),
                tlsCertSha256 = p.getOrNull(23)?.takeIf { it.isNotEmpty() },
                hasJoinedLobbyOnce = p.getOrNull(24) == "1",
                dismissedAnnouncementId = p.getOrNull(25)?.takeIf { it.isNotEmpty() },
            )
        }
    }

    fun activeIndex(): Int = prefs.getInt(KEY_ACTIVE, 0)

    fun saveAll(families: List<Family>, active: Int) {
        val plain = families.joinToString("\n") { f ->
            val i = f.identity
            listOf(
                Hex.encode(i.memberPubkey), Hex.encode(i.memberSecret), Hex.encode(i.devicePubkey), Hex.encode(i.deviceSecret),
                i.displayName, i.deviceLabel, if (i.enrolled) "1" else "0", i.nodeBaseUrl,
                f.recoverySecretHex ?: "", f.lastEntered.entries.joinToString(",") { "${it.key}=${it.value}" },
                f.ownTexts.entries.joinToString(",") { "${it.key}=${Base64.encodeToString(it.value.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)}" },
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
            ).joinToString(SEP)
        }
        val cipher = Cipher.getInstance(TRANSFORMATION); cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        prefs.edit().putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString(KEY_CT, Base64.encodeToString(cipher.doFinal(plain.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP))
            .putInt(KEY_ACTIVE, active).apply()
    }

    fun clear() { prefs.edit().clear().apply(); legacy.clear() }

    private fun decrypt(): String? {
        val iv = prefs.getString(KEY_IV, null) ?: return null
        val ct = prefs.getString(KEY_CT, null) ?: return null
        return try {
            val c = Cipher.getInstance(TRANSFORMATION)
            c.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, Base64.decode(iv, Base64.DEFAULT)))
            String(c.doFinal(Base64.decode(ct, Base64.DEFAULT)), Charsets.UTF_8)
        } catch (e: Exception) { null }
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
        private const val SEP = "|"
    }
}
