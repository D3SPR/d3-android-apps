package dev.d3spr.darkfield.clock.ui

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.clock.data.Clock
import dev.d3spr.darkfield.clock.data.Sound
import dev.d3spr.darkfield.clock.ring.soundUri
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.components.AccentPicker
import dev.d3spr.darkfield.design.components.DarkfieldDialog
import dev.d3spr.darkfield.design.components.DarkfieldRow
import dev.d3spr.darkfield.design.components.BlockToggle
import dev.d3spr.darkfield.design.components.Tag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The clock's default sound by name; null is whatever the phone's alarm sound is. */
fun soundName(sound: Sound?) = sound?.name ?: "phone alarm"

/** The cog: the accent, and what alarms ring with unless they have their own. */
@Composable
fun ClockSettings(onDismiss: () -> Unit) {
    val data by Clock.state.collectAsState()
    var picking by remember { mutableStateOf(false) }
    DarkfieldDialog("settings", onDismiss, actions = { Tag("done", on = true, onClick = onDismiss) }) {
        AccentPicker()
        DarkfieldRow("sound", "alarms & timers · ${soundName(data.defaultSound)}", onClick = { picking = true }) {
            Tag("pick", onClick = { picking = true })
        }
    }
    if (picking) SoundPicker(
        title = "default sound",
        current = data.defaultSound,
        noneLabel = "phone alarm",
        fallback = null,
        onPick = Clock::setDefaultSound,
        onDismiss = { picking = false },
    )
}

/**
 * Pick a sound: [noneLabel] (no sound of its own), the Darkfield chime, the
 * phone's alarm tones, or any audio file. Tapping one plays a preview;
 * USE keeps it. [fallback] is what "none" actually plays, for its preview.
 */
@Composable
fun SoundPicker(
    title: String,
    current: Sound?,
    noneLabel: String,
    fallback: Sound? = Clock.data.defaultSound,
    onPick: (Sound?) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var selected by remember { mutableStateOf(current) }
    val preview = remember { Preview(context) }
    DisposableEffect(Unit) { onDispose { preview.stop() } }
    val tones by produceState(emptyList<Sound>()) { value = withContext(Dispatchers.IO) { alarmTones(context) } }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        // Keep reading it after a reboot, when the alarm needs it.
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val s = Sound(uri.toString(), displayName(context, uri))
        selected = s
        preview.play(soundUri(context, s))
    }

    // A file picked earlier isn't among the tones, so it keeps its own row.
    val options: List<Sound?> = buildList {
        add(null); add(Sound.Chime); addAll(tones)
        listOf(current, selected).forEach { s -> if (s != null && s !in this) add(s) }
    }
    DarkfieldDialog(
        title = title,
        onDismiss = onDismiss,
        actions = {
            Tag("file…", onClick = { file.launch(arrayOf("audio/*")) })
            Tag("cancel", onClick = onDismiss)
            Tag("use", on = true, onClick = { onPick(selected); onDismiss() })
        },
    ) {
        LazyColumn(Modifier.heightIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            itemsIndexed(options, key = { _, s -> s?.uri ?: "" }) { i, s ->
                val on = s == selected
                val choose = {
                    selected = s
                    preview.play(s?.let { soundUri(context, it) } ?: fallback?.let { soundUri(context, it) } ?: phoneAlarm(context))
                }
                DarkfieldRow(
                    lead = "%02d".format(i),
                    detail = s?.name ?: noneLabel,
                    active = on,
                    leadColor = Darkfield.colors.accent,
                    onClick = choose,
                ) { BlockToggle(on, { choose() }) }
            }
        }
    }
}

private fun phoneAlarm(context: Context): Uri? =
    RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)

/** The phone's alarm tones, by title. */
private fun alarmTones(context: Context): List<Sound> = runCatching {
    val rm = RingtoneManager(context).apply { setType(RingtoneManager.TYPE_ALARM) }
    val c = rm.cursor
    buildList {
        while (c.moveToNext()) add(Sound(rm.getRingtoneUri(c.position).toString(), c.getString(RingtoneManager.TITLE_COLUMN_INDEX).lowercase()))
    }.distinctBy { it.uri }
}.getOrDefault(emptyList())

private fun displayName(context: Context, uri: Uri): String =
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()?.substringBeforeLast('.')?.lowercase() ?: "a file"

/** One preview at a time, on the alarm stream so it sounds like the real thing. */
private class Preview(private val context: Context) {
    private var playing: Ringtone? = null

    fun play(uri: Uri?) {
        stop()
        uri ?: return
        playing = RingtoneManager.getRingtone(context, uri)?.apply {
            audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            runCatching { play() }
        }
    }

    fun stop() {
        playing?.stop()
        playing = null
    }
}
