package dev.pierf.pinlite.domain.model

sealed interface SessionState {
    data object Guest : SessionState

    data class Authenticated(
        val updatedAtEpochMs: Long,
        val hasCsrfToken: Boolean,
    ) : SessionState
}
