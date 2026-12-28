package com.acoustix
import java.nio.ByteBuffer
import java.util.zip.CRC32

data class Packet(val type: Byte, val device: Int, val session: Short, val seq: Short, val payload: ByteArray = ByteArray(0), val ultra: Boolean = false) {
    fun encode(): ByteArray {
        require(payload.size <= MAX_PAYLOAD)
        val body = ByteBuffer.allocate(10 + payload.size).put(if (ultra) 2 else 1).put(type).putInt(device)
            .putShort(session).putShort(seq).put(payload).array()
        return body + ByteBuffer.allocate(4).putInt(crc(body, body.size)).array()
    }
    companion object {
        const val TEXT: Byte = 1
        const val ACK: Byte = 2
        const val HELLO: Byte = 3
        const val REPLY: Byte = 4
        const val MAX_PAYLOAD = 126
        private fun crc(b: ByteArray, n: Int) = CRC32().apply { update(b, 0, n) }.value.toInt()
        fun decode(b: ByteArray): Packet? {
            if (b.size !in 14..140 || b[0].toInt() !in 1..2) return null
            val n = b.size - 4
            if (ByteBuffer.wrap(b, n, 4).int != crc(b, n)) return null
            val s = ByteBuffer.wrap(b, 1, 9)
            return Packet(s.get(), s.int, s.short, s.short, b.copyOfRange(10, n), b[0].toInt() == 2)
        }
    }
}
