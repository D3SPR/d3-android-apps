package dev.d3spr.darkfield.music.library

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Dislike notes, mirrored to JSON after every change like [LyricFlags]:
 * `adb pull /sdcard/Android/data/dev.d3spr.darkfield.music/files/song-feedback.json`
 */
object SongFeedback {
    const val FILE = "song-feedback.json"

    fun export(context: Context, notes: List<Feedback>) {
        val dir = context.getExternalFilesDir(null) ?: return
        val json = JSONObject()
            .put("note", "Notes left when disliking a song in Darkfield Music, newest first. 'file' is relative to /sdcard.")
            .put("feedback", JSONArray(notes.map(::toJson)))
        LyricFlags.write(dir, FILE, json)
    }

    fun toJson(f: Feedback): JSONObject = JSONObject()
        .put("file", f.file)
        .put("title", f.title)
        .put("artist", f.artist)
        .put("album", f.album)
        .put("text", f.text)
        .put("created", f.created)
}
