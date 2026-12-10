package dev.d3spr.darkfield.garage.link

import android.content.Context
import dev.d3spr.darkfield.garage.data.Car
import dev.d3spr.darkfield.garage.data.FreezeFrame
import dev.d3spr.darkfield.garage.data.Garage
import dev.d3spr.darkfield.garage.data.KM_PER_MI
import dev.d3spr.darkfield.garage.data.L_PER_GAL
import dev.d3spr.darkfield.garage.data.Transport
import dev.d3spr.darkfield.garage.data.Trip
import dev.d3spr.darkfield.garage.notify.Notices
import dev.d3spr.darkfield.garage.obd.CodeKind
import dev.d3spr.darkfield.garage.obd.Dtc
import dev.d3spr.darkfield.garage.obd.Elm327
import dev.d3spr.darkfield.garage.obd.ElmException
import dev.d3spr.darkfield.garage.obd.Pid
import dev.d3spr.darkfield.garage.obd.Pids
import dev.d3spr.darkfield.garage.obd.Protocol
import dev.d3spr.darkfield.garage.obd.Vin
import dev.d3spr.darkfield.garage.obd.litresPerHourFromMaf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.math.max
import kotlin.math.min

/** What the dashboard shows. Most are one PID; trims and boost combine two. */
enum class Metric(val label: String, val pids: List<Pid>, val formula: String) {
    BATTERY("battery", emptyList(), "ATRV · the adapter measures pin 16 itself"),
    RPM("engine", listOf(Pids.RPM), Pids.RPM.formula),
    SPEED("speed", listOf(Pids.SPEED), Pids.SPEED.formula),
    LOAD("load", listOf(Pids.LOAD), Pids.LOAD.formula),
    TRIMS("fuel trims", listOf(Pids.STFT, Pids.LTFT), "short + long term, each (A − 128) × 100 / 128"),
    IAT("intake air", listOf(Pids.IAT), Pids.IAT.formula),
    FUEL("fuel", listOf(Pids.FUEL), Pids.FUEL.formula),
    MAF("airflow", listOf(Pids.MAF), Pids.MAF.formula),
    COOLANT("coolant", listOf(Pids.COOLANT), Pids.COOLANT.formula),
    BOOST("boost", listOf(Pids.MAP), "manifold A − outside pressure (PID 33)");

    fun supportedBy(set: Set<Int>) = pids.all { it.code in set }
}

/** One metric's latest value, its recent history, and the raw lines for nerd mode. */
data class Reading(
    val metric: Metric,
    val value: Double,
    val at: Long,
    val raw: List<String>,
    val parts: Map<String, Double> = emptyMap(),
    val history: List<Float> = emptyList(),
) {
    val min: Float? get() = history.minOrNull()
    val max: Float? get() = history.maxOrNull()
}

/** The drive in progress, integrated from speed and airflow. */
data class TripSoFar(val start: Long, val miles: Double = 0.0, val gallons: Double = 0.0, val maxMph: Double = 0.0)

sealed interface LinkState {
    data object Idle : LinkState
    data class Connecting(val carId: String, val step: String) : LinkState
    data class Connected(val carId: String, val protocol: Protocol, val adapter: String, val transport: Transport, val detail: String) : LinkState
    /** The last try failed; another comes at [retryAt] while the car is near or the app is open. */
    data class Waiting(val carId: String, val reason: String, val retryAt: Long) : LinkState
}

/**
 * The one live session with the car. Runs while the dashboard is open or
 * while the dongle (or the head unit standing in for it) is present, which
 * the companion device service reports, so there's no service of our own.
 */
object Live {
    private const val HISTORY = 300
    private const val QUIET_LIMIT = 5
    private const val ERROR_LIMIT = 3
    private const val GRACE_MS = 5_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var app: Context

