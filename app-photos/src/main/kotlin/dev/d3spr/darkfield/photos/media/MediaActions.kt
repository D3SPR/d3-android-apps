package dev.d3spr.darkfield.photos.media

import android.app.PendingIntent
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import dev.d3spr.darkfield.photos.PhotosApp
import dev.d3spr.darkfield.photos.edit.Export
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Changes to the library go through MediaStore's system dialogs. Nothing is
 * ever hard-deleted: "trash" moves items to the system trash, where Android
 * keeps them for 30 days and [restore] can bring them back.
 */
class MediaActions(
    private val context: Context,
    private val scope: CoroutineScope,
    private val launch: (PendingIntent, () -> Unit) -> Unit,
) {
    fun trash(items: Collection<Media>, done: () -> Unit = {}) = request(items, done) {
        MediaStore.createTrashRequest(context.contentResolver, items.map { it.uri }, true)
    }

    fun restore(items: Collection<Media>, done: () -> Unit = {}) = request(items, done) {
        MediaStore.createTrashRequest(context.contentResolver, items.map { it.uri }, false)
    }

    fun favorite(items: Collection<Media>, on: Boolean, done: () -> Unit = {}) = request(items, done) {
        MediaStore.createFavoriteRequest(context.contentResolver, items.map { it.uri }, on)
    }

    /** Edited photos go out as rendered copies, the way they look here. */
    fun share(items: Collection<Media>) {
        if (items.isEmpty()) return
        val edits = (context.applicationContext as PhotosApp).edits.active.value
        scope.launch {
            val uris = ArrayList<Uri>(items.map { m ->
                edits[m.id]?.let { r -> runCatching { Export.edited(context, m, r) }.getOrNull() } ?: m.uri
            })
            send(items, uris)
        }
    }

    private fun send(items: Collection<Media>, uris: ArrayList<Uri>) {
        val type = when {
            items.all { it.isVideo } -> "video/*"
            items.none { it.isVideo } -> "image/*"
            else -> "*/*"
        }
        val send = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }
        send.setType(type)
        send.clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun request(items: Collection<Media>, done: () -> Unit, make: () -> PendingIntent) {
        if (items.isNotEmpty()) launch(make(), done)
    }
}

@Composable
fun rememberMediaActions(): MediaActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pending = remember { arrayOfNulls<() -> Unit>(1) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) pending[0]?.invoke()
        pending[0] = null
    }
    val current = rememberUpdatedState(launcher)
    return remember(context) {
        MediaActions(context, scope) { intent, done ->
            pending[0] = done
            current.value.launch(IntentSenderRequest.Builder(intent.intentSender).build())
        }
    }
}
