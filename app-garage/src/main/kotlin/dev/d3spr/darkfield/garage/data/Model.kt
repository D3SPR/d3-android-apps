package dev.d3spr.darkfield.garage.data

import dev.d3spr.darkfield.garage.obd.CodeKind
import kotlinx.serialization.Serializable
import java.util.UUID

/*
 * Everything the garage keeps, in one JSON file. Distances are miles and
 * fuel is US gallons on disk (it's a US car); the UI converts when Jack
 * picks other units. Dates are epoch days; moments are epoch millis.
 * Deleting sets trashedAt; [Garage] purges after 30 days, like the system trash.
 */

fun newId(): String = UUID.randomUUID().toString().take(8)

@Serializable
enum class Transport { AUTO, BLE, CLASSIC }

@Serializable
data class Car(
    val id: String = newId(),
    val name: String,
    val vin: String? = null,
    val year: Int? = null,
    val tankGallons: Double = 15.6,
    /** The OBD dongle, as associated through CompanionDeviceManager. */
    val dongleAddress: String? = null,
    val dongleName: String? = null,
    val associationId: Int? = null,
    /** A Classic dongle only shows up once connected, so the head unit can stand in as the "car is on" signal. */
    val triggerAddress: String? = null,
    val triggerName: String? = null,
    val triggerAssociationId: Int? = null,
    /** Which link worked last time; AUTO until one has. */
    val transport: Transport = Transport.AUTO,
    val protocol: String? = null,
    val supportedPids: Set<Int> = emptySet(),
    /** Last odometer Jack confirmed (or the car reported), and the miles driven since, from trips. */
    val odometerMiles: Double = 0.0,
    val odometerAt: Long = 0,
    val milesSince: Double = 0.0,
    /** PID A6 answered, so the odometer is the car's own. */
    val odometerFromCar: Boolean = false,
    /** Last time the "what does the dash say?" notification went out. */
    val odometerAskedAt: Long = 0,
    val trashedAt: Long? = null,
) {
    val odometer: Double get() = odometerMiles + milesSince
    val hasOdometer: Boolean get() = odometerAt > 0
}

@Serializable
enum class Stage { UNSET, OK, SOON, OVERDUE }

@Serializable
data class ServiceItem(
    val id: String = newId(),
    val carId: String,
    val name: String,
    val intervalMiles: Int? = null,
    val intervalMonths: Int? = null,
    /** For date-only items (registration, insurance): the next due date. */
    val dueDate: Long? = null,
    val lastMiles: Double? = null,
    val lastDate: Long? = null,
    /** Highest stage already notified, so each stage pings once. */
    val notified: Stage = Stage.UNSET,
    val trashedAt: Long? = null,
) {
    val dateOnly: Boolean get() = intervalMiles == null && intervalMonths == null
}

@Serializable
data class ServiceLog(
    val id: String = newId(),
    val carId: String,
    val itemId: String,
    val date: Long,
    val miles: Double?,
    val cost: Double? = null,
    val note: String = "",
    val trashedAt: Long? = null,
)

@Serializable
data class FuelFill(
    val id: String = newId(),
    val carId: String,
    val date: Long,
    val miles: Double,
    val gallons: Double,
    val total: Double,
    /** Filled to the top: only full-to-full spans give a real MPG. */
    val full: Boolean = true,
    /** File name under filesDir/receipts. */
    val receipt: String? = null,
    val note: String = "",
    val trashedAt: Long? = null,
) {
    val pricePerGallon: Double get() = if (gallons > 0) total / gallons else 0.0
}

@Serializable
data class FreezeFrame(val code: String, val values: Map<Int, Double>, val at: Long)

@Serializable
data class CodeRecord(
    val carId: String,
    val code: String,
    val kind: CodeKind,
    val firstSeen: Long,
    val lastSeen: Long,
    val freeze: FreezeFrame? = null,
    /** When it stopped showing up, by a clear or by the car itself. */
    val goneAt: Long? = null,
    val clearedByUs: Boolean = false,
) {
    val active: Boolean get() = goneAt == null
}

@Serializable
data class Trip(
    val id: String = newId(),
    val carId: String,
    val start: Long,
    val end: Long,
    val miles: Double,
    val gallons: Double,
    val maxMph: Double,
)

@Serializable
enum class DistanceUnit { MI, KM }

@Serializable
enum class TempUnit { C, F }

@Serializable
enum class VolumeUnit { GAL, L }

@Serializable
enum class PressureUnit { PSI, KPA, BAR }

@Serializable
data class Units(
    val distance: DistanceUnit = DistanceUnit.MI,
    val temp: TempUnit = TempUnit.C,
    val volume: VolumeUnit = VolumeUnit.GAL,
    val pressure: PressureUnit = PressureUnit.PSI,
)

@Serializable
data class Settings(
    val units: Units = Units(),
    val activeCar: String? = null,
    val currency: String = "$",
)

@Serializable
data class GarageData(
    val cars: List<Car> = emptyList(),
    val items: List<ServiceItem> = emptyList(),
    val logs: List<ServiceLog> = emptyList(),
    val fills: List<FuelFill> = emptyList(),
    val codes: List<CodeRecord> = emptyList(),
    val trips: List<Trip> = emptyList(),
    val settings: Settings = Settings(),
) {
    val liveCars: List<Car> get() = cars.filter { it.trashedAt == null }
    val activeCar: Car? get() = liveCars.firstOrNull { it.id == settings.activeCar } ?: liveCars.firstOrNull()

    fun itemsFor(carId: String) = items.filter { it.carId == carId && it.trashedAt == null }
    fun fillsFor(carId: String) = fills.filter { it.carId == carId && it.trashedAt == null }.sortedBy { it.miles }
    fun codesFor(carId: String) = codes.filter { it.carId == carId }
    fun logsFor(itemId: String) = logs.filter { it.itemId == itemId && it.trashedAt == null }.sortedByDescending { it.date }
}

/** The Cruze 1.4T's schedule, roughly per GM's owner manual; every row is editable. */
fun defaultItems(carId: String): List<ServiceItem> = listOf(
    ServiceItem(carId = carId, name = "oil + filter", intervalMiles = 7_500, intervalMonths = 12),
    ServiceItem(carId = carId, name = "tire rotation", intervalMiles = 7_500),
    ServiceItem(carId = carId, name = "engine air filter", intervalMiles = 45_000, intervalMonths = 48),
    ServiceItem(carId = carId, name = "cabin air filter", intervalMiles = 22_500, intervalMonths = 24),
    ServiceItem(carId = carId, name = "brake inspection", intervalMiles = 15_000, intervalMonths = 12),
    ServiceItem(carId = carId, name = "brake fluid", intervalMiles = 45_000),
    ServiceItem(carId = carId, name = "coolant", intervalMiles = 150_000, intervalMonths = 60),
    ServiceItem(carId = carId, name = "spark plugs", intervalMiles = 60_000),
    ServiceItem(carId = carId, name = "battery test", intervalMonths = 12),
    ServiceItem(carId = carId, name = "registration"),
    ServiceItem(carId = carId, name = "inspection"),
    ServiceItem(carId = carId, name = "insurance"),
)
