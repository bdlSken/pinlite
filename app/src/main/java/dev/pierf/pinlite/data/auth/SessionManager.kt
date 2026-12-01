package dev.pierf.pinlite.data.auth

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.pierf.pinlite.domain.model.SessionState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class StoredSession(
    val pinterestSess: String,
    val csrfToken: String? = null,
    val extraCookies: Map<String, String> = emptyMap(),
    val updatedAtEpochMs: Long,
)

class SessionManager(
    private val dataStore: DataStore<Preferences>,
    private val cipher: StringCipher,
    private val json: Json,
    scope: CoroutineScope,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val _storedSession = MutableStateFlow<StoredSession?>(null)
    private val initialized = CompletableDeferred<Unit>()

    val sessionState: StateFlow<SessionState> = _storedSession
        .map { stored ->
            if (stored == null || stored.pinterestSess.isBlank()) {
                SessionState.Guest
            } else {
                SessionState.Authenticated(
                    updatedAtEpochMs = stored.updatedAtEpochMs,
                    hasCsrfToken = !stored.csrfToken.isNullOrBlank(),
                )
            }
        }
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = SessionState.Guest,
        )

    init {
        scope.launch {
            dataStore.data.collect { prefs ->
                val encryptedBlob = prefs[ENCRYPTED_SESSION_KEY]
                val decoded = encryptedBlob
                    ?.let { cipher.decrypt(it) }
                    ?.let { decryptedJson -> decodeSessionSafely(decryptedJson) }
                _storedSession.value = decoded
                if (!initialized.isCompleted) {
                    initialized.complete(Unit)
                }
            }
        }
    }

    suspend fun awaitInitialized() {
        initialized.await()
    }

    fun currentCookiesSnapshot(): Map<String, String> {
        val stored = _storedSession.value ?: return emptyMap()
        if (stored.pinterestSess.isBlank()) return emptyMap()

        return buildMap {
            putAll(stored.extraCookies)
            put(COOKIE_PINTEREST_SESS, stored.pinterestSess)
            stored.csrfToken?.takeIf { it.isNotBlank() }?.let { put(COOKIE_CSRF_TOKEN, it) }
        }
    }

    suspend fun saveSession(
        pinterestSess: String,
        csrfToken: String?,
        extraCookies: Map<String, String> = emptyMap(),
    ) {
        val cleanSess = pinterestSess.trim()
        require(cleanSess.isNotEmpty()) { "Il cookie _pinterest_sess non può essere vuoto" }

        val cleanCsrf = csrfToken?.trim()?.takeIf { it.isNotEmpty() }
        val cleanExtras = extraCookies
            .filterKeys { it != COOKIE_PINTEREST_SESS && it != COOKIE_CSRF_TOKEN }
            .filterValues { it.isNotBlank() }

        val session = StoredSession(
            pinterestSess = cleanSess,
            csrfToken = cleanCsrf,
            extraCookies = cleanExtras,
            updatedAtEpochMs = clockMs(),
        )
        persistSession(session)
    }

    suspend fun importFromRawCookieHeader(rawInput: String): Result<SessionState.Authenticated> {
        val parsed = parseRawCookieInput(rawInput)
            ?: return Result.failure(
                IllegalArgumentException("Cookie _pinterest_sess non trovato o non valido."),
            )

        val sess = parsed[COOKIE_PINTEREST_SESS]?.trim().orEmpty()
        if (sess.isEmpty()) {
            return Result.failure(
                IllegalArgumentException("Il cookie _pinterest_sess non può essere vuoto."),
            )
        }

        val csrf = parsed[COOKIE_CSRF_TOKEN]?.trim()?.takeIf { it.isNotEmpty() }
        val extras = parsed.filterKeys { it == COOKIE_AUTH }

        saveSession(
            pinterestSess = sess,
            csrfToken = csrf,
            extraCookies = extras,
        )
        return Result.success(
            SessionState.Authenticated(
                updatedAtEpochMs = _storedSession.value?.updatedAtEpochMs ?: clockMs(),
                hasCsrfToken = csrf != null,
            ),
        )
    }

    suspend fun updateRotatedCookies(pinterestSess: String?, csrfToken: String?) {
        val current = _storedSession.value ?: return
        val nextSess = pinterestSess?.trim()?.takeIf { it.isNotEmpty() } ?: current.pinterestSess
        val nextCsrf = csrfToken?.trim()?.takeIf { it.isNotEmpty() } ?: current.csrfToken
        if (nextSess == current.pinterestSess && nextCsrf == current.csrfToken) return

        persistSession(
            current.copy(
                pinterestSess = nextSess,
                csrfToken = nextCsrf,
                updatedAtEpochMs = clockMs(),
            ),
        )
    }

    suspend fun clearSession() {
        _storedSession.value = null
        dataStore.edit { prefs ->
            prefs.remove(ENCRYPTED_SESSION_KEY)
        }
    }

    private suspend fun persistSession(session: StoredSession) {
        _storedSession.value = session
        val encoded = json.encodeToString(session)
        val encrypted = cipher.encrypt(encoded)
        dataStore.edit { prefs ->
            prefs[ENCRYPTED_SESSION_KEY] = encrypted
        }
    }

    private fun decodeSessionSafely(rawJson: String): StoredSession? {
        return try {
            json.decodeFromString<StoredSession>(rawJson)
                .takeIf { it.pinterestSess.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseRawCookieInput(rawInput: String): Map<String, String>? {
        val trimmed = rawInput.trim()
            .removePrefix("Cookie:")
            .removePrefix("cookie:")
            .trim()
        if (trimmed.isEmpty()) return null

        // Token nudo senza '=' -> interpretato direttamente come _pinterest_sess.
        if (!trimmed.contains('=')) {
            val bareToken = trimmed.trim('"', '\'', ';', ' ')
            return bareToken.takeIf { it.isNotEmpty() }?.let { mapOf(COOKIE_PINTEREST_SESS to it) }
        }

        val result = linkedMapOf<String, String>()
        trimmed.split(';', '\n', '\r')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { segment ->
                val idx = segment.indexOf('=')
                if (idx > 0) {
                    val name = segment.substring(0, idx).trim()
                    val value = segment.substring(idx + 1).trim().trim('"')
                    if (name.isNotEmpty() && value.isNotEmpty()) {
                        result[name] = value
                    }
                }
            }
        return result.takeIf { it.isNotEmpty() }
    }

    companion object {
        const val COOKIE_PINTEREST_SESS = "_pinterest_sess"
        const val COOKIE_CSRF_TOKEN = "csrftoken"
        const val COOKIE_AUTH = "_auth"
        private val ENCRYPTED_SESSION_KEY = stringPreferencesKey("encrypted_session_blob")
    }
}
