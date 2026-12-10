package org.readbookme.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.readbookme.app.data.storage.PlatformBridge
import org.readbookme.app.domain.model.Book
import org.readbookme.app.domain.model.BookFormat
import org.readbookme.app.domain.model.BookSettings
import org.readbookme.app.domain.model.HighlightColor
import org.readbookme.app.domain.model.ReaderThemeMode
import org.readbookme.app.domain.model.ReadingMode
import org.readbookme.app.domain.model.TtsEngine
import org.readbookme.app.i18n.AppLanguage
import org.readbookme.app.state.ReadBookMeStateHolder
import org.readbookme.app.ui.theme.ReaderPalette
import org.readbookme.app.ui.theme.ReadBookMePalettes

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(state: ReadBookMeStateHolder) {
    val primary = state.activeBook() ?: return
    LaunchedEffect(primary.id, primary.format) {
        if (primary.format == BookFormat.PDF) {
            PlatformBridge.openPdfReader(primary) { state.backToLibrary() }
        }
    }
    val parallel = state.parallelBook()
    val settings = state.settingsFor(primary.id)
    val basePalette = ReadBookMePalettes.forMode(settings.themeMode, state.highContrast)
    val isPdfNight = primary.format == BookFormat.PDF &&
        (settings.themeMode == ReaderThemeMode.DARK || state.isNightMode) &&
        settings.invertPdfInNightMode
    val palette = if (isPdfNight) {
        basePalette.copy(
            background = Color.Black,
            surface = Color(0xFF0A0A0C),
            text = Color(0xFFF2F2F2)
        )
    } else basePalette
    val s = state.strings

    var showToc by remember { mutableStateOf(false) }
    var showNotebook by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var lookupWord by remember { mutableStateOf<String?>(null) }

    val activeChapter = primary.chapters.getOrNull(primary.currentChapterIndex)
    val rsvpWords = remember(activeChapter?.id, activeChapter?.content) {
        activeChapter?.content?.split(Regex("\\s+"))?.filter { it.isNotBlank() }.orEmpty()
    }

    LaunchedEffect(state.rsvpRunning, settings.rsvpEnabled, settings.rsvpWpm, rsvpWords.size) {
        if (settings.rsvpEnabled && state.rsvpRunning && rsvpWords.isNotEmpty()) {
            val intervalMs = (60_000L / settings.rsvpWpm.coerceIn(100, 900))
            while (state.rsvpRunning && state.rsvpWordIndex < rsvpWords.size - 1) {
                delay(intervalMs)
                state.rsvpWordIndex++
            }
            if (state.rsvpWordIndex >= rsvpWords.size - 1) {
                state.rsvpRunning = false
            }
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) {
                    when (event.key) {
                        Key.DirectionRight -> {
                            state.nextChapter(primary.id)
                            true
                        }
                        Key.DirectionLeft -> {
                            state.previousChapter(primary.id)
                            true
                        }
                        Key.Escape -> {
                            state.backToLibrary()
                            true
                        }
                        else -> false
                    }
                } else false
            },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(primary.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            text = activeChapter?.title ?: "",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    TextButton(onClick = { state.backToLibrary() }) { Text(s.backToLibrary) }
                },
                actions = {
                    TextButton(onClick = { showToc = !showToc }) { Text(s.tableOfContents) }
                    TextButton(onClick = { showSearch = !showSearch }) { Text(s.search) }
                    TextButton(onClick = { showNotebook = !showNotebook }) { Text(s.notebook) }
                    TextButton(onClick = {
                        val ch = primary.currentChapterIndex
                        state.addBookmark(primary.id, ch, primary.currentPageIndex, activeChapter?.title ?: "Ch ${ch + 1}")
                    }) { Text(s.addBookmark) }
                    if (parallel != null) {
                        TextButton(onClick = { state.closeParallelBook() }) { Text(s.closeParallel) }
                    }
                    TextButton(onClick = { showSettings = true }) { Text(s.settings) }
                }
            )
        },
        bottomBar = {
            ReaderBottomBar(
                state = state,
                book = primary,
                settings = settings,
                onLookupCurrent = {
                    val sampleWord = activeChapter?.paragraphs?.getOrNull(state.focusedParagraphIndex)
                        ?.split(Regex("\\s+"))?.firstOrNull { it.length > 4 } ?: "reading"
                    lookupWord = sampleWord
                }
            )
        }
    ) { padding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(palette.background)
        ) {
            if (showToc) {
                TocSidePanel(
                    state = state,
                    book = primary,
                    onSelectChapter = { idx ->
                        state.navigateChapter(primary.id, idx)
                        showToc = false
                    },
                    onClose = { showToc = false }
                )
            }

            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                if (showSearch) {
                    InBookSearchBar(state = state, bookId = primary.id) { chIdx, pIdx ->
                        state.navigateChapter(primary.id, chIdx)
                        state.focusedParagraphIndex = pIdx
                    }
                }

                if (settings.rsvpEnabled) {
                    RsvpOverlay(
                        words = rsvpWords,
                        wordIndex = state.rsvpWordIndex,
                        isRunning = state.rsvpRunning,
                        wpm = settings.rsvpWpm,
                        palette = palette,
                        onToggleRun = { state.rsvpRunning = !state.rsvpRunning },
                        onReset = {
                            state.rsvpRunning = false
                            state.rsvpWordIndex = 0
                        },
                        onExit = { state.updateSettings(primary.id) { it.copy(rsvpEnabled = false) } }
                    )
                } else {
                    Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        ReaderBookPane(
                            book = primary,
                            settings = settings,
                            palette = palette,
                            state = state,
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                        if (parallel != null) {
                            Box(
                                modifier = Modifier
                                    .width(2.dp)
                                    .fillMaxHeight()
                                    .background(palette.secondaryText.copy(alpha = 0.25f))
                            )
                            ReaderBookPane(
                                book = parallel,
                                settings = state.settingsFor(parallel.id),
                                palette = palette,
                                state = state,
                                modifier = Modifier.weight(1f).fillMaxHeight()
                            )
                        }
                    }
                }
            }

            if (showNotebook) {
                NotebookSidePanel(
                    state = state,
                    bookId = primary.id,
                    onJumpTo = { chIdx, pIdx ->
                        state.navigateChapter(primary.id, chIdx)
                        state.focusedParagraphIndex = pIdx
                    },
                    onClose = { showNotebook = false }
                )
            }
        }
    }

    if (showSettings) {
        ReaderSettingsDialog(
            state = state,
            bookId = primary.id,
            settings = settings,
            onDismiss = { showSettings = false }
        )
    }

    lookupWord?.let { word ->
        DictionaryLookupDialog(
            initialWord = word,
            state = state,
            onDismiss = { lookupWord = null }
        )
    }
}

