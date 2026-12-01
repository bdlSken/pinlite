package dev.pierf.pinlite.ui.screens.settings

import android.webkit.CookieManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pierf.pinlite.data.repository.ImportMode
import dev.pierf.pinlite.di.AppContainer
import dev.pierf.pinlite.domain.model.AppPreferences
import dev.pierf.pinlite.domain.model.AppThemeMode
import dev.pierf.pinlite.domain.model.SessionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsScreen(
    container: AppContainer,
    onOpenLoginWebView: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sessionState by container.sessionManager.sessionState.collectAsStateWithLifecycle()
    val preferences by container.preferencesManager.preferences.collectAsStateWithLifecycle(
        initialValue = AppPreferences(),
    )

    var cacheSizeBytes by remember { mutableLongStateOf(0L) }
    var showImportCookieDialog by remember { mutableStateOf(false) }
    var pendingJsonImport by remember { mutableStateOf<String?>(null) }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val payload = container.bookmarkRepository.exportToJson()
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { stream ->
                        stream.write(payload.toByteArray(Charsets.UTF_8))
                    } ?: error("Impossibile aprire il file di destinazione")
                }
            }.onSuccess {
                feedbackMessage = "Backup JSON esportato con successo."
            }.onFailure { err ->
                feedbackMessage = "Export fallito: ${err.message}"
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        stream.readBytes().toString(Charsets.UTF_8)
                    } ?: error("Impossibile leggere il file selezionato")
                }
            }.onSuccess { jsonText ->
                pendingJsonImport = jsonText
            }.onFailure { err ->
                feedbackMessage = "Lettura file fallita: ${err.message}"
            }
        }
    }

    LaunchedEffect(Unit) {
        cacheSizeBytes = container.getImageCacheSizeBytes()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Stato Sessione Pinterest
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Sessione Pinterest",
                    style = MaterialTheme.typography.titleMedium,
                )

                when (val state = sessionState) {
                    SessionState.Guest -> {
                        Text(
                            text = "Modalità Guest attiva. Puoi cercare subito senza account o accedere per ridurre eventuali limiti.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    is SessionState.Authenticated -> {
                        val formattedDate = remember(state.updatedAtEpochMs) {
                            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                .format(Date(state.updatedAtEpochMs))
                        }
                        Text(
                            text = "Sessione autenticata (aggiornata: $formattedDate${if (state.hasCsrfToken) ", CSRF OK" else ""}).",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onOpenLoginWebView,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (sessionState is SessionState.Authenticated) "Rinnov. WebView" else "Accedi WebView")
                    }
                    OutlinedButton(
                        onClick = { showImportCookieDialog = true },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Importa cookie")
                    }
                }

                if (sessionState is SessionState.Authenticated) {
                    TextButton(
                        onClick = {
                            scope.launch {
                                container.sessionManager.clearSession()
                                container.persistentCookieJar.clearEphemeralCookies()
                                CookieManager.getInstance().removeAllCookies(null)
                                CookieManager.getInstance().flush()
                                feedbackMessage = "Disconnesso. Tornato in modalità Guest."
                            }
                        },
                    ) {
                        Text("Disconnetti sessione")
                    }
                }
            }
        }

        // Aspetto e Griglia
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Aspetto & Griglia",
                    style = MaterialTheme.typography.titleMedium,
                )

                Text(
                    text = "Tema applicazione",
                    style = MaterialTheme.typography.labelLarge,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        AppThemeMode.SYSTEM to "Sistema",
                        AppThemeMode.LIGHT to "Chiaro",
                        AppThemeMode.DARK to "Scuro",
                    ).forEach { (mode, label) ->
                        FilterChip(
                            selected = preferences.themeMode == mode,
                            onClick = { scope.launch { container.preferencesManager.setThemeMode(mode) } },
                            label = { Text(label) },
                        )
                    }
                }

                HorizontalDivider()

                Text(
                    text = "Colonne griglia masonry",
                    style = MaterialTheme.typography.labelLarge,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(2, 3).forEach { cols ->
                        FilterChip(
                            selected = preferences.gridColumns == cols,
                            onClick = { scope.launch { container.preferencesManager.setGridColumns(cols) } },
                            label = { Text("$cols colonne") },
                        )
                    }
                }
            }
        }

        // Cache Immagini Coil
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Cache Immagini",
                    style = MaterialTheme.typography.titleMedium,
                )
                val mb = String.format(Locale.US, "%.2f MB", cacheSizeBytes / (1024.0 * 1024.0))
                Text(
                    text = "Spazio disco occupato: $mb / 200 MB max",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            container.clearImageCache()
                            cacheSizeBytes = container.getImageCacheSizeBytes()
                            feedbackMessage = "Cache immagini svuotata."
                        }
                    },
                ) {
                    Text("Svuota cache")
                }
            }
        }

        // Backup JSON SAF
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Backup JSON (SAF)",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = "Esporta o ripristina tutti i tuoi bookmark e collezioni in un file .json locale.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { exportLauncher.launch("pinlite-backup.json") },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Esporta JSON")
                    }
                    OutlinedButton(
                        onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Importa JSON")
                    }
                }
            }
        }

        feedbackMessage?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }

    if (showImportCookieDialog) {
        ImportCookiesDialog(
            onDismiss = { showImportCookieDialog = false },
            onConfirm = { rawInput, onError ->
                scope.launch {
                    val result = container.sessionManager.importFromRawCookieHeader(rawInput)
                    if (result.isSuccess) {
                        showImportCookieDialog = false
                        feedbackMessage = "Cookie importati e cifrati nel Keystore."
                    } else {
                        onError(result.exceptionOrNull()?.message ?: "Formato cookie non valido")
                    }
                }
            },
        )
    }

    pendingJsonImport?.let { rawJson ->
        AlertDialog(
            onDismissRequest = { pendingJsonImport = null },
            title = { Text("Modalità importazione backup") },
            text = {
                Text(
                    "Scegli come importare i bookmark dal file:\n" +
                        "• Merge intelligente: aggiunge solo i nuovi bookmark senza toccare note o collezioni esistenti.\n" +
                        "• Sovrascrivi tutto: sostituisce i bookmark locali attuali con quelli del backup.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingJsonImport = null
                        scope.launch {
                            container.bookmarkRepository.importFromJson(rawJson, ImportMode.MERGE)
                                .onSuccess { s ->
                                    feedbackMessage =
                                        "Import Merge: +${s.bookmarksImported} bookmark, +${s.collectionsImported} collezioni, ${s.bookmarksSkipped} già presenti."
                                }
                                .onFailure { err ->
                                    feedbackMessage = err.message ?: "Errore importazione"
                                }
                        }
                    },
                ) {
                    Text("Merge (Consigliato)")
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            pendingJsonImport = null
                            scope.launch {
                                container.bookmarkRepository.importFromJson(rawJson, ImportMode.OVERWRITE)
                                    .onSuccess { s ->
                                        feedbackMessage =
                                            "Import Sovrascrivi: ${s.bookmarksImported} bookmark ripristinati."
                                    }
                                    .onFailure { err ->
                                        feedbackMessage = err.message ?: "Errore importazione"
                                    }
                            }
                        },
                    ) {
                        Text("Sovrascrivi", color = MaterialTheme.colorScheme.error)
                    }
                    TextButton(onClick = { pendingJsonImport = null }) {
                        Text("Annulla")
                    }
                }
            },
        )
    }
}

@Composable
private fun ImportCookiesDialog(
    onDismiss: () -> Unit,
    onConfirm: (rawInput: String, onError: (String) -> Unit) -> Unit,
) {
    var input by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Importa cookie Pinterest") },
        text = {
            Column {
                Text(
                    text = "Incolla l'header Cookie del browser (es. _pinterest_sess=...; csrftoken=...) oppure il solo valore di _pinterest_sess.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = input,
                    onValueChange = {
                        input = it
                        errorText = null
                    },
                    label = { Text("Cookie / _pinterest_sess") },
                    isError = errorText != null,
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
                errorText?.let { err ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(input) { err -> errorText = err }
                },
            ) {
                Text("Salva")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Annulla")
            }
        },
    )
}
