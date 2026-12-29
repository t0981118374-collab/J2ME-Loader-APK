package com.example.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class TerminalEngine(
    private val storage: StorageRouter,
    private val j2meClient: J2meClient,
    private val logs: AppLogs
) {
    private val seq = AtomicLong(1L)
    private val _lines = MutableStateFlow(
        listOf(
            entry("NanoShell Hub Terminal v1.0 (offline)", TerminalLineKind.SYSTEM),
            entry("Gõ 'help' để xem lệnh Hub, hoặc nhập lệnh shell Android.", TerminalLineKind.SYSTEM)
        )
    )
    val lines: StateFlow<List<TerminalEntry>> = _lines.asStateFlow()

    private val _history = MutableStateFlow<List<String>>(emptyList())
    val history: StateFlow<List<String>> = _history.asStateFlow()

    private fun entry(text: String, kind: TerminalLineKind) = TerminalEntry(
        id = seq.getAndIncrement(),
        text = text,
        kind = kind
    )

    private fun append(text: String, kind: TerminalLineKind) {
        val current = _lines.value
        val updated = (current + entry(text, kind)).takeLast(300)
        _lines.value = updated
    }

    fun clear() {
        _lines.value = listOf(entry("Đã xóa màn hình terminal.", TerminalLineKind.SYSTEM))
    }

    suspend fun execute(rawInput: String): String {
        val cmd = rawInput.trim()
        if (cmd.isEmpty()) return ""
        _history.value = (_history.value.filter { it != cmd } + cmd).takeLast(40)
        append("$ $cmd", TerminalLineKind.INPUT)

        val parts = cmd.split(Regex("\\s+"))
        val head = parts[0].lowercase()
        val output: String
        var kind = TerminalLineKind.OUTPUT

        when (head) {
            "clear" -> {
                clear()
                return ""
            }
            "help" -> {
                output = """
Lệnh nội bộ NanoShell Hub:
  help                    Hiện trợ giúp này
  ping                    Kiểm tra cầu nối & runtime
  status                  Trạng thái game J2ME & backend
  run <path>              Chạy tệp .jar (vd: run @internal/workspace/hello.jar)
  stop | pause | resume   Điều khiển trạng thái game
  text                    Gọi get_text đọc chữ + tọa độ frame
  ram <offset> <len>      Đọc RAM Arena (vd: ram 0 32)
  write_ram <off> <hex>   Ghi hex vào RAM Arena
  key <code...>           Gửi phím (LEFT, RIGHT, UP, DOWN, FIRE, NUM1)
  profile                 Xem GameProfile đang nạp
  ls [path]               Liệt kê @internal hoặc @shared
  cat <path>              Đọc tệp văn bản
  clear                   Xóa terminal
Hoặc nhập lệnh Linux/Android (/system/bin/sh -c ...)
                """.trimIndent()
                kind = TerminalLineKind.SYSTEM
            }
            "ping" -> {
                output = "pong | backend=${j2meClient.backendLabel.value} | shared=${storage.isSharedGranted()}"
                kind = TerminalLineKind.SUCCESS
            }
            "status" -> {
                output = j2meClient.getStatusJson().toString(2)
                kind = TerminalLineKind.SUCCESS
            }
            "run" -> {
                val target = parts.drop(1).joinToString(" ").ifBlank { "@internal/workspace/hello.jar" }
                val res = withContext(Dispatchers.IO) { j2meClient.startJar(target) }
                output = res.toString(2)
                kind = if (res.optBoolean("ok")) TerminalLineKind.SUCCESS else TerminalLineKind.ERROR
            }
            "stop" -> {
                output = j2meClient.stop().toString()
                kind = TerminalLineKind.SYSTEM
            }
            "pause" -> {
                output = j2meClient.pause(true).toString()
            }
            "resume" -> {
                output = j2meClient.pause(false).toString()
            }
            "text" -> {
                val res = j2meClient.getText()
                output = res.toString(2)
                kind = if (res.optBoolean("ok")) TerminalLineKind.SUCCESS else TerminalLineKind.ERROR
            }
            "ram" -> {
                val off = parts.getOrNull(1)?.toIntOrNull() ?: 0
                val len = parts.getOrNull(2)?.toIntOrNull() ?: 64
                val res = j2meClient.readRam(off, len)
                output = res.toString(2)
                kind = if (res.optBoolean("ok")) TerminalLineKind.SUCCESS else TerminalLineKind.ERROR
            }
            "write_ram" -> {
                val off = parts.getOrNull(1)?.toIntOrNull() ?: 0
                val hex = parts.getOrNull(2).orEmpty()
                val res = j2meClient.writeRam(off, hex)
                output = res.toString(2)
                kind = if (res.optBoolean("ok")) TerminalLineKind.SUCCESS else TerminalLineKind.ERROR
            }
            "key" -> {
                val code = parts.getOrNull(1) ?: "FIRE"
                val res = j2meClient.sendKey(code, fromAi = false)
                output = res.toString()
                kind = if (res.optBoolean("ok")) TerminalLineKind.SUCCESS else TerminalLineKind.ERROR
            }
            "profile" -> {
                val p = j2meClient.activeProfile.value
                output = p?.toJson()?.toString(2) ?: "(Chưa có profile cho game hiện tại)"
            }
            "ls" -> {
                val path = parts.drop(1).joinToString(" ").ifBlank { "@internal/workspace" }
                when (val r = withContext(Dispatchers.IO) { storage.listEntries(path) }) {
                    is StorageResult.Ok -> {
                        output = if (r.data.isEmpty()) "(Thư mục trống)"
                        else r.data.joinToString("\n") { e ->
                            val mark = if (e.isDirectory) "[DIR] " else "      "
                            "$mark${e.name}  (${if (e.isDirectory) "-" else "${e.sizeBytes}B"})"
                        }
                    }
                    is StorageResult.Err -> {
                        output = "${r.code}: ${r.message}"
                        kind = TerminalLineKind.ERROR
                    }
                }
            }
            "cat" -> {
                val path = parts.drop(1).joinToString(" ")
                if (path.isBlank()) {
                    output = "Thiếu đường dẫn tệp. Vd: cat @internal/workspace/README.txt"
                    kind = TerminalLineKind.ERROR
                } else {
                    when (val r = withContext(Dispatchers.IO) { storage.readText(path, maxBytes = 16_000) }) {
                        is StorageResult.Ok -> output = r.data
                        is StorageResult.Err -> {
                            output = "${r.code}: ${r.message}"
                            kind = TerminalLineKind.ERROR
                        }
                    }
                }
            }
            else -> {
                val shellRes = runLocalShell(cmd)
                output = shellRes.first
                kind = if (shellRes.second == 0) TerminalLineKind.OUTPUT else TerminalLineKind.ERROR
            }
        }

        if (output.isNotBlank()) append(output, kind)
        logs.app("Term", "$ $cmd -> ${if (kind == TerminalLineKind.ERROR) "ERR" else "OK"}")
        return output
    }

    private suspend fun runLocalShell(command: String): Pair<String, Int> = withContext(Dispatchers.IO) {
        runCatching {
            val pb = ProcessBuilder("/system/bin/sh", "-c", command)
            pb.directory(storage.workspaceDir)
            pb.environment()["AI_INTERNAL_ROOT"] = storage.internalRoot.absolutePath
            pb.environment()["AI_WORKSPACE_ROOT"] = storage.workspaceDir.absolutePath
            pb.environment()["AI_SOCKET_DIR"] = storage.socketsDir.absolutePath
            pb.redirectErrorStream(true)
            val proc = pb.start()
            val finished = proc.waitFor(8, TimeUnit.SECONDS)
            val outText = BufferedReader(InputStreamReader(proc.inputStream)).use { br ->
                br.readText().take(12_000)
            }.trimEnd()
            if (!finished) {
                proc.destroyForcibly()
                return@withContext ("Timeout 8s: $outText" to -1)
            }
            val code = proc.exitValue()
            val body = outText.ifEmpty { "(exit $code)" }
            body to code
        }.getOrElse { ex ->
            ("Lỗi shell: ${ex.message}" to -1)
        }
    }
}
