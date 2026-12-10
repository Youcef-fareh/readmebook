package org.readbookme.app.domain.model

enum class BookFormat(val extension: String, val displayName: String, val isAudio: Boolean = false) {
    EPUB("epub", "EPUB"),
    PDF("pdf", "PDF"),
    MOBI("mobi", "MOBI"),
    KF8("kf8", "KF8"),
    AZW3("azw3", "AZW3"),
    FB2("fb2", "FB2"),
    CBZ("cbz", "CBZ"),
    TXT("txt", "TXT"),
    HTML("html", "HTML"),
    MARKDOWN("md", "Markdown"),
    AUDIOBOOK("m4b", "Audiobook", isAudio = true),
    PODCAST("mp3", "Podcast", isAudio = true);

    companion object {
        fun fromExtension(ext: String): BookFormat {
            val normalized = ext.lowercase().trimStart('.')
            return entries.firstOrNull { it.extension == normalized }
                ?: when (normalized) {
                    "htm" -> HTML
                    "markdown" -> MARKDOWN
                    "m4a", "ogg", "opus" -> AUDIOBOOK
                    else -> TXT
                }
        }
    }
}

enum class ReadingStatus {
    UNREAD,
    READING,
    FINISHED
}

enum class SortOrder {
    TITLE,
    AUTHOR,
    LAST_READ,
    PROGRESS,
    DATE_ADDED
}

enum class GroupBy {
    NONE,
    AUTHOR,
    FORMAT,
    STATUS
}

data class Chapter(
    val id: String,
    val title: String,
    val content: String,
    val paragraphs: List<String> = content.split("\n\n").map { it.trim() }.filter { it.isNotEmpty() }
)

data class Book(
    val id: String,
    val title: String,
    val author: String,
    val format: BookFormat,
    val filePath: String? = null,
    val isInPlace: Boolean = false,
    val shelfIds: Set<String> = emptySet(),
    val status: ReadingStatus = ReadingStatus.UNREAD,
    val progress: Float = 0f,
    val currentChapterIndex: Int = 0,
    val currentPageIndex: Int = 0,
    val addedAtEpochMs: Long = 0L,
    val lastReadAtEpochMs: Long = 0L,
    val description: String = "",
    val language: String = "en",
    val isbn: String = "",
    val pairedAudioBookId: String? = null,
    val chapters: List<Chapter> = emptyList(),
    val coverImageBytes: ByteArray? = null,
    val rawFileBytes: ByteArray? = null,
    val isSample: Boolean = false
)

data class Shelf(
    val id: String,
    val name: String,
    val isSystem: Boolean = false,
    val formatFilter: Set<BookFormat>? = null,
    val statusFilter: ReadingStatus? = null
)

data class MetadataCandidate(
    val title: String,
    val author: String,
    val description: String,
    val isbn: String,
    val source: String
)
