package org.readbookme.app.parser

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import org.jetbrains.skia.Image
import org.readbookme.app.domain.model.Book
import org.readbookme.app.domain.model.BookFormat
import org.readbookme.app.domain.model.Chapter
import org.readbookme.app.domain.model.ImportedFile
import org.readbookme.app.domain.parser.TextDocumentParser
import org.readbookme.app.logging.AppLogger
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import javax.imageio.ImageIO

object DesktopDocumentParser {

    fun parseBookFile(file: ImportedFile, id: String, addedAtMs: Long): Book {
        val format = BookFormat.fromExtension(file.extension)
        return try {
            when (format) {
                BookFormat.EPUB -> parseEpub(file, id, addedAtMs)
                BookFormat.PDF -> parsePdf(file, id, addedAtMs)
                BookFormat.CBZ -> parseCbz(file, id, addedAtMs)
                else -> TextDocumentParser.parseImportedFile(file, id, addedAtMs)
            }
        } catch (t: Throwable) {
            AppLogger.error("DesktopDocumentParser", "Failed to parse ${file.name} (${format.name})", t)
            throw t
        }
    }

    fun renderPdfPageBitmap(book: Book, pageIndex: Int): ImageBitmap? {
        if (book.format != BookFormat.PDF) return null
        val bytes = book.rawFileBytes ?: book.filePath?.let { path ->
            runCatching { File(path).takeIf { it.exists() }?.readBytes() }.getOrNull()
        } ?: return null

        return try {
            PDDocument.load(bytes).use { doc ->
                if (doc.numberOfPages <= 0) return null
                val clamped = pageIndex.coerceIn(0, doc.numberOfPages - 1)
                val renderer = PDFRenderer(doc)
                val buffered = renderer.renderImageWithDPI(clamped, 130f)
                val baos = ByteArrayOutputStream()
                ImageIO.write(buffered, "png", baos)
                Image.makeFromEncoded(baos.toByteArray()).toComposeImageBitmap()
            }
        } catch (t: Throwable) {
            AppLogger.error("DesktopDocumentParser", "Failed rendering PDF page $pageIndex for ${book.title}", t)
            null
        }
    }

