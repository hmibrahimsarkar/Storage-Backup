package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.rememberNavController
import com.example.ui.navigation.AppNavGraph
import com.example.ui.theme.BackgroundDark
import com.example.ui.theme.MyApplicationTheme
import com.example.viewmodel.BackupViewModel

class MainActivity : ComponentActivity() {

  companion object {
    const val EXTRA_NAV_ROUTE = "extra_nav_route"
  }

  private var pendingDeepLinkRoute by mutableStateOf<String?>(null)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    pendingDeepLinkRoute = intent?.getStringExtra(EXTRA_NAV_ROUTE)
    setContent {
      MyApplicationTheme {
        Surface(
          modifier = Modifier.fillMaxSize(),
          color = BackgroundDark
        ) {
          val navController = rememberNavController()
          val viewModel: BackupViewModel = viewModel()
          val routeToNavigate = pendingDeepLinkRoute
          LaunchedEffect(routeToNavigate) {
            if (!routeToNavigate.isNullOrBlank()) {
              navController.navigate(routeToNavigate) {
                launchSingleTop = true
              }
              pendingDeepLinkRoute = null
            }
          }
          AppNavGraph(
            navController = navController,
            viewModel = viewModel
          )
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    intent.getStringExtra(EXTRA_NAV_ROUTE)?.takeIf { it.isNotBlank() }?.let { route ->
      pendingDeepLinkRoute = route
    }
  }
}

