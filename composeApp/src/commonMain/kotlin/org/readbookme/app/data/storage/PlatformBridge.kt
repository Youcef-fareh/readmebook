package org.readbookme.app.data.storage

import androidx.compose.ui.graphics.ImageBitmap
import org.readbookme.app.domain.model.Book
import org.readbookme.app.domain.model.ImportedFile
import org.readbookme.app.domain.model.PiperSetupStatus
import org.readbookme.app.domain.model.ReaderBridge
import org.readbookme.app.domain.model.TtsEngine
import org.readbookme.app.i18n.AppLanguage

data class PlatformCapabilities(
    val platformName: String,
    val supportsFolderScan: Boolean,
    val supportsInPlaceStorage: Boolean,
    val storageQuotaNote: String
)

expect object PlatformBridge {
    fun capabilities(): PlatformCapabilities
    fun currentTimeMillis(): Long
    fun saveStateJson(key: String, json: String): Boolean
    fun loadStateJson(key: String): String?
    fun appendLogLine(line: String)
    fun readLogFile(): String?
    fun clearLogFile()
    fun logDirectoryPath(): String
    fun pickBookFiles(onPicked: (List<ImportedFile>) -> Unit)
    fun parseBookFile(file: ImportedFile, id: String, addedAtMs: Long, onResult: (Result<Book>) -> Unit)
    fun renderPdfPageBitmap(book: Book, pageIndex: Int): ImageBitmap?
    fun openPdfReader(book: Book, onClose: () -> Unit): Boolean
    fun pickBackgroundImage(onPicked: (ByteArray?) -> Unit)
    fun loadSavedBackgroundImage(): ByteArray?
    fun clearSavedBackgroundImage()
    fun decodeImageBitmap(bytes: ByteArray): ImageBitmap?
    fun scanFolderForBooks(onScanned: (List<ImportedFile>) -> Unit)
    fun loadInitialCliFile(): ImportedFile?
    fun speakText(text: String, rate: Float)
    fun speakWithEngine(
        text: String,
        rate: Float,
        engine: TtsEngine,
        language: AppLanguage,
        onComplete: () -> Unit
    )
    fun piperStatus(): PiperSetupStatus
    fun setupPiper(language: AppLanguage, onStatusUpdate: (PiperSetupStatus) -> Unit)
    fun stopSpeaking()
    fun createReaderBridge(): ReaderBridge
}
