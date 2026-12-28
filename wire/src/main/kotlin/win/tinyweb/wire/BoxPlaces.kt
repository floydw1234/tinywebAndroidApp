package win.tinyweb.wire

import java.net.MalformedURLException
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Where a family's box says it is, signed by the box (`GET /box/address`).
 *
 * A family is its box's key, not its address: a phone keeps the newest of
 * these and uses a place only once the box has proved itself there. The
 * box's own certificate comes from here and nowhere else; the one saved
 * while joining is often that of a tunnel in front of the box.
 */
data class BoxPlaces(
    val boxKeyHex: String,
    /** The address the founder set, or null until one does. */
    val address: String?,
    /** The box's name on the home network, or null on a box without one. */
    val local: String?,
    /** The box's own certificate. */
    val tlsCertSha256: String,
    val updatedAt: Long,
) {
    /**
     * [said] if it should replace this: the same box, speaking later. A
     * different key is never taken, whatever it says.
     */
    fun after(said: BoxPlaces): BoxPlaces? =
        said.takeIf { it.boxKeyHex == boxKeyHex && it.updatedAt > updatedAt }

    /** One line of text for the family's record. */
    fun stored(): String = listOf(boxKeyHex, address.orEmpty(), local.orEmpty(), tlsCertSha256, "$updatedAt").joinToString(" ")

    companion object {
        /** On every answer of a box that can say where it is: its key. A hint, never proof. */
        const val HEADER: String = "X-Tinyweb-Box"
        const val PATH: String = "/box/address"

        private val DOMAIN = "TWBOXPLACE\u0000".toByteArray(Charsets.UTF_8)
        private val HEX64 = Regex("[0-9a-f]{64}")

        /** What the box signs (box: boxaddress.rs `Places::digest`). */
        fun digest(p: BoxPlaces): ByteArray = Crypto.sha256(
            DOMAIN + Hex.decode(p.boxKeyHex) +
                ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(p.updatedAt).array() +
                Crypto.sha256(p.address.orEmpty().toByteArray(Charsets.UTF_8)) +
                Crypto.sha256(p.local.orEmpty().toByteArray(Charsets.UTF_8)) +
                Hex.decode(p.tlsCertSha256),
        )

        /** What a box said, or null unless the key it names signed exactly this. */
        fun verified(json: String): BoxPlaces? {
            fun text(key: String) = NodeClient.extractJsonString(json, key)
            val places = checked(
                text("box_key"), text("address"), text("local"), text("tls_cert_sha256"),
                NodeClient.extractJsonLong(json, "updated_at"),
            ) ?: return null
            val signature = try { Hex.decode(text("signature").orEmpty()) } catch (e: IllegalArgumentException) { return null }
            return places.takeIf { Crypto.ed25519Verify(signature, digest(it), Hex.decode(it.boxKeyHex)) }
        }

        /** Reads [stored]; null for anything else. */
        fun fromStored(line: String): BoxPlaces? {
            val p = line.split(" ")
            if (p.size != 5) return null
            return checked(p[0], p[1], p[2], p[3], p[4].toLongOrNull())
        }

        private fun checked(key: String?, address: String?, local: String?, cert: String?, at: Long?): BoxPlaces? {
            if (key == null || cert == null || at == null || at < 0) return null
            if (!HEX64.matches(key) || !HEX64.matches(cert)) return null
            val places = listOf(address, local).map { it?.ifEmpty { null } }
            if (places.any { it != null && !BoxBase.isUsable(it) }) return null
            return BoxPlaces(key, places[0], places[1], cert, at)
        }
    }
}

/** A family's stored address taken apart: the box, and the family or neighborhood on it. */
object BoxBase {
    /** The box: without the `/d/<name>` of a family or neighborhood on it, and without `/api`, which a box takes off itself. */
    fun box(base: String): String =
        base.trim().trimEnd('/').let { it.removeSuffix(dataset(it)) }.removeSuffix("/api")

    /** `/d/<name>`, or empty for the box's own family. */
    fun dataset(base: String): String =
        try { NodeClient.datasetPath(base) } catch (e: MalformedURLException) { "" }

    /** An https address a phone can call, short and without anything that could be read two ways. */
    fun isUsable(address: String): Boolean {
        if (address.length > 255 || address.any { it <= ' ' || it > '~' || it in "|\"\\<>" }) return false
        val uri = try { URI(address) } catch (e: Exception) { return false }
        return uri.scheme == "https" && !uri.host.isNullOrEmpty() && uri.rawUserInfo == null &&
            uri.rawQuery == null && uri.rawFragment == null && dataset(address).isEmpty()
    }
}
