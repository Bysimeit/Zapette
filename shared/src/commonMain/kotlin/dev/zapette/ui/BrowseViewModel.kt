package dev.zapette.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.SavedStateHandleSaveableApi
import androidx.lifecycle.viewmodel.compose.saveable
import dev.zapette.data.Account
import dev.zapette.data.AccountInfo
import dev.zapette.data.Catalog
import dev.zapette.data.CatalogCache
import dev.zapette.data.Category
import dev.zapette.data.Entry
import dev.zapette.data.Episode
import dev.zapette.data.Http
import dev.zapette.data.Kind
import dev.zapette.data.LiveFormat
import dev.zapette.data.MovieDetail
import dev.zapette.data.Prefs
import dev.zapette.data.SeriesDetail
import dev.zapette.data.XtreamException
import dev.zapette.player.PlayItem
import dev.zapette.player.PlaybackQueue
import dev.zapette.resources.Res
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import dev.zapette.resources.error_auth
import dev.zapette.resources.error_bad_response
import dev.zapette.resources.error_connect
import dev.zapette.resources.error_http_404
import dev.zapette.resources.error_http_denied
import dev.zapette.resources.error_http_other
import dev.zapette.resources.error_http_too_many
import dev.zapette.resources.error_invalid_url
import dev.zapette.resources.error_not_playlist
import dev.zapette.resources.error_not_xtream
import dev.zapette.resources.error_timeout
import dev.zapette.resources.error_unknown_host
import dev.zapette.resources.tab_live
import dev.zapette.resources.tab_movies
import dev.zapette.resources.tab_search
import dev.zapette.resources.tab_series
import dev.zapette.resources.tab_settings
import java.io.File
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.text.Normalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONException

sealed interface Load<out T> {
    data object Idle : Load<Nothing>
    data object Loading : Load<Nothing>
    data class Ok<T>(val value: T) : Load<T>
    data class Err(val message: String) : Load<Nothing>
}

enum class Tab(val label: StringResource, val kind: Kind?) {
    LIVE(Res.string.tab_live, Kind.LIVE),
    MOVIE(Res.string.tab_movies, Kind.MOVIE),
    SERIES(Res.string.tab_series, Kind.SERIES),
    SEARCH(Res.string.tab_search, null),
    SETTINGS(Res.string.tab_settings, null),
}

class KindState {
    var categories by mutableStateOf<Load<List<Category>>>(Load.Idle)
    var selected by mutableStateOf<String?>(null)
    var items by mutableStateOf<Load<List<Entry>>>(Load.Idle)

    fun reset() {
        categories = Load.Idle
        selected = null
        items = Load.Idle
    }
}

const val CAT_FAVORITES = "__fav"
const val CAT_ALL = "__all"

