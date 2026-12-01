package dev.pierf.pinlite.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dev.pierf.pinlite.R
import dev.pierf.pinlite.di.AppContainer
import dev.pierf.pinlite.ui.screens.auth.LoginWebViewScreen
import dev.pierf.pinlite.ui.screens.bookmarks.BookmarksScreen
import dev.pierf.pinlite.ui.screens.bookmarks.BookmarksViewModel
import dev.pierf.pinlite.ui.screens.detail.PinDetailScreen
import dev.pierf.pinlite.ui.screens.detail.PinDetailViewModel
import dev.pierf.pinlite.ui.screens.search.SearchScreen
import dev.pierf.pinlite.ui.screens.search.SearchViewModel
import dev.pierf.pinlite.ui.screens.settings.SettingsScreen

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppNavHost(
    container: AppContainer,
    pendingExternalUrl: String? = null,
    onConsumeExternalUrl: () -> Unit = {},
) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination

    val isTopLevelTab = currentDestination?.hasRoute<AppRoute.SearchRoute>() == true ||
        currentDestination?.hasRoute<AppRoute.BookmarksRoute>() == true

    LaunchedEffect(pendingExternalUrl) {
        val url = pendingExternalUrl?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        navController.navigate(AppRoute.PinDetailRoute(pinId = extractPinIdHint(url), rawUrl = url)) {
            launchSingleTop = true
        }
        onConsumeExternalUrl()
    }

    Scaffold(
        topBar = {
            if (isTopLevelTab) {
                TopAppBar(
                    title = { Text(text = stringResource(R.string.app_name)) },
                    actions = {
                        IconButton(onClick = { navController.navigate(AppRoute.SettingsRoute) }) {
                            Icon(
                                imageVector = Icons.Filled.Settings,
                                contentDescription = stringResource(R.string.settings_title),
                            )
                        }
                    },
                )
            } else {
                TopAppBar(
                    title = {
                        val title = when {
                            currentDestination?.hasRoute<AppRoute.SettingsRoute>() == true ->
                                stringResource(R.string.settings_title)
                            currentDestination?.hasRoute<AppRoute.LoginWebViewRoute>() == true ->
                                "Login Pinterest"
                            else -> "Dettaglio Pin"
                        }
                        Text(text = title)
                    },
                    navigationIcon = {
                        IconButton(onClick = { navController.popBackStack() }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Indietro",
                            )
                        }
                    },
                )
            }
        },
        bottomBar = {
            if (isTopLevelTab) {
                NavigationBar {
                    NavigationBarItem(
                        selected = currentDestination?.hasRoute<AppRoute.SearchRoute>() == true,
                        onClick = {
                            navController.navigate(AppRoute.SearchRoute) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        label = { Text(stringResource(R.string.tab_search)) },
                    )
                    NavigationBarItem(
                        selected = currentDestination?.hasRoute<AppRoute.BookmarksRoute>() == true,
                        onClick = {
                            navController.navigate(AppRoute.BookmarksRoute) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(Icons.Filled.Favorite, contentDescription = null) },
                        label = { Text(stringResource(R.string.tab_bookmarks)) },
                    )
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = AppRoute.SearchRoute,
            modifier = Modifier.padding(innerPadding),
        ) {
            composable<AppRoute.SearchRoute> {
                val vm: SearchViewModel = viewModel(
                    factory = SearchViewModel.Factory(
                        searchRepository = container.searchRepository,
                        bookmarkRepository = container.bookmarkRepository,
                        preferencesManager = container.preferencesManager,
                    ),
                )
                SearchScreen(
                    viewModel = vm,
                    onPinClick = { pin ->
                        navController.navigate(AppRoute.PinDetailRoute(pinId = pin.id, rawUrl = pin.pinterestUrl))
                    },
                    onOpenSettings = {
                        navController.navigate(AppRoute.SettingsRoute) {
                            launchSingleTop = true
                        }
                    },
                )
            }
            composable<AppRoute.BookmarksRoute> {
                val vm: BookmarksViewModel = viewModel(
                    factory = BookmarksViewModel.Factory(
                        bookmarkRepository = container.bookmarkRepository,
                        preferencesManager = container.preferencesManager,
                    ),
                )
                BookmarksScreen(
                    viewModel = vm,
                    onPinClick = { pin ->
                        navController.navigate(AppRoute.PinDetailRoute(pinId = pin.id, rawUrl = pin.pinterestUrl))
                    },
                )
            }
            composable<AppRoute.PinDetailRoute> { backStackEntry ->
                val route = backStackEntry.toRoute<AppRoute.PinDetailRoute>()
                val vm: PinDetailViewModel = viewModel(
                    key = "pin_detail_${route.pinId}_${route.rawUrl.orEmpty()}",
                    factory = PinDetailViewModel.Factory(
                        pinId = route.pinId,
                        rawUrl = route.rawUrl,
                        searchRepository = container.searchRepository,
                        bookmarkRepository = container.bookmarkRepository,
                        imageSaver = container.imageSaver,
                    ),
                )
                PinDetailScreen(
                    viewModel = vm,
                    onRelatedPinClick = { related ->
                        navController.navigate(
                            AppRoute.PinDetailRoute(pinId = related.id, rawUrl = related.pinterestUrl),
                        )
                    },
                )
            }
            composable<AppRoute.SettingsRoute> {
                SettingsScreen(
                    container = container,
                    onOpenLoginWebView = {
                        navController.navigate(AppRoute.LoginWebViewRoute) {
                            launchSingleTop = true
                        }
                    },
                )
            }
            composable<AppRoute.LoginWebViewRoute> {
                LoginWebViewScreen(
                    sessionManager = container.sessionManager,
                    onLoginSuccess = { navController.popBackStack() },
                    onFallbackImportClick = { navController.popBackStack() },
                )
            }
        }
    }
}

private fun extractPinIdHint(rawUrl: String): String {
    val match = Regex("/pin/([A-Za-z0-9_-]+)").find(rawUrl)
    return match?.groupValues?.getOrNull(1) ?: "external"
}
