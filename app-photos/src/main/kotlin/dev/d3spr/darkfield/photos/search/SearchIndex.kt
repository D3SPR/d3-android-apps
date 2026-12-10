package dev.d3spr.darkfield.photos.search

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * What the indexer has learned about each photo, keyed by MediaStore id. A
 * row is redone when the file's modified date moves (TiDY never notices).
 * CLIP vectors are 512 int8s per photo, so 50k photos is 25 MB, not the
 * hundreds a JSON float list costs.
 */
class SearchIndex(context: Context) : SQLiteOpenHelper(context, "search.db", null, VERSION) {
    class Row(
        val id: Long,
        val modified: Long,
        val clip: ByteArray?,
        val text: String,
        val place: String,
        val placeLabel: String?,
    )

    override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging() }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE media (id INTEGER PRIMARY KEY, modified INTEGER NOT NULL, clip BLOB, place TEXT)")
        // docid = media id. unicode61 folds case and accents, so "cafe" finds "Café".
        db.execSQL("CREATE VIRTUAL TABLE words USING fts4(text, place, tokenize=unicode61 \"remove_diacritics=1\")")
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        db.execSQL("DROP TABLE IF EXISTS media")
        db.execSQL("DROP TABLE IF EXISTS words")
        onCreate(db)
    }

    /** id → modified for everything indexed, to diff against the library. */
    fun known(): Map<Long, Long> = readableDatabase.rawQuery("SELECT id, modified FROM media", null).use { c ->
        HashMap<Long, Long>(c.count * 2).apply { while (c.moveToNext()) put(c.getLong(0), c.getLong(1)) }
    }

    fun count(): Int = readableDatabase.rawQuery("SELECT count(*) FROM media", null).use { it.moveToFirst(); it.getInt(0) }

    fun put(rows: List<Row>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (r in rows) {
                db.insertWithOnConflict("media", null, ContentValues().apply {
                    put("id", r.id); put("modified", r.modified); put("clip", r.clip); put("place", r.placeLabel)
                }, SQLiteDatabase.CONFLICT_REPLACE)
                db.delete("words", "docid = ?", arrayOf(r.id.toString()))
                if (r.text.isNotEmpty() || r.place.isNotEmpty()) {
                    db.insert("words", null, ContentValues().apply { put("docid", r.id); put("text", r.text); put("place", r.place) })
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun remove(ids: Collection<Long>) {
        if (ids.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (id in ids) {
                db.delete("media", "id = ?", arrayOf(id.toString()))
                db.delete("words", "docid = ?", arrayOf(id.toString()))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Every CLIP vector, packed back to back for a brute-force scan. */
    fun vectors(): Pair<LongArray, ByteArray> =
        readableDatabase.rawQuery("SELECT id, clip FROM media WHERE clip IS NOT NULL", null).use { c ->
            val ids = LongArray(c.count)
            val all = ByteArray(c.count * Clip.DIM)
            var i = 0
            while (c.moveToNext()) {
                ids[i] = c.getLong(0)
                c.getBlob(1).copyInto(all, i * Clip.DIM)
                i++
            }
            ids to all
        }

    /**
     * Full-text matches for [terms], each a prefix: "rece" finds "receipt".
     * [column] narrows to "text" (words in the photo) or "place".
     */
    fun match(terms: List<String>, column: String? = null): Set<Long> {
        val clean = terms.map { it.replace(Regex("[^\\p{L}\\p{N}]"), "") }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) return emptySet()
        val q = clean.joinToString(" ") { (if (column != null) "$column:" else "") + it + "*" }
        return readableDatabase.rawQuery("SELECT docid FROM words WHERE words MATCH ?", arrayOf(q)).use { c ->
            HashSet<Long>().apply { while (c.moveToNext()) add(c.getLong(0)) }
        }
    }

    fun withText(): Set<Long> = readableDatabase.rawQuery("SELECT docid FROM words WHERE text != ''", null).use { c ->
        HashSet<Long>().apply { while (c.moveToNext()) add(c.getLong(0)) }
    }

    fun place(id: Long): String? =
        readableDatabase.rawQuery("SELECT place FROM media WHERE id = ?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    fun text(id: Long): String? =
        readableDatabase.rawQuery("SELECT text FROM words WHERE docid = ?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    private companion object { const val VERSION = 1 }
}
