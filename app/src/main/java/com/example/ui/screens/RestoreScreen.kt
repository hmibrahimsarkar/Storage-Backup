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
import androidx.compose.ui.unit.dp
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

    val tabs = listOf("All Backups", "Local", "Cloud")

    val filteredBackups = when (selectedTabIndex) {
        1 -> allBackups.filter { !it.isCloud }
        2 -> allBackups.filter { it.isCloud }
        else -> allBackups
    }

    var selectedBackupForDetails by remember { mutableStateOf<BackupItem?>(null) }
    var restoreTargetBackup by remember { mutableStateOf<BackupItem?>(null) }
    var restorePasswordInput by remember { mutableStateOf("backup123") }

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
                                if (backup.isEncrypted) {
                                    restoreTargetBackup = backup
                                } else {
                                    Toast.makeText(context, "Restoring '${backup.name}'...", Toast.LENGTH_SHORT).show()
                                    viewModel.restoreBackup(backup.id, "") { success, msg ->
                                        (context as? android.app.Activity)?.runOnUiThread {
                                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                        }
                                    }
                                }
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
                        Text("Encryption: AES-256 Enabled", color = TextSecondary)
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

        // Password Prompt Dialog for Encrypted Restore
        if (restoreTargetBackup != null) {
            val target = restoreTargetBackup!!
            AlertDialog(
                onDismissRequest = { restoreTargetBackup = null },
                title = {
                    Text(
                        text = "Enter Decryption Password",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "This backup '${target.name}' is encrypted with AES-256 GCM. Enter the master password used to encrypt it:",
                            style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                        )
                        OutlinedTextField(
                            value = restorePasswordInput,
                            onValueChange = { restorePasswordInput = it },
                            label = { Text("Master Password") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = PrimaryPurple,
                                unfocusedBorderColor = OutlineColor,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val pwd = restorePasswordInput
                            val bId = target.id
                            restoreTargetBackup = null
                            Toast.makeText(context, "Decrypting and restoring files...", Toast.LENGTH_SHORT).show()
                            viewModel.restoreBackup(bId, pwd) { success, msg ->
                                (context as? android.app.Activity)?.runOnUiThread {
                                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = PrimaryPurple)
                    ) {
                        Text("Restore Now", color = Color.White)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { restoreTargetBackup = null }) {
                        Text("Cancel", color = TextSecondary)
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
    onDelete: () -> Unit,
    onDetails: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .testTag("restore_card_${item.id}"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
        border = CardDefaults.outlinedCardBorder().copy(brush = Brush.linearGradient(listOf(OutlineColor, Color.Transparent)))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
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
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary
                    )
                )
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
    }
}
