package com.example.ui.screens

import android.widget.Toast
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
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Storage
import android.content.Intent
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.example.model.BackupItem
import com.example.model.Screen
import com.example.ui.theme.BackgroundDark
import com.example.ui.theme.ErrorRed
import com.example.ui.theme.OutlineColor
import com.example.ui.theme.PrimaryPurple
import com.example.ui.theme.SecondaryBlue
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.TextTertiary
import com.example.viewmodel.BackupViewModel

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.documentfile.provider.DocumentFile
import com.example.model.ConflictResolution

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RestoreScreen(
    navController: NavController,
    viewModel: BackupViewModel,
    bottomBar: @Composable () -> Unit
) {
    val context = LocalContext.current
    var selectedTabIndex by remember { mutableIntStateOf(0) }
    val allBackups by viewModel.restoreBackups.collectAsState()
    val cloudAccounts by viewModel.cloudAccounts.collectAsState()

    val tabs = listOf("All Backups", "Local", "Cloud")

    val filteredBackups = when (selectedTabIndex) {
        1 -> allBackups.filter { !it.isCloud }
        2 -> allBackups.filter { it.isCloud }
        else -> allBackups
    }

    val restoreProgress by viewModel.restoreProgressInfo.collectAsState()
    var restoreResultDialog by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    var selectedBackupForDetails by remember { mutableStateOf<BackupItem?>(null) }
    var restoreFailedChipDialog by remember { mutableStateOf<Pair<BackupItem, com.example.model.DestinationChipStatus>?>(null) }
    var restoreTargetBackup by remember { mutableStateOf<BackupItem?>(null) }
    var restorePasswordInput by remember { mutableStateOf("") }
    var showRestorePassword by remember { mutableStateOf(false) }
    var selectedConflictResolution by remember { mutableStateOf(ConflictResolution.KEEP_BOTH) }
    var chosenRestoreTreeUri by remember { mutableStateOf<String?>(null) }
    var chosenRestoreDirName by remember { mutableStateOf("Downloads/StorageBackupRestored") }

    val restoreFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            try {
                context.contentResolver.takePersistableUriPermission(uri, flags)
            } catch (_: Exception) {}
            val doc = DocumentFile.fromTreeUri(context, uri)
            val name = doc?.name ?: uri.lastPathSegment ?: "Chosen Folder"
            chosenRestoreDirName = name
            chosenRestoreTreeUri = uri.toString()
            Toast.makeText(context, "Restore folder: $name", Toast.LENGTH_SHORT).show()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Restore",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                    )
                },
                actions = {
                    IconButton(
                        onClick = { navController.navigate(Screen.Search.route) },
                        modifier = Modifier.testTag("restore_search_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = "Search Backups",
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
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
                    .padding(horizontal = 16.dp)
            ) {
                // 1. TabRow with 3 tabs: All Backups, Local, Cloud
                PrimaryTabRow(
                    selectedTabIndex = selectedTabIndex,
                    containerColor = BackgroundDark,
                    contentColor = PrimaryPurple,
                    indicator = {
                        TabRowDefaults.PrimaryIndicator(
                            modifier = Modifier.tabIndicatorOffset(selectedTabIndex),
                            color = PrimaryPurple,
                            width = 60.dp
                        )
                    },
                    divider = {}
                ) {
                    tabs.forEachIndexed { index, title ->
                        Tab(
                            selected = selectedTabIndex == index,
                            onClick = { selectedTabIndex = index },
                            text = {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontWeight = if (selectedTabIndex == index) FontWeight.Bold else FontWeight.Normal,
                                        color = if (selectedTabIndex == index) PrimaryPurple else TextSecondary
                                    )
                                )
                            },
                            modifier = Modifier.testTag("restore_tab_$index")
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                if (selectedTabIndex == 2) {
                    val defaultCloud = cloudAccounts.firstOrNull { it.isDefault } ?: cloudAccounts.firstOrNull()
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { navController.navigate(Screen.CloudAccounts.route) }
                            .testTag("restore_cloud_accounts_card"),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                        border = CardDefaults.outlinedCardBorder().copy(
                            brush = Brush.linearGradient(listOf(PrimaryPurple.copy(alpha = 0.6f), Color.Transparent))
                        )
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
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFF27214E)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.CloudUpload,
                                        contentDescription = null,
                                        tint = PrimaryPurple,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = "Cloud Accounts",
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = FontWeight.Bold,
                                            color = TextPrimary
                                        )
                                    )
                                    Text(
                                        text = if (defaultCloud != null) {
                                            "${cloudAccounts.size} linked • Default: ${defaultCloud.nickname}"
                                        } else {
                                            "Connect a cloud storage account"
                                        },
                                        style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                                    )
                                }
                            }
                            TextButton(
                                onClick = { navController.navigate(Screen.CloudAccounts.route) },
                                modifier = Modifier.testTag("restore_manage_cloud_accounts_button")
                            ) {
                                Text("Manage", color = PrimaryPurple, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                // 2. LazyColumn of backup cards
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(filteredBackups, key = { it.id }) { backup ->
                        RestoreBackupCard(
                            item = backup,
                            onRestore = {
                                restoreTargetBackup = backup
                            },
                            onUploadNow = {
                                viewModel.uploadBackupNow(backup.id) { _, msg ->
                                    (context as? android.app.Activity)?.runOnUiThread {
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            onRetryUpload = {
                                viewModel.retryBackupUploads(backup.id)
                                Toast.makeText(context, "Retrying upload for '${backup.name}'", Toast.LENGTH_SHORT).show()
                            },
                            onCancelUpload = {
                                viewModel.cancelBackupUpload(backup.id)
                                Toast.makeText(context, "Cancelled upload for '${backup.name}'", Toast.LENGTH_SHORT).show()
                            },
                            onFailedChipClick = { chip ->
                                restoreFailedChipDialog = backup to chip
                            },
                            onDelete = {
                                viewModel.deleteBackup(backup.id)
                                Toast.makeText(context, "Deleted '${backup.name}'", Toast.LENGTH_SHORT).show()
                            },
                            onDetails = {
                                selectedBackupForDetails = backup
                            }
                        )
                    }

                    if (filteredBackups.isEmpty()) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 40.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "No backups found in this category",
                                    style = MaterialTheme.typography.bodyMedium.copy(color = TextSecondary)
                                )
                            }
                        }
                    }

                    // 3. Footer text & "Search Backup" button
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "Can't find your backup?",
                                style = MaterialTheme.typography.bodyMedium.copy(color = TextSecondary)
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            TextButton(
                                onClick = { navController.navigate(Screen.Search.route) },
                                modifier = Modifier.testTag("footer_search_backup_button")
                            ) {
                                Text(
                                    text = "Search Backup",
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        fontWeight = FontWeight.Bold,
                                        color = PrimaryPurple
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        // Details Dialog
        if (selectedBackupForDetails != null) {
            val item = selectedBackupForDetails!!
            AlertDialog(
                onDismissRequest = { selectedBackupForDetails = null },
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
                        Text("Type: ${if (item.isCloud) "Cloud Storage" else "Local Storage"}", color = TextSecondary)
                        Text("Date Created: ${item.dateTime}", color = TextSecondary)
                        Text("Total Files: ${item.fileCount}", color = TextSecondary)
                        Text("Total Archive Size: ${item.size}", color = TextSecondary)
                        Text("Encryption: ${if (item.isEncrypted) "AES-256 GCM Enabled" else "Not Encrypted"}", color = TextSecondary)
                    }
                },
                confirmButton = {
                    TextButton(onClick = { selectedBackupForDetails = null }) {
                        Text("Close", color = PrimaryPurple, fontWeight = FontWeight.Bold)
                    }
                },
                containerColor = SurfaceDark
            )
        }

        // Restore Options Dialog (Destination, Conflict Policy, Password)
        if (restoreTargetBackup != null) {
            val target = restoreTargetBackup!!
            val canSubmit = !target.isEncrypted || restorePasswordInput.isNotBlank()

            AlertDialog(
                onDismissRequest = { restoreTargetBackup = null },
                title = {
                    Text(
                        text = "Restore '${target.name}'",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        // 1. Destination folder selection
                        Text("Restore Location:", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = chosenRestoreDirName,
                                style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary),
                                modifier = Modifier.weight(1f),
                                maxLines = 1
                            )
                            TextButton(onClick = { restoreFolderLauncher.launch(null) }) {
                                Text("Change", color = PrimaryPurple, fontWeight = FontWeight.Bold)
                            }
                        }

                        // 2. Conflict policy
                        Text("On Name Conflict:", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                ConflictResolution.KEEP_BOTH to "Keep Both",
                                ConflictResolution.REPLACE to "Replace",
                                ConflictResolution.SKIP to "Skip"
                            ).forEach { (policy, label) ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clickable { selectedConflictResolution = policy }
                                        .padding(vertical = 4.dp)
                                ) {
                                    RadioButton(
                                        selected = selectedConflictResolution == policy,
                                        onClick = { selectedConflictResolution = policy },
                                        colors = RadioButtonDefaults.colors(selectedColor = PrimaryPurple)
                                    )
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.bodySmall.copy(color = TextPrimary),
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }

                        // 3. Password input if encrypted
                        if (target.isEncrypted) {
                            Text(
                                text = "Master Password (AES-256 GCM):",
                                color = TextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            OutlinedTextField(
                                value = restorePasswordInput,
                                onValueChange = { restorePasswordInput = it },
                                label = { Text("Enter Master Password") },
                                singleLine = true,
                                visualTransformation = if (showRestorePassword) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { showRestorePassword = !showRestorePassword }) {
                                        Icon(
                                            imageVector = if (showRestorePassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                            contentDescription = if (showRestorePassword) "Hide password" else "Show password",
                                            tint = TextSecondary
                                        )
                                    }
                                },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = PrimaryPurple,
                                    unfocusedBorderColor = OutlineColor,
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary
                                ),
                                modifier = Modifier.fillMaxWidth().testTag("restore_password_input")
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val pwd = restorePasswordInput
                            val bId = target.id
                            val treeUri = chosenRestoreTreeUri
                            val conflict = selectedConflictResolution
                            restoreTargetBackup = null
                            restorePasswordInput = ""
                            showRestorePassword = false
                            viewModel.restoreBackup(
                                recordId = bId,
                                password = pwd,
                                customRestoreDir = null,
                                customRestoreTreeUri = treeUri,
                                conflictResolution = conflict
                            ) { success, msg ->
                                (context as? android.app.Activity)?.runOnUiThread {
                                    restoreResultDialog = success to msg
                                }
                            }
                        },
                        enabled = canSubmit,
                        colors = ButtonDefaults.buttonColors(containerColor = PrimaryPurple)
                    ) {
                        Text("Restore Now", color = Color.White)
                    }
                },
                dismissButton = {
                    TextButton(onClick = {
                        restoreTargetBackup = null
                        restorePasswordInput = ""
                        showRestorePassword = false
                    }) {
                        Text("Cancel", color = TextSecondary)
                    }
                },
                containerColor = SurfaceDark
            )
        }

        // Live Restore Progress Dialog
        if (restoreProgress.isRestoring) {
            val total = restoreProgress.totalFiles.coerceAtLeast(1)
            val fraction = (restoreProgress.completedFiles.toFloat() / total.toFloat()).coerceIn(0f, 1f)
            AlertDialog(
                onDismissRequest = {},
                title = {
                    Text(
                        text = "Restoring Backup...",
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "${restoreProgress.completedFiles} / $total files",
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier.fillMaxWidth().height(6.dp),
                            color = PrimaryPurple,
                            trackColor = Color(0xFF261F44)
                        )
                        Text(
                            text = restoreProgress.currentFileName,
                            color = TextSecondary,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1
                        )
                    }
                },
                confirmButton = {},
                containerColor = SurfaceDark
            )
        }

        // Restore Result Dialog (clear feedback on success or wrong password)
        if (restoreResultDialog != null) {
            val (success, message) = restoreResultDialog!!
            AlertDialog(
                onDismissRequest = { restoreResultDialog = null },
                title = {
                    Text(
                        text = if (success) "Restore Complete" else "Restore Failed",
                        color = if (success) TextPrimary else ErrorRed,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Text(
                        text = message,
                        color = TextSecondary
                    )
                },
                confirmButton = {
                    TextButton(onClick = { restoreResultDialog = null }) {
                        Text("OK", color = PrimaryPurple, fontWeight = FontWeight.Bold)
                    }
                },
                containerColor = SurfaceDark
            )
        }

        restoreFailedChipDialog?.let { (backup, chip) ->
            AlertDialog(
                onDismissRequest = { restoreFailedChipDialog = null },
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
                            text = "Backup: ${backup.name}",
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = chip.errorMessage?.ifBlank { "Cloud upload failed." } ?: "Cloud upload failed.",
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
                            viewModel.retryBackupUploads(backup.id)
                            restoreFailedChipDialog = null
                            Toast.makeText(context, "Retry queued for '${backup.name}'", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.testTag("restore_retry_upload_button")
                    ) {
                        Text("Retry", color = PrimaryPurple, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { restoreFailedChipDialog = null }) {
                        Text("Close", color = TextSecondary)
                    }
                },
                containerColor = SurfaceDark
            )
        }
    }
}

