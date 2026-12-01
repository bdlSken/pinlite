package dev.pierf.pinlite.ui.screens.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.pierf.pinlite.data.local.PreferencesManager
import dev.pierf.pinlite.data.remote.PinterestError
import dev.pierf.pinlite.data.remote.PinterestResult
import dev.pierf.pinlite.data.repository.BookmarkRepository
import dev.pierf.pinlite.data.repository.SearchRepository
import dev.pierf.pinlite.domain.model.Pin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchUiState(
    val queryInput: String = "",
    val activeQuery: String = "",
    val pins: List<Pin> = emptyList(),
    val nextBookmark: String? = null,
    val isSearching: Boolean = false,
    val isLoadingMore: Boolean = false,
    val error: PinterestError? = null,
)

class SearchViewModel(
    private val searchRepository: SearchRepository,
    private val bookmarkRepository: BookmarkRepository,
    private val preferencesManager: PreferencesManager,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    val recentSearches: StateFlow<List<String>> = searchRepository.observeRecentSearches()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val savedPinIds: StateFlow<Set<String>> = bookmarkRepository.observeSavedPinIds()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val gridColumns: StateFlow<Int> = preferencesManager.preferences
        .map { it.gridColumns }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 2)

    fun onQueryInputChange(value: String) {
        _uiState.update { it.copy(queryInput = value) }
    }

    fun clearQuery() {
        _uiState.update {
            SearchUiState()
        }
    }

    fun submitSearch(rawQuery: String = _uiState.value.queryInput) {
        val clean = rawQuery.trim()
        if (clean.isEmpty()) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    queryInput = clean,
                    activeQuery = clean,
                    pins = emptyList(),
                    nextBookmark = null,
                    isSearching = true,
                    isLoadingMore = false,
                    error = null,
                )
            }
            searchRepository.recordSearch(clean)

            when (val res = searchRepository.searchFirstPage(clean)) {
                is PinterestResult.Success -> {
                    _uiState.update {
                        it.copy(
                            pins = res.data.pins,
                            nextBookmark = res.data.nextBookmark,
                            isSearching = false,
                            error = null,
                        )
                    }
                }
                is PinterestResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            isSearching = false,
                            error = res.error,
                        )
                    }
                }
            }
        }
    }

    fun loadNextPage() {
        val snapshot = _uiState.value
        val cursor = snapshot.nextBookmark ?: return
        if (snapshot.isSearching || snapshot.isLoadingMore || snapshot.activeQuery.isBlank()) return

        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true, error = null) }
            val seenIds = snapshot.pins.mapTo(HashSet()) { it.id }

            when (
                val res = searchRepository.searchNextPage(
                    query = snapshot.activeQuery,
                    cursor = cursor,
                    alreadySeenIds = seenIds,
                )
            ) {
                is PinterestResult.Success -> {
                    _uiState.update { current ->
                        val existingIds = current.pins.mapTo(HashSet()) { it.id }
                        val fresh = res.data.pins.filter { existingIds.add(it.id) }
                        current.copy(
                            pins = current.pins + fresh,
                            nextBookmark = res.data.nextBookmark,
                            isLoadingMore = false,
                        )
                    }
                }
                is PinterestResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            isLoadingMore = false,
                            error = res.error,
                        )
                    }
                }
            }
        }
    }

    fun toggleSavePin(pin: Pin) {
        viewModelScope.launch {
            bookmarkRepository.toggleSave(pin)
        }
    }

    fun toggleGridColumns() {
        val next = if (gridColumns.value == 2) 3 else 2
        viewModelScope.launch {
            preferencesManager.setGridColumns(next)
        }
    }

    fun deleteHistoryItem(query: String) {
        viewModelScope.launch {
            searchRepository.deleteSearch(query)
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            searchRepository.clearSearchHistory()
        }
    }

    class Factory(
        private val searchRepository: SearchRepository,
        private val bookmarkRepository: BookmarkRepository,
        private val preferencesManager: PreferencesManager,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SearchViewModel(searchRepository, bookmarkRepository, preferencesManager) as T
        }
    }
}