@Composable
private fun ReaderBookPane(
    book: Book,
    settings: BookSettings,
    palette: ReaderPalette,
    state: ReadBookMeStateHolder,
    modifier: Modifier = Modifier
) {
    if (book.chapters.isEmpty()) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No readable content found in '${book.title}'.", color = palette.text)
        }
        return
    }
    val safeChapterIdx = book.currentChapterIndex.coerceIn(0, book.chapters.lastIndex)
    val chapter = book.chapters[safeChapterIdx]
    val bookHighlights = state.highlights.filter { it.bookId == book.id && it.chapterIndex == safeChapterIdx }
    val isPdfNight = book.format == BookFormat.PDF &&
        (settings.themeMode == ReaderThemeMode.DARK || state.isNightMode) &&
        settings.invertPdfInNightMode
    val pdfPageBitmap = remember(book.id, safeChapterIdx, book.format) {
        if (book.format == BookFormat.PDF) PlatformBridge.renderPdfPageBitmap(book, safeChapterIdx) else null
    }
    val pdfInvertFilter = remember(isPdfNight) {
        if (isPdfNight) {
            ColorFilter.colorMatrix(
                ColorMatrix(
                    floatArrayOf(
                        -1f, 0f, 0f, 0f, 255f,
                        0f, -1f, 0f, 0f, 255f,
                        0f, 0f, -1f, 0f, 255f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        } else null
    }

    val fontFamily = when (settings.fontFamilyName) {
        "Sans" -> FontFamily.SansSerif
        "Mono" -> FontFamily.Monospace
        else -> FontFamily.Serif
    }

    val paddingModifier = Modifier
        .fillMaxSize()
        .padding(horizontal = settings.horizontalPaddingDp.dp, vertical = 16.dp)

    if (settings.readingMode == ReadingMode.SCROLLING) {
        Column(
            modifier = modifier
                .verticalScroll(rememberScrollState())
                .then(paddingModifier),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            book.chapters.forEachIndexed { chIdx, ch ->
                Text(
                    text = ch.title,
                    fontSize = (settings.fontSizeSp + 4).sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.accent
                )
                if (book.format == BookFormat.PDF && chIdx == safeChapterIdx && pdfPageBitmap != null) {
                    Image(
                        bitmap = pdfPageBitmap,
                        contentDescription = ch.title,
                        contentScale = ContentScale.FillWidth,
                        colorFilter = pdfInvertFilter,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                    )
                }
                ch.paragraphs.forEachIndexed { pIdx, paragraph ->
                    ParagraphBlock(
                        text = paragraph,
                        isFocused = chIdx == book.currentChapterIndex && pIdx == state.focusedParagraphIndex,
                        isMediaOverlayCue = (state.audioState.isMediaOverlayActive || state.audioState.isTtsActive) &&
                            state.audioState.activeBookId == book.id &&
                            chIdx == book.currentChapterIndex &&
                            state.audioState.activeCueParagraphIndex == pIdx,
                        isHighlighted = state.highlights.any {
                            it.bookId == book.id && it.chapterIndex == chIdx && it.paragraphIndex == pIdx
                        },
                        settings = settings,
                        fontFamily = fontFamily,
                        palette = palette,
                        highlightLabel = state.strings.highlightLabel,
                        onSelect = {
                            state.focusedParagraphIndex = pIdx
                            state.readingRulerOffset = pIdx
                        },
                        onHighlight = { color ->
                            state.addHighlight(book.id, chIdx, pIdx, paragraph, color = color)
                        }
                    )
                }
            }
        }
    } else {
        LazyColumn(
            modifier = modifier.then(paddingModifier),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text(
                    text = chapter.title,
                    fontSize = (settings.fontSizeSp + 5).sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.accent,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }
            if (pdfPageBitmap != null) {
                item {
                    Image(
                        bitmap = pdfPageBitmap,
                        contentDescription = chapter.title,
                        contentScale = ContentScale.FillWidth,
                        colorFilter = pdfInvertFilter,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                    )
                }
            }
            itemsIndexed(chapter.paragraphs) { pIdx, paragraph ->
                val isFocused = pIdx == state.focusedParagraphIndex
                val isRulerBand = settings.readingRulerEnabled && pIdx == state.readingRulerOffset
                val isMediaCue = (state.audioState.isMediaOverlayActive || state.audioState.isTtsActive) &&
                    state.audioState.activeBookId == book.id &&
                    state.audioState.activeCueParagraphIndex == pIdx
                val highlight = bookHighlights.firstOrNull { it.paragraphIndex == pIdx }

                ParagraphBlock(
                    text = paragraph,
                    isFocused = isFocused,
                    isRulerBand = isRulerBand,
                    isMediaOverlayCue = isMediaCue,
                    isHighlighted = highlight != null,
                    highlightColor = highlight?.color,
                    settings = settings,
                    fontFamily = fontFamily,
                    palette = palette,
                    highlightLabel = state.strings.highlightLabel,
                    onSelect = {
                        state.focusedParagraphIndex = pIdx
                        state.readingRulerOffset = pIdx
                    },
                    onHighlight = { color ->
                        state.addHighlight(book.id, book.currentChapterIndex, pIdx, paragraph, color = color)
                    }
                )
            }
        }
    }
}

@Composable
private fun ParagraphBlock(
    text: String,
    isFocused: Boolean,
    isRulerBand: Boolean = false,
    isMediaOverlayCue: Boolean = false,
    isHighlighted: Boolean = false,
    highlightColor: HighlightColor? = null,
    settings: BookSettings,
    fontFamily: FontFamily,
    palette: ReaderPalette,
    highlightLabel: String,
    onSelect: () -> Unit,
    onHighlight: (HighlightColor) -> Unit
) {
    val isCodeBlock = settings.codeHighlightEnabled && text.startsWith("```")
    val dimmedAlpha = if (settings.paragraphModeEnabled && !isFocused) 0.35f else 1f
    val bgColor = when {
        isMediaOverlayCue -> palette.accent.copy(alpha = 0.20f)
        isHighlighted -> Color(highlightColor?.hex ?: 0xFFFFEB3B).copy(alpha = 0.32f)
        isRulerBand -> palette.rulerHighlight
        isCodeBlock -> palette.codeBackground
        else -> Color.Transparent
    }

    val cleanText = if (isCodeBlock) {
        text.removePrefix("```kotlin").removePrefix("```").removeSuffix("```").trim()
    } else text

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(dimmedAlpha)
            .clip(RoundedCornerShape(6.dp))
            .background(bgColor)
            .then(
                if (isRulerBand) Modifier.border(1.dp, palette.accent.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                else Modifier
            )
            .clickable { onSelect() }
            .padding(if (isCodeBlock || isRulerBand || isHighlighted) 10.dp else 4.dp)
    ) {
        Text(
            text = cleanText,
            fontSize = settings.fontSizeSp.sp,
            lineHeight = (settings.fontSizeSp * settings.lineHeightMultiplier).sp,
            fontFamily = if (isCodeBlock) FontFamily.Monospace else fontFamily,
            color = if (isCodeBlock) palette.codeText else palette.text
        )
        if (isFocused) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = highlightLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.secondaryText
                )
                HighlightColor.entries.forEach { color ->
                    Box(
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(Color(color.hex))
                            .border(1.dp, palette.text.copy(alpha = 0.35f), CircleShape)
                            .clickable { onHighlight(color) }
                    )
                }
            }
        }
    }
}

