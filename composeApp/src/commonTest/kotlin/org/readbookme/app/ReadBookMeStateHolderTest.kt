package org.readbookme.app

import org.readbookme.app.domain.model.AppBackgroundPreset
import org.readbookme.app.domain.model.GroupBy
import org.readbookme.app.domain.model.HighlightColor
import org.readbookme.app.domain.model.ImportedFile
import org.readbookme.app.domain.model.PiperVoiceCatalog
import org.readbookme.app.domain.model.ReaderThemeMode
import org.readbookme.app.domain.model.ReadingStatus
import org.readbookme.app.domain.model.SortOrder
import org.readbookme.app.domain.model.TtsEngine
import org.readbookme.app.i18n.AppLanguage
import org.readbookme.app.state.AppScreen
import org.readbookme.app.state.ReadBookMeStateHolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ReadBookMeStateHolderTest {

    @Test
    fun starterLibrarySupportsSortingGroupingAndShelves() {
        val state = ReadBookMeStateHolder(timeProvider = { 1000L }, enablePersistence = false)
        assertTrue(state.books.isNotEmpty())

        state.sortOrder = SortOrder.TITLE
        val sorted = state.filteredAndSortedBooks()
        assertEquals(sorted.sortedBy { it.title.lowercase() }.map { it.id }, sorted.map { it.id })

        state.groupBy = GroupBy.FORMAT
        val grouped = state.groupedBooks()
        assertTrue(grouped.keys.isNotEmpty())

        state.createCustomShelf("Favorites")
        val favShelf = state.shelves.first { it.name == "Favorites" }
        val firstBookId = state.books.first().id
        state.assignBookToShelf(firstBookId, favShelf.id)
        state.selectedShelfId = favShelf.id
        assertEquals(listOf(firstBookId), state.filteredAndSortedBooks().map { it.id })
    }

    @Test
    fun readerNavigationParallelSearchAndAnnotationsWork() {
        val state = ReadBookMeStateHolder(timeProvider = { 2000L }, enablePersistence = false)
        state.importFiles(listOf(ImportedFile("second.txt", "txt", null, "Second book content".encodeToByteArray())))
        val first = state.books.first()
        val second = state.books[1]

        state.openBook(first.id)
        assertEquals(AppScreen.READER, state.currentScreen)
        state.openParallelBook(second.id)
        assertNotNull(state.parallelBook())

        val guide = state.books.last()
        state.openBook(guide.id)
        state.nextChapter(guide.id)
        assertEquals(1, state.activeBook()?.currentChapterIndex)

        val searchMatches = state.searchInBook(guide.id, "lantern")
        assertTrue(searchMatches.isNotEmpty())

        state.addHighlight(guide.id, 1, 0, "Sample excerpt", "Note 1", HighlightColor.GREEN)
        state.addBookmark(guide.id, 1, 0, "Chapter 2")
        assertEquals(1, state.highlights.size)
        assertEquals(1, state.bookmarks.size)
    }

    @Test
    fun localizationBackupAndDictionaryLookupWork() {
        val state = ReadBookMeStateHolder(timeProvider = { 3000L }, enablePersistence = false)
        state.language = AppLanguage.AR
        assertTrue(state.language.isRtl)
        assertEquals("المكتبة", state.strings.libraryTab)

        val entries = state.lookupWord("kotlin")
        assertTrue(entries.isNotEmpty())

        val firstId = state.books.first().id
        state.navigateChapter(firstId, state.books.first().chapters.lastIndex)
        assertEquals(ReadingStatus.FINISHED, state.books.first().status)

        val backup = state.exportBackupSummary()
        state.language = AppLanguage.FR
        assertTrue(state.restoreBackupSummary(backup))
        assertEquals(AppLanguage.AR, state.language)
    }

    @Test
    fun backupRestoresBookDetailsShelvesBookmarksAndMultilineNotes() {
        val source = ReadBookMeStateHolder(timeProvider = { 3500L }, enablePersistence = false)
        val book = source.books.first()
        source.createCustomShelf("Favorites | Read later")
        val shelf = source.shelves.last()
        source.assignBookToShelf(book.id, shelf.id)
        source.updateBookMetadata(book.id, "A | Better Title", "An Author", "First line\nSecond line", "ISBN|123")
        source.addHighlight(book.id, 0, 0, "Excerpt | with delimiter", "Note line one\nNote line two", HighlightColor.GREEN)
        source.addBookmark(book.id, 1, 3, "Chapter | two\ncontinued")

        val restored = ReadBookMeStateHolder(timeProvider = { 3600L }, enablePersistence = false)
        assertTrue(restored.restoreBackupSummary(source.exportBackupSummary()))

        val restoredBook = restored.books.first { it.id == book.id }
        assertEquals("A | Better Title", restoredBook.title)
        assertEquals("An Author", restoredBook.author)
        assertEquals("First line\nSecond line", restoredBook.description)
        assertEquals("ISBN|123", restoredBook.isbn)
        assertTrue(shelf.id in restoredBook.shelfIds)
        assertEquals("Favorites | Read later", restored.shelves.first { it.id == shelf.id }.name)
        assertEquals("Excerpt | with delimiter", restored.highlights.single().excerpt)
        assertEquals("Note line one\nNote line two", restored.highlights.single().note)
        assertEquals("Chapter | two\ncontinued", restored.bookmarks.single().label)
    }

    @Test
    fun piperVoiceCatalogAndTtsEngineSwitchingWork() {
        val state = ReadBookMeStateHolder(timeProvider = { 4000L }, enablePersistence = false)
        assertEquals(TtsEngine.WINDOWS_SAPI, state.audioState.ttsEngine)
        assertEquals(AppLanguage.EN, state.audioState.ttsLanguage)

        state.setTtsEngine(TtsEngine.PIPER_LOCAL)
        state.setTtsLanguage(AppLanguage.AR)
        assertEquals(TtsEngine.PIPER_LOCAL, state.audioState.ttsEngine)
        assertEquals(AppLanguage.AR, state.audioState.ttsLanguage)

        val enVoice = PiperVoiceCatalog.forLanguage(AppLanguage.EN)
        val arVoice = PiperVoiceCatalog.forLanguage(AppLanguage.AR)
        val frVoice = PiperVoiceCatalog.forLanguage(AppLanguage.FR)
        assertTrue(enVoice.modelFileName.endsWith(".onnx"))
        assertTrue(arVoice.modelFileName.endsWith(".onnx"))
        assertTrue(frVoice.modelFileName.endsWith(".onnx"))

        val book = state.books.first()
        state.openBook(book.id)
        state.toggleReadAloud(book.id)
        assertTrue(state.audioState.isTtsActive)
        assertEquals(0, state.audioState.activeCueParagraphIndex)
        state.stopAudioAndTts()
        assertEquals(null, state.audioState.activeCueParagraphIndex)

        val stats = state.readingStats()
        assertTrue(stats.totalBooks >= 1)
        state.setBookStatus(book.id, ReadingStatus.FINISHED)
        assertEquals(ReadingStatus.FINISHED, state.books.first { it.id == book.id }.status)
    }

    @Test
    fun nightModePdfInversionBackgroundAndTriLingualUiWork() {
        val state = ReadBookMeStateHolder(timeProvider = { 5000L }, enablePersistence = false)
        state.setAppLanguage(AppLanguage.FR)
        assertEquals("Mode nuit", state.strings.nightMode)
        state.setAppLanguage(AppLanguage.AR)
        assertEquals("الوضع الليلي", state.strings.nightMode)
        assertTrue(state.language.isRtl)

        state.toggleNightMode(true)
        assertTrue(state.isNightMode)
        val bookId = state.books.first().id
        val settings = state.settingsFor(bookId)
        assertEquals(ReaderThemeMode.DARK, settings.themeMode)
        assertTrue(settings.invertPdfInNightMode)

        state.updateBackgroundPreset(AppBackgroundPreset.OCEAN)
        assertEquals(AppBackgroundPreset.OCEAN, state.backgroundPreset)
        state.updateBackgroundOverlayAlpha(0.55f)
        assertEquals(0.55f, state.backgroundOverlayAlpha)
    }
}
