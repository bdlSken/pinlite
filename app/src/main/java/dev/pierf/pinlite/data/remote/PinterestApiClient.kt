package dev.pierf.pinlite.data.remote

import dev.pierf.pinlite.data.auth.PersistentCookieJar
import dev.pierf.pinlite.domain.model.Pin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder

class PinterestApiClient(
    private val okHttpClient: OkHttpClient,
    private val cookieJar: PersistentCookieJar,
    private val parser: PinterestParser,
    private val json: Json,
    private val baseUrl: HttpUrl = DEFAULT_BASE_URL.toHttpUrl(),
) {
    private val bootstrapMutex = Mutex()
    @Volatile
    private var guestBootstrapped = false

    private val redirectClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    suspend fun searchPins(query: String, bookmark: String? = null): PinterestResult<PinPage> {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) {
            return PinterestResult.Success(
                PinPage(pins = emptyList(), nextBookmark = null, rawResultCount = 0, filteredOutCount = 0),
            )
        }

        val encodedQuery = URLEncoder.encode(cleanQuery, Charsets.UTF_8.name())
        val sourceUrl = "/search/pins/?q=$encodedQuery&rs=typed"

        val dataPayload = buildJsonObject {
            put(
                "options",
                buildJsonObject {
                    put("query", cleanQuery)
                    put("scope", "pins")
                    put("auto_correction_disabled", false)
                    put("redux_normalize_feed", true)
                    if (!bookmark.isNullOrBlank()) {
                        put("bookmarks", JsonArray(listOf(JsonPrimitive(bookmark))))
                    }
                },
            )
            put("context", buildJsonObject {})
        }

        val url = baseUrl.newBuilder()
            .addPathSegments("resource/BaseSearchResource/get/")
            .addQueryParameter("source_url", sourceUrl)
            .addQueryParameter("data", json.encodeToString(dataPayload))
            .build()

        return executeResourceGet(
            url = url,
            sourceUrl = sourceUrl,
            pwsHandler = PWS_HANDLER_SEARCH,
        ) { body ->
            parser.parseSearchResponse(body)
        }
    }

    suspend fun getPinDetail(pinId: String): PinterestResult<Pin> {
        val cleanId = pinId.trim()
        val sourceUrl = "/pin/$cleanId/"

        val dataPayload = buildJsonObject {
            put(
                "options",
                buildJsonObject {
                    put("id", cleanId)
                    put("field_set_key", "detailed")
                    put("fetch_visual_search_objects", false)
                },
            )
            put("context", buildJsonObject {})
        }

        val url = baseUrl.newBuilder()
            .addPathSegments("resource/PinResource/get/")
            .addQueryParameter("source_url", sourceUrl)
            .addQueryParameter("data", json.encodeToString(dataPayload))
            .build()

        return executeResourceGet(
            url = url,
            sourceUrl = sourceUrl,
            pwsHandler = PWS_HANDLER_PIN,
        ) { body ->
            parser.parsePinDetailResponse(body)
        }
    }

    suspend fun getRelatedPins(pinId: String, bookmark: String? = null): PinterestResult<PinPage> {
        val cleanId = pinId.trim()
        val sourceUrl = "/pin/$cleanId/"

        val dataPayload = buildJsonObject {
            put(
                "options",
                buildJsonObject {
                    put("pin_id", cleanId)
                    put("context_pin_ids", JsonArray(emptyList()))
                    put("page_size", 24)
                    if (!bookmark.isNullOrBlank()) {
                        put("bookmarks", JsonArray(listOf(JsonPrimitive(bookmark))))
                    }
                },
            )
            put("context", buildJsonObject {})
        }

        val url = baseUrl.newBuilder()
            .addPathSegments("resource/RelatedModulesResource/get/")
            .addQueryParameter("source_url", sourceUrl)
            .addQueryParameter("data", json.encodeToString(dataPayload))
            .build()

        return executeResourceGet(
            url = url,
            sourceUrl = sourceUrl,
            pwsHandler = PWS_HANDLER_PIN,
        ) { body ->
            parser.parseRelatedResponse(body)
        }
    }

    suspend fun resolvePinIdFromUrl(rawUrl: String): PinterestResult<String> {
        parser.extractPinIdFromUrl(rawUrl)?.let { return PinterestResult.Success(it) }

        return withContext(Dispatchers.IO) {
            var currentUrl = rawUrl.trim().toHttpUrlOrNull()
                ?: return@withContext PinterestResult.Failure(PinterestError.NotFound("URL non valido"))

            repeat(MAX_REDIRECT_HOPS) {
                val request = Request.Builder()
                    .url(currentUrl)
                    .head()
                    .header("User-Agent", DESKTOP_USER_AGENT)
                    .build()

                val nextUrl: HttpUrl? = try {
                    redirectClient.newCall(request).execute().use { response ->
                        if (response.code == 405) {
                            // Alcuni shortener rifiutano HEAD: fallback immediato a GET.
                            null
                        } else {
                            val location = response.header("Location")
                            if (location != null) {
                                currentUrl.resolve(location)
                            } else {
                                response.request.url
                            }
                        }
                    }
                } catch (e: IOException) {
                    return@withContext PinterestResult.Failure(
                        PinterestError.Network(e.message ?: "Errore di rete durante risoluzione link"),
                    )
                }

                val resolved = nextUrl ?: executeGetForLocation(currentUrl)
                    ?: return@withContext PinterestResult.Failure(
                        PinterestError.Network("Impossibile risolvere il redirect del link"),
                    )

                parser.extractPinIdFromUrl(resolved.toString())?.let { pinId ->
                    return@withContext PinterestResult.Success(pinId)
                }

                if (resolved == currentUrl) {
                    return@withContext PinterestResult.Failure(
                        PinterestError.NotFound("Nessun ID Pin trovato nell'URL"),
                    )
                }
                currentUrl = resolved
            }

            PinterestResult.Failure(PinterestError.NotFound("Troppi redirect senza un ID Pin valido"))
        }
    }

    private fun executeGetForLocation(url: HttpUrl): HttpUrl? {
        val getReq = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", DESKTOP_USER_AGENT)
            .build()

        return try {
            redirectClient.newCall(getReq).execute().use { resp ->
                val location = resp.header("Location")
                if (location != null) url.resolve(location) else resp.request.url
            }
        } catch (_: IOException) {
            null
        }
    }

    private suspend fun <T> executeResourceGet(
        url: HttpUrl,
        sourceUrl: String,
        pwsHandler: String,
        parseBody: (String) -> PinterestResult<T>,
    ): PinterestResult<T> = withContext(Dispatchers.IO) {
        ensureGuestBootstrapIfNeeded()

        var attempt = 0
        while (true) {
            val requestBuilder = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Accept", "application/json, text/javascript, */*; q=0.01")
                .header("Accept-Language", "it-IT,it;q=0.9,en-US;q=0.8,en;q=0.7")
                .header("X-Requested-With", "XMLHttpRequest")
                .header("X-Pinterest-AppState", "active")
                .header("X-Pinterest-Source-Url", sourceUrl)
                .header("X-Pinterest-PWS-Handler", pwsHandler)
                .header("Referer", "${baseUrl.toString().trimEnd('/')}/")

            cookieJar.currentCsrfToken()?.let { csrf ->
                requestBuilder.header("X-CSRFToken", csrf)
            }

            try {
                okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                    val code = response.code
                    val body = response.body?.string().orEmpty()

                    when {
                        code == 401 || code == 403 -> {
                            return@withContext PinterestResult.Failure(
                                PinterestError.AuthRequired(
                                    httpCode = code,
                                    message = "Accesso richiesto o sessione scaduta (HTTP $code)",
                                ),
                            )
                        }
                        code == 404 -> {
                            return@withContext PinterestResult.Failure(
                                PinterestError.NotFound("Risorsa non trovata (HTTP 404)"),
                            )
                        }
                        code == 429 -> {
                            val retryAfter = response.header("Retry-After")?.toLongOrNull()
                            if (attempt < MAX_RATE_LIMIT_RETRIES) {
                                val waitMs = computeBackoffMs(attempt, retryAfter)
                                attempt++
                                delay(waitMs)
                            } else {
                                return@withContext PinterestResult.Failure(
                                    PinterestError.RateLimited(retryAfterSeconds = retryAfter),
                                )
                            }
                        }
                        !response.isSuccessful -> {
                            return@withContext PinterestResult.Failure(
                                PinterestError.Network("Errore HTTP $code da Pinterest"),
                            )
                        }
                        else -> {
                            return@withContext parseBody(body)
                        }
                    }
                }
            } catch (e: IOException) {
                return@withContext PinterestResult.Failure(
                    PinterestError.Network(e.message ?: "Errore di connessione"),
                )
            }
        }
        @Suppress("UNREACHABLE_CODE")
        PinterestResult.Failure(PinterestError.Network("Errore imprevisto"))
    }

    private suspend fun ensureGuestBootstrapIfNeeded() {
        if (guestBootstrapped || cookieJar.currentCsrfToken() != null) {
            guestBootstrapped = true
            return
        }

        bootstrapMutex.withLock {
            if (guestBootstrapped || cookieJar.currentCsrfToken() != null) {
                guestBootstrapped = true
                return
            }

            val req = Request.Builder()
                .url(baseUrl)
                .get()
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml")
                .build()

            try {
                okHttpClient.newCall(req).execute().close()
            } catch (_: IOException) {
                // Il fallimento del bootstrap silenzioso non blocca la chiamata principale.
            } finally {
                guestBootstrapped = true
            }
        }
    }

    private fun computeBackoffMs(attempt: Int, retryAfterSec: Long?): Long {
        if (retryAfterSec != null && retryAfterSec in 1..3) {
            return retryAfterSec * 1000L
        }
        return if (attempt == 0) 500L else 1500L
    }

    private companion object {
        const val DEFAULT_BASE_URL = "https://www.pinterest.com/"
        const val PWS_HANDLER_SEARCH = "www/search/[scope].js"
        const val PWS_HANDLER_PIN = "www/pin/[id].js"
        const val MAX_REDIRECT_HOPS = 5
        const val MAX_RATE_LIMIT_RETRIES = 2
        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"
    }
}
