package dev.d3spr.darkfield.music.scrobble

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.d3spr.darkfield.core.JsonStore
import dev.d3spr.darkfield.music.MusicApp
import dev.d3spr.darkfield.music.Settings
import dev.d3spr.darkfield.music.library.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/** A finished play waiting to be sent. */
@Serializable
data class Listen(val artist: String, val title: String, val album: String, val albumArtist: String, val durationMs: Long, val startedAt: Long)

/**
 * ListenBrainz and Last.fm scrobbling, both off until Jack turns them on.
 * Plays queue on disk and go out through WorkManager once there's a network,
 * so nothing's lost offline. "Now playing" is best effort and never queued.
 */
class Scrobbler(private val context: Context, private val settings: JsonStore<Settings>) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val enabled get() = settings.value.scrobble.let { (it.listenBrainz && it.listenBrainzToken.isNotBlank()) || (it.lastFm && it.lastFmSession.isNotBlank()) }

    fun nowPlaying(t: Track) {
        if (!enabled) return
        val s = settings.value.scrobble
        val listen = t.toListen(System.currentTimeMillis())
        scope.launch {
            runCatching { if (s.listenBrainz) ListenBrainz.submit(s.listenBrainzToken, "playing_now", listOf(listen)) }
            runCatching { if (s.lastFm) LastFm.call(s, "track.updateNowPlaying", LastFm.trackParams(listen, withTimestamp = false)) }
        }
    }

    fun scrobble(t: Track, startedAt: Long) {
        val s = settings.value.scrobble
        val listen = t.toListen(startedAt)
        if (s.listenBrainz && s.listenBrainzToken.isNotBlank()) pending(context, LB).update { it + listen }
        if (s.lastFm && s.lastFmSession.isNotBlank()) pending(context, LASTFM).update { it + listen }
        if (enabled) flushSoon(context)
    }

    private fun Track.toListen(at: Long) = Listen(artists.firstOrNull() ?: artist, title, album, albumArtist, durationMs, at)

    companion object {
        const val LB = "listenbrainz"
        const val LASTFM = "lastfm"
        private val stores = HashMap<String, JsonStore<List<Listen>>>()

        /** One queue per service, so one being down never re-sends to the other. */
        @Synchronized
        fun pending(context: Context, service: String): JsonStore<List<Listen>> = stores.getOrPut(service) {
            JsonStore(File(context.filesDir, "scrobbles-$service.json"), ListSerializer(Listen.serializer())) { emptyList() }
        }

        fun flushSoon(context: Context) {
            val work = OneTimeWorkRequestBuilder<FlushWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("scrobble-flush", ExistingWorkPolicy.KEEP, work)
        }
    }

    class FlushWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            val s = (applicationContext as MusicApp).settings.value.scrobble
            var retry = false
            var more = false
            for (service in listOf(LB, LASTFM)) {
                val store = pending(applicationContext, service)
                // Last.fm takes at most 50 per call.
                val batch = store.value.take(50)
                if (batch.isEmpty()) continue
                try {
                    when (service) {
                        LB -> if (s.listenBrainz && s.listenBrainzToken.isNotBlank()) ListenBrainz.submit(s.listenBrainzToken, "import", batch) else continue
                        else -> if (s.lastFm && s.lastFmSession.isNotBlank()) LastFm.scrobble(s, batch) else continue
                    }
                    store.update { it.drop(batch.size) }
                    more = more || store.value.isNotEmpty()
                } catch (e: Exception) {
                    Log.w("Scrobbler", "$service flush failed, will retry", e)
                    retry = true
                }
            }
            if (more && !retry) flushSoon(applicationContext)
            return if (retry) Result.retry() else Result.success()
        }
    }
}

object ListenBrainz {
    /** [type] is `single`, `import` (several) or `playing_now`. */
    fun submit(token: String, type: String, listens: List<Listen>) {
        val payload = JSONArray()
        for (l in listens) payload.put(
            JSONObject().apply {
                if (type != "playing_now") put("listened_at", l.startedAt / 1000)
                put(
                    "track_metadata",
                    JSONObject()
                        .put("artist_name", l.artist)
                        .put("track_name", l.title)
                        .put("release_name", l.album)
                        .put("additional_info", JSONObject().put("duration_ms", l.durationMs).put("media_player", "Darkfield Music").put("submission_client", "darkfield-music")),
                )
            },
        )
        val body = JSONObject().put("listen_type", if (type == "import" && listens.size == 1) "single" else type).put("payload", payload)
        Http.post("https://api.listenbrainz.org/1/submit-listens", body.toString(), "application/json", mapOf("Authorization" to "Token $token"))
    }
}

object LastFm {
    private const val API = "https://ws.audioscrobbler.com/2.0/"

    fun trackParams(l: Listen, withTimestamp: Boolean, i: Int? = null): Map<String, String> {
        val sfx = i?.let { "[$it]" }.orEmpty()
        return buildMap {
            put("artist$sfx", l.artist)
            put("track$sfx", l.title)
            if (l.album.isNotBlank()) put("album$sfx", l.album)
            if (l.albumArtist.isNotBlank()) put("albumArtist$sfx", l.albumArtist)
            put("duration$sfx", (l.durationMs / 1000).toString())
            if (withTimestamp) put("timestamp$sfx", (l.startedAt / 1000).toString())
        }
    }

    fun scrobble(s: Settings.Scrobble, listens: List<Listen>) {
        val params = HashMap<String, String>()
        listens.forEachIndexed { i, l -> params += trackParams(l, withTimestamp = true, i = i) }
        call(s, "track.scrobble", params)
    }

    /** A session key from username and password, once; only the key is kept. */
    fun session(apiKey: String, secret: String, user: String, password: String): String {
        val json = JSONObject(signedPost(apiKey, secret, null, "auth.getMobileSession", mapOf("username" to user, "password" to password)))
        return json.getJSONObject("session").getString("key")
    }

    fun call(s: Settings.Scrobble, method: String, params: Map<String, String>): String =
        signedPost(s.lastFmApiKey, s.lastFmSecret, s.lastFmSession, method, params)

    private fun signedPost(apiKey: String, secret: String, sk: String?, method: String, params: Map<String, String>): String {
        val all = params + mapOf("method" to method, "api_key" to apiKey) + (sk?.let { mapOf("sk" to it) } ?: emptyMap())
        val sig = md5(all.toSortedMap().entries.joinToString("") { it.key + it.value } + secret)
        val body = (all + mapOf("api_sig" to sig, "format" to "json")).entries.joinToString("&") {
            "${URLEncoder.encode(it.key, "UTF-8")}=${URLEncoder.encode(it.value, "UTF-8")}"
        }
        return Http.post(API, body, "application/x-www-form-urlencoded", emptyMap())
    }

    private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}

private object Http {
    fun post(url: String, body: String, type: String, headers: Map<String, String>): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15_000
            c.readTimeout = 15_000
            c.doOutput = true
            c.setRequestProperty("Content-Type", type)
            headers.forEach(c::setRequestProperty)
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
            if (code !in 200..299) throw java.io.IOException("HTTP $code from $url: ${text.take(200)}")
            return text
        } finally {
            c.disconnect()
        }
    }
}
