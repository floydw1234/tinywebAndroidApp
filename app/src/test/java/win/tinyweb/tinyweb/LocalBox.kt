package win.tinyweb.tinyweb

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * A local HTTP server for tests: [answer] gives the JSON for a path, or
 * null for a 404; a [refusal] answers 403 unless it says otherwise. Each request is served on its own thread, so one answer
 * may be held back while others go through.
 */
class LocalBox(private val answer: (path: String) -> String?) {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val url = "http://127.0.0.1:${socket.localPort}"
    /** Every request so far, as `METHOD /path`. */
    val asked = CopyOnWriteArrayList<String>()
    /** Every body sent, with the path it went to. */
    val sent = CopyOnWriteArrayList<Pair<String, String>>()
    /** The same bodies as they came, for the ones that are not text. */
    val sentBytes = CopyOnWriteArrayList<Pair<String, ByteArray>>()
    /** Every request target, query included, as `METHOD /path?query`. */
    val targets = CopyOnWriteArrayList<String>()
    /** Raw bytes for a path (a protobuf list, say), asked before [answer]. */
    @Volatile var bytesAnswer: ((path: String) -> ByteArray?)? = null
    /** The same by the whole target, `/path?query`, asked first. */
    @Volatile var bytesForTarget: ((target: String) -> ByteArray?)? = null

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
        val body = ByteArray(length) { input.read().toByte() }
        val path = request[1].substringBefore('?')
        if (length > 0) { sent.add(path to String(body, Charsets.UTF_8)); sentBytes.add(path to body) }
        asked.add("${request[0]} $path")
        targets.add("${request[0]} ${request[1]}")
        (bytesForTarget?.invoke(request[1]) ?: bytesAnswer?.invoke(path))?.let { raw ->
            client.getOutputStream().apply {
                write("HTTP/1.1 200 OK\r\nContent-Type: application/x-protobuf\r\nContent-Length: ${raw.size}\r\nConnection: close\r\n\r\n".toByteArray())
                write(raw); flush()
            }
            return
        }
        val answer = answer(path)
        val refused = answer?.let { REFUSED.find(it)?.groupValues?.get(1) }
        val reply = answer?.replaceFirst(REFUSED, "")
        val bytes = (reply ?: """{"error":"not here"}""").toByteArray()
        client.getOutputStream().apply {
            write("HTTP/1.1 ${if (reply == null) "404 Not Found" else if (refused != null) "$refused Refused" else "200 OK"}\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
            write(bytes); flush()
        }
    }

    fun stop() = socket.close()

    companion object {
        private val REFUSED = Regex("^(4\\d\\d) ")

        /** The box's own answer to something this person may not do. */
        fun refusal(code: String, message: String, status: Int = 403) = """$status {"code":"$code","error":"$message"}"""
    }
}
