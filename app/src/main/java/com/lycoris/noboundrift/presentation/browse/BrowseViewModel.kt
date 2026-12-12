package com.lycoris.noboundrift.presentation.browse

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lycoris.noboundrift.data.local.BrowsePreferences
import com.lycoris.noboundrift.data.local.EmptyChapterCache
import com.lycoris.noboundrift.data.local.SourcePreferences
import com.lycoris.noboundrift.data.remote.source.SourceManager
import com.lycoris.noboundrift.domain.model.MangaPreview
import com.lycoris.noboundrift.domain.repository.MangaRepository
import com.lycoris.noboundrift.domain.usecase.GetMangaListUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class BrowseUiState(
    val manga: List<MangaPreview> = emptyList(),
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    /** True while a pull-to-refresh gesture is in progress (keeps the grid visible). */
    val isRefreshing: Boolean = false,
    val error: String? = null,
    val currentPage: Int = 1,
    val canLoadMore: Boolean = true,
    val searchQuery: String = "",
    val isCrossSourceSearch: Boolean = false,
    val isDiscoverMode: Boolean = false,
    /** True when the active source timed out due to a Cloudflare challenge. */
    val needsCfBypass: Boolean = false,
    /** Root URL to open in the WebView bypass dialog (e.g. "https://manhwaz.com"). */
    val cfTargetUrl: String = "",
    /** Bare hostname for cookie injection (e.g. "manhwaz.com"). */
    val cfHost: String = "",
    /**
     * False for sources whose browse listing carries no date information (e.g. Mgeko).
     * When false the UI skips the Today / Before date-group headers and displays items
     * in source order, preventing DB-enriched dates from scrambling the list.
     */
    val showDateGroups: Boolean = true,
    val browseGridColumns: Int = 3,
    val blurCovers: Boolean = false,
    /** ID of the currently selected source, mirrored here for the source-picker UI. */
    val currentSourceId: Long = 0L,
    /** Genre filter options of the active source (empty when it has none). */
    val genres: List<String> = emptyList(),
    /** Active genre filter, or null for the plain catalogue. Ignored while a search query is set. */
    val selectedGenre: String? = null,
)

