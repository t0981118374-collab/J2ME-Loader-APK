package com.example.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

enum class LogChannel(val key: String, val label: String) {
    ALL("all", "Tất cả"),
    APP("app", "App"),
    GAME("game", "Game"),
    BUILD("build", "Build")
}

enum class LogLevel(val badge: String) {
    INFO("INF"),
    WARN("WRN"),
    ERROR("ERR"),
    OK("OK")
}

data class LogEntry(
    val id: Long,
    val timestampMs: Long,
    val timeLabel: String,
    val channel: LogChannel,
    val level: LogLevel,
    val tag: String,
    val message: String
)

class AppLogs(private val context: Context) {
    private val seq = AtomicLong(1L)
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val fileFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())
    private val logDir = File(context.filesDir, "app_logs").apply { mkdirs() }
    private val maxInMemory = 600

    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    @Volatile
    private var paused: Boolean = false

    private val pendingWhilePaused = mutableListOf<LogEntry>()
    private val lock = Any()

    init {
        loadRecentFromDisk()
    }

    fun setPaused(pause: Boolean) {
        synchronized(lock) {
            paused = pause
            if (!pause && pendingWhilePaused.isNotEmpty()) {
                val merged = (_entries.value + pendingWhilePaused).takeLast(maxInMemory)
                pendingWhilePaused.clear()
                _entries.value = merged
            }
        }
    }

    fun log(channel: LogChannel, level: LogLevel, tag: String, message: String) {
        val safeChannel = if (channel == LogChannel.ALL) LogChannel.APP else channel
        val now = System.currentTimeMillis()
        val entry = LogEntry(
            id = seq.getAndIncrement(),
            timestampMs = now,
            timeLabel = synchronized(timeFmt) { timeFmt.format(Date(now)) },
            channel = safeChannel,
            level = level,
            tag = tag,
            message = message
        )
        synchronized(lock) {
            if (paused) {
                pendingWhilePaused.add(entry)
                if (pendingWhilePaused.size > maxInMemory) {
                    pendingWhilePaused.removeAt(0)
                }
            } else {
                _entries.value = (_entries.value + entry).takeLast(maxInMemory)
            }
        }
        appendToDisk(entry)
    }

    fun app(tag: String, msg: String, level: LogLevel = LogLevel.INFO) =
        log(LogChannel.APP, level, tag, msg)

    fun game(tag: String, msg: String, level: LogLevel = LogLevel.INFO) =
        log(LogChannel.GAME, level, tag, msg)

    fun build(tag: String, msg: String, level: LogLevel = LogLevel.INFO) =
        log(LogChannel.BUILD, level, tag, msg)

    fun filtered(channel: LogChannel, errorsOnly: Boolean = false, limit: Int = 500): List<LogEntry> {
        return _entries.value.asSequence()
            .filter { channel == LogChannel.ALL || it.channel == channel }
            .filter { !errorsOnly || it.level == LogLevel.ERROR }
            .toList()
            .takeLast(limit)
    }

    fun formatAsText(channel: LogChannel = LogChannel.ALL, errorsOnly: Boolean = false): String {
        val list = filtered(channel, errorsOnly, limit = maxInMemory)
        if (list.isEmpty()) return "(Trống)"
        return buildString {
            list.forEach { e ->
                append('[')
                append(e.timeLabel)
                append("][")
                append(e.channel.key.uppercase(Locale.US))
                append("][")
                append(e.level.badge)
                append("] ")
                append(e.tag)
                append(": ")
                appendLine(e.message)
            }
        }
    }

    fun exportAllToFile(): File {
        val outFile = File(logDir, "nanoshell_logs.txt")
        outFile.writeText(formatAsText(LogChannel.ALL))
        return outFile
    }

    fun clear(channel: LogChannel = LogChannel.ALL) {
        synchronized(lock) {
            if (channel == LogChannel.ALL) {
                _entries.value = emptyList()
                pendingWhilePaused.clear()
                listOf(LogChannel.APP, LogChannel.GAME, LogChannel.BUILD).forEach { ch ->
                    channelFile(ch).delete()
                }
            } else {
                _entries.value = _entries.value.filter { it.channel != channel }
                pendingWhilePaused.removeAll { it.channel == channel }
                channelFile(channel).delete()
            }
        }
    }

    private fun channelFile(channel: LogChannel): File = File(logDir, "${channel.key}.log")

    private fun appendToDisk(entry: LogEntry) {
        runCatching {
            val file = channelFile(entry.channel)
            if (file.length() > 512_000L) {
                val tail = file.readLines().takeLast(200).joinToString("\n")
                file.writeText(if (tail.isEmpty()) "" else "$tail\n")
            }
            val ts = synchronized(fileFmt) { fileFmt.format(Date(entry.timestampMs)) }
            val line = "${entry.timestampMs}|$ts|${entry.level.name}|${entry.tag}|${
                entry.message.replace("\n", "\\n")
            }\n"
            file.appendText(line)
        }
    }

    private fun loadRecentFromDisk() {
        val loaded = mutableListOf<LogEntry>()
        listOf(LogChannel.APP, LogChannel.GAME, LogChannel.BUILD).forEach { ch ->
            val file = channelFile(ch)
            if (!file.exists()) return@forEach
            runCatching {
                file.readLines().takeLast(80).forEach { raw ->
                    val parts = raw.split('|', limit = 5)
                    if (parts.size == 5) {
                        val ms = parts[0].toLongOrNull() ?: System.currentTimeMillis()
                        val timeOnly = parts[1].substringAfter(' ').substringBefore('.')
                        val lvl = runCatching { LogLevel.valueOf(parts[2]) }.getOrDefault(LogLevel.INFO)
                        loaded.add(
                            LogEntry(
                                id = seq.getAndIncrement(),
                                timestampMs = ms,
                                timeLabel = timeOnly,
                                channel = ch,
                                level = lvl,
                                tag = parts[3],
                                message = parts[4].replace("\\n", "\n")
                            )
                        )
                    }
                }
            }
        }
        _entries.value = loaded.sortedBy { it.timestampMs }.takeLast(maxInMemory)
    }
}