@OptIn(SavedStateHandleSaveableApi::class)
class BrowseViewModel(
    val prefs: Prefs,
    cacheDir: File,
    private val saved: SavedStateHandle,
) : ViewModel() {

    private val catalogCache = CatalogCache(File(cacheDir, "catalog"))

    var api by mutableStateOf(prefs.account?.let { Catalog.create(it, catalogCache) })
        private set

    var tab by saved.saveable { mutableStateOf(Tab.LIVE) }

    private val states = Kind.entries.associateWith { KindState() }
    fun state(kind: Kind): KindState = states.getValue(kind)

    val kinds: List<Kind> get() = api?.kinds ?: Kind.entries
    val tabs: List<Tab> get() = Tab.entries.filter { it.kind == null || it.kind in kinds }

    private val streamCache = HashMap<String, List<Entry>>()
    private val allCache = HashMap<Kind, List<Entry>>()
    private val allMutex = Mutex()
    private val itemJobs = HashMap<Kind, Job>()

    var favorites by mutableStateOf(Kind.entries.associateWith { prefs.favorites(it) })
        private set

    var seriesDetail by mutableStateOf<Load<SeriesDetail>>(Load.Idle)
        private set
    var seriesLoadedId by mutableStateOf<Int?>(null)
        private set
    private var seriesJob: Job? = null

    var movieDetail by mutableStateOf<Load<MovieDetail>>(Load.Idle)
        private set
    var movieLoadedId by mutableStateOf<Int?>(null)
        private set
    private var movieJob: Job? = null

    var accountInfo by mutableStateOf<Load<AccountInfo?>>(Load.Idle)
        private set

    var searchQuery by saved.saveable { mutableStateOf("") }
        private set
    var searchKind by saved.saveable { mutableStateOf(Kind.LIVE) }
        private set
    var searchResults by mutableStateOf<Load<List<Entry>>>(Load.Idle)
        private set
    private var searchJob: Job? = null

    private class SearchIndex(val entries: List<Entry>, val names: Array<String>)
    private val searchIndexes = HashMap<Kind, Deferred<SearchIndex>>()

    var liveFormat by mutableStateOf(prefs.liveFormat)
        private set
    var userAgent by mutableStateOf(prefs.userAgent)
        private set

    var resumeTick by mutableIntStateOf(0)
        private set

    var catalogVersion by mutableIntStateOf(0)
        private set

    var focusGridOnReturn: Boolean
        get() = saved[KEY_FOCUS_GRID] ?: false
        set(value) { saved[KEY_FOCUS_GRID] = value }

    init {
        Http.userAgent = prefs.userAgent
        if (searchQuery.isNotBlank()) runSearch()
    }

    suspend fun login(account: Account): Result<Unit> {
        return try {
            resetData()
            val candidate = Catalog.create(account, catalogCache)
            val saved = candidate.verify()
            prefs.account = saved
            api = if (saved == account) candidate else Catalog.create(saved, catalogCache)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(Exception(e.userMessage(), e))
        }
    }

    fun logout() {
        prefs.account = null
        api = null
        resetData()
    }

    fun loadAccountInfo() {
        val api = api ?: return
        accountInfo = Load.Loading
        viewModelScope.launch { accountInfo = attempt { api.accountInfo() } }
    }

    fun updateLiveFormat(format: LiveFormat) {
        prefs.liveFormat = format
        liveFormat = format
    }

    fun updateUserAgent(value: String) {
        userAgent = value
        prefs.userAgent = value
        Http.userAgent = prefs.userAgent
    }

    fun clearCache() {
        catalogCache.clear()
        catalogVersion++
        streamCache.clear()
        allCache.clear()
        searchIndexes.values.forEach { it.cancel() }
        searchIndexes.clear()
        states.values.forEach { it.reset() }
        seriesLoadedId = null
        searchResults = Load.Idle
        movieLoadedId = null
    }

    private fun resetData() {
        clearCache()
        seriesDetail = Load.Idle
        movieDetail = Load.Idle
        accountInfo = Load.Idle
        searchQuery = ""
        tab = Tab.LIVE
        Kind.entries.forEach { saved.remove<String>(selectedKey(it)) }
    }

    fun onResumed() {
        resumeTick++
        if (catalogCache.isExpired()) clearCache()
    }

    fun ensureCategories(kind: Kind) {
        val st = state(kind)
        if (st.categories is Load.Ok || st.categories is Load.Loading) return
        val api = api ?: return
        st.categories = Load.Loading
        viewModelScope.launch {
            val result = attempt { api.categories(kind) }
            st.categories = result
            if (result is Load.Ok && st.selected == null) {
                val restored = saved.get<String>(selectedKey(kind))?.takeIf { id ->
                    id == CAT_FAVORITES || id == CAT_ALL || result.value.any { it.id == id }
                }
                val first = restored ?: when {
                    favorites[kind].orEmpty().isNotEmpty() -> CAT_FAVORITES
                    else -> result.value.firstOrNull()?.id ?: CAT_ALL
                }
                selectCategory(kind, first)
            }
        }
    }

    fun retryCategories(kind: Kind) {
        state(kind).categories = Load.Idle
        ensureCategories(kind)
    }

    fun selectCategory(kind: Kind, categoryId: String, force: Boolean = false) {
        val st = state(kind)
        if (!force && st.selected == categoryId && (st.items is Load.Ok || st.items is Load.Loading)) return
        val api = api ?: return
        st.selected = categoryId
        saved[selectedKey(kind)] = categoryId
        itemJobs[kind]?.cancel()
        st.items = Load.Loading
        itemJobs[kind] = viewModelScope.launch {
            st.items = attempt {
                when (categoryId) {
                    CAT_FAVORITES -> {
                        val favs = favorites[kind].orEmpty()
                        loadAll(kind).filter { it.id.toString() in favs }
                    }
                    CAT_ALL -> loadAll(kind)
                    else -> streamCache.getOrPut("${kind.name}/$categoryId") {
                        api.streams(kind, categoryId).distinctBy { it.id }
                    }
                }
            }
        }
    }

    private suspend fun loadAll(kind: Kind): List<Entry> {
        allCache[kind]?.let { return it }
        val api = api ?: error("Not signed in")
        return allMutex.withLock {
            allCache[kind] ?: api.streams(kind, null).distinctBy { it.id }.also { allCache[kind] = it }
        }
    }

    fun isFavorite(entry: Entry): Boolean = entry.id.toString() in favorites[entry.kind].orEmpty()

    fun toggleFavorite(entry: Entry): Boolean {
        val added = prefs.toggleFavorite(entry.kind, entry.id.toString())
        favorites = favorites + (entry.kind to prefs.favorites(entry.kind))
        if (state(entry.kind).selected == CAT_FAVORITES) selectCategory(entry.kind, CAT_FAVORITES, force = true)
        return added
    }

    fun loadSeries(entry: Entry, force: Boolean = false) {
        if (!force && seriesLoadedId == entry.id && seriesDetail is Load.Ok) return
        val api = api ?: return
        seriesJob?.cancel()
        seriesLoadedId = entry.id
        seriesDetail = Load.Loading
        seriesJob = viewModelScope.launch { seriesDetail = attempt { api.seriesInfo(entry.id) } }
    }

    fun loadMovie(entry: Entry, force: Boolean = false) {
        if (!force && movieLoadedId == entry.id && movieDetail is Load.Ok) return
        val api = api ?: return
        movieJob?.cancel()
        movieLoadedId = entry.id
        movieDetail = Load.Loading
        movieJob = viewModelScope.launch { movieDetail = attempt { api.movieInfo(entry.id) } }
    }

    fun onSearchChange(query: String) {
        searchQuery = query
        runSearch()
    }

    fun updateSearchKind(kind: Kind) {
        searchKind = kind
        runSearch()
    }

    fun preloadSearch() {
        if (api != null) searchIndex(searchKind)
    }

    private fun searchIndex(kind: Kind): Deferred<SearchIndex> =
        searchIndexes[kind]?.takeUnless { it.isCancelled }
            ?: viewModelScope.async(Dispatchers.Default) {
                val all = loadAll(kind)
                SearchIndex(all, Array(all.size) { normalize(all[it].name) })
            }.also { searchIndexes[kind] = it }

    private fun runSearch() {
        searchJob?.cancel()
        val query = normalize(searchQuery.trim())
        val kind = searchKind
        if (query.length < 2) {
            searchResults = Load.Idle
            return
        }
        searchJob = viewModelScope.launch {
            delay(250)
            searchResults = Load.Loading
            searchResults = attempt {
                val ready = searchIndex(kind).await()
                withContext(Dispatchers.Default) {
                    val found = ArrayList<Entry>()
                    for (i in ready.names.indices) {
                        if (ready.names[i].contains(query)) {
                            found += ready.entries[i]
                            if (found.size == MAX_SEARCH_RESULTS) break
                        }
                    }
                    found
                }
            }
        }
    }

    fun playLive(list: List<Entry>, index: Int) {
        val api = api ?: return
        val format = liveFormat
        Http.hostUserAgents = list.mapNotNull { e ->
            val ua = e.userAgent ?: return@mapNotNull null
            e.url?.toHttpUrlOrNull()?.host?.let { it to ua }
        }.toMap()
        PlaybackQueue.set(
            list.map {
                PlayItem(
                    title = if (it.num > 0) "${it.num}  ${it.name}" else it.name,
                    url = api.liveUrl(it, format),
                    isLive = true,
                    streamId = it.id,
                )
            },
            index,
        )
    }

    fun playMovie(entry: Entry) {
        val api = api ?: return
        PlaybackQueue.set(
            listOf(
                PlayItem(
                    title = entry.name,
                    url = api.movieUrl(entry),
                    isLive = false,
                    streamId = entry.id,
                    resumeKey = movieKey(entry.id),
                )
            ),
            0,
        )
    }

    fun playEpisodes(episodes: List<Episode>, index: Int) {
        val api = api ?: return
        PlaybackQueue.set(
            episodes.map { ep ->
                PlayItem(
                    title = "S${ep.season} E${ep.number} · ${ep.title}",
                    url = api.episodeUrl(ep),
                    isLive = false,
                    resumeKey = episodeKey(ep.id),
                )
            },
            index,
        )
    }

    fun resumePosition(key: String): Long = prefs.position(key)

    private suspend fun <T> attempt(block: suspend () -> T): Load<T> = try {
        Load.Ok(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Load.Err(e.userMessage())
    }

    companion object {
        private const val MAX_SEARCH_RESULTS = 500

        fun movieKey(id: Int) = "movie_$id"
        fun episodeKey(id: String) = "ep_$id"

        private const val KEY_FOCUS_GRID = "focus_grid"
        private fun selectedKey(kind: Kind) = "selected_${kind.name}"

        fun normalize(s: String): String {
            if (s.all { it.code < 128 }) return s.lowercase()
            val decomposed = Normalizer.normalize(s, Normalizer.Form.NFD)
            val out = StringBuilder(decomposed.length)
            for (c in decomposed) {
                if (Character.getType(c) != Character.NON_SPACING_MARK.toInt()) out.append(c)
            }
            return out.toString().lowercase()
        }
    }
}

suspend fun Throwable.userMessage(): String = when (this) {
    is XtreamException -> when (reason) {
        XtreamException.Reason.NOT_XTREAM -> getString(Res.string.error_not_xtream)
        XtreamException.Reason.NOT_PLAYLIST -> getString(Res.string.error_not_playlist)
        XtreamException.Reason.AUTH_REJECTED -> getString(Res.string.error_auth)
        XtreamException.Reason.INVALID_URL -> getString(Res.string.error_invalid_url)
        XtreamException.Reason.BAD_RESPONSE -> getString(Res.string.error_bad_response)
        XtreamException.Reason.HTTP -> when (httpCode) {
            401, 403 -> getString(Res.string.error_http_denied, httpCode)
            429 -> getString(Res.string.error_http_too_many)
            404 -> getString(Res.string.error_http_404)
            else -> getString(Res.string.error_http_other, httpCode)
        }
    }
    is UnknownHostException -> getString(Res.string.error_unknown_host)
    is SocketTimeoutException -> getString(Res.string.error_timeout)
    is ConnectException -> getString(Res.string.error_connect)
    is JSONException -> getString(Res.string.error_bad_response)
    else -> message ?: javaClass.simpleName
}
