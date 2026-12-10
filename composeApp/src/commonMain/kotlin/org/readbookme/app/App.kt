package org.readbookme.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import org.readbookme.app.domain.model.AppBackgroundPreset
import org.readbookme.app.domain.model.ReaderThemeMode
import org.readbookme.app.state.AppScreen
import org.readbookme.app.state.ReadBookMeStateHolder
import org.readbookme.app.ui.components.BackupAndMoonDialog
import org.readbookme.app.ui.components.DictionaryLookupDialog
import org.readbookme.app.ui.components.GlobalSettingsDialog
import org.readbookme.app.ui.components.LibraryScreen
import org.readbookme.app.ui.components.ReaderScreen
import org.readbookme.app.ui.components.ReadingStatsDialog
import org.readbookme.app.ui.components.WebCaptureDialog
import org.readbookme.app.ui.theme.ReadBookMeAppTheme

@Composable
fun App(stateHolder: ReadBookMeStateHolder = remember { ReadBookMeStateHolder() }) {
    var showWebCapture by remember { mutableStateOf(false) }
    var showDictionaries by remember { mutableStateOf(false) }
    var showBackup by remember { mutableStateOf(false) }
    var showStats by remember { mutableStateOf(false) }
    var showGlobalSettings by remember { mutableStateOf(false) }

    val activeBook = stateHolder.activeBook()
    val isDark = stateHolder.isNightMode ||
        (activeBook?.let { stateHolder.settingsFor(it.id).themeMode == ReaderThemeMode.DARK } ?: false)
    val isRtl = stateHolder.language.isRtl || (activeBook?.language == "ar")

    CompositionLocalProvider(
        LocalLayoutDirection provides if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    ) {
        ReadBookMeAppTheme(darkTheme = isDark) {
            Box(modifier = Modifier.fillMaxSize()) {
                val bgBmp = stateHolder.backgroundImageBitmap
                when {
                    stateHolder.backgroundPreset == AppBackgroundPreset.CUSTOM_IMAGE && bgBmp != null -> {
                        Image(
                            bitmap = bgBmp,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        val scrimBase = if (isDark) Color.Black else Color.White
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(scrimBase.copy(alpha = stateHolder.backgroundOverlayAlpha))
                        )
                    }
                    stateHolder.backgroundPreset != AppBackgroundPreset.DEFAULT &&
                        stateHolder.backgroundPreset != AppBackgroundPreset.CUSTOM_IMAGE -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(stateHolder.backgroundPreset.colorHex))
                        )
                    }
                }

                when (stateHolder.currentScreen) {
                    AppScreen.LIBRARY -> LibraryScreen(
                        state = stateHolder,
                        onOpenWebCapture = { showWebCapture = true },
                        onOpenDictionaries = { showDictionaries = true },
                        onOpenBackup = { showBackup = true },
                        onOpenStats = { showStats = true },
                        onOpenSettings = { showGlobalSettings = true }
                    )
                    AppScreen.READER -> ReaderScreen(state = stateHolder)
                }
            }

            if (showWebCapture) {
                WebCaptureDialog(state = stateHolder, onDismiss = { showWebCapture = false })
            }
            if (showDictionaries) {
                DictionaryLookupDialog(
                    initialWord = "kotlin",
                    state = stateHolder,
                    onDismiss = { showDictionaries = false }
                )
            }
            if (showBackup) {
                BackupAndMoonDialog(state = stateHolder, onDismiss = { showBackup = false })
            }
            if (showStats) {
                ReadingStatsDialog(state = stateHolder, onDismiss = { showStats = false })
            }
            if (showGlobalSettings) {
                GlobalSettingsDialog(state = stateHolder, onDismiss = { showGlobalSettings = false })
            }
        }
    }
}
