package org.readbookme.app

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.readbookme.app.domain.model.BookFormat
import org.readbookme.app.domain.model.ImportedFile
import org.readbookme.app.parser.DesktopDocumentParser

class DesktopDocumentParserTest {
    @Test
    fun epubImportExtractsSpineTextAndCover() {
        val cover = byteArrayOf(1, 2, 3)
        val epub = zipOf(
            "META-INF/container.xml" to """<container><rootfiles><rootfile full-path="OPS/book.opf"/></rootfiles></container>""".encodeToByteArray(),
            "OPS/book.opf" to """
                <package xmlns:dc="http://purl.org/dc/elements/1.1/">
                  <metadata><dc:title>Harbor Story</dc:title><dc:creator>Test Author</dc:creator></metadata>
                  <manifest>
                    <item id="cover" href="cover.png" media-type="image/png" properties="cover-image"/>
                    <item id="chapter" href="chapter.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine><itemref idref="chapter"/></spine>
                </package>
            """.trimIndent().encodeToByteArray(),
            "OPS/cover.png" to cover,
            "OPS/chapter.xhtml" to "<html><body><h1>First Light</h1><p>The harbor woke beneath a silver sky.</p></body></html>".encodeToByteArray()
        )

        val book = DesktopDocumentParser.parseBookFile(
            ImportedFile("harbor.epub", "epub", null, epub),
            id = "epub-test",
            addedAtMs = 1L
        )

        assertEquals(BookFormat.EPUB, book.format)
        assertEquals("Harbor Story", book.title)
        assertEquals("Test Author", book.author)
        assertEquals("First Light", book.chapters.single().title)
        assertTrue(book.chapters.single().content.contains("harbor woke"))
        assertNotNull(book.coverImageBytes)
        assertTrue(book.coverImageBytes!!.contentEquals(cover))
    }

    @Test
    fun pdfImportExtractsPageTextAndCoverImage() {
        val pdfBytes = ByteArrayOutputStream().use { output ->
            PDDocument().use { document ->
                val page = PDPage()
                document.addPage(page)
                PDPageContentStream(document, page).use { stream ->
                    stream.beginText()
                    stream.setFont(PDType1Font.HELVETICA, 12f)
                    stream.newLineAtOffset(50f, 700f)
                    stream.showText("A readable page")
                    stream.endText()
                }
                document.save(output)
            }
            output.toByteArray()
        }

        val book = DesktopDocumentParser.parseBookFile(
            ImportedFile("pages.pdf", "pdf", null, pdfBytes),
            id = "pdf-test",
            addedAtMs = 1L
        )

        assertEquals(BookFormat.PDF, book.format)
        assertEquals(1, book.chapters.size)
        assertTrue(book.chapters.single().content.contains("A readable page"))
        assertNotNull(book.coverImageBytes)
        assertTrue(book.rawFileBytes!!.contentEquals(pdfBytes))
    }

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray =
        ByteArrayOutputStream().use { output ->
            ZipOutputStream(output).use { zip ->
                entries.forEach { (name, bytes) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            output.toByteArray()
        }
}
