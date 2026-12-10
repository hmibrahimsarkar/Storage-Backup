package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.foundation.clickable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.example.model.BackupItem
import com.example.ui.components.GradientButton
import com.example.ui.theme.BackgroundDark
import com.example.ui.theme.ErrorRed
import com.example.ui.theme.OutlineColor
import com.example.ui.theme.PrimaryPurple
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.TextTertiary
import com.example.viewmodel.BackupViewModel

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BackupHistoryScreen(
    navController: NavController,
    viewModel: BackupViewModel
) {
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }
    val historyList by viewModel.historyBackups.collectAsState()
    var selectedHistoryItem by remember { mutableStateOf<BackupItem?>(null) }
    var failedChipDialog by remember { mutableStateOf<Pair<BackupItem, com.example.model.DestinationChipStatus>?>(null) }

    val tabs = listOf("All", "Completed", "Failed")

    val filteredList = when (selectedTab) {
        1 -> historyList.filter { it.isCompleted }
        2 -> historyList.filter { !it.isCompleted || it.destinationStatuses.any { c -> c.state == com.example.model.DestinationSyncState.FAILED } }
        else -> historyList
    }

    val groupedByDate = filteredList.groupBy { it.dateGroup }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Backup History",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = { navController.popBackStack() },
                        modifier = Modifier.testTag("history_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = TextPrimary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BackgroundDark)
            )
        },
        bottomBar = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(BackgroundDark)
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                GradientButton(
                    text = "View All History",
                    onClick = {
                        Toast.makeText(context, "Full history archive loaded", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 680.dp),
                    testTag = "view_all_history_button"
                )
            }
        },
        containerColor = BackgroundDark
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
                    .padding(horizontal = 16.dp)
            ) {
                // 1. TabRow: All, Completed, Failed
                PrimaryTabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = BackgroundDark,
                    contentColor = PrimaryPurple,
                    indicator = {
                        TabRowDefaults.PrimaryIndicator(
                            modifier = Modifier.tabIndicatorOffset(selectedTab),
                            color = PrimaryPurple,
                            width = 60.dp
                        )
                    },
                    divider = {}
                ) {
                    tabs.forEachIndexed { index, title ->
                        Tab(
                            selected = selectedTab == index,
                            onClick = { selectedTab = index },
                            text = {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontWeight = if (selectedTab == index) FontWeight.Bold else FontWeight.Normal,
                                        color = if (selectedTab == index) PrimaryPurple else TextSecondary
                                    )
                                )
                            },
                            modifier = Modifier.testTag("history_tab_$index")
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // 2. LazyColumn grouped by date with stickyHeader
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    groupedByDate.forEach { (dateHeader, itemsInDate) ->
                        stickyHeader(key = "header_$dateHeader") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(BackgroundDark)
                                    .padding(vertical = 8.dp)
                            ) {
                                Text(
                                    text = dateHeader,
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = FontWeight.Bold,
                                        color = PrimaryPurple,
                                        letterSpacing = 1.sp
                                    )
                                )
                            }
                        }

                        items(itemsInDate, key = { it.id }) { item ->
                            HistoryItemCard(
                                item = item,
                                onClick = {
                                    selectedHistoryItem = item
                                },
                                onFailedChipClick = { chip ->
                                    failedChipDialog = item to chip
                                }
                            )
                        }
                    }

                    if (filteredList.isEmpty()) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 48.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "No history logs in this filter",
                                    style = MaterialTheme.typography.bodyMedium.copy(color = TextSecondary)
                                )
                            }
                        }
                    }

                    item {
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
            }
        }

        selectedHistoryItem?.let { item ->
            val hasFailedOrCancelled = item.destinationStatuses.any {
                it.state == com.example.model.DestinationSyncState.FAILED ||
                    it.state == com.example.model.DestinationSyncState.CANCELLED
            }
            AlertDialog(
                onDismissRequest = { selectedHistoryItem = null },
                title = {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val statusLabel = when {
                            item.isFullySynced -> "Fully synced"
                            item.hasActiveUpload -> "Cloud Upload in Progress"
                            item.isCompleted -> "Completed Locally"
                            else -> "Failed"
                        }
                        val statusColor = when {
                            item.isFullySynced || item.isCompleted -> SuccessGreen
                            item.hasActiveUpload -> PrimaryPurple
                            else -> ErrorRed
                        }
                        Text("Status: $statusLabel", color = statusColor, fontWeight = FontWeight.Bold)
                        Text("Date & Time: ${item.dateTime}", color = TextSecondary)
                        Text("Files Backed Up: ${item.fileCount}", color = TextSecondary)
                        Text("Total Size: ${item.size}", color = TextSecondary)
                        if (item.destinationStatuses.isNotEmpty()) {
                            com.example.ui.components.DestinationStatusChipsRow(
                                chips = item.destinationStatuses,
                                onFailedChipClick = { chip ->
                                    selectedHistoryItem = null
                                    failedChipDialog = item to chip
                                }
                            )
                        }
                        if (!item.isCompleted && !item.errorMessage.isNullOrBlank()) {
                            Text("Failure Reason: ${item.errorMessage}", color = ErrorRed)
                        }
                        if (item.destinationUri.isNotBlank()) {
                            Text("Location: ${item.destinationUri}", color = TextTertiary, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                },
                confirmButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (item.hasActiveUpload) {
                            TextButton(onClick = {
                                viewModel.cancelBackupUpload(item.id)
                                selectedHistoryItem = null
                                Toast.makeText(context, "Cancelled cloud upload", Toast.LENGTH_SHORT).show()
                            }) {
                                Text("Cancel upload", color = ErrorRed, fontWeight = FontWeight.Bold)
                            }
                        } else if (hasFailedOrCancelled) {
                            TextButton(onClick = {
                                viewModel.retryBackupUploads(item.id)
                                selectedHistoryItem = null
                                Toast.makeText(context, "Retrying cloud upload...", Toast.LENGTH_SHORT).show()
                            }) {
                                Text("Retry", color = PrimaryPurple, fontWeight = FontWeight.Bold)
                            }
                        } else if (item.isCompleted && !item.isFullySynced) {
                            TextButton(onClick = {
                                viewModel.uploadBackupNow(item.id) { _, msg ->
                                    (context as? android.app.Activity)?.runOnUiThread {
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                }
                                selectedHistoryItem = null
                            }) {
                                Text("Upload now", color = PrimaryPurple, fontWeight = FontWeight.Bold)
                            }
                        }
                        TextButton(onClick = { selectedHistoryItem = null }) {
                            Text("Close", color = TextSecondary, fontWeight = FontWeight.Bold)
                        }
                    }
                },
                containerColor = SurfaceDark
            )
        }

        failedChipDialog?.let { (item, chip) ->
            AlertDialog(
                onDismissRequest = { failedChipDialog = null },
                title = {
                    Text(
                        text = "${chip.label} Upload Failed",
                        color = ErrorRed,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Backup: ${item.name}",
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = chip.errorMessage?.ifBlank { "Upload failed." } ?: "Upload failed.",
                            color = TextSecondary
                        )
                        if (chip.retryCount > 0) {
                            Text(
                                text = "Retry attempts: ${chip.retryCount}",
                                color = TextTertiary,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            viewModel.retryBackupUploads(item.id)
                            failedChipDialog = null
                            Toast.makeText(context, "Retry queued for ${item.name}", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.testTag("history_retry_upload_button")
                    ) {
                        Text("Retry", color = PrimaryPurple, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { failedChipDialog = null }) {
                        Text("Close", color = TextSecondary)
                    }
                },
                containerColor = SurfaceDark
            )
        }
    }
}

@Composable
fun HistoryItemCard(
    item: BackupItem,
    onClick: () -> Unit,
    onFailedChipClick: (com.example.model.DestinationChipStatus) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag("history_card_${item.id}"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
        border = CardDefaults.outlinedCardBorder().copy(brush = Brush.linearGradient(listOf(OutlineColor, Color.Transparent)))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (item.isCompleted) Color(0xFF1E362A) else Color(0xFF381F26)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (item.isCompleted) Icons.Filled.CloudDone else Icons.Filled.CloudOff,
                        contentDescription = null,
                        tint = if (item.isCompleted) SuccessGreen else ErrorRed,
                        modifier = Modifier.size(22.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary
                        )
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = item.dateTime,
                            style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                        )
                        Text(
                            text = " • ",
                            style = MaterialTheme.typography.bodySmall.copy(color = TextTertiary)
                        )
                        Text(
                            text = "${item.fileCount} files",
                            style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                        )
                        Text(
                            text = " • ",
                            style = MaterialTheme.typography.bodySmall.copy(color = TextTertiary)
                        )
                        Text(
                            text = item.size,
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = PrimaryPurple,
                                fontWeight = FontWeight.SemiBold
                            )
                        )
                    }
                }

                if (item.isFullySynced) {
                    com.example.ui.components.FullySyncedBadge()
                } else {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (item.isCompleted) Color(0xFF163C2E) else Color(0xFF401E27))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = if (item.isCompleted) "Local" else "Failed",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                color = if (item.isCompleted) SuccessGreen else ErrorRed
                            )
                        )
                    }
                }
            }

            if (item.destinationStatuses.isNotEmpty()) {
                com.example.ui.components.DestinationStatusChipsRow(
                    chips = item.destinationStatuses,
                    onFailedChipClick = onFailedChipClick
                )
            }
        }
    }
}
