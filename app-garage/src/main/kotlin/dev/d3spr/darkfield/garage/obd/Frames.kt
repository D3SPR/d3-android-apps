package dev.d3spr.darkfield.garage.obd

/**
 * Turns the ELM327's header-on reply lines into one payload per ECU.
 *
 * CAN (ATH1): `7E8 06 41 0D 32 AA AA AA` is header, ISO-TP PCI byte, data.
 * A PCI of 0x0N is a single frame of N bytes; 0x1N LL starts a multi-frame
 * reply of 0xNLL bytes, and 0x2N lines carry the rest in order. 29-bit
 * headers print as four bytes (`18 DA F1 10`) and the ECU is the last one.
 *
 * Legacy buses (J1850, ISO 9141, KWP): `48 6B 10 41 0D 32 C4` is three header
 * bytes, data, then a checksum. Multi-line replies are joined per ECU.
 */
object Frames {
    private const val HEX = "0123456789ABCDEFabcdef"

    fun assemble(lines: List<String>, protocol: Protocol): Map<String, ByteArray> {
        val frames = lines.mapNotNull { parseLine(it) }
        if (frames.isEmpty()) return emptyMap()
        return if (protocol.isCan || frames.first().first.length == 3) assembleCan(frames, protocol.is29Bit) else assembleLegacy(frames)
    }

    /** "7E8 06 41 0D" → ("7E8", [06 41 0D]). Lines that aren't hex are dropped. */
    private fun parseLine(line: String): Pair<String, List<Int>>? {
        val tokens = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty() || tokens.any { t -> t.any { it !in HEX } }) return null
        // Some clones run with spaces off whatever we ask: re-split a solid hex string.
        val split = if (tokens.size == 1 && tokens[0].length > 3) {
            val s = tokens[0]
            val head = if (s.length % 2 == 1) listOf(s.take(3)) else emptyList()
            head + s.drop(head.sumOf { it.length }).chunked(2)
        } else tokens
        return split.first() to split.drop(1).map { it.toInt(16) }
    }

    private fun assembleCan(frames: List<Pair<String, List<Int>>>, is29: Boolean): Map<String, ByteArray> {
        class Building(var expected: Int, val bytes: MutableList<Int>)
        val out = LinkedHashMap<String, Building>()
        for ((h, rest) in frames) {
            // 11-bit: header is one 3-char token. 29-bit: it's this token plus the next three.
            val (ecu, body) = if (h.length == 3 && !is29) h to rest
            else if (rest.size >= 3) "%02X".format(rest[2]) to rest.drop(3)
            else continue
            if (body.isEmpty()) continue
            val pci = body[0]
            when (pci shr 4) {
                0x0 -> {
                    val n = pci and 0x0F
                    out[ecu] = Building(n, body.drop(1).take(n).toMutableList())
                }
                0x1 -> {
                    if (body.size < 2) continue
                    val n = ((pci and 0x0F) shl 8) or body[1]
                    out[ecu] = Building(n, body.drop(2).toMutableList())
                }
                0x2 -> out[ecu]?.let { b -> b.bytes += body.drop(1) }
            }
        }
        return out.mapValues { (_, b) -> b.bytes.take(b.expected).map { it.toByte() }.toByteArray() }
            .filterValues { it.isNotEmpty() }
    }

    private fun assembleLegacy(frames: List<Pair<String, List<Int>>>): Map<String, ByteArray> {
        val out = LinkedHashMap<String, MutableList<Int>>()
        for ((_, rest) in frames) {
            // header token + two more header bytes, then data, then checksum
            if (rest.size < 4) continue
            val ecu = "%02X".format(rest[1])
            val data = rest.drop(2).dropLast(1)
            val have = out[ecu]
            if (have == null) {
                out[ecu] = data.toMutableList()
            } else {
                // Repeated replies echo the mode (43 ...), and mode 09 also its PID and a line counter.
                val skip = when (data.firstOrNull()) {
                    0x49 -> 3
                    else -> 1
                }
                have += data.drop(skip)
            }
        }
        return out.mapValues { (_, v) -> v.map { it.toByte() }.toByteArray() }
    }
}

/** Unsigned byte at [i]. */
fun ByteArray.u(i: Int): Int = this[i].toInt() and 0xFF

fun ByteArray.hex(): String = joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
