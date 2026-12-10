package org.readbookme.app.domain.model

/**
 * Narrow, typed bridge contract between shared Kotlin logic and platform JS/WebView renderers
 * (such as foliate-js and PDF.js on Web/Wasm or an embedded WebView on Windows).
 */
sealed interface ReaderCommand {
    data class OpenBook(val bookId: String, val format: BookFormat, val location: String?) : ReaderCommand
    data class GoToLocation(val chapterIndex: Int, val pageIndex: Int) : ReaderCommand
    data class ApplySettings(val settings: BookSettings) : ReaderCommand
    data class SearchText(val query: String) : ReaderCommand
    data object NextPage : ReaderCommand
    data object PreviousPage : ReaderCommand
}

sealed interface ReaderEvent {
    data class BookLoaded(val bookId: String, val chapterCount: Int) : ReaderEvent
    data class Relocated(val bookId: String, val chapterIndex: Int, val pageIndex: Int, val progress: Float) : ReaderEvent
    data class TextSelected(val bookId: String, val chapterIndex: Int, val paragraphIndex: Int, val text: String) : ReaderEvent
    data class RendererError(val bookId: String, val message: String) : ReaderEvent
}

interface ReaderBridge {
    val engineName: String
    val supportsExternalRenderer: Boolean
    fun dispatch(command: ReaderCommand): Boolean
    fun pollEvents(): List<ReaderEvent>
}
