package com.frostactive.aura.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.frostactive.aura.data.local.ThemeMode
import com.frostactive.aura.domain.habit.HabitKind

/** Brand extras that Material's ColorScheme has no slot for. */
@Immutable
data class FrostColors(
    val gold: Color,
    val goldSoft: Color,
    val teal: Color,
    val success: Color,
    val warning: Color,
    val cardBorder: Color,
    val cardFill: Color,
    val backgroundTop: Color,
    val backgroundBottom: Color,
    val muted: Color,
    val isDark: Boolean,
) {
    val backgroundBrush: Brush get() = Brush.verticalGradient(listOf(backgroundTop, backgroundBottom))
}

private val DarkFrost = FrostColors(
    gold = Color(0xFFD8B26A), goldSoft = Color(0x33D8B26A), teal = Color(0xFF5CC8C0),
    success = Color(0xFF5DCAA5), warning = Color(0xFFD4A24C),
    cardBorder = Color(0x1FFFFFFF), cardFill = Color(0xFF0F1E25),
    backgroundTop = Color(0xFF0B1A20), backgroundBottom = Color(0xFF050C10),
    muted = Color(0xFF8FA3A8), isDark = true,
)
private val LightFrost = FrostColors(
    gold = Color(0xFF9C7625), goldSoft = Color(0x26B8892F), teal = Color(0xFF1D8F89),
    success = Color(0xFF1D9E75), warning = Color(0xFFB07A1C),
    cardBorder = Color(0x14000000), cardFill = Color(0xFFFFFFFF),
    backgroundTop = Color(0xFFF8F4EC), backgroundBottom = Color(0xFFEFE9DC),
    muted = Color(0xFF65767A), isDark = false,
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFFD8B26A), onPrimary = Color(0xFF1B1405),
    secondary = Color(0xFF5CC8C0), onSecondary = Color(0xFF03211F),
    tertiary = Color(0xFFB07CF0),
    background = Color(0xFF070F13), onBackground = Color(0xFFF3EFE6),
    surface = Color(0xFF0F1E25), onSurface = Color(0xFFF3EFE6),
    surfaceVariant = Color(0xFF16282F), onSurfaceVariant = Color(0xFFA9BABE),
    outline = Color(0xFF2B434C), outlineVariant = Color(0xFF1E3139),
    error = Color(0xFFE4674F), errorContainer = Color(0xFF3A1B15), onErrorContainer = Color(0xFFFFC9BD),
    primaryContainer = Color(0xFF2E2511), onPrimaryContainer = Color(0xFFF2D9A4),
    secondaryContainer = Color(0xFF123533), onSecondaryContainer = Color(0xFFBDEFEA),
)
private val LightScheme = lightColorScheme(
    primary = Color(0xFF8A6418), onPrimary = Color.White,
    secondary = Color(0xFF1D8F89), onSecondary = Color.White,
    tertiary = Color(0xFF7B4FC4),
    background = Color(0xFFF8F4EC), onBackground = Color(0xFF14262C),
    surface = Color.White, onSurface = Color(0xFF14262C),
    surfaceVariant = Color(0xFFEFE9DC), onSurfaceVariant = Color(0xFF52666B),
    outline = Color(0xFFBFB8A8), outlineVariant = Color(0xFFE2DBCB),
    error = Color(0xFFC4452E), errorContainer = Color(0xFFFFDAD2), onErrorContainer = Color(0xFF410E05),
    primaryContainer = Color(0xFFF6E7C2), onPrimaryContainer = Color(0xFF3B2A05),
    secondaryContainer = Color(0xFFCDEEEA), onSecondaryContainer = Color(0xFF03211F),
)

private val Display = FontFamily.Serif
private val Body = FontFamily.SansSerif

private val FrostTypography = Typography(
    displayLarge = TextStyle(fontFamily = Display, fontWeight = FontWeight.Medium, fontSize = 56.sp, lineHeight = 60.sp, letterSpacing = (-1).sp),
    displayMedium = TextStyle(fontFamily = Display, fontWeight = FontWeight.Medium, fontSize = 44.sp, lineHeight = 48.sp, letterSpacing = (-0.5).sp),
    displaySmall = TextStyle(fontFamily = Display, fontWeight = FontWeight.Medium, fontSize = 34.sp, lineHeight = 40.sp),
    headlineLarge = TextStyle(fontFamily = Display, fontWeight = FontWeight.Medium, fontSize = 30.sp, lineHeight = 36.sp),
    headlineMedium = TextStyle(fontFamily = Display, fontWeight = FontWeight.Medium, fontSize = 26.sp, lineHeight = 32.sp),
    headlineSmall = TextStyle(fontFamily = Display, fontWeight = FontWeight.Medium, fontSize = 22.sp, lineHeight = 28.sp),
    titleLarge = TextStyle(fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp, letterSpacing = 0.1.sp),
    titleSmall = TextStyle(fontFamily = Body, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontFamily = Body, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = Body, fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontFamily = Body, fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, letterSpacing = 0.3.sp),
    labelMedium = TextStyle(fontFamily = Body, fontWeight = FontWeight.Medium, fontSize = 12.sp, letterSpacing = 0.8.sp),
    labelSmall = TextStyle(fontFamily = Body, fontWeight = FontWeight.Medium, fontSize = 11.sp, letterSpacing = 1.sp),
)

private val FrostShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp), extraLarge = RoundedCornerShape(32.dp),
)

val LocalFrostColors = staticCompositionLocalOf { DarkFrost }

object Frost {
    val colors: FrostColors @Composable @ReadOnlyComposable get() = LocalFrostColors.current
}

@Composable
fun FrostTheme(mode: ThemeMode = ThemeMode.DARK, content: @Composable () -> Unit) {
    val dark = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.DARK -> true; ThemeMode.LIGHT -> false }
    CompositionLocalProvider(LocalFrostColors provides if (dark) DarkFrost else LightFrost) {
        MaterialTheme(colorScheme = if (dark) DarkScheme else LightScheme, typography = FrostTypography, shapes = FrostShapes, content = content)
    }
}

/** Habit colours, taken from the web app's `--c-*` tokens so both clients look related. */
fun HabitKind.color(): Color = when (this) {
    HabitKind.WATER -> Color(0xFF29ABE2)      // the web shows hydration in sky blue on the stats ring
    HabitKind.MEDS -> Color(0xFFE4674F)
    HabitKind.EYE -> Color(0xFF7E8BD6)
    HabitKind.STRETCH -> Color(0xFF86C440)
    HabitKind.WALK -> Color(0xFF3D7FD6)
    HabitKind.MEDITATION -> Color(0xFFB07CF0)
    HabitKind.CUSTOM -> Color(0xFFD96BA8)
    HabitKind.CLEAN -> Color(0xFF52C3B8)
    HabitKind.HEALING -> Color(0xFFA5B3C9)
    HabitKind.POMODORO -> Color(0xFFE8993A)
}
