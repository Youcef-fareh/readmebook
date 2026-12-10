package org.readbookme.app.tts

import org.readbookme.app.domain.model.PiperSetupStatus
import org.readbookme.app.domain.model.PiperVoiceCatalog
import org.readbookme.app.domain.model.PiperVoiceProfile
import org.readbookme.app.i18n.AppLanguage
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import javax.sound.sampled.LineEvent

class PiperTtsManager(private val baseAppDir: File) {

    private val piperRootDir = File(baseAppDir, "piper")
    private val binDir = File(piperRootDir, "bin")
    private val modelsDir = File(piperRootDir, "models")
    private val tempDir = File(piperRootDir, "tmp")

    private val isDownloadingFlag = AtomicBoolean(false)
    private val playbackGeneration = AtomicInteger(0)

    @Volatile
    private var activeProcess: Process? = null

    @Volatile
    private var activeClip: Clip? = null

    @Volatile
    private var lastStatusMessage: String = ""

    @Volatile
    private var lastErrorMessage: String? = null

    init {
        binDir.mkdirs()
        modelsDir.mkdirs()
        tempDir.mkdirs()
    }

    fun findPiperExecutable(): File? {
        val direct = File(binDir, "piper.exe")
        if (direct.exists() && direct.isFile) return direct
        return binDir.walkTopDown()
            .maxDepth(3)
            .firstOrNull { it.isFile && it.name.equals("piper.exe", ignoreCase = true) }
    }

    fun isVoiceInstalled(language: AppLanguage): Boolean {
        val profile = PiperVoiceCatalog.forLanguage(language)
        val modelFile = File(modelsDir, profile.modelFileName)
        val configFile = File(modelsDir, "${profile.modelFileName}.json")
        return modelFile.exists() && modelFile.length() > 1024L &&
            configFile.exists() && configFile.length() > 64L
    }

    fun status(): PiperSetupStatus {
        val installedLangs = AppLanguage.entries.filter { isVoiceInstalled(it) }.toSet()
        val exe = findPiperExecutable()
        return PiperSetupStatus(
            supportedOnPlatform = true,
            isBinaryInstalled = exe != null,
            installedLanguages = installedLangs,
            isDownloading = isDownloadingFlag.get(),
            statusText = lastStatusMessage.ifBlank {
                if (exe != null) "Piper ready (${installedLangs.size} voice(s) installed)"
                else "Piper not installed yet"
            },
            installDirectory = piperRootDir.absolutePath,
            lastError = lastErrorMessage
        )
    }

    fun downloadAndConfigure(
        language: AppLanguage,
        onStatusUpdate: (PiperSetupStatus) -> Unit
    ) {
        if (!isDownloadingFlag.compareAndSet(false, true)) {
            onStatusUpdate(status())
            return
        }
        lastErrorMessage = null
        lastStatusMessage = "Starting Piper setup for ${language.nativeName}..."
        onStatusUpdate(status())

        Thread({
            try {
                if (findPiperExecutable() == null) {
                    lastStatusMessage = "Downloading Piper Windows binary..."
                    onStatusUpdate(status())
                    val zipFile = File(tempDir, "piper_windows_amd64.zip")
                    downloadFileFollowingRedirects(PiperVoiceCatalog.PIPER_WINDOWS_ZIP_URL, zipFile) { bytes ->
                        val mb = bytes / (1024 * 1024)
                        lastStatusMessage = "Downloading Piper binary (${mb} MB)..."
                        onStatusUpdate(status())
                    }

                    lastStatusMessage = "Extracting Piper binary..."
                    onStatusUpdate(status())
                    extractZipSafely(zipFile, binDir)
                    zipFile.delete()
                }

                val profile = PiperVoiceCatalog.forLanguage(language)
                if (!isVoiceInstalled(language)) {
                    downloadVoiceProfile(profile) { msg ->
                        lastStatusMessage = msg
                        onStatusUpdate(status())
                    }
                }

                lastStatusMessage = "Piper ready with ${profile.displayName}"
                lastErrorMessage = null
            } catch (t: Throwable) {
                lastErrorMessage = t.message ?: t::class.simpleName ?: "Download failed"
                lastStatusMessage = "Setup failed: $lastErrorMessage"
            } finally {
                isDownloadingFlag.set(false)
                onStatusUpdate(status())
            }
        }, "piper-setup").apply {
            isDaemon = true
            start()
        }
    }

