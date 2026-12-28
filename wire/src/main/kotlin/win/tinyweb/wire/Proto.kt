package win.tinyweb.wire

import java.io.ByteArrayOutputStream

/** Minimal protobuf writer/reader for the TinyWeb wire format (proto3). */
object ProtoWriter {
    fun varint(value: Long): ByteArray {
        var v = value
        val out = ByteArrayOutputStream()
        while (true) {
            val b = (v and 0x7FL).toInt()
            v = v ushr 7
            if (v == 0L) {
                out.write(b)
                break
            } else {
                out.write(b or 0x80)
            }
        }
        return out.toByteArray()
    }

    fun tag(field: Int, wireType: Int): ByteArray = varint(((field shl 3) or wireType).toLong())

    fun bytesField(field: Int, data: ByteArray): ByteArray {
        if (data.isEmpty()) return ByteArray(0)
        val out = ByteArrayOutputStream()
        out.write(tag(field, 2))
        out.write(varint(data.size.toLong()))
        out.write(data)
        return out.toByteArray()
    }

    /** A message field, written even when the message holds nothing: that it is there says something. */
    fun messageField(field: Int, message: ByteArray): ByteArray =
        tag(field, 2) + varint(message.size.toLong()) + message

    fun stringField(field: Int, s: String): ByteArray = bytesField(field, s.toByteArray(Charsets.UTF_8))

    fun varintField(field: Int, value: Long): ByteArray {
        if (value == 0L) return ByteArray(0)
        val out = ByteArrayOutputStream()
        out.write(tag(field, 0))
        out.write(varint(value))
        return out.toByteArray()
    }

    fun boolField(field: Int, value: Boolean): ByteArray = if (!value) ByteArray(0) else varintField(field, 1L)

    fun fixed64Field(field: Int, value: Long): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag(field, 1))
        for (i in 0 until 8) out.write(((value shr (8 * i)) and 0xFF).toInt())
        return out.toByteArray()
    }

    fun doubleField(field: Int, value: Double): ByteArray =
        if (value == 0.0) ByteArray(0) else fixed64Field(field, java.lang.Double.doubleToRawLongBits(value))

    fun concat(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (p in parts) out.write(p)
        return out.toByteArray()
    }
}

class ProtoReader(private val buf: ByteArray) {
    private var pos = 0
    val hasRemaining: Boolean get() = pos < buf.size

    private fun readVarint(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            require(pos < buf.size) { "truncated varint" }
            val b = buf[pos++].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) break
            shift += 7
            require(shift < 64) { "varint too long" }
        }
        return result
    }

    /** Returns (fieldNumber, wireType) or null at end. */
    fun nextTag(): Pair<Int, Int>? {
        if (pos >= buf.size) return null
        val v = readVarint()
        return ((v shr 3).toInt() to (v and 7L).toInt())
    }

    fun readVarintValue(): Long = readVarint()

    fun readBytes(): ByteArray {
        val len = readVarintValue().toInt()
        require(len >= 0 && pos + len <= buf.size) { "truncated bytes field" }
        val out = buf.copyOfRange(pos, pos + len)
        pos += len
        return out
    }

    fun readFixed64(): Long {
        require(pos + 8 <= buf.size) { "truncated fixed64" }
        var v = 0L
        for (i in 0 until 8) v = v or ((buf[pos + i].toLong() and 0xFF) shl (8 * i))
        pos += 8
        return v
    }

    fun skip(wireType: Int) {
        when (wireType) {
            0 -> readVarint()
            1 -> { pos += 8; require(pos <= buf.size) }
            2 -> { val len = readVarintValue().toInt(); pos += len; require(pos <= buf.size) }
            5 -> { pos += 4; require(pos <= buf.size) }
            else -> throw IllegalArgumentException("unsupported wire type $wireType")
        }
    }
}
