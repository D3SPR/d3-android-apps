package dev.d3spr.darkfield.garage.obd

/**
 * Mode 01 PIDs the garage reads. Values decode to SI (km/h, °C, kPa, g/s, %,
 * V); the UI converts to Jack's units. Formulas are SAE J1979 standard.
 */
data class Pid(
    val code: Int,
    /** Plain-language name, as the dashboard says it. */
    val name: String,
    /** SI unit of [decode]'s result. */
    val unit: String,
    val bytes: Int,
    /** The formula as nerd mode shows it. */
    val formula: String,
    val decode: (ByteArray) -> Double,
) {
    val command: String get() = "01%02X".format(code)
}

object Pids {
    private fun a(d: ByteArray) = d.u(0).toDouble()
    private fun ab(d: ByteArray) = (d.u(0) * 256 + d.u(1)).toDouble()

    val LOAD = Pid(0x04, "engine load", "%", 1, "A × 100 / 255") { a(it) * 100 / 255 }
    val COOLANT = Pid(0x05, "coolant", "°C", 1, "A − 40") { a(it) - 40 }
    val STFT = Pid(0x06, "short-term trim", "%", 1, "(A − 128) × 100 / 128") { (a(it) - 128) * 100 / 128 }
    val LTFT = Pid(0x07, "long-term trim", "%", 1, "(A − 128) × 100 / 128") { (a(it) - 128) * 100 / 128 }
    val MAP = Pid(0x0B, "manifold pressure", "kPa", 1, "A") { a(it) }
    val RPM = Pid(0x0C, "engine speed", "rpm", 2, "(256A + B) / 4") { ab(it) / 4 }
    val SPEED = Pid(0x0D, "speed", "km/h", 1, "A") { a(it) }
    val IAT = Pid(0x0F, "intake air", "°C", 1, "A − 40") { a(it) - 40 }
    val MAF = Pid(0x10, "airflow", "g/s", 2, "(256A + B) / 100") { ab(it) / 100 }
    val THROTTLE = Pid(0x11, "throttle", "%", 1, "A × 100 / 255") { a(it) * 100 / 255 }
    val RUNTIME = Pid(0x1F, "run time", "s", 2, "256A + B") { ab(it) }
    val MIL_DISTANCE = Pid(0x21, "driven with light on", "km", 2, "256A + B") { ab(it) }
    val FUEL = Pid(0x2F, "fuel level", "%", 1, "A × 100 / 255") { a(it) * 100 / 255 }
    val CLEARED_DISTANCE = Pid(0x31, "driven since clear", "km", 2, "256A + B") { ab(it) }
    val BARO = Pid(0x33, "outside pressure", "kPa", 1, "A") { a(it) }
    val MODULE_VOLTS = Pid(0x42, "module voltage", "V", 2, "(256A + B) / 1000") { ab(it) / 1000 }
    val AMBIENT = Pid(0x46, "outside air", "°C", 1, "A − 40") { a(it) - 40 }
    val ODOMETER = Pid(0xA6, "odometer", "km", 4, "(A·2²⁴ + B·2¹⁶ + C·2⁸ + D) / 10") {
        ((it.u(0).toLong() shl 24) or (it.u(1).toLong() shl 16) or (it.u(2).toLong() shl 8) or it.u(3).toLong()) / 10.0
    }

    val all = listOf(LOAD, COOLANT, STFT, LTFT, MAP, RPM, SPEED, IAT, MAF, THROTTLE, RUNTIME, MIL_DISTANCE, FUEL, CLEARED_DISTANCE, BARO, MODULE_VOLTS, AMBIENT, ODOMETER)
    private val byCode = all.associateBy { it.code }
    fun of(code: Int): Pid? = byCode[code]

    /** Decode a mode 01 reply's data bytes, or null if there aren't enough. */
    fun decode(pid: Pid, data: ByteArray?): Double? =
        if (data == null || data.size < pid.bytes) null else pid.decode(data)

