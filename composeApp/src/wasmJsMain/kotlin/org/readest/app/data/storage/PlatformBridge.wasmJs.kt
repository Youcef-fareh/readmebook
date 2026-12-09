package org.readest.app.data.storage

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Image
import org.readest.app.domain.model.ImportedFile
import org.readest.app.domain.model.PiperSetupStatus
import org.readest.app.domain.model.ReaderBridge
import org.readest.app.domain.model.ReaderCommand
import org.readest.app.domain.model.ReaderEvent
import org.readest.app.domain.model.TtsEngine
import org.readest.app.i18n.AppLanguage

private fun jsNowMs(): Double = js("Date.now()")

private fun jsSaveLocalStorage(key: String, value: String): Boolean =
    js("(() => { try { window.localStorage.setItem(key, value); return true; } catch (e) { return false; } })()")

private fun jsLoadLocalStorage(key: String): String? =
    js("(() => { try { return window.localStorage.getItem(key); } catch (e) { return null; } })()")

private fun jsSpeakWithLang(text: String, rate: Double, langCode: String, onDone: () -> Unit): Unit =
    js("(() => { if ('speechSynthesis' in window) { window.speechSynthesis.cancel(); const u = new SpeechSynthesisUtterance(text); u.rate = rate; u.lang = langCode; u.onend = () => onDone(); window.speechSynthesis.speak(u); } else { onDone(); } })()")

private fun jsStopSpeak(): Unit =
    js("(() => { if ('speechSynthesis' in window) { window.speechSynthesis.cancel(); } })()")

private fun jsDispatchReaderBridge(cmdType: String, payload: String): Boolean =
    js("(() => { return window.readestBridge ? Boolean(window.readestBridge.dispatch(cmdType, payload)) : false; })()")

private fun jsPickImageBase64(callback: (String) -> Unit): Unit = js(
    """(() => {
        const input = document.createElement('input');
        input.type = 'file';
        input.accept = 'image/*';
        input.onchange = () => {
            const file = input.files && input.files[0];
            if (!file) return;
            const reader = new FileReader();
            reader.onload = () => {
                const res = String(reader.result || '');
                const b64 = res.includes(',') ? res.split(',')[1] : res;
                try { window.localStorage.setItem('readest_bg_image_b64', b64); } catch (e) {}
                callback(b64);
            };
            reader.readAsDataURL(file);
        };
        input.click();
    })()"""
)

private fun jsLoadSavedImageBase64(): String? =
    js("(() => { try { return window.localStorage.getItem('readest_bg_image_b64'); } catch (e) { return null; } })()")

private fun jsClearSavedImageBase64(): Unit =
    js("(() => { try { window.localStorage.removeItem('readest_bg_image_b64'); } catch (e) {} })()")

private fun jsPickTextFile(callback: (String, String) -> Unit): Unit = js(
    """(() => {
        const input = document.createElement('input');
        input.type = 'file';
        input.accept = '.txt,.md,.html,.htm,.fb2,.epub,.pdf,.mobi,.azw3,.cbz,.json';
        input.onchange = () => {
            const file = input.files && input.files[0];
            if (!file) return;
            const reader = new FileReader();
            reader.onload = () => callback(file.name, String(reader.result || ''));
            reader.readAsText(file);
        };
        input.click();
    })()"""
)