    private fun parseEpub(file: ImportedFile, id: String, addedAtMs: Long): Book {
        val entries = readZipEntries(file.bytes)
        val fallbackTitle = file.name.substringBeforeLast('.').ifBlank { file.name }

        val containerXml = entries["META-INF/container.xml"]?.decodeToString().orEmpty()
        val opfPath = Regex("full-path\\s*=\\s*\"([^\"]+)\"")
            .find(containerXml)?.groupValues?.getOrNull(1)
            ?: entries.keys.firstOrNull { it.endsWith(".opf", ignoreCase = true) }

        val opfXml = opfPath?.let { entries[it]?.decodeToString() }.orEmpty()
        val opfDir = opfPath?.substringBeforeLast('/', "")?.takeIf { it.isNotEmpty() && opfPath.contains('/') } ?: ""

        fun resolveOpfHref(href: String): String {
            val clean = href.substringBefore('#').trimStart('/')
            return if (opfDir.isEmpty()) clean else "$opfDir/$clean"
        }

        val title = extractXmlTag(opfXml, "dc:title")
            ?: extractXmlTag(opfXml, "title")
            ?: fallbackTitle
        val author = extractXmlTag(opfXml, "dc:creator")
            ?: extractXmlTag(opfXml, "creator")
            ?: "Unknown Author"
        val description = extractXmlTag(opfXml, "dc:description").orEmpty()
        val language = extractXmlTag(opfXml, "dc:language")?.take(2)?.lowercase() ?: "en"

        // Parse manifest: id -> (href, mediaType, properties)
        data class ManifestItem(val id: String, val href: String, val mediaType: String, val properties: String)
        val manifestItems = mutableListOf<ManifestItem>()
        val itemRegex = Regex("(?is)<item\\s+([^>]+)/?>")
        for (m in itemRegex.findAll(opfXml)) {
            val attrs = m.groupValues[1]
            val itemId = extractAttr(attrs, "id") ?: continue
            val href = extractAttr(attrs, "href") ?: continue
            val mediaType = extractAttr(attrs, "media-type").orEmpty()
            val props = extractAttr(attrs, "properties").orEmpty()
            manifestItems += ManifestItem(itemId, href, mediaType, props)
        }
        val manifestById = manifestItems.associateBy { it.id }

        // Find cover image
        val coverIdFromMeta = Regex("(?is)<meta[^>]*name\\s*=\\s*\"cover\"[^>]*content\\s*=\\s*\"([^\"]+)\"")
            .find(opfXml)?.groupValues?.getOrNull(1)
        val coverItem = manifestItems.firstOrNull { "cover-image" in it.properties }
            ?: coverIdFromMeta?.let { manifestById[it] }
            ?: manifestItems.firstOrNull {
                it.mediaType.startsWith("image/") &&
                    (it.id.contains("cover", ignoreCase = true) || it.href.contains("cover", ignoreCase = true))
            }
            ?: manifestItems.firstOrNull { it.mediaType.startsWith("image/") }

        val coverBytes = coverItem?.let { item ->
            val resolved = resolveOpfHref(item.href)
            entries[resolved] ?: entries.entries.firstOrNull { it.key.endsWith(item.href, ignoreCase = true) }?.value
        }

        // Parse spine order
        val spineIds = Regex("(?is)<itemref\\s+[^>]*idref\\s*=\\s*\"([^\"]+)\"")
            .findAll(opfXml)
            .map { it.groupValues[1] }
            .toList()

        val spineHtmlPaths = spineIds.mapNotNull { manifestById[it]?.href }
            .ifEmpty {
                entries.keys.filter {
                    it.endsWith(".xhtml", ignoreCase = true) ||
                        it.endsWith(".html", ignoreCase = true) ||
                        it.endsWith(".htm", ignoreCase = true)
                }.sorted()
            }

        val chapters = spineHtmlPaths.mapIndexedNotNull { idx, href ->
            val resolved = resolveOpfHref(href)
            val rawHtml = (entries[resolved] ?: entries.entries.firstOrNull { it.key.endsWith(href, ignoreCase = true) }?.value)
                ?.decodeToString() ?: return@mapIndexedNotNull null
            val cleanText = TextDocumentParser.sanitizeHtmlToText(rawHtml)
            if (cleanText.isBlank()) return@mapIndexedNotNull null
            val chTitle = extractXmlTag(rawHtml, "h1")
                ?: extractXmlTag(rawHtml, "h2")
                ?: extractXmlTag(rawHtml, "title")?.takeIf { it.isNotBlank() && !it.equals("unknown", true) }
                ?: "Chapter ${idx + 1}"
            Chapter(
                id = "$id-epub-$idx",
                title = chTitle.take(80),
                content = cleanText
            )
        }

        require(chapters.isNotEmpty()) { "No readable chapters were found in this EPUB." }
        AppLogger.info("DesktopDocumentParser", "Parsed EPUB '$title': ${chapters.size} chapters, cover=${coverBytes != null}")
        return Book(
            id = id,
            title = title,
            author = author,
            format = BookFormat.EPUB,
            filePath = file.path,
            isInPlace = file.path != null,
            addedAtEpochMs = addedAtMs,
            description = description,
            language = language,
            chapters = chapters,
            coverImageBytes = coverBytes
        )
    }

