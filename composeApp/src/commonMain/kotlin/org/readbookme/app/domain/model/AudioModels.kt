package org.readbookme.app.domain.model

import org.readbookme.app.i18n.AppLanguage

enum class TtsEngine(val id: String) {
    WINDOWS_SAPI("windows_sapi"),
    PIPER_LOCAL("piper_local")
}

data class PiperVoiceProfile(
    val language: AppLanguage,
    val voiceId: String,
    val displayName: String,
    val modelFileName: String,
    val modelUrl: String,
    val configUrl: String
)

object PiperVoiceCatalog {
    const val PIPER_WINDOWS_ZIP_URL =
        "https://github.com/rhasspy/piper/releases/download/2023.11.14-2/piper_windows_amd64.zip"

    val voices: List<PiperVoiceProfile> = listOf(
        PiperVoiceProfile(
            language = AppLanguage.EN,
            voiceId = "en_US-lessac-medium",
            displayName = "English (Lessac Medium)",
            modelFileName = "en_US-lessac-medium.onnx",
            modelUrl = "https://huggingface.co/rhasspy/piper-voices/resolve/v1.0.0/en/en_US/lessac/medium/en_US-lessac-medium.onnx?download=true",
            configUrl = "https://huggingface.co/rhasspy/piper-voices/resolve/v1.0.0/en/en_US/lessac/medium/en_US-lessac-medium.onnx.json?download=true"
        ),
        PiperVoiceProfile(
            language = AppLanguage.AR,
            voiceId = "ar_JO-kareem-medium",
            displayName = "Arabic (Kareem Medium)",
            modelFileName = "ar_JO-kareem-medium.onnx",
            modelUrl = "https://huggingface.co/rhasspy/piper-voices/resolve/v1.0.0/ar/ar_JO/kareem/medium/ar_JO-kareem-medium.onnx?download=true",
            configUrl = "https://huggingface.co/rhasspy/piper-voices/resolve/v1.0.0/ar/ar_JO/kareem/medium/ar_JO-kareem-medium.onnx.json?download=true"
        ),
        PiperVoiceProfile(
            language = AppLanguage.FR,
            voiceId = "fr_FR-siwis-medium",
            displayName = "French (Siwis Medium)",
            modelFileName = "fr_FR-siwis-medium.onnx",
            modelUrl = "https://huggingface.co/rhasspy/piper-voices/resolve/v1.0.0/fr/fr_FR/siwis/medium/fr_FR-siwis-medium.onnx?download=true",
            configUrl = "https://huggingface.co/rhasspy/piper-voices/resolve/v1.0.0/fr/fr_FR/siwis/medium/fr_FR-siwis-medium.onnx.json?download=true"
        )
    )

    fun forLanguage(language: AppLanguage): PiperVoiceProfile =
        voices.firstOrNull { it.language == language } ?: voices.first()
}

data class PiperSetupStatus(
    val supportedOnPlatform: Boolean = false,
    val isBinaryInstalled: Boolean = false,
    val installedLanguages: Set<AppLanguage> = emptySet(),
    val isDownloading: Boolean = false,
    val statusText: String = "",
    val installDirectory: String = "",
    val lastError: String? = null
) {
    fun isReadyFor(language: AppLanguage): Boolean =
        isBinaryInstalled && language in installedLanguages
}

data class MediaOverlayCue(
    val id: String,
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val startMs: Long,
    val endMs: Long
)

data class AudioPlaybackState(
    val activeBookId: String? = null,
    val isPlaying: Boolean = false,
    val isTtsActive: Boolean = false,
    val isMediaOverlayActive: Boolean = false,
    val ttsEngine: TtsEngine = TtsEngine.WINDOWS_SAPI,
    val ttsLanguage: AppLanguage = AppLanguage.EN,
    val playbackRate: Float = 1.0f,
    val positionMs: Long = 0L,
    val durationMs: Long = 180_000L,
    val offlineCachedBookIds: Set<String> = emptySet(),
    val activeCueParagraphIndex: Int? = null
)

data class DictionaryEntry(
    val term: String,
    val reading: String = "",
    val partOfSpeech: String = "",
    val definition: String,
    val packName: String
)

data class DictionaryPack(
    val id: String,
    val name: String,
    val format: String,
    val entries: List<DictionaryEntry>
)

data class ImportedFile(
    val name: String,
    val extension: String,
    val path: String?,
    val bytes: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ImportedFile) return false
        return name == other.name && extension == other.extension && path == other.path && bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = name.hashCode()
        result = 31 * result + extension.hashCode()
        result = 31 * result + (path?.hashCode() ?: 0)
        result = 31 * result + bytes.contentHashCode()
        return result
    }
}
