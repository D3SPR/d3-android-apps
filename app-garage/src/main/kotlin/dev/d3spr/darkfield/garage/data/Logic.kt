package dev.d3spr.darkfield.garage.data

import java.time.LocalDate
import kotlin.math.max
import kotlin.math.min

/** Where a service item stands right now. */
data class DueStatus(
    val stage: Stage,
    val milesLeft: Double? = null,
    val daysLeft: Long? = null,
    /** How much of the interval is used, 0..1+, for the gauge. */
    val used: Float = 0f,
    val dueDate: Long? = null,
)

object Due {
    const val SOON_DAYS = 30L
    const val SOON_MILES = 500.0

    fun status(item: ServiceItem, odometer: Double?, today: Long): DueStatus {
        val milesLeft = if (item.intervalMiles != null && item.lastMiles != null && odometer != null) {
            item.lastMiles + item.intervalMiles - odometer
        } else null
        val due = item.dueDate ?: if (item.intervalMonths != null && item.lastDate != null) {
            LocalDate.ofEpochDay(item.lastDate).plusMonths(item.intervalMonths.toLong()).toEpochDay()
        } else null
        val daysLeft = due?.let { it - today }

        if (milesLeft == null && daysLeft == null) return DueStatus(Stage.UNSET)

        val milesUsed = milesLeft?.let { 1f - (it / item.intervalMiles!!).toFloat() } ?: 0f
        val daysUsed = when {
            daysLeft == null -> 0f
            item.lastDate != null && due > item.lastDate -> 1f - daysLeft.toFloat() / (due - item.lastDate)
            else -> if (daysLeft <= 0) 1f else max(0f, 1f - daysLeft / 365f)
        }

        val soonMiles = item.intervalMiles?.let { min(SOON_MILES, it * 0.1) } ?: SOON_MILES
        val stage = when {
            (milesLeft != null && milesLeft < 0) || (daysLeft != null && daysLeft < 0) -> Stage.OVERDUE
            (milesLeft != null && milesLeft <= soonMiles) || (daysLeft != null && daysLeft <= SOON_DAYS) -> Stage.SOON
            else -> Stage.OK
        }
        return DueStatus(stage, milesLeft, daysLeft, max(milesUsed, daysUsed).coerceAtLeast(0f), due)
    }

    /** Items that need Jack, worst first. */
    fun attention(data: GarageData, car: Car, today: Long): List<Pair<ServiceItem, DueStatus>> =
        data.itemsFor(car.id)
            .map { it to status(it, car.odometer.takeIf { car.hasOdometer }, today) }
            .filter { it.second.stage == Stage.SOON || it.second.stage == Stage.OVERDUE }
            .sortedWith(compareByDescending<Pair<ServiceItem, DueStatus>> { it.second.stage }.thenByDescending { it.second.used })
}

object Odometer {
    const val ASK_MILES = 500.0
    const val ASK_DAYS = 30L
    private const val DAY_MS = 86_400_000L

    /** Time to ask Jack what the dash says: never set, or the estimate has drifted far or long enough. */
    fun shouldAsk(car: Car, now: Long): Boolean = when {
        car.odometerFromCar -> false
        !car.hasOdometer -> true
        car.milesSince <= 0.0 -> false
        else -> car.milesSince >= ASK_MILES || (now - car.odometerAt) >= ASK_DAYS * DAY_MS
    }

    fun confirm(car: Car, miles: Double, now: Long, fromCar: Boolean = false) =
        car.copy(odometerMiles = miles, odometerAt = now, milesSince = 0.0, odometerFromCar = fromCar || car.odometerFromCar)

    fun addTrip(car: Car, miles: Double) = car.copy(milesSince = car.milesSince + miles)
}

/** One full-to-full span: the miles between two full fills and the fuel bought to cover them. */
data class Mpg(val fillId: String, val miles: Double, val gallons: Double) {
    val mpg: Double get() = if (gallons > 0) miles / gallons else 0.0
}

object Fuel {
    /** MPG per full fill. Partial fills between two full ones add their gallons to the span. */
    fun spans(fills: List<FuelFill>): List<Mpg> {
        val sorted = fills.sortedBy { it.miles }
        val out = ArrayList<Mpg>()
        var lastFull: FuelFill? = null
        var gallons = 0.0
        for (f in sorted) {
            if (lastFull != null) gallons += f.gallons
            if (f.full) {
                if (lastFull != null && f.miles > lastFull.miles && gallons > 0) out += Mpg(f.id, f.miles - lastFull.miles, gallons)
                lastFull = f
                gallons = 0.0
            }
        }
        return out
    }

    fun average(spans: List<Mpg>): Double? {
        val g = spans.sumOf { it.gallons }
        return if (g > 0) spans.sumOf { it.miles } / g else null
    }

    fun costPerMile(fills: List<FuelFill>): Double? {
        if (fills.size < 2) return null
        val sorted = fills.sortedBy { it.miles }
        val miles = sorted.last().miles - sorted.first().miles
        // The first fill's money was for driving before the log began.
        val spent = sorted.drop(1).sumOf { it.total }
        return if (miles > 0) spent / miles else null
    }

    fun csv(fills: List<FuelFill>, carName: String): String {
        val mpg = spans(fills).associateBy { it.fillId }
        val sb = StringBuilder("car,date,odometer_mi,gallons,total,price_per_gal,full,mpg,note\n")
        for (f in fills.sortedBy { it.miles }) {
            sb.append(cell(carName)).append(',')
                .append(LocalDate.ofEpochDay(f.date)).append(',')
                .append(num(f.miles, 1)).append(',')
                .append(num(f.gallons, 3)).append(',')
                .append(num(f.total, 2)).append(',')
                .append(num(f.pricePerGallon, 3)).append(',')
                .append(if (f.full) "yes" else "no").append(',')
                .append(mpg[f.id]?.let { num(it.mpg, 1) } ?: "").append(',')
                .append(cell(f.note)).append('\n')
        }
        return sb.toString()
    }

    private fun num(v: Double, places: Int) = "%.${places}f".format(java.util.Locale.ROOT, v)

    private fun cell(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
}
