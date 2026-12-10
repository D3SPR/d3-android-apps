package dev.d3spr.darkfield.music.ui

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.Player
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.decode.BitmapFactoryDecoder
import coil3.map.Mapper
import dev.d3spr.darkfield.music.art.ArtProvider
import dev.d3spr.darkfield.music.library.LibraryDb
import dev.d3spr.darkfield.music.library.Track
import dev.d3spr.darkfield.music.playback.PlaybackService
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders the real screens over a made-up library and a made-up player
 * state, and writes PNGs to build/screens, to check them against the
 * boards before mobius.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xxhdpi")
class ScreensTest {
    @get:Rule val compose = createEmptyComposeRule()

    private lateinit var tracks: List<Track>

    @Before
    fun setup() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        // No real service here: the controller fails to bind and the test hands the UI a state instead.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        tracks = ALBUMS.flatMapIndexed { a, album ->
            album.songs.mapIndexed { n, title ->
                Track(
                    id = (a * 100 + n + 1).toLong(), title = title, artists = listOf(album.artist), album = album.title,
                    albumArtist = album.artist, genres = listOf(album.genre), year = album.year, disc = 1, number = n + 1,
                    durationMs = 150_000L + (title.length * 7_919L % 140_000L), mime = "audio/flac",
                    folder = "music/songs/${album.artist}/${album.title}/", fileName = "%02d %s.flac".format(n + 1, title),
                    dateAdded = 1_760_000_000L - a * 86_400L,
                )
            }
        }
        FakeMediaStore.tracks = tracks
        Robolectric.setupContentProvider(FakeMediaStore::class.java, "media")
        Robolectric.setupContentProvider(ArtProvider::class.java, "dev.d3spr.darkfield.music.art")
        LibraryDb(app).apply {
            upsert(tracks.map { it to LibraryDb.Stamp(modified = 1, size = 1, tagged = true) })
            createPlaylist("night drive", tracks.filter { it.number == 2 }.map { it.key })
            createPlaylist("focus", tracks.filter { it.number == 1 }.map { it.key })
            // The song playing in the shots: liked a few times, and its lyrics hand-edited.
            val now = tracks.filter { it.album == ALBUMS[2].title }[3]
            repeat(4) { vote(now.key, up = true) }
            vote(now.key, up = false)
            setLyricFlag(
                dev.d3spr.darkfield.music.library.LyricFlag.of(now).copy(
                    mistimed = true,
                    edited = "[00:00.00]Platform lights in a row\n[00:04.00]Every carriage half asleep\n[00:08.00]You said the last train waits for no one\n" +
                        "[00:12.00]But it waited for me\n[00:16.00]\n[00:20.00]Doors close, the city folds away",
                ),
            )
            close()
        }
        val art = File(app.cacheDir, "art").apply { mkdirs() }
        // Robolectric's resolver won't hand Coil a descriptor from the art provider, so point
        // its URIs straight at the provider's cache, where the stand-in sleeves are written;
        // and its native graphics have no ImageDecoder, so decode with BitmapFactory.
        val toFile = Mapper<android.net.Uri, File> { uri, _ ->
            if (uri.authority == ArtProvider.AUTHORITY) File(art, "${uri.pathSegments.last()}.jpg") else null
        }
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(app).components { add(toFile); add(BitmapFactoryDecoder.Factory()) }.build())
        ALBUMS.forEachIndexed { a, album ->
            val bmp = sleeve(album.hues)
            album.songs.indices.forEach { n ->
                File(art, "${a * 100 + n + 1}.jpg").outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            }
        }
    }

    /** Stand-in cover art: a diagonal two-hue gradient with a soft band across it. */
    private fun sleeve(hues: Pair<Float, Float>): Bitmap {
        val px = 400
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val from = Color.HSVToColor(floatArrayOf(hues.first, 0.55f, 0.75f))
        val to = Color.HSVToColor(floatArrayOf(hues.second, 0.65f, 0.35f))
        c.drawRect(0f, 0f, px.toFloat(), px.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, px.toFloat(), px.toFloat(), from, to, Shader.TileMode.CLAMP) })
        c.drawCircle(px * 0.68f, px * 0.36f, px * 0.22f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 255, 255, 255) })
        return bmp
    }

    private fun shot(name: String) {
        // Coil decodes covers off the main thread, outside what Compose waits for.
        repeat(8) { compose.mainClock.advanceTimeBy(250); Thread.sleep(150) }
        compose.waitForIdle()
        val bmp = compose.onRoot().captureToImage().asAndroidBitmap()
        val dir = File("build/screens").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun waitFor(text: String) = compose.waitUntil(10_000) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun screens() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // Songs is the first tab, A to Z.
            waitFor("Baseline")
            // Album 3, song 4 playing, the rest of the album and a "play next" queued behind it.
            val album = tracks.filter { it.album == ALBUMS[2].title }
            val now = album[3]
            val upcoming = listOf(QueueEntry(4, tracks.first { it.album == ALBUMS[5].title }.id, next = true)) +
                album.drop(4).mapIndexed { i, t -> QueueEntry(5 + i, t.id, next = false) }
            scenario.onActivity { activity ->
                ViewModelProvider(activity)[MusicModel::class.java].player.show(
                    PlayerState(
                        connected = true, trackId = now.id, index = 3, isPlaying = true, playWhenReady = true,
                        durationMs = now.durationMs, repeat = Player.REPEAT_MODE_OFF, upcoming = upcoming,
                        count = 4 + upcoming.size, format = "FLAC 16/44.1", gainDb = -6.2f,
                    ),
                )
            }
            waitFor(now.title)
            shot("0-songs")
            compose.onAllNodesWithText("albums", ignoreCase = true)[0].performClick()
            waitFor(ALBUMS[0].title)
            shot("1-library")
            compose.onNodeWithText("SHUFFLE", substring = true).performClick()
            waitFor("albums ·")
            shot("1b-shuffle-all")
            compose.onNodeWithText("cancel", ignoreCase = true).performClick()
            compose.mainClock.advanceTimeBy(500)

            compose.onAllNodesWithText(now.title)[0].performClick()
            waitFor("QUEUE")
            shot("2-now-playing")

            compose.onAllNodesWithText("QUEUE", substring = true)[0].performClick()
            compose.mainClock.advanceTimeBy(1_000)
            shot("3-queue")

            repeat(2) {
                scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                compose.mainClock.advanceTimeBy(1_000)
                compose.waitForIdle()
            }
            compose.onAllNodesWithText(ALBUMS[3].title)[0].performClick()
            waitFor(ALBUMS[3].songs[0])
            shot("4-album")

            // Back to Now Playing for the second-level bits.
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.mainClock.advanceTimeBy(1_000)
            compose.onAllNodesWithText(now.title)[0].performClick()
            waitFor("QUEUE")
            compose.onNodeWithText("LYRICS").performClick()
            waitFor("Platform lights")
            shot("5-lyrics")
            compose.onNodeWithText("MISTIMED · EDITED").performClick()
            waitFor("drop my edit")
            shot("6-lyric-marks")
            compose.onNodeWithText("close", ignoreCase = true).performClick()
            compose.mainClock.advanceTimeBy(500)
            compose.onNodeWithText("⋯").performClick()
            waitFor("move to trash")
            shot("7-more")
            compose.onNodeWithText("close", ignoreCase = true).performClick()
            compose.mainClock.advanceTimeBy(500)

            compose.onNodeWithText("[−]").performClick()
            waitFor("Down vote counted")
            shot("8-dislike-note")
        }
    }

    private class Album(val title: String, val artist: String, val genre: String, val year: Int, val hues: Pair<Float, Float>, val songs: List<String>)

    private companion object {
        val ALBUMS = listOf(
            Album("Low Tide Signals", "Harbour Lights", "Ambient", 2021, 190f to 230f, listOf("Sounding", "Brine", "Pilot Lamp", "Slack Water", "Leeward")),
            Album("Copper Wire Summer", "The Ostinatos", "Indie", 2019, 25f to 350f, listOf("Solder", "Long Weekend", "Ohm", "Static on the Line", "Fuse Box", "Ground")),
            Album("Night Market", "Kestrel Ward", "Electronic", 2023, 290f to 250f, listOf("Lantern Row", "Street Food", "Neon Haggle", "Last Train", "Closing Shutters", "Dawn Bus", "Receipt")),
            Album("Fieldnotes", "Ada Marrow", "Folk", 2016, 90f to 50f, listOf("Hedgerow", "Stile", "Wren", "Ordnance")),
            Album("Parallax", "Sable Unit", "Electronic", 2024, 170f to 280f, listOf("Offset", "Baseline", "Drift Correction", "Vanishing Point", "Lens")),
            Album("Glasshouse", "June Arcade", "Pop", 2022, 330f to 20f, listOf("Condensation", "Fern", "Panes", "Greenhouse Effect")),
            Album("Darkfield", "Reef Theory", "Ambient", 2020, 160f to 200f, listOf("Lagoon", "Coral Clock", "Spit", "Outer Ring", "Salt")),
            Album("Slow Machines", "Kestrel Ward", "Electronic", 2018, 40f to 10f, listOf("Gearing", "Idle", "Torque", "Coast")),
        )
    }
}
