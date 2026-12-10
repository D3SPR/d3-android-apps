package dev.d3spr.darkfield.music.library

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Marked lyrics, mirrored to a plain JSON file after every change so the
 * music library session on caspian can pick them up with
 * `adb pull /sdcard/Android/data/dev.d3spr.darkfield.music/files/lyric-flags.json`
 * (works on release builds too, unlike reading the database with run-as).
 */
object LyricFlags {
    const val FILE = "lyric-flags.json"

    fun export(context: Context, flags: List<LyricFlag>) {
        val dir = context.getExternalFilesDir(null) ?: return
        val json = JSONObject()
            .put("note", "Lyrics marked in Darkfield Music. 'file' is relative to /sdcard. 'edited' is the corrected LRC or plain text, if any.")
            .put("flags", JSONArray(flags.map(::toJson)))
        write(dir, FILE, json)
    }

    /** Writes [json] to [name] in [dir] through a temp file, so a reader never sees half of it. */
    fun write(dir: File, name: String, json: JSONObject) {
        try {
            val tmp = File(dir, "$name.tmp")
            tmp.writeText(json.toString(2))
            tmp.renameTo(File(dir, name))
        } catch (e: Exception) {
            Log.w("LyricFlags", "couldn't write $name", e)
        }
    }

    fun toJson(f: LyricFlag): JSONObject = JSONObject()
        .put("file", f.file)
        .put("title", f.title)
        .put("artist", f.artist)
        .put("album", f.album)
        .put("mistimed", f.mistimed)
        .put("incorrect", f.incorrect)
        .put("edited", f.edited ?: JSONObject.NULL)
        .put("updated", f.updated)
}
