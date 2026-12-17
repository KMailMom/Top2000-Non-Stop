package nl.top2000.radio2skipper.cast

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream

/**
 * Lightweight, zero-dependency protobuf codec for Google Cast V2 (CASTV2) CastMessage frames.
 *
 * Wire schema (extensions.api.cast_channel.CastMessage):
 *   1: protocol_version (varint, 0 = CASTV2_1_0)
 *   2: source_id        (string)
 *   3: destination_id   (string)
 *   4: namespace        (string)
 *   5: payload_type     (varint, 0 = STRING, 1 = BINARY)
 *   6: payload_utf8     (string)
 *   7: payload_binary   (bytes)
 */
data class CastMessage(
    val sourceId: String,
    val destinationId: String,
    val namespace: String,
    val payloadUtf8: String,
    val protocolVersion: Int = 0,
    val payloadType: Int = 0,
)

object CastMessageCodec {

    fun encode(msg: CastMessage): ByteArray {
        val out = ByteArrayOutputStream(msg.payloadUtf8.length + 96)
        writeVarintField(out, 1, msg.protocolVersion)
        writeStringField(out, 2, msg.sourceId)
        writeStringField(out, 3, msg.destinationId)
        writeStringField(out, 4, msg.namespace)
        writeVarintField(out, 5, msg.payloadType)
        if (msg.payloadType == 0) {
            writeStringField(out, 6, msg.payloadUtf8)
        }
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray): CastMessage {
        var protocolVersion = 0
        var sourceId = ""
        var destinationId = ""
        var namespace = ""
        var payloadType = 0
        var payloadUtf8 = ""

        var pos = 0
        val len = bytes.size
        while (pos < len) {
            val (tag, nextAfterTag) = readVarint(bytes, pos)
            pos = nextAfterTag
            val fieldNum = (tag ushr 3).toInt()
            val wireType = (tag and 0x07L).toInt()
            when (wireType) {
                0 -> {
                    val (v, nextPos) = readVarint(bytes, pos)
                    pos = nextPos
                    when (fieldNum) {
                        1 -> protocolVersion = v.toInt()
                        5 -> payloadType = v.toInt()
                    }
                }
                2 -> {
                    val (sizeLong, nextPos) = readVarint(bytes, pos)
                    val size = sizeLong.toInt()
                    if (size < 0 || nextPos + size > len) {
                        throw IllegalArgumentException("Invalid length-delimited field size=$size")
                    }
                    val str = if (fieldNum in listOf(2, 3, 4, 6)) {
                        String(bytes, nextPos, size, Charsets.UTF_8)
                    } else ""
                    pos = nextPos + size
                    when (fieldNum) {
                        2 -> sourceId = str
                        3 -> destinationId = str
                        4 -> namespace = str
                        6 -> payloadUtf8 = str
                    }
                }
                1 -> pos += 8
                5 -> pos += 4
                else -> throw IllegalArgumentException("Unsupported protobuf wireType=$wireType")
            }
        }

        return CastMessage(
            sourceId = sourceId,
            destinationId = destinationId,
            namespace = namespace,
            payloadUtf8 = payloadUtf8,
            protocolVersion = protocolVersion,
            payloadType = payloadType,
        )
    }

    fun writeFramed(output: OutputStream, msg: CastMessage) {
        val payload = encode(msg)
        val dos = DataOutputStream(output)
        dos.writeInt(payload.size)
        dos.write(payload)
        dos.flush()
    }

    fun readFramed(input: InputStream): CastMessage? {
        val dis = DataInputStream(input)
        val frameLen = try {
            dis.readInt()
        } catch (_: EOFException) {
            return null
        }
        if (frameLen <= 0 || frameLen > 1024 * 1024) {
            throw IllegalArgumentException("Invalid CASTV2 frame length: $frameLen")
        }
        val buf = ByteArray(frameLen)
        dis.readFully(buf)
        return decode(buf)
    }

    private fun writeVarintField(out: ByteArrayOutputStream, fieldNum: Int, value: Int) {
        writeVarint(out, ((fieldNum shl 3) or 0).toLong())
        writeVarint(out, value.toLong() and 0xFFFFFFFFL)
    }

    private fun writeStringField(out: ByteArrayOutputStream, fieldNum: Int, value: String) {
        val utf8 = value.toByteArray(Charsets.UTF_8)
        writeVarint(out, ((fieldNum shl 3) or 2).toLong())
        writeVarint(out, utf8.size.toLong())
        out.write(utf8)
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while (true) {
            if ((v and 0x7FL.inv()) == 0L) {
                out.write(v.toInt())
                return
            }
            out.write(((v and 0x7FL) or 0x80L).toInt())
            v = v ushr 7
        }
    }

    private fun readVarint(bytes: ByteArray, start: Int): Pair<Long, Int> {
        var pos = start
        var result = 0L
        var shift = 0
        while (pos < bytes.size && shift < 64) {
            val b = bytes[pos++].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) return result to pos
            shift += 7
        }
        throw IllegalArgumentException("Truncated protobuf varint")
    }
}
