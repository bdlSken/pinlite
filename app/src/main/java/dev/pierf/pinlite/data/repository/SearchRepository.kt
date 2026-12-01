package dev.pierf.pinlite.data.repository

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import dev.pierf.pinlite.data.local.PinLiteDatabase
import dev.pierf.pinlite.data.remote.PinPage
import dev.pierf.pinlite.data.remote.PinterestApiClient
import dev.pierf.pinlite.data.remote.PinterestError
import dev.pierf.pinlite.data.remote.PinterestResult
import dev.pierf.pinlite.domain.model.Pin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

data class SearchPageBatch(
    val pins: List<Pin>,
    val nextBookmark: String?,
)

class SearchRepository(
    private val apiClient: PinterestApiClient,
    private val database: PinLiteDatabase,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val pinCache = ConcurrentHashMap<String, Pin>()
    @Volatile
    private var lastQuery: String? = null

    fun getCachedPin(pinId: String): Pin? = pinCache[pinId]

    fun cachePins(pins: List<Pin>) {
        pins.forEach { pin -> pinCache[pin.id] = pin }
    }

    fun observeRecentSearches(limit: Long = 12L): Flow<List<String>> {
        return database.pinLiteDatabaseQueries
            .selectRecentSearches(limit)
            .asFlow()
            .mapToList(Dispatchers.IO)
            .map { rows -> rows.map { it.query } }
    }

    suspend fun recordSearch(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) return
        withContext(Dispatchers.IO) {
            database.pinLiteDatabaseQueries.upsertSearchQuery(clean, clockMs())
        }
    }

    suspend fun deleteSearch(query: String) {
        withContext(Dispatchers.IO) {
            database.pinLiteDatabaseQueries.deleteSearchQuery(query)
        }
    }

    suspend fun clearSearchHistory() {
        withContext(Dispatchers.IO) {
            database.pinLiteDatabaseQueries.clearSearchHistory()
        }
    }

    suspend fun searchFirstPage(
        query: String,
        minItemsTarget: Int = DEFAULT_MIN_ITEMS_TARGET,
        maxAutoHops: Int = DEFAULT_MAX_AUTO_HOPS,
    ): PinterestResult<SearchPageBatch> {
        lastQuery = query.trim().takeIf { it.isNotEmpty() }
        return collectPages(
            query = query,
            initialCursor = null,
            alreadySeenIds = emptySet(),
            minItemsTarget = minItemsTarget,
            maxAutoHops = maxAutoHops,
        )
    }

    suspend fun searchNextPage(
        query: String,
        cursor: String,
        alreadySeenIds: Set<String>,
        minItemsTarget: Int = DEFAULT_MIN_ITEMS_TARGET,
        maxAutoHops: Int = DEFAULT_MAX_AUTO_HOPS,
    ): PinterestResult<SearchPageBatch> {
        return collectPages(
            query = query,
            initialCursor = cursor,
            alreadySeenIds = alreadySeenIds,
            minItemsTarget = minItemsTarget,
            maxAutoHops = maxAutoHops,
        )
    }

    private suspend fun collectPages(
        query: String,
        initialCursor: String?,
        alreadySeenIds: Set<String>,
        minItemsTarget: Int,
        maxAutoHops: Int,
    ): PinterestResult<SearchPageBatch> {
        val seen = HashSet(alreadySeenIds)
        val accumulated = ArrayList<Pin>()
        var currentCursor: String? = initialCursor
        var hops = 0

        while (hops < maxAutoHops) {
            when (val res = apiClient.searchPins(query = query, bookmark = currentCursor)) {
                is PinterestResult.Failure -> {
                    return if (accumulated.isNotEmpty()) {
                        PinterestResult.Success(
                            SearchPageBatch(
                                pins = accumulated,
                                nextBookmark = currentCursor,
                            ),
                        )
                    } else {
                        res
                    }
                }
                is PinterestResult.Success -> {
                    val page = res.data
                    val unique = page.pins.filter { pin -> seen.add(pin.id) }
                    cachePins(unique)
                    accumulated += unique
                    currentCursor = page.nextBookmark
                    hops++

                    if (accumulated.size >= minItemsTarget || currentCursor == null) {
                        break
                    }
                }
            }
        }

        return PinterestResult.Success(
            SearchPageBatch(
                pins = accumulated,
                nextBookmark = currentCursor,
            ),
        )
    }

    suspend fun getPinDetail(pinId: String): PinterestResult<Pin> {
        val result = apiClient.getPinDetail(pinId)
        if (result is PinterestResult.Success) {
            pinCache[result.data.id] = result.data
        }
        return result
    }

    suspend fun resolveAndFetchPin(rawUrl: String): PinterestResult<Pin> {
        return when (val resolved = apiClient.resolvePinIdFromUrl(rawUrl)) {
            is PinterestResult.Failure -> resolved
            is PinterestResult.Success -> {
                getCachedPin(resolved.data)?.let { cached ->
                    return PinterestResult.Success(cached)
                }
                getPinDetail(resolved.data)
            }
        }
    }

    suspend fun getRelatedPins(pin: Pin, bookmark: String? = null): PinterestResult<PinPage> {
        val result = apiClient.getRelatedPins(pinId = pin.id, bookmark = bookmark)
        if (result is PinterestResult.Success) {
            if (result.data.pins.isNotEmpty() || bookmark != null) {
                cachePins(result.data.pins)
                return result
            }
        } else if (result is PinterestResult.Failure && result.error !is PinterestError.NotFound) {
            return result
        }

        // Fallback per ID guest (es. e1_...) o risultati vuoti: ricerca affine da titolo o ultima query.
        if (bookmark == null) {
            val fallbackQuery = buildRelatedFallbackQuery(pin)
            if (fallbackQuery != null) {
                val searchFallback = apiClient.searchPins(query = fallbackQuery)
                if (searchFallback is PinterestResult.Success) {
                    val filtered = searchFallback.data.pins.filter { it.id != pin.id }
                    cachePins(filtered)
                    return PinterestResult.Success(
                        PinPage(
                            pins = filtered,
                            nextBookmark = null,
                            rawResultCount = searchFallback.data.rawResultCount,
                            filteredOutCount = searchFallback.data.filteredOutCount,
                        ),
                    )
                }
            }
        }

        return result
    }

    private fun buildRelatedFallbackQuery(pin: Pin): String? {
        val titleTokens = pin.title
            .split(Regex("[^\\p{L}\\p{Nd}]+"))
            .filter { it.length >= 3 }
            .take(4)
        if (titleTokens.isNotEmpty()) {
            return titleTokens.joinToString(" ")
        }
        return lastQuery
    }

    private companion object {
        const val DEFAULT_MIN_ITEMS_TARGET = 8
        const val DEFAULT_MAX_AUTO_HOPS = 3
    }
}
