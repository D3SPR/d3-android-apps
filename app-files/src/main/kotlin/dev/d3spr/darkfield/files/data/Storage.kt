package dev.d3spr.darkfield.files.data

import android.content.Context
import android.os.StatFs
import android.os.storage.StorageManager

/** A mounted volume and how full it is. */
data class Volume(val label: String, val path: String, val total: Long, val free: Long) {
    val used get() = total - free
    val fraction get() = if (total > 0) used.toFloat() / total else 0f
}

object Storage {
    fun volumes(context: Context): List<Volume> {
        val sm = context.getSystemService(StorageManager::class.java)
        val list = sm.storageVolumes.mapNotNull { v ->
            val dir = v.directory ?: return@mapNotNull null
            val stat = runCatching { StatFs(dir.absolutePath) }.getOrNull() ?: return@mapNotNull null
            Volume(
                if (v.isPrimary) "mobius" else (v.getDescription(context) ?: dir.name).lowercase(),
                dir.absolutePath, stat.totalBytes, stat.availableBytes,
            )
        }
        if (list.isNotEmpty()) return list
        // No volumes reported (a test, or a very odd ROM): fall back to primary storage.
        val primary = android.os.Environment.getExternalStorageDirectory()
        val stat = runCatching { StatFs(primary.absolutePath) }.getOrNull() ?: return emptyList()
        return listOf(Volume("mobius", primary.absolutePath, stat.totalBytes, stat.availableBytes))
    }
}
