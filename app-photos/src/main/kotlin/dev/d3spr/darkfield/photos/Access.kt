package dev.d3spr.darkfield.photos

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.photos.ui.Ground
import dev.d3spr.darkfield.photos.ui.HudCard

/**
 * Storage access. Photos asks for All files access up front: edits are saved
 * as small recipe files beside each photo in DCIM, and Android only lets an
 * app write non-media files there with it. Media-only access still works for
 * browsing if it's refused; edits then keep their recipes inside the app.
 */
object Access {
    val mediaPermissions: Array<String> =
        if (Build.VERSION.SDK_INT >= 33) {
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.ACCESS_MEDIA_LOCATION)
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.ACCESS_MEDIA_LOCATION)
        }

    fun allFiles(): Boolean = Environment.isExternalStorageManager()

    fun media(context: Context): Boolean =
        allFiles() || mediaPermissions.dropLast(1).all { granted(context, it) } ||
            (Build.VERSION.SDK_INT >= 34 && granted(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))

    /** Without this, MediaStore strips GPS out of EXIF, even with All files access. */
    fun location(context: Context): Boolean = granted(context, Manifest.permission.ACCESS_MEDIA_LOCATION)

    private fun granted(context: Context, p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED

    fun allFilesIntent(context: Context) =
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
}

/** The first-launch card. Shown until there's at least media access. */
@Composable
fun AccessScreen(onChanged: () -> Unit) {
    val c = Darkfield.colors
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onChanged() }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        // Location comes as a normal runtime prompt once files access is in.
        if (Access.allFiles() && !Access.location(context)) ask.launch(arrayOf(Manifest.permission.ACCESS_MEDIA_LOCATION))
        onChanged()
    }
    Box(Modifier.fillMaxSize().background(Ground).padding(DarkfieldSpace.edge), contentAlignment = Alignment.Center) {
        HudCard(Modifier.fillMaxWidth(), tag = "photos", tagOn = true) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("All files access", color = c.ink, style = Darkfield.type.title)
                Text(
                    "Edits are saved as small recipe files next to each photo, so the original is never touched " +
                        "and \"revert\" always works. Android only allows that with All files access.",
                    color = c.inkDim, style = Darkfield.type.body,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    Tag("media only") { ask.launch(Access.mediaPermissions) }
                    Tag("grant", on = true) { settings.launch(Access.allFilesIntent(context)) }
                }
            }
        }
    }
}

/** Once in, make sure the location permission was asked for at least once. */
@Composable
fun AskLocationOnce() {
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (!Access.location(context)) ask.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
    }
}
