package dev.d3spr.darkfield.garage.obd

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FramesTest {
    private val can11 = Protocol(6, "")
    private fun bytes(vararg b: Int) = b.map { it.toByte() }.toByteArray()

    @Test fun `single CAN frame drops header, PCI and padding`() {
        val out = Frames.assemble(listOf("7E8 03 41 0D 32 AA AA AA AA"), can11)
        assertArrayEquals(bytes(0x41, 0x0D, 0x32), out["7E8"])
    }

    @Test fun `multi-frame VIN reassembles in order`() {
        val lines = listOf(
            "7E8 10 14 49 02 01 31 47 31",
            "7E8 21 50 43 35 53 42 38 43",
            "7E8 22 37 31 32 33 34 35 36",
        )
        val payload = Frames.assemble(lines, can11)["7E8"]
        assertEquals(20, payload?.size)
        assertEquals("1G1PC5SB8C7123456", Vin.parse(payload))
    }

    @Test fun `each ECU gets its own payload`() {
        val out = Frames.assemble(listOf("7E8 06 41 00 BE 3F A8 13", "7E9 06 41 00 98 18 80 01"), can11)
        assertEquals(setOf("7E8", "7E9"), out.keys)
        assertArrayEquals(bytes(0x41, 0x00, 0x98, 0x18, 0x80, 0x01), out["7E9"])
    }

    @Test fun `29-bit headers name the ECU by the last header byte`() {
        val out = Frames.assemble(listOf("18 DA F1 10 03 41 0D 32"), Protocol(7, ""))
        assertArrayEquals(bytes(0x41, 0x0D, 0x32), out["10"])
    }

    @Test fun `clones that ignore spaces-on still parse`() {
        val out = Frames.assemble(listOf("7E803410D32"), can11)
        assertArrayEquals(bytes(0x41, 0x0D, 0x32), out["7E8"])
    }

    @Test fun `legacy frames drop three header bytes and the checksum`() {
        val out = Frames.assemble(listOf("48 6B 10 41 0D 32 C4"), Protocol(3, ""))
        assertArrayEquals(bytes(0x41, 0x0D, 0x32), out["10"])
    }

    @Test fun `words aren't frames`() {
        assertTrue(Frames.assemble(listOf("NO DATA", "STOPPED"), can11).isEmpty())
    }

    @Test fun `reply data skips mode and pid echo from the engine ECU`() {
        val reply = Reply("010D", mapOf("7E9" to bytes(0x41, 0x0D, 0x10), "7E8" to bytes(0x41, 0x0D, 0x32)), emptyList())
        assertArrayEquals(bytes(0x32), reply.data())
        assertNull(Reply("010D", mapOf("7E8" to bytes(0x41)), emptyList()).data())
    }

    @Test fun `protocol from ATDPN`() {
        assertEquals(6, Protocol.fromDpn("A6")?.number)
        assertEquals(true, Protocol.fromDpn("6")?.isCan)
        assertEquals(true, Protocol.fromDpn("A9")?.is29Bit)
        assertNull(Protocol.fromDpn("0"))
        assertNull(Protocol.fromDpn("?"))
    }
}
