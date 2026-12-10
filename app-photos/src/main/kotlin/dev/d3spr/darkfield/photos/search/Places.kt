package dev.d3spr.darkfield.photos.search

import android.content.Context
import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import kotlin.math.cos
import kotlin.math.floor

/**
 * Offline reverse geocoding from GeoNames' cities1000 (CC-BY 4.0), packed by
 * FetchSearchAssets into places.bin and memory-mapped, so it costs no heap.
 */
class Places(private val buf: ByteBuffer) {
    constructor(context: Context) : this(Models.map(context, "places.bin"))

    /** [near] is the nearest town; [city] the nearest big one, when that's a different place. */
    data class Place(val near: String, val city: String?, val region: String?, val country: String) {
        /** Short, for the info card: "Fitzroy, Melbourne, Australia". */
        val label: String get() = listOfNotNull(near, city ?: region, country).distinct().joinToString(", ")

        /** Everything a search should match: "fitzroy melbourne victoria australia". */
        val words: String get() = listOfNotNull(near, city, region, country).distinct().joinToString(" ")
    }

    private val countries: List<String>
    private val admin1: List<String>
    private val count: Int
    private val lat: Int; private val lon: Int; private val country: Int; private val region: Int; private val pop: Int
    private val nameOffsets: Int; private val cells: Int; private val names: Int

    init {
        val input = DataInputStream(BufferInput(buf.duplicate()))
        val magic = ByteArray(4).also(input::readFully).decodeToString()
        require(magic == "PLC2") { "places.bin: unknown format $magic" }
        countries = List(input.readInt()) { input.readUTF(); input.readUTF() }
        admin1 = List(input.readInt()) { input.readUTF() }
        count = input.readInt()
        lat = buf.capacity() - input.available()
        lon = lat + 4 * count
        country = lon + 4 * count
        region = country + 2 * count
        pop = region + 4 * count
        nameOffsets = pop + 4 * count
        cells = nameOffsets + 4 * (count + 1)
        names = cells + 4 * (CELLS + 1)
    }

    fun lookup(latitude: Double, longitude: Double): Place? {
        val near = scan(latitude, longitude, NEAR_KM, 0, biggest = false) ?: return null
        val city = scan(latitude, longitude, CITY_KM, CITY_POP, biggest = true)?.takeIf { it != near }
        val r = buf.getInt(region + 4 * near)
        return Place(name(near), city?.let(::name), admin1.getOrNull(r), countries[buf.getShort(country + 2 * near).toInt()])
    }

    /**
     * Within [km] (scanning the 3×3 cells around) and with at least [minPop]
     * people: the closest place, or with [biggest] the most populous, so a
     * photo in Westminster reads "London" rather than Westminster twice.
     */
    private fun scan(latitude: Double, longitude: Double, km: Double, minPop: Int, biggest: Boolean): Int? {
        val cy = floor(latitude).toInt().coerceIn(-90, 89)
        val cx = floor(longitude).toInt().coerceIn(-180, 179)
        val k = cos(Math.toRadians(latitude))
        val limit = (km / 111.2) * (km / 111.2)
        var best = -1; var bestD = limit; var bestPop = -1
        for (dy in -1..1) for (dx in -1..1) {
            val y = cy + dy; if (y !in -90..89) continue
            val x = Math.floorMod(cx + dx + 180, 360) - 180
            val cell = (y + 90) * 360 + x + 180
            for (i in buf.getInt(cells + 4 * cell) until buf.getInt(cells + 4 * (cell + 1))) {
                val people = buf.getInt(pop + 4 * i)
                if (people < minPop) continue
                val py = buf.getInt(lat + 4 * i) / 1e5 - latitude
                var px = buf.getInt(lon + 4 * i) / 1e5 - longitude
                if (px > 180) px -= 360 else if (px < -180) px += 360
                val d = py * py + px * px * k * k
                if (biggest) { if (d < limit && people > bestPop) { bestPop = people; best = i } }
                else if (d < bestD) { bestD = d; best = i }
            }
        }
        return best.takeIf { it >= 0 }
    }

    private fun name(i: Int): String {
        val a = buf.getInt(nameOffsets + 4 * i); val b = buf.getInt(nameOffsets + 4 * (i + 1))
        val bytes = ByteArray(b - a)
        buf.duplicate().apply { position(names + a) }.get(bytes)
        return bytes.decodeToString()
    }

    private class BufferInput(private val b: ByteBuffer) : InputStream() {
        override fun read(): Int = if (b.hasRemaining()) b.get().toInt() and 0xff else -1
        override fun read(dst: ByteArray, off: Int, len: Int): Int {
            if (!b.hasRemaining()) return -1
            val n = minOf(len, b.remaining()); b.get(dst, off, n); return n
        }
        override fun available(): Int = b.remaining()
    }

    private companion object {
        const val CELLS = 180 * 360
        const val NEAR_KM = 30.0
        const val CITY_KM = 40.0
        const val CITY_POP = 100_000
    }
}