    private val _state = MutableStateFlow<LinkState>(LinkState.Idle)
    val state: StateFlow<LinkState> = _state.asStateFlow()
    private val _readings = MutableStateFlow<Map<Metric, Reading>>(emptyMap())
    val readings: StateFlow<Map<Metric, Reading>> = _readings.asStateFlow()
    private val _trip = MutableStateFlow<TripSoFar?>(null)
    val trip: StateFlow<TripSoFar?> = _trip.asStateFlow()

    private var job: Job? = null
    private var stopJob: Job? = null
    private var carId: String? = null
    @Volatile private var elm: Elm327? = null
    @Volatile private var watchers = 0
    @Volatile private var present = emptySet<String>()
    @Volatile private var baro = 101.3

    fun init(context: Context) {
        app = context.applicationContext
    }

    // --- who wants the link -----------------------------------------------------

    /** The UI is looking. Returns the matching release. */
    fun watch(): () -> Unit {
        synchronized(this) { watchers++ }
        ensure()
        var released = false
        return {
            synchronized(this) { if (!released) { released = true; watchers-- } }
            maybeStop()
        }
    }

    /** The companion service saw the dongle or the trigger device. */
    fun appeared(car: Car) {
        synchronized(this) { present = present + car.id }
        ensure(car.id)
    }

    fun disappeared(car: Car) {
        synchronized(this) { present = present - car.id }
        maybeStop()
    }

    private fun wanted(id: String) = watchers > 0 || id in present

    /** Try now instead of at the next retry, or after switching cars. */
    fun retry() = synchronized(this) {
        job?.cancel()
        job = null
        ensure()
    }

    @Synchronized
    private fun ensure(prefer: String? = null) {
        stopJob?.cancel()
        val target = prefer ?: present.firstOrNull() ?: Garage.value.activeCar?.id ?: return
        if (job?.isActive == true) {
            if (carId == target) return
            if (carId in present) return // a car that's here beats one that's only picked in the UI
            job?.cancel()
        }
        val car = Garage.value.cars.firstOrNull { it.id == target } ?: return
        if (car.dongleAddress == null) {
            _state.value = LinkState.Idle
            return
        }
        carId = target
        job = scope.launch { run(target) }
    }

    private fun maybeStop() {
        stopJob?.cancel()
        stopJob = scope.launch {
            delay(GRACE_MS) // rotating the phone or flicking between apps shouldn't drop the link
            synchronized(this@Live) {
                val id = carId ?: return@launch
                if (!wanted(id)) {
                    job?.cancel()
                    job = null
                    _state.value = LinkState.Idle
                }
            }
        }
    }

    // --- the session ------------------------------------------------------------

    private suspend fun run(id: String) {
        var backoff = 30_000L
        while (wanted(id)) {
            try {
                session(id)
                backoff = 30_000L
                _state.value = LinkState.Waiting(id, "the car went quiet", System.currentTimeMillis() + backoff)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = LinkState.Waiting(id, e.message ?: "lost the dongle", System.currentTimeMillis() + backoff)
            } finally {
                endSession(id)
            }
            delay(backoff)
            backoff = min(backoff * 2, 300_000L)
        }
        _state.value = LinkState.Idle
    }

    private suspend fun session(id: String) {
        val car = Garage.value.cars.first { it.id == id }
        _state.value = LinkState.Connecting(id, "finding ${car.dongleName ?: "the dongle"}")
        val opened = Connector.open(app, car.dongleAddress!!, car.transport) { _state.value = LinkState.Connecting(id, it) }
        val e = Elm327(opened.port)
        elm = e

        _state.value = LinkState.Connecting(id, "waking the adapter")
        val protocol = e.init()
        _state.value = LinkState.Connecting(id, "asking what the car reports")
        val supported = readSupported(e)
        Garage.updateCar(id) { it.copy(transport = opened.transport, protocol = protocol.name, supportedPids = supported) }

        if (Pids.ODOMETER.code in supported) {
            read(e, Pids.ODOMETER)?.let { km -> Garage.confirmOdometer(id, km / KM_PER_MI, fromCar = true) }
        }
        if (Pids.BARO.code in supported) read(e, Pids.BARO)?.let { baro = it }
        if (car.vin == null) runCatching { readVin(e) }.getOrNull()?.let { vin ->
            Garage.updateCar(id) { it.copy(vin = vin, year = it.year ?: Vin.modelYear(vin, LocalDate.now().year)) }
        }

        _state.value = LinkState.Connected(id, protocol, e.version, opened.transport, opened.detail)
        _trip.value = TripSoFar(System.currentTimeMillis())

        runCatching { scan(e, id) }.getOrNull()?.let { fresh ->
            if (fresh.isNotEmpty()) Notices.codes(app, Garage.value.cars.first { it.id == id }, fresh)
        }

        poll(e, supported)
    }

