package dev.d3spr.darkfield.photos

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.compose.runtime.snapshotFlow
import dev.d3spr.darkfield.photos.media.Media
import dev.d3spr.darkfield.photos.search.Filters
import dev.d3spr.darkfield.photos.search.Results
import android.util.Log
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dev.d3spr.darkfield.photos.search.Indexing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Which slice of the library a grid or viewer is showing. */
sealed interface Scope {
    data object All : Scope
    data class Album(val id: Long, val name: String) : Scope
    data object Favorites : Scope
    data object Trash : Scope
    /** The current search results. */
    data object Search : Scope
    /** A single file opened from another app. */
    data class External(val uri: Uri) : Scope
}

sealed interface Screen {
    data object Home : Screen
    data class Grid(val scope: Scope) : Screen
    data class Viewer(val scope: Scope, val startId: Long) : Screen
    data class Editor(val media: Media) : Screen
}

enum class HomeTab { Timeline, Albums }

private const val TAG = "DarkfieldSearch"

class PhotosViewModel(app: Application) : AndroidViewModel(app) {
    private val photos = app as PhotosApp
    val media = photos.media
    val edits = photos.edits
    val library = media.library

    /** A back stack of screens; Home is always at the bottom. */
    val stack = mutableStateListOf<Screen>(Screen.Home)
    val screen: Screen get() = stack.last()

    var tab by mutableStateOf(HomeTab.Timeline)

    /** Tiles per row. Pinch to change; the tag in the header cycles it too. */
    var columns by mutableIntStateOf(4)

    /** The trash isn't part of [library], so it's fetched when opened. */
    var trash by mutableStateOf<List<Media>>(emptyList())
        private set

    var query by mutableStateOf("")
    var filters by mutableStateOf(Filters())
    /** Null while there's no search; results replace the timeline in place. */
    var results by mutableStateOf<Results?>(null)
        private set
    /** Photos in the search index, to say how far along indexing is. */
    var indexed by mutableIntStateOf(0)
        private set
    /** True while an indexing pass is working, so the band can say so. */
    var indexing by mutableStateOf(false)
        private set
    /** Why the last search failed, shown in place of results. */
    var searchError by mutableStateOf<String?>(null)
        private set
    val searching: Boolean get() = query.isNotBlank() || filters.any

    val selected = mutableStateListOf<Long>()
    val selecting: Boolean get() = selected.isNotEmpty()

    init {
        @OptIn(FlowPreview::class)
        viewModelScope.launch {
            snapshotFlow { query.trim() to filters }.debounce(180).collectLatest { (q, f) ->
                searchError = null
                if (q.isEmpty() && !f.any) { results = null; return@collectLatest }
                results = try {
                    photos.search.search(q, f, library.value.orEmpty())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    // OutOfMemoryError included: a failed search shouldn't take the app with it.
                    Log.e(TAG, "search \"$q\" failed", e)
                    searchError = e.javaClass.simpleName
                    Results(q, emptyList())
                }
            }
        }
        // Every indexing pass (starter, charger, index now) reports here; recount as it goes.
        viewModelScope.launch {
            val wm = WorkManager.getInstance(app)
            combine(
                listOf(Indexing.WORK, Indexing.STARTER_WORK, Indexing.WATCH).map { wm.getWorkInfosForUniqueWorkFlow(it) },
            ) { all -> all.flatMap { it.toList() } }.collect { infos ->
                indexing = infos.any { it.state == WorkInfo.State.RUNNING }
                indexed = withContext(Dispatchers.IO) { photos.index.count() }
            }
        }
    }

    /** Called when the prompt gets focus: load the text model and see how much is indexed. */
    fun prepareSearch() {
        viewModelScope.launch {
            indexed = withContext(Dispatchers.IO) { photos.index.count() }
            try {
                photos.search.warm()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "couldn't load the text model", e)
            }
        }
    }

    /** Index everything now, on battery, rather than waiting for the charger. */
    fun indexNow() = Indexing.now(getApplication())

    /** Back to home with [text] in the prompt, e.g. from a place in the viewer. */
    fun searchFor(text: String) {
        selected.clear()
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
        filters = Filters()
        query = text
        prepareSearch()
    }

    fun clearSearch() {
        query = ""
        filters = Filters()
    }

    fun open(s: Screen) {
        selected.clear()
        if (s is Screen.Grid && s.scope == Scope.Trash) refreshTrash()
        stack += s
    }

    /** Returns false when there's nothing left to pop, so the activity can finish. */
    fun back(): Boolean {
        if (selecting) { selected.clear(); return true }
        if (stack.size <= 1 && searching) { clearSearch(); return true }
        if (stack.size <= 1) return false
        stack.removeAt(stack.lastIndex)
        return true
    }

    fun toggle(m: Media) {
        if (!selected.remove(m.id)) selected += m.id
    }

    fun refreshTrash() {
        viewModelScope.launch { trash = media.trashed() }
    }

    fun itemsFor(scope: Scope, all: List<Media>): List<Media> = when (scope) {
        Scope.All -> all
        is Scope.Album -> all.filter { it.bucketId == scope.id }
        Scope.Favorites -> all.filter { it.favorite }
        Scope.Trash -> trash
        Scope.Search -> results?.items.orEmpty()
        is Scope.External -> all.filter { it.uri == scope.uri }.ifEmpty { listOf(outside(scope.uri)) }
    }

    /** A file from another app's provider, outside MediaStore: just enough to show it. */
    private fun outside(uri: Uri): Media {
        val type = getApplication<Application>().contentResolver.getType(uri).orEmpty()
        return Media(
            id = -1, uri = uri, isVideo = type.startsWith("video/"), mime = type, name = uri.lastPathSegment.orEmpty(),
            taken = System.currentTimeMillis(), modified = 0, width = 0, height = 0, orientation = 0, durationMs = 0,
            size = 0, bucketId = -1, bucket = "", path = "", favorite = false,
        )
    }

    companion object {
        val DENSITIES = intArrayOf(2, 3, 4, 5, 7)
    }
}
