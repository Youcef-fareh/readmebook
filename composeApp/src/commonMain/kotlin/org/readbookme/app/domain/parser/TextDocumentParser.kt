package org.readbookme.app.domain.parser

import org.readbookme.app.domain.model.Book
import org.readbookme.app.domain.model.BookFormat
import org.readbookme.app.domain.model.Chapter
import org.readbookme.app.domain.model.ImportedFile

object TextDocumentParser {

    fun parseImportedFile(file: ImportedFile, id: String, addedAtMs: Long): Book {
        val format = BookFormat.fromExtension(file.extension)
        val rawTitle = file.name.substringBeforeLast('.').ifBlank { file.name }
        val textContent = decodeTextSafely(file.bytes)

        val chapters = when (format) {
            BookFormat.MARKDOWN -> parseMarkdownChapters(rawTitle, textContent)
            BookFormat.HTML -> parseHtmlChapters(rawTitle, textContent)
            BookFormat.FB2 -> parseFb2Chapters(rawTitle, textContent)
            BookFormat.AUDIOBOOK, BookFormat.PODCAST -> listOf(
                Chapter(
                    id = "$id-ch-0",
                    title = rawTitle,
                    content = "Audio track ready for playback.\n\nFile: ${file.name}\nSize: ${file.bytes.size} bytes"
                )
            )
            BookFormat.EPUB, BookFormat.PDF, BookFormat.MOBI, BookFormat.KF8, BookFormat.AZW3, BookFormat.CBZ -> {
                parseBinaryOrMarkupFallback(id, rawTitle, format, textContent, file.bytes.size)
            }
            BookFormat.TXT -> parsePlainTextChapters(rawTitle, textContent)
        }

        val extractedAuthor = when (format) {
            BookFormat.FB2 -> extractTagValue(textContent, "author")
                ?.let { stripTags(it).replace(Regex("\\s+"), " ").trim() }
                ?.takeIf { it.isNotBlank() }
                ?: "Unknown Author"
            else -> "Unknown Author"
        }

        return Book(
            id = id,
            title = rawTitle,
            author = extractedAuthor,
            format = format,
            filePath = file.path,
            isInPlace = file.path != null,
            addedAtEpochMs = addedAtMs,
            chapters = chapters.ifEmpty {
                listOf(Chapter(id = "$id-ch-0", title = rawTitle, content = "Empty document."))
            }
        )
    }

    fun parsePlainTextChapters(fallbackTitle: String, text: String): List<Chapter> {
        val normalized = text.replace("\r\n", "\n").trim()
        if (normalized.isBlank()) return emptyList()

        val chapterRegex = Regex("(?m)^(?:Chapter|CHAPTER|Part|PART)\\s+[0-9IVXLC]+.*$")
        val matches = chapterRegex.findAll(normalized).toList()
        if (matches.isEmpty()) {
            return chunkIntoChapters(fallbackTitle, normalized)
        }

        val chapters = mutableListOf<Chapter>()
        for (i in matches.indices) {
            val start = matches[i].range.first
            val end = if (i + 1 < matches.size) matches[i + 1].range.first else normalized.length
            val title = matches[i].value.trim()
            val body = normalized.substring(matches[i].range.last + 1, end).trim()
            if (body.isNotEmpty()) {
                chapters += Chapter(id = "ch-$i", title = title, content = body)
            } else if (start < end) {
                chapters += Chapter(id = "ch-$i", title = title, content = title)
            }
        }
        return chapters
    }

    fun parseMarkdownChapters(fallbackTitle: String, markdown: String): List<Chapter> {
        val normalized = markdown.replace("\r\n", "\n").trim()
        if (normalized.isBlank()) return emptyList()

        val headingRegex = Regex("(?m)^#{1,2}\\s+(.+)$")
        val matches = headingRegex.findAll(normalized).toList()
        if (matches.isEmpty()) {
            return chunkIntoChapters(fallbackTitle, normalized)
        }

        val chapters = mutableListOf<Chapter>()
        if (matches.first().range.first > 0) {
            val preface = normalized.substring(0, matches.first().range.first).trim()
            if (preface.isNotEmpty()) {
                chapters += Chapter(id = "ch-pre", title = fallbackTitle, content = preface)
            }
        }
        for (i in matches.indices) {
            val title = matches[i].groupValues[1].trim()
            val bodyStart = matches[i].range.last + 1
            val bodyEnd = if (i + 1 < matches.size) matches[i + 1].range.first else normalized.length
            val body = normalized.substring(bodyStart, bodyEnd).trim()
            chapters += Chapter(
                id = "ch-$i",
                title = title,
                content = body.ifBlank { title }
            )
        }
        return chapters
    }

