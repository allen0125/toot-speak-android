package com.allen0125.tootspeak.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.allen0125.tootspeak.data.ThemeMode

// A calm celadon palette for devices without Material You (Android 11 and lower) or with
// dynamic colour turned off. Lesson text stays neutral; colour is kept for state.

private val LightColors = lightColorScheme(
    primary = Color(0xFF2F6A57),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFB4EFD7),
    onPrimaryContainer = Color(0xFF002118),
    secondary = Color(0xFF4C6359),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCEE9DC),
    onSecondaryContainer = Color(0xFF082017),
    tertiary = Color(0xFF3F6375),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFC3E8FD),
    onTertiaryContainer = Color(0xFF001F2A),
    error = Color(0xFFBA1A1A),
    background = Color(0xFFF7FAF7),
    onBackground = Color(0xFF181D1A),
    surface = Color(0xFFF7FAF7),
    onSurface = Color(0xFF181D1A),
    surfaceVariant = Color(0xFFDBE5DE),
    onSurfaceVariant = Color(0xFF404944),
    outline = Color(0xFF707974),
    outlineVariant = Color(0xFFBFC9C2),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF1F5F1),
    surfaceContainer = Color(0xFFEBEFEB),
    surfaceContainerHigh = Color(0xFFE6E9E6),
    surfaceContainerHighest = Color(0xFFE0E3E0),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF98D3BB),
    onPrimary = Color(0xFF00382B),
    primaryContainer = Color(0xFF125140),
    onPrimaryContainer = Color(0xFFB4EFD7),
    secondary = Color(0xFFB3CCC0),
    onSecondary = Color(0xFF1E352C),
    secondaryContainer = Color(0xFF354B42),
    onSecondaryContainer = Color(0xFFCEE9DC),
    tertiary = Color(0xFFA7CCE0),
    onTertiary = Color(0xFF0B3545),
    tertiaryContainer = Color(0xFF264B5C),
    onTertiaryContainer = Color(0xFFC3E8FD),
    error = Color(0xFFFFB4AB),
    background = Color(0xFF101513),
    onBackground = Color(0xFFDFE4DF),
    surface = Color(0xFF101513),
    onSurface = Color(0xFFDFE4DF),
    surfaceVariant = Color(0xFF404944),
    onSurfaceVariant = Color(0xFFBFC9C2),
    outline = Color(0xFF89938D),
    outlineVariant = Color(0xFF404944),
    surfaceContainerLowest = Color(0xFF0A0F0D),
    surfaceContainerLow = Color(0xFF181D1A),
    surfaceContainer = Color(0xFF1C211E),
    surfaceContainerHigh = Color(0xFF262B28),
    surfaceContainerHighest = Color(0xFF313633),
)

/**
 * Semantic study colours that stay fixed under dynamic colour: mastery / progress, a missed weak
 * form (rose) and a spelling near-miss (amber). Only these carry meaning in the dictation diff.
 */
@Immutable
data class StudyColors(
    val mastery: Color,
    val missedWeakForm: Color,
    val nearMiss: Color,
    val heat: List<Color>,
)

private val LightStudy = StudyColors(
    mastery = Color(0xFF2F8A68),
    missedWeakForm = Color(0xFFC0436A),
    nearMiss = Color(0xFFA06A00),
    heat = listOf(Color(0xFFE3E8E4), Color(0xFFB9E3CF), Color(0xFF7CC8A6), Color(0xFF3E9E78), Color(0xFF1F6B4F)),
)

private val DarkStudy = StudyColors(
    mastery = Color(0xFF7DD3AE),
    missedWeakForm = Color(0xFFFF9EBB),
    nearMiss = Color(0xFFF2C46B),
    heat = listOf(Color(0xFF242A27), Color(0xFF1F4D3C), Color(0xFF2C7258), Color(0xFF45A27C), Color(0xFF86DDB5)),
)

val LocalStudyColors = staticCompositionLocalOf { LightStudy }

/** Editorial type: serif for English passages and titles, monospace for counters. */
object StudyType {
    val passage = TextStyle(fontFamily = FontFamily.Serif, fontSize = 21.sp, lineHeight = 31.sp)
    val passageActive = TextStyle(fontFamily = FontFamily.Serif, fontSize = 23.sp, lineHeight = 33.sp, fontWeight = FontWeight.Medium)
    val passageQuiet = TextStyle(fontFamily = FontFamily.Serif, fontSize = 18.sp, lineHeight = 27.sp)
    val title = TextStyle(fontFamily = FontFamily.Serif, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    val counter = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp)
}

@Composable
fun TootSpeakTheme(themeMode: ThemeMode = ThemeMode.SYSTEM, dynamicColor: Boolean = true, content: @Composable () -> Unit) {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val colors = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        dark -> DarkColors
        else -> LightColors
    }
    CompositionLocalProvider(LocalStudyColors provides if (dark) DarkStudy else LightStudy) {
        MaterialTheme(colorScheme = colors, typography = Typography(), content = content)
    }
}