    private fun parsePdf(file: ImportedFile, id: String, addedAtMs: Long): Book {
        val fallbackTitle = file.name.substringBeforeLast('.').ifBlank { file.name }
        PDDocument.load(file.bytes).use { doc ->
            val info = doc.documentInformation
            val title = info?.title?.takeIf { it.isNotBlank() } ?: fallbackTitle
            val author = info?.author?.takeIf { it.isNotBlank() } ?: "Unknown Author"
            val totalPages = doc.numberOfPages
            require(totalPages > 0) { "This PDF has no pages to read." }

            val coverBytes = if (totalPages > 0) {
                runCatching {
                    val renderer = PDFRenderer(doc)
                    val img = renderer.renderImageWithDPI(0, 90f)
                    val baos = ByteArrayOutputStream()
                    ImageIO.write(img, "png", baos)
                    baos.toByteArray()
                }.getOrNull()
            } else null

            val stripper = PDFTextStripper()
            val chapters = (0 until totalPages).map { pageIdx ->
                stripper.startPage = pageIdx + 1
                stripper.endPage = pageIdx + 1
                val pageText = runCatching { stripper.getText(doc).trim() }.getOrDefault("")
                Chapter(
                    id = "$id-pdf-$pageIdx",
                    title = "Page ${pageIdx + 1}",
                    content = pageText.ifBlank { "PDF Page ${pageIdx + 1} (image/scanned page)" }
                )
            }

            AppLogger.info("DesktopDocumentParser", "Parsed PDF '$title': $totalPages pages, cover=${coverBytes != null}")
            return Book(
                id = id,
                title = title,
                author = author,
                format = BookFormat.PDF,
                filePath = file.path,
                isInPlace = file.path != null,
                addedAtEpochMs = addedAtMs,
                description = "$totalPages pages • PDF Document",
                chapters = chapters,
                coverImageBytes = coverBytes,
                rawFileBytes = if (file.path == null) file.bytes else null
            )
        }
    }

    private fun parseCbz(file: ImportedFile, id: String, addedAtMs: Long): Book {
        val entries = readZipEntries(file.bytes)
        val imageEntries = entries.entries
            .filter { (name, _) ->
                val ext = name.substringAfterLast('.', "").lowercase()
                ext in setOf("jpg", "jpeg", "png", "webp", "bmp")
            }
            .sortedBy { it.key }
        val title = file.name.substringBeforeLast('.').ifBlank { file.name }
        val coverBytes = imageEntries.firstOrNull()?.value
        val chapters = imageEntries.mapIndexed { idx, entry ->
            Chapter(
                id = "$id-cbz-$idx",
                title = "Page ${idx + 1}",
                content = "Comic Page ${idx + 1}: ${entry.key.substringAfterLast('/')}"
            )
        }
        AppLogger.info("DesktopDocumentParser", "Parsed CBZ '$title': ${chapters.size} pages")
        return Book(
            id = id,
            title = title,
            author = "Comic Archive",
            format = BookFormat.CBZ,
            filePath = file.path,
            isInPlace = file.path != null,
            addedAtEpochMs = addedAtMs,
            description = "${chapters.size} pages • CBZ",
            chapters = chapters.ifEmpty {
                listOf(Chapter(id = "$id-cbz-0", title = title, content = "Empty CBZ archive."))
            },
            coverImageBytes = coverBytes
        )
    }

    private fun readZipEntries(bytes: ByteArray): Map<String, ByteArray> {
        val map = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val name = entry.name.replace('\\', '/').trimStart('/')
                    map[name] = zis.readBytes()
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return map
    }

    private fun extractXmlTag(xml: String, tag: String): String? {
        val m = Regex("(?is)<$tag[^>]*>(.*?)</$tag>").find(xml) ?: return null
        return m.groupValues[1].replace(Regex("<[^>]+>"), "").replace(Regex("\\s+"), " ").trim()
            .takeIf { it.isNotBlank() }
    }

    private fun extractAttr(attrs: String, name: String): String? {
        return Regex("(?is)\\b$name\\s*=\\s*\"([^\"]*)\"").find(attrs)?.groupValues?.getOrNull(1)
            ?: Regex("(?is)\\b$name\\s*=\\s*'([^']*)'").find(attrs)?.groupValues?.getOrNull(1)
    }
}