    /**
     * The "which PIDs do you support" bitmaps: 0100, 0120, 0140 … each give
     * four bytes where the top bit of the first byte is PID base+1.
     */
    fun supported(base: Int, data: ByteArray): Set<Int> = buildSet {
        for (i in 0 until minOf(4, data.size)) for (bit in 0 until 8) {
            if (data.u(i) and (0x80 shr bit) != 0) add(base + i * 8 + bit + 1)
        }
    }

    /** Whether the bitmap at [base] says the next bitmap (base + 0x20) exists. */
    fun hasNext(base: Int, set: Set<Int>) = (base + 0x20) in set
}

/** How a reading sits, in a word and a tone. */
data class Verdict(val word: String, val tone: Tone)

enum class Tone { PLAIN, GOOD, WARN, DANGER }

/**
 * The plain words first: what each number means for the car, so the
 * dashboard reads "normal" before it reads "91 °C". Thresholds are
 * conservative general-purpose ones, not GM's.
 */
object Verdicts {
    fun coolant(c: Double) = when {
        c < 60 -> Verdict("warming up", Tone.PLAIN)
        c <= 104 -> Verdict("normal", Tone.GOOD)
        c <= 112 -> Verdict("running hot", Tone.WARN)
        else -> Verdict("overheating", Tone.DANGER)
    }

    /** Short + long term together: what the ECU is adding or removing to keep the mix right. */
    fun trims(total: Double) = when {
        total > 25 -> Verdict("very lean", Tone.DANGER)
        total > 10 -> Verdict("running lean", Tone.WARN)
        total < -25 -> Verdict("very rich", Tone.DANGER)
        total < -10 -> Verdict("running rich", Tone.WARN)
        else -> Verdict("normal", Tone.GOOD)
    }

    fun battery(volts: Double, running: Boolean) = if (running) when {
        volts > 15.0 -> Verdict("overcharging", Tone.DANGER)
        volts >= 13.5 -> Verdict("charging", Tone.GOOD)
        volts >= 13.2 -> Verdict("charging weakly", Tone.WARN)
        else -> Verdict("not charging", Tone.DANGER)
    } else when {
        volts >= 12.6 -> Verdict("healthy", Tone.GOOD)
        volts >= 12.2 -> Verdict("okay", Tone.PLAIN)
        volts >= 11.8 -> Verdict("low", Tone.WARN)
        else -> Verdict("flat", Tone.DANGER)
    }

    fun load(pct: Double) = when {
        pct < 30 -> Verdict("light", Tone.PLAIN)
        pct < 70 -> Verdict("moderate", Tone.PLAIN)
        else -> Verdict("heavy", Tone.WARN)
    }

    /** Manifold minus outside pressure: below zero is vacuum, above is the turbo pushing. */
    fun boost(kPa: Double) = when {
        kPa < -5 -> Verdict("vacuum", Tone.PLAIN)
        kPa < 5 -> Verdict("neutral", Tone.PLAIN)
        kPa < 150 -> Verdict("boosting", Tone.GOOD)
        else -> Verdict("overboost", Tone.DANGER)
    }

    fun fuel(pct: Double) = when {
        pct < 10 -> Verdict("nearly empty", Tone.DANGER)
        pct < 20 -> Verdict("low", Tone.WARN)
        else -> Verdict("", Tone.PLAIN)
    }

    fun intake(c: Double) = when {
        c > 70 -> Verdict("heat-soaked", Tone.WARN)
        else -> Verdict("", Tone.PLAIN)
    }

    fun rpm(rpm: Double) = when {
        rpm < 50 -> Verdict("off", Tone.PLAIN)
        rpm < 1000 -> Verdict("idling", Tone.PLAIN)
        rpm > 6000 -> Verdict("near redline", Tone.WARN)
        else -> Verdict("", Tone.PLAIN)
    }
}

/**
 * Fuel used from airflow, for the trip log when the car has no fuel rate PID:
 * a stoichiometric 14.7:1 air–fuel ratio and petrol at about 745 g/L.
 */
fun litresPerHourFromMaf(gramsPerSecond: Double): Double = gramsPerSecond / 14.7 / 745.0 * 3600.0
