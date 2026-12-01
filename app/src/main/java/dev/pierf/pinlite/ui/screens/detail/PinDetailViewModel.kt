package dev.pierf.pinlite.ui.screens.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.pierf.pinlite.data.local.ImageSaver
import dev.pierf.pinlite.data.remote.PinterestResult
import dev.pierf.pinlite.data.repository.BookmarkRepository
import dev.pierf.pinlite.data.repository.SearchRepository
import dev.pierf.pinlite.domain.model.Pin
import dev.pierf.pinlite.domain.model.PinCollection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PinDetailUiState(
    val pin: Pin? = null,
    val isLoadingPin: Boolean = true,
    val errorMessage: String? = null,
    val relatedPins: List<Pin> = emptyList(),
    val isLoadingRelated: Boolean = false,
    val isDownloading: Boolean = false,
    val actionMessage: String? = null,
)

class PinDetailViewModel(
    private val pinId: String,
    private val rawUrl: String?,
    private val searchRepository: SearchRepository,
    private val bookmarkRepository: BookmarkRepository,
    private val imageSaver: ImageSaver,
) : ViewModel() {

    private val _uiState = MutableStateFlow(PinDetailUiState())
    val uiState: StateFlow<PinDetailUiState> = _uiState.asStateFlow()

    val collections: StateFlow<List<PinCollection>> = bookmarkRepository.observeCollections()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val savedPinIds: StateFlow<Set<String>> = bookmarkRepository.observeSavedPinIds()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    init {
        loadPinAndRelated()
    }

    fun loadPinAndRelated() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingPin = true, errorMessage = null) }

            val localBookmark = if (pinId != EXTERNAL_PIN_ID) bookmarkRepository.getBookmarkById(pinId) else null
            val cached = if (pinId != EXTERNAL_PIN_ID) searchRepository.getCachedPin(pinId) else null
            val initialPin = localBookmark ?: cached

            if (initialPin != null) {
                _uiState.update { it.copy(pin = initialPin, isLoadingPin = false) }
                loadRelated(initialPin)
                return@launch
            }

            val remoteResult = if (!rawUrl.isNullOrBlank()) {
                searchRepository.resolveAndFetchPin(rawUrl)
            } else {
                searchRepository.getPinDetail(pinId)
            }

            when (remoteResult) {
                is PinterestResult.Success -> {
                    val fetched = remoteResult.data
                    val savedVersion = bookmarkRepository.getBookmarkById(fetched.id)
                    val merged = savedVersion ?: fetched
                    _uiState.update { it.copy(pin = merged, isLoadingPin = false) }
                    loadRelated(merged)
                }
                is PinterestResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            isLoadingPin = false,
                            errorMessage = "Impossibile caricare il Pin (${remoteResult.error}).",
                        )
                    }
                }
            }
        }
    }

    private fun loadRelated(resolvedPin: Pin) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingRelated = true) }
            when (val res = searchRepository.getRelatedPins(resolvedPin)) {
                is PinterestResult.Success -> {
                    _uiState.update {
                        it.copy(
                            relatedPins = res.data.pins.filter { p -> p.id != resolvedPin.id },
                            isLoadingRelated = false,
                        )
                    }
                }
                is PinterestResult.Failure -> {
                    _uiState.update { it.copy(isLoadingRelated = false) }
                }
            }
        }
    }

    fun saveWithMeta(collectionId: String, notes: String, tags: String) {
        val current = _uiState.value.pin ?: return
        viewModelScope.launch {
            bookmarkRepository.savePin(
                pin = current,
                collectionId = collectionId,
                notes = notes.trim(),
                tags = tags.trim(),
            )
            val refreshed = bookmarkRepository.getBookmarkById(current.id) ?: current
            _uiState.update {
                it.copy(
                    pin = refreshed,
                    actionMessage = "Salvato in \"${refreshed.collectionName}\"",
                )
            }
        }
    }

    fun removeCurrentBookmark() {
        val current = _uiState.value.pin ?: return
        viewModelScope.launch {
            bookmarkRepository.removeBookmark(current.id)
            _uiState.update {
                it.copy(
                    pin = current.copy(isSaved = false, notes = "", tags = ""),
                    actionMessage = "Rimosso dai salvati",
                )
            }
        }
    }

    fun createCollectionAndReturn(name: String, onCreated: (PinCollection) -> Unit) {
        viewModelScope.launch {
            bookmarkRepository.createCollection(name)
                .onSuccess(onCreated)
                .onFailure { err ->
                    _uiState.update { it.copy(actionMessage = err.message) }
                }
        }
    }

    fun toggleSaveRelated(pin: Pin) {
        viewModelScope.launch {
            bookmarkRepository.toggleSave(pin)
        }
    }

    fun downloadOriginalImage() {
        val current = _uiState.value.pin ?: return
        if (_uiState.value.isDownloading) return

        viewModelScope.launch {
            _uiState.update { it.copy(isDownloading = true) }
            imageSaver.saveToGallery(current.originalImageUrl, current.id)
                .onSuccess { location ->
                    _uiState.update {
                        it.copy(
                            isDownloading = false,
                            actionMessage = "Immagine salvata in $location",
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isDownloading = false,
                            actionMessage = "Download fallito: ${err.message}",
                        )
                    }
                }
        }
    }

    fun consumeActionMessage() {
        _uiState.update { it.copy(actionMessage = null) }
    }

    class Factory(
        private val pinId: String,
        private val rawUrl: String?,
        private val searchRepository: SearchRepository,
        private val bookmarkRepository: BookmarkRepository,
        private val imageSaver: ImageSaver,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return PinDetailViewModel(pinId, rawUrl, searchRepository, bookmarkRepository, imageSaver) as T
        }
    }

    private companion object {
        const val EXTERNAL_PIN_ID = "external"
    }
}
