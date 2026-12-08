package com.example.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// Dark Cyber Violet Theme Colors
val BackgroundDark = Color(0xFF0E0B1F)
val SurfaceDark = Color(0xFF1A1530)
val SurfaceVariantDark = Color(0xFF241D3F)
val SurfaceContainerDark = Color(0xFF2B2349)

val PrimaryPurple = Color(0xFF6C5CE7)
val SecondaryBlue = Color(0xFF4A69E5)
val AccentCyan = Color(0xFF00CEC9)
val AccentGreen = Color(0xFF00B894)
val AccentOrange = Color(0xFFE17055)
val AccentPink = Color(0xFFFD79A8)

val CategoryImages = PrimaryPurple
val CategoryVideos = SecondaryBlue
val CategoryAudio = AccentCyan
val CategoryDocs = AccentGreen
val CategoryApk = AccentOrange
val CategoryOther = AccentPink

val PrimaryContainerDark = Color(0xFF2E2458)
val OnPrimaryContainerDark = Color(0xFFE0D7FF)
val SecondaryContainerDark = Color(0xFF1F2B5A)
val OnSecondaryContainerDark = Color(0xFFD6E2FF)

val TextPrimary = Color(0xFFF4F2FF)
val TextSecondary = Color(0xFFA5A0C8)
val TextTertiary = Color(0xFF756F97)

val OutlineColor = Color(0xFF382F58)
val OutlineVariantColor = Color(0xFF261F40)

val ErrorRed = Color(0xFFFF5C5C)
val SuccessGreen = Color(0xFF2ED573)

// Custom Gradients
val PrimaryGradient = Brush.linearGradient(
    colors = listOf(PrimaryPurple, SecondaryBlue)
)

val CardGradient = Brush.linearGradient(
    colors = listOf(Color(0xFF231C42), Color(0xFF16122B))
)

val CleanerGradient = Brush.linearGradient(
    colors = listOf(Color(0xFF6C5CE7), Color(0xFF00CEC9))
)

val SuccessGradient = Brush.linearGradient(
    colors = listOf(Color(0xFF00B894), Color(0xFF00CEC9))
)
