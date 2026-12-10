package dev.d3spr.darkfield.music.library

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * The library cache, play stats and playlists, in one SQLite file.
 *
 * `track` mirrors MediaStore plus our tag reading and is rebuilt by scans.
 * `stats` (plays, skips, up/down votes), `favorite`, `no_shuffle`, `lyric_flag`, `feedback` and
 * `playlist_item` key songs by [Track.key] (from the tags), and
 * scans never touch them, so a rescan, a re-index or a moved file keeps
 * play counts and playlists.
 */
class LibraryDb(context: Context) : SQLiteOpenHelper(context, "library.db", null, 4) {

    override fun onConfigure(db: SQLiteDatabase) {
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE track (
                id INTEGER PRIMARY KEY, modified INTEGER NOT NULL, size INTEGER NOT NULL, tagged INTEGER NOT NULL,
                title TEXT NOT NULL, artists TEXT NOT NULL, album TEXT NOT NULL, album_artist TEXT NOT NULL,
                genres TEXT NOT NULL, year INTEGER, disc INTEGER, number INTEGER, duration INTEGER NOT NULL,
                mime TEXT NOT NULL, folder TEXT NOT NULL, file_name TEXT NOT NULL, date_added INTEGER NOT NULL,
                rg_tg REAL, rg_tp REAL, rg_ag REAL, rg_ap REAL)"""
        )
        db.execSQL(
            "CREATE TABLE stats (key TEXT PRIMARY KEY, plays INTEGER NOT NULL DEFAULT 0, skips INTEGER NOT NULL DEFAULT 0, last_played INTEGER, " +
                "ups INTEGER NOT NULL DEFAULT 0, downs INTEGER NOT NULL DEFAULT 0)",
        )
        db.execSQL("CREATE TABLE playlist (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, updated INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE playlist_item (playlist INTEGER NOT NULL, pos INTEGER NOT NULL, track_key TEXT NOT NULL, PRIMARY KEY (playlist, pos))")
        createFavorites(db)
        createV3(db)
        createV4(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createFavorites(db)
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE stats ADD COLUMN ups INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE stats ADD COLUMN downs INTEGER NOT NULL DEFAULT 0")
            createV3(db)
        }
        if (oldVersion < 4) createV4(db)
    }

    /** Songs and albums left out of shuffle all (either key kind), and marked lyrics. */
    private fun createV3(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS no_shuffle (key TEXT PRIMARY KEY)")
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS lyric_flag (
                key TEXT PRIMARY KEY, mistimed INTEGER NOT NULL, incorrect INTEGER NOT NULL, edited TEXT,
                file TEXT NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, album TEXT NOT NULL, updated INTEGER NOT NULL)"""
        )
    }

    /** Notes left when disliking a song. */
    private fun createV4(db: SQLiteDatabase) = db.execSQL(
        """CREATE TABLE IF NOT EXISTS feedback (
            id INTEGER PRIMARY KEY AUTOINCREMENT, key TEXT NOT NULL, text TEXT NOT NULL,
            file TEXT NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, album TEXT NOT NULL, created INTEGER NOT NULL)""",
    )

    private fun createFavorites(db: SQLiteDatabase) =
        db.execSQL("CREATE TABLE IF NOT EXISTS favorite (key TEXT PRIMARY KEY, added INTEGER NOT NULL)")

    /** What a scan needs to know to skip re-reading unchanged files. */
    data class Stamp(val modified: Long, val size: Long, val tagged: Boolean)

    fun stamps(): Map<Long, Stamp> = readableDatabase.rawQuery("SELECT id, modified, size, tagged FROM track", null).use { c ->
        buildMap { while (c.moveToNext()) put(c.getLong(0), Stamp(c.getLong(1), c.getLong(2), c.getInt(3) != 0)) }
    }

    fun tracks(): List<Track> = readableDatabase.rawQuery("SELECT * FROM track", null).use { c ->
        buildList { while (c.moveToNext()) add(c.toTrack()) }
    }

    fun upsert(rows: List<Pair<Track, Stamp>>) = writableDatabase.transaction {
        for ((t, s) in rows) insertWithOnConflict("track", null, t.values(s), SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteMissing(present: Set<Long>) = writableDatabase.transaction {
        val gone = rawQuery("SELECT id FROM track", null).use { c -> buildList { while (c.moveToNext()) c.getLong(0).takeIf { it !in present }?.let(::add) } }
        gone.forEach { delete("track", "id = ?", arrayOf(it.toString())) }
    }

    // --- stats ---

    data class Stat(val plays: Int, val skips: Int, val lastPlayed: Long?, val ups: Int = 0, val downs: Int = 0) {
        /** Every up minus every down. */
        val score: Int get() = ups - downs
    }

    fun stats(): Map<String, Stat> = readableDatabase.rawQuery("SELECT key, plays, skips, last_played, ups, downs FROM stats", null).use { c ->
        buildMap { while (c.moveToNext()) put(c.getString(0), Stat(c.getInt(1), c.getInt(2), if (c.isNull(3)) null else c.getLong(3), c.getInt(4), c.getInt(5))) }
    }

    fun countPlay(key: String, at: Long) = writableDatabase.execSQL(
        "INSERT INTO stats (key, plays, last_played) VALUES (?, 1, ?) ON CONFLICT(key) DO UPDATE SET plays = plays + 1, last_played = excluded.last_played",
        arrayOf<Any>(key, at),
    )

    fun countSkip(key: String) = writableDatabase.execSQL(
        "INSERT INTO stats (key, skips) VALUES (?, 1) ON CONFLICT(key) DO UPDATE SET skips = skips + 1",
        arrayOf<Any>(key),
    )

    /** One more up (or down) for a song; every press counts. */
    fun vote(key: String, up: Boolean) {
        val col = if (up) "ups" else "downs"
        writableDatabase.execSQL(
            "INSERT INTO stats (key, $col) VALUES (?, 1) ON CONFLICT(key) DO UPDATE SET $col = $col + 1",
            arrayOf<Any>(key),
        )
    }

    // --- shuffle all ---

    fun noShuffle(): Set<String> = readableDatabase.rawQuery("SELECT key FROM no_shuffle", null).use { c ->
        buildSet { while (c.moveToNext()) add(c.getString(0)) }
    }

    fun setNoShuffle(keys: List<String>, out: Boolean) = writableDatabase.transaction {
        for (k in keys) {
            if (out) insertWithOnConflict("no_shuffle", null, ContentValues().apply { put("key", k) }, SQLiteDatabase.CONFLICT_IGNORE)
            else delete("no_shuffle", "key = ?", arrayOf(k))
        }
    }

    // --- lyric flags ---

    fun lyricFlags(): List<LyricFlag> = readableDatabase.rawQuery("SELECT * FROM lyric_flag ORDER BY updated DESC", null).use { c ->
        fun s(n: String) = c.getString(c.getColumnIndexOrThrow(n))
        buildList {
            while (c.moveToNext()) add(
                LyricFlag(
                    key = s("key"),
                    mistimed = c.getInt(c.getColumnIndexOrThrow("mistimed")) != 0,
                    incorrect = c.getInt(c.getColumnIndexOrThrow("incorrect")) != 0,
                    edited = c.getColumnIndexOrThrow("edited").let { if (c.isNull(it)) null else c.getString(it) },
                    file = s("file"), title = s("title"), artist = s("artist"), album = s("album"),
                    updated = c.getLong(c.getColumnIndexOrThrow("updated")),
                ),
            )
        }
    }

    /** Saves a flag; one with nothing marked and no edit goes away. */
    fun setLyricFlag(f: LyricFlag) {
        if (f.empty) {
            writableDatabase.delete("lyric_flag", "key = ?", arrayOf(f.key))
            return
        }
        val v = ContentValues().apply {
            put("key", f.key); put("mistimed", if (f.mistimed) 1 else 0); put("incorrect", if (f.incorrect) 1 else 0)
            put("edited", f.edited); put("file", f.file); put("title", f.title); put("artist", f.artist); put("album", f.album)
            put("updated", f.updated)
        }
        writableDatabase.insertWithOnConflict("lyric_flag", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // --- feedback ---

    /** Every dislike note, newest first. */
    fun feedback(): List<Feedback> = readableDatabase.rawQuery("SELECT * FROM feedback ORDER BY created DESC, id DESC", null).use { c ->
        fun s(n: String) = c.getString(c.getColumnIndexOrThrow(n))
        buildList {
            while (c.moveToNext()) add(
                Feedback(
                    key = s("key"), text = s("text"), file = s("file"), title = s("title"), artist = s("artist"), album = s("album"),
                    created = c.getLong(c.getColumnIndexOrThrow("created")),
                ),
            )
        }
    }

    fun addFeedback(f: Feedback) {
        val v = ContentValues().apply {
            put("key", f.key); put("text", f.text); put("file", f.file); put("title", f.title)
            put("artist", f.artist); put("album", f.album); put("created", f.created)
        }
        writableDatabase.insert("feedback", null, v)
    }

    // --- favorites ---

    /** Favorite song keys, newest first. */
    fun favorites(): List<String> = readableDatabase.rawQuery("SELECT key FROM favorite ORDER BY added DESC", null).use { c ->
        buildList { while (c.moveToNext()) add(c.getString(0)) }
    }

    fun setFavorite(keys: List<String>, on: Boolean) = writableDatabase.transaction {
        // Stamps always climb past the newest one, so new favorites land on top even within
        // the same millisecond; later songs get lower stamps, so an album keeps its order.
        val newest = rawQuery("SELECT MAX(added) FROM favorite", null).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L }
        val top = maxOf(System.currentTimeMillis(), newest + keys.size)
        keys.forEachIndexed { i, k ->
            if (on) insertWithOnConflict("favorite", null, ContentValues().apply { put("key", k); put("added", top - i) }, SQLiteDatabase.CONFLICT_IGNORE)
            else delete("favorite", "key = ?", arrayOf(k))
        }
    }

    // --- playlists ---

    fun playlists(): List<Playlist> {
        val db = readableDatabase
        val items = db.rawQuery("SELECT playlist, track_key FROM playlist_item ORDER BY playlist, pos", null).use { c ->
            val m = HashMap<Long, MutableList<String>>()
            while (c.moveToNext()) m.getOrPut(c.getLong(0)) { ArrayList() } += c.getString(1)
            m
        }
        return db.rawQuery("SELECT id, name, updated FROM playlist ORDER BY name COLLATE NOCASE", null).use { c ->
            buildList { while (c.moveToNext()) add(Playlist(c.getLong(0), c.getString(1), items[c.getLong(0)].orEmpty(), c.getLong(2))) }
        }
    }

    fun createPlaylist(name: String, keys: List<String>): Long = writableDatabase.transaction {
        val id = insert("playlist", null, ContentValues().apply { put("name", name); put("updated", System.currentTimeMillis()) })
        writeItems(this, id, keys)
        id
    }

    fun setPlaylist(id: Long, name: String, keys: List<String>) = writableDatabase.transaction {
        update("playlist", ContentValues().apply { put("name", name); put("updated", System.currentTimeMillis()) }, "id = ?", arrayOf(id.toString()))
        delete("playlist_item", "playlist = ?", arrayOf(id.toString()))
        writeItems(this, id, keys)
    }

    /** Playlists are ours, not user files, so removing one is a real delete. */
    fun deletePlaylist(id: Long) = writableDatabase.transaction {
        delete("playlist_item", "playlist = ?", arrayOf(id.toString()))
        delete("playlist", "id = ?", arrayOf(id.toString()))
    }

    private fun writeItems(db: SQLiteDatabase, id: Long, keys: List<String>) = keys.forEachIndexed { i, k ->
        db.insert("playlist_item", null, ContentValues().apply { put("playlist", id); put("pos", i); put("track_key", k) })
    }

    private inline fun <R> SQLiteDatabase.transaction(block: SQLiteDatabase.() -> R): R {
        beginTransaction()
        try {
            val r = block()
            setTransactionSuccessful()
            return r
        } finally {
            endTransaction()
        }
    }

    private fun Track.values(s: Stamp) = ContentValues().apply {
        put("id", id); put("modified", s.modified); put("size", s.size); put("tagged", if (s.tagged) 1 else 0)
        put("title", title); put("artists", artists.joinToString(SEP)); put("album", album); put("album_artist", albumArtist)
        put("genres", genres.joinToString(SEP)); put("year", year); put("disc", disc); put("number", number)
        put("duration", durationMs); put("mime", mime); put("folder", folder); put("file_name", fileName); put("date_added", dateAdded)
        put("rg_tg", gain.trackGain); put("rg_tp", gain.trackPeak); put("rg_ag", gain.albumGain); put("rg_ap", gain.albumPeak)
    }

    private fun Cursor.toTrack(): Track {
        fun s(n: String) = getString(getColumnIndexOrThrow(n))
        fun i(n: String) = getColumnIndexOrThrow(n).let { if (isNull(it)) null else getInt(it) }
        fun f(n: String) = getColumnIndexOrThrow(n).let { if (isNull(it)) null else getFloat(it) }
        return Track(
            id = getLong(getColumnIndexOrThrow("id")),
            title = s("title"),
            artists = s("artists").split(SEP).filter { it.isNotEmpty() },
            album = s("album"),
            albumArtist = s("album_artist"),
            genres = s("genres").split(SEP).filter { it.isNotEmpty() },
            year = i("year"), disc = i("disc"), number = i("number"),
            durationMs = getLong(getColumnIndexOrThrow("duration")),
            mime = s("mime"), folder = s("folder"), fileName = s("file_name"),
            dateAdded = getLong(getColumnIndexOrThrow("date_added")),
            gain = ReplayGainTags(f("rg_tg"), f("rg_tp"), f("rg_ag"), f("rg_ap")),
        )
    }

    private companion object {
        const val SEP = "\u001f"
    }
}
