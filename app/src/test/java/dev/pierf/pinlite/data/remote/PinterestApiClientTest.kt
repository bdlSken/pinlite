package dev.pierf.pinlite.data.remote

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.pierf.pinlite.data.auth.PersistentCookieJar
import dev.pierf.pinlite.data.auth.SessionManager
import dev.pierf.pinlite.data.auth.StringCipher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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

class PinterestApiClientTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope
    private lateinit var apiClient: PinterestApiClient
    private lateinit var cookieJar: PersistentCookieJar
    private lateinit var sessionManager: SessionManager

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    private val fakeCipher = object : StringCipher {
        override fun encrypt(plaintext: String): String = plaintext
        override fun decrypt(ciphertext: String): String = ciphertext
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()

        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { tempFolder.newFile("test_session.preferences_pb") },
        )
        sessionManager = SessionManager(dataStore, fakeCipher, json, scope)
        cookieJar = PersistentCookieJar(sessionManager, scope)
        val okHttp = OkHttpClient.Builder().cookieJar(cookieJar).build()
        apiClient = PinterestApiClient(
            okHttpClient = okHttp,
            cookieJar = cookieJar,
            parser = PinterestParser(json),
            json = json,
            baseUrl = server.url("/"),
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
        scope.cancel()
    }

    @Test
    fun searchPinsPerformsGuestBootstrapAndSendsExpectedHeaders() = runBlocking {
        sessionManager.awaitInitialized()
        // Nota: MockWebServer usa host localhost, quindi simuliamo csrftoken da sessione o via host locale:
        // qui verifichiamo che bootstrap + ricerca partano in sequenza con gli header browser richiesti.
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("<html>ok</html>"),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "resource_response": {
                        "bookmark": "next-1",
                        "data": {
                          "results": [
                            {
                              "id": "555",
                              "title": "Bauhaus Lamp",
                              "images": {
                                "orig": { "url": "https://i.pinimg.com/originals/555.jpg", "width": 800, "height": 1000 }
                              }
                            }
                          ]
                        }
                      }
                    }
                    """.trimIndent(),
                ),
        )

        val result = apiClient.searchPins("bauhaus lamp")
        assertTrue(result is PinterestResult.Success)
        assertEquals(1, (result as PinterestResult.Success).data.pins.size)

        val bootstrapReq = server.takeRequest()
        assertEquals("/", bootstrapReq.path)

        val searchReq = server.takeRequest()
        assertTrue(searchReq.path!!.startsWith("/resource/BaseSearchResource/get/"))
        assertEquals("XMLHttpRequest", searchReq.getHeader("X-Requested-With"))
        assertEquals("active", searchReq.getHeader("X-Pinterest-AppState"))
        assertEquals("www/search/[scope].js", searchReq.getHeader("X-Pinterest-PWS-Handler"))
        assertTrue(searchReq.getHeader("X-Pinterest-Source-Url")!!.contains("/search/pins/?q=bauhaus+lamp"))
        assertEquals(server.url("/").toString(), searchReq.getHeader("Referer"))
    }

    @Test
    fun resolvePinIdFromUrlSupportsDirectAndRedirectedShortLinks() = runBlocking {
        sessionManager.awaitInitialized()

        val direct = apiClient.resolvePinIdFromUrl("https://www.pinterest.com/pin/123456789/")
        assertEquals(PinterestResult.Success("123456789"), direct)
        assertEquals(0, server.requestCount)

        server.enqueue(
            MockResponse()
                .setResponseCode(301)
                .addHeader("Location", "https://www.pinterest.com/pin/987654321/?sent=1"),
        )

        val shortUrl = server.url("/short123").toString()
        val redirected = apiClient.resolvePinIdFromUrl(shortUrl)
        assertEquals(PinterestResult.Success("987654321"), redirected)
    }

    @Test
    fun mapsHttpErrorsToTypedPinterestErrors() = runBlocking {
        sessionManager.awaitInitialized()

        // 1. Bootstrap + 401
        server.enqueue(MockResponse().setResponseCode(200).setBody(""))
        server.enqueue(MockResponse().setResponseCode(401).setBody("Unauthorized"))
        val authErr = apiClient.getPinDetail("111")
        assertTrue(authErr is PinterestResult.Failure && authErr.error is PinterestError.AuthRequired)

        // 2. 404
        server.enqueue(MockResponse().setResponseCode(404).setBody("Not Found"))
        val notFound = apiClient.getPinDetail("222")
        assertTrue(notFound is PinterestResult.Failure && notFound.error is PinterestError.NotFound)

        // 3. 429 con 2 retry falliti -> RateLimited
        server.enqueue(MockResponse().setResponseCode(429))
        server.enqueue(MockResponse().setResponseCode(429))
        server.enqueue(MockResponse().setResponseCode(429))
        val rateLimited = apiClient.getPinDetail("333")
        assertTrue(rateLimited is PinterestResult.Failure && rateLimited.error is PinterestError.RateLimited)
    }
}
