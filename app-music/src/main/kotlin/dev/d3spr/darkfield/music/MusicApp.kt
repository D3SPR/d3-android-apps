package dev.d3spr.darkfield.music

import android.app.Application
import dev.d3spr.darkfield.core.JsonStore
import dev.d3spr.darkfield.music.library.Library
import java.io.File

/** Holds the process-wide pieces the UI, the playback service and the widget share. */
class MusicApp : Application() {
    val library by lazy { Library(this) { settings.state.value.folders } }
    val settings by lazy { JsonStore(File(filesDir, "settings.json"), Settings.serializer()) { Settings() } }
    val queue by lazy { JsonStore(File(filesDir, "queue.json"), SavedQueue.serializer()) { SavedQueue() } }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    companion object {
        lateinit var instance: MusicApp
            private set
    }
}
