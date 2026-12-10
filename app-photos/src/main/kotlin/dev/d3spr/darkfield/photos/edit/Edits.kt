package dev.d3spr.darkfield.photos.edit

import android.content.Context
import android.os.Environment
import android.util.AtomicFile
import android.util.Log
import dev.d3spr.darkfield.core.JsonStore
import dev.d3spr.darkfield.core.StoreJson
import dev.d3spr.darkfield.photos.Access
import dev.d3spr.darkfield.photos.media.Media
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File

/**
 * Where recipes live. The portable copy is a hidden `.NAME.darkfield.json` next
 * to the photo (needs All files access), so it travels with the file to a
 * backup or another device. The app also keeps every recipe by MediaStore id,
 * which is what the grid reads and the fallback when there's no sidecar.
 */
class Edits(private val context: Context) {
    private val store = JsonStore(File(context.filesDir, "edits.json"), MapSerializer(Long.serializer(), Recipe.serializer())) { emptyMap() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Recipes in effect, by media id. Reverted ones are kept but left out here. */
    val active: StateFlow<Map<Long, Recipe>> = store.state
        .map { all -> all.filterValues { it.active && !it.isIdentity } }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** The newest recipe for [m], active or not: the sidecar if there is one, else the app's copy. */
    suspend fun load(m: Media): Recipe? = withContext(Dispatchers.IO) {
        sidecar(m)?.takeIf { it.exists() }?.let { f ->
            runCatching { StoreJson.decodeFromString(Recipe.serializer(), AtomicFile(f).readFully().decodeToString()) }
                .onFailure { Log.w(TAG, "unreadable ${f.path}", it) }
                .getOrNull()
        } ?: store.value[m.id]
    }

    suspend fun save(m: Media, recipe: Recipe) = withContext(Dispatchers.IO) {
        store.update { it + (m.id to recipe) }
        sidecar(m)?.let { f ->
            runCatching {
                val atomic = AtomicFile(f)
                val out = atomic.startWrite()
                try {
                    out.write(StoreJson.encodeToString(Recipe.serializer(), recipe).encodeToByteArray())
                    atomic.finishWrite(out)
                } catch (e: Exception) {
                    atomic.failWrite(out); throw e
                }
            }.onFailure { Log.w(TAG, "couldn't write ${f.path}; kept in the app", it) }
        }
    }

    /** "Revert to original": the recipe stays on disk, switched off, so it can come back. */
    suspend fun revert(m: Media) {
        val r = load(m) ?: return
        save(m, r.copy(active = false))
    }

    /** `DCIM/Camera/.PXL_1234.jpg.darkfield.json`, or null without All files access. */
    private fun sidecar(m: Media): File? {
        if (!Access.allFiles() || m.path.isEmpty() || m.name.isEmpty()) return null
        val dir = File(Environment.getExternalStorageDirectory(), m.path)
        return File(dir, ".${m.name}.darkfield.json")
    }

    private companion object { const val TAG = "DarkfieldEdits" }
}
