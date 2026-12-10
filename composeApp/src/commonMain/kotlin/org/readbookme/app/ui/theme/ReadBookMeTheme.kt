package org.readbookme.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import org.readbookme.app.domain.model.ReaderThemeMode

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

object ReadBookMePalettes {
    val light = ReaderPalette(
        background = Color(0xFFF3EBDC),
        surface = Color(0xFFFFFCF5),
        text = Color(0xFF20312E),
        secondaryText = Color(0xFF5E6E67),
        codeBackground = Color(0xFFF1E7D2),
        codeText = Color(0xFF20312E),
        rulerHighlight = Color(0x220E7C74),
        accent = Color(0xFF0E7C74)
    )

    val dark = ReaderPalette(
        background = Color(0xFF0C1517),
        surface = Color(0xFF17272C),
        text = Color(0xFFEDE6D6),
        secondaryText = Color(0xFFA9BAB1),
        codeBackground = Color(0xFF1C3036),
        codeText = Color(0xFFEDE6D6),
        rulerHighlight = Color(0x332FBDB0),
        accent = Color(0xFF43D6C6)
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
    primary = Color(0xFF0E7C74),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE3EFEA),
    onPrimaryContainer = Color(0xFF0A3935),
    secondary = Color(0xFFC77F1B),
    secondaryContainer = Color(0xFFF8ECD4),
    background = Color(0xFFF3EBDC),
    surface = Color(0xFFFAF5EA),
    surfaceVariant = Color(0xFFF1E7D2),
    outline = Color(0xFFD3C4A5),
    tertiary = Color(0xFF3F9B63)
)

private val DarkColors: ColorScheme = darkColorScheme(
    primary = Color(0xFF43D6C6),
    onPrimary = Color(0xFF003733),
    primaryContainer = Color(0xFF12333A),
    onPrimaryContainer = Color(0xFFC2FFF5),
    secondary = Color(0xFFF0B45C),
    onSecondary = Color(0xFF422C08),
    secondaryContainer = Color(0xFF33290F),
    background = Color(0xFF0C1517),
    surface = Color(0xFF111E22),
    surfaceVariant = Color(0xFF1C3036),
    outline = Color(0xFF31494E),
    tertiary = Color(0xFF5BC182)
)

@Composable
fun ReadBookMeAppTheme(
    darkTheme: Boolean,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
