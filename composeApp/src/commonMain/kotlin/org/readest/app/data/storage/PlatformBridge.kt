package org.readest.app.data.storage

import androidx.compose.ui.graphics.ImageBitmap
import org.readest.app.domain.model.ImportedFile
import org.readest.app.domain.model.PiperSetupStatus
import org.readest.app.domain.model.ReaderBridge
import org.readest.app.domain.model.TtsEngine
import org.readest.app.i18n.AppLanguage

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
    fun pickBookFiles(onPicked: (List<ImportedFile>) -> Unit)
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
