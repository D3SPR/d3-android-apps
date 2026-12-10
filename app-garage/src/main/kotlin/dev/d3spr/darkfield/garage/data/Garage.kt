package dev.d3spr.darkfield.garage.data

import android.content.Context
import dev.d3spr.darkfield.core.JsonStore
import dev.d3spr.darkfield.garage.obd.CodeKind
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * The garage's one store. Small enough to be a single JSON file: a few cars,
 * a dozen items each, and a fill or two a week.
 */
object Garage {
    private const val TRASH_DAYS = 30L
    private const val DAY_MS = 86_400_000L
    private const val KEEP_TRIPS = 200

    @Volatile private var store: JsonStore<GarageData>? = null
    private lateinit var receiptsDir: File

    fun init(context: Context) {
        if (store != null) return
        synchronized(this) {
            if (store != null) return
            val app = context.applicationContext
            receiptsDir = File(app.filesDir, "receipts")
            store = JsonStore(File(app.filesDir, "garage.json"), GarageData.serializer()) { GarageData() }
            purge(System.currentTimeMillis())
        }
    }

    private val s: JsonStore<GarageData> get() = checkNotNull(store) { "Garage.init first" }
    val state: StateFlow<GarageData> get() = s.state
    val value: GarageData get() = s.value

    fun receipt(name: String) = File(receiptsDir, name)
    fun receiptsDir(): File = receiptsDir.also { it.mkdirs() }

    private fun edit(transform: (GarageData) -> GarageData) = s.update(transform)

    // --- cars -------------------------------------------------------------------

    fun addCar(name: String, withDefaults: Boolean = true): Car {
        val car = Car(name = name)
        edit { d ->
            d.copy(
                cars = d.cars + car,
                items = d.items + if (withDefaults) defaultItems(car.id) else emptyList(),
                settings = d.settings.copy(activeCar = car.id),
            )
        }
        return car
    }

    fun updateCar(id: String, change: (Car) -> Car) = edit { d ->
        d.copy(cars = d.cars.map { if (it.id == id) change(it) else it })
    }

    fun setActive(id: String) = edit { it.copy(settings = it.settings.copy(activeCar = id)) }

    fun trashCar(id: String, now: Long = System.currentTimeMillis()) = updateCar(id) { it.copy(trashedAt = now) }

    fun carByDongle(address: String): Car? =
        value.liveCars.firstOrNull { it.dongleAddress.equals(address, true) || it.triggerAddress.equals(address, true) }

    fun confirmOdometer(carId: String, miles: Double, now: Long = System.currentTimeMillis(), fromCar: Boolean = false) =
        updateCar(carId) { Odometer.confirm(it, miles, now, fromCar) }

    fun addTrip(trip: Trip) = edit { d ->
        d.copy(
            trips = (d.trips + trip).takeLast(KEEP_TRIPS),
            cars = d.cars.map { if (it.id == trip.carId) Odometer.addTrip(it, trip.miles) else it },
        )
    }

    fun setSettings(change: (Settings) -> Settings) = edit { it.copy(settings = change(it.settings)) }

    // --- service ----------------------------------------------------------------

    fun saveItem(item: ServiceItem) = edit { d ->
        d.copy(items = if (d.items.any { it.id == item.id }) d.items.map { if (it.id == item.id) item else it } else d.items + item)
    }

    fun trashItem(id: String, now: Long = System.currentTimeMillis()) = edit { d ->
        d.copy(items = d.items.map { if (it.id == id) it.copy(trashedAt = now) else it })
    }

    /** Log a service and restart its interval. Date-only items take the next due date Jack gives. */
    fun markDone(itemId: String, date: Long, miles: Double?, cost: Double?, note: String, nextDue: Long? = null) = edit { d ->
        val item = d.items.firstOrNull { it.id == itemId } ?: return@edit d
        val log = ServiceLog(carId = item.carId, itemId = itemId, date = date, miles = miles, cost = cost, note = note)
        val done = item.copy(
            lastDate = date,
            lastMiles = miles ?: item.lastMiles,
            dueDate = if (item.dateOnly) nextDue else item.dueDate,
            notified = Stage.UNSET,
        )
        d.copy(items = d.items.map { if (it.id == itemId) done else it }, logs = d.logs + log)
    }

    fun setNotified(itemId: String, stage: Stage) = edit { d ->
        d.copy(items = d.items.map { if (it.id == itemId) it.copy(notified = stage) else it })
    }

    // --- fuel -------------------------------------------------------------------

    fun saveFill(fill: FuelFill) = edit { d ->
        d.copy(fills = if (d.fills.any { it.id == fill.id }) d.fills.map { if (it.id == fill.id) fill else it } else d.fills + fill)
    }