actual object PlatformBridge {

    actual fun capabilities(): PlatformCapabilities = PlatformCapabilities(
        platformName = "Web / PWA (Kotlin/Wasm)",
        supportsFolderScan = false,
        supportsInPlaceStorage = false,
        storageQuotaNote = "Browser localStorage/IndexedDB quota applies; use Backup Export for long-term safety."
    )

    actual fun currentTimeMillis(): Long = jsNowMs().toLong()

    actual fun saveStateJson(key: String, json: String): Boolean =
        jsSaveLocalStorage("readest_$key", json)

    actual fun loadStateJson(key: String): String? =
        jsLoadLocalStorage("readest_$key")

    actual fun pickBookFiles(onPicked: (List<ImportedFile>) -> Unit) {
        jsPickTextFile { name, content ->
            val ext = name.substringAfterLast('.', "txt").lowercase()
            onPicked(
                listOf(
                    ImportedFile(
                        name = name,
                        extension = ext,
                        path = null,
                        bytes = content.encodeToByteArray()
                    )
                )
            )
        }
    }

    actual fun pickBackgroundImage(onPicked: (ByteArray?) -> Unit) {
        jsPickImageBase64 { b64 ->
            onPicked(decodeBase64(b64))
        }
    }

    actual fun loadSavedBackgroundImage(): ByteArray? =
        jsLoadSavedImageBase64()?.let { decodeBase64(it) }

    actual fun clearSavedBackgroundImage() {
        jsClearSavedImageBase64()
    }

    actual fun decodeImageBitmap(bytes: ByteArray): ImageBitmap? =
        runCatching { Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()

    actual fun scanFolderForBooks(onScanned: (List<ImportedFile>) -> Unit) {
        onScanned(emptyList())
    }

    actual fun loadInitialCliFile(): ImportedFile? = null

    actual fun speakText(text: String, rate: Float) {
        jsSpeakWithLang(text.take(800), rate.toDouble(), "en-US") {}
    }

    actual fun speakWithEngine(
        text: String,
        rate: Float,
        engine: TtsEngine,
        language: AppLanguage,
        onComplete: () -> Unit
    ) {
        val locale = when (language) {
            AppLanguage.EN -> "en-US"
            AppLanguage.AR -> "ar-SA"
            AppLanguage.FR -> "fr-FR"
        }
        jsSpeakWithLang(text.take(800), rate.toDouble(), locale, onComplete)
    }

    actual fun piperStatus(): PiperSetupStatus = PiperSetupStatus(
        supportedOnPlatform = false,
        statusText = "Local Piper binary runs on Windows Desktop; Web uses browser SpeechSynthesis."
    )

    actual fun setupPiper(language: AppLanguage, onStatusUpdate: (PiperSetupStatus) -> Unit) {
        onStatusUpdate(piperStatus())
    }

    actual fun stopSpeaking() {
        jsStopSpeak()
    }

    actual fun createReaderBridge(): ReaderBridge = object : ReaderBridge {
        override val engineName: String = "Browser JS ReaderBridge (foliate-js / PDF.js)"
        override val supportsExternalRenderer: Boolean = true
        private val events = mutableListOf<ReaderEvent>()

        override fun dispatch(command: ReaderCommand): Boolean {
            val (type, payload) = when (command) {
                is ReaderCommand.OpenBook -> "OPEN_BOOK" to "${command.bookId}:${command.format.extension}"
                is ReaderCommand.GoToLocation -> "GO_TO" to "${command.chapterIndex}:${command.pageIndex}"
                is ReaderCommand.ApplySettings -> "APPLY_SETTINGS" to "${command.settings.fontSizeSp}:${command.settings.themeMode.name}:${command.settings.invertPdfInNightMode}"
                is ReaderCommand.SearchText -> "SEARCH" to command.query
                ReaderCommand.NextPage -> "NEXT_PAGE" to ""
                ReaderCommand.PreviousPage -> "PREV_PAGE" to ""
            }
            val dispatched = jsDispatchReaderBridge(type, payload)
            if (command is ReaderCommand.OpenBook) {
                events += ReaderEvent.BookLoaded(command.bookId, 1)
            }
            return dispatched
        }

        override fun pollEvents(): List<ReaderEvent> {
            val copy = events.toList()
            events.clear()
            return copy
        }
    }

    private fun decodeBase64(input: String): ByteArray? {
        val clean = input.trim().filter { !it.isWhitespace() }
        if (clean.isEmpty()) return null
        val table = IntArray(128) { -1 }
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        for (i in chars.indices) table[chars[i].code] = i
        val out = ArrayList<Byte>((clean.length * 3) / 4)
        var buf = 0
        var bits = 0
        for (ch in clean) {
            if (ch == '=') break
            val code = ch.code
            val val6 = if (code < 128) table[code] else -1
            if (val6 < 0) continue
            buf = (buf shl 6) or val6
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.add(((buf shr bits) and 0xFF).toByte())
            }
        }
        return ByteArray(out.size) { out[it] }
    }
}
