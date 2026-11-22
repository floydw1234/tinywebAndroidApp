package win.tinyweb.wire

/** This device's identity: a member keypair and a device keypair (both Ed25519, 32-byte seeds). */
data class Identity(
    val memberPubkey: ByteArray,
    val memberSecret: ByteArray,
    val devicePubkey: ByteArray,
    val deviceSecret: ByteArray,
    val displayName: String,
    val deviceLabel: String,
    val enrolled: Boolean = false,
    val nodeBaseUrl: String = "",
) {
    fun memberHex(): String = Hex.encode(memberPubkey)
    fun deviceHex(): String = Hex.encode(devicePubkey)

    /** Member-signed device certificate (never expires, like the other clients' default). */
    fun deviceCertificate(nowSeconds: Long): DeviceCertificate {
        val digest = Digests.deviceCertDigest(memberPubkey, devicePubkey, deviceLabel, nowSeconds, 0L)
        val signature = Crypto.ed25519Sign(digest, memberSecret)
        return DeviceCertificate(memberPubkey, devicePubkey, deviceLabel, nowSeconds, 0L, signature)
    }

    /** Signed-request headers signed with the MEMBER key (TWREQUEST). */
    fun signedHeaders(
        method: String, path: String, query: String, timestampSeconds: Long,
        body: ByteArray = ByteArray(0),
    ): Map<String, String> {
        val ts = timestampSeconds.toString()
        val digest = Digests.requestDigest(method, path, query, ts, memberPubkey, body)
        val sig = Crypto.ed25519Sign(digest, memberSecret)
        return mapOf(
            "X-User-Pubkey" to Hex.encode(memberPubkey),
            "X-Signature" to Hex.encode(sig),
            "X-Timestamp" to ts,
        )
    }

    companion object {
        fun generate(displayName: String, deviceLabel: String = "android"): Identity {
            val (memberPub, memberSec) = Crypto.generateEd25519Keypair()
            val (devicePub, deviceSec) = Crypto.generateEd25519Keypair()
            return Identity(memberPub, memberSec, devicePub, deviceSec, displayName, deviceLabel)
        }

        fun verifyDeviceCertificate(cert: DeviceCertificate): Boolean {
            if (cert.memberPubkey.size != 32 || cert.devicePubkey.size != 32 || cert.signature.size != 64) return false
            val digest = Digests.deviceCertDigest(
                cert.memberPubkey, cert.devicePubkey, cert.label, cert.issuedAt, cert.expiresAt,
            )
            return Crypto.ed25519Verify(cert.signature, digest, cert.memberPubkey)
        }
    }
}
