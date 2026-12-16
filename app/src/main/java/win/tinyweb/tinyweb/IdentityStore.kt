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
 * Identity storage: the identity record is serialized as hex fields in a
 * pipe-delimited string, encrypted with AES-256-GCM under a key held in
 * the Android Keystore, and stored in SharedPreferences. Private keys
 * therefore never sit in plaintext prefs; the Keystore key is
 * non-exportable. (K1 scope: no biometric gate, no per-key wrapping.)
 */
class IdentityStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun save(identity: Identity, recoverySecretHex: String?) {
        val plain = listOf(
            Hex.encode(identity.memberPubkey),
            Hex.encode(identity.memberSecret),
            Hex.encode(identity.devicePubkey),
            Hex.encode(identity.deviceSecret),
            identity.displayName,
            identity.deviceLabel,
            if (identity.enrolled) "1" else "0",
            identity.nodeBaseUrl,
            recoverySecretHex ?: "",
        ).joinToString(SEP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        prefs.edit()
            .putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString(KEY_CT, Base64.encodeToString(ct, Base64.NO_WRAP))
            .apply()
    }

    /**
     * Null only when no legacy identity was ever saved (both halves
     * missing). A present-but-unreadable legacy record throws
     * [FamilyStoreOpenException] — the same fatal class as the family
     * store — instead of looking like "no identity yet".
     */
    fun load(): Identity? {
        val ivB64 = prefs.getString(KEY_IV, null)
        val ctB64 = prefs.getString(KEY_CT, null)
        if (ivB64 == null && ctB64 == null) return null
        if (ivB64 == null || ctB64 == null) throw FamilyStoreOpenException(
            FamilyStoreOpenException.BLOCKING_MESSAGE,
            IllegalStateException("legacy identity is only partly saved (iv present=${ivB64 != null}, ciphertext present=${ctB64 != null})"),
        )
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE, getOrCreateKey(),
                GCMParameterSpec(128, Base64.decode(ivB64, Base64.DEFAULT)),
            )
            val plain = String(cipher.doFinal(Base64.decode(ctB64, Base64.DEFAULT)), Charsets.UTF_8)
            val parts = plain.split(SEP)
            if (parts.size < 8) throw FamilyStoreOpenException(
                FamilyStoreOpenException.BLOCKING_MESSAGE,
                IllegalArgumentException("legacy identity has ${parts.size} fields, expected at least 8"),
            )
            Identity(
                memberPubkey = Hex.decode(parts[0]),
                memberSecret = Hex.decode(parts[1]),
                devicePubkey = Hex.decode(parts[2]),
                deviceSecret = Hex.decode(parts[3]),
                displayName = parts[4],
                deviceLabel = parts[5],
                enrolled = parts[6] == "1",
                nodeBaseUrl = parts[7],
            )
        } catch (e: FamilyStoreOpenException) {
            throw e
        } catch (e: Exception) {
            throw FamilyStoreOpenException(FamilyStoreOpenException.BLOCKING_MESSAGE, e)
        }
    }

    fun recoverySecretHex(): String? {
        val ivB64 = prefs.getString(KEY_IV, null)
        val ctB64 = prefs.getString(KEY_CT, null)
        if (ivB64 == null && ctB64 == null) return null
        if (ivB64 == null || ctB64 == null) throw FamilyStoreOpenException(
            FamilyStoreOpenException.BLOCKING_MESSAGE,
            IllegalStateException("legacy identity is only partly saved (iv present=${ivB64 != null}, ciphertext present=${ctB64 != null})"),
        )
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE, getOrCreateKey(),
                GCMParameterSpec(128, Base64.decode(ivB64, Base64.DEFAULT)),
            )
            val plain = String(cipher.doFinal(Base64.decode(ctB64, Base64.DEFAULT)), Charsets.UTF_8)
            plain.split(SEP).getOrNull(8)?.takeIf { it.isNotEmpty() }
        } catch (e: FamilyStoreOpenException) {
            throw e
        } catch (e: Exception) {
            throw FamilyStoreOpenException(FamilyStoreOpenException.BLOCKING_MESSAGE, e)
        }
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    companion object {
        private const val PREFS = "tinyweb_identity"
        private const val KEY_IV = "iv"
        private const val KEY_CT = "ct"
        private const val ALIAS = "tinyweb_identity_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val SEP = "|"
    }
}
