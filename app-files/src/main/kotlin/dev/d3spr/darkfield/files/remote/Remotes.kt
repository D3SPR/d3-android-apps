package dev.d3spr.darkfield.files.remote

import dev.d3spr.darkfield.files.FilesApp
import dev.d3spr.darkfield.files.data.Remote
import dev.d3spr.darkfield.files.data.Vfs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/** Connects remote places on demand and keeps them mounted in [FilesApp.mounts]. */
class Remotes(private val app: FilesApp) {
    private val knownHosts = File(app.filesDir, "ssh/known_hosts")

    suspend fun connect(r: Remote): Vfs = withContext(Dispatchers.IO) {
        app.mounts[r.fsId]?.let { return@withContext it }
        val password = app.secrets.get(r.id) ?: error("no password saved for ${r.label}")
        val fs: Vfs = when (r.protocol) {
            "smb" -> SmbFs(r, password)
            else -> SftpFs(r, password, knownHosts)
        }
        app.mounts[r.fsId] = fs
        fs
    }

    fun disconnect(r: Remote) {
        when (val fs = app.mounts.remove(r.fsId)) {
            is SftpFs -> fs.close()
            is SmbFs -> fs.close()
        }
    }

    /** Is each host answering on its port? A plain TCP knock, nothing logged in. */
    suspend fun probe(list: List<Remote>): Map<String, Boolean> = withContext(Dispatchers.IO) {
        coroutineScope {
            list.map { r ->
                async {
                    r.id to runCatching {
                        Socket().use { it.connect(InetSocketAddress(r.host, r.port), 1500) }
                        true
                    }.getOrDefault(false)
                }
            }.awaitAll().toMap()
        }
    }
}
