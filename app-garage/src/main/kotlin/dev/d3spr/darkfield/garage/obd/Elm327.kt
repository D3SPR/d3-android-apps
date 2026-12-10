package dev.d3spr.darkfield.garage.obd

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/**
 * A byte pipe to the dongle: BLE GATT or a Classic RFCOMM socket. [read]
 * suspends until some bytes arrive; the ELM327 decides where a reply ends.
 */
interface Port {
    suspend fun write(data: ByteArray)
    suspend fun read(): ByteArray
    fun close()
}

class ElmException(message: String) : Exception(message)

/** What the adapter said about the car's bus, from ATDPN. */
data class Protocol(val number: Int, val name: String) {
    val isCan: Boolean get() = number in 6..9 || number in 0xA..0xC
    val is29Bit: Boolean get() = number == 7 || number == 9

    companion object {
        private val NAMES = mapOf(
            1 to "SAE J1850 PWM", 2 to "SAE J1850 VPW", 3 to "ISO 9141-2", 4 to "ISO 14230-4 KWP (5 baud)",
            5 to "ISO 14230-4 KWP (fast)", 6 to "ISO 15765-4 CAN 11-bit 500k", 7 to "ISO 15765-4 CAN 29-bit 500k",
            8 to "ISO 15765-4 CAN 11-bit 250k", 9 to "ISO 15765-4 CAN 29-bit 250k", 0xA to "SAE J1939 CAN",
        )

        /** "A6" (auto, found 6) or "6" → protocol 6. */
        fun fromDpn(reply: String): Protocol? {
            val code = reply.trim().removePrefix("A").takeIf { it.length == 1 } ?: return null
            val n = code.toIntOrNull(16) ?: return null
            if (n == 0) return null
            return Protocol(n, NAMES[n] ?: "protocol $n")
        }
    }
}

/**
 * An ELM327 (or clone) on the other end of a [Port]: AT setup, automatic
 * protocol search, and OBD requests whose replies come back as per-ECU
 * payloads. One request at a time; clones fall over if you pipeline.
 *
 * Written from the ELM327 datasheet; AndrOBD was a reference for the quirks.
 */
class Elm327(private val port: Port) {
    private val lock = Mutex()
    private val pending = StringBuilder()

    var version: String = ""
        private set
    var protocol: Protocol? = null
        private set

    /**
     * Reset and configure. Clones answer `?` to commands they don't know
     * (ATAT1 on the cheapest ones), so only ATZ, ATE0 and ATH1 must succeed.
     * The first 0100 triggers the protocol search, which can take seconds.
     */
    suspend fun init(): Protocol {
        val z = raw("ATZ", 5_000)
        version = z.lines().map { it.trim() }.lastOrNull { it.startsWith("ELM", ignoreCase = true) || it.startsWith("OBD", ignoreCase = true) }.orEmpty()
        expectOk("ATE0")
        runCatching { raw("ATL0") }
        runCatching { raw("ATS1") }
        expectOk("ATH1")
        runCatching { raw("ATAT1") }
        runCatching { raw("ATSP0") }
        val first = raw("0100", 20_000)
        if (Errors.of(first) == Errors.UNABLE) throw ElmException("UNABLE TO CONNECT · is the ignition on?")
        val dpn = raw("ATDPN")
        protocol = Protocol.fromDpn(cleanLines(dpn, "ATDPN").firstOrNull().orEmpty())
            ?: throw ElmException("no protocol (${cleanLines(first, "0100").joinToString(" ")})")
        return protocol!!
    }

    /** Battery voltage at the OBD port, read by the adapter itself: works with the engine off. */
    suspend fun voltage(): Double? {
        val reply = cleanLines(raw("ATRV"), "ATRV").firstOrNull() ?: return null
        return reply.removeSuffix("V").trim().toDoubleOrNull()
    }

