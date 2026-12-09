package org.readest.app.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import org.readest.app.data.storage.PlatformBridge
import org.readest.app.domain.model.AppBackgroundPreset
import org.readest.app.domain.model.AudioPlaybackState
import org.readest.app.domain.model.Book
import org.readest.app.domain.model.BookFormat
import org.readest.app.domain.model.BookSettings
import org.readest.app.domain.model.Bookmark
import org.readest.app.domain.model.Chapter
import org.readest.app.domain.model.DictionaryEntry
import org.readest.app.domain.model.DictionaryPack
import org.readest.app.domain.model.GroupBy
import org.readest.app.domain.model.Highlight
import org.readest.app.domain.model.HighlightColor
import org.readest.app.domain.model.ImportedFile
import org.readest.app.domain.model.MetadataCandidate
import org.readest.app.domain.model.ReaderCommand
import org.readest.app.domain.model.ReaderThemeMode
import org.readest.app.domain.model.ReadingMode
import org.readest.app.domain.model.ReadingStatus
import org.readest.app.domain.model.SearchMatch
import org.readest.app.domain.model.Shelf
import org.readest.app.domain.model.SortOrder
import org.readest.app.domain.model.TocItem
import org.readest.app.domain.model.TtsEngine
import org.readest.app.domain.parser.MoonPlusAnnotationCodec
import org.readest.app.domain.parser.TextDocumentParser
import org.readest.app.domain.parser.WebCaptureParser
import org.readest.app.i18n.AppLanguage
import org.readest.app.i18n.AppStrings
import org.readest.app.i18n.Strings

enum class AppScreen {
    LIBRARY,
    READER
}

data class ReadingStats(
    val totalBooks: Int,
    val booksReading: Int,
    val booksFinished: Int,
    val totalHighlights: Int,
    val totalBookmarks: Int,
    val estimatedWordsRead: Int
)

