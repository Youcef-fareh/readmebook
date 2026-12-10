package org.readbookme.app.data.storage

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Image
import org.readbookme.app.domain.model.Book
import org.readbookme.app.domain.model.BookFormat
import org.readbookme.app.domain.model.Chapter
import org.readbookme.app.domain.model.ImportedFile
import org.readbookme.app.domain.model.PiperSetupStatus
import org.readbookme.app.domain.model.ReaderBridge
import org.readbookme.app.domain.model.ReaderCommand
import org.readbookme.app.domain.model.ReaderEvent
import org.readbookme.app.domain.model.TtsEngine
import org.readbookme.app.domain.parser.TextDocumentParser
import org.readbookme.app.i18n.AppLanguage

private fun jsNowMs(): Double = js("Date.now()")

private fun jsSaveLocalStorage(key: String, value: String): Boolean =
    js("(() => { try { window.localStorage.setItem(key, value); return true; } catch (e) { console.error('[ReadBookMe] localStorage write failed for ' + key, e); return false; } })()")

private fun jsLoadLocalStorage(key: String): String? =
    js("(() => { try { return window.localStorage.getItem(key); } catch (e) { console.error('[ReadBookMe] localStorage read failed for ' + key, e); return null; } })()")

private fun jsSpeakWithLang(text: String, rate: Double, langCode: String, onDone: () -> Unit): Unit =
    js("(() => { if ('speechSynthesis' in window) { window.speechSynthesis.cancel(); const u = new SpeechSynthesisUtterance(text); u.rate = rate; u.lang = langCode; u.onend = () => onDone(); window.speechSynthesis.speak(u); } else { onDone(); } })()")

private fun jsStopSpeak(): Unit =
    js("(() => { if ('speechSynthesis' in window) { window.speechSynthesis.cancel(); } })()")

