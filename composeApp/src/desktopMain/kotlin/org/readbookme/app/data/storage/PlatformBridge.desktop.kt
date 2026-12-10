package org.readbookme.app.data.storage

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Image
import org.readbookme.app.domain.model.Book
import org.readbookme.app.domain.model.ImportedFile
import org.readbookme.app.domain.model.PiperSetupStatus
import org.readbookme.app.domain.model.ReaderBridge
import org.readbookme.app.domain.model.ReaderCommand
import org.readbookme.app.domain.model.ReaderEvent
import org.readbookme.app.domain.model.TtsEngine
import org.readbookme.app.i18n.AppLanguage
import org.readbookme.app.logging.AppLogger
import org.readbookme.app.parser.DesktopDocumentParser
import org.readbookme.app.tts.PiperTtsManager
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import javax.swing.JFileChooser
import javax.swing.SwingUtilities

object DesktopLaunchArgs {
    var initialFilePath: String? = null
}

private val SUPPORTED_EXTENSIONS = setOf(
    "epub", "pdf", "mobi", "kf8", "azw3", "fb2", "cbz", "txt", "html", "htm", "md", "markdown", "mp3", "m4b", "m4a"
)

actual object PlatformBridge {

    private fun appDataDir(): File {
        val localAppData = System.getenv("LOCALAPPDATA")
        val base = if (!localAppData.isNullOrBlank()) File(localAppData) else File(System.getProperty("user.home"), ".readbookme")
        val dir = File(base, "ReadBookMe")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    actual fun capabilities(): PlatformCapabilities = PlatformCapabilities(
        platformName = "Windows Desktop (JVM)",
        supportsFolderScan = true,
        supportsInPlaceStorage = true,
        storageQuotaNote = "Local storage at ${appDataDir().absolutePath}; in-place file paths preserved."
    )

    actual fun currentTimeMillis(): Long = System.currentTimeMillis()

    actual fun saveStateJson(key: String, json: String): Boolean {
        return try {
            val file = File(appDataDir(), "$key.json")
            file.writeText(json, Charsets.UTF_8)
            true
        } catch (t: Throwable) {
            AppLogger.error("Storage", "Failed saving $key state", t)
            false
        }
    }

    actual fun loadStateJson(key: String): String? {
        return try {
            val file = File(appDataDir(), "$key.json")
            if (file.exists()) file.readText(Charsets.UTF_8) else null
        } catch (t: Throwable) {
            AppLogger.error("Storage", "Failed loading $key state", t)
            null
        }
    }

    private fun logFile(): File {
        val logsDir = File(appDataDir(), "logs")
        if (!logsDir.exists()) logsDir.mkdirs()
        return File(logsDir, "app.log")
    }

    actual fun appendLogLine(line: String) {
        runCatching {
            val f = logFile()
            if (f.exists() && f.length() > 512 * 1024L) {
                val tail = f.readLines(Charsets.UTF_8).takeLast(150).joinToString("\n")
                f.writeText("$tail\n", Charsets.UTF_8)
            }
            f.appendText("$line\n", Charsets.UTF_8)
        }.onFailure {
            System.err.println("ReadBookMe could not write its application log: ${it.message}")
        }
    }

    actual fun readLogFile(): String? =
        runCatching {
            val f = logFile()
            if (f.exists()) f.readText(Charsets.UTF_8) else null
        }.onFailure {
            System.err.println("ReadBookMe could not read its application log: ${it.message}")
        }.getOrNull()

    actual fun clearLogFile() {
        runCatching { logFile().writeText("", Charsets.UTF_8) }
    }

    actual fun logDirectoryPath(): String = logFile().absolutePath

    actual fun pickBookFiles(onPicked: (List<ImportedFile>) -> Unit) {
        SwingUtilities.invokeLater {
            val dialog = FileDialog(null as Frame?, "Import Books", FileDialog.LOAD).apply {
                isMultipleMode = true
                isVisible = true
            }
            val files = dialog.files?.toList().orEmpty()
            val imported = files.mapNotNull { readSupportedFile(it) }
            onPicked(imported)
        }
    }

    actual fun parseBookFile(file: ImportedFile, id: String, addedAtMs: Long, onResult: (Result<Book>) -> Unit) {
        onResult(runCatching { DesktopDocumentParser.parseBookFile(file, id, addedAtMs) })
    }

    actual fun renderPdfPageBitmap(book: Book, pageIndex: Int): ImageBitmap? =
        DesktopDocumentParser.renderPdfPageBitmap(book, pageIndex)

    actual fun openPdfReader(book: Book, onClose: () -> Unit): Boolean = false

    actual fun pickBackgroundImage(onPicked: (ByteArray?) -> Unit) {
        SwingUtilities.invokeLater {
            val dialog = FileDialog(null as Frame?, "Choose Background Picture", FileDialog.LOAD).apply {
                setFilenameFilter { _, name ->
                    val ext = name.substringAfterLast('.', "").lowercase()
                    ext in setOf("png", "jpg", "jpeg", "webp", "bmp")
                }
                isVisible = true
            }
            val selected = dialog.files?.firstOrNull()
            if (selected != null && selected.exists()) {
                val bytes = runCatching { selected.readBytes() }.getOrNull()
                if (bytes != null) {
                    runCatching { File(appDataDir(), "background.img").writeBytes(bytes) }
                }
                onPicked(bytes)
            } else {
                onPicked(null)
            }
        }
    }

    actual fun loadSavedBackgroundImage(): ByteArray? =
        runCatching {
            val f = File(appDataDir(), "background.img")
            if (f.exists() && f.length() > 0L) f.readBytes() else null
        }.getOrNull()

    actual fun clearSavedBackgroundImage() {
        runCatching { File(appDataDir(), "background.img").delete() }
    }

    actual fun decodeImageBitmap(bytes: ByteArray): ImageBitmap? =
        runCatching { Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()

    actual fun scanFolderForBooks(onScanned: (List<ImportedFile>) -> Unit) {
        SwingUtilities.invokeLater {
            val chooser = JFileChooser().apply {
                dialogTitle = "Scan Folder for Books"
                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            }
            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                val root = chooser.selectedFile
                val found = root.walkTopDown()
                    .maxDepth(4)
                    .filter { it.isFile && it.extension.lowercase() in SUPPORTED_EXTENSIONS }
                    .take(100)
                    .mapNotNull { readSupportedFile(it) }
                    .toList()
                onScanned(found)
            } else {
                onScanned(emptyList())
            }
        }
    }

    actual fun loadInitialCliFile(): ImportedFile? {
        val path = DesktopLaunchArgs.initialFilePath ?: return null
        val file = File(path)
        return if (file.exists() && file.isFile) readSupportedFile(file) else null
    }

    private val piperManager by lazy { PiperTtsManager(appDataDir()) }

    actual fun speakText(text: String, rate: Float) {
        piperManager.speakWithWindowsSapi(text, rate) {}
    }

    actual fun speakWithEngine(
        text: String,
        rate: Float,
        engine: TtsEngine,
        language: AppLanguage,
        onComplete: () -> Unit
    ) {
        when (engine) {
            TtsEngine.PIPER_LOCAL -> piperManager.speakWithPiper(text, rate, language, onComplete)
            TtsEngine.WINDOWS_SAPI -> piperManager.speakWithWindowsSapi(text, rate, onComplete)
        }
    }

    actual fun piperStatus(): PiperSetupStatus = piperManager.status()

    actual fun setupPiper(language: AppLanguage, onStatusUpdate: (PiperSetupStatus) -> Unit) {
        piperManager.downloadAndConfigure(language, onStatusUpdate)
    }

    actual fun stopSpeaking() {
        piperManager.stop()
    }

    actual fun createReaderBridge(): ReaderBridge = object : ReaderBridge {
        override val engineName: String = "Desktop Compose + WebView2 Bridge"
        override val supportsExternalRenderer: Boolean = true
        private val pendingEvents = mutableListOf<ReaderEvent>()

        override fun dispatch(command: ReaderCommand): Boolean {
            if (command is ReaderCommand.OpenBook) {
                pendingEvents += ReaderEvent.BookLoaded(command.bookId, 1)
            }
            return true
        }

        override fun pollEvents(): List<ReaderEvent> {
            val copy = pendingEvents.toList()
            pendingEvents.clear()
            return copy
        }
    }

    private fun readSupportedFile(file: File): ImportedFile? {
        return try {
            ImportedFile(
                name = file.name,
                extension = file.extension.lowercase(),
                path = file.absolutePath,
                bytes = file.readBytes()
            )
        } catch (t: Throwable) {
            AppLogger.error("Import", "Failed reading ${file.absolutePath}", t)
            null
        }
    }
}
