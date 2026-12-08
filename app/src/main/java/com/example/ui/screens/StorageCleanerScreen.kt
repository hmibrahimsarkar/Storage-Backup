package com.example.ui.screens

import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Cached
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.example.model.CleanerCategoryItem
import com.example.ui.components.GradientButton
import com.example.ui.components.SectionHeader
import com.example.ui.theme.BackgroundDark
import com.example.ui.theme.CleanerGradient
import com.example.ui.theme.ErrorRed
import com.example.ui.theme.OutlineColor
import com.example.ui.theme.PrimaryPurple
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.TextTertiary
import com.example.viewmodel.BackupViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageCleanerScreen(
    navController: NavController,
    viewModel: BackupViewModel
) {
    val context = LocalContext.current
    val cleanableSpace by viewModel.cleanableSpaceGB.collectAsState()
    val isCleaning by viewModel.isCleaningInProgress.collectAsState()
    val isCleaned by viewModel.cleanedSuccessfully.collectAsState()
    val categories by viewModel.cleanerCategories.collectAsState()

    var showConfirmDialog by remember { mutableStateOf(false) }

    val animatedSpace by animateFloatAsState(
        targetValue = cleanableSpace,
        animationSpec = tween(500),
        label = "cleanable_space_anim"
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Storage Cleaner",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = { navController.popBackStack() },
                        modifier = Modifier.testTag("cleaner_back_button")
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
                    text = if (isCleaning) "Cleaning..." else if (cleanableSpace == 0f) "Device is Clean" else "Clean Now",
                    onClick = {
                        if (cleanableSpace > 0f && !isCleaning) {
                            showConfirmDialog = true
                        } else {
                            Toast.makeText(context, "Storage is already optimal!", Toast.LENGTH_SHORT).show()
                        }
                    },
                    enabled = cleanableSpace > 0f && !isCleaning,
                    brush = CleanerGradient,
                    leadingIcon = if (cleanableSpace == 0f) Icons.Filled.CheckCircle else Icons.Filled.DeleteSweep,
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 680.dp),
                    testTag = "clean_now_button"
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
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // 1. Highlighted gradient Card at top: "Cleanable Space" with large text "4.8 GB" and broom icon
                item(key = "cleanable_space_card") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                        border = CardDefaults.outlinedCardBorder().copy(brush = CleanerGradient)
                    ) {
                        Box(
                            modifier = Modifier
                                .background(
                                    Brush.linearGradient(
                                        colors = listOf(Color(0xFF2F1F56), Color(0xFF133644))
                                    )
                                )
                                .padding(24.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = "Cleanable Space",
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            color = Color(0xFFDED8FF),
                                            fontWeight = FontWeight.Medium
                                        )
                                    )
                                    Text(
                                        text = String.format("%.1f GB", animatedSpace),
                                        style = MaterialTheme.typography.displaySmall.copy(
                                            fontWeight = FontWeight.ExtraBold,
                                            color = Color.White,
                                            fontSize = 38.sp
                                        )
                                    )
                                    Text(
                                        text = if (cleanableSpace == 0f) "All junk files removed" else "Ready to reclaim free space",
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = if (cleanableSpace == 0f) SuccessGreen else Color(0xFFB5AFDC)
                                        )
                                    )
                                }

                                Box(
                                    modifier = Modifier
                                        .size(68.dp)
                                        .clip(CircleShape)
                                        .background(Color(0x33FFFFFF)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isCleaning) {
                                        CircularProgressIndicator(
                                            color = Color.White,
                                            strokeWidth = 3.dp,
                                            modifier = Modifier.size(36.dp)
                                        )
                                    } else {
                                        Icon(
                                            imageVector = if (cleanableSpace == 0f) Icons.Filled.CheckCircle else Icons.Filled.CleaningServices,
                                            contentDescription = "Cleaner",
                                            tint = Color.White,
                                            modifier = Modifier.size(36.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 2. Junk Category Header
                item(key = "categories_header") {
                    SectionHeader(title = "Cleanup Categories")
                }

                // 3. LazyColumn of cleanup category rows with Checkbox
                items(categories, key = { it.id }) { cat ->
                    val (icon, tint, bg) = when (cat.id) {
                        1 -> Triple(Icons.Filled.InsertDriveFile, PrimaryPurple, Color(0xFF2C2258))
                        2 -> Triple(Icons.Filled.ContentCopy, Color(0xFF4A69E5), Color(0xFF1E2856))
                        3 -> Triple(Icons.Filled.History, Color(0xFF00CEC9), Color(0xFF163740))
                        4 -> Triple(Icons.Filled.Android, Color(0xFFFD79A8), Color(0xFF381F3B))
                        5 -> Triple(Icons.Filled.Cached, Color(0xFF00B894), Color(0xFF163931))
                        else -> Triple(Icons.Filled.HourglassEmpty, Color(0xFFE17055), Color(0xFF382329))
                    }

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                if (cleanableSpace > 0f) viewModel.toggleCleanerCategory(cat.id)
                            }
                            .testTag("cleaner_cat_${cat.id}"),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                        border = CardDefaults.outlinedCardBorder().copy(brush = Brush.linearGradient(listOf(OutlineColor, Color.Transparent)))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(bg),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        tint = tint,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }

                                Spacer(modifier = Modifier.width(14.dp))

                                Column {
                                    Text(
                                        text = cat.name,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            color = TextPrimary
                                        )
                                    )
                                    Text(
                                        text = cat.size,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = if (cat.size == "0 MB") TextTertiary else PrimaryPurple,
                                            fontWeight = FontWeight.Medium
                                        )
                                    )
                                }
                            }

                            Checkbox(
                                checked = cat.isSelected,
                                onCheckedChange = { viewModel.toggleCleanerCategory(cat.id) },
                                enabled = cleanableSpace > 0f,
                                colors = CheckboxDefaults.colors(
                                    checkedColor = PrimaryPurple,
                                    uncheckedColor = OutlineColor,
                                    checkmarkColor = Color.White
                                )
                            )
                        }
                    }
                }

                item(key = "cleaner_bottom_spacer") {
                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        }

        // Confirmation AlertDialog before cleaning
        if (showConfirmDialog) {
            AlertDialog(
                onDismissRequest = { showConfirmDialog = false },
                icon = {
                    Icon(
                        imageVector = Icons.Filled.DeleteSweep,
                        contentDescription = null,
                        tint = PrimaryPurple,
                        modifier = Modifier.size(36.dp)
                    )
                },
                title = {
                    Text(
                        text = "Clean ${String.format("%.1f GB", cleanableSpace)}?",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                    )
                },
                text = {
                    Text(
                        text = "This will remove junk cache files, temporary app logs, and duplicate items. Your important photos and documents will remain safe.",
                        style = MaterialTheme.typography.bodyMedium.copy(color = TextSecondary)
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showConfirmDialog = false
                            viewModel.executeCleaning(context)
                        },
                        modifier = Modifier.testTag("confirm_clean_button")
                    ) {
                        Text("Clean Now", color = PrimaryPurple, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showConfirmDialog = false }) {
                        Text("Cancel", color = TextTertiary)
                    }
                },
                containerColor = SurfaceDark
            )
        }
    }
}