    private suspend fun readSupported(e: Elm327): Set<Int> {
        val all = HashSet<Int>()
        var base = 0
        while (base <= 0xC0) {
            val data = e.request("01%02X".format(base)).data() ?: break
            all += Pids.supported(base, data)
            if (!Pids.hasNext(base, all)) break
            base += 0x20
        }
        return all
    }

    private suspend fun read(e: Elm327, pid: Pid): Double? = Pids.decode(pid, e.request(pid.command).data())

    private suspend fun readVin(e: Elm327): String? = Vin.parse(e.request("0902", 6_000).data())

    /** Speed and airflow every pass for the trip; one dashboard metric per pass while someone's watching. */
    private suspend fun poll(e: Elm327, supported: Set<Int>) {
        val dash = Metric.entries.filter { it != Metric.SPEED && it != Metric.MAF && it.supportedBy(supported) }
        val hasMaf = Pids.MAF.code in supported
        var turn = 0
        var quiet = 0
        var errors = 0
        var last = System.currentTimeMillis()
        while (true) {
            currentCoroutineContext().ensureActive()
            try {
                val started = System.currentTimeMillis()
                val speed = sample(e, Metric.SPEED)
                val maf = if (hasMaf) sample(e, Metric.MAF) else null
                quiet = if (speed == null) quiet + 1 else 0
                if (quiet >= QUIET_LIMIT) return // ignition off: the bus stops answering
                integrate(speed, maf, started - last)
                last = started

                if (watchers > 0 && dash.isNotEmpty()) {
                    sample(e, dash[turn % dash.size])
                    turn++
                } else if (turn++ % 30 == 0) {
                    sample(e, Metric.BATTERY)
                }
                if (turn % 120 == 0 && Pids.BARO.code in supported) read(e, Pids.BARO)?.let { baro = it }
                errors = 0
                delay(if (watchers > 0) 50 else 1_000)
            } catch (x: ElmException) {
                if (++errors >= ERROR_LIMIT) throw x
            }
        }
    }

    private fun integrate(speedKmh: Double?, mafGps: Double?, dtMs: Long) {
        if (speedKmh == null || dtMs <= 0 || dtMs > 10_000) return
        val hours = dtMs / 3_600_000.0
        val mph = speedKmh / KM_PER_MI
        val gal = mafGps?.let { litresPerHourFromMaf(it) * hours / L_PER_GAL } ?: 0.0
        _trip.update { t ->
            t?.copy(miles = t.miles + mph * hours, gallons = t.gallons + gal, maxMph = max(t.maxMph, mph))
        }
    }

