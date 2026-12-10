package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.example.model.Screen
import com.example.ui.components.GradientButton
import com.example.ui.theme.AccentCyan
import com.example.ui.theme.BackgroundDark
import com.example.ui.theme.CardGradient
import com.example.ui.theme.ErrorRed
import com.example.ui.theme.OutlineColor
import com.example.ui.theme.PrimaryGradient
import com.example.ui.theme.PrimaryPurple
import com.example.ui.theme.SecondaryBlue
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.TextTertiary
import com.example.viewmodel.BackupViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupProgressScreen(
    navController: NavController,
    viewModel: BackupViewModel
) {
    val progressInfo by viewModel.backupProgressInfo.collectAsState()
    val progress by viewModel.backupProgress.collectAsState()
    val isPaused by viewModel.isBackupPaused.collectAsState()
    val isComplete by viewModel.isBackupComplete.collectAsState()
    val currentFileName by viewModel.currentFileName.collectAsState()
    val currentSpeed by viewModel.currentSpeed.collectAsState()
    val timeRemaining by viewModel.timeRemaining.collectAsState()
    val userSettings by viewModel.userSettings.collectAsState()

    val totalFiles = progressInfo.totalFiles.coerceAtLeast(1)
    val currentFiles = progressInfo.completedFiles.coerceAtMost(totalFiles)
    val totalBytes = progressInfo.totalBytes
    val processedBytes = progressInfo.processedBytes

    val isError = progressInfo.isError
    val timeLeftText = if (isComplete) (if (isError) "Stopped" else "Finished") else timeRemaining
    val speedText = if (isPaused) "Paused" else if (isComplete) (if (isError) "Stopped" else "Complete") else currentSpeed
    val statusText = if (isPaused) "Paused" else if (isComplete) (if (isError) "Stopped" else "Finished") else "Backing up"

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (isComplete) {
                            if (isError) "Backup Stopped" else "Backup Complete"
                        } else "Backing Up...",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (isComplete) {
                                viewModel.resetBackupProgress()
                            }
                            navController.popBackStack()
                        },
                        modifier = Modifier.testTag("progress_back_button")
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
                    .widthIn(max = 640.dp)
                    .padding(horizontal = 20.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                Spacer(modifier = Modifier.height(10.dp))

                // 1. Large circular progress indicator
                Box(
                    modifier = Modifier.size(220.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(220.dp)) {
                        // Background track
                        drawCircle(
                            color = Color(0xFF241D44),
                            style = Stroke(width = 18.dp.toPx(), cap = StrokeCap.Round)
                        )
                        // Progress arc
                        drawArc(
                            brush = Brush.sweepGradient(
                                colors = listOf(PrimaryPurple, SecondaryBlue, AccentCyan, PrimaryPurple)
                            ),
                            startAngle = -90f,
                            sweepAngle = (progress / 100f) * 360f,
                            useCenter = false,
                            style = Stroke(width = 18.dp.toPx(), cap = StrokeCap.Round)
                        )
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = "${progress.toInt()}%",
                            style = MaterialTheme.typography.displaySmall.copy(
                                fontWeight = FontWeight.ExtraBold,
                                color = TextPrimary,
                                fontSize = 44.sp
                            )
                        )
                        Text(
                            text = if (isPaused) "PAUSED" else if (isComplete) (if (isError) "STOPPED" else "COMPLETED") else "PROCESSING",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = if (isPaused) Color(0xFFE17055) else if (isComplete) (if (isError) ErrorRed else SuccessGreen) else AccentCyan,
                                letterSpacing = 2.sp
                            )
                        )
                    }
                }

                // 2. Proportion details
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "$currentFiles / $totalFiles Files",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                    )
                    Text(
                        text = "${formatBytes(processedBytes)} / ${formatBytes(totalBytes)} transferred",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = TextSecondary
                        )
                    )
                }

                // 3. Row of 3 stat cards: Speed, Time Left, Status
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    StatBox(
                        title = "Speed",
                        value = speedText,
                        icon = Icons.Filled.Speed,
                        tint = PrimaryPurple,
                        modifier = Modifier.weight(1f)
                    )
                    StatBox(
                        title = "Time Left",
                        value = timeLeftText,
                        icon = Icons.Filled.Timer,
                        tint = AccentCyan,
                        modifier = Modifier.weight(1f)
                    )
                    StatBox(
                        title = "Status",
                        value = statusText,
                        icon = Icons.Filled.Sync,
                        tint = if (isPaused) Color(0xFFE17055) else SecondaryBlue,
                        modifier = Modifier.weight(1f)
                    )
                }

                // 4. Current File Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF2C2258)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.InsertDriveFile,
                                    contentDescription = null,
                                    tint = PrimaryPurple,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Current File",
                                    style = MaterialTheme.typography.labelSmall.copy(color = TextSecondary)
                                )
                                Text(
                                    text = currentFileName,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = TextPrimary
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        LinearProgressIndicator(
                            progress = { ((progress % 20f) / 20f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = PrimaryPurple,
                            trackColor = Color(0xFF261F44)
                        )
                    }
                }

                // 5. Action Buttons (Pause/Resume + Cancel)
                if (!isComplete) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        OutlinedButton(
                            onClick = { viewModel.togglePauseBackup() },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("pause_resume_button"),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.5.dp, PrimaryPurple)
                        ) {
                            Icon(
                                imageVector = if (isPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                contentDescription = null,
                                tint = PrimaryPurple,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (isPaused) "Resume" else "Pause",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = PrimaryPurple
                                )
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                viewModel.cancelBackup()
                                navController.popBackStack(Screen.Home.route, inclusive = false)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("cancel_backup_button"),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.5.dp, ErrorRed)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = null,
                                tint = ErrorRed,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Cancel",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = ErrorRed
                                )
                            )
                        }
                    }
                }

                // 6. Completion or Error/Cancelled Card
                AnimatedVisibility(
                    visible = isComplete,
                    enter = fadeIn() + scaleIn()
                ) {
                    val accentColor = if (isError) ErrorRed else SuccessGreen
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                        border = CardDefaults.outlinedCardBorder().copy(brush = Brush.linearGradient(listOf(accentColor, Color.Transparent)))
                    ) {
                        Box(
                            modifier = Modifier
                                .background(CardGradient)
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clip(CircleShape)
                                        .background(if (isError) Color(0xFF3E1824) else Color(0xFF163E32)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (isError) Icons.Filled.ErrorOutline else Icons.Filled.CheckCircle,
                                        contentDescription = if (isError) "Stopped" else "Success",
                                        tint = accentColor,
                                        modifier = Modifier.size(40.dp)
                                    )
                                }

                                val record = progressInfo.lastRecord
                                val isUpToDateSmart = !isError && record == null && progressInfo.errorMessage != null

                                Text(
                                    text = when {
                                        isError && progressInfo.errorMessage?.contains("cancel", ignoreCase = true) == true -> "Backup Cancelled"
                                        isError -> "Backup Failed"
                                        isUpToDateSmart -> "Already Up to Date!"
                                        else -> "Backup Complete!"
                                    },
                                    style = MaterialTheme.typography.titleLarge.copy(
                                        fontWeight = FontWeight.Bold,
                                        color = TextPrimary
                                    )
                                )

                                val summaryMessage = when {
                                    isError -> progressInfo.errorMessage ?: "The backup operation was interrupted."
                                    isUpToDateSmart -> progressInfo.errorMessage!!
                                    else -> {
                                        val finalCount = record?.fileCount ?: progressInfo.completedFiles
                                        val finalSizeBytes = record?.sizeBytes ?: progressInfo.processedBytes
                                        val finalSizeText = formatBytes(finalSizeBytes)
                                        val destinationText = if (record?.destinationType == "Cloud") {
                                            "cloud storage"
                                        } else {
                                            val customName = userSettings.defaultBackupPathName
                                            if (customName.isNotBlank() && !customName.contains("Not set")) customName else "local storage"
                                        }
                                        "Successfully backed up $finalCount files ($finalSizeText) to $destinationText."
                                    }
                                }

                                Text(
                                    text = summaryMessage,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        color = TextSecondary
                                    ),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )

                                Spacer(modifier = Modifier.height(6.dp))

                                GradientButton(
                                    text = "Done",
                                    onClick = {
                                        viewModel.resetBackupProgress()
                                        navController.popBackStack(Screen.Home.route, inclusive = false)
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    testTag = "backup_done_button"
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }
}

@Composable
fun StatBox(
    title: String,
    value: String,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
        border = CardDefaults.outlinedCardBorder().copy(brush = Brush.linearGradient(listOf(OutlineColor, Color.Transparent)))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = tint,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                ),
                maxLines = 1
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall.copy(color = TextSecondary)
            )
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val df = java.text.DecimalFormat("#.#")
    return when {
        bytes >= 1024L * 1024L * 1024L -> "${df.format(bytes.toDouble() / (1024L * 1024L * 1024L))} GB"
        bytes >= 1024L * 1024L -> "${df.format(bytes.toDouble() / (1024L * 1024L))} MB"
        bytes >= 1024L -> "${df.format(bytes.toDouble() / 1024L)} KB"
        else -> "$bytes B"
    }
}
