package io.github.pahwaranger.podcasts.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import io.github.pahwaranger.podcasts.R

/** Plain white and blue, for phones that can't take colours from the wallpaper (before Android 12). */
private val PlainLight = lightColorScheme(
    primary = Color(0xFF05658D), onPrimary = Color.White,
    primaryContainer = Color(0xFFC7E7FF), onPrimaryContainer = Color(0xFF001E2E),
    secondary = Color(0xFF4E616D), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD3E5F2), onSecondaryContainer = Color(0xFF0B1D28),
    background = Color.White, onBackground = Color(0xFF1B1C1E),
    surface = Color.White, onSurface = Color(0xFF1B1C1E), onSurfaceVariant = Color(0xFF50555A),
    surfaceContainerLow = Color.White, surfaceContainer = Color(0xFFF0F4F8),
    surfaceContainerHigh = Color(0xFFEAF0F5), surfaceContainerHighest = Color(0xFFE2E9EF),
    outline = Color(0xFF71787E), outlineVariant = Color(0xFFDDE3E8), error = Color(0xFFBA1A1A),
)
private val PlainDark = darkColorScheme(
    primary = Color(0xFF88CFFC), onPrimary = Color(0xFF00344B),
    primaryContainer = Color(0xFF004C6C), onPrimaryContainer = Color(0xFFC7E7FF),
    secondary = Color(0xFFB6C9D7), onSecondary = Color(0xFF21323D),
    secondaryContainer = Color(0xFF364954), onSecondaryContainer = Color(0xFFD3E5F2),
    background = Color(0xFF191C1E), onBackground = Color(0xFFE1E2E5),
    surface = Color(0xFF191C1E), onSurface = Color(0xFFE1E2E5), onSurfaceVariant = Color(0xFFC0C7CD),
    surfaceContainerLow = Color(0xFF191C1E), surfaceContainer = Color(0xFF24292D),
    surfaceContainerHigh = Color(0xFF2B3135), surfaceContainerHighest = Color(0xFF363C41),
    outline = Color(0xFF8A9298), outlineVariant = Color(0xFF3B4247), error = Color(0xFFFFB4AB),
)

/** Green for what is done: queued, or on the phone. */
val doneColor: Color
    @Composable get() = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFF6FD787) else Color(0xFF1F8E3E)

/** Marks where the ads are. */
val adColor: Color
    @Composable get() = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFFF5B94A) else Color(0xFFC26A00)

/** The same for words, which need more contrast. */
val adTextColor: Color
    @Composable get() = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFFF7C468) else Color(0xFF9A5200)

/** Behind the episodes on Home that you have completed. */
val completedColor: Color
    @Composable get() = MaterialTheme.colorScheme.run { if (surface.luminance() < 0.5f) surfaceContainerHigh else surfaceContainerHighest }

private val GoogleSans = FontFamily(
    Font(R.font.google_sans_regular, FontWeight.Normal),
    Font(R.font.google_sans_medium, FontWeight.Medium),
)

private fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = GoogleSans, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight)

private val Type = Typography(
    headlineSmall = style(22, 28),
    titleLarge = style(18, 24),
    titleMedium = style(16, 20, FontWeight.Medium),
    titleSmall = style(14, 18, FontWeight.Medium),
    bodyLarge = style(16, 24),
    bodyMedium = style(14, 18),
    bodySmall = style(12, 18),
    labelLarge = style(14, 20, FontWeight.Medium),
    labelMedium = style(12, 16, FontWeight.Medium),
    labelSmall = style(11, 16, FontWeight.Medium),
)

@Composable
fun PodcastsTheme(
    dark: Boolean = isSystemInDarkTheme(),
    fromWallpaper: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colors = when {
        fromWallpaper && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> PlainDark
        else -> PlainLight
    }
    MaterialTheme(colorScheme = colors, typography = Type, content = content)
}
