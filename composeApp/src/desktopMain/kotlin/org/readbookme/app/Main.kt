package org.readbookme.app

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import org.readbookme.app.data.storage.DesktopLaunchArgs
import org.readbookme.app.logging.AppLogger

fun main(args: Array<String>) {
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        AppLogger.error("UncaughtException", "Fatal error on thread ${thread.name}", throwable)
    }
    AppLogger.info("Startup", "ReadBookMe Desktop starting (args=${args.size})")
    DesktopLaunchArgs.initialFilePath = args.firstOrNull { it.isNotBlank() && !it.startsWith("-") }
    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = "ReadBookMe",
            state = rememberWindowState(width = 1280.dp, height = 840.dp)
        ) {
            App()
        }
    }
}
