package dev.d3spr.darkfield.garage.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DtcTest {
    private fun bytes(vararg b: Int) = b.map { it.toByte() }.toByteArray()

    @Test fun `two bytes decode to a code`() {
        assertEquals("P0133", Dtc.decode(0x01, 0x33))
        assertEquals("P0301", Dtc.decode(0x03, 0x01))
        assertEquals("U0100", Dtc.decode(0xC1, 0x00))
        assertEquals("C1234", Dtc.decode(0x52, 0x34))
        assertEquals("B2AF0", Dtc.decode(0xAA, 0xF0))
    }

    @Test fun `CAN replies carry a count`() {
        assertEquals(listOf("P0133", "P0301"), Dtc.parse(bytes(0x43, 0x02, 0x01, 0x33, 0x03, 0x01), can = true))
        assertTrue(Dtc.parse(bytes(0x43, 0x00), can = true).isEmpty())
    }

    @Test fun `legacy replies pad with zeros`() {
        assertEquals(listOf("P0133"), Dtc.parse(bytes(0x43, 0x01, 0x33, 0x00, 0x00, 0x00, 0x00), can = false))
    }

    @Test fun `codes from several ECUs merge without repeats`() {
        val reply = Reply("03", mapOf("7E8" to bytes(0x43, 0x01, 0x01, 0x71), "7E9" to bytes(0x43, 0x02, 0x01, 0x71, 0x07, 0x00)), emptyList())
        assertEquals(listOf("P0171", "P0700"), Dtc.parse(reply, can = true))
    }

    @Test fun `area reads the code's shape`() {
        assertEquals("ignition & misfire", Dtc.area("P0301"))
        assertEquals("fuel & air metering · maker-specific", Dtc.area("P1101"))
        assertEquals("network", Dtc.area("U0100"))
        assertEquals("body · maker-specific", Dtc.area("B2AF0"))
        assertEquals("unknown", Dtc.area("X"))
    }

    @Test fun `vin model year and maker`() {
        val vin = "1G1PC5SB8C7123456"
        assertEquals(2012, Vin.modelYear(vin, 2026))
        assertEquals(1982, Vin.modelYear(vin, 2000))
        assertEquals("Chevrolet", Vin.maker(vin))
        assertNull(Vin.modelYear("short", 2026))
        assertNull(Vin.parse(bytes(0x49, 0x02, 0x01, 0x31)))
    }
}