    /**
     * Send an OBD request ("010C", "03", "0902") and return what each ECU
     * said, reassembled. Empty when the car has no answer (NO DATA).
     */
    suspend fun request(command: String, timeoutMs: Long = 4_000): Reply {
        val text = raw(command, timeoutMs)
        val lines = cleanLines(text, command)
        Errors.of(text)?.let { e ->
            if (e == Errors.NO_DATA) return Reply(command, emptyMap(), lines)
            throw ElmException(e.message)
        }
        val p = protocol ?: Protocol(6, "")
        return Reply(command, Frames.assemble(lines, p), lines)
    }

    /** A raw command, returning everything up to the `>` prompt. */
    suspend fun raw(command: String, timeoutMs: Long = 4_000): String = lock.withLock {
        pending.clear()
        port.write((command + "\r").encodeToByteArray())
        try {
            withTimeout(timeoutMs) {
                var end = pending.indexOf('>')
                while (end < 0) {
                    pending.append(port.read().decodeToString())
                    end = pending.indexOf('>')
                }
                pending.substring(0, end)
            }
        } catch (e: TimeoutCancellationException) {
            throw ElmException("no reply to $command")
        }
    }

    private suspend fun expectOk(command: String) {
        val r = raw(command)
        if (!r.contains("OK", ignoreCase = true)) throw ElmException("$command → ${r.trim()}")
    }

    fun close() = port.close()

    companion object {
        /** Reply lines without echoes, prompts, NULs, or the adapter's own chatter. */
        fun cleanLines(text: String, command: String): List<String> = text
            .replace("\u0000", "")
            .split('\r', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals(command, ignoreCase = true) }
            .map { it.removePrefix("SEARCHING...").trim() }
            .filter { it.isNotEmpty() && !it.startsWith("BUS INIT", ignoreCase = true) }
    }
}

/** An OBD request's answer: payload bytes per ECU (header), plus the raw lines for nerd mode. */
data class Reply(val command: String, val byEcu: Map<String, ByteArray>, val raw: List<String>) {
    val isEmpty: Boolean get() = byEcu.isEmpty()

    /** The engine ECU's payload, or whichever answered first. 7E8 is the ECM on 11-bit CAN. */
    val primary: ByteArray?
        get() = byEcu["7E8"] ?: byEcu["10"] ?: byEcu.values.firstOrNull()

    /** Data bytes after the response's mode (and PID, if [pidBytes]) echo, from the primary ECU. */
    fun data(pidBytes: Int = 1): ByteArray? {
        val p = primary ?: return null
        return if (p.size >= 1 + pidBytes) p.copyOfRange(1 + pidBytes, p.size) else null
    }
}

/** The adapter's error words, in plain language. */
enum class Errors(val word: String, val message: String) {
    NO_DATA("NO DATA", "no answer from the car"),
    UNABLE("UNABLE TO CONNECT", "couldn't find the car's bus · is the ignition on?"),
    CAN_ERROR("CAN ERROR", "CAN bus error · check the dongle is seated"),
    BUS_ERROR("BUS ERROR", "bus error"),
    BUS_BUSY("BUS BUSY", "bus busy"),
    STOPPED("STOPPED", "the adapter stopped mid-reply"),
    BUFFER_FULL("BUFFER FULL", "the adapter's buffer overflowed"),
    DATA_ERROR("DATA ERROR", "garbled reply"),
    RX_ERROR("<RX ERROR", "garbled reply"),
    FB_ERROR("FB ERROR", "feedback error · check the dongle"),
    LV_RESET("LV RESET", "low voltage reset"),
    UNKNOWN("?", "the adapter didn't understand");

    companion object {
        fun of(text: String): Errors? {
            val lines = text.replace("\u0000", "").split('\r', '\n').map { it.trim().uppercase() }.filter { it.isNotEmpty() }
            for (e in entries) if (e != UNKNOWN && lines.any { it.contains(e.word) }) return e
            return if (lines.any { it == "?" }) UNKNOWN else null
        }
    }
}
