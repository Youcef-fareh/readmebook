package org.readbookme.app.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.readbookme.app.data.storage.PlatformBridge
import org.readbookme.app.domain.model.AppBackgroundPreset
import org.readbookme.app.domain.model.PiperVoiceCatalog
import org.readbookme.app.domain.model.TtsEngine
import org.readbookme.app.i18n.AppLanguage
import org.readbookme.app.logging.AppLogger
import org.readbookme.app.state.ReadBookMeStateHolder

@Composable
fun WebCaptureDialog(
    state: ReadBookMeStateHolder,
    onDismiss: () -> Unit
) {
    val s = state.strings
    var url by remember { mutableStateOf("https://example.org/article") }
    var title by remember { mutableStateOf("") }
    var htmlOrText by remember { mutableStateOf("") }
    var isWebNovel by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.webCapture) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("URL") }, singleLine = true)
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title (optional)") }, singleLine = true)
                OutlinedTextField(
                    value = htmlOrText,
                    onValueChange = { htmlOrText = it },
                    label = { Text("Paste HTML or Article / Web Novel Chapters") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = isWebNovel, onCheckedChange = { isWebNovel = it })
                    Text("Split into Web Novel chapters")
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                state.clipWebPage(url, title, htmlOrText, isWebNovel)
                onDismiss()
            }) { Text(s.save) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(s.cancel) }
        }
    )
}

@Composable
fun DictionaryLookupDialog(
    initialWord: String,
    state: ReadBookMeStateHolder,
    onDismiss: () -> Unit
) {
    val s = state.strings
    var query by remember { mutableStateOf(initialWord) }
    var packName by remember { mutableStateOf("") }
    var packContent by remember { mutableStateOf("") }
    var showImport by remember { mutableStateOf(false) }
    val results = remember(query, state.dictionaryPacks.size) { state.lookupWord(query) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.dictionaries) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(s.dictionaryLookup) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (results.isEmpty()) {
                    Text("No entries found for '$query'.", style = MaterialTheme.typography.bodySmall)
                } else {
                    results.take(6).forEach { entry ->
                        Text(
                            text = "${entry.term} ${entry.reading} (${entry.partOfSpeech}) — ${entry.definition} [${entry.packName}]",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                TextButton(onClick = { showImport = !showImport }) {
                    Text(if (showImport) "Hide Pack Importer" else "Import Yomitan / TSV Dictionary Pack")
                }

                if (showImport) {
                    OutlinedTextField(
                        value = packName,
                        onValueChange = { packName = it },
                        label = { Text("Pack Name") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = packContent,
                        onValueChange = { packContent = it },
                        label = { Text("Yomitan JSON or TSV (term\\tdefinition)") },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp)
                    )
                    Button(onClick = {
                        state.importDictionaryPack(packName, packContent)
                        showImport = false
                    }) { Text("Load Pack") }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text(s.close) }
        }
    )
}

@Composable
fun BackupAndMoonDialog(
    state: ReadBookMeStateHolder,
    onDismiss: () -> Unit
) {
    val s = state.strings
    var payload by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.backupRestore) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(state.capabilities.storageQuotaNote, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        payload = state.exportBackupSummary()
                        feedback = "Exported full backup."
                    }) { Text(s.exportBackup) }
                    OutlinedButton(onClick = {
                        val ok = state.restoreBackupSummary(payload)
                        feedback = if (ok) "Backup restored." else "Invalid backup payload."
                    }) { Text(s.restoreBackup) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val targetId = state.activeBookId ?: state.books.firstOrNull()?.id
                    OutlinedButton(
                        enabled = targetId != null,
                        onClick = {
                            if (targetId != null) {
                                payload = state.exportMoonPlusForBook(targetId)
                                feedback = "Exported Moon+ annotations."
                            }
                        }
                    ) { Text(s.exportMoonPlus) }
                    OutlinedButton(
                        enabled = targetId != null,
                        onClick = {
                            if (targetId != null) {
                                val count = state.importMoonPlusForBook(targetId, payload)
                                feedback = "Imported $count Moon+ highlight(s)."
                            }
                        }
                    ) { Text(s.importMoonPlus) }
                }
                feedback?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
                OutlinedTextField(
                    value = payload,
                    onValueChange = { payload = it },
                    label = { Text("Backup / Moon+ Data") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp)
                )
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text(s.close) }
        }
    )
}

