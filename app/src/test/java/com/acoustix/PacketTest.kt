package com.acoustix
import org.junit.Assert.*
import org.junit.Test

class PacketTest {
    @Test fun roundTripAndCorruption() {
        val b = Packet(Packet.TEXT, 7, 2, 3, "hi".toByteArray()).encode()
        assertEquals("hi", String(Packet.decode(b)!!.payload))
        b[10] = 0
        assertNull(Packet.decode(b))
    }
}
