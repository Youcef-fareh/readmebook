package org.readest.app

import org.readest.app.domain.model.AppBackgroundPreset
import org.readest.app.domain.model.GroupBy
import org.readest.app.domain.model.HighlightColor
import org.readest.app.domain.model.PiperVoiceCatalog
import org.readest.app.domain.model.ReaderThemeMode
import org.readest.app.domain.model.ReadingStatus
import org.readest.app.domain.model.SortOrder
import org.readest.app.domain.model.TtsEngine
import org.readest.app.i18n.AppLanguage
import org.readest.app.state.AppScreen
import org.readest.app.state.ReadestStateHolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ReadestStateHolderTest {

    @Test
    fun starterLibrarySupportsSortingGroupingAndShelves() {
        val state = ReadestStateHolder(timeProvider = { 1000L }, enablePersistence = false)
        assertTrue(state.books.size >= 5)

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
        val state = ReadestStateHolder(timeProvider = { 2000L }, enablePersistence = false)
        val first = state.books.first()
        val second = state.books[1]

        state.openBook(first.id)
        assertEquals(AppScreen.READER, state.currentScreen)
        state.openParallelBook(second.id)
        assertNotNull(state.parallelBook())

        state.nextChapter(first.id)
        assertEquals(1, state.activeBook()?.currentChapterIndex)

        val searchMatches = state.searchInBook(first.id, "Kotlin")
        assertTrue(searchMatches.isNotEmpty())

        state.addHighlight(first.id, 1, 0, "Sample excerpt", "Note 1", HighlightColor.GREEN)
        state.addBookmark(first.id, 1, 0, "Chapter 2")
        assertEquals(1, state.highlights.size)
        assertEquals(1, state.bookmarks.size)
    }

    @Test
    fun localizationBackupAndDictionaryLookupWork() {
        val state = ReadestStateHolder(timeProvider = { 3000L }, enablePersistence = false)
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
    fun piperVoiceCatalogAndTtsEngineSwitchingWork() {
        val state = ReadestStateHolder(timeProvider = { 4000L }, enablePersistence = false)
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
        assertTrue(stats.totalBooks >= 5)
        state.setBookStatus(book.id, ReadingStatus.FINISHED)
        assertEquals(ReadingStatus.FINISHED, state.books.first { it.id == book.id }.status)
    }

    @Test
    fun nightModePdfInversionBackgroundAndTriLingualUiWork() {
        val state = ReadestStateHolder(timeProvider = { 5000L }, enablePersistence = false)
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
