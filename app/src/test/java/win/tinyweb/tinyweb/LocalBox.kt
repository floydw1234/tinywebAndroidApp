package win.tinyweb.tinyweb

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * A local HTTP server for tests: [answer] gives the JSON for a path, or
 * null for a 404. Each request is served on its own thread, so one answer
 * may be held back while others go through.
 */
class LocalBox(private val answer: (path: String) -> String?) {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val url = "http://127.0.0.1:${socket.localPort}"
    /** Every request so far, as `METHOD /path`. */
    val asked = CopyOnWriteArrayList<String>()
    /** Every body sent, with the path it went to. */
    val sent = CopyOnWriteArrayList<Pair<String, String>>()
    /** Every request target, query included, as `METHOD /path?query`. */
    val targets = CopyOnWriteArrayList<String>()

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (e: Exception) { return@thread }
                thread(isDaemon = true) { try { client.use(::serve) } catch (e: Exception) { } }
            }
        }
    }

    private fun serve(client: Socket) {
        val input = client.getInputStream().buffered()
        fun line(): String {
            val out = StringBuilder()
            while (true) {
                val c = input.read()
                if (c < 0 || c == '\n'.code) return out.toString().trimEnd('\r')
                out.append(c.toChar())
            }
        }
        val request = line().split(" ")
        if (request.size < 2) return
        var length = 0
        while (true) {
            val header = line()
            if (header.isEmpty()) break
            if (header.startsWith("content-length:", ignoreCase = true)) length = header.substringAfter(":").trim().toInt()
        }
        val sentBytes = ByteArray(length) { input.read().toByte() }
        val path = request[1].substringBefore('?')
        if (length > 0) sent.add(path to String(sentBytes, Charsets.UTF_8))
        asked.add("${request[0]} $path")
        targets.add("${request[0]} ${request[1]}")
        val body = answer(path)
        val bytes = (body ?: """{"error":"not here"}""").toByteArray()
        client.getOutputStream().apply {
            write("HTTP/1.1 ${if (body == null) "404 Not Found" else "200 OK"}\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
            write(bytes); flush()
        }
    }

    fun stop() = socket.close()
}
