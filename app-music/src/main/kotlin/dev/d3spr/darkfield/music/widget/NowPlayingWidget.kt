package dev.d3spr.darkfield.music.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.TypedValue
import android.view.KeyEvent
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.media3.common.Player
import dev.d3spr.darkfield.design.DarkfieldAccent
import dev.d3spr.darkfield.design.DarkfieldColors
import dev.d3spr.darkfield.design.tokens.DarkfieldTokens
import dev.d3spr.darkfield.music.MusicApp
import dev.d3spr.darkfield.music.R
import dev.d3spr.darkfield.music.art.ArtProvider
import dev.d3spr.darkfield.music.art.Tint
import dev.d3spr.darkfield.music.library.Track
import dev.d3spr.darkfield.music.playback.Ids
import dev.d3spr.darkfield.music.playback.PlaybackService
import dev.d3spr.darkfield.music.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What the widget shows: the song, whether it's going, and its album position. */
private data class Showing(val track: Track, val playing: Boolean, val position: String?, val art: Bitmap?, val accent: Color)

/**
 * The home screen's now playing: the sleeve (art in a dashed outline, like
 * the app's Now Playing), title and artist, and three keys. The play key
 * takes the art's tint. Text goes through RemoteViews so it can be
 * JetBrains Mono; Glance only offers system fonts.
 */
class NowPlayingWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val showing = showing(context)
        provideContent { Content(context, showing) }
    }

    companion object {
        /** Redraws every placed widget. Cheap when there are none. */
        fun refresh(context: Context) {
            val app = context.applicationContext
            CoroutineScope(Dispatchers.Default).launch { runCatching { NowPlayingWidget().updateAll(app) } }
        }
    }
}

class NowPlayingWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NowPlayingWidget()
}

/** The live player when the service is up, else the queue saved for after a reboot. */
private suspend fun showing(context: Context): Showing? {
    val app = context.applicationContext as MusicApp
    val live = withContext(Dispatchers.Main) {
        PlaybackService.live?.let { p -> p.currentMediaItem?.mediaId?.let(Ids::trackId) to (p.playWhenReady && p.playbackState != Player.STATE_ENDED) }
    }
    val (trackId, playing) = live ?: (app.queue.value.let { q -> q.trackIds.getOrNull(q.index) } to false)
    trackId ?: return null
    val lib = withTimeoutOrNull(5_000) { app.library.state.first { it.loaded } }?.snapshot ?: return null
    val track = lib.byId[trackId] ?: return null
    val album = lib.albumByKey[track.albumKey]
    val position = album?.let { "%02d/%02d".format(track.number ?: (it.tracks.indexOf(track) + 1), it.tracks.size) }
    val art = withContext(Dispatchers.IO) { art(context, trackId) }
    return Showing(track, playing, position, art, accentOf(context, art))
}

/** The sleeve art, small: a widget's bitmaps all travel to the launcher. */
private fun art(context: Context, trackId: Long): Bitmap? = runCatching {
    val uri = ArtProvider.uri(trackId)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= ART_PX) sample *= 2
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
}.getOrNull()

/** The same tint the app takes from the art: its hue at Darkfield's accent lightness. */
private fun accentOf(context: Context, art: Bitmap?): Color {
    val base = DarkfieldAccent.pair(context).accent
    art ?: return base
    val small = Bitmap.createScaledBitmap(art, 48, 48, true)
    val px = IntArray(48 * 48).also { small.getPixels(it, 0, 48, 0, 0, 48, 48) }
    val hue = Tint.dominantHue(px) ?: return base
    return Color(Tint.retint(base.toArgb(), hue))
}

private const val ART_PX = 192
private val C = DarkfieldColors.Default

