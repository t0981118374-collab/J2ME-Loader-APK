package com.example.core

import android.webkit.JavascriptInterface
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

class StudioBridge(
    private val storage: StorageRouter,
    private val j2meClient: J2meClient,
    private val terminal: TerminalEngine,
    private val logs: AppLogs,
    private val apiKeyProvider: () -> String,
    private val permissionsProvider: () -> BridgePermissions,
    private val onConsumeAutoReply: () -> Boolean,
    private val onPlaygroundAction: (String, JSONObject) -> JSONObject,
    private val onShowHtml: (String) -> Unit,
    private val onProgress: (ProgressState) -> Unit,
    private val onNotify: (NoticeBanner) -> Unit,
    private val onResetRam: () -> JSONObject,
    private val onRefreshExplorer: () -> Unit
) {
    @JavascriptInterface
    fun ping(): String {
        return JSONObject()
            .put("ok", true)
            .put("app", "NanoShell")
            .put("backend", j2meClient.backendLabel.value)
            .put("gameStatus", j2meClient.status.value.name)
            .put("sharedGranted", storage.isSharedGranted())
            .toString()
    }

    @JavascriptInterface
    fun canExecuteAutoCommands(): Boolean = permissionsProvider().allowAutoCommands

    @JavascriptInterface
    fun shouldAutoReply(): Boolean {
        val p = permissionsProvider()
        if (!p.allowAutoReplyToPerchance) return false
        return if (p.oneShotAutoReplyOnly) p.autoReplyQuota > 0 else true
    }

    @JavascriptInterface
    fun consumeAutoReplyTurn(): Boolean = onConsumeAutoReply()

    @JavascriptInterface
    fun callWithToken(token: String, command: String, jsonArgs: String?): String {
        if (token != apiKeyProvider()) {
            return JSONObject().put("ok", false).put("error", "INVALID_TOKEN").toString()
        }
        return call(command, jsonArgs)
    }

    @JavascriptInterface
    fun call(command: String, jsonArgs: String?): String {
        val cmd = command.trim().lowercase()
        val args = runCatching {
            if (jsonArgs.isNullOrBlank()) JSONObject() else JSONObject(jsonArgs)
        }.getOrElse { JSONObject() }

        logs.app("Bridge", "cmd=$cmd args=${args.toString().take(160)}")
        val res = runCatching { dispatch(cmd, args) }.getOrElse { ex ->
            logs.app("Bridge", "Lỗi lệnh '$cmd': ${ex.message}", LogLevel.ERROR)
            JSONObject().put("ok", false).put("error", "EXCEPTION").put("message", ex.message ?: "Lỗi")
        }
        return res.toString()
    }

    private fun dispatch(cmd: String, args: JSONObject): JSONObject = when (cmd) {
        "ping" -> JSONObject(ping())
        "help" -> JSONObject().put("ok", true).put("commands", BridgePromptBuilder.buildSamplePrompt())
        "get_state" -> JSONObject()
            .put("ok", true)
            .put("game", j2meClient.getStatusJson())
            .put("sharedGranted", storage.isSharedGranted())
            .put("permissions", JSONObject()
                .put("autoCommands", permissionsProvider().allowAutoCommands)
                .put("autoReply", permissionsProvider().allowAutoReplyToPerchance)
                .put("quota", permissionsProvider().autoReplyQuota)
            )

        // Playground & UI controls
        "start_work", "done_work", "tap", "toggle", "set_color", "set_text", "set_level" ->
            onPlaygroundAction(cmd, args)

        "show_progress" -> {
            val label = args.optString("label", "AI đang xử lý...")
            val frac = if (args.has("value")) args.optDouble("value").toFloat().coerceIn(0f, 1f) else null
            onProgress(ProgressState(visible = true, label = label, fraction = frac))
            JSONObject().put("ok", true)
        }
        "hide_progress" -> {
            onProgress(ProgressState(visible = false))
            JSONObject().put("ok", true)
        }
        "show_html" -> {
            val html = args.optString("html", "")
            onShowHtml(html)
            onNotify(NoticeBanner("AI vừa cập nhật trang HTML", MainTab.SCREEN, ScreenMode.HTML))
            JSONObject().put("ok", true)
        }
        "show_file" -> {
            val path = args.optString("path", "")
            when (val r = storage.readText(path)) {
                is StorageResult.Ok -> {
                    onShowHtml(r.data)
                    onNotify(NoticeBanner("AI mở tệp HTML: ${path.substringAfterLast('/')}", MainTab.SCREEN, ScreenMode.HTML))
                    JSONObject().put("ok", true)
                }
                is StorageResult.Err -> JSONObject().put("ok", false).put("error", r.code).put("message", r.message)
            }
        }

        // J2ME Game Runtime (NanoShell hybrid protocol)
        "game_status" -> j2meClient.getStatusJson()
        "run_jar", "run_game" -> {
            val path = args.optString("path").ifBlank { "@internal/workspace/hello.jar" }
            j2meClient.startJar(path)
        }
        "stop_game" -> j2meClient.stop()
        "pause_game" -> j2meClient.pause(args.optBoolean("enabled", true))
        "get_text" -> j2meClient.getText()
        "read_ram" -> j2meClient.readRam(args.optInt("offset", 0), args.optInt("len", 64))
        "write_ram" -> j2meClient.writeRam(args.optInt("offset", 0), args.optString("hex", ""))
        "save_state" -> j2meClient.saveState(args.optString("path").ifBlank { null })
        "load_state" -> j2meClient.loadState(args.optString("path").ifBlank { null })
        "key" -> j2meClient.sendKey(args.optString("code", "FIRE"), fromAi = true)
        "swipe" -> j2meClient.sendSwipe(
            args.optInt("x1", 120), args.optInt("y1", 180),
            args.optInt("x2", 120), args.optInt("y2", 120),
            fromAi = true
        )
        "screenshot", "get_frame" -> j2meClient.captureScreenshot()

        // Game Profile & Macro JSON
        "load_profile" -> {
            val id = args.optString("gameId").ifBlank { j2meClient.gameId.value }
            val p = storage.loadGameProfile(id)
            if (p != null) JSONObject().put("ok", true).put("profile", p.toJson())
            else JSONObject().put("ok", false).put("error", "PROFILE_NOT_FOUND").put("gameId", id)
        }
        "save_profile" -> {
            val id = args.optString("gameId").ifBlank { j2meClient.gameId.value.ifBlank { "game" } }
            val data = args.optJSONObject("data") ?: args
            val profile = GameProfile.fromJson(id, data)
            when (val r = storage.saveGameProfile(profile)) {
                is StorageResult.Ok -> {
                    j2meClient.reloadActiveProfile()
                    onRefreshExplorer()
                    JSONObject().put("ok", true).put("path", r.data)
                }
                is StorageResult.Err -> JSONObject().put("ok", false).put("error", r.code).put("message", r.message)
            }
        }

        // Dual-zone storage (@internal & @shared)
        "list_dir" -> {
            val path = args.optString("path", "@internal/workspace")
            when (val r = storage.listEntries(path)) {
                is StorageResult.Ok -> {
                    val arr = JSONArray()
                    r.data.forEach { e ->
                        arr.put(
                            JSONObject()
                                .put("name", e.name)
                                .put("path", e.path)
                                .put("isDir", e.isDirectory)
                                .put("size", e.sizeBytes)
                        )
                    }
                    JSONObject().put("ok", true).put("path", path).put("entries", arr)
                }
                is StorageResult.Err -> JSONObject().put("ok", false).put("error", r.code).put("message", r.message)
            }
        }
        "read_file" -> {
            val path = args.optString("path", "")
            when (val r = storage.readText(path)) {
                is StorageResult.Ok -> JSONObject().put("ok", true).put("path", path).put("content", r.data)
                is StorageResult.Err -> JSONObject().put("ok", false).put("error", r.code).put("message", r.message)
            }
        }
        "write_file" -> {
            val path = args.optString("path", "")
            val content = args.optString("content", "")
            when (val r = storage.writeText(path, content)) {
                is StorageResult.Ok -> {
                    onRefreshExplorer()
                    JSONObject().put("ok", true).put("path", r.data)
                }
                is StorageResult.Err -> JSONObject().put("ok", false).put("error", r.code).put("message", r.message)
            }
        }
        "replace" -> {
            val path = args.optString("path", "")
            val find = args.optString("find", "")
            val rep = args.optString("replace", "")
            when (val r = storage.replaceInFile(path, find, rep)) {
                is StorageResult.Ok -> {
                    onRefreshExplorer()
                    JSONObject().put("ok", true).put("replacements", r.data)
                }
                is StorageResult.Err -> JSONObject().put("ok", false).put("error", r.code).put("message", r.message)
            }
        }
        "search" -> {
            val path = args.optString("path", "@internal/workspace")
            val q = args.optString("query", "")
            when (val r = storage.searchInDir(path, q)) {
                is StorageResult.Ok -> JSONObject().put("ok", true).put("hits", JSONArray(r.data))
                is StorageResult.Err -> JSONObject().put("ok", false).put("error", r.code).put("message", r.message)
            }
        }
        "zip" -> {
            val src = args.optString("path", "")
            val out = args.optString("out", "$src.zip")
            when (val r = storage.zipPath(src, out)) {
                is StorageResult.Ok -> {
                    onRefreshExplorer()
                    JSONObject().put("ok", true).put("out", r.data)
                }
                is StorageResult.Err -> JSONObject().put("ok", false).put("error", r.code).put("message", r.message)
            }
        }
        "unzip" -> {
            val src = args.optString("path", "")
            val out = args.optString("out", "@internal/workspace/extracted")
            when (val r = storage.unzipPath(src, out)) {
                is StorageResult.Ok -> {
                    onRefreshExplorer()
                    JSONObject().put("ok", true).put("out", r.data)
                }
                is StorageResult.Err -> JSONObject().put("ok", false).put("error", r.code).put("message", r.message)
            }
        }

        // Terminal, logs & memory
        "term_exec" -> {
            if (!permissionsProvider().allowTerminalExec) {
                return JSONObject().put("ok", false).put("error", "TERMINAL_DISABLED")
            }
            val command = args.optString("command", "")
            val out = runBlocking { terminal.execute(command) }
            JSONObject().put("ok", true).put("output", out)
        }
        "read_log" -> {
            val ch = when (args.optString("channel", "all").lowercase()) {
                "game" -> LogChannel.GAME
                "build" -> LogChannel.BUILD
                "app" -> LogChannel.APP
                else -> LogChannel.ALL
            }
            JSONObject().put("ok", true).put("log", logs.formatAsText(ch))
        }
        "memory_status" -> {
            val rt = Runtime.getRuntime()
            val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
            val maxMb = rt.maxMemory() / (1024 * 1024)
            JSONObject().put("ok", true).put("usedMb", usedMb).put("maxMb", maxMb)
        }
        "reset_ram" -> onResetRam()
        else -> JSONObject().put("ok", false).put("error", "UNKNOWN_CMD").put("cmd", cmd)
    }
}