@Composable
fun RestoreBackupCard(
    item: BackupItem,
    onRestore: () -> Unit,
    onUploadNow: () -> Unit,
    onRetryUpload: () -> Unit,
    onCancelUpload: () -> Unit,
    onFailedChipClick: (com.example.model.DestinationChipStatus) -> Unit,
    onDelete: () -> Unit,
    onDetails: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val hasFailedOrCancelled = item.destinationStatuses.any {
        it.state == com.example.model.DestinationSyncState.FAILED ||
            it.state == com.example.model.DestinationSyncState.CANCELLED
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .testTag("restore_card_${item.id}"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
        border = CardDefaults.outlinedCardBorder().copy(brush = Brush.linearGradient(listOf(OutlineColor, Color.Transparent)))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (item.isCloud) Color(0xFF27214E) else Color(0xFF1B2A52)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (item.isCloud) Icons.Filled.CloudUpload else Icons.Filled.Storage,
                        contentDescription = null,
                        tint = if (item.isCloud) PrimaryPurple else SecondaryBlue,
                        modifier = Modifier.size(24.dp)
                    )
                }

                Spacer(modifier = Modifier.width(14.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = item.name,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = TextPrimary
                            ),
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (item.isFullySynced) {
                            com.example.ui.components.FullySyncedBadge()
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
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
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                }

                // Trailing 3-dot IconButton showing DropdownMenu
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.testTag("restore_menu_${item.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = "Options",
                            tint = TextSecondary
                        )
                    }

                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        modifier = Modifier.background(SurfaceDark)
                    ) {
                        DropdownMenuItem(
                            text = { Text("Restore", color = TextPrimary) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Restore,
                                    contentDescription = null,
                                    tint = PrimaryPurple
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onRestore()
                            }
                        )
                        if (item.hasActiveUpload) {
                            DropdownMenuItem(
                                text = { Text("Cancel upload", color = ErrorRed) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Filled.Delete,
                                        contentDescription = null,
                                        tint = ErrorRed
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onCancelUpload()
                                }
                            )
                        } else if (hasFailedOrCancelled) {
                            DropdownMenuItem(
                                text = { Text("Retry upload", color = PrimaryPurple) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Filled.CloudUpload,
                                        contentDescription = null,
                                        tint = PrimaryPurple
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onRetryUpload()
                                }
                            )
                        } else if (item.isCompleted && !item.isFullySynced) {
                            DropdownMenuItem(
                                text = { Text("Upload now", color = PrimaryPurple) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Filled.CloudUpload,
                                        contentDescription = null,
                                        tint = PrimaryPurple
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onUploadNow()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Details", color = TextPrimary) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Info,
                                    contentDescription = null,
                                    tint = SecondaryBlue
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onDetails()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Delete", color = ErrorRed) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Delete,
                                    contentDescription = null,
                                    tint = ErrorRed
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            }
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
