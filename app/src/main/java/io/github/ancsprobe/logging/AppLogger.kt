package io.github.ancsprobe.logging

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class LogEntry(
    val timestampMillis: Long,
    val level: Level,
    val message: String,
) {
    enum class Level { DEBUG, INFO, WARN, ERROR }

    fun displayText(): String {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(timestampMillis))
        return "$time ${level.name.first()} $message"
    }
}

class AppLogger(
    context: Context,
    private val capacity: Int = 200,
) {
    private val diagnosticFile = File(context.applicationContext.filesDir, DIAGNOSTIC_FILE_NAME)
    private val fileExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WristRelay-DiagnosticWriter").apply { isDaemon = true }
    }
    private val mutableEntries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = mutableEntries.asStateFlow()
    private var sessionId = newSessionId()

    init {
        queuePersistentLine(
            "${formatTimestamp(System.currentTimeMillis())} I session=$sessionId " +
                "logger_started file=${diagnosticFile.absolutePath}",
        )
    }

    @Synchronized
    fun startSession(reason: String) {
        sessionId = newSessionId()
        append(LogEntry.Level.INFO, "diagnostic_session_started id=$sessionId reason=$reason")
    }

    @Synchronized
    fun d(message: String) = append(LogEntry.Level.DEBUG, message)

    @Synchronized
    fun i(message: String) = append(LogEntry.Level.INFO, message)

    @Synchronized
    fun w(message: String) = append(LogEntry.Level.WARN, message)

    @Synchronized
    fun e(message: String, throwable: Throwable? = null) {
        append(
            LogEntry.Level.ERROR,
            if (throwable == null) message else "$message: ${throwable.javaClass.simpleName}: ${throwable.message}",
        )
    }

    private fun append(level: LogEntry.Level, message: String) {
        val entry = LogEntry(System.currentTimeMillis(), level, message)
        mutableEntries.value = (mutableEntries.value + entry).takeLast(capacity)
        val currentSession = sessionId
        queuePersistentLine(
            "${formatTimestamp(entry.timestampMillis)} ${level.name.first()} " +
                "session=$currentSession $message",
        )
        when (level) {
            LogEntry.Level.DEBUG -> Log.d(TAG, message)
            LogEntry.Level.INFO -> Log.i(TAG, message)
            LogEntry.Level.WARN -> Log.w(TAG, message)
            LogEntry.Level.ERROR -> Log.e(TAG, message)
        }
    }

    fun readPersistentTail(maxChars: Int = 300_000): String = try {
        fileExecutor.submit<String> {
            val previous = File(diagnosticFile.parentFile, "$DIAGNOSTIC_FILE_NAME.previous")
            val text = buildString {
                if (previous.exists()) append(previous.readText())
                if (diagnosticFile.exists()) append(diagnosticFile.readText())
            }
            if (text.length <= maxChars) text else text.takeLast(maxChars)
        }.get(3, TimeUnit.SECONDS)
    } catch (error: Exception) {
        "Unable to read persistent diagnostics: ${error.javaClass.simpleName}: ${error.message}"
    }

    fun close() {
        fileExecutor.shutdown()
        try {
            fileExecutor.awaitTermination(3, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun queuePersistentLine(line: String) {
        if (fileExecutor.isShutdown) return
        fileExecutor.execute {
            try {
                if (diagnosticFile.length() >= MAX_DIAGNOSTIC_BYTES) {
                    rotateDiagnosticFile()
                }
                FileOutputStream(diagnosticFile, true).bufferedWriter().use { writer ->
                    writer.appendLine(line)
                }
            } catch (error: Exception) {
                Log.e(TAG, "Persistent diagnostic write failed", error)
            }
        }
    }

    private fun rotateDiagnosticFile() {
        val previous = File(diagnosticFile.parentFile, "$DIAGNOSTIC_FILE_NAME.previous")
        if (previous.exists()) previous.delete()
        diagnosticFile.renameTo(previous)
    }

    private fun newSessionId(): String = UUID.randomUUID().toString().take(8)

    private fun formatTimestamp(timestampMillis: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).format(Date(timestampMillis))

    companion object {
        const val TAG = "ANCS/BLE"
        // Do not include diagnostics from builds that logged raw notification payloads.
        const val DIAGNOSTIC_FILE_NAME = "wristrelay-diagnostics-v2.log"
        private const val MAX_DIAGNOSTIC_BYTES = 1_000_000L
    }
}
