package com.example.ui.navigation

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import com.example.model.Screen
import com.example.ui.screens.BackupHistoryScreen
import com.example.ui.screens.BackupProgressScreen
import com.example.ui.screens.BackupTypeScreen
import com.example.ui.screens.CloudAccountsScreen
import com.example.ui.screens.FileManagerScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.RestoreScreen
import com.example.ui.screens.SearchScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.StorageAnalyzerScreen
import com.example.ui.screens.StorageCleanerScreen
import com.example.ui.theme.PrimaryPurple
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.TextSecondary
import com.example.viewmodel.BackupViewModel

data class BottomNavItem(
    val route: String,
    val label: String,
    val icon: ImageVector
)

@Composable
fun AppBottomNavigationBar(
    navController: NavHostController,
    currentRoute: String?
) {
    val items = listOf(
        BottomNavItem(Screen.Home.route, "Home", Icons.Filled.Home),
        BottomNavItem(Screen.Restore.route, "Backups", Icons.Filled.CloudDone),
        BottomNavItem(Screen.FileManager.route, "Files", Icons.Filled.Folder),
        BottomNavItem(Screen.Settings.route, "Settings", Icons.Filled.Settings)
    )

    NavigationBar(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("app_bottom_nav_bar"),
        containerColor = SurfaceDark,
        contentColor = PrimaryPurple
    ) {
        items.forEach { item ->
            val isSelected = currentRoute == item.route
            NavigationBarItem(
                selected = isSelected,
                onClick = {
                    if (currentRoute != item.route) {
                        navController.navigate(item.route) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                },
                icon = {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = item.label
                    )
                },
                label = {
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                        )
                    )
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = Color.White,
                    selectedTextColor = PrimaryPurple,
                    indicatorColor = PrimaryPurple,
                    unselectedIconColor = TextSecondary,
                    unselectedTextColor = TextSecondary
                ),
                modifier = Modifier.testTag("bottom_nav_${item.label.lowercase()}")
            )
        }
    }
}

@Composable
fun AppNavGraph(
    navController: NavHostController,
    viewModel: BackupViewModel
) {
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    val bottomBar: @Composable () -> Unit = {
        AppBottomNavigationBar(
            navController = navController,
            currentRoute = currentRoute
        )
    }

    NavHost(
        navController = navController,
        startDestination = Screen.Home.route
    ) {
        composable(Screen.Home.route) {
            HomeScreen(
                navController = navController,
                viewModel = viewModel,
                bottomBar = bottomBar
            )
        }

        composable(Screen.BackupType.route) {
            BackupTypeScreen(
                navController = navController,
                viewModel = viewModel
            )
        }

        composable(Screen.BackupProgress.route) {
            BackupProgressScreen(
                navController = navController,
                viewModel = viewModel
            )
        }

        composable(Screen.Restore.route) {
            RestoreScreen(
                navController = navController,
                viewModel = viewModel,
                bottomBar = bottomBar
            )
        }

        composable(Screen.FileManager.route) {
            FileManagerScreen(
                navController = navController,
                viewModel = viewModel,
                bottomBar = bottomBar
            )
        }

        composable(Screen.Search.route) {
            SearchScreen(
                navController = navController,
                viewModel = viewModel
            )
        }

        composable(Screen.BackupHistory.route) {
            BackupHistoryScreen(
                navController = navController,
                viewModel = viewModel
            )
        }

        composable(Screen.StorageAnalyzer.route) {
            StorageAnalyzerScreen(
                navController = navController,
                viewModel = viewModel
            )
        }

        composable(Screen.StorageCleaner.route) {
            StorageCleanerScreen(
                navController = navController,
                viewModel = viewModel
            )
        }

        composable(Screen.Settings.route) {
            SettingsScreen(
                navController = navController,
                viewModel = viewModel,
                bottomBar = bottomBar,
                showBackArrow = false
            )
        }

        composable(Screen.CloudAccounts.route) {
            CloudAccountsScreen(
                navController = navController,
                viewModel = viewModel
            )
        }
    }
}