    fun speakWithPiper(
        text: String,
        rate: Float,
        language: AppLanguage,
        onComplete: () -> Unit
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) {
            onComplete()
            return
        }
        val exe = findPiperExecutable()
        val profile = PiperVoiceCatalog.forLanguage(language)
        val modelFile = File(modelsDir, profile.modelFileName)
        if (exe == null || !modelFile.exists()) {
            // Fall back to Windows SAPI if Piper isn't downloaded yet
            speakWithWindowsSapi(clean, rate, onComplete)
            return
        }

        stop()
        val gen = playbackGeneration.incrementAndGet()

        Thread({
            try {
                val outWav = File(tempDir, "speech_$gen.wav")
                val lengthScale = (1.0f / rate.coerceIn(0.5f, 2.5f))
                val process = ProcessBuilder(
                    exe.absolutePath,
                    "--model", modelFile.absolutePath,
                    "--length_scale", lengthScale.toString(),
                    "--output_file", outWav.absolutePath
                )
                    .directory(exe.parentFile)
                    .redirectErrorStream(true)
                    .start()

                activeProcess = process
                process.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                    writer.write(clean)
                    writer.newLine()
                    writer.flush()
                }
                val exitCode = process.waitFor()
                if (playbackGeneration.get() != gen) {
                    outWav.delete()
                    return@Thread
                }
                if (exitCode == 0 && outWav.exists() && outWav.length() > 44L) {
                    playWavBlocking(outWav, gen)
                }
                outWav.delete()
                if (playbackGeneration.get() == gen) {
                    onComplete()
                }
            } catch (_: Throwable) {
                if (playbackGeneration.get() == gen) {
                    onComplete()
                }
            }
        }, "piper-speak-$gen").apply {
            isDaemon = true
            start()
        }
    }

    fun speakWithWindowsSapi(
        text: String,
        rate: Float,
        onComplete: () -> Unit
    ) {
        val clean = text.replace("'", " ").replace("\"", " ").replace("\n", " ").trim().take(1200)
        if (clean.isEmpty()) {
            onComplete()
            return
        }
        stop()
        val gen = playbackGeneration.incrementAndGet()

        Thread({
            try {
                val sapiRate = ((rate - 1.0f) * 5f).toInt().coerceIn(-5, 5)
                val script =
                    "Add-Type -AssemblyName System.Speech; " +
                        "\$s = New-Object System.Speech.Synthesis.SpeechSynthesizer; " +
                        "\$s.Rate = $sapiRate; " +
                        "\$s.Speak('$clean')"
                val process = ProcessBuilder("powershell", "-NoProfile", "-Command", script)
                    .redirectErrorStream(true)
                    .start()
                activeProcess = process
                process.waitFor()
                if (playbackGeneration.get() == gen) {
                    onComplete()
                }
            } catch (_: Throwable) {
                if (playbackGeneration.get() == gen) {
                    onComplete()
                }
            }
        }, "sapi-speak-$gen").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        playbackGeneration.incrementAndGet()
        try {
            activeClip?.let {
                it.stop()
                it.close()
            }
        } catch (_: Throwable) {
        }
        activeClip = null

        try {
            activeProcess?.destroyForcibly()
        } catch (_: Throwable) {
        }
        activeProcess = null
    }

    private fun playWavBlocking(wavFile: File, expectedGen: Int) {
        AudioSystem.getAudioInputStream(wavFile).use { audioStream ->
            val clip = AudioSystem.getClip()
            activeClip = clip
            val doneSignal = Object()
            var finished = false
            clip.addLineListener { event ->
                if (event.type == LineEvent.Type.STOP || event.type == LineEvent.Type.CLOSE) {
                    synchronized(doneSignal) {
                        finished = true
                        doneSignal.notifyAll()
                    }
                }
            }
            clip.open(audioStream)
            clip.start()
            synchronized(doneSignal) {
                while (!finished && playbackGeneration.get() == expectedGen) {
                    doneSignal.wait(250L)
                }
            }
            clip.stop()
            clip.close()
            if (activeClip === clip) activeClip = null
        }
    }

    private fun downloadVoiceProfile(
        profile: PiperVoiceProfile,
        onStatus: (String) -> Unit
    ) {
        val modelTarget = File(modelsDir, profile.modelFileName)
        val configTarget = File(modelsDir, "${profile.modelFileName}.json")

        onStatus("Downloading ${profile.displayName} config...")
        downloadFileFollowingRedirects(profile.configUrl, configTarget) {}

        onStatus("Downloading ${profile.displayName} model...")
        downloadFileFollowingRedirects(profile.modelUrl, modelTarget) { bytes ->
            val mb = bytes / (1024 * 1024)
            onStatus("Downloading ${profile.displayName} (${mb} MB)...")
        }
    }

    private fun downloadFileFollowingRedirects(
        urlString: String,
        destination: File,
        onProgressBytes: (Long) -> Unit
    ) {
        var currentUrl = urlString
        var redirects = 0
        var connection: HttpURLConnection
        while (true) {
            connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 60_000
                setRequestProperty("User-Agent", "ReadBookMe/0.1")
            }
            val code = connection.responseCode
            if (code in 300..399) {
                val location = connection.getHeaderField("Location")
                    ?: throw IllegalStateException("Redirect ($code) missing Location header")
                connection.disconnect()
                currentUrl = URL(URL(currentUrl), location).toString()
                redirects++
                if (redirects > 8) throw IllegalStateException("Too many redirects downloading $urlString")
            } else if (code in 200..299) {
                break
            } else {
                connection.disconnect()
                throw IllegalStateException("HTTP $code downloading $currentUrl")
            }
        }

        val tmpPart = File(destination.parentFile, "${destination.name}.part")
        connection.inputStream.use { input ->
            copyStreamWithProgress(input, tmpPart, onProgressBytes)
        }
        connection.disconnect()
        if (destination.exists()) destination.delete()
        if (!tmpPart.renameTo(destination)) {
            tmpPart.copyTo(destination, overwrite = true)
            tmpPart.delete()
        }
    }

    private fun copyStreamWithProgress(
        input: InputStream,
        outFile: File,
        onProgressBytes: (Long) -> Unit
    ) {
        FileOutputStream(outFile).use { output ->
            val buffer = ByteArray(16 * 1024)
            var total = 0L
            var lastReported = 0L
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                output.write(buffer, 0, read)
                total += read
                if (total - lastReported >= 512 * 1024) {
                    lastReported = total
                    onProgressBytes(total)
                }
            }
            output.flush()
            onProgressBytes(total)
        }
    }

    private fun extractZipSafely(zipFile: File, targetDir: File) {
        val canonicalTarget = targetDir.canonicalPath
        ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val rawName = entry.name.replace('\\', '/')
                val strippedName = if (rawName.startsWith("piper/")) rawName.removePrefix("piper/") else rawName
                if (strippedName.isNotBlank()) {
                    val outFile = File(targetDir, strippedName)
                    if (!outFile.canonicalPath.startsWith(canonicalTarget)) {
                        throw SecurityException("Blocked zip-slip entry: $rawName")
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            zis.copyTo(fos)
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }
}
