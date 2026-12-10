package dev.d3spr.darkfield.music

import dev.d3spr.darkfield.music.library.RawTag
import dev.d3spr.darkfield.music.library.ReplayGainTags
import dev.d3spr.darkfield.music.library.Scanner
import dev.d3spr.darkfield.music.library.Search
import dev.d3spr.darkfield.music.library.Snapshot
import dev.d3spr.darkfield.music.library.TagReader
import dev.d3spr.darkfield.music.library.Tags
import dev.d3spr.darkfield.music.library.Track
import dev.d3spr.darkfield.music.library.VARIOUS_ARTISTS
import dev.d3spr.darkfield.music.library.norm
import dev.d3spr.darkfield.music.lyrics.Lrc
import dev.d3spr.darkfield.music.lyrics.Lyrics
import dev.d3spr.darkfield.music.playback.ReplayGain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import kotlin.math.abs

class TagsTest {
    @Test fun vorbisMultiArtistAndNumbers() {
        val t = Tags.parse(
            listOf(
                RawTag("TITLE", "Long Wave"), RawTag("ARTIST", "Marlow Vane"), RawTag("ARTIST", "Ida Kessel"),
                RawTag("ALBUMARTIST", "Marlow Vane"), RawTag("TRACKNUMBER", "07/12"), RawTag("DISCNUMBER", "1/2"),
                RawTag("DATE", "2019-05-02"), RawTag("GENRE", "Ambient;Electronic"),
                RawTag("REPLAYGAIN_TRACK_GAIN", "-6.20 dB"), RawTag("REPLAYGAIN_TRACK_PEAK", "0.988"),
                RawTag("replaygain_album_gain", "-7.1 dB"),
            ),
        )
        assertEquals(listOf("Marlow Vane", "Ida Kessel"), t.artists)
        assertEquals("Marlow Vane", t.albumArtist)
        assertEquals(7, t.number)
        assertEquals(1, t.disc)
        assertEquals(2019, t.year)
        assertEquals(listOf("Ambient", "Electronic"), t.genres)
        assertEquals(-6.2f, t.gain.trackGain!!, 1e-4f)
        assertEquals(0.988f, t.gain.trackPeak!!, 1e-4f)
        assertEquals(-7.1f, t.gain.albumGain!!, 1e-4f)
    }

    @Test fun id3KeysMapAndPicardArtistsWins() {
        val t = Tags.parse(listOf(RawTag("TPE1", "A feat. B"), RawTag("ARTISTS", "A"), RawTag("ARTISTS", "B"), RawTag("TPE2", "A"), RawTag("TCON", "(17)")))
        assertEquals(listOf("A", "B"), t.artists)
        assertEquals("A", t.albumArtist)
        assertEquals(listOf("Rock"), t.genres)
    }

    @Test fun splitsFeaturingButNotAmpersandsOrSlashesInNames() {
        assertEquals(listOf("Simon & Garfunkel"), Tags.splitArtists(listOf("Simon & Garfunkel")))
        assertEquals(listOf("AC/DC"), Tags.splitArtists(listOf("AC/DC")))
        assertEquals(listOf("Sunn O)))"), Tags.splitArtists(listOf("Sunn O)))")))
        assertEquals(listOf("A", "B"), Tags.splitArtists(listOf("A (feat. B)")))
        assertEquals(listOf("A", "B", "C"), Tags.splitArtists(listOf("A ft. B; C")))
        assertEquals(listOf("A", "B"), Tags.splitArtists(listOf("A / B")))
    }

    @Test fun opusR128IsShiftedToReplayGainReference() {
        // -1792 / 256 = -7 dB against -23 LUFS, so -2 dB against ReplayGain's -18.
        assertEquals(-2f, Tags.parse(listOf(RawTag("R128_TRACK_GAIN", "-1792"))).gain.trackGain!!, 1e-4f)
    }

    @Test fun genresNumericAndRefined() {
        assertEquals(listOf("Jazz"), Tags.splitGenres("8"))
        assertEquals(listOf("Darkwave"), Tags.splitGenres("(50)Darkwave"))
        assertEquals(listOf("Shoegaze"), Tags.splitGenres("Shoegaze"))
    }

