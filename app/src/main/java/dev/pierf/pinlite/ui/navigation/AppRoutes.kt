package dev.pierf.pinlite.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
sealed interface AppRoute {
    @Serializable
    data object SearchRoute : AppRoute

    @Serializable
    data object BookmarksRoute : AppRoute

    @Serializable
    data class PinDetailRoute(
        val pinId: String,
        val rawUrl: String? = null,
    ) : AppRoute

    @Serializable
    data object SettingsRoute : AppRoute

    @Serializable
    data object LoginWebViewRoute : AppRoute
}
