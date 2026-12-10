package org.readbookme.app

import org.readbookme.app.domain.model.BookFormat
import org.readbookme.app.domain.model.Highlight
import org.readbookme.app.domain.model.HighlightColor
import org.readbookme.app.domain.model.ImportedFile
import org.readbookme.app.domain.parser.MoonPlusAnnotationCodec
import org.readbookme.app.domain.parser.TextDocumentParser
import org.readbookme.app.domain.parser.WebCaptureParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TextDocumentParserTest {

    @Test
    fun parsesMarkdownHeadingsIntoChapters() {
        val md = "# Intro\nWelcome.\n\n## Chapter Two\nSecond body."
        val book = TextDocumentParser.parseImportedFile(
            ImportedFile("notes.md", "md", null, md.encodeToByteArray()),
            id = "b1",
            addedAtMs = 100L
        )
        assertEquals(BookFormat.MARKDOWN, book.format)
        assertEquals(2, book.chapters.size)
        assertEquals("Intro", book.chapters[0].title)
        assertEquals("Chapter Two", book.chapters[1].title)
    }

    @Test
    fun parsesFb2MetadataAndSections() {
        val fb2 = """
            <FictionBook>
              <description><title-info><author><first-name>Jane</first-name> <last-name>Doe</last-name></author><book-title>FB2 Sample</book-title></title-info></description>
              <body><section><title>First</title><p>Hello FB2 world.</p></section></body>
            </FictionBook>
        """.trimIndent()
        val book = TextDocumentParser.parseImportedFile(
            ImportedFile("sample.fb2", "fb2", null, fb2.encodeToByteArray()),
            id = "b2",
            addedAtMs = 200L
        )
        assertEquals(BookFormat.FB2, book.format)
        assertEquals("Jane Doe", book.author)
        assertEquals(1, book.chapters.size)
        assertTrue(book.chapters[0].content.contains("Hello FB2 world."))
    }

    @Test
    fun clipsWebHtmlAndParsesYomitanDictionary() {
        val clipped = WebCaptureParser.clipWebArticle(
            id = "w1",
            url = "https://example.org/post",
            title = "My Post",
            rawHtmlOrText = "<html><body><script>bad()</script><p>Clean paragraph.</p></body></html>",
            isWebNovel = false,
            addedAtMs = 300L
        )
        assertEquals("My Post", clipped.title)
        assertTrue(clipped.chapters.first().content.contains("Clean paragraph."))
        assertTrue(!clipped.chapters.first().content.contains("bad()"))

        val yomitanJson = """[["apple","アップル","noun","",0,["a round fruit"],0,""]]"""
        val pack = WebCaptureParser.parseDictionaryPack("d1", "Yomitan Test", yomitanJson)
        assertEquals("Yomitan", pack.format)
        assertEquals(1, pack.entries.size)
        assertEquals("apple", pack.entries.first().term)
    }

    @Test
    fun moonPlusRoundTripPreservesHighlights() {
        val original = listOf(
            Highlight("h1", "b1", 1, 2, "Important quote", "My note", HighlightColor.BLUE, 1234L)
        )
        val exported = MoonPlusAnnotationCodec.exportHighlights("Sample Book", original)
        val imported = MoonPlusAnnotationCodec.importHighlights("b1", exported)
        assertEquals(1, imported.size)
        assertEquals("Important quote", imported.first().excerpt)
        assertEquals("My note", imported.first().note)
        assertEquals(HighlightColor.BLUE, imported.first().color)
    }
}
