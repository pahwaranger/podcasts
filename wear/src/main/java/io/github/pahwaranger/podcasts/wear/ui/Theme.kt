package io.github.pahwaranger.podcasts.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Typography
import io.github.pahwaranger.podcasts.wear.R

/** The phone's dark colours, on the black that a watch wants. */
val WatchColors = ColorScheme(
    primary = Color(0xFF88CFFC), onPrimary = Color(0xFF00344B), primaryDim = Color(0xFF6DB4E0),
    primaryContainer = Color(0xFF004C6C), onPrimaryContainer = Color(0xFFC7E7FF),
    secondary = Color(0xFFB6C9D7), onSecondary = Color(0xFF21323D),
    secondaryContainer = Color(0xFF364954), onSecondaryContainer = Color(0xFFD3E5F2),
    surfaceContainerLow = Color(0xFF1B2023), surfaceContainer = Color(0xFF24292D), surfaceContainerHigh = Color(0xFF363C41),
    onSurface = Color(0xFFE1E2E5), onSurfaceVariant = Color(0xFFC0C7CD), outline = Color(0xFF8A9298),
    background = Color.Black, onBackground = Color(0xFFE1E2E5), error = Color(0xFFFFB4AB),
)

/** Something is done: queued, or here. */
val DoneColor = Color(0xFF6FD787)

/** Marks where the ads are. */
val AdColor = Color(0xFFF5B94A)
val OnAdColor = Color(0xFF2B1B00)

private val GoogleSans = FontFamily(
    Font(R.font.google_sans_regular, FontWeight.Normal),
    Font(R.font.google_sans_medium, FontWeight.Medium),
)

/** Wear OS's own sizes. */
private val Type = Typography().run {
    fun TextStyle.ours() = copy(fontFamily = GoogleSans)
    Typography(
        displayLarge = displayLarge.ours(), displayMedium = displayMedium.ours(), displaySmall = displaySmall.ours(),
        titleLarge = titleLarge.ours(), titleMedium = titleMedium.ours(), titleSmall = titleSmall.ours(),
        labelLarge = labelLarge.ours(), labelMedium = labelMedium.ours(), labelSmall = labelSmall.ours(),
        bodyLarge = bodyLarge.ours(), bodyMedium = bodyMedium.ours(),
        bodySmall = bodySmall.ours(), bodyExtraSmall = bodyExtraSmall.ours(),
    )
}

@Composable
fun WatchTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = WatchColors, typography = Type, content = content)
