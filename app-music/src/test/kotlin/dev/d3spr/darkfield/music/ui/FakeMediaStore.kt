package dev.d3spr.darkfield.music.ui

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import dev.d3spr.darkfield.music.library.Track

/**
 * MediaStore's audio table for the screenshot test: the same songs the test
 * seeds into the library, with matching stamps, so the start-up scan keeps
 * them instead of pruning them as gone.
 */
class FakeMediaStore : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor =
        MatrixCursor(projection ?: emptyArray()).apply {
            tracks.forEach { t ->
                addRow(
                    arrayOf<Any?>(
                        t.id, t.title, t.artist, t.album, t.albumArtist, t.genres.joinToString(";"), t.year,
                        (t.disc ?: 0) * 1000 + (t.number ?: 0), t.disc?.toString(), t.durationMs, t.mime,
                        t.folder, t.fileName, t.dateAdded, 1L, 1L,
                    ),
                )
            }
        }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        var tracks: List<Track> = emptyList()
    }
}