    fun parseHtmlChapters(fallbackTitle: String, html: String): List<Chapter> {
        val title = extractTagValue(html, "title")?.let { stripTags(it).trim() }?.takeIf { it.isNotBlank() }
            ?: fallbackTitle
        val cleaned = sanitizeHtmlToText(html)
        return chunkIntoChapters(title, cleaned)
    }

    fun parseFb2Chapters(fallbackTitle: String, xml: String): List<Chapter> {
        val title = extractTagValue(xml, "book-title")?.let { stripTags(it).trim() }?.takeIf { it.isNotBlank() }
            ?: fallbackTitle
        val sectionRegex = Regex("(?is)<section[^>]*>(.*?)</section>")
        val sections = sectionRegex.findAll(xml).toList()
        if (sections.isEmpty()) {
            val bodyText = stripTags(xml.replace(Regex("(?is)<p[^>]*>"), "\n\n"))
                .replace(Regex("\n{3,}"), "\n\n")
                .trim()
            return chunkIntoChapters(title, bodyText)
        }
        return sections.mapIndexedNotNull { idx, match ->
            val block = match.groupValues[1]
            val secTitle = extractTagValue(block, "title")?.let { stripTags(it).trim() }
                ?.takeIf { it.isNotBlank() } ?: "Section ${idx + 1}"
            val secText = stripTags(
                block.replace(Regex("(?is)<title>.*?</title>"), "")
                    .replace(Regex("(?is)<p[^>]*>"), "\n\n")
            ).replace(Regex("\n{3,}"), "\n\n").trim()
            if (secText.isBlank()) null else Chapter(id = "fb2-$idx", title = secTitle, content = secText)
        }
    }

    private fun parseBinaryOrMarkupFallback(
        id: String,
        title: String,
        format: BookFormat,
        decodedText: String,
        byteSize: Int
    ): List<Chapter> {
        val printable = decodedText
            .replace(Regex("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]"), " ")
            .replace(Regex(" {3,}"), " ")
            .trim()
        val hasReadableProse = printable.length > 80 && printable.count { it.isLetter() } > printable.length / 3
        val content = if (hasReadableProse && format != BookFormat.CBZ) {
            sanitizeHtmlToText(printable).take(12_000)
        } else {
            "Loaded ${format.displayName} container ($byteSize bytes).\n\n" +
                "Full rich layout is routed through the ReaderBridge (${format.displayName} engine) when running in Web/WebView mode."
        }
        return listOf(Chapter(id = "$id-ch-0", title = title, content = content))
    }

    fun sanitizeHtmlToText(html: String): String {
        return html
            .replace(Regex("(?is)<script[^>]*>.*?</script>"), "")
            .replace(Regex("(?is)<style[^>]*>.*?</style>"), "")
            .replace(Regex("(?is)<(h[1-6]|p|div|li|blockquote|pre|br)[^>]*>"), "\n\n")
            .let { stripTags(it) }
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    private fun extractTagValue(xml: String, tag: String): String? {
        val regex = Regex("(?is)<$tag[^>]*>(.*?)</$tag>")
        return regex.find(xml)?.groupValues?.getOrNull(1)
    }

    private fun stripTags(input: String): String =
        input.replace(Regex("<[^>]+>"), "")

    private fun chunkIntoChapters(title: String, text: String, maxCharsPerChapter: Int = 4500): List<Chapter> {
        if (text.isBlank()) return emptyList()
        if (text.length <= maxCharsPerChapter) {
            return listOf(Chapter(id = "ch-0", title = title, content = text))
        }
        val paragraphs = text.split("\n\n").map { it.trim() }.filter { it.isNotEmpty() }
        val chapters = mutableListOf<Chapter>()
        val buffer = StringBuilder()
        var idx = 0
        for (p in paragraphs) {
            if (buffer.length + p.length > maxCharsPerChapter && buffer.isNotEmpty()) {
                chapters += Chapter(
                    id = "ch-$idx",
                    title = if (idx == 0) title else "$title (${idx + 1})",
                    content = buffer.toString().trim()
                )
                buffer.clear()
                idx++
            }
            if (buffer.isNotEmpty()) buffer.append("\n\n")
            buffer.append(p)
        }
        if (buffer.isNotEmpty()) {
            chapters += Chapter(
                id = "ch-$idx",
                title = if (idx == 0) title else "$title (${idx + 1})",
                content = buffer.toString().trim()
            )
        }
        return chapters
    }

    private fun decodeTextSafely(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        return bytes.decodeToString()
    }
}
