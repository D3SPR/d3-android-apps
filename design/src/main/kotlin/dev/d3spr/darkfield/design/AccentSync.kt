package dev.d3spr.darkfield.design

import android.appwidget.AppWidgetManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.util.Log
import dev.d3spr.darkfield.core.JsonStore
import java.util.concurrent.Executors

/**
 * Every Darkfield app carries one of these (it comes in with `:design`'s
 * manifest), so the apps can hand the accent pick to each other. Only apps
 * signed with the same key get in: the permission is signature-level, and
 * `call` checks it itself since the manifest's `android:permission` doesn't
 * cover it. It's direct-boot aware, like the store it serves.
 */
class AccentProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        if (ctx.checkCallingPermission(AccentSync.PERMISSION) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("needs ${AccentSync.PERMISSION}")
        }
        val store = DarkfieldAccent.store(ctx)
        return when (method) {
            AccentSync.GET -> store.value.toBundle()
            AccentSync.SET -> {
                val incoming = extras?.toChoice() ?: return null
                // Newest wins, so two picks crossing in flight settle on the same one.
                val before = store.value
                val after = store.update { if (incoming.at > it.at) incoming else it }
                if (after != before) AccentSync.repaintWidgets(ctx)
                after.toBundle()
            }
            else -> null
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}

internal object AccentSync {
    const val PERMISSION = "dev.d3spr.darkfield.permission.ACCENT"
    const val GET = "get"
    const val SET = "set"
    private const val TAG = "DarkfieldAccent"

    /** Every Darkfield app; keep in step with the `<queries>` in `:design`'s manifest. */
    private val APPS = listOf("clock", "calendar", "files", "photos", "garage", "messages", "music").map { "dev.d3spr.darkfield.$it" }

    private val io = Executors.newSingleThreadExecutor { Thread(it, "darkfield-accent").apply { isDaemon = true } }

    private fun uri(pkg: String) = Uri.parse("content://$pkg.darkfield.accent")

    private fun siblings(context: Context) = APPS.filter { it != context.packageName }

    /** Hand [choice] to every other installed Darkfield app. */
    fun push(context: Context, choice: AccentChoice) = io.execute {
        val extras = choice.toBundle()
        for (pkg in siblings(context)) ask(context, pkg, SET, extras)
    }

    /** A first run: take the newest pick any sibling already has. */
    fun pull(context: Context, store: JsonStore<AccentChoice>) = io.execute {
        val newest = siblings(context).mapNotNull { ask(context, it, GET, null)?.toChoice() }.maxByOrNull { it.at } ?: return@execute
        store.update { if (newest.at > it.at) newest else it }
    }

    /**
     * Widgets don't recompose on their own, so ask this app's providers for an
     * update; Glance's receivers redraw every placed widget with the new pick.
     */
    fun repaintWidgets(context: Context) {
        runCatching {
            val widgets = AppWidgetManager.getInstance(context) ?: return
            for (info in widgets.getInstalledProvidersForPackage(context.packageName, null)) {
                val ids = widgets.getAppWidgetIds(info.provider)
                if (ids.isEmpty()) continue
                context.sendBroadcast(
                    Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                        .setComponent(info.provider)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids),
                )
            }
        }.onFailure { Log.w(TAG, "widget repaint failed", it) }
    }

    private fun ask(context: Context, pkg: String, method: String, extras: Bundle?): Bundle? = try {
        context.contentResolver.call(uri(pkg), method, null, extras)
    } catch (e: IllegalArgumentException) {
        null // not installed
    } catch (e: Exception) {
        Log.w(TAG, "$method to $pkg failed", e)
        null
    }
}

private fun AccentChoice.toBundle() = Bundle().apply {
    putFloat("hue", hue)
    putLong("at", at)
}

private fun Bundle.toChoice(): AccentChoice? {
    if (!containsKey("at")) return null
    val hue = getFloat("hue", Float.NaN).takeUnless { it.isNaN() } ?: DarkfieldAccent.DEFAULT_HUE
    return AccentChoice(hue = hue.mod(360f), at = getLong("at"))
}
