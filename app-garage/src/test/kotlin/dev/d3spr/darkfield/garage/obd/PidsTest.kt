package dev.d3spr.darkfield.garage.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PidsTest {
    private fun bytes(vararg b: Int) = b.map { it.toByte() }.toByteArray()

    @Test fun `formulas match the J1979 examples`() {
        assertEquals(1726.0, Pids.decode(Pids.RPM, bytes(0x1A, 0xF8))!!, 0.001)
        assertEquals(83.0, Pids.decode(Pids.COOLANT, bytes(0x7B))!!, 0.001)
        assertEquals(50.0, Pids.decode(Pids.SPEED, bytes(0x32))!!, 0.001)
        assertEquals(-3.125, Pids.decode(Pids.STFT, bytes(0x7C))!!, 0.001)
        assertEquals(100.0, Pids.decode(Pids.THROTTLE, bytes(0xFF))!!, 0.001)
        assertEquals(14.2, Pids.decode(Pids.MODULE_VOLTS, bytes(0x37, 0x78))!!, 0.001)
        assertEquals(123456.7, Pids.decode(Pids.ODOMETER, bytes(0x00, 0x12, 0xD6, 0x87))!!, 0.001)
    }

    @Test fun `short data decodes to nothing`() {
        assertNull(Pids.decode(Pids.RPM, bytes(0x1A)))
        assertNull(Pids.decode(Pids.RPM, null))
    }

    @Test fun `supported bitmap counts from base plus one`() {
        val set = Pids.supported(0x00, bytes(0x80, 0x00, 0x00, 0x01))
        assertEquals(setOf(0x01, 0x20), set)
        assertTrue(Pids.hasNext(0x00, set))
        assertFalse(Pids.hasNext(0x20, Pids.supported(0x20, bytes(0x80, 0, 0, 0))))
    }

    @Test fun `every pid is findable by code`() {
        Pids.all.forEach { assertEquals(it, Pids.of(it.code)) }
    }
}
