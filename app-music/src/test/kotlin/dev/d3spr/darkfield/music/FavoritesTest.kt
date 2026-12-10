package dev.d3spr.darkfield.music

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import dev.d3spr.darkfield.music.library.LibraryDb
import dev.d3spr.darkfield.music.library.Snapshot
import dev.d3spr.darkfield.music.library.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class FavoritesTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    private fun t(id: Long, album: String = "Solo") = Track(
        id, "t$id", listOf("C"), album, "C", emptyList(), null, null, id.toInt(), 1000, "audio/mpeg", "Music/songs/", "$id.mp3", 0,
    )

    @Test fun snapshotKnowsFavoritesInOrder() {
        val a = t(1); val b = t(2); val c = t(3)
        val lib = Snapshot(listOf(a, b, c), emptyList(), emptyMap(), listOf(c.key, a.key, "gone"))
        assertEquals(listOf(c, a), lib.favorites)
        assertTrue(lib.isFavorite(a))
        assertFalse(lib.isFavorite(b))
        assertTrue(lib.allFavorite(listOf(a, c)))
        assertFalse(lib.allFavorite(listOf(a, b)))
        assertFalse(lib.allFavorite(emptyList()))
    }

    @Test fun favoritingAnAlbumKeepsAlbumOrderAndUnfavoriteRemoves() {
        context.deleteDatabase("library.db")
        val db = LibraryDb(context)
        val album = listOf(t(1), t(2), t(3))
        db.setFavorite(listOf(t(9, "Other").key), true)
        db.setFavorite(album.map { it.key }, true)
        assertEquals(album.map { it.key } + t(9, "Other").key, db.favorites())
        db.setFavorite(album.map { it.key }, true) // again: no duplicates
        assertEquals(4, db.favorites().size)
        db.setFavorite(listOf(album[1].key), false)
        assertEquals(listOf(album[0].key, album[2].key, t(9, "Other").key), db.favorites())
        db.close()
    }

    @Test fun versionOneDatabaseUpgradesAndKeepsPlaylists() {
        val file = context.getDatabasePath("library.db").apply { parentFile?.mkdirs(); delete() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            old.execSQL("CREATE TABLE track (id INTEGER PRIMARY KEY)")
            old.execSQL("CREATE TABLE stats (key TEXT PRIMARY KEY, plays INTEGER NOT NULL DEFAULT 0, skips INTEGER NOT NULL DEFAULT 0, last_played INTEGER)")
            old.execSQL("INSERT INTO stats (key, plays) VALUES ('k', 7)")
            old.execSQL("CREATE TABLE playlist (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, created INTEGER NOT NULL)")
            old.execSQL("INSERT INTO playlist (name, created) VALUES ('road', 0)")
            old.version = 1
        }
        val db = LibraryDb(context)
        assertEquals(emptyList<String>(), db.favorites())
        db.setFavorite(listOf("k"), true)
        assertEquals(listOf("k"), db.favorites())
        db.readableDatabase.rawQuery("SELECT name FROM playlist", null).use { c -> assertTrue(c.moveToFirst()); assertEquals("road", c.getString(0)) }
        // v3 on top: plays survive, votes start at zero, the new tables exist.
        db.vote("k", up = true)
        assertEquals(LibraryDb.Stat(7, 0, null, ups = 1, downs = 0), db.stats()["k"])
        assertEquals(emptySet<String>(), db.noShuffle())
        assertEquals(emptyList<Any>(), db.lyricFlags())
        assertEquals(emptyList<Any>(), db.feedback())
        db.close()
    }
}
