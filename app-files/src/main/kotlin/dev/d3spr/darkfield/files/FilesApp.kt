package dev.d3spr.darkfield.files

import android.app.Application
import android.os.Environment
import androidx.work.Configuration
import dev.d3spr.darkfield.files.data.Loc
import dev.d3spr.darkfield.files.data.LocalFs
import dev.d3spr.darkfield.files.data.Prefs
import dev.d3spr.darkfield.files.data.Secrets
import dev.d3spr.darkfield.files.data.Storage
import dev.d3spr.darkfield.files.data.Vfs
import dev.d3spr.darkfield.files.ops.Ops
import dev.d3spr.darkfield.files.ops.OpsService
import dev.d3spr.darkfield.files.remote.Remotes
import dev.d3spr.darkfield.files.search.FileIndex
import dev.d3spr.darkfield.files.search.Freshness
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/** The app's long-lived parts: storage, filesystems, the operation queue and the search index. */
class FilesApp : Application(), Configuration.Provider {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var prefs: Prefs; private set
    lateinit var secrets: Secrets; private set
    lateinit var local: LocalFs; private set
    lateinit var index: FileIndex; private set
    lateinit var freshness: Freshness; private set
    lateinit var ops: Ops; private set
    val remotes by lazy { Remotes(this) }

    /** Filesystems other than the phone's: remote sessions, open archives. Keyed by [Vfs.id]. */
    val mounts = ConcurrentHashMap<String, Vfs>()

    private val _touched = MutableSharedFlow<List<Loc>>(extraBufferCapacity = 32)
    /** Folders whose contents just changed, so open panes can reload. */
    val touched: SharedFlow<List<Loc>> = _touched.asSharedFlow()

    override val workManagerConfiguration get() = Configuration.Builder().build()

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        secrets = Secrets(this)
        local = LocalFs(this)
        index = FileIndex(this) { Storage.volumes(this).map { it.path } }
        freshness = Freshness(this, index)
        ops = Ops(scope, ::fs) { locs ->
            val paths = locs.filter { it.isLocal }.map { it.path }
            paths.forEach(index::changed)
            local.scan(paths)
            _touched.tryEmit(locs)
        }
        ops.onBusy = { OpsService.start(this) }
    }

    fun fs(id: String): Vfs = if (id == Loc.LOCAL) local else mounts[id] ?: error("$id isn't connected")

    private var started = false

    /** Called once All files access is granted: load the index, then keep it fresh. */
    fun startIndexing() {
        if (started || !StorageAccess.granted()) return
        started = true
        scope.launch {
            index.load()
            freshness.start()
            Freshness.schedule(this@FilesApp)
            if (System.currentTimeMillis() - index.state.value.scannedAt > 60 * 60 * 1000L) index.rescan()
        }
    }

    fun notifyTouched(locs: List<Loc>) { _touched.tryEmit(locs) }
}

/** Whether Files holds All files access. One seam, so screenshot tests can say yes. */
object StorageAccess {
    var granted: () -> Boolean = { Environment.isExternalStorageManager() }
}
