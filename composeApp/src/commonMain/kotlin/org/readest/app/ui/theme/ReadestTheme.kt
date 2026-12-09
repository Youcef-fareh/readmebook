package org.readest.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import org.readest.app.domain.model.ReaderThemeMode

data class ReaderPalette(
    val background: Color,
    val surface: Color,
    val text: Color,
    val secondaryText: Color,
    val codeBackground: Color,
    val codeText: Color,
    val rulerHighlight: Color,
    val accent: Color
)

object ReadestPalettes {
    val light = ReaderPalette(
        background = Color(0xFFFAF9F6),
        surface = Color(0xFFFFFFFF),
        text = Color(0xFF1C1B1F),
        secondaryText = Color(0xFF5F5E64),
        codeBackground = Color(0xFFF0EEF5),
        codeText = Color(0xFF2E1A47),
        rulerHighlight = Color(0x226750A4),
        accent = Color(0xFF6750A4)
    )

    val dark = ReaderPalette(
        background = Color(0xFF141418),
        surface = Color(0xFF1E1E24),
        text = Color(0xFFE6E1E5),
        secondaryText = Color(0xFFA09CA8),
        codeBackground = Color(0xFF262630),
        codeText = Color(0xFFD0BCFF),
        rulerHighlight = Color(0x33D0BCFF),
        accent = Color(0xFFD0BCFF)
    )

    val sepia = ReaderPalette(
        background = Color(0xFFF4ECD8),
        surface = Color(0xFFEDE2C8),
        text = Color(0xFF3E2F1C),
        secondaryText = Color(0xFF6D5A43),
        codeBackground = Color(0xFFE5D7B8),
        codeText = Color(0xFF2C1E0F),
        rulerHighlight = Color(0x288C6D46),
        accent = Color(0xFF8C5A2B)
    )

    val eInk = ReaderPalette(
        background = Color(0xFFFFFFFF),
        surface = Color(0xFFF5F5F5),
        text = Color(0xFF000000),
        secondaryText = Color(0xFF222222),
        codeBackground = Color(0xFFEEEEEE),
        codeText = Color(0xFF000000),
        rulerHighlight = Color(0x22000000),
        accent = Color(0xFF000000)
    )

    fun forMode(mode: ReaderThemeMode, highContrast: Boolean): ReaderPalette {
        val base = when (mode) {
            ReaderThemeMode.LIGHT -> light
            ReaderThemeMode.DARK -> dark
            ReaderThemeMode.SEPIA -> sepia
            ReaderThemeMode.E_INK -> eInk
        }
        return if (!highContrast) base else base.copy(
            text = if (mode == ReaderThemeMode.DARK) Color.White else Color.Black,
            background = if (mode == ReaderThemeMode.DARK) Color.Black else Color.White
        )
    }
}

private val LightColors: ColorScheme = lightColorScheme(
    primary = Color(0xFF5B4296),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE9DDFF),
    onPrimaryContainer = Color(0xFF1F005D),
    secondary = Color(0xFF625B71),
    secondaryContainer = Color(0xFFE8DEF8),
    background = Color(0xFFF8F6F1),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFEEEBF2)
)

private val DarkColors: ColorScheme = darkColorScheme(
    primary = Color(0xFFD0BCFF),
    onPrimary = Color(0xFF381E72),
    primaryContainer = Color(0xFF4F378B),
    onPrimaryContainer = Color(0xFFEADDFF),
    secondary = Color(0xFFCCC2DC),
    secondaryContainer = Color(0xFF4A4458),
    background = Color(0xFF121216),
    surface = Color(0xFF1C1B21),
    surfaceVariant = Color(0xFF282630)
)

@Composable
fun ReadestAppTheme(
    darkTheme: Boolean,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
