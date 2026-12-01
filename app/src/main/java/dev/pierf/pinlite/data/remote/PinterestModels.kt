package dev.pierf.pinlite.data.remote

import dev.pierf.pinlite.domain.model.Pin

data class PinPage(
    val pins: List<Pin>,
    val nextBookmark: String?,
    val rawResultCount: Int,
    val filteredOutCount: Int,
)

sealed interface PinterestError {
    data class AuthRequired(val httpCode: Int, val message: String) : PinterestError
    data class RateLimited(val retryAfterSeconds: Long?) : PinterestError
    data class Network(val message: String) : PinterestError
    data class Parse(val message: String) : PinterestError
    data class NotFound(val message: String) : PinterestError
}

sealed interface PinterestResult<out T> {
    data class Success<T>(val data: T) : PinterestResult<T>
    data class Failure(val error: PinterestError) : PinterestResult<Nothing>
}