@Composable
private fun RsvpOverlay(
    words: List<String>,
    wordIndex: Int,
    isRunning: Boolean,
    wpm: Int,
    palette: ReaderPalette,
    onToggleRun: () -> Unit,
    onReset: () -> Unit,
    onExit: () -> Unit
) {
    Box(
        modifier = Modifier.fillMaxSize().background(palette.background),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "RSVP • $wpm WPM (${wordIndex + 1}/${words.size.coerceAtLeast(1)})",
                style = MaterialTheme.typography.labelMedium,
                color = palette.secondaryText
            )
            Text(
                text = words.getOrNull(wordIndex) ?: "Done",
                fontSize = 40.sp,
                fontWeight = FontWeight.Bold,
                color = palette.accent
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = onToggleRun) { Text(if (isRunning) "Pause" else "Start") }
                OutlinedButton(onClick = onReset) { Text("Restart") }
                TextButton(onClick = onExit) { Text("Exit RSVP") }
            }
        }
    }
}

@Composable
private fun ReaderBottomBar(
    state: ReadBookMeStateHolder,
    book: Book,
    settings: BookSettings,
    onLookupCurrent: () -> Unit
) {
    val s = state.strings
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        if (state.audioState.isTtsActive && state.audioState.activeBookId == book.id) {
            val engineLabel = if (state.audioState.ttsEngine == TtsEngine.PIPER_LOCAL) {
                "${s.piperLocalTts} (${state.audioState.ttsLanguage.nativeName})"
            } else {
                s.windowsBuiltInTts
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "🔊 $engineLabel • Paragraph ${(state.audioState.activeCueParagraphIndex ?: 0) + 1}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                TextButton(onClick = { state.stopAudioAndTts() }) { Text("Stop") }
            }
        }

        if (book.format.isAudio || book.pairedAudioBookId != null) {
            val audioTargetId = book.pairedAudioBookId ?: book.id
            val isPlayingAudio = state.audioState.isPlaying &&
                !state.audioState.isTtsActive &&
                state.audioState.activeBookId == audioTargetId
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.secondaryContainer)
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(onClick = { state.toggleAudioPlayback(audioTargetId) }) {
                    Text(if (isPlayingAudio) s.pauseAudio else s.playAudio)
                }
                Slider(
                    value = state.audioState.positionMs.toFloat(),
                    onValueChange = { state.seekAudio(it.toLong()) },
                    valueRange = 0f..state.audioState.durationMs.toFloat(),
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${((state.audioState.playbackRate * 10).toInt() / 10.0)}x",
                    style = MaterialTheme.typography.labelMedium
                )
                FilterChip(
                    selected = audioTargetId in state.audioState.offlineCachedBookIds,
                    onClick = { state.toggleOfflineAudio(audioTargetId) },
                    label = { Text(s.offline) }
                )
            }
        }

        if (book.chapters.size > 1) {
            Slider(
                value = book.currentChapterIndex.toFloat(),
                onValueChange = { state.navigateChapter(book.id, it.toInt()) },
                valueRange = 0f..(book.chapters.size - 1).toFloat(),
                steps = (book.chapters.size - 2).coerceAtLeast(0),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = { state.previousChapter(book.id) },
                enabled = book.currentChapterIndex > 0
            ) { Text(s.previous) }

            Text(
                text = "${book.currentChapterIndex + 1}/${book.chapters.size.coerceAtLeast(1)} (${(book.progress * 100).toInt()}%)",
                style = MaterialTheme.typography.labelMedium
            )

            OutlinedButton(
                onClick = { state.nextChapter(book.id) },
                enabled = book.currentChapterIndex + 1 < book.chapters.size
            ) { Text(s.next) }

            FilterChip(
                selected = settings.readingRulerEnabled,
                onClick = { state.updateSettings(book.id) { it.copy(readingRulerEnabled = !it.readingRulerEnabled) } },
                label = { Text(s.readingRuler) }
            )
            FilterChip(
                selected = settings.paragraphModeEnabled,
                onClick = { state.updateSettings(book.id) { it.copy(paragraphModeEnabled = !it.paragraphModeEnabled) } },
                label = { Text(s.paragraphMode) }
            )
            FilterChip(
                selected = settings.rsvpEnabled,
                onClick = { state.updateSettings(book.id) { it.copy(rsvpEnabled = !it.rsvpEnabled) } },
                label = { Text(s.rsvpMode) }
            )
            FilterChip(
                selected = state.audioState.isTtsActive && state.audioState.activeBookId == book.id,
                onClick = { state.toggleReadAloud(book.id) },
                label = { Text(s.readAloud) }
            )
            FilterChip(
                selected = state.audioState.isMediaOverlayActive && state.audioState.activeBookId == book.id,
                onClick = { state.toggleMediaOverlay(book.id) },
                label = { Text(s.mediaOverlay) }
            )
            if (state.audioState.isMediaOverlayActive) {
                TextButton(onClick = { state.advanceMediaOverlayCue(book.id) }) { Text("Next Cue") }
            }
            TextButton(onClick = onLookupCurrent) { Text(s.dictionaryLookup) }
        }
    }
}

