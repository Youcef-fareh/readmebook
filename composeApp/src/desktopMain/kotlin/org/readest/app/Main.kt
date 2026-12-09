package org.readest.app

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import org.readest.app.data.storage.DesktopLaunchArgs

fun main(args: Array<String>) {
    DesktopLaunchArgs.initialFilePath = args.firstOrNull { it.isNotBlank() && !it.startsWith("-") }
    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = "Readest",
            state = rememberWindowState(width = 1280.dp, height = 840.dp)
        ) {
            App()
        }
    }
}
