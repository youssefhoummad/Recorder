package app.recorder.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import app.recorder.domain.ThemeMode

/** Large, bold type: the base scale with heavier display and headline weights. */
private val base = Typography()
private val RecorderTypography = base.copy(
    displayLarge = base.displayLarge.copy(fontWeight = FontWeight.Bold),
    displayMedium = base.displayMedium.copy(fontWeight = FontWeight.Bold),
    displaySmall = base.displaySmall.copy(fontWeight = FontWeight.Bold),
    headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.Bold),
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold),
    headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
)

private val ErrorLight = 0xFFE53935.toInt()
private val ErrorDark = 0xFFEF5350.toInt()

/**
 * The recorder look: his Notes3 paper palette as the neutral background, his
 * chosen accent driving the interactive controls. No dynamic color - the
 * accent he picked always wins.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RecorderTheme(
    mode: ThemeMode,
    accentName: String = Accent.RED,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val bg = if (dark) Paper.BG_DARK else Paper.BG_LIGHT
    val text = Paper.textPrimary(dark)
    val secondary = Paper.textSecondary(dark)
    val faint = Paper.textFaint(dark)

    val accentRaw = Accent.color(accentName)
    // black (and slightly red) would be murky on the dark paper: lift until it reads
    val accent = if (dark) Accent.forBackground(accentRaw, bg) else accentRaw
    val onAccent = Accent.on(accent)

    val card = if (dark) Paper.CARD_DARK else Paper.CARD_LIGHT
    val raised = if (dark) Paper.RAISED_DARK else Paper.RAISED_LIGHT
    val accentSoft = Accent.blend(accent, bg, if (dark) 0.72f else 0.82f)

    val scheme = if (dark) darkColorScheme(
        primary = Color(accent), onPrimary = Color(onAccent),
        primaryContainer = Color(accentSoft), onPrimaryContainer = Color(text),
        secondary = Color(secondary), onSecondary = Color(bg),
        secondaryContainer = Color(accent), onSecondaryContainer = Color(onAccent),
        tertiary = Color(accent), onTertiary = Color(onAccent),
        tertiaryContainer = Color(accentSoft), onTertiaryContainer = Color(text),
        background = Color(bg), onBackground = Color(text),
        surface = Color(bg), onSurface = Color(text),
        surfaceVariant = Color(card), onSurfaceVariant = Color(secondary),
        surfaceContainerLowest = Color(bg),
        surfaceContainerLow = Color(card),
        surfaceContainer = Color(card),
        surfaceContainerHigh = Color(raised),
        surfaceContainerHighest = Color(raised),
        outline = Color(faint), outlineVariant = Color(Accent.blend(faint, bg, 0.55f)),
        error = Color(ErrorDark), onError = Color(0xFF1A1A1A.toInt()),
    ) else lightColorScheme(
        primary = Color(accent), onPrimary = Color(onAccent),
        primaryContainer = Color(accentSoft), onPrimaryContainer = Color(text),
        secondary = Color(secondary), onSecondary = Color(0xFFFFFFFF.toInt()),
        secondaryContainer = Color(accent), onSecondaryContainer = Color(onAccent),
        tertiary = Color(accent), onTertiary = Color(onAccent),
        tertiaryContainer = Color(accentSoft), onTertiaryContainer = Color(text),
        background = Color(bg), onBackground = Color(text),
        surface = Color(bg), onSurface = Color(text),
        surfaceVariant = Color(card), onSurfaceVariant = Color(secondary),
        surfaceContainerLowest = Color(bg),
        surfaceContainerLow = Color(card),
        surfaceContainer = Color(card),
        surfaceContainerHigh = Color(raised),
        surfaceContainerHighest = Color(raised),
        outline = Color(faint), outlineVariant = Color(Accent.blend(faint, bg, 0.55f)),
        error = Color(ErrorLight), onError = Color(0xFFFFFFFF.toInt()),
    )

    val selection = TextSelectionColors(
        handleColor = Color(accent),
        backgroundColor = Color(Accent.highlight(accent)),
    )
    CompositionLocalProvider(LocalTextSelectionColors provides selection) {
        MaterialExpressiveTheme(
            colorScheme = scheme,
            motionScheme = MotionScheme.expressive(),
            typography = RecorderTypography,
            content = content,
        )
    }
}
