package dev.d3spr.darkfield.music.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import dev.d3spr.darkfield.music.MusicApp
import dev.d3spr.darkfield.music.library.Track
import dev.d3spr.darkfield.music.lyrics.Lrc
import dev.d3spr.darkfield.music.lyrics.Lyrics
import dev.d3spr.darkfield.music.lyrics.LyricsSource

/** What the screens share, kept across rotation: the player connection, the library, lyrics. */
class MusicModel(app: Application) : AndroidViewModel(app) {
    private val music = app as MusicApp
    val player = PlayerConnection(app)
    val library get() = music.library
    val settings get() = music.settings
    private val lyrics = LyricsSource(app)

    /** Jack's own edit wins over the file's lyrics until the file is fixed. */
    suspend fun lyricsFor(t: Track): Lyrics? =
        library.snapshot.lyricFlags[t.key]?.edited?.let(Lrc::parse) ?: lyrics.load(t, settings.value.lyricsTree)

    fun forgetLyrics() = lyrics.forget()

    override fun onCleared() = player.release()
}
