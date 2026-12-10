package dev.d3spr.darkfield.garage.data

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

const val KM_PER_MI = 1.609344
const val L_PER_GAL = 3.785411784

/** Numbers in Jack's units. OBD values arrive in SI; the log is in miles and gallons. */
class Fmt(val units: Units, private val currency: String = "$") {

    fun distanceUnit() = if (units.distance == DistanceUnit.MI) "mi" else "km"
    fun volumeUnit() = if (units.volume == VolumeUnit.GAL) "gal" else "L"
    fun speedUnit() = if (units.distance == DistanceUnit.MI) "mph" else "km/h"
    fun tempUnit() = if (units.temp == TempUnit.C) "°C" else "°F"
    fun pressureUnit() = when (units.pressure) { PressureUnit.PSI -> "psi"; PressureUnit.KPA -> "kPa"; PressureUnit.BAR -> "bar" }
    fun economyUnit() = if (units.distance == DistanceUnit.MI) "mpg" else "L/100km"

    /** Miles → shown distance number. */
    fun miles(mi: Double) = if (units.distance == DistanceUnit.MI) mi else mi * KM_PER_MI
    /** Shown distance number → miles. */
    fun toMiles(v: Double) = if (units.distance == DistanceUnit.MI) v else v / KM_PER_MI
    fun gallons(g: Double) = if (units.volume == VolumeUnit.GAL) g else g * L_PER_GAL
    fun toGallons(v: Double) = if (units.volume == VolumeUnit.GAL) v else v / L_PER_GAL

    fun distance(mi: Double) = "${group(miles(mi).roundToInt())} ${distanceUnit()}"
    fun volume(gal: Double) = "%.2f %s".format(Locale.ROOT, gallons(gal), volumeUnit())
    fun speedValue(kmh: Double) = if (units.distance == DistanceUnit.MI) kmh / KM_PER_MI else kmh
    fun tempValue(c: Double) = if (units.temp == TempUnit.C) c else c * 9 / 5 + 32
    fun pressureValue(kPa: Double) = when (units.pressure) {
        PressureUnit.PSI -> kPa * 0.1450377
        PressureUnit.KPA -> kPa
        PressureUnit.BAR -> kPa / 100
    }

    fun economy(mpg: Double): String = if (units.distance == DistanceUnit.MI) "%.1f mpg".format(Locale.ROOT, mpg)
    else "%.1f L/100km".format(Locale.ROOT, if (mpg > 0) 235.214583 / mpg else 0.0)

    fun money(v: Double) = currency + "%.2f".format(Locale.ROOT, v)

    fun perDistance(perMile: Double) = currency + "%.2f".format(Locale.ROOT, if (units.distance == DistanceUnit.MI) perMile else perMile / KM_PER_MI) + "/" + distanceUnit()

    companion object {
        private val SHORT = DateTimeFormatter.ofPattern("MMM d", Locale.US)
        private val LONG = DateTimeFormatter.ofPattern("MMM d yyyy", Locale.US)

        fun group(n: Int): String = "%,d".format(Locale.US, n)

        fun date(epochDay: Long, today: Long = LocalDate.now().toEpochDay()): String {
            val d = LocalDate.ofEpochDay(epochDay)
            return (if (d.year == LocalDate.ofEpochDay(today).year) SHORT else LONG).format(d).lowercase()
        }

        /** "in 12 days", "3 days ago", "today". */
        fun days(n: Long): String = when {
            n == 0L -> "today"
            n == 1L -> "tomorrow"
            n == -1L -> "yesterday"
            n > 0 && n < 60 -> "in $n days"
            n > 0 -> "in ${n / 30} months"
            -n < 60 -> "${-n} days ago"
            else -> "${-n / 30} months ago"
        }

        fun fixed(v: Double, places: Int = 0): String =
            if (places == 0) v.roundToInt().toString() else "%.${places}f".format(Locale.ROOT, v)

        fun signed(v: Double, places: Int = 1): String = (if (v >= 0) "+" else "−") + "%.${places}f".format(Locale.ROOT, abs(v))
    }
}
