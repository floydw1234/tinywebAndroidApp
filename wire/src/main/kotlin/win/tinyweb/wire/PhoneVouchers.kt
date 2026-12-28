package win.tinyweb.wire

/**
 * What a box returns to show whose phone a device key is: signatures this
 * phone checks itself (rust `devices/voucher.rs`), so a phone the box made up
 * gets no keys and a call can't come in someone else's name.
 */
data class PhoneVoucher(
    /** Hex of the phone's [DeviceCertificate], signed by its member. */
    val certHex: String,
    /** For a phone brought back from a backup file: the backup key that signed the certificate in the member's place. */
    val blessedByHex: String? = null,
    /** The member's own signature over that backup key, while they keep it. */
    val backup: Backup? = null,
) {
    data class Backup(val updatedAt: Long, val signatureHex: String)

    enum class Standing {
        /** The member signed for this phone. */
        SIGNED,

        /** Brought back from a backup the member no longer keeps: nothing here says it is false, or true. */
        UNPROVEN,

        /** Not this member's phone, whatever the box says. */
        REFUSED,
    }

    fun standing(member: ByteArray, device: ByteArray, nowSeconds: Long): Standing = try {
        val cert = DeviceCertificate.parse(Hex.decode(certHex))
        val blessedBy = blessedByHex?.let(Hex::decode)
        when {
            !cert.memberPubkey.contentEquals(member) || !cert.devicePubkey.contentEquals(device) -> Standing.REFUSED
            cert.expiresAt != 0L && nowSeconds >= cert.expiresAt -> Standing.REFUSED
            blessedBy == null -> {
                val digest = Digests.deviceCertDigest(member, device, cert.label, cert.issuedAt, cert.expiresAt)
                if (Crypto.ed25519Verify(cert.signature, digest, member)) Standing.SIGNED else Standing.REFUSED
            }
            !Crypto.ed25519Verify(cert.signature, Digests.backupBlessingDigest(member, device, cert.label, cert.issuedAt), blessedBy) -> Standing.REFUSED
            backup == null -> Standing.UNPROVEN
            Crypto.ed25519Verify(
                Hex.decode(backup.signatureHex), Digests.backupRegistrationDigest(member, blessedBy, backup.updatedAt), member,
            ) -> Standing.SIGNED
            else -> Standing.REFUSED
        }
    } catch (e: Exception) {
        // Not hex, not a certificate, a key of the wrong size.
        Standing.REFUSED
    }

    companion object {
        /** The voucher under [key] of [json] itself, or null when the box sent none. */
        fun parse(json: String, key: String): PhoneVoucher? {
            val own = Capabilities.ownObject(json, key) ?: return null
            return PhoneVoucher(
                NodeClient.extractJsonString(own, "cert").orEmpty(),
                NodeClient.extractJsonString(own, "blessed_by"),
                Capabilities.ownObject(own, "backup")?.let {
                    Backup(NodeClient.extractJsonLong(it, "updated_at") ?: 0L, NodeClient.extractJsonString(it, "signature").orEmpty())
                },
            )
        }
    }
}

/**
 * Whether this family's box has ever shown a voucher. A box from before
 * Dec 28 2026 has none, and is believed as before; once a box has shown one,
 * one that is missing is missing on purpose and counts as refused.
 */
interface BoxVouching {
    var seen: Boolean

    /** Remembered for as long as one [NodeClient] is. */
    class ForNow : BoxVouching {
        @Volatile override var seen: Boolean = false
    }
}

object GenuinePhones {
    /** [listed] without the phones their member never signed for; the members those were listed under are kept as [ShareRecipientSet.refused]. */
    fun sort(listed: ShareRecipientSet, vouching: BoxVouching, nowSeconds: Long): ShareRecipientSet {
        if (listed.vouchers.isNotEmpty()) vouching.seen = true
        val (theirs, madeUp) = listed.devices.partition { phone ->
            val voucher = listed.vouchers[phone] ?: return@partition !vouching.seen
            isTheirs(voucher, phone.first, phone.second, nowSeconds)
        }
        return listed.copy(devices = theirs, vouchers = emptyMap(), refused = madeUp.map { it.first.lowercase() }.distinct())
    }

    /** The signals their caller really signed, to [me]. */
    fun sort(signals: List<CallSignalRow>, me: ByteArray, vouching: BoxVouching, nowSeconds: Long): List<CallSignalRow> {
        if (signals.any { it.recordHex != null }) vouching.seen = true
        return signals.filter { isGenuine(it, me, vouching.seen, nowSeconds) }
    }

    /**
     * Whether the box returned this signal as its caller's phone signed it:
     * who is calling, what is in it and that the phone is theirs all rest on
     * signatures. It may be addressed to another phone of [me]'s: the box
     * gives a person's calls to every phone of theirs, and any may answer.
     */
    private fun isGenuine(row: CallSignalRow, me: ByteArray, boxVouches: Boolean, nowSeconds: Long): Boolean {
        val hex = row.recordHex ?: return !boxVouches
        return try {
            val record = CallSignal.parse(Hex.decode(hex))
            Crypto.ed25519Verify(record.signature, Digests.callSignalDigest(record), record.fromDevicePubkey) &&
                record.toMemberPubkey.contentEquals(me) &&
                Hex.encode(record.callId).equals(row.callIdHex, ignoreCase = true) &&
                record.kind == row.kind &&
                Hex.encode(record.fromMemberPubkey).equals(row.fromMemberHex, ignoreCase = true) &&
                Hex.encode(record.fromDevicePubkey).equals(row.fromDeviceHex, ignoreCase = true) &&
                record.mediaFingerprint == row.mediaFingerprint &&
                record.payload == row.payload &&
                record.createdAt == row.createdAt &&
                row.fromVoucher != null && isTheirs(row.fromVoucher, row.fromMemberHex, row.fromDeviceHex, nowSeconds)
        } catch (e: Exception) {
            false
        }
    }

    private fun isTheirs(voucher: PhoneVoucher, memberHex: String, deviceHex: String, nowSeconds: Long): Boolean = try {
        voucher.standing(Hex.decode(memberHex), Hex.decode(deviceHex), nowSeconds) != PhoneVoucher.Standing.REFUSED
    } catch (e: Exception) {
        false
    }
}
