package darkfield

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.DataOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Puts Photos' on-device search assets into the APK: CLIP for semantic search,
 * PaddleOCR for text, and a GeoNames place table for offline reverse
 * geocoding. Models are pinned to a revision and SHA-256; downloads are kept
 * in ~/.cache/darkfield-photos so a clean build doesn't fetch 165 MB again.
 */
@DisableCachingByDefault(because = "Large downloads; the download cache already covers it")
abstract class FetchSearchAssets : DefaultTask() {
    /** Bump to rebuild the outputs when the list or the place format changes. */
    @get:Input
    val manifest: String = (FILES.map { "${it.name}:${it.sha}" } + PLACES_FORMAT).joinToString()

    @get:Internal
    abstract val cacheDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val cache = cacheDir.get().asFile.apply { mkdirs() }
        val out = outputDir.get().asFile.resolve("search").apply { deleteRecursively(); mkdirs() }
        for (f in FILES) fetch(f, cache).copyTo(out.resolve(f.name), overwrite = true)
        val geo = GEONAMES.associateWith { fetch(Remote(it, "$GEONAMES_URL/$it", null), cache) }
        buildPlaces(geo.getValue("cities1000.zip"), geo.getValue("admin1CodesASCII.txt"), geo.getValue("countryInfo.txt"), out.resolve("places.bin"))
    }

    private fun fetch(r: Remote, cache: File): File {
        val file = cache.resolve(r.name)
        if (file.isFile && (r.sha == null || sha256(file) == r.sha)) return file
        logger.lifecycle("Downloading ${r.url}")
        val part = cache.resolve("${r.name}.part")
        var url = URI(r.url).toURL()
        // HttpURLConnection won't follow Hugging Face's redirect to its CDN on its own.
        repeat(5) {
            val conn = url.openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            when (conn.responseCode) {
                in 300..399 -> { url = URI(r.url).resolve(conn.getHeaderField("Location")).toURL(); conn.disconnect() }
                200 -> {
                    conn.inputStream.use { i -> part.outputStream().use { i.copyTo(it) } }
                    val got = sha256(part)
                    if (r.sha != null && got != r.sha) {
                        part.delete()
                        throw GradleException("${r.name}: SHA-256 $got, expected ${r.sha}")
                    }
                    if (!part.renameTo(file.apply { delete() })) throw GradleException("Couldn't move ${part.name} into place")
                    return file
                }
                else -> throw GradleException("${r.url}: HTTP ${conn.responseCode}")
            }
        }
        throw GradleException("${r.url}: too many redirects")
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i ->
            val buf = ByteArray(1 shl 16)
            while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * places.bin, read by the app with a memory-mapped ByteBuffer (big-endian):
     *
     *     "PLC2"
     *     int countries, then UTF code + UTF name each
     *     int admin1s, then UTF name each
     *     int places, then columns of that length:
     *         int lat·1e5, int lon·1e5, short country, int admin1 (-1 none), int population
     *     int[places + 1] name offsets into the UTF-8 blob that follows
     *     int[180·360 + 1] first place of each 1° cell; places are sorted by cell
     *     UTF-8 names
     *
     * Cells are numbered (floor(lat) + 90) · 360 + floor(lon) + 180.
     */
    private fun buildPlaces(citiesZip: File, admin1File: File, countryFile: File, out: File) {
        val countryCodes = ArrayList<String>()
        val countryNames = ArrayList<String>()
        countryFile.forEachLine { line ->
            if (line.startsWith("#") || line.isBlank()) return@forEachLine
            val c = line.split('\t')
            countryCodes += c[0]; countryNames += c[4]
        }
        val countryIndex = countryCodes.withIndex().associate { (i, code) -> code to i }

        val admin1Names = ArrayList<String>()
        val admin1Index = HashMap<String, Int>()
        admin1File.forEachLine { line ->
            val c = line.split('\t')
            if (c.size < 2) return@forEachLine
            admin1Index[c[0]] = admin1Names.size
            admin1Names += c[1]
        }

        class Place(val lat: Int, val lon: Int, val country: Int, val admin1: Int, val pop: Int, val name: String, val cell: Int)
        val places = ArrayList<Place>(200_000)
        ZipFile(citiesZip).use { zip ->
            val entry = zip.getEntry("cities1000.txt") ?: throw GradleException("cities1000.txt missing from zip")
            zip.getInputStream(entry).bufferedReader().forEachLine { line ->
                val c = line.split('\t')
                val lat = c[4].toDouble(); val lon = c[5].toDouble()
                val country = countryIndex[c[8]] ?: return@forEachLine
                val cell = (floor(lat).toInt().coerceIn(-90, 89) + 90) * 360 + floor(lon).toInt().coerceIn(-180, 179) + 180
                places += Place(
                    (lat * 1e5).roundToInt(), (lon * 1e5).roundToInt(), country,
                    admin1Index["${c[8]}.${c[10]}"] ?: -1, c[14].toIntOrNull() ?: 0, c[1], cell,
                )
            }
        }
        places.sortWith(compareBy<Place> { it.cell }.thenByDescending { it.pop })

        DataOutputStream(out.outputStream().buffered(1 shl 16)).use { d ->
            d.writeBytes("PLC2")
            d.writeInt(countryCodes.size)
            for (i in countryCodes.indices) { d.writeUTF(countryCodes[i]); d.writeUTF(countryNames[i]) }
            d.writeInt(admin1Names.size)
            admin1Names.forEach(d::writeUTF)
            d.writeInt(places.size)
            places.forEach { d.writeInt(it.lat) }
            places.forEach { d.writeInt(it.lon) }
            places.forEach { d.writeShort(it.country) }
            places.forEach { d.writeInt(it.admin1) }
            places.forEach { d.writeInt(it.pop) }
            val names = places.map { it.name.toByteArray(Charsets.UTF_8) }
            var offset = 0
            d.writeInt(0)
            names.forEach { offset += it.size; d.writeInt(offset) }
            var p = 0
            for (cell in 0..CELLS) {
                while (p < places.size && places[p].cell < cell) p++
                d.writeInt(p)
            }
            names.forEach(d::write)
        }
        logger.lifecycle("places.bin: ${places.size} places, ${out.length() / 1024} KiB")
    }

    private class Remote(val name: String, val url: String, val sha: String?)

    private companion object {
        const val PLACES_FORMAT = "PLC2"
        const val CELLS = 180 * 360
        const val CLIP = "https://huggingface.co/Xenova/clip-vit-base-patch32/resolve/d15189d7028b43f1d3e65039190477f6af591c2a"
        const val OCR = "https://huggingface.co/monkt/paddleocr-onnx/resolve/7b02d0a30a07ba2b92ad1ff5a8941ae2c633de65"
        const val GEONAMES_URL = "https://download.geonames.org/export/dump"
        val GEONAMES = listOf("cities1000.zip", "admin1CodesASCII.txt", "countryInfo.txt")

        // OpenAI CLIP ViT-B/32 (MIT), int8. PaddleOCR (Apache-2.0): v3 mobile detector, v5 English recogniser.
        val FILES = listOf(
            Remote("clip_image.onnx", "$CLIP/onnx/vision_model_quantized.onnx", "583fd1110a514667812fee7d684952aaf82a99b959760c8d7dca7e0ab9839299"),
            Remote("clip_text.onnx", "$CLIP/onnx/text_model_quantized.onnx", "73baab855d406190da9faa498cfedf65f15cf309f4cc7385b7b032e6d08e5c3a"),
            Remote("clip_vocab.json", "$CLIP/vocab.json", "5047b556ce86ccaf6aa22b3ffccfc52d391ea4accdab9c2f2407da5b742d4363"),
            Remote("clip_merges.txt", "$CLIP/merges.txt", "9fd691f7c8039210e0fced15865466c65820d09b63988b0174bfe25de299051a"),
            Remote("ocr_det.onnx", "$OCR/detection/v3/det.onnx", "ee40e80071ba3a320d4efda75f3e22047a7d049e9bf7bcaaf9daea23fc21b935"),
            Remote("ocr_rec.onnx", "$OCR/languages/english/rec.onnx", "4e16deb22c4da6468bdca539b2cd3c8687825538b67109177c47d359ab994cd7"),
            Remote("ocr_dict.txt", "$OCR/languages/english/dict.txt", "e025a66d31f327ba0c232e03f407ae8d105e1e709e7ccb3f408aa778c24e70d6"),
        )
    }
}
