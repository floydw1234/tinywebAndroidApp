package win.tinyweb.wire

import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap

/**
 * Finds a box by its `.local` name. Android before 12 doesn't look such
 * names up itself, so the phone asks the home network directly: one
 * multicast question, answered straight back to it by the box. Who answers
 * proves nothing; the certificate does.
 */
object LocalNames {
    private const val PORT = 5353
    private const val WAIT_MS = 700
    private val GROUP = byteArrayOf(224.toByte(), 0, 0, 251.toByte())

    private const val KEEP_MS = 60_000L
    private val found = ConcurrentHashMap<String, Pair<InetAddress, Long>>()

    /** [find], or what it found within the last minute: a page asks for many things at once. */
    fun recent(host: String): InetAddress {
        val now = System.currentTimeMillis()
        found[host]?.let { (address, at) -> if (now - at in 0..KEEP_MS) return address }
        return find(host)
    }

    fun isLocal(host: String): Boolean = host.lowercase().trimEnd('.').endsWith(".local")

    fun find(host: String): InetAddress = find(host, PORT)

    internal fun find(host: String, port: Int): InetAddress {
        DatagramSocket().use { socket ->
            val question = question(host)
            val buffer = ByteArray(1500)
            repeat(2) {
                try {
                    socket.send(DatagramPacket(question, question.size, InetAddress.getByAddress(GROUP), port))
                } catch (e: java.io.IOException) {
                    // No network that takes multicast: not at home.
                    throw UnknownHostException(host).apply { initCause(e) }
                }
                val until = System.nanoTime() + WAIT_MS * 1_000_000L
                while (true) {
                    val left = (until - System.nanoTime()) / 1_000_000L
                    if (left <= 0) break
                    socket.soTimeout = left.toInt().coerceAtLeast(1)
                    val packet = DatagramPacket(buffer, buffer.size)
                    try { socket.receive(packet) } catch (e: SocketTimeoutException) { break }
                    address(buffer.copyOf(packet.length), host)?.let {
                        found[host] = it to System.currentTimeMillis()
                        return it
                    }
                }
            }
        }
        throw UnknownHostException(host)
    }

    internal fun question(host: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0, 1, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        for (label in host.trimEnd('.').split('.')) {
            val bytes = label.toByteArray(Charsets.US_ASCII)
            require(bytes.size in 1..63) { "not a host name" }
            out.write(bytes.size); out.write(bytes)
        }
        out.write(byteArrayOf(0, 0, 1, 0, 1))
        return out.toByteArray()
    }

    /** The IPv4 address [answer] gives for [host], or null. */
    internal fun address(answer: ByteArray, host: String): InetAddress? = try {
        val at = Reader(answer)
        at.position = 4
        val questions = at.u16()
        val records = at.u16() + at.u16() + at.u16()
        repeat(questions) { at.name(); at.position += 4 }
        var found: InetAddress? = null
        repeat(records) {
            val name = at.name()
            val type = at.u16()
            at.position += 6
            val length = at.u16()
            if (found == null && type == 1 && length == 4 && name.equals(host.trimEnd('.'), ignoreCase = true)) {
                found = InetAddress.getByAddress(answer.copyOfRange(at.position, at.position + 4))
            }
            at.position += length
        }
        found
    } catch (e: IndexOutOfBoundsException) { null } catch (e: IllegalArgumentException) { null }

    private class Reader(val bytes: ByteArray) {
        var position = 0
        fun u8(): Int = bytes[position++].toInt() and 0xff
        fun u16(): Int = (u8() shl 8) or u8()

        fun name(): String {
            val labels = mutableListOf<String>()
            var end = -1
            var jumps = 0
            while (true) {
                val length = u8()
                if (length == 0) break
                if (length and 0xc0 == 0xc0) {
                    val to = ((length and 0x3f) shl 8) or u8()
                    if (end < 0) end = position
                    require(++jumps < 16) { "names in a loop" }
                    position = to
                } else {
                    labels += String(bytes.copyOfRange(position, position + length), Charsets.UTF_8)
                    position += length
                }
            }
            if (end >= 0) position = end
            return labels.joinToString(".")
        }
    }
}
