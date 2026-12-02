package com.mailhub.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/**
 * Colour and type follow Apple's Human Interface Guidelines for iOS:
 *
 *  - `systemGroupedBackground` behind white grouped cells, so the list structure is carried by
 *    surfaces instead of borders;
 *  - `label` / `secondaryLabel` / `separator` semantics rather than ad-hoc greys;
 *  - one accent (system blue) for interactive elements, red only for destructive ones;
 *  - the SF text scale (34 / 22 / 17 / 15 / 13 / 11) instead of Material's denser ramp.
 *
 * Every value has a dark counterpart — the dark scheme is not an inversion but the system dark
 * palette, so contrast stays above 4.5:1 for body text.
 */
private val SystemBlue = Color(0xFF007AFF)
private val SystemBlueDark = Color(0xFF0A84FF)
private val SystemIndigo = Color(0xFF5856D6)
private val SystemIndigoDark = Color(0xFF5E5CE6)

private val LightScheme = lightColorScheme(
    primary = SystemBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE5F0FF),
    onPrimaryContainer = Color(0xFF003D80),
    secondary = SystemIndigo,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFECEBFF),
    onSecondaryContainer = Color(0xFF1F1B66),
    tertiary = Color(0xFF30B0C7),
    onTertiary = Color.White,
    background = Color(0xFFF2F2F7),
    onBackground = Color(0xFF000000),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF000000),
    surfaceVariant = Color(0xFFE9E9EE),
    onSurfaceVariant = Color(0xFF6C6C70),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFE5E5EA),
    surfaceContainerLow = Color(0xFFF9F9FB),
    outline = Color(0xFFC7C7CC),
    outlineVariant = Color(0xFFD9D9DE),
    error = Color(0xFFD70015),
    onError = Color.White,
    errorContainer = Color(0xFFFFE5E3),
    onErrorContainer = Color(0xFF8A1C16),
    inverseSurface = Color(0xFF1C1C1E),
    inverseOnSurface = Color(0xFFF2F2F7)
)

private val DarkScheme = darkColorScheme(
    primary = SystemBlueDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF0B2E52),
    onPrimaryContainer = Color(0xFFCFE5FF),
    secondary = SystemIndigoDark,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF26244D),
    onSecondaryContainer = Color(0xFFDAD8FF),
    tertiary = Color(0xFF40CBE0),
    onTertiary = Color(0xFF00363D),
    background = Color(0xFF000000),
    onBackground = Color(0xFFFFFFFF),
    surface = Color(0xFF1C1C1E),
    onSurface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFF2C2C2E),
    onSurfaceVariant = Color(0xFF9A9AA0),
    surfaceContainer = Color(0xFF1C1C1E),
    surfaceContainerHigh = Color(0xFF2C2C2E),
    surfaceContainerHighest = Color(0xFF3A3A3C),
    surfaceContainerLow = Color(0xFF141416),
    outline = Color(0xFF48484A),
    outlineVariant = Color(0xFF38383A),
    error = Color(0xFFFF453A),
    onError = Color.White,
    errorContainer = Color(0xFF48110E),
    onErrorContainer = Color(0xFFFFDAD6),
    inverseSurface = Color(0xFFF2F2F7),
    inverseOnSurface = Color(0xFF1C1C1E)
)

/**
 * SF-style ramp. `displayLarge` is the large navigation title, `titleLarge` the inline
 * navigation title, `bodyLarge` the standard row label and `labelSmall` the footnote.
 */
private val MailTypography = Typography(
    displayLarge = TextStyle(fontSize = 34.sp, lineHeight = 41.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
    displayMedium = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    displaySmall = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold),
    headlineLarge = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold),
    headlineMedium = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    headlineSmall = TextStyle(fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleMedium = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleSmall = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 17.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 13.sp)
)

/** iOS corner radii: grouped lists 12, buttons 12, sheets 14, floating controls 22. */
private val MailShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(14.dp),
    // 14dp is also what Material dialogs and bottom sheets pick up by default.
    extraLarge = RoundedCornerShape(14.dp)
)

/** Account accent colours, indexed by the account's `colorSeed`. */
val AccountPalette = listOf(
    Color(0xFF007AFF),
    Color(0xFF34C759),
    Color(0xFFFF9500),
    Color(0xFFAF52DE),
    Color(0xFFFF3B30),
    Color(0xFF00A6A6),
    Color(0xFF32ADE6),
    Color(0xFFC9A227)
)

fun accountColor(seed: Int): Color =
    AccountPalette[((seed % AccountPalette.size) + AccountPalette.size) % AccountPalette.size]

@Composable
fun YoujiTheme(
    themeMode: String = "system",
    content: @Composable () -> Unit
) {
    val dark = when (themeMode) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }
    val scheme = if (dark) DarkScheme else LightScheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            // Status/navigation bar icons have to follow the scheme, otherwise the clock
            // disappears against a white background.
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !dark
            WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !dark
        }
    }
    MaterialTheme(colorScheme = scheme, typography = MailTypography, shapes = MailShapes, content = content)
}
