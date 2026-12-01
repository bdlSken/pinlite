package dev.pierf.pinlite.data.repository

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.pierf.pinlite.data.auth.PersistentCookieJar
import dev.pierf.pinlite.data.auth.SessionManager
import dev.pierf.pinlite.data.auth.StringCipher
import dev.pierf.pinlite.data.local.PinLiteDatabase
import dev.pierf.pinlite.data.remote.PinterestApiClient
import dev.pierf.pinlite.data.remote.PinterestParser
import dev.pierf.pinlite.data.remote.PinterestResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SearchRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var driver: SqlDriver
    private lateinit var database: PinLiteDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var repository: SearchRepository

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()

        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        PinLiteDatabase.Schema.create(driver)
        database = PinLiteDatabase(driver)

        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { tempFolder.newFile("search_repo_session.preferences_pb") },
        )
        val cipher = object : StringCipher {
            override fun encrypt(plaintext: String): String = plaintext
            override fun decrypt(ciphertext: String): String = ciphertext
        }
        val sessionManager = SessionManager(dataStore, cipher, json, scope)
        val cookieJar = PersistentCookieJar(sessionManager, scope)
        val okHttp = OkHttpClient.Builder().cookieJar(cookieJar).build()
        val apiClient = PinterestApiClient(
            okHttpClient = okHttp,
            cookieJar = cookieJar,
            parser = PinterestParser(json),
            json = json,
            baseUrl = server.url("/"),
        )
        var nowMs = 1000L
        repository = SearchRepository(apiClient, database, clockMs = { nowMs += 10L; nowMs })
    }

    @After
    fun tearDown() {
        server.shutdown()
        driver.close()
        scope.cancel()
    }

    @Test
    fun searchFirstPageAutoPaginatesAndDeduplicatesPins() = runBlocking {
        // Bootstrap
        server.enqueue(MockResponse().setResponseCode(200).setBody(""))
        // Hop 1: solo 1 pin valido (sotto target=3) -> auto-paginazione
        server.enqueue(MockResponse().setResponseCode(200).setBody(pagePayload(bookmark = "c2", ids = listOf("p1"))))
        // Hop 2: ripete p1 + aggiunge p2 -> totale 2 (ancora < 3)
        server.enqueue(MockResponse().setResponseCode(200).setBody(pagePayload(bookmark = "c3", ids = listOf("p1", "p2"))))
        // Hop 3: aggiunge p3 -> raggiunge target 3
        server.enqueue(MockResponse().setResponseCode(200).setBody(pagePayload(bookmark = "c4", ids = listOf("p3"))))

        val result = repository.searchFirstPage(query = "poster", minItemsTarget = 3, maxAutoHops = 3)
        assertTrue(result is PinterestResult.Success)
        val batch = (result as PinterestResult.Success).data
        assertEquals(listOf("p1", "p2", "p3"), batch.pins.map { it.id })
        assertEquals("c4", batch.nextBookmark)
        assertEquals("p2", repository.getCachedPin("p2")?.id)
    }

    @Test
    fun recordAndDeleteSearchHistory() = runBlocking {
        repository.recordSearch("brutalism")
        repository.recordSearch("lamp")
        assertEquals(listOf("lamp", "brutalism"), repository.observeRecentSearches().first())

        repository.deleteSearch("lamp")
        assertEquals(listOf("brutalism"), repository.observeRecentSearches().first())
    }

    private fun pagePayload(bookmark: String, ids: List<String>): String {
        val items = ids.joinToString(",") { id ->
            """
            {
              "id": "$id",
              "title": "Pin $id",
              "images": {
                "orig": { "url": "https://i.pinimg.com/originals/$id.jpg", "width": 800, "height": 1000 }
              }
            }
            """.trimIndent()
        }
        return """
            {
              "resource_response": {
                "bookmark": "$bookmark",
                "data": { "results": [$items] }
              }
            }
        """.trimIndent()
    }
}
