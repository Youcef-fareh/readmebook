package org.readbookme.app.logging

import org.readbookme.app.data.storage.PlatformBridge

object AppLogger {
    private const val MAX_ENTRIES = 300
    private val entries = mutableListOf<String>()

    fun info(tag: String, message: String) {
        record("INFO", tag, message, null)
    }

    fun warn(tag: String, message: String) {
        record("WARN", tag, message, null)
    }

    fun error(tag: String, message: String, throwable: Throwable? = null) {
        record("ERROR", tag, message, throwable)
    }

    fun getLogsText(): String {
        val persisted = PlatformBridge.readLogFile()
        return if (!persisted.isNullOrBlank()) persisted else entries.joinToString("\n")
    }

    fun clearLogs() {
        entries.clear()
        PlatformBridge.clearLogFile()
    }

    private fun record(level: String, tag: String, message: String, throwable: Throwable?) {
        val ts = PlatformBridge.currentTimeMillis()
        val stack = throwable?.let { "\n" + it.stackTraceToString().take(1500) } ?: ""
        val line = "[$ts] [$level] [$tag] $message$stack"
        entries.add(line)
        if (entries.size > MAX_ENTRIES) {
            entries.removeAt(0)
        }
        PlatformBridge.appendLogLine(line)
    }
}
