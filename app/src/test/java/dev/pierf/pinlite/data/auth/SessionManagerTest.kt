package dev.pierf.pinlite.data.auth

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.pierf.pinlite.domain.model.SessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SessionManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var scope: CoroutineScope
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun saveImportAndClearSessionLifecycle() = runBlocking {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { tempFolder.newFile("session_lifecycle.preferences_pb") },
        )
        val cipher = object : StringCipher {
            override fun encrypt(plaintext: String): String = "ENC:$plaintext"
            override fun decrypt(ciphertext: String): String? =
                if (ciphertext.startsWith("ENC:")) ciphertext.removePrefix("ENC:") else null
        }

        val manager = SessionManager(dataStore, cipher, json, scope, clockMs = { 123456L })
        manager.awaitInitialized()
        assertEquals(SessionState.Guest, manager.sessionState.value)

        val imported = manager.importFromRawCookieHeader(
            "Cookie: _pinterest_sess=\"abc123token\"; csrftoken=csrf999; _auth=1",
        )
        assertTrue(imported.isSuccess)
        val snapshot = manager.currentCookiesSnapshot()
        assertEquals("abc123token", snapshot["_pinterest_sess"])
        assertEquals("csrf999", snapshot["csrftoken"])
        assertEquals("1", snapshot["_auth"])

        // Token nudo senza '='
        val bareImport = manager.importFromRawCookieHeader("bare_token_only")
        assertTrue(bareImport.isSuccess)
        assertEquals("bare_token_only", manager.currentCookiesSnapshot()["_pinterest_sess"])

        // Input vuoto rifiutato
        val invalid = manager.importFromRawCookieHeader("csrftoken=onlycsrf")
        assertTrue(invalid.isFailure)

        manager.clearSession()
        assertTrue(manager.currentCookiesSnapshot().isEmpty())
    }

    @Test
    fun corruptedCiphertextFallsBackSafelyToGuest() = runBlocking {
        val file = tempFolder.newFile("corrupted.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { file },
        )
        val goodCipher = object : StringCipher {
            override fun encrypt(plaintext: String): String = "ENC:$plaintext"
            override fun decrypt(ciphertext: String): String? =
                if (ciphertext.startsWith("ENC:")) ciphertext.removePrefix("ENC:") else null
        }
        val firstManager = SessionManager(dataStore, goodCipher, json, scope)
        firstManager.awaitInitialized()
        firstManager.saveSession("valid_sess", "valid_csrf")

        val brokenCipher = object : StringCipher {
            override fun encrypt(plaintext: String): String = plaintext
            override fun decrypt(ciphertext: String): String? = null
        }
        val secondManager = SessionManager(dataStore, brokenCipher, json, scope)
        secondManager.awaitInitialized()

        assertEquals(SessionState.Guest, secondManager.sessionState.value)
        assertTrue(secondManager.currentCookiesSnapshot().isEmpty())
    }
}
