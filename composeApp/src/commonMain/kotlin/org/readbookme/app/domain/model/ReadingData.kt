package org.readbookme.app.domain.model

enum class ReaderThemeMode {
    LIGHT,
    DARK,
    SEPIA,
    E_INK
}

enum class ReadingMode {
    PAGINATED,
    SCROLLING
}

enum class AppBackgroundPreset(val colorHex: Long) {
    DEFAULT(0x00000000),
    WARM_PAPER(0xFFF3EAD8),
    MIDNIGHT(0xFF0E1117),
    OCEAN(0xFF0F2537),
    FOREST(0xFF13261B),
    CUSTOM_IMAGE(0x00000000)
}

enum class HighlightColor(val hex: Long, val labelKey: String) {
    YELLOW(0xFFFFEB3B, "yellow"),
    GREEN(0xFF81C784, "green"),
    BLUE(0xFF64B5F6, "blue"),
    PINK(0xFFF06292, "pink")
}

data class BookSettings(
    val fontSizeSp: Float = 18f,
    val lineHeightMultiplier: Float = 1.5f,
    val horizontalPaddingDp: Float = 24f,
    val fontFamilyName: String = "Serif",
    val readingMode: ReadingMode = ReadingMode.PAGINATED,
    val themeMode: ReaderThemeMode = ReaderThemeMode.LIGHT,
    val readingRulerEnabled: Boolean = false,
    val paragraphModeEnabled: Boolean = false,
    val rsvpEnabled: Boolean = false,
    val rsvpWpm: Int = 280,
    val codeHighlightEnabled: Boolean = true,
    val invertPdfInNightMode: Boolean = true,
    val rtlOverride: Boolean? = null
)

data class Highlight(
    val id: String,
    val bookId: String,
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val excerpt: String,
    val note: String = "",
    val color: HighlightColor = HighlightColor.YELLOW,
    val createdAtEpochMs: Long = 0L
)

data class Bookmark(
    val id: String,
    val bookId: String,
    val chapterIndex: Int,
    val pageIndex: Int,
    val label: String,
    val createdAtEpochMs: Long = 0L
)

data class TocItem(
    val chapterIndex: Int,
    val title: String,
    val progressPercent: Int
)

data class SearchMatch(
    val bookId: String,
    val bookTitle: String,
    val chapterIndex: Int,
    val chapterTitle: String,
    val paragraphIndex: Int,
    val snippet: String
)
