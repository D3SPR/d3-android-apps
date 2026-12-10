package dev.d3spr.darkfield.garage.obd

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Plays an ELM327: replies by command, dribbled out a few bytes at a time like BLE notifications. */
private class FakePort(private val script: Map<String, String>) : Port {
    val sent = mutableListOf<String>()
    private val incoming = Channel<ByteArray>(Channel.UNLIMITED)

    override suspend fun write(data: ByteArray) {
        val command = data.decodeToString().removeSuffix("\r")
        sent += command
        val reply = script[command] ?: return // silence: a dongle that's gone away
        reply.chunked(5).forEach { incoming.send(it.encodeToByteArray()) }
    }

    override suspend fun read(): ByteArray = incoming.receive()
    override fun close() {}
}

class Elm327Test {
    private val cruze = mapOf(
        "ATZ" to "\r\rELM327 v1.5\r\r>",
        "ATE0" to "ATE0\rOK\r\r>",
        "ATL0" to "OK\r\r>",
        "ATS1" to "OK\r\r>",
        "ATH1" to "OK\r\r>",
        "ATAT1" to "?\r\r>",
        "ATSP0" to "OK\r\r>",
        "0100" to "SEARCHING...\r7E8 06 41 00 BE 3F A8 13 \r\r>",
        "ATDPN" to "A6\r\r>",
        "ATRV" to "12.6V\r\r>",
        "010C" to "7E8 04 41 0C 1A F8 \r\r>",
        "0105" to "NO DATA\r\r>",
        "03" to "7E8 06 43 02 01 71 03 00 \r\r>",
        "04" to "CAN ERROR\r\r>",
    )

    @Test fun `init finds the protocol and shrugs off unknown AT commands`() = runBlocking {
        val port = FakePort(cruze)
        val elm = Elm327(port)
        val p = elm.init()
        assertEquals(6, p.number)
        assertEquals("ELM327 v1.5", elm.version)
        assertEquals(listOf("ATZ", "ATE0", "ATL0", "ATS1", "ATH1", "ATAT1", "ATSP0", "0100", "ATDPN"), port.sent)
    }

    @Test fun `requests decode through the frame assembler`() = runBlocking {
        val elm = Elm327(FakePort(cruze)).apply { init() }
        assertEquals(1726.0, Pids.decode(Pids.RPM, elm.request("010C").data())!!, 0.001)
        assertTrue(elm.request("0105").isEmpty)
        assertEquals(listOf("P0171", "P0300"), Dtc.parse(elm.request("03"), can = true))
        assertEquals(12.6, elm.voltage()!!, 0.001)
    }

    @Test fun `adapter errors become plain words`() = runBlocking {
        val elm = Elm327(FakePort(cruze)).apply { init() }
        try {
            elm.request("04")
            fail("CAN ERROR should throw")
        } catch (e: ElmException) {
            assertTrue(e.message!!.contains("CAN"))
        }
    }

    @Test fun `ignition off says so`() = runBlocking {
        val elm = Elm327(FakePort(cruze + ("0100" to "SEARCHING...\rUNABLE TO CONNECT\r\r>")))
        try {
            elm.init()
            fail("should not connect")
        } catch (e: ElmException) {
            assertTrue(e.message!!.contains("ignition"))
        }
    }

    @Test fun `a silent dongle times out instead of hanging`() = runBlocking {
        val elm = Elm327(FakePort(emptyMap()))
        try {
            elm.raw("ATZ", 100)
            fail("should time out")
        } catch (e: ElmException) {
            assertEquals("no reply to ATZ", e.message)
        }
    }

    @Test fun `echoes and searching chatter are cleaned`() {
        assertEquals(listOf("7E8 03 41 0D 32"), Elm327.cleanLines("010D\r\u0000SEARCHING...\r7E8 03 41 0D 32\r\r", "010D"))
        assertEquals(Errors.UNKNOWN, Errors.of("?\r\r"))
        assertEquals(null, Errors.of("7E8 03 41 0D 32"))
    }
}