@Composable
private fun Content(context: Context, s: Showing?) {
    Row(
        GlanceModifier
            .fillMaxSize()
            .background(C.frame)
            .cornerRadius(DarkfieldTokens.Dimens.windowRadius)
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .clickable(actionStartActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Sleeve(s?.art)
        Spacer(GlanceModifier.width(10.dp))
        Column(GlanceModifier.defaultWeight()) {
            if (s == null) {
                Mono(context, "MUSIC", C.inkDim, 9f, bold = true)
                Spacer(GlanceModifier.height(2.dp))
                Mono(context, "Nothing queued", C.ink, 13f, modifier = GlanceModifier.fillMaxWidth())
            } else {
                Mono(context, listOfNotNull(if (s.playing) "NOW PLAYING" else "PAUSED", s.position).joinToString(" · "), C.inkDim, 9f, bold = true)
                Spacer(GlanceModifier.height(2.dp))
                Mono(context, s.track.title, C.ink, 13f, bold = true, modifier = GlanceModifier.fillMaxWidth())
                Mono(context, s.track.artist.uppercase(), C.inkDim, 10f, modifier = GlanceModifier.fillMaxWidth())
            }
        }
        if (s != null) {
            Key(context, "◀◀", C.inkDim, Control.PREVIOUS)
            Key(context, if (s.playing) "‖" else "▶", s.accent, Control.TOGGLE, size = 16f)
            Key(context, "▶▶", C.inkDim, Control.NEXT)
        }
    }
}

/** The art in its dashed sleeve, or an empty sleeve. */
@Composable
private fun Sleeve(art: Bitmap?) {
    Box(
        GlanceModifier.size(52.dp).background(ImageProvider(R.drawable.widget_sleeve)).padding(4.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (art != null) Image(
            ImageProvider(art), contentDescription = null,
            modifier = GlanceModifier.fillMaxSize().cornerRadius(8.dp), contentScale = ContentScale.Crop,
        )
    }
}

@Composable
private fun Key(context: Context, glyph: String, color: Color, cmd: String, size: Float = 12f) {
    Box(
        GlanceModifier.size(40.dp).cornerRadius(20.dp)
            .clickable(actionRunCallback<Control>(actionParametersOf(Control.CMD to cmd))),
        contentAlignment = Alignment.Center,
    ) { Mono(context, glyph, color, size, bold = true) }
}

/** One line of JetBrains Mono, through a RemoteViews TextView that names the font. */
@Composable
private fun Mono(context: Context, text: String, color: Color, sp: Float, bold: Boolean = false, modifier: GlanceModifier = GlanceModifier) {
    val rv = RemoteViews(context.packageName, if (bold) R.layout.widget_text_bold else R.layout.widget_text).apply {
        setTextViewText(R.id.text, text)
        setTextColor(R.id.text, color.toArgb())
        setTextViewTextSize(R.id.text, TypedValue.COMPLEX_UNIT_SP, sp)
    }
    AndroidRemoteViews(rv, modifier)
}

/**
 * The widget's keys. With the service up they go straight to the player.
 * With it gone (after a reboot) only play makes sense: it starts the
 * service with a media button press, which resumes the saved queue.
 */
class Control : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val cmd = parameters[CMD] ?: return
        withContext(Dispatchers.Main) {
            val p = PlaybackService.live
            when {
                p == null -> if (cmd == TOGGLE && (context.applicationContext as MusicApp).queue.value.trackIds.isNotEmpty()) {
                    ContextCompat.startForegroundService(
                        context,
                        Intent(Intent.ACTION_MEDIA_BUTTON).setClass(context, PlaybackService::class.java)
                            .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY)),
                    )
                }
                cmd == TOGGLE -> if (p.playWhenReady && p.playbackState != Player.STATE_ENDED) p.pause() else {
                    if (p.playbackState == Player.STATE_IDLE) p.prepare()
                    if (p.playbackState == Player.STATE_ENDED) p.seekToDefaultPosition()
                    p.play()
                }
                cmd == NEXT -> p.seekToNextMediaItem()
                cmd == PREVIOUS -> p.seekToPrevious()
            }
        }
    }

    companion object {
        val CMD = ActionParameters.Key<String>("cmd")
        const val TOGGLE = "toggle"
        const val NEXT = "next"
        const val PREVIOUS = "previous"
    }
}
