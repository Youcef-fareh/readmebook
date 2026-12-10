package org.readbookme.app.domain.parser

import org.readbookme.app.domain.model.Highlight
import org.readbookme.app.domain.model.HighlightColor

/**
 * Import/export codec for Moon+ Reader-compatible annotation files (.an / .mrexpt)
 * using `#`-delimited records.
 */
object MoonPlusAnnotationCodec {

    fun exportHighlights(bookTitle: String, highlights: List<Highlight>): String {
        val header = "# Moon+ Reader Annotation Export ($bookTitle)"
        val body = highlights.joinToString("\n") { h ->
            val safeExcerpt = h.excerpt.replace("#", " ").replace("\n", " ")
            val safeNote = h.note.replace("#", " ").replace("\n", " ")
            listOf(
                h.id,
                bookTitle.replace("#", " "),
                h.chapterIndex.toString(),
                h.paragraphIndex.toString(),
                h.color.name,
                safeExcerpt,
                safeNote,
                h.createdAtEpochMs.toString()
            ).joinToString("#")
        }
        return if (body.isBlank()) header else "$header\n$body"
    }

    fun importHighlights(bookId: String, raw: String): List<Highlight> {
        return raw.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapIndexedNotNull { idx, line ->
                val cols = line.split("#")
                if (cols.size < 6) return@mapIndexedNotNull null
                val chapterIdx = cols[2].toIntOrNull() ?: 0
                val paragraphIdx = cols[3].toIntOrNull() ?: 0
                val color = HighlightColor.entries.firstOrNull { it.name == cols[4] } ?: HighlightColor.YELLOW
                val excerpt = cols[5]
                val note = cols.getOrNull(6).orEmpty()
                val created = cols.getOrNull(7)?.toLongOrNull() ?: 0L
                Highlight(
                    id = cols[0].ifBlank { "moon-$idx" },
                    bookId = bookId,
                    chapterIndex = chapterIdx,
                    paragraphIndex = paragraphIdx,
                    excerpt = excerpt,
                    note = note,
                    color = color,
                    createdAtEpochMs = created
                )
            }
    }
}
