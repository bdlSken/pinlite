package dev.pierf.pinlite.ui.screens.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pierf.pinlite.data.remote.PinterestError
import dev.pierf.pinlite.domain.model.Pin
import dev.pierf.pinlite.ui.components.MasonryPinGrid

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    viewModel: SearchViewModel,
    onPinClick: (Pin) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val recentSearches by viewModel.recentSearches.collectAsStateWithLifecycle()
    val savedPinIds by viewModel.savedPinIds.collectAsStateWithLifecycle()
    val gridColumns by viewModel.gridColumns.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = state.queryInput,
                onValueChange = viewModel::onQueryInputChange,
                placeholder = { Text("Cerca immagini su Pinterest...") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.queryInput.isNotEmpty() || state.activeQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.clearQuery() }) {
                            Icon(Icons.Filled.Close, contentDescription = "Pulisci ricerca")
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        focusManager.clearFocus()
                        viewModel.submitSearch()
                    },
                ),
                modifier = Modifier.weight(1f),
            )

            OutlinedButton(onClick = viewModel::toggleGridColumns) {
                Text("${gridColumns}×")
            }
        }

        state.error?.let { err ->
            ErrorBanner(
                error = err,
                onRetry = {
                    if (state.pins.isEmpty()) viewModel.submitSearch(state.activeQuery) else viewModel.loadNextPage()
                },
                onOpenSettings = onOpenSettings,
            )
        }

        when {
            state.activeQuery.isBlank() -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    if (recentSearches.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Ricerche recenti",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            TextButton(onClick = viewModel::clearHistory) {
                                Text("Cancella")
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            recentSearches.forEach { query ->
                                InputChip(
                                    selected = false,
                                    onClick = {
                                        focusManager.clearFocus()
                                        viewModel.submitSearch(query)
                                    },
                                    label = { Text(query) },
                                    trailingIcon = {
                                        IconButton(
                                            onClick = { viewModel.deleteHistoryItem(query) },
                                            modifier = Modifier.size(18.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = "Rimuovi $query",
                                                modifier = Modifier.size(14.dp),
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 64.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Nessun algoritmo o feed.\nScrivi una parola chiave per cercare solo immagini statiche.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
            state.isSearching && state.pins.isEmpty() -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }
            state.pins.isEmpty() && state.error == null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Nessuna immagine statica trovata per \"${state.activeQuery}\".",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            else -> {
                MasonryPinGrid(
                    pins = state.pins,
                    columns = gridColumns,
                    savedPinIds = savedPinIds,
                    isLoadingMore = state.isLoadingMore,
                    canLoadMore = state.nextBookmark != null,
                    onPinClick = onPinClick,
                    onToggleSave = viewModel::toggleSavePin,
                    onLoadMore = viewModel::loadNextPage,
                )
            }
        }
    }
}

@Composable
private fun ErrorBanner(
    error: PinterestError,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val message = when (error) {
        is PinterestError.AuthRequired ->
            error.message
        is PinterestError.RateLimited ->
            "Troppe richieste verso Pinterest (HTTP 429). Attendi qualche secondo e riprova."
        is PinterestError.Network ->
            "Errore di rete: ${error.message}"
        is PinterestError.Parse ->
            "Risposta inattesa da Pinterest: ${error.message}"
        is PinterestError.NotFound ->
            error.message
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
        ),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                if (error is PinterestError.AuthRequired) {
                    TextButton(onClick = onOpenSettings) {
                        Text("Impostazioni")
                    }
                }
                Button(onClick = onRetry) {
                    Text("Riprova")
                }
            }
        }
    }
}