    /** Read one metric, record it, and return its value (null when the car didn't answer). */
    private suspend fun sample(e: Elm327, m: Metric): Double? {
        val now = System.currentTimeMillis()
        val raw = ArrayList<String>()
        val parts = LinkedHashMap<String, Double>()
        val value: Double = when (m) {
            Metric.BATTERY -> {
                val v = e.voltage() ?: return null
                raw += "ATRV  →  ${"%.1f".format(v)}V"
                v
            }
            else -> {
                for (pid in m.pids) {
                    val reply = e.request(pid.command)
                    raw += reply.raw.map { "${pid.command}  →  $it" }
                    parts[pid.name] = Pids.decode(pid, reply.data()) ?: return null
                }
                when (m) {
                    Metric.TRIMS -> parts.values.sum()
                    Metric.BOOST -> (parts.values.first() - baro).also { parts["outside pressure"] = baro }
                    else -> parts.values.first()
                }
            }
        }
        _readings.update { map ->
            val prev = map[m]?.history.orEmpty()
            val history = if (prev.size >= HISTORY) prev.drop(prev.size - HISTORY + 1) + value.toFloat() else prev + value.toFloat()
            map + (m to Reading(m, value, now, raw, parts, history))
        }
        return value
    }

    private fun endSession(id: String) {
        elm?.close()
        elm = null
        val t = _trip.value
        _trip.value = null
        if (t != null && t.miles >= 0.1) {
            Garage.addTrip(Trip(carId = id, start = t.start, end = System.currentTimeMillis(), miles = t.miles, gallons = t.gallons, maxMph = t.maxMph))
        }
    }

    // --- code actions -----------------------------------------------------------

    private fun connected(): Pair<Elm327, String> {
        val s = _state.value as? LinkState.Connected ?: throw ElmException("not connected to the car")
        val e = elm ?: throw ElmException("not connected to the car")
        return e to s.carId
    }

    private suspend fun scan(e: Elm327, id: String): List<String> {
        val can = e.protocol?.isCan ?: true
        val found = LinkedHashMap<CodeKind, List<String>>()
        for (kind in CodeKind.entries) {
            val codes = try {
                Dtc.parse(e.request(kind.mode, 6_000), can)
            } catch (x: ElmException) {
                if (kind == CodeKind.PERMANENT) continue else throw x // older ECUs don't know mode 0A
            }
            found[kind] = codes
        }
        return Garage.recordScan(id, found)
    }

    /** Re-read stored, pending and permanent codes. Returns the codes that are new. */
    suspend fun readCodes(): List<String> {
        val (e, id) = connected()
        return scan(e, id)
    }

    /** Mode 04: clears codes, the freeze frame and readiness monitors, and turns the light off. */
    suspend fun clearCodes() {
        val (e, id) = connected()
        val r = e.request("04", 8_000)
        if (r.primary?.firstOrNull()?.toInt() != 0x44) throw ElmException("the car didn't confirm the clear")
        Garage.markCleared(id)
        runCatching { scan(e, id) }
    }

    /** PIDs worth showing from the freeze frame: the conditions when the light came on. */
    private val FREEZE = listOf(Pids.COOLANT, Pids.RPM, Pids.SPEED, Pids.LOAD, Pids.STFT, Pids.LTFT, Pids.MAP, Pids.IAT, Pids.MAF, Pids.THROTTLE)

    /** Mode 02, frame 0: what the engine was doing when [code] (or whichever code froze it) was set. */
    suspend fun freezeFrame(): FreezeFrame? {
        val (e, id) = connected()
        val trigger = e.request("020200").primary ?: return null
        // 42 02 00 AA BB: the code that captured the frame.
        if (trigger.size < 5) return null
        val code = Dtc.decode(trigger[3].toInt() and 0xFF, trigger[4].toInt() and 0xFF)
        if (code == "P0000") return null
        val values = LinkedHashMap<Int, Double>()
        for (pid in FREEZE) {
            val v = runCatching { Pids.decode(pid, e.request("02%02X00".format(pid.code)).data(pidBytes = 2)) }.getOrNull() ?: continue
            values[pid.code] = v
        }
        val frame = FreezeFrame(code, values, System.currentTimeMillis())
        Garage.setFreeze(id, frame)
        return frame
    }

    suspend fun readVin(): String? {
        val (e, id) = connected()
        val vin = readVin(e) ?: return null
        Garage.updateCar(id) { it.copy(vin = vin, year = it.year ?: Vin.modelYear(vin, LocalDate.now().year)) }
        return vin
    }
}
