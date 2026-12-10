package dev.d3spr.darkfield.photos.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel

/** Checks the Kotlin ports against the Python reference pipeline. */
class SearchAssetsTest {
    private val dir = File("build/generated/searchAssets/search")

    private val tokenizer by lazy { ClipTokenizer(dir.resolve("clip_vocab.json").readText(), dir.resolve("clip_merges.txt").readText()) }

    private val places by lazy {
        RandomAccessFile(dir.resolve("places.bin"), "r").use { f ->
            Places(f.channel.map(FileChannel.MapMode.READ_ONLY, 0, f.length()))
        }
    }

    @Test fun tokenizerMatchesReference() {
        // Ids from HF-style CLIP BPE in Python (scratch ref.py).
        val cases = mapOf(
            "a dog on the beach" to longArrayOf(49406, 320, 1929, 525, 518, 2117, 49407),
            "Café crème at Zürich!" to longArrayOf(49406, 15304, 1075, 12138, 614, 536, 89, 6522, 4021, 256, 49407),
            "receipt 2023" to longArrayOf(49406, 30479, 273, 271, 273, 274, 49407),
            "  New   YORK  city " to longArrayOf(49406, 686, 2705, 1305, 49407),
            "it's 3:45pm" to longArrayOf(49406, 585, 568, 274, 281, 275, 276, 990, 49407),
        )
        for ((text, ids) in cases) assertEquals(text, ids.toList(), tokenizer.encode(text).toList())
    }

    @Test fun tokenizerCapsAtContext() {
        val ids = tokenizer.encode("word ".repeat(200))
        assertEquals(77, ids.size)
        assertEquals(49407L, ids.last())
    }

    @Test fun placesNearKnownSpots() {
        fun at(lat: Double, lon: Double) = places.lookup(lat, lon)
        val fitzroy = at(-37.7983, 144.9784)!!
        assertEquals("Australia", fitzroy.country)
        assertEquals("Victoria", fitzroy.region)
        println("fitzroy → ${fitzroy.label} | ${fitzroy.words}")

        val shibuya = at(35.6595, 139.7005)!!
        assertEquals("Japan", shibuya.country)
        println("shibuya → ${shibuya.label}")

        val london = at(51.5007, -0.1246)!!
        assertEquals("United Kingdom", london.country)
        println("westminster → ${london.label}")

        // Across the antimeridian: Fiji's Taveuni sits at 179.9°E / -180°.
        val taveuni = at(-16.85, -179.95)
        println("taveuni → ${taveuni?.label}")

        // Mid-Pacific: nothing within 30 km.
        assertNull(at(0.0, -140.0))
    }
}
