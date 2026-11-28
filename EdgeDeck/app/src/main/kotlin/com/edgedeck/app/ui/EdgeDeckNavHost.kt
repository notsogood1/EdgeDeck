package com.edgedeck.app.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.edgedeck.app.feature.chat.ChatScreen
import com.edgedeck.app.feature.home.HomeScreen
import com.edgedeck.app.feature.library.LibraryScreen
import com.edgedeck.app.feature.live.LiveScreen
import com.edgedeck.app.feature.live.NEW_LIVE_CONVERSATION
import com.edgedeck.app.feature.performance.PerformanceScreen
import com.edgedeck.app.feature.settings.SettingsScreen
import com.edgedeck.app.ui.theme.Carbon
import com.edgedeck.app.ui.theme.carbonFiber

object Routes {
    const val HOME = "home"
    const val LIBRARY = "library"
    const val CHAT = "chat"
    const val CHAT_ARG = "conversationId"
    const val CHAT_WITH_ID = "chat/{$CHAT_ARG}"
    const val PERFORMANCE = "performance"
    const val SETTINGS = "settings"

    fun chat(conversationId: String) = "chat/$conversationId"

    /** Full-screen Live mode (no bottom bar). [NEW_LIVE_CONVERSATION] creates a live conversation. */
    const val LIVE = "live"
    const val LIVE_WITH_ID = "live/{$CHAT_ARG}"
    const val LIVE_NEW_ID = NEW_LIVE_CONVERSATION

    fun live(conversationId: String) = "live/$conversationId"
}

private enum class Tab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val icon: ImageVector,
) {
    HOME(Routes.HOME, "Home", Icons.Filled.Home, Icons.Outlined.Home),
    LIBRARY(Routes.LIBRARY, "Library", Icons.Filled.Layers, Icons.Outlined.Layers),
    CHAT(Routes.CHAT, "Chat", Icons.Filled.ChatBubble, Icons.Outlined.ChatBubbleOutline),
    PERFORMANCE(Routes.PERFORMANCE, "Performance", Icons.Filled.Speed, Icons.Outlined.Speed),
    SETTINGS(Routes.SETTINGS, "Settings", Icons.Filled.Settings, Icons.Outlined.Settings),
}

/** Which tab a destination route belongs to (`chat/{conversationId}` -> Chat). */
internal fun tabRouteFor(route: String?): String? = when {
    route == null -> null
    route == Routes.CHAT || route.startsWith("${Routes.CHAT}/") -> Routes.CHAT
    route.startsWith("${Routes.LIVE}/") -> Routes.CHAT
    else -> route
}

@Composable
fun EdgeDeckNavHost(navController: NavHostController = rememberNavController()) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentTab = tabRouteFor(backStackEntry?.destination?.route)
    val fullScreen = backStackEntry?.destination?.route?.startsWith("${Routes.LIVE}/") == true

    Scaffold(
        modifier = Modifier.fillMaxSize().carbonFiber(),
        containerColor = Color.Transparent,
        contentColor = Carbon.White,
        // Screens draw their own top bar (status-bar insets); the bottom bar takes the nav-bar insets.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (!fullScreen) NavigationBar(containerColor = Carbon.NearBlack, contentColor = Carbon.White) {
                Tab.entries.forEach { tab ->
                    val selected = currentTab == tab.route
                    NavigationBarItem(
                        selected = selected,
                        onClick = { if (!selected) navController.navigateToTab(tab.route) },
                        icon = { Icon(if (selected) tab.selectedIcon else tab.icon, contentDescription = null) },
                        label = { Text(tab.label, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Carbon.White,
                            selectedTextColor = Carbon.White,
                            indicatorColor = Carbon.Steel,
                            unselectedIconColor = Carbon.Gray,
                            unselectedTextColor = Carbon.Gray,
                        ),
                    )
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Routes.HOME,
            // Consume the bar padding so a child's imePadding() does not count it twice.
            modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding),
        ) {
            composable(Routes.HOME) {
                HomeScreen(
                    onOpenLibrary = { navController.navigateToTab(Routes.LIBRARY) },
                    onOpenChat = { navController.navigateToTab(Routes.CHAT) },
                )
            }
            composable(Routes.LIBRARY) {
                LibraryScreen(onOpenChat = { id -> navController.navigate(Routes.chat(id)) })
            }
            composable(Routes.CHAT) {
                ChatScreen(
                    conversationId = null,
                    onConversationChange = { id -> navController.replaceChat(id) },
                    onOpenLive = { id -> navController.navigate(Routes.live(id ?: Routes.LIVE_NEW_ID)) },
                )
            }
            composable(
                route = Routes.CHAT_WITH_ID,
                arguments = listOf(navArgument(Routes.CHAT_ARG) { type = NavType.StringType }),
            ) { entry ->
                ChatScreen(
                    conversationId = entry.arguments?.getString(Routes.CHAT_ARG),
                    onConversationChange = { id -> navController.replaceChat(id) },
                    onOpenLive = { id -> navController.navigate(Routes.live(id ?: Routes.LIVE_NEW_ID)) },
                )
            }
            composable(
                route = Routes.LIVE_WITH_ID,
                arguments = listOf(navArgument(Routes.CHAT_ARG) { type = NavType.StringType }),
            ) { entry ->
                val startId = entry.arguments?.getString(Routes.CHAT_ARG) ?: Routes.LIVE_NEW_ID
                LiveScreen(
                    conversationId = startId,
                    onEnd = { id ->
                        navController.popBackStack()
                        // A conversation created by Live: show it in Chat instead of the one we came from.
                        if (id != null && id != startId) navController.replaceChat(id)
                    },
                )
            }
            composable(Routes.PERFORMANCE) { PerformanceScreen() }
            composable(Routes.SETTINGS) { SettingsScreen() }
        }
    }
}

private fun NavHostController.navigateToTab(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/** Replaces the current chat destination with `chat/{id}` (no extra back-stack entry). */
private fun NavHostController.replaceChat(conversationId: String) {
    val entry = currentBackStackEntry ?: return
    if (tabRouteFor(entry.destination.route) != Routes.CHAT) return
    if (entry.arguments?.getString(Routes.CHAT_ARG) == conversationId) return
    val currentId = entry.destination.id
    navigate(Routes.chat(conversationId)) {
        popUpTo(currentId) { inclusive = true }
        launchSingleTop = true
    }
}
