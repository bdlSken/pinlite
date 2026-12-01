package dev.pierf.pinlite.ui.screens.bookmarks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.pierf.pinlite.data.local.PreferencesManager
import dev.pierf.pinlite.data.repository.BookmarkRepository
import dev.pierf.pinlite.domain.model.Pin
import dev.pierf.pinlite.domain.model.PinCollection
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class BookmarksViewModel(
    private val bookmarkRepository: BookmarkRepository,
    preferencesManager: PreferencesManager,
) : ViewModel() {

    private val _selectedCollectionId = MutableStateFlow<String?>(null)
    val selectedCollectionId: StateFlow<String?> = _selectedCollectionId.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _feedbackMessage = MutableStateFlow<String?>(null)
    val feedbackMessage: StateFlow<String?> = _feedbackMessage.asStateFlow()

    val collections: StateFlow<List<PinCollection>> = bookmarkRepository.observeCollections()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val savedPinIds: StateFlow<Set<String>> = bookmarkRepository.observeSavedPinIds()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val gridColumns: StateFlow<Int> = preferencesManager.preferences
        .map { it.gridColumns }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 2)

    val bookmarks: StateFlow<List<Pin>> = combine(_selectedCollectionId, _searchQuery) { colId, query ->
        colId to query
    }.flatMapLatest { (colId, query) ->
        bookmarkRepository.observeBookmarks(collectionId = colId, searchQuery = query)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun selectCollection(collectionId: String?) {
        _selectedCollectionId.value = collectionId
    }

    fun onSearchQueryChange(query: String) {
        _searchQuery.value = query
    }

    fun toggleSave(pin: Pin) {
        viewModelScope.launch {
            bookmarkRepository.toggleSave(pin)
        }
    }

    fun createCollection(name: String) {
        viewModelScope.launch {
            bookmarkRepository.createCollection(name)
                .onSuccess { created ->
                    _selectedCollectionId.value = created.id
                    _feedbackMessage.value = "Collezione \"${created.name}\" creata"
                }
                .onFailure { err ->
                    _feedbackMessage.value = err.message
                }
        }
    }

    fun renameCollection(collectionId: String, newName: String) {
        viewModelScope.launch {
            bookmarkRepository.renameCollection(collectionId, newName)
                .onSuccess { _feedbackMessage.value = "Collezione rinominata" }
                .onFailure { err -> _feedbackMessage.value = err.message }
        }
    }

    fun deleteCollection(collectionId: String) {
        viewModelScope.launch {
            bookmarkRepository.deleteCollection(collectionId)
                .onSuccess {
                    if (_selectedCollectionId.value == collectionId) {
                        _selectedCollectionId.value = null
                    }
                    _feedbackMessage.value = "Collezione eliminata (Pin spostati in Generale)"
                }
                .onFailure { err -> _feedbackMessage.value = err.message }
        }
    }

    fun consumeFeedback() {
        _feedbackMessage.value = null
    }

    class Factory(
        private val bookmarkRepository: BookmarkRepository,
        private val preferencesManager: PreferencesManager,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return BookmarksViewModel(bookmarkRepository, preferencesManager) as T
        }
    }
}
