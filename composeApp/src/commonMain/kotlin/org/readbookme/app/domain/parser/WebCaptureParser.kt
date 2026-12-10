package org.readbookme.app.domain.parser

import org.readbookme.app.domain.model.Book
import org.readbookme.app.domain.model.BookFormat
import org.readbookme.app.domain.model.Chapter
import org.readbookme.app.domain.model.DictionaryEntry
import org.readbookme.app.domain.model.DictionaryPack

object WebCaptureParser {

    fun clipWebArticle(
        id: String,
        url: String,
        title: String,
        rawHtmlOrText: String,
        isWebNovel: Boolean,
        addedAtMs: Long
    ): Book {
        val cleanTitle = title.trim().ifBlank {
            url.substringAfter("://").substringBefore("/").ifBlank { "Clipped Article" }
        }
        val sanitized = TextDocumentParser.sanitizeHtmlToText(rawHtmlOrText)
        val chapters = if (isWebNovel) {
            TextDocumentParser.parsePlainTextChapters(cleanTitle, sanitized)
        } else {
            listOf(
                Chapter(
                    id = "$id-ch-0",
                    title = cleanTitle,
                    content = buildString {
                        if (url.isNotBlank()) append("Source: $url\n\n")
                        append(sanitized.ifBlank { "No article body captured." })
                    }
                )
            )
        }

        return Book(
            id = id,
            title = cleanTitle,
            author = url.substringAfter("://").substringBefore("/").ifBlank { "Web Capture" },
            format = BookFormat.HTML,
            addedAtEpochMs = addedAtMs,
            description = if (isWebNovel) "Imported web novel chapters from $url" else "Clipped web page from $url",
            chapters = chapters
        )
    }

    /**
     * Parses simplified Yomitan term-bank JSON arrays or tab-separated local dictionary packs.
     * Yomitan term_bank format: [["term","reading","pos","",0,["def1","def2"],0,""]]
     */
    fun parseDictionaryPack(id: String, name: String, rawContent: String): DictionaryPack {
        val trimmed = rawContent.trim()
        val entries = mutableListOf<DictionaryEntry>()

        if (trimmed.startsWith("[")) {
            val rowRegex = Regex("\\[\\s*\"([^\"]+)\"\\s*,\\s*\"([^\"]*)\"\\s*,\\s*\"([^\"]*)\"[^\\[]*\\[([^\\]]*)\\]")
            for (match in rowRegex.findAll(trimmed)) {
                val term = match.groupValues[1]
                val reading = match.groupValues[2]
                val pos = match.groupValues[3]
                val defs = Regex("\"([^\"]+)\"").findAll(match.groupValues[4])
                    .map { it.groupValues[1] }
                    .joinToString("; ")
                if (term.isNotBlank() && defs.isNotBlank()) {
                    entries += DictionaryEntry(
                        term = term,
                        reading = reading,
                        partOfSpeech = pos,
                        definition = defs,
                        packName = name
                    )
                }
            }
        } else {
            trimmed.lines().forEach { line ->
                val parts = line.split("\t", " - ", limit = 2)
                if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                    entries += DictionaryEntry(
                        term = parts[0].trim(),
                        definition = parts[1].trim(),
                        packName = name
                    )
                }
            }
        }

        return DictionaryPack(
            id = id,
            name = name,
            format = if (trimmed.startsWith("[")) "Yomitan" else "Local TSV",
            entries = entries
        )
    }
}