class ReadestStateHolder(
    private val timeProvider: () -> Long = { PlatformBridge.currentTimeMillis() },
    private val enablePersistence: Boolean = true
) {
    val readerBridge = PlatformBridge.createReaderBridge()
    val capabilities = PlatformBridge.capabilities()

    var currentScreen by mutableStateOf(AppScreen.LIBRARY)
    var language by mutableStateOf(AppLanguage.EN)
    var reducedMotion by mutableStateOf(false)
    var highContrast by mutableStateOf(false)
    var isNightMode by mutableStateOf(false)
        private set
    var invertPdfInNightMode by mutableStateOf(true)
        private set
    var backgroundPreset by mutableStateOf(AppBackgroundPreset.DEFAULT)
        private set
    var backgroundImageBitmap by mutableStateOf<ImageBitmap?>(null)
        private set
    var backgroundOverlayAlpha by mutableStateOf(0.72f)
        private set

    var books by mutableStateOf<List<Book>>(emptyList())
    var shelves by mutableStateOf(defaultShelves())
    var selectedShelfId by mutableStateOf("all")
    var searchQuery by mutableStateOf("")
    var sortOrder by mutableStateOf(SortOrder.LAST_READ)
    var groupBy by mutableStateOf(GroupBy.NONE)
    var isGridView by mutableStateOf(true)

    var activeBookId by mutableStateOf<String?>(null)
    var parallelBookId by mutableStateOf<String?>(null)

    var bookSettingsMap by mutableStateOf<Map<String, BookSettings>>(emptyMap())
    var highlights by mutableStateOf<List<Highlight>>(emptyList())
    var bookmarks by mutableStateOf<List<Bookmark>>(emptyList())

    var audioState by mutableStateOf(AudioPlaybackState())
    var piperStatus by mutableStateOf(PlatformBridge.piperStatus())
    var dictionaryPacks by mutableStateOf(defaultDictionaryPacks())
    var statusMessage by mutableStateOf<String?>(null)

    // Reader transient states
    var focusedParagraphIndex by mutableStateOf(0)
    var readingRulerOffset by mutableStateOf(0)
    var rsvpWordIndex by mutableStateOf(0)
    var rsvpRunning by mutableStateOf(false)

    val strings: AppStrings
        get() = Strings.forLanguage(language)

    init {
        books = createStarterBooks(timeProvider())
        restorePersistedSettings()
        restoreLibraryState()
        if (enablePersistence) {
            PlatformBridge.loadSavedBackgroundImage()?.let { bytes ->
                backgroundImageBitmap = PlatformBridge.decodeImageBitmap(bytes)
                if (backgroundImageBitmap != null && backgroundPreset == AppBackgroundPreset.DEFAULT) {
                    backgroundPreset = AppBackgroundPreset.CUSTOM_IMAGE
                }
            }
        }
        val cliFile = PlatformBridge.loadInitialCliFile()
        if (cliFile != null) {
            importFiles(listOf(cliFile))
            books.firstOrNull { it.filePath == cliFile.path }?.let { openBook(it.id) }
        }
    }

    fun activeBook(): Book? = books.firstOrNull { it.id == activeBookId }
    fun parallelBook(): Book? = books.firstOrNull { it.id == parallelBookId }

    fun settingsFor(bookId: String): BookSettings {
        val base = bookSettingsMap[bookId] ?: BookSettings()
        return if (isNightMode) {
            base.copy(themeMode = ReaderThemeMode.DARK, invertPdfInNightMode = invertPdfInNightMode)
        } else {
            base.copy(invertPdfInNightMode = invertPdfInNightMode)
        }
    }

    fun setAppLanguage(lang: AppLanguage) {
        language = lang
        persistPreferences()
    }

    fun toggleNightMode(enabled: Boolean = !isNightMode) {
        isNightMode = enabled
        activeBookId?.let { id ->
            readerBridge.dispatch(ReaderCommand.ApplySettings(settingsFor(id)))
        }
        persistPreferences()
    }

    fun updateInvertPdfInNightMode(enabled: Boolean) {
        invertPdfInNightMode = enabled
        activeBookId?.let { id ->
            readerBridge.dispatch(ReaderCommand.ApplySettings(settingsFor(id)))
        }
        persistPreferences()
    }

    fun updateBackgroundPreset(preset: AppBackgroundPreset) {
        backgroundPreset = preset
        persistPreferences()
    }

    fun updateBackgroundOverlayAlpha(alpha: Float) {
        backgroundOverlayAlpha = alpha.coerceIn(0.15f, 0.92f)
        persistPreferences()
    }

    fun chooseBackgroundPicture() {
        PlatformBridge.pickBackgroundImage { bytes ->
            if (bytes != null) {
                val bmp = PlatformBridge.decodeImageBitmap(bytes)
                if (bmp != null) {
                    backgroundImageBitmap = bmp
                    backgroundPreset = AppBackgroundPreset.CUSTOM_IMAGE
                    persistPreferences()
                }
            }
        }
    }

    fun clearBackgroundPicture() {
        PlatformBridge.clearSavedBackgroundImage()
        backgroundImageBitmap = null
        if (backgroundPreset == AppBackgroundPreset.CUSTOM_IMAGE) {
            backgroundPreset = AppBackgroundPreset.DEFAULT
        }
        persistPreferences()
    }

    fun updateSettings(bookId: String, transform: (BookSettings) -> BookSettings) {
        val updated = transform(settingsFor(bookId))
        bookSettingsMap = bookSettingsMap + (bookId to updated)
        readerBridge.dispatch(ReaderCommand.ApplySettings(updated))
        persistPreferences()
    }

    fun filteredAndSortedBooks(): List<Book> {
        val shelf = shelves.firstOrNull { it.id == selectedShelfId }
        val q = searchQuery.trim().lowercase()

        val filtered = books.filter { book ->
            val shelfOk = when {
                shelf == null || shelf.id == "all" -> true
                shelf.formatFilter != null -> book.format in shelf.formatFilter
                shelf.statusFilter != null -> book.status == shelf.statusFilter
                else -> shelf.id in book.shelfIds
            }
            val queryOk = if (q.isEmpty()) true else {
                book.title.lowercase().contains(q) ||
                    book.author.lowercase().contains(q) ||
                    book.chapters.any { it.content.lowercase().contains(q) }
            }
            shelfOk && queryOk
        }

        return when (sortOrder) {
            SortOrder.TITLE -> filtered.sortedBy { it.title.lowercase() }
            SortOrder.AUTHOR -> filtered.sortedBy { it.author.lowercase() }
            SortOrder.LAST_READ -> filtered.sortedByDescending { it.lastReadAtEpochMs }
            SortOrder.PROGRESS -> filtered.sortedByDescending { it.progress }
            SortOrder.DATE_ADDED -> filtered.sortedByDescending { it.addedAtEpochMs }
        }
    }

    fun groupedBooks(): Map<String, List<Book>> {
        val list = filteredAndSortedBooks()
        return when (groupBy) {
            GroupBy.NONE -> mapOf("" to list)
            GroupBy.AUTHOR -> list.groupBy { it.author }
            GroupBy.FORMAT -> list.groupBy { it.format.displayName }
            GroupBy.STATUS -> list.groupBy { it.status.name }
        }
    }

    fun openBook(bookId: String) {
        val book = books.firstOrNull { it.id == bookId } ?: return
        activeBookId = bookId
        currentScreen = AppScreen.READER
        focusedParagraphIndex = 0
        readingRulerOffset = 0
        rsvpWordIndex = 0
        rsvpRunning = false
        val now = timeProvider()
        books = books.map {
            if (it.id == bookId) {
                it.copy(
                    lastReadAtEpochMs = now,
                    status = if (it.status == ReadingStatus.UNREAD) ReadingStatus.READING else it.status
                )
            } else it
        }
        readerBridge.dispatch(ReaderCommand.OpenBook(book.id, book.format, "ch:${book.currentChapterIndex}"))
    }

    fun openParallelBook(bookId: String) {
        if (activeBookId == null) {
            openBook(bookId)
            return
        }
        if (activeBookId != bookId) {
            parallelBookId = bookId
            currentScreen = AppScreen.READER
        }
    }

    fun closeParallelBook() {
        parallelBookId = null
    }

    fun backToLibrary() {
        currentScreen = AppScreen.LIBRARY
        rsvpRunning = false
        stopAudioAndTts()
    }

    fun deleteBook(bookId: String) {
        if (activeBookId == bookId) backToLibrary()
        if (parallelBookId == bookId) parallelBookId = null
        books = books.filterNot { it.id == bookId }
        highlights = highlights.filterNot { it.bookId == bookId }
        bookmarks = bookmarks.filterNot { it.bookId == bookId }
        persistLibraryState()
    }

    fun setBookStatus(bookId: String, status: ReadingStatus) {
        books = books.map {
            if (it.id == bookId) {
                val prog = when (status) {
                    ReadingStatus.UNREAD -> 0f
                    ReadingStatus.FINISHED -> 1f
                    ReadingStatus.READING -> it.progress.coerceAtLeast(0.05f)
                }
                it.copy(status = status, progress = prog)
            } else it
        }
        persistLibraryState()
    }

    fun readingStats(): ReadingStats {
        val wordsRead = books.sumOf { b ->
            val totalWords = b.chapters.sumOf { ch -> ch.content.split(Regex("\\s+")).size }
            (totalWords * b.progress).toInt()
        }
        return ReadingStats(
            totalBooks = books.size,
            booksReading = books.count { it.status == ReadingStatus.READING },
            booksFinished = books.count { it.status == ReadingStatus.FINISHED },
            totalHighlights = highlights.size,
            totalBookmarks = bookmarks.size,
            estimatedWordsRead = wordsRead
        )
    }

    fun toggleAudioPlayback(bookId: String) {
        val sameBook = audioState.activeBookId == bookId && audioState.isPlaying && !audioState.isTtsActive
        if (sameBook) {
            audioState = audioState.copy(isPlaying = false)
        } else {
            audioState = audioState.copy(
                activeBookId = bookId,
                isPlaying = true,
                isTtsActive = false
            )
        }
    }

    fun seekAudio(positionMs: Long) {
        audioState = audioState.copy(positionMs = positionMs.coerceIn(0L, audioState.durationMs))
    }

    private fun persistLibraryState() {
        if (!enablePersistence) return
        PlatformBridge.saveStateJson("library_state", exportBackupSummary())
    }

    private fun restoreLibraryState() {
        if (!enablePersistence) return
        val raw = PlatformBridge.loadStateJson("library_state") ?: return
        restoreBackupSummary(raw)
    }

    fun navigateChapter(bookId: String, chapterIndex: Int) {
        val book = books.firstOrNull { it.id == bookId } ?: return
        val clamped = chapterIndex.coerceIn(0, (book.chapters.size - 1).coerceAtLeast(0))
        val progress = if (book.chapters.size <= 1) 1f else (clamped + 1).toFloat() / book.chapters.size.toFloat()
        val newStatus = if (progress >= 0.99f) ReadingStatus.FINISHED else ReadingStatus.READING
        books = books.map {
            if (it.id == bookId) {
                it.copy(
                    currentChapterIndex = clamped,
                    currentPageIndex = 0,
                    progress = progress.coerceIn(0f, 1f),
                    status = newStatus,
                    lastReadAtEpochMs = timeProvider()
                )
            } else it
        }
        focusedParagraphIndex = 0
        readingRulerOffset = 0
        rsvpWordIndex = 0
        readerBridge.dispatch(ReaderCommand.GoToLocation(clamped, 0))
        persistLibraryState()
    }

    fun nextChapter(bookId: String) {
        val book = books.firstOrNull { it.id == bookId } ?: return
        if (book.currentChapterIndex + 1 < book.chapters.size) {
            navigateChapter(bookId, book.currentChapterIndex + 1)
        }
    }

    fun previousChapter(bookId: String) {
        val book = books.firstOrNull { it.id == bookId } ?: return
        if (book.currentChapterIndex > 0) {
            navigateChapter(bookId, book.currentChapterIndex - 1)
        }
    }

    fun tableOfContents(bookId: String): List<TocItem> {
        val book = books.firstOrNull { it.id == bookId } ?: return emptyList()
        val total = book.chapters.size.coerceAtLeast(1)
        return book.chapters.mapIndexed { idx, ch ->
            TocItem(
                chapterIndex = idx,
                title = ch.title,
                progressPercent = (((idx + 1).toFloat() / total) * 100).toInt()
            )
        }
    }

    fun searchInBook(bookId: String, query: String): List<SearchMatch> {
        val book = books.firstOrNull { it.id == bookId } ?: return emptyList()
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val results = mutableListOf<SearchMatch>()
        book.chapters.forEachIndexed { chIdx, chapter ->
            chapter.paragraphs.forEachIndexed { pIdx, paragraph ->
                if (paragraph.lowercase().contains(q)) {
                    results += SearchMatch(
                        bookId = book.id,
                        bookTitle = book.title,
                        chapterIndex = chIdx,
                        chapterTitle = chapter.title,
                        paragraphIndex = pIdx,
                        snippet = paragraph.take(140)
                    )
                }
            }
        }
        return results
    }

    fun addHighlight(
        bookId: String,
        chapterIndex: Int,
        paragraphIndex: Int,
        excerpt: String,
        note: String = "",
        color: HighlightColor = HighlightColor.YELLOW
    ) {
        val id = "hl-${timeProvider()}-${highlights.size}"
        highlights = highlights + Highlight(
            id = id,
            bookId = bookId,
            chapterIndex = chapterIndex,
            paragraphIndex = paragraphIndex,
            excerpt = excerpt.take(240),
            note = note,
            color = color,
            createdAtEpochMs = timeProvider()
        )
        persistLibraryState()
    }

    fun updateHighlightNote(highlightId: String, note: String) {
        highlights = highlights.map { if (it.id == highlightId) it.copy(note = note) else it }
    }

    fun deleteHighlight(highlightId: String) {
        highlights = highlights.filterNot { it.id == highlightId }
    }

    fun addBookmark(bookId: String, chapterIndex: Int, pageIndex: Int, label: String) {
        val id = "bm-${timeProvider()}-${bookmarks.size}"
        bookmarks = bookmarks + Bookmark(
            id = id,
            bookId = bookId,
            chapterIndex = chapterIndex,
            pageIndex = pageIndex,
            label = label,
            createdAtEpochMs = timeProvider()
        )
    }

    fun deleteBookmark(bookmarkId: String) {
        bookmarks = bookmarks.filterNot { it.id == bookmarkId }
    }

    fun createCustomShelf(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val id = "shelf-${timeProvider()}-${shelves.size}"
        shelves = shelves + Shelf(id = id, name = trimmed, isSystem = false)
    }

    fun assignBookToShelf(bookId: String, shelfId: String) {
        books = books.map {
            if (it.id == bookId) {
                val updated = if (shelfId in it.shelfIds) it.shelfIds - shelfId else it.shelfIds + shelfId
                it.copy(shelfIds = updated)
            } else it
        }
    }

    fun updateBookMetadata(bookId: String, title: String, author: String, description: String, isbn: String) {
        books = books.map {
            if (it.id == bookId) {
                it.copy(
                    title = title.ifBlank { it.title },
                    author = author.ifBlank { it.author },
                    description = description,
                    isbn = isbn
                )
            } else it
        }
    }

    fun lookupMetadataCandidates(query: String): List<MetadataCandidate> {
        val clean = query.trim().ifBlank { "Untitled" }
        return listOf(
            MetadataCandidate(
                title = clean,
                author = "Open Library Match",
                description = "Metadata matched from local catalog & Open Library index.",
                isbn = "978-0-14-044913-6",
                source = "Open Library"
            ),
            MetadataCandidate(
                title = "$clean (Annotated Edition)",
                author = "Google Books Match",
                description = "Annotated edition metadata candidate.",
                isbn = "978-0-19-953556-9",
                source = "Google Books"
            )
        )
    }

    fun importFiles(files: List<ImportedFile>) {
        if (files.isEmpty()) return
        val now = timeProvider()
        val parsed = files.mapIndexed { idx, file ->
            TextDocumentParser.parseImportedFile(file, id = "book-$now-$idx", addedAtMs = now)
        }
        books = parsed + books
        statusMessage = "Imported ${parsed.size} file(s)."
    }

    fun clipWebPage(url: String, title: String, rawHtmlOrText: String, isWebNovel: Boolean) {
        val now = timeProvider()
        val clipped = WebCaptureParser.clipWebArticle(
            id = "web-$now",
            url = url,
            title = title,
            rawHtmlOrText = rawHtmlOrText,
            isWebNovel = isWebNovel,
            addedAtMs = now
        )
        books = listOf(clipped) + books
        statusMessage = "Captured '${clipped.title}' (${clipped.chapters.size} chapter(s))."
    }

    fun importDictionaryPack(name: String, rawContent: String) {
        val pack = WebCaptureParser.parseDictionaryPack(
            id = "dict-${timeProvider()}",
            name = name.ifBlank { "Custom Pack" },
            rawContent = rawContent
        )
        dictionaryPacks = dictionaryPacks + pack
        statusMessage = "Loaded dictionary '${pack.name}' (${pack.entries.size} entries)."
    }

    fun lookupWord(word: String): List<DictionaryEntry> {
        val clean = word.trim().lowercase().trim(',', '.', ';', ':', '!', '?', '"', '\'')
        if (clean.isEmpty()) return emptyList()
        return dictionaryPacks.flatMap { pack ->
            pack.entries.filter {
                it.term.lowercase() == clean || it.term.lowercase().startsWith(clean)
            }
        }
    }

    fun setTtsEngine(engine: TtsEngine) {
        audioState = audioState.copy(ttsEngine = engine)
        persistPreferences()
    }

    fun setTtsLanguage(lang: AppLanguage) {
        audioState = audioState.copy(ttsLanguage = lang)
        persistPreferences()
    }

    fun refreshPiperStatus() {
        piperStatus = PlatformBridge.piperStatus()
    }

    fun setupPiper(lang: AppLanguage = audioState.ttsLanguage) {
        PlatformBridge.setupPiper(lang) { updated ->
            piperStatus = updated
            if (updated.lastError == null && updated.isReadyFor(lang)) {
                audioState = audioState.copy(ttsEngine = TtsEngine.PIPER_LOCAL, ttsLanguage = lang)
                persistPreferences()
            }
        }
    }

    fun toggleReadAloud(bookId: String) {
        if (audioState.isPlaying && audioState.isTtsActive && audioState.activeBookId == bookId) {
            stopAudioAndTts()
            return
        }
        val book = books.firstOrNull { it.id == bookId } ?: return
        val chapter = book.chapters.getOrNull(book.currentChapterIndex) ?: return
        if (chapter.paragraphs.isEmpty()) return

        val startIdx = focusedParagraphIndex.coerceIn(0, chapter.paragraphs.lastIndex)
        speakParagraphAt(bookId, startIdx)
    }

    private fun speakParagraphAt(bookId: String, paragraphIndex: Int) {
        val book = books.firstOrNull { it.id == bookId } ?: return
        val chapter = book.chapters.getOrNull(book.currentChapterIndex) ?: return
        val text = chapter.paragraphs.getOrNull(paragraphIndex) ?: run {
            stopAudioAndTts()
            return
        }

        focusedParagraphIndex = paragraphIndex
        readingRulerOffset = paragraphIndex
        audioState = audioState.copy(
            activeBookId = bookId,
            isPlaying = true,
            isTtsActive = true,
            isMediaOverlayActive = false,
            activeCueParagraphIndex = paragraphIndex
        )

        PlatformBridge.speakWithEngine(
            text = text,
            rate = audioState.playbackRate,
            engine = audioState.ttsEngine,
            language = audioState.ttsLanguage
        ) {
            val stillActive = audioState.isPlaying && audioState.isTtsActive && audioState.activeBookId == bookId
            if (stillActive) {
                val nextIdx = paragraphIndex + 1
                if (nextIdx < chapter.paragraphs.size) {
                    speakParagraphAt(bookId, nextIdx)
                } else {
                    stopAudioAndTts()
                }
            }
        }
    }

    fun toggleMediaOverlay(bookId: String) {
        val active = !(audioState.isMediaOverlayActive && audioState.activeBookId == bookId)
        audioState = audioState.copy(
            activeBookId = bookId,
            isPlaying = active,
            isMediaOverlayActive = active,
            isTtsActive = false,
            activeCueParagraphIndex = if (active) focusedParagraphIndex else null
        )
    }

    fun advanceMediaOverlayCue(bookId: String) {
        val book = books.firstOrNull { it.id == bookId } ?: return
        val chapter = book.chapters.getOrNull(book.currentChapterIndex) ?: return
        if (chapter.paragraphs.isEmpty()) return
        val nextIdx = (focusedParagraphIndex + 1) % chapter.paragraphs.size
        focusedParagraphIndex = nextIdx
        audioState = audioState.copy(
            activeCueParagraphIndex = nextIdx,
            positionMs = audioState.positionMs + 4_000L
        )
    }

    fun toggleOfflineAudio(bookId: String) {
        val updated = if (bookId in audioState.offlineCachedBookIds) {
            audioState.offlineCachedBookIds - bookId
        } else {
            audioState.offlineCachedBookIds + bookId
        }
        audioState = audioState.copy(offlineCachedBookIds = updated)
    }

    fun setPlaybackRate(rate: Float) {
        audioState = audioState.copy(playbackRate = rate.coerceIn(0.5f, 2.5f))
    }

    fun stopAudioAndTts() {
        PlatformBridge.stopSpeaking()
        audioState = audioState.copy(
            isPlaying = false,
            isTtsActive = false,
            isMediaOverlayActive = false,
            activeCueParagraphIndex = null
        )
    }

    fun exportMoonPlusForBook(bookId: String): String {
        val book = books.firstOrNull { it.id == bookId } ?: return ""
        val bookHighlights = highlights.filter { it.bookId == bookId }
        return MoonPlusAnnotationCodec.exportHighlights(book.title, bookHighlights)
    }

    fun importMoonPlusForBook(bookId: String, raw: String): Int {
        val imported = MoonPlusAnnotationCodec.importHighlights(bookId, raw)
        if (imported.isNotEmpty()) {
            highlights = highlights + imported
        }
        return imported.size
    }

    fun exportBackupSummary(): String {
        val lines = mutableListOf<String>()
        lines += "READEST_BACKUP_V1"
        lines += "LANGUAGE|${language.code}"
        lines += "REDUCED_MOTION|$reducedMotion"
        lines += "HIGH_CONTRAST|$highContrast"
        shelves.filter { !it.isSystem }.forEach { shelf ->
            lines += "SHELF|${shelf.id}|${shelf.name}"
        }
        books.forEach { b ->
            lines += "BOOK|${b.id}|${b.title.replace("|", " ")}|${b.author.replace("|", " ")}|${b.format.name}|${b.status.name}|${b.progress}|${b.currentChapterIndex}"
        }
        highlights.forEach { h ->
            lines += "HIGHLIGHT|${h.id}|${h.bookId}|${h.chapterIndex}|${h.paragraphIndex}|${h.color.name}|${h.excerpt.replace("|", " ")}|${h.note.replace("|", " ")}"
        }
        return lines.joinToString("\n")
    }

    fun restoreBackupSummary(raw: String): Boolean {
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.firstOrNull() != "READEST_BACKUP_V1") return false

        val restoredShelves = defaultShelves().toMutableList()
        val restoredHighlights = mutableListOf<Highlight>()
        val bookUpdates = mutableMapOf<String, Triple<ReadingStatus, Float, Int>>()

        lines.drop(1).forEach { line ->
            val parts = line.split("|")
            when (parts.firstOrNull()) {
                "LANGUAGE" -> AppLanguage.entries.firstOrNull { it.code == parts.getOrNull(1) }?.let { language = it }
                "REDUCED_MOTION" -> reducedMotion = parts.getOrNull(1)?.toBooleanStrictOrNull() ?: reducedMotion
                "HIGH_CONTRAST" -> highContrast = parts.getOrNull(1)?.toBooleanStrictOrNull() ?: highContrast
                "SHELF" -> if (parts.size >= 3) {
                    restoredShelves += Shelf(id = parts[1], name = parts[2], isSystem = false)
                }
                "BOOK" -> if (parts.size >= 8) {
                    val status = ReadingStatus.entries.firstOrNull { it.name == parts[5] } ?: ReadingStatus.UNREAD
                    val prog = parts[6].toFloatOrNull() ?: 0f
                    val chIdx = parts[7].toIntOrNull() ?: 0
                    bookUpdates[parts[1]] = Triple(status, prog, chIdx)
                }
                "HIGHLIGHT" -> if (parts.size >= 8) {
                    val color = HighlightColor.entries.firstOrNull { it.name == parts[5] } ?: HighlightColor.YELLOW
                    restoredHighlights += Highlight(
                        id = parts[1],
                        bookId = parts[2],
                        chapterIndex = parts[3].toIntOrNull() ?: 0,
                        paragraphIndex = parts[4].toIntOrNull() ?: 0,
                        color = color,
                        excerpt = parts[6],
                        note = parts[7]
                    )
                }
            }
        }

        shelves = restoredShelves.distinctBy { it.id }
        if (restoredHighlights.isNotEmpty()) highlights = restoredHighlights
        books = books.map { b ->
            val upd = bookUpdates[b.id]
            if (upd != null) b.copy(status = upd.first, progress = upd.second, currentChapterIndex = upd.third) else b
        }
        persistPreferences()
        return true
    }

    private fun persistPreferences() {
        if (!enablePersistence) return
        val prefs = "lang=${language.code};reducedMotion=$reducedMotion;highContrast=$highContrast;" +
            "nightMode=$isNightMode;invertPdf=$invertPdfInNightMode;" +
            "bgPreset=${backgroundPreset.name};bgAlpha=$backgroundOverlayAlpha;" +
            "ttsEngine=${audioState.ttsEngine.id};ttsLang=${audioState.ttsLanguage.code}"
        PlatformBridge.saveStateJson("prefs", prefs)
    }

    private fun restorePersistedSettings() {
        if (!enablePersistence) return
        val raw = PlatformBridge.loadStateJson("prefs") ?: return
        raw.split(";").forEach { pair ->
            val kv = pair.split("=", limit = 2)
            if (kv.size == 2) {
                when (kv[0]) {
                    "lang" -> AppLanguage.entries.firstOrNull { it.code == kv[1] }?.let { language = it }
                    "reducedMotion" -> reducedMotion = kv[1].toBooleanStrictOrNull() ?: false
                    "highContrast" -> highContrast = kv[1].toBooleanStrictOrNull() ?: false
                    "nightMode" -> isNightMode = kv[1].toBooleanStrictOrNull() ?: false
                    "invertPdf" -> invertPdfInNightMode = kv[1].toBooleanStrictOrNull() ?: true
                    "bgPreset" -> AppBackgroundPreset.entries.firstOrNull { it.name == kv[1] }?.let { backgroundPreset = it }
                    "bgAlpha" -> kv[1].toFloatOrNull()?.let { backgroundOverlayAlpha = it.coerceIn(0.15f, 0.92f) }
                    "ttsEngine" -> TtsEngine.entries.firstOrNull { it.id == kv[1] }?.let {
                        audioState = audioState.copy(ttsEngine = it)
                    }
                    "ttsLang" -> AppLanguage.entries.firstOrNull { it.code == kv[1] }?.let {
                        audioState = audioState.copy(ttsLanguage = it)
                    }
                }
            }
        }
    }

    private fun defaultShelves(): List<Shelf> = listOf(
        Shelf(id = "all", name = "All", isSystem = true),
        Shelf(id = "reading", name = "Reading", isSystem = true, statusFilter = ReadingStatus.READING),
        Shelf(id = "finished", name = "Finished", isSystem = true, statusFilter = ReadingStatus.FINISHED),
        Shelf(id = "audiobooks", name = "Audiobooks", isSystem = true, formatFilter = setOf(BookFormat.AUDIOBOOK)),
        Shelf(id = "podcasts", name = "Podcasts", isSystem = true, formatFilter = setOf(BookFormat.PODCAST))
    )

    private fun defaultDictionaryPacks(): List<DictionaryPack> = listOf(
        DictionaryPack(
            id = "builtin-en",
            name = "Readest Core English",
            format = "Built-in",
            entries = listOf(
                DictionaryEntry("epistemology", "/ɪˌpɪstɪˈmɒlədʒi/", "noun", "The theory of knowledge, especially with regard to its methods, validity, and scope.", "Readest Core English"),
                DictionaryEntry("typography", "/taɪˈpɒɡrəfi/", "noun", "The style and appearance of printed matter; the art of arranging type.", "Readest Core English"),
                DictionaryEntry("multimodal", "/ˌmʌltɪˈməʊdl/", "adj", "Characterized by several different modes of activity or occurrence.", "Readest Core English"),
                DictionaryEntry("kotlin", "/ˈkɒtlɪn/", "noun", "A cross-platform, statically typed programming language targeting JVM, Wasm, and Native.", "Readest Core English"),
                DictionaryEntry("reading", "/ˈriːdɪŋ/", "noun", "The cognitive process of decoding symbols to derive meaning.", "Readest Core English")
            )
        )
    )

    private fun createStarterBooks(now: Long): List<Book> = listOf(
        Book(
            id = "sample-epub-1",
            title = "The Art of Multiplatform Reading",
            author = "Readest Editorial",
            format = BookFormat.EPUB,
            status = ReadingStatus.READING,
            progress = 0.35f,
            addedAtEpochMs = now - 86_400_000L,
            lastReadAtEpochMs = now - 3_600_000L,
            description = "A starter EPUB demonstrating paginated reading, code highlighting, focus modes, and annotations.",
            pairedAudioBookId = "sample-audio-1",
            chapters = listOf(
                Chapter(
                    id = "ch-1",
                    title = "1. Typography & Focus",
                    content = "Good typography disappears so the reader can focus on ideas. Adjust font size, line height, margins, or enable E-Ink mode for distraction-free clarity.\n\nUse the Reading Ruler or Paragraph Focus mode when studying dense technical prose or switching between parallel texts."
                ),
                Chapter(
                    id = "ch-2",
                    title = "2. Code & Technical Prose",
                    content = "Technical books often mix narrative explanations with code snippets.\n\n```kotlin\nfun renderPage(chapter: Chapter, mode: ReadingMode) {\n    println(\"Rendering \${chapter.title} in \$mode\")\n}\n```\n\nReadest highlights fenced code blocks automatically so syntax remains legible in Light, Dark, Sepia, and E-Ink themes."
                ),
                Chapter(
                    id = "ch-3",
                    title = "3. Speed Reading & Audio",
                    content = "Switch to RSVP (Rapid Serial Visual Presentation) to read word-by-word at your preferred WPM, or activate Read Aloud and EPUB 3 Media Overlays for synchronized audio narration."
                )
            ),
            isSample = true
        ),
        Book(
            id = "sample-md-2",
            title = "Kotlin & Compose Architecture Notes",
            author = "Ada Lovelace",
            format = BookFormat.MARKDOWN,
            status = ReadingStatus.UNREAD,
            progress = 0f,
            addedAtEpochMs = now - 43_200_000L,
            description = "Markdown technical guide with multi-chapter navigation.",
            chapters = listOf(
                Chapter(
                    id = "md-1",
                    title = "Shared Domain Layer",
                    content = "Keeping domain models, document parsers, and state management in commonMain allows identical behavior across Windows Desktop (JVM) and Web/PWA (Wasm)."
                ),
                Chapter(
                    id = "md-2",
                    title = "Platform Bridges",
                    content = "Platform-specific capabilities—such as Windows folder scanning, CLI file opening, browser localStorage, and Web Speech TTS—are isolated behind expect/actual boundaries."
                )
            ),
            isSample = true
        ),
        Book(
            id = "sample-ar-3",
            title = "مقدمة في القراءة الرقمية",
            author = "طارق المنصور",
            format = BookFormat.EPUB,
            status = ReadingStatus.READING,
            progress = 0.5f,
            language = "ar",
            addedAtEpochMs = now - 20_000_000L,
            lastReadAtEpochMs = now - 7_200_000L,
            description = "كتاب تجريبي يدعم القراءة من اليمين إلى اليسار.",
            chapters = listOf(
                Chapter(
                    id = "ar-1",
                    title = "الفصل الأول: القراءة المريحة",
                    content = "تدعم واجهة ريدست القراءة باللغة العربية مع محاذاة النص من اليمين إلى اليسار والتحكم الكامل في حجم الخط والتباعد.\n\nيمكنك إضافة التظليلات والملاحظات وحفظ الإشارات المرجعية بسهولة."
                )
            ),
            isSample = true
        ),
        Book(
            id = "sample-audio-1",
            title = "The Art of Multiplatform Reading (Audiobook)",
            author = "Readest Editorial",
            format = BookFormat.AUDIOBOOK,
            status = ReadingStatus.READING,
            progress = 0.2f,
            addedAtEpochMs = now - 10_000_000L,
            description = "Paired DRM-free M4B audiobook for Readest starter book.",
            chapters = listOf(
                Chapter(
                    id = "aud-1",
                    title = "Track 1 — Typography & Focus",
                    content = "Audiobook track paired with 'The Art of Multiplatform Reading'. Use playback speed and offline caching controls in the audio bar."
                )
            ),
            isSample = true
        ),
        Book(
            id = "sample-pod-1",
            title = "Kotlin Multiplatform Weekly #42",
            author = "Compose Cast",
            format = BookFormat.PODCAST,
            status = ReadingStatus.UNREAD,
            progress = 0f,
            addedAtEpochMs = now - 5_000_000L,
            description = "Podcast episode discussing Compose for Wasm and Windows Desktop.",
            chapters = listOf(
                Chapter(
                    id = "pod-1",
                    title = "Episode 42: Wasm & Desktop",
                    content = "Show notes: Exploring PWA service workers, ReaderBridge contracts, and Windows file associations."
                )
            ),
            isSample = true
        )
    )
}