@Composable
fun GlobalSettingsDialog(
    state: ReadBookMeStateHolder,
    onDismiss: () -> Unit
) {
    val s = state.strings
    var showLogs by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.settings) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(s.language, style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppLanguage.entries.forEach { lang ->
                        FilterChip(
                            selected = state.language == lang,
                            onClick = { state.setAppLanguage(lang) },
                            label = { Text(lang.nativeName) }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(s.nightMode)
                    Switch(checked = state.isNightMode, onCheckedChange = { state.toggleNightMode(it) })
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(s.invertPdfNight)
                    Switch(checked = state.invertPdfInNightMode, onCheckedChange = { state.updateInvertPdfInNightMode(it) })
                }

                Text(s.appBackground, style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AppBackgroundPreset.entries.filter { it != AppBackgroundPreset.CUSTOM_IMAGE }.forEach { preset ->
                        FilterChip(
                            selected = state.backgroundPreset == preset,
                            onClick = { state.updateBackgroundPreset(preset) },
                            label = { Text(preset.name.replace("_", " ")) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { state.chooseBackgroundPicture() }) {
                        Text(s.choosePicture)
                    }
                    if (state.backgroundImageBitmap != null) {
                        TextButton(onClick = { state.clearBackgroundPicture() }) {
                            Text(s.clearPicture)
                        }
                    }
                }
                if (state.backgroundPreset == AppBackgroundPreset.CUSTOM_IMAGE && state.backgroundImageBitmap != null) {
                    Text("${s.backgroundDim}: ${(state.backgroundOverlayAlpha * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = state.backgroundOverlayAlpha,
                        onValueChange = { state.updateBackgroundOverlayAlpha(it) },
                        valueRange = 0.15f..0.92f
                    )
                }

                Text(s.ttsEngine, style = MaterialTheme.typography.labelLarge)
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

                Text(s.ttsLanguage, style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppLanguage.entries.forEach { lang ->
                        val installed = lang in state.piperStatus.installedLanguages
                        FilterChip(
                            selected = state.audioState.ttsLanguage == lang,
                            onClick = { state.setTtsLanguage(lang) },
                            label = { Text(if (installed) "${lang.nativeName} ✓" else lang.nativeName) }
                        )
                    }
                }

                if (state.piperStatus.supportedOnPlatform) {
                    val selectedVoice = PiperVoiceCatalog.forLanguage(state.audioState.ttsLanguage)
                    Text(
                        text = "Voice: ${selectedVoice.displayName}\n${state.piperStatus.statusText}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    state.piperStatus.lastError?.let { err ->
                        Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = !state.piperStatus.isDownloading,
                            onClick = { state.setupPiper(state.audioState.ttsLanguage) }
                        ) {
                            Text(
                                when {
                                    state.piperStatus.isDownloading -> "Downloading..."
                                    state.piperStatus.isReadyFor(state.audioState.ttsLanguage) -> "${s.piperReady} ✓"
                                    else -> s.setupPiper
                                }
                            )
                        }
                        OutlinedButton(onClick = { state.refreshPiperStatus() }) {
                            Text("Refresh")
                        }
                    }
                } else {
                    Text(state.piperStatus.statusText, style = MaterialTheme.typography.bodySmall)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(s.reducedMotion)
                    Switch(checked = state.reducedMotion, onCheckedChange = { state.reducedMotion = it })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(s.highContrast)
                    Switch(checked = state.highContrast, onCheckedChange = { state.highContrast = it })
                }
                Text(
                    text = "Reader Bridge: ${state.readerBridge.engineName}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    text = state.capabilities.storageQuotaNote,
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedButton(onClick = { showLogs = true }) {
                    Text("View Error Logs")
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text(s.close) }
        }
    )

    if (showLogs) {
        AppLogsDialog(onDismiss = { showLogs = false })
    }
}

@Composable
fun AppLogsDialog(onDismiss: () -> Unit) {
    var logsText by remember { mutableStateOf(AppLogger.getLogsText().ifBlank { "No errors logged." }) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("App Logs") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Log file: ${PlatformBridge.logDirectoryPath()}",
                    style = MaterialTheme.typography.labelSmall
                )
                OutlinedTextField(
                    value = logsText,
                    onValueChange = {},
                    readOnly = true,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 320.dp)
                )
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("Close") }
        },
        dismissButton = {
            TextButton(onClick = {
                AppLogger.clearLogs()
                logsText = "Logs cleared."
            }) { Text("Clear") }
        }
    )
}

@Composable
fun ReadingStatsDialog(
    state: ReadBookMeStateHolder,
    onDismiss: () -> Unit
) {
    val stats = state.readingStats()
    val s = state.strings
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.readingStatsTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${s.allBooks}: ${stats.totalBooks}", style = MaterialTheme.typography.bodyMedium)
                Text("${s.readingNow}: ${stats.booksReading}", style = MaterialTheme.typography.bodyMedium)
                Text("${s.finished}: ${stats.booksFinished}", style = MaterialTheme.typography.bodyMedium)
                Text("${s.wordsRead}: ${stats.estimatedWordsRead}", style = MaterialTheme.typography.bodyMedium)
                Text("${s.highlights}: ${stats.totalHighlights}", style = MaterialTheme.typography.bodyMedium)
                Text("${s.bookmarks}: ${stats.totalBookmarks}", style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text(s.close) }
        }
    )
}