@Composable
private fun TocSidePanel(
    state: ReadBookMeStateHolder,
    book: Book,
    onSelectChapter: (Int) -> Unit,
    onClose: () -> Unit
) {
    val toc = state.tableOfContents(book.id)
    Column(
        modifier = Modifier
            .width(260.dp)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surface)
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(state.strings.tableOfContents, style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onClose) { Text(state.strings.close) }
        }
        HorizontalDivider()
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            itemsIndexed(toc) { _, item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectChapter(item.chapterIndex) }
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(item.title, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${item.progressPercent}%", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun InBookSearchBar(
    state: ReadBookMeStateHolder,
    bookId: String,
    onJump: (Int, Int) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val matches = remember(query, bookId) { state.searchInBook(bookId, query) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(10.dp)
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search inside book...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        matches.take(5).forEach { m ->
            Text(
                text = "${m.chapterTitle}: ${m.snippet}",
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onJump(m.chapterIndex, m.paragraphIndex) }
                    .padding(vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun NotebookSidePanel(
    state: ReadBookMeStateHolder,
    bookId: String,
    onJumpTo: (Int, Int) -> Unit,
    onClose: () -> Unit
) {
    val s = state.strings
    val bookHighlights = state.highlights.filter { it.bookId == bookId }
    val bookBookmarks = state.bookmarks.filter { it.bookId == bookId }

    Column(
        modifier = Modifier
            .width(300.dp)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surface)
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(s.notebook, style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onClose) { Text(s.close) }
        }
        HorizontalDivider()
        if (bookHighlights.isEmpty() && bookBookmarks.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(s.emptyNotebook, style = MaterialTheme.typography.bodySmall)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (bookBookmarks.isNotEmpty()) {
                    item { Text(s.bookmarks, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp)) }
                    itemsIndexed(bookBookmarks) { _, bm ->
                        Card(modifier = Modifier.fillMaxWidth().clickable { onJumpTo(bm.chapterIndex, 0) }) {
                            Row(
                                modifier = Modifier.padding(8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(bm.label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = { state.deleteBookmark(bm.id) }) { Text("×") }
                            }
                        }
                    }
                }
                if (bookHighlights.isNotEmpty()) {
                    item { Text(s.highlights, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp)) }
                    itemsIndexed(bookHighlights) { _, hl ->
                        Card(modifier = Modifier.fillMaxWidth().clickable { onJumpTo(hl.chapterIndex, hl.paragraphIndex) }) {
                            Column(modifier = Modifier.padding(8.dp)) {
                                Text(hl.excerpt, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                var noteDraft by remember(hl.id) { mutableStateOf(hl.note) }
                                OutlinedTextField(
                                    value = noteDraft,
                                    onValueChange = {
                                        noteDraft = it
                                        state.updateHighlightNote(hl.id, it)
                                    },
                                    placeholder = { Text("Note...") },
                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                                )
                                TextButton(onClick = { state.deleteHighlight(hl.id) }) { Text("Delete") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderSettingsDialog(
    state: ReadBookMeStateHolder,
    bookId: String,
    settings: BookSettings,
    onDismiss: () -> Unit
) {
    val s = state.strings
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.settings) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Font Size: ${settings.fontSizeSp.toInt()}sp")
                Slider(
                    value = settings.fontSizeSp,
                    onValueChange = { v -> state.updateSettings(bookId) { it.copy(fontSizeSp = v) } },
                    valueRange = 12f..32f
                )

                Text("Line Height: ${((settings.lineHeightMultiplier * 10).toInt() / 10.0)}")
                Slider(
                    value = settings.lineHeightMultiplier,
                    onValueChange = { v -> state.updateSettings(bookId) { it.copy(lineHeightMultiplier = v) } },
                    valueRange = 1.1f..2.2f
                )

                Text("Theme")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ReaderThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { state.updateSettings(bookId) { it.copy(themeMode = mode) } },
                            label = { Text(mode.name) }
                        )
                    }
                }

                Text("Reading Mode")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.readingMode == ReadingMode.PAGINATED,
                        onClick = { state.updateSettings(bookId) { it.copy(readingMode = ReadingMode.PAGINATED) } },
                        label = { Text(s.paginated) }
                    )
                    FilterChip(
                        selected = settings.readingMode == ReadingMode.SCROLLING,
                        onClick = { state.updateSettings(bookId) { it.copy(readingMode = ReadingMode.SCROLLING) } },
                        label = { Text(s.scrolling) }
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text(s.nightMode)
                    Switch(
                        checked = state.isNightMode,
                        onCheckedChange = { state.toggleNightMode(it) }
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text(s.invertPdfNight)
                    Switch(
                        checked = state.invertPdfInNightMode,
                        onCheckedChange = { state.updateInvertPdfInNightMode(it) }
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text("Code Highlighting")
                    Switch(
                        checked = settings.codeHighlightEnabled,
                        onCheckedChange = { c -> state.updateSettings(bookId) { it.copy(codeHighlightEnabled = c) } }
                    )
                }

                Text("RSVP Speed: ${settings.rsvpWpm} WPM")
                Slider(
                    value = settings.rsvpWpm.toFloat(),
                    onValueChange = { v -> state.updateSettings(bookId) { it.copy(rsvpWpm = v.toInt()) } },
                    valueRange = 120f..700f
                )

                Text("Audio Rate: ${((state.audioState.playbackRate * 10).toInt() / 10.0)}x")
                Slider(
                    value = state.audioState.playbackRate,
                    onValueChange = { state.setPlaybackRate(it) },
                    valueRange = 0.5f..2.0f
                )

                Text(s.ttsEngine)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = state.audioState.ttsEngine == TtsEngine.WINDOWS_SAPI,
                        onClick = { state.setTtsEngine(TtsEngine.WINDOWS_SAPI) },
                        label = { Text(s.windowsBuiltInTts) }
                    )
                    FilterChip(
                        selected = state.audioState.ttsEngine == TtsEngine.PIPER_LOCAL,
                        onClick = { state.setTtsEngine(TtsEngine.PIPER_LOCAL) },
                        label = { Text(s.piperLocalTts) }
                    )
                }

                Text(s.ttsLanguage)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppLanguage.entries.forEach { lang ->
                        FilterChip(
                            selected = state.audioState.ttsLanguage == lang,
                            onClick = { state.setTtsLanguage(lang) },
                            label = { Text(lang.nativeName) }
                        )
                    }
                }

                if (state.piperStatus.supportedOnPlatform) {
                    val ready = state.piperStatus.isReadyFor(state.audioState.ttsLanguage)
                    Text(
                        text = state.piperStatus.statusText,
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (!ready) {
                        OutlinedButton(
                            enabled = !state.piperStatus.isDownloading,
                            onClick = { state.setupPiper(state.audioState.ttsLanguage) }
                        ) {
                            Text(if (state.piperStatus.isDownloading) "Downloading..." else s.setupPiper)
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text("Offline Audio Cache")
                    Switch(
                        checked = bookId in state.audioState.offlineCachedBookIds,
                        onCheckedChange = { state.toggleOfflineAudio(bookId) }
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text(s.close) }
        }
    )
}
