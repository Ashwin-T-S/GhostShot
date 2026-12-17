package com.ghostshot.app.ui.theme

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Warm charcoal + soft rose/plum Material 3 dark palette matching the clean utility aesthetic
private val DarkBackground = Color(0xFF141111)
private val DarkSurface = Color(0xFF1E1A1B)
private val DarkSurfaceVariant = Color(0xFF282223)
private val DarkSurfaceHigh = Color(0xFF332C2D)
private val SoftRosePrimary = Color(0xFFE8C8CA)
private val OnSoftRose = Color(0xFF3A2426)
private val SoftRoseContainer = Color(0xFF4F383A)
private val OnSoftRoseContainer = Color(0xFFF7E2E3)
private val TextPrimary = Color(0xFFF3ECEC)
private val TextMuted = Color(0xFFACA1A2)
private val OutlineSubtle = Color(0xFF423A3B)
private val SuccessCheck = Color(0xFF4F87C8)

val GhostShotDarkColorScheme = darkColorScheme(
    primary = SoftRosePrimary,
    onPrimary = OnSoftRose,
    primaryContainer = SoftRoseContainer,
    onPrimaryContainer = OnSoftRoseContainer,
    secondary = Color(0xFFD5C2C3),
    onSecondary = Color(0xFF392D2E),
    background = DarkBackground,
    onBackground = TextPrimary,
    surface = DarkSurface,
    onSurface = TextPrimary,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = TextMuted,
    surfaceContainerHigh = DarkSurfaceHigh,
    outline = OutlineSubtle,
    tertiary = SuccessCheck
)

private val GhostShotTypography = Typography(
    headlineMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp,
        lineHeight = 32.sp
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

@Composable
fun GhostShotTheme(
    useDynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = if (useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        dynamicDarkColorScheme(context)
    } else {
        GhostShotDarkColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = GhostShotTypography,
        content = content
    )
}
