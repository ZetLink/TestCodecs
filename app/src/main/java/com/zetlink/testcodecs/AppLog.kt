package com.zetlink.testcodecs

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class LogLevel { INFO, WARN, ERROR }

data class LogEntry(val timeMs: Long, val level: LogLevel, val message: String)

/** Escribe en Logcat (tag [TAG]) y conserva las entradas para mostrarlas en la app. */
object AppLog {
    const val TAG = "TestCodecs"
    private const val MAX_ENTRIES = 1000

    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    fun i(message: String) {
        Log.i(TAG, message)
        add(LogLevel.INFO, message)
    }

    fun w(message: String, error: Throwable? = null) {
        Log.w(TAG, message, error)
        add(LogLevel.WARN, message.withCause(error))
    }

    fun e(message: String, error: Throwable? = null) {
        Log.e(TAG, message, error)
        add(LogLevel.ERROR, message.withCause(error))
    }

    private fun add(level: LogLevel, message: String) {
        val entry = LogEntry(System.currentTimeMillis(), level, message)
        _entries.update { (it + entry).takeLast(MAX_ENTRIES) }
    }

    private fun String.withCause(error: Throwable?): String {
        val causes = generateSequence(error) { it.cause }.take(5).toList()
        return if (causes.isEmpty()) this else this + causes.joinToString("") { "\n  ↳ $it" }
    }
}
