package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavController
import com.example.model.Screen
import com.example.ui.components.BackupItemCard
import com.example.ui.components.QuickActionCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StorageOverviewDonut
import com.example.ui.theme.BackgroundDark
import com.example.ui.theme.OutlineColor
import com.example.ui.theme.PrimaryPurple
import com.example.ui.theme.SecondaryBlue
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.viewmodel.BackupViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    navController: NavController,
    viewModel: BackupViewModel,
    bottomBar: @Composable () -> Unit
) {
    val restoreBackups by viewModel.restoreBackups.collectAsState()
    val deviceStorage by viewModel.deviceStorage.collectAsState()
    val cloudSyncStats by viewModel.cloudSyncStats.collectAsState()
    val cloudAccounts by viewModel.cloudAccounts.collectAsState()
    val recentBackups = restoreBackups.take(3)

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshDeviceStorage()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Storage Backup",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                    )
                },
                actions = {
                    IconButton(
                        onClick = { navController.navigate(Screen.Search.route) },
                        modifier = Modifier.testTag("home_search_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = "Search Files",
                            tint = TextPrimary
                        )
                    }
                    IconButton(
                        onClick = { navController.navigate(Screen.Settings.route) },
                        modifier = Modifier.testTag("home_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Settings,
                            contentDescription = "Settings",
                            tint = TextPrimary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BackgroundDark)
            )
        },
        bottomBar = bottomBar,
        containerColor = BackgroundDark
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // 1. Storage overview donut chart (clicking leads to StorageAnalyzer)
                item(key = "storage_overview") {
                    Box(modifier = Modifier.clickable { navController.navigate(Screen.StorageAnalyzer.route) }) {
                        StorageOverviewDonut(
                            percentage = (deviceStorage.usedPercentage / 100f).coerceIn(0f, 1f),
                            usedGB = "${deviceStorage.usedGB} GB",
                            totalGB = "${deviceStorage.totalGB} GB",
                            freeGB = "${deviceStorage.freeGB} GB"
                        )
                    }
                }

                // 2. Cloud Backup Space real metrics card
                item(key = "backup_storage_summary") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { navController.navigate(Screen.CloudAccounts.route) }
                            .testTag("backup_storage_card"),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                        border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.Brush.linearGradient(listOf(OutlineColor, Color.Transparent)))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFF2C2250)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.CloudDone,
                                        contentDescription = null,
                                        tint = PrimaryPurple,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = "Cloud Backup Space",
                                        style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                                    )
                                    val headlineText = when {
                                        cloudSyncStats.verifiedUploadCount > 0 ->
                                            "${formatCloudBytes(cloudSyncStats.totalUploadedBytes)} synced (${cloudSyncStats.verifiedUploadCount} verified)"
                                        cloudSyncStats.activeQueuedCount > 0 ->
                                            "${cloudSyncStats.activeQueuedCount} upload(s) queued"
                                        cloudAccounts.isNotEmpty() ->
                                            "${cloudAccounts.size} cloud account(s) ready"
                                        else -> "No cloud backups synced yet"
                                    }
                                    Text(
                                        text = headlineText,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = FontWeight.Bold,
                                            color = TextPrimary
                                        )
                                    )
                                    val syncSubtitle = cloudSyncStats.lastSyncTimestamp?.let { ts ->
                                        val fmt = java.text.SimpleDateFormat("MMM dd, HH:mm", java.util.Locale.getDefault())
                                        "Last sync: ${fmt.format(java.util.Date(ts))}"
                                    } ?: if (cloudAccounts.isEmpty()) "Add a cloud account to sync" else "Last sync: Not synced yet"
                                    Text(
                                        text = syncSubtitle,
                                        style = MaterialTheme.typography.labelSmall.copy(color = TextSecondary)
                                    )
                                }
                            }
                            Text(
                                text = "Manage",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    color = PrimaryPurple,
                                    fontWeight = FontWeight.SemiBold
                                )
                            )
                        }
                    }
                }

                // 3. Quick Actions Header & Grid (Backup, Restore, Files, Cleaner)
                item(key = "quick_actions_header") {
                    SectionHeader(title = "Quick Actions")
                }

                item(key = "quick_actions_grid") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        QuickActionCard(
                            title = "Backup",
                            icon = Icons.Filled.CloudUpload,
                            iconColor = PrimaryPurple,
                            containerColor = Color(0xFF2A2052),
                            onClick = { navController.navigate(Screen.BackupType.route) },
                            modifier = Modifier.weight(1f)
                        )
                        QuickActionCard(
                            title = "Restore",
                            icon = Icons.Filled.CloudDownload,
                            iconColor = SecondaryBlue,
                            containerColor = Color(0xFF1E2856),
                            onClick = { navController.navigate(Screen.Restore.route) },
                            modifier = Modifier.weight(1f)
                        )
                        QuickActionCard(
                            title = "Files",
                            icon = Icons.Filled.Folder,
                            iconColor = Color(0xFF00CEC9),
                            containerColor = Color(0xFF163740),
                            onClick = { navController.navigate(Screen.FileManager.route) },
                            modifier = Modifier.weight(1f)
                        )
                        QuickActionCard(
                            title = "Cleaner",
                            icon = Icons.Filled.CleaningServices,
                            iconColor = Color(0xFFE17055),
                            containerColor = Color(0xFF382329),
                            onClick = { navController.navigate(Screen.StorageCleaner.route) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // 4. Recent Backups Section Header
                item(key = "recent_backups_header") {
                    SectionHeader(
                        title = "Recent Backups",
                        actionText = "View All",
                        onActionClick = { navController.navigate(Screen.BackupHistory.route) }
                    )
                }

                // 5. Recent Backups List
                if (recentBackups.isEmpty()) {
                    item(key = "no_recent_backups") {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = SurfaceDark)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.CloudUpload,
                                    contentDescription = null,
                                    tint = PrimaryPurple.copy(alpha = 0.6f),
                                    modifier = Modifier.size(36.dp)
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "No backups yet",
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = TextPrimary
                                    )
                                )
                                Text(
                                    text = "Create your first backup to see it here",
                                    style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                                )
                            }
                        }
                    }
                } else {
                    items(recentBackups, key = { it.id }) { backup ->
                        BackupItemCard(
                            item = backup,
                            onClick = { navController.navigate(Screen.Restore.route) }
                        )
                    }
                }

                item(key = "bottom_spacer") {
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}

private fun formatCloudBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val df = java.text.DecimalFormat("#.#")
    return when {
        bytes >= 1024L * 1024L * 1024L -> "${df.format(bytes.toDouble() / (1024L * 1024L * 1024L))} GB"
        bytes >= 1024L * 1024L -> "${df.format(bytes.toDouble() / (1024L * 1024L))} MB"
        bytes >= 1024L -> "${df.format(bytes.toDouble() / 1024L)} KB"
        else -> "$bytes B"
    }
}