    @Test fun usltLatin1AndUtf16() {
        val latin = byteArrayOf(0) + "eng".toByteArray() + "desc".toByteArray() + byteArrayOf(0) + "la la".toByteArray()
        assertEquals("la la", TagReader.uslt(latin))
        val utf16 = byteArrayOf(1) + "eng".toByteArray() + byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0, 0) + "﻿hi".toByteArray(Charsets.UTF_16LE)
        assertEquals("hi", TagReader.uslt(utf16))
    }
}

class LrcTest {
    @Test fun parsesStampsOffsetAndWordTiming() {
        val l = Lrc.parse(
            """
            [ar:Marlow Vane]
            [offset:+500]
            [00:12.00]tuned to the long wave
            [00:20.50][01:10.5]<00:20.50>a little <00:21.00>static
            [00:30.000]
            """.trimIndent(),
        ) as Lyrics.Synced
        assertEquals(listOf(11_500L, 20_000L, 29_500L, 70_000L), l.lines.map { it.timeMs })
        assertEquals("a little static", l.lines[1].text)
        assertEquals("", l.lines[2].text)
        assertEquals(-1, l.indexAt(5_000))
        assertEquals(0, l.indexAt(11_500))
        assertEquals(1, l.indexAt(25_000))
        assertEquals(3, l.indexAt(999_000))
    }

    @Test fun plainTextIsPlain() {
        val l = Lrc.parse("[ar:Someone]\nfirst line\nsecond line")
        assertEquals(Lyrics.Plain("first line\nsecond line"), l)
        assertNull(Lrc.parse("   "))
    }
}

class SearchTest {
    private fun track(id: Long, title: String, artist: String, album: String, albumArtist: String = artist) = Track(
        id, title, listOf(artist), album, albumArtist, emptyList(), 2019, 1, id.toInt(), 200_000, "audio/flac",
        "Music/$albumArtist/$album/", "$title.flac", 0,
    )

    private val lib = Snapshot(
        listOf(
            track(1, "Long Wave", "Marlow Vane", "Low Tide Static"),
            track(2, "Undertow", "Marlow Vane", "Low Tide Static"),
            track(3, "Glass Harbour", "The Quiet Engines", "Glass Harbour"),
            track(4, "Harbour Lights", "Ida Kessel", "Northern Line"),
        ),
        emptyList(), emptyMap(),
    )

    @Test fun prefixSubsequenceAndTypo() {
        assertEquals(1L, Search.run(lib, "long").tracks.first().id)
        assertEquals("Low Tide Static", Search.run(lib, "lwtd").albums.first().title)
        assertEquals(3L, Search.run(lib, "glass hrbour").tracks.first().id)
        assertTrue(Search.run(lib, "zzzz").isEmpty)
    }

    @Test fun everyWordMustLandSomewhere() {
        val r = Search.run(lib, "harbour kessel").tracks
        assertEquals(listOf(4L), r.map { it.id })
    }

    @Test fun normFoldsAccentsAndPunctuation() {
        assertEquals("beyonce deja vu", norm("Beyoncé — Déjà Vu!"))
    }
}

class LibraryTest {
    private fun t(id: Long, artist: String, album: String, folder: String, albumArtist: String = "") = Track(
        id, "t$id", listOf(artist), album, albumArtist, emptyList(), null, null, id.toInt(), 1000, "audio/mpeg", folder, "$id.mp3", 0,
    )

    @Test fun compilationsStayWholeAndSoloAlbumsGetTheirArtist() {
        val lib = Snapshot(
            listOf(
                t(1, "A", "Mix", "Music/Mix/"), t(2, "B", "Mix", "Music/Mix/"),
                t(3, "C", "Solo", "Music/C/Solo/"), t(4, "C", "Solo", "Music/C/Solo/"),
                t(5, "D", "Tagged", "Music/D/", albumArtist = "D"),
            ),
            emptyList(), emptyMap(),
        )
        val byTitle = lib.albums.associateBy { it.title }
        assertEquals(VARIOUS_ARTISTS, byTitle.getValue("Mix").artist)
        assertEquals(2, byTitle.getValue("Mix").tracks.size)
        assertEquals("C", byTitle.getValue("Solo").artist)
        assertEquals("D", byTitle.getValue("Tagged").artist)
        assertNotNull(lib.artistByName["a"])
    }

