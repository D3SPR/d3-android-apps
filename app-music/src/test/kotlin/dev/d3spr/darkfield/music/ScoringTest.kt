package dev.d3spr.darkfield.music

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.d3spr.darkfield.music.library.Feedback
import dev.d3spr.darkfield.music.library.LibraryDb
import dev.d3spr.darkfield.music.library.LyricFlag
import dev.d3spr.darkfield.music.library.LyricFlags
import dev.d3spr.darkfield.music.library.Snapshot
import dev.d3spr.darkfield.music.library.SongFeedback
import dev.d3spr.darkfield.music.library.Track
import dev.d3spr.darkfield.music.lyrics.Lrc
import dev.d3spr.darkfield.music.lyrics.Lyrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random

/** Votes, shuffle-all exclusions and lyric flags. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ScoringTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var db: LibraryDb

    @Before fun fresh() {
        context.deleteDatabase("library.db")
        db = LibraryDb(context)
    }

    private fun t(id: Long, album: String = "A", folder: String = "Music/songs/C/$album/") = Track(
        id, "t$id", listOf("C"), album, "C", emptyList(), null, 1, id.toInt(), 1000, "audio/flac", folder, "$id.flac", 0,
    )

    @Test fun everyPressCountsAndScoreIsUpsMinusDowns() {
        val a = t(1)
        repeat(3) { db.vote(a.key, up = true) }
        db.vote(a.key, up = false)
        db.countPlay(a.key, 5)
        val stat = db.stats().getValue(a.key)
        assertEquals(3, stat.ups)
        assertEquals(1, stat.downs)
        assertEquals(1, stat.plays) // votes and plays share the row without clobbering each other
        val lib = Snapshot(listOf(a, t(2)), emptyList(), db.stats())
        assertEquals(2, lib.score(a))
        assertEquals(0, lib.score(t(2)))
    }

    @Test fun shuffleAllLeavesOutPodcastsSongsAndAlbums() {
        val keep = t(1)
        val song = t(2)
        val album = listOf(t(3, "Out"), t(4, "Out"))
        val pod = t(5, "Show", folder = "Music/podcasts/Show/")
        db.setNoShuffle(listOf(song.key, album[0].albumKey), out = true)
        val lib = Snapshot(listOf(keep, song, pod) + album, emptyList(), emptyMap(), noShuffle = db.noShuffle())
        assertEquals(listOf(keep), lib.shuffleTracks)
        assertTrue(lib.isPodcast(pod))
        assertTrue(lib.leftOut(album[1])) // out with its album
        db.setNoShuffle(listOf(song.key), out = false)
        assertEquals(setOf(album[0].albumKey), db.noShuffle())
    }

    @Test fun albumShuffleKeepsEachAlbumInOrder() {
        val a = listOf(t(1, "A"), t(2, "A"), t(3, "A"))
        val b = listOf(t(4, "B"), t(5, "B"))
        val lib = Snapshot(b.reversed() + a.reversed(), emptyList(), emptyMap())
        repeat(5) { seed ->
            val order = lib.albumShuffle(Random(seed))
            assertEquals(5, order.size)
            val runs = order.chunked(1).map { it[0].album }.distinct()
            assertEquals(2, runs.size)
            assertTrue(order == a + b || order == b + a)
        }
    }

    @Test fun lyricFlagsSaveClearAndExport() {
        val a = t(1)
        val f = LyricFlag.of(a).copy(mistimed = true)
        db.setLyricFlag(f)
        assertEquals(listOf(f), db.lyricFlags())
        assertEquals("Music/songs/C/A/1.flac", db.lyricFlags().single().file)
        db.setLyricFlag(f.copy(mistimed = false, edited = "[00:01.00]fixed"))
        assertEquals("[00:01.00]fixed", db.lyricFlags().single().edited)
        db.setLyricFlag(f.copy(mistimed = false)) // nothing marked, no edit: the row goes
        assertEquals(emptyList<LyricFlag>(), db.lyricFlags())

        LyricFlags.export(context, listOf(f))
        val json = org.json.JSONObject(java.io.File(context.getExternalFilesDir(null), LyricFlags.FILE).readText())
        val row = json.getJSONArray("flags").getJSONObject(0)
        assertEquals("Music/songs/C/A/1.flac", row.getString("file"))
        assertTrue(row.getBoolean("mistimed"))
        assertFalse(row.getBoolean("incorrect"))
        assertTrue(row.isNull("edited"))
    }

    @Test fun dislikeNotesPileUpNewestFirstAndExport() {
        val a = t(1)
        db.addFeedback(Feedback.of(a, "too quiet").copy(created = 1))
        db.addFeedback(Feedback.of(a, "skip the intro").copy(created = 2))
        val notes = db.feedback()
        assertEquals(listOf("skip the intro", "too quiet"), notes.map { it.text })
        assertEquals("Music/songs/C/A/1.flac", notes[0].file)
        SongFeedback.export(context, notes)
        val json = org.json.JSONObject(java.io.File(context.getExternalFilesDir(null), SongFeedback.FILE).readText())
        val first = json.getJSONArray("feedback").getJSONObject(0)
        assertEquals("skip the intro", first.getString("text"))
        assertEquals("t1", first.getString("title"))
    }

    @Test fun lrcFormatRoundTrips() {
        val synced = Lyrics.Synced(listOf(Lyrics.Line(1_230, "first"), Lyrics.Line(61_005, ""), Lyrics.Line(125_990, "third")))
        assertEquals("[00:01.23]first\n[01:01.00]\n[02:05.99]third", Lrc.format(synced))
        assertEquals(synced.copy(lines = synced.lines.map { it.copy(timeMs = it.timeMs / 10 * 10) }), Lrc.parse(Lrc.format(synced)))
        val plain = Lyrics.Plain("one\ntwo")
        assertEquals(plain, Lrc.parse(Lrc.format(plain)))
        assertNull(Lrc.parse(" "))
    }
}