private fun jsDispatchReaderBridge(cmdType: String, payload: String): Boolean =
    js("(() => { return window.readbookmeBridge ? Boolean(window.readbookmeBridge.dispatch(cmdType, payload)) : false; })()")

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
                try { window.localStorage.setItem('readbookme_bg_image_b64', b64); } catch (e) {}
                callback(b64);
            };
            reader.readAsDataURL(file);
        };
        input.click();
    })()"""
)

private fun jsParseEpub(
    base64: String,
    onMetadata: (String, String, String, String, String) -> Unit,
    onChapter: (String, String) -> Unit,
    onComplete: () -> Unit,
    onFailure: (String) -> Unit
): Unit = js(
    """(() => {
        const fail = (error) => onFailure(error && error.message ? error.message : String(error));
        (async () => {
            const binary = atob(base64);
            const bytes = Uint8Array.from(binary, ch => ch.charCodeAt(0));
            const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
            let eocd = -1;
            for (let offset = bytes.length - 22; offset >= Math.max(0, bytes.length - 65557); offset--) {
                if (view.getUint32(offset, true) === 0x06054b50) {
                    eocd = offset;
                    break;
                }
            }
            if (eocd < 0) throw new Error("EPUB ZIP directory is missing.");

            const entryCount = view.getUint16(eocd + 10, true);
            let directoryOffset = view.getUint32(eocd + 16, true);
            const utf8 = new TextDecoder("utf-8");
            const entries = new Map();
            for (let index = 0; index < entryCount; index++) {
                if (view.getUint32(directoryOffset, true) !== 0x02014b50) {
                    throw new Error("EPUB ZIP directory is invalid.");
                }
                const method = view.getUint16(directoryOffset + 10, true);
                const compressedSize = view.getUint32(directoryOffset + 20, true);
                const nameLength = view.getUint16(directoryOffset + 28, true);
                const extraLength = view.getUint16(directoryOffset + 30, true);
                const commentLength = view.getUint16(directoryOffset + 32, true);
                const localOffset = view.getUint32(directoryOffset + 42, true);
                const nameStart = directoryOffset + 46;
                const name = utf8.decode(bytes.subarray(nameStart, nameStart + nameLength)).replace(/\\/g, "/");
                entries.set(name, { method, compressedSize, localOffset });
                directoryOffset = nameStart + nameLength + extraLength + commentLength;
            }

            const readEntry = async (name) => {
                const entry = entries.get(name);
                if (!entry) return null;
                const local = entry.localOffset;
                if (view.getUint32(local, true) !== 0x04034b50) {
                    throw new Error("Invalid EPUB entry: " + name);
                }
                const dataStart = local + 30 + view.getUint16(local + 26, true) + view.getUint16(local + 28, true);
                const compressed = bytes.subarray(dataStart, dataStart + entry.compressedSize);
                if (entry.method === 0) return compressed;
                if (entry.method !== 8 || typeof DecompressionStream === "undefined") {
                    throw new Error("This browser cannot decompress EPUB entry: " + name);
                }
                const stream = new Blob([compressed]).stream().pipeThrough(new DecompressionStream("deflate-raw"));
                return new Uint8Array(await new Response(stream).arrayBuffer());
            };

            const normalizePath = (path) => {
                const parts = [];
                for (const part of path.replace(/\\/g, "/").split("/")) {
                    if (!part || part === ".") continue;
                    if (part === "..") parts.pop();
                    else parts.push(part);
                }
                return parts.join("/");
            };
            const resolvePath = (base, href) => {
                let clean = href.split("#")[0].split("?")[0];
                try { clean = decodeURIComponent(clean); } catch (_) {}
                return normalizePath((base ? base + "/" : "") + clean);
            };
            const containerBytes = await readEntry("META-INF/container.xml");
            if (!containerBytes) throw new Error("EPUB is missing META-INF/container.xml.");
            const container = new DOMParser().parseFromString(utf8.decode(containerBytes), "application/xml");
            const rootfile = container.getElementsByTagName("rootfile")[0];
            const opfPath = rootfile && rootfile.getAttribute("full-path");
            if (!opfPath) throw new Error("EPUB package document path is missing.");
            const opfBytes = await readEntry(opfPath);
            if (!opfBytes) throw new Error("EPUB package document could not be read.");
            const opf = new DOMParser().parseFromString(utf8.decode(opfBytes), "application/xml");
            if (opf.getElementsByTagName("parsererror").length) throw new Error("EPUB package document is invalid XML.");
            const localElements = (root, localName) =>
                Array.from(root.getElementsByTagName("*")).filter(node => node.localName.toLowerCase() === localName);
            const metadataText = (localName) =>
                (localElements(opf, localName)[0] && localElements(opf, localName)[0].textContent || "").trim();
            const title = metadataText("title") || "Untitled EPUB";
            const author = metadataText("creator") || "Unknown Author";
            const description = metadataText("description");
            const language = (metadataText("language") || "en").slice(0, 2).toLowerCase();
            const basePath = opfPath.includes("/") ? opfPath.substring(0, opfPath.lastIndexOf("/")) : "";
            const manifest = new Map();
            const items = localElements(opf, "item");
            for (const item of items) {
                const itemId = item.getAttribute("id");
                const href = item.getAttribute("href");
                if (itemId && href) {
                    manifest.set(itemId, {
                        href,
                        properties: item.getAttribute("properties") || "",
                        mediaType: item.getAttribute("media-type") || ""
                    });
                }
            }

            const coverMeta = localElements(opf, "meta").find(node =>
                (node.getAttribute("name") || "").toLowerCase() === "cover"
            );
            const coverId = coverMeta && coverMeta.getAttribute("content");
            const coverItem = items.find(item =>
                (item.getAttribute("properties") || "").split(/\s+/).includes("cover-image")
            ) || (coverId && items.find(item => item.getAttribute("id") === coverId)) ||
                items.find(item => (item.getAttribute("media-type") || "").startsWith("image/") &&
                    /cover/i.test((item.getAttribute("id") || "") + " " + (item.getAttribute("href") || "")));
            let coverBase64 = "";
            if (coverItem) {
                const coverPath = resolvePath(basePath, coverItem.getAttribute("href"));
                const coverBytes = await readEntry(coverPath);
                if (coverBytes) {
                    let encoded = "";
                    for (let offset = 0; offset < coverBytes.length; offset += 0x8000) {
                        encoded += String.fromCharCode.apply(null, coverBytes.subarray(offset, offset + 0x8000));
                    }
                    coverBase64 = btoa(encoded);
                }
            }

            const spine = localElements(opf, "itemref");
            const chapters = [];
            for (let index = 0; index < spine.length; index++) {
                const item = manifest.get(spine[index].getAttribute("idref"));
                if (!item || !/xhtml|html/i.test(item.mediaType + " " + item.href)) continue;
                const chapterBytes = await readEntry(resolvePath(basePath, item.href));
                if (!chapterBytes) continue;
                const html = new DOMParser().parseFromString(utf8.decode(chapterBytes), "text/html");
                html.querySelectorAll("script,style,noscript").forEach(node => node.remove());
                const body = html.body || html.documentElement;
                const blocks = Array.from(body.querySelectorAll("h1,h2,h3,p,li,blockquote,pre"))
                    .map(node => (node.innerText || node.textContent || "").replace(/\s+/g, " ").trim())
                    .filter(Boolean);
                const content = (blocks.length ? blocks : [(body.innerText || body.textContent || "").trim()])
                    .filter(Boolean).join("\n\n");
                if (!content) continue;
                const chapterTitle = (body.querySelector("h1,h2")?.textContent ||
                    html.title || "Chapter " + (chapters.length + 1)).trim();
                chapters.push({ title: chapterTitle, content });
            }
            if (!chapters.length) throw new Error("No readable chapters were found in this EPUB.");
            onMetadata(title, author, description, language, coverBase64);
            chapters.forEach(chapter => onChapter(chapter.title, chapter.content));
            onComplete();
        })().catch(fail);
    })()"""
)

private fun jsOpenPdfReader(base64: String, title: String, onClose: () -> Unit): Boolean =
    js("window.readbookmeBridge ? Boolean(window.readbookmeBridge.openPdfReader(base64, title, onClose)) : false")

private fun jsLoadSavedImageBase64(): String? =
    js("(() => { try { return window.localStorage.getItem('readbookme_bg_image_b64'); } catch (e) { return null; } })()")

private fun jsClearSavedImageBase64(): Unit =
    js("(() => { try { window.localStorage.removeItem('readbookme_bg_image_b64'); } catch (e) {} })()")

private fun jsPickFileBase64(callback: (String, String) -> Unit): Unit = js(
    """(() => {
        const input = document.createElement('input');
        input.type = 'file';
        input.accept = '.txt,.md,.html,.htm,.fb2,.epub,.pdf,.mobi,.azw3,.cbz,.json';
        input.onchange = () => {
            const file = input.files && input.files[0];
            if (!file) return;
            const reader = new FileReader();
            reader.onload = () => {
                const bytes = new Uint8Array(reader.result);
                let bin = '';
                const chunk = 0x8000;
                for (let i = 0; i < bytes.length; i += chunk) {
                    bin += String.fromCharCode.apply(null, bytes.subarray(i, i + chunk));
                }
                callback(file.name, btoa(bin));
            };
            reader.readAsArrayBuffer(file);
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
        jsSaveLocalStorage("readbookme_$key", json)

    actual fun loadStateJson(key: String): String? =
        jsLoadLocalStorage("readbookme_$key")

    actual fun appendLogLine(line: String) {
        val current = loadStateJson("app_log").orEmpty()
        val lines = (if (current.isBlank()) emptyList() else current.lines()) + line
        saveStateJson("app_log", lines.takeLast(120).joinToString("\n"))
    }

    actual fun readLogFile(): String? = loadStateJson("app_log")

    actual fun clearLogFile() {
        saveStateJson("app_log", "")
    }

    actual fun logDirectoryPath(): String = "Browser localStorage (readbookme_app_log)"

    actual fun pickBookFiles(onPicked: (List<ImportedFile>) -> Unit) {
        jsPickFileBase64 { name, b64 ->
            val ext = name.substringAfterLast('.', "txt").lowercase()
            val bytes = decodeBase64(b64) ?: ByteArray(0)
            onPicked(
                listOf(
                    ImportedFile(
                        name = name,
                        extension = ext,
                        path = null,
                        bytes = bytes
                    )
                )
            )
        }
    }

    actual fun parseBookFile(file: ImportedFile, id: String, addedAtMs: Long, onResult: (Result<Book>) -> Unit) {
        when (file.extension.lowercase()) {
            "epub" -> {
                val chapters = mutableListOf<Chapter>()
                var title = file.name.substringBeforeLast('.').ifBlank { file.name }
                var author = "Unknown Author"
                var description = ""
                var language = "en"
                var coverBase64 = ""
                jsParseEpub(
                    base64 = encodeBase64(file.bytes),
                    onMetadata = { parsedTitle, parsedAuthor, parsedDescription, parsedLanguage, cover ->
                        title = parsedTitle
                        author = parsedAuthor
                        description = parsedDescription
                        language = parsedLanguage
                        coverBase64 = cover
                    },
                    onChapter = { chapterTitle, content ->
                        chapters += Chapter(
                            id = "$id-epub-${chapters.size}",
                            title = chapterTitle,
                            content = content
                        )
                    },
                    onComplete = {
                        onResult(
                            Result.success(
                                Book(
                                    id = id,
                                    title = title,
                                    author = author,
                                    format = BookFormat.EPUB,
                                    addedAtEpochMs = addedAtMs,
                                    description = description,
                                    language = language,
                                    chapters = chapters,
                                    coverImageBytes = decodeBase64(coverBase64)
                                )
                            )
                        )
                    },
                    onFailure = { message ->
                        onResult(Result.failure(IllegalArgumentException(message)))
                    }
                )
            }
            "pdf" -> {
                val title = file.name.substringBeforeLast('.').ifBlank { file.name }
                onResult(
                    Result.success(
                        Book(
                            id = id,
                            title = title,
                            author = "Unknown Author",
                            format = BookFormat.PDF,
                            addedAtEpochMs = addedAtMs,
                            description = "PDF document",
                            chapters = listOf(
                                Chapter(
                                    id = "$id-pdf",
                                    title = title,
                                    content = "Use the PDF reader controls to navigate this document."
                                )
                            ),
                            rawFileBytes = file.bytes
                        )
                    )
                )
            }
            else -> onResult(runCatching { TextDocumentParser.parseImportedFile(file, id, addedAtMs) })
        }
    }

    actual fun renderPdfPageBitmap(book: Book, pageIndex: Int): ImageBitmap? = null

    actual fun openPdfReader(book: Book, onClose: () -> Unit): Boolean =
        book.rawFileBytes?.let { jsOpenPdfReader(encodeBase64(it), book.title, onClose) } ?: false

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

    private fun encodeBase64(bytes: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val result = StringBuilder((bytes.size + 2) / 3 * 4)
        var index = 0
        while (index < bytes.size) {
            val first = bytes[index].toInt() and 0xFF
            val hasSecond = index + 1 < bytes.size
            val hasThird = index + 2 < bytes.size
            val second = if (hasSecond) bytes[index + 1].toInt() and 0xFF else 0
            val third = if (hasThird) bytes[index + 2].toInt() and 0xFF else 0
            result.append(alphabet[first ushr 2])
            result.append(alphabet[((first and 0x03) shl 4) or (second ushr 4)])
            result.append(if (hasSecond) alphabet[((second and 0x0F) shl 2) or (third ushr 6)] else '=')
            result.append(if (hasThird) alphabet[third and 0x3F] else '=')
            index += 3
        }
        return result.toString()
    }
}
