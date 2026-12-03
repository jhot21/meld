package me.jhot.meld.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination

enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    MODES("modeList", "Modes", Icons.Default.Tune),
    SETTINGS("globalSettings", "Settings", Icons.Default.Settings),
}

/** Switches tabs without stacking them, so system back from Settings returns to Modes. */
fun NavController.navigateToTab(tab: Tab) {
    navigate(tab.route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/** Each tab screen puts this in its own Scaffold, so the mode editor has no bar. */
@Composable
fun MeldBottomBar(navController: NavController, selected: Tab) {
    NavigationBar {
        Tab.entries.forEach { tab ->
            NavigationBarItem(
                selected = tab == selected,
                onClick = { if (tab != selected) navController.navigateToTab(tab) },
                icon = { Icon(tab.icon, contentDescription = null) },
                label = { Text(tab.label) },
            )
        }
    }
}