    @Test fun keysSurviveAMovedFile() {
        val before = t(1, "C", "Solo", "Music/C/Solo/", "C")
        val after = before.copy(id = 99, folder = "Music/Moved/", fileName = "renamed.mp3")
        assertEquals(before.key, after.key)
    }
}

class GainTest {
    private val s = Settings()

    @Test fun albumModeFallsBackAndPeakPreventsClipping() {
        val tags = ReplayGainTags(trackGain = -6f, trackPeak = 0.9f, albumGain = -8f, albumPeak = 0.95f)
        assertEquals(dbToLin(-8f), ReplayGain.linear(tags, s), 1e-4f)
        assertEquals(dbToLin(-6f), ReplayGain.linear(tags, s.copy(gainMode = GainMode.TRACK)), 1e-4f)
        assertEquals(dbToLin(-6f), ReplayGain.linear(ReplayGainTags(trackGain = -6f), s), 1e-4f)
        // +10 dB would clip a 0.8 peak; held at 1/0.8.
        assertEquals(1.25f, ReplayGain.linear(ReplayGainTags(trackGain = 10f, trackPeak = 0.8f), s), 1e-4f)
        assertEquals(1f, ReplayGain.linear(tags, s.copy(gainMode = GainMode.OFF)), 0f)
        assertEquals(dbToLin(-3f), ReplayGain.linear(ReplayGainTags.NONE, s.copy(untaggedDb = -3f)), 1e-4f)
    }

    private fun dbToLin(db: Float) = Math.pow(10.0, db / 20.0).toFloat().also { assertTrue(abs(it) > 0) }
}

class TintTest {
    private val tint = dev.d3spr.darkfield.music.art.Tint

    @Test fun roundTripsThroughOklch() {
        for (c in listOf(0xffffafd3.toInt(), 0xff82d5c8.toInt(), 0xff0b0c0b.toInt(), 0xff620040.toInt())) {
            assertEquals(c, tint.fromLch(tint.toLch(c)))
        }
    }

    @Test fun greyscaleArtKeepsCaspiansAccent() {
        val greys = IntArray(400) { i -> val v = (i * 37) % 256; (0xff shl 24) or (v shl 16) or (v shl 8) or v }
        assertNull(tint.dominantHue(greys))
    }

    @Test fun tealArtTurnsThePinkAccentTealAtTheSameLightness() {
        // Mostly dark teal with some noise, like a sleeve.
        val art = IntArray(1000) { i -> if (i % 10 == 0) 0xff202020.toInt() else 0xff1f6f66.toInt() }
        val hue = tint.dominantHue(art)!!
        val teal = tint.toLch(0xff1f6f66.toInt()).h
        assertTrue(abs(hue - teal) < 0.05)
        val pink = 0xffffafd3.toInt()
        val out = tint.retint(pink, hue)
        val a = tint.toLch(pink)
        val b = tint.toLch(out)
        assertEquals(a.l, b.l, 0.01)
        assertTrue(abs(b.h - teal) < 0.1)
    }
}

class FoldersTest {
    @Test fun defaultsAreSongsAndPodcasts() {
        val (where, args) = Scanner.selection(DEFAULT_FOLDERS)
        assertEquals("(relative_path LIKE ? OR relative_path LIKE ?)", where)
        assertArrayEquals(arrayOf("music/songs/%", "music/podcasts/%"), args)
    }

    @Test fun pathsNormaliseToRelativePath() {
        assertEquals("music/songs/", Scanner.normFolder("~/music/songs"))
        assertEquals("Music/Podcasts/", Scanner.normFolder(" /Music/Podcasts/ "))
        assertEquals("", Scanner.normFolder("/"))
        assertEquals(1, Scanner.selection(listOf("music/songs/", "~/music/songs")).second!!.size)
    }

    @Test fun noFoldersMeansMusicAndPodcasts() {
        val (where, args) = Scanner.selection(emptyList())
        assertEquals("is_music != 0 OR is_podcast != 0", where)
        assertNull(args)
    }
}