@HiltViewModel
class BrowseViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val sourcePreferences: SourcePreferences,
    private val getMangaList: GetMangaListUseCase,
    private val repository: MangaRepository,
    private val sourceManager: SourceManager,
    private val emptyChapterCache: EmptyChapterCache,
    private val browsePreferences: BrowsePreferences,
) : ViewModel() {

    val allSourceNames: Map<Long, String> = sourceManager.getAllSources().associate { it.id to it.name }

    private var sourceId: Long = 0L

    private val initialQuery = savedStateHandle.get<String>("query") ?: ""
    private val altTitles: List<String> = savedStateHandle.get<String>("altTitles")
        ?.split("|")
        ?.filter { it.isNotBlank() }
        ?: emptyList()

    private val _uiState = MutableStateFlow(
        BrowseUiState(
            searchQuery = initialQuery,
            isDiscoverMode = altTitles.isNotEmpty(),
        )
    )
    val uiState: StateFlow<BrowseUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            browsePreferences.observeGridColumns().collect { cols ->
                _uiState.update { it.copy(browseGridColumns = cols) }
            }
        }

        viewModelScope.launch {
            browsePreferences.observeBlurCovers().collect { blur ->
                _uiState.update { it.copy(blurCovers = blur) }
            }
        }

        viewModelScope.launch {
            var initialized = false
            sourcePreferences.observeSelectedSourceId().collect { newSourceId ->
                if (!initialized) {
                    initialized = true
                    sourceId = newSourceId
                    val showDates = runCatching { sourceManager.getSource(newSourceId).providesLatestDates }.getOrDefault(true)
                    _uiState.update { it.copy(showDateGroups = showDates, currentSourceId = newSourceId, genres = genresOf(newSourceId)) }
                    if (altTitles.isNotEmpty()) {
                        val allTitles = (listOf(initialQuery) + altTitles).filter { it.isNotBlank() }.distinct()
                        launchMultiTitleSearch(allTitles)
                    } else {
                        loadPage(page = 1)
                    }
                } else if (newSourceId != sourceId) {
                    sourceId = newSourceId
                    searchJob?.cancel()
                    loadJob?.cancel()
                    crossSourceJob?.cancel()
                    val showDates = runCatching { sourceManager.getSource(newSourceId).providesLatestDates }.getOrDefault(true)
                    _uiState.update {
                        BrowseUiState(
                            searchQuery = it.searchQuery,
                            showDateGroups = showDates,
                            currentSourceId = newSourceId,
                            genres = genresOf(newSourceId),
                        )
                    }
                    loadPage(page = 1)
                }
            }
        }
    }

    private fun genresOf(id: Long): List<String> =
        runCatching { sourceManager.getSource(id).genres }.getOrDefault(emptyList())

    /** Applies (or clears, with null) the genre filter. Selecting a genre clears any search text. */
    fun onGenreSelected(genre: String?) {
        searchJob?.cancel()
        loadJob?.cancel()
        crossSourceJob?.cancel()
        enrichJob?.cancel()
        _uiState.update {
            it.copy(
                selectedGenre = genre,
                searchQuery = "",
                manga = emptyList(),
                currentPage = 1,
                canLoadMore = true,
                error = null,
                isCrossSourceSearch = false,
            )
        }
        loadPage(page = 1)
    }

    fun loadNextPage() {
        val state = _uiState.value
        if (state.isLoading || state.isLoadingMore || !state.canLoadMore) return
        loadPage(state.currentPage + 1)
    }

    fun retry() {
        val state = _uiState.value
        _uiState.update { it.copy(error = null) }
        loadPage(state.currentPage)
    }

    /** Called after the Cloudflare WebView dialog successfully injects cookies. */
    fun onCfBypassResolved() {
        _uiState.update { it.copy(needsCfBypass = false, error = null) }
        loadPage(page = 1)
    }

    fun refresh() {
        searchJob?.cancel()
        loadJob?.cancel()
        crossSourceJob?.cancel()
        enrichJob?.cancel()
        _uiState.update { it.copy(manga = emptyList(), currentPage = 1, canLoadMore = true, error = null, isLoading = false, isLoadingMore = false, isRefreshing = true) }
        loadPage(page = 1)
    }

    /** Switches the active source without navigating away from Browse. */
    fun selectSource(id: Long) {
        sourcePreferences.setSelectedSourceId(id)
        // The sourcePreferences Flow observer in init handles the actual reload.
    }

    /**
     * Called whenever the search field value changes. Resets the list to page 1 and
     * debounces the network call by 400 ms so we don't fire on every keystroke.
     *
     * Both [searchJob] (the debounce delay) and [loadJob] (any in-flight network call
     * from a previous search) are cancelled so only one request is ever in flight.
     */
    fun onSearchQueryChange(query: String) {
        _uiState.update {
            it.copy(
                searchQuery = query,
                // A typed query takes over from the genre filter; clearing it returns to the catalogue.
                selectedGenre = if (query.isNotBlank()) null else it.selectedGenre,
                manga = emptyList(),
                currentPage = 1,
                canLoadMore = true,
            )
        }
        searchJob?.cancel()
        loadJob?.cancel()
        crossSourceJob?.cancel()
        enrichJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(400)
            loadPage(page = 1)
        }
    }

    private var searchJob: Job? = null

    // Tracks the active page-load coroutine so it can be cancelled when a new search
    // fires before the previous network call completes. Without this, two concurrent
    // loadPage jobs can interleave their _uiState.update calls producing stale results.
    private var loadJob: Job? = null

    private var crossSourceJob: Job? = null

    // Enrichment coroutine: queries Room for stored latestChapterAt values and patches
    // them into the browse list as a non-blocking second pass.
    private var enrichJob: Job? = null

    /**
     * Queries Room for stored [MangaPreview.latestChapterAt] values and patches them into
     * the current browse list. Runs as a fire-and-forget coroutine so the list is never
     * blocked waiting for the DB round-trip. Any previous enrichment job is cancelled
     * first to avoid stale data racing with a fresh load.
     */
    private fun enrichWithStoredDates() {
        enrichJob?.cancel()
        enrichJob = viewModelScope.launch {
            val currentIds = _uiState.value.manga.map { it.id }
            if (currentIds.isEmpty()) return@launch
            runCatching { repository.getLatestChapterDates(currentIds) }
                .onSuccess { dateMap ->
                    if (dateMap.isEmpty()) return@onSuccess
                    val emptyIds = emptyChapterCache.getAll()
                    _uiState.update { state ->
                        state.copy(
                            manga = state.manga.map { preview ->
                                val stored = dateMap[preview.id] ?: 0L
                                when {
                                    preview.id in emptyIds -> preview.copy(chapterCount = 0)
                                    stored > preview.latestChapterAt -> preview.copy(latestChapterAt = stored)
                                    else -> preview
                                }
                            }
                        )
                    }
                }
                .onFailure { if (it is CancellationException) throw it }
        }
    }

    private fun loadPage(page: Int) {
        // Snapshot the query synchronously before launching — guarantees the launched
        // coroutine always uses the query that was current at call-site, not whatever
        // the user has typed by the time the coroutine is scheduled.
        val querySnapshot = _uiState.value.searchQuery
        val genreSnapshot = _uiState.value.selectedGenre?.takeIf { querySnapshot.isBlank() }

        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (page == 1) {
                _uiState.update { it.copy(isLoading = true, error = null, isCrossSourceSearch = false) }
            } else {
                _uiState.update { it.copy(isLoadingMore = true) }
            }

            val result = if (genreSnapshot != null) {
                getMangaList.byGenre(sourceId = sourceId, page = page, genre = genreSnapshot)
            } else {
                getMangaList(sourceId = sourceId, page = page, query = querySnapshot)
            }
            result
                .onSuccess { newItems ->
                    _uiState.update { state ->
                        val combined = if (page == 1) newItems else state.manga + newItems
                        state.copy(
                            manga = combined.distinctBy { it.id },
                            isLoading = false,
                            isLoadingMore = false,
                            isRefreshing = false,
                            currentPage = page,
                            canLoadMore = newItems.isNotEmpty() && querySnapshot.isBlank(),
                        )
                    }
                    if (newItems.isEmpty() && querySnapshot.isNotBlank()) {
                        launchCrossSourceSearch(querySnapshot)
                    } else {
                        // Non-blocking second pass: inject stored latestChapterAt from Room
                        // for any manga the user has previously visited. The browse list is
                        // already visible at this point — this only adds date labels.
                        enrichWithStoredDates()
                    }
                }
                .onFailure { throwable ->
                    if (throwable is CancellationException) return@launch
                    val isTimeout = throwable is java.net.SocketTimeoutException
                    val message = when {
                        throwable is java.net.UnknownHostException ||
                            throwable is java.net.SocketException -> "No internet connection"
                        isTimeout -> "Connection timed out"
                        else -> throwable.message ?: "Failed to load manga"
                    }
                    // Some sources sit behind a Cloudflare JS challenge — OkHttp has no JS
                    // engine so it is silently dropped. Signal the UI to open the WebView
                    // bypass dialog so the user can solve the challenge once per session.
                    // Some sites (Mgeko) answer the challenge page immediately with HTTP 403/503
                    // instead of stalling, so those count as a Cloudflare block too.
                    val isCfStatus = throwable.message?.let {
                        it.startsWith("HTTP 403") || it.startsWith("HTTP 503")
                    } == true
                    val cfInfo = if (isTimeout || isCfStatus) cfInfoForSource(sourceId) else null
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isLoadingMore = false,
                            isRefreshing = false,
                            error = message,
                            needsCfBypass = cfInfo != null,
                            cfTargetUrl = cfInfo?.first ?: it.cfTargetUrl,
                            cfHost = cfInfo?.second ?: it.cfHost,
                        )
                    }
                }
        }
    }

    private fun launchCrossSourceSearch(query: String) {
        crossSourceJob?.cancel()
        crossSourceJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            // Never mix content types: a novel search must not surface manga and vice-versa.
            val currentIsNovel = runCatching { sourceManager.getSource(sourceId).isNovel }.getOrDefault(false)
            val otherSources = sourceManager.getAllSources()
                .filter { it.id != sourceId && it.isNovel == currentIsNovel }
            val deferreds = otherSources.map { source ->
                async {
                    runCatching {
                        getMangaList(sourceId = source.id, page = 1, query = query)
                            .getOrElse { emptyList() }
                    }
                        .onFailure { if (it is CancellationException) throw it }
                        .getOrElse { emptyList() }
                }
            }
            val allResults = deferreds.awaitAll().flatten().distinctBy { "${it.sourceId}_${it.url}" }
            _uiState.update {
                it.copy(
                    manga = allResults,
                    isLoading = false,
                    isCrossSourceSearch = allResults.isNotEmpty(),
                    canLoadMore = false,
                )
            }
        }
    }

    private fun launchMultiTitleSearch(titles: List<String>) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null, isCrossSourceSearch = true) }
            // Discover recommendations come from AniList (manga/manhwa) — skip novel sources.
            val allSources = sourceManager.getAllSources().filter { !it.isNovel }
            val deferreds = allSources.flatMap { source ->
                titles.map { title ->
                    async {
                        runCatching {
                            getMangaList(sourceId = source.id, page = 1, query = title)
                                .getOrElse { emptyList() }
                        }
                            .onFailure { if (it is CancellationException) throw it }
                            .getOrElse { emptyList() }
                    }
                }
            }
            val allResults = deferreds.awaitAll()
                .flatten()
                .distinctBy { "${it.sourceId}_${it.url}" }
            _uiState.update {
                it.copy(
                    manga = allResults,
                    isLoading = false,
                    isCrossSourceSearch = true,
                    canLoadMore = false,
                )
            }
        }
    }

    /**
     * Returns a (targetUrl, host) pair for sources known to require a Cloudflare WebView
     * bypass on timeout, or null if the source does not need one.
     */
    private fun cfInfoForSource(sourceId: Long): Pair<String, String>? = when (sourceId) {
        3L -> "https://manhwaz.com" to "manhwaz.com"          // ManhwazSource
        6L -> "https://manhuatop.org" to "manhuatop.org"      // ManhuaTopSource
        7L -> "https://www.mgeko.cc" to "www.mgeko.cc"        // MgekoSource (CF since Dec 2026)
        9L -> "https://manhwatop.com" to "manhwatop.com"      // ManhwaTopSource
        else -> null
    }

    fun exitDiscoverMode() {
        loadJob?.cancel()
        searchJob?.cancel()
        crossSourceJob?.cancel()
        _uiState.update { BrowseUiState(searchQuery = "", isDiscoverMode = false) }
        loadPage(page = 1)
    }
}