    fun trashFill(id: String, now: Long = System.currentTimeMillis()) = edit { d ->
        d.copy(fills = d.fills.map { if (it.id == id) it.copy(trashedAt = now) else it })
    }

    // --- codes ------------------------------------------------------------------

    /**
     * Fold a scan into the history. Returns codes that weren't active before,
     * so the caller can say so. Codes of a scanned kind that didn't come back
     * are marked gone.
     */
    fun recordScan(carId: String, scan: Map<CodeKind, List<String>>, now: Long = System.currentTimeMillis()): List<String> {
        var fresh = emptyList<String>()
        edit { d ->
            val mine = d.codes.filter { it.carId == carId }
            val others = d.codes.filter { it.carId != carId }
            val updated = mine.map { r ->
                val seen = scan[r.kind] ?: return@map r
                when {
                    r.code in seen && r.active -> r.copy(lastSeen = now)
                    r.code !in seen && r.active -> r.copy(goneAt = now)
                    else -> r
                }
            }.toMutableList()
            val newOnes = ArrayList<String>()
            for ((kind, codes) in scan) for (code in codes) {
                if (updated.none { it.code == code && it.kind == kind && it.active }) {
                    updated += CodeRecord(carId, code, kind, firstSeen = now, lastSeen = now)
                    if (kind != CodeKind.PERMANENT && mine.none { it.code == code && it.active }) newOnes += code
                }
            }
            fresh = newOnes.distinct()
            d.copy(codes = others + updated)
        }
        return fresh
    }

    fun setFreeze(carId: String, frame: FreezeFrame) = edit { d ->
        d.copy(codes = d.codes.map {
            if (it.carId == carId && it.code == frame.code && it.active && it.kind == CodeKind.STORED) it.copy(freeze = frame) else it
        })
    }

    fun markCleared(carId: String, now: Long = System.currentTimeMillis()) = edit { d ->
        d.copy(codes = d.codes.map {
            if (it.carId == carId && it.active && it.kind != CodeKind.PERMANENT) it.copy(goneAt = now, clearedByUs = true) else it
        })
    }

    // --- trash ------------------------------------------------------------------

    /** Everything in the trash, newest first, as (kind, id, label, trashedAt). */
    fun trash(): List<Trashed> {
        val d = value
        return buildList {
            d.cars.filter { it.trashedAt != null }.forEach { add(Trashed(Trashed.Kind.CAR, it.id, it.name, it.trashedAt!!)) }
            d.items.filter { it.trashedAt != null }.forEach { add(Trashed(Trashed.Kind.ITEM, it.id, it.name, it.trashedAt!!)) }
            d.fills.filter { it.trashedAt != null }.forEach { add(Trashed(Trashed.Kind.FILL, it.id, "fill-up · ${"%.1f".format(it.gallons)} gal", it.trashedAt!!)) }
        }.sortedByDescending { it.at }
    }

    fun restore(t: Trashed) = edit { d ->
        when (t.kind) {
            Trashed.Kind.CAR -> d.copy(cars = d.cars.map { if (it.id == t.id) it.copy(trashedAt = null) else it })
            Trashed.Kind.ITEM -> d.copy(items = d.items.map { if (it.id == t.id) it.copy(trashedAt = null) else it })
            Trashed.Kind.FILL -> d.copy(fills = d.fills.map { if (it.id == t.id) it.copy(trashedAt = null) else it })
        }
    }

    /** Drop what's been in the trash for 30 days, the same grace the system trash gives. */
    fun purge(now: Long) {
        val cutoff = now - TRASH_DAYS * DAY_MS
        fun old(at: Long?) = at != null && at < cutoff
        val deadCars = value.cars.filter { old(it.trashedAt) }.map { it.id }.toSet()
        val gone = value.fills.filter { old(it.trashedAt) || it.carId in deadCars }
        edit { d ->
            d.copy(
                cars = d.cars.filterNot { it.id in deadCars },
                items = d.items.filterNot { old(it.trashedAt) || it.carId in deadCars },
                logs = d.logs.filterNot { old(it.trashedAt) || it.carId in deadCars },
                fills = d.fills.filterNot { old(it.trashedAt) || it.carId in deadCars },
                codes = d.codes.filterNot { it.carId in deadCars },
                trips = d.trips.filterNot { it.carId in deadCars },
            )
        }
        // Receipts are the app's own copies; the original photo stays wherever it came from.
        gone.mapNotNull { it.receipt }.forEach { receipt(it).delete() }
    }
}

data class Trashed(val kind: Kind, val id: String, val label: String, val at: Long) {
    enum class Kind { CAR, ITEM, FILL }
}
