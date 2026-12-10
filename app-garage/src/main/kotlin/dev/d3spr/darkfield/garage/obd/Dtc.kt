package dev.d3spr.darkfield.garage.obd

/** Which list a code came from. */
enum class CodeKind(val mode: String, val word: String) {
    STORED("03", "stored"),
    PENDING("07", "pending"),
    PERMANENT("0A", "permanent"),
}

object Dtc {
    private val LETTERS = charArrayOf('P', 'C', 'B', 'U')

    /** Two bytes → "P0301". The top two bits pick the system, the rest are digits. */
    fun decode(a: Int, b: Int): String {
        val letter = LETTERS[(a shr 6) and 0x3]
        val first = (a shr 4) and 0x3
        return "%c%d%X%02X".format(letter, first, a and 0x0F, b)
    }

    /**
     * Codes from a mode 03/07/0A reply payload (mode byte first). CAN puts a
     * count byte after the mode; legacy buses don't, and pad with 00 00.
     */
    fun parse(payload: ByteArray, can: Boolean): List<String> {
        if (payload.isEmpty()) return emptyList()
        val start = if (can) 2 else 1
        val count = if (can && payload.size > 1) payload.u(1) else Int.MAX_VALUE
        val out = ArrayList<String>()
        var i = start
        while (i + 1 < payload.size && out.size < count) {
            val a = payload.u(i)
            val b = payload.u(i + 1)
            if (a != 0 || b != 0) out += decode(a, b)
            i += 2
        }
        return out.distinct()
    }

    /** Every ECU's codes, merged. */
    fun parse(reply: Reply, can: Boolean): List<String> =
        reply.byEcu.values.flatMap { parse(it, can) }.distinct()

    /** Rough area from a code's shape, for codes the book doesn't know. */
    fun area(code: String): String {
        if (code.length != 5) return "unknown"
        val system = when (code[0]) {
            'P' -> "engine & transmission"
            'C' -> "chassis"
            'B' -> "body"
            'U' -> "network"
            else -> return "unknown"
        }
        // P1xxx is the maker's own; for C, B and U it's 1xxx and 2xxx.
        val maker = if (code[1] == '1' || (code[0] != 'P' && code[1] == '2')) " · maker-specific" else ""
        if (code[0] != 'P') return system + maker
        val sub = when (code[2]) {
            '0', '1', '2' -> "fuel & air metering"
            '3' -> "ignition & misfire"
            '4' -> "emission controls"
            '5' -> "speed, idle & inputs"
            '6' -> "computer & outputs"
            '7', '8', '9' -> "transmission"
            'A', 'B', 'C' -> "hybrid"
            else -> "powertrain"
        }
        return "$sub$maker"
    }
}

object Vin {
    /** The VIN from a mode 09 PID 02 payload: the last 17 printable characters. */
    fun parse(payload: ByteArray?): String? {
        if (payload == null) return null
        val text = payload.map { (it.toInt() and 0xFF).toChar() }
            .filter { it in '0'..'9' || it in 'A'..'Z' }
            .joinToString("")
        return if (text.length >= 17) text.takeLast(17) else null
    }

    private const val YEAR_CODES = "ABCDEFGHJKLMNPRSTVWXY123456789"

    /** Model year from the 10th character; the 30-year cycle resolves to the latest year not past [now] + 1. */
    fun modelYear(vin: String, now: Int): Int? {
        if (vin.length != 17) return null
        val i = YEAR_CODES.indexOf(vin[9])
        if (i < 0) return null
        var year = 1980 + i
        while (year + 30 <= now + 1) year += 30
        return year
    }

    private val MAKERS = mapOf(
        "1G1" to "Chevrolet", "1GC" to "Chevrolet truck", "1G6" to "Cadillac", "1GT" to "GMC truck",
        "2G1" to "Chevrolet (Canada)", "3G1" to "Chevrolet (Mexico)", "KL1" to "Chevrolet (Korea)",
        "1FA" to "Ford", "1FT" to "Ford truck", "1HG" to "Honda", "JHM" to "Honda (Japan)",
        "1N4" to "Nissan", "JN1" to "Nissan (Japan)", "4T1" to "Toyota", "JTD" to "Toyota (Japan)",
        "1C4" to "Chrysler/Jeep", "1J4" to "Jeep", "WVW" to "Volkswagen", "WBA" to "BMW",
        "KMH" to "Hyundai", "KNA" to "Kia", "JM1" to "Mazda", "JF1" to "Subaru",
    )

    fun maker(vin: String): String? = MAKERS[vin.take(3)]
}
