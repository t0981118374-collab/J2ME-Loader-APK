package com.example.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.LocalSocket
import android.net.LocalSocketAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipFile
import kotlin.math.abs

class J2meClient(
    private val context: Context,
    private val storage: StorageRouter,
    private val logs: AppLogs,
    private val onProgress: (ProgressState) -> Unit,
    private val onNotifyUser: (NoticeBanner) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val markerSeq = AtomicLong(1L)
    private val cmdSeq = AtomicLong(1L)

    // Framebuffer IPC contract (32-byte header + RGBA8888 pixels)
    private val ipcMagic = 0x4E4A324D
    private val headerSize = 32
    val frameWidth = 240
    val frameHeight = 320

    private val _status = MutableStateFlow(GameStatus.STOPPED)
    val status: StateFlow<GameStatus> = _status.asStateFlow()

    private val _gameTitle = MutableStateFlow("Chưa nạp game")
    val gameTitle: StateFlow<String> = _gameTitle.asStateFlow()

    private val _gameId = MutableStateFlow("")
    val gameId: StateFlow<String> = _gameId.asStateFlow()

    private val _activeJarPath = MutableStateFlow("")
    val activeJarPath: StateFlow<String> = _activeJarPath.asStateFlow()

    private val _backendLabel = MutableStateFlow("Built-in Harness")
    val backendLabel: StateFlow<String> = _backendLabel.asStateFlow()

    private val _isNativeActive = MutableStateFlow(false)
    val isNativeActive: StateFlow<Boolean> = _isNativeActive.asStateFlow()

    private val _controlMode = MutableStateFlow(ControlMode.DUAL)
    val controlMode: StateFlow<ControlMode> = _controlMode.asStateFlow()

    private val _frameBitmap = MutableStateFlow<Bitmap?>(null)
    val frameBitmap: StateFlow<Bitmap?> = _frameBitmap.asStateFlow()

    private val _lastMarker = MutableStateFlow<TapMarker?>(null)
    val lastMarker: StateFlow<TapMarker?> = _lastMarker.asStateFlow()

    private val _activeProfile = MutableStateFlow<GameProfile?>(null)
    val activeProfile: StateFlow<GameProfile?> = _activeProfile.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _lastTextSnapshot = MutableStateFlow<List<GameTextItem>>(emptyList())
    val lastTextSnapshot: StateFlow<List<GameTextItem>> = _lastTextSnapshot.asStateFlow()

    // Dual-control arbiter
    @Volatile
    private var lastUserInputAtMs: Long = 0L
    private val userGracePeriodMs = 750L

    // Native process & LocalSocket state
    private var nativeProcess: Process? = null
    private var nativeSocket: LocalSocket? = null
    private var nativeWriter: BufferedWriter? = null
    private var readerJob: Job? = null
    private var mappedFrameBuffer: MappedByteBuffer? = null
    private val pendingReplies = ConcurrentHashMap<Long, Pair<CountDownLatch, Array<JSONObject?>>>()

    // Built-in harness loop & RAM arena (4096 bytes little-endian)
    private var harnessLoopJob: Job? = null
    private val arenaLock = Any()
    private val arena = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN)
    private val textLock = Any()
    private var activeTexts: List<GameTextItem> = emptyList()
    private var frameCounter = 0L
    private var harnessScore = 0
    private var harnessHp = 100
    private var harnessMaxHp = 100
    private var harnessMp = 50
    private var harnessLevel = 1
    private var playerX = 120
    private var playerY = 175
    private var enemyX = 120
    private var enemyY = 98
    private var enemyDir = 2
    private var lastAttackFlash = 0
    private var lastActionLabel = "READY"

    private val screenshotFile: File = File(storage.ipcDir, "last_screenshot.png")
    private val framebufferFile: File = File(storage.ipcDir, "framebuffer.bin")
    private val socketFile: File = File(storage.socketsDir, "j2me.sock")

    init {
        refreshBackendAvailability()
        resetArenaToDefaults()
    }

    fun nativeBinaryFile(): File = File(context.applicationInfo.nativeLibraryDir, "libnj2me_cli.so")

    fun hasNativeBinary(): Boolean {
        val f = nativeBinaryFile()
        return f.exists() && f.canExecute()
    }

    fun refreshBackendAvailability() {
        val nativeReady = hasNativeBinary()
        _isNativeActive.value = nativeReady
        _backendLabel.value = if (nativeReady) "Native libnj2me_cli.so" else "Built-in Harness"
    }

    fun setControlMode(mode: ControlMode) {
        _controlMode.value = mode
        logs.game("Control", "Chuyển chế độ điều khiển: ${mode.label}")
    }

    fun cycleControlMode(): ControlMode {
        val next = when (_controlMode.value) {
            ControlMode.DUAL -> ControlMode.USER_ONLY
            ControlMode.USER_ONLY -> ControlMode.AI_ONLY
            ControlMode.AI_ONLY -> ControlMode.DUAL
        }
        setControlMode(next)
        return next
    }

    fun startJar(zonePath: String): JSONObject {
        _lastError.value = null
        _status.value = GameStatus.INSTALLING
        onProgress(ProgressState(visible = true, label = "Đang nạp $zonePath...", fraction = 0.35f))

        val stagedRes = storage.stageJarForRuntime(zonePath)
        if (stagedRes is StorageResult.Err) {
            _status.value = GameStatus.ERROR
            _lastError.value = stagedRes.message
            onProgress(ProgressState(visible = false))
            logs.game("Start", "Lỗi nạp JAR: ${stagedRes.message}", LogLevel.ERROR)
            return JSONObject().put("ok", false).put("error", stagedRes.code).put("message", stagedRes.message)
        }
        val jarFile = (stagedRes as StorageResult.Ok).data
        val midletName = readMidletName(jarFile) ?: jarFile.nameWithoutExtension
        val gId = midletName.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "game" }

        stop()

        _gameTitle.value = midletName
        _gameId.value = gId
        _activeJarPath.value = zonePath
        _activeProfile.value = storage.loadGameProfile(gId)
        _status.value = GameStatus.STARTING
        onProgress(ProgressState(visible = true, label = "Đang khởi động $midletName...", fraction = 0.7f))

        val result = if (hasNativeBinary()) {
            startNativeProcess(jarFile, gId, midletName)
        } else {
            startBuiltInHarness(jarFile, gId, midletName)
        }

        onProgress(ProgressState(visible = false))
        if (result.optBoolean("ok")) {
            onNotifyUser(
                NoticeBanner(
                    message = "Game $midletName đang chạy",
                    targetTab = MainTab.SCREEN,
                    targetScreenMode = ScreenMode.J2ME
                )
            )
        }
        return result
    }

    private fun startNativeProcess(jarFile: File, gId: String, title: String): JSONObject {
        return runCatching {
            val bin = nativeBinaryFile()
            if (socketFile.exists()) socketFile.delete()
            val rmsFolder = File(storage.rmsDir, gId).apply { mkdirs() }
            ensureFrameMmap()

            val pb = ProcessBuilder(
                bin.absolutePath,
                "--jar", jarFile.absolutePath,
                "--sock", socketFile.absolutePath,
                "--frame-mmap", framebufferFile.absolutePath,
                "--rms", rmsFolder.absolutePath
            )
            pb.environment()["AI_INTERNAL_ROOT"] = storage.internalRoot.absolutePath
            pb.redirectErrorStream(true)
            nativeProcess = pb.start()
            _isNativeActive.value = true
            _backendLabel.value = "Native libnj2me_cli.so"

            // Wait briefly for Unix Domain Socket server to bind
            var connected = false
            for (attempt in 0 until 20) {
                if (socketFile.exists()) {
                    try {
                        val sock = LocalSocket()
                        sock.connect(LocalSocketAddress(socketFile.absolutePath, LocalSocketAddress.Namespace.FILESYSTEM))
                        nativeSocket = sock
                        nativeWriter = BufferedWriter(OutputStreamWriter(sock.outputStream, Charsets.UTF_8))
                        startNativeReaderLoop(sock)
                        connected = true
                        break
                    } catch (_: Exception) {
                    }
                }
                Thread.sleep(150L)
            }

            if (!connected) {
                stopNativeOnly()
                logs.game("Native", "Không kết nối được socket libnj2me_cli.so, chuyển sang Built-in Harness.", LogLevel.WARN)
                return startBuiltInHarness(jarFile, gId, title)
            }

            _status.value = GameStatus.RUNNING
            logs.game("Native", "Đã chạy $title qua libnj2me_cli.so + LocalSocket.", LogLevel.OK)
            JSONObject()
                .put("ok", true)
                .put("backend", "native_cli")
                .put("gameId", gId)
                .put("title", title)
        }.getOrElse { ex ->
            logs.game("Native", "Lỗi chạy native CLI: ${ex.message}. Chuyển sang Built-in Harness.", LogLevel.WARN)
            startBuiltInHarness(jarFile, gId, title)
        }
    }

    private fun startNativeReaderLoop(sock: LocalSocket) {
        readerJob?.cancel()
        readerJob = scope.launch(Dispatchers.IO) {
            runCatching {
                val reader = BufferedReader(InputStreamReader(sock.inputStream, Charsets.UTF_8))
                while (isActive) {
                    val line = reader.readLine() ?: break
                    val obj = runCatching { JSONObject(line) }.getOrNull() ?: continue
                    if (obj.has("id")) {
                        val id = obj.optLong("id")
                        pendingReplies.remove(id)?.let { (latch, slot) ->
                            slot[0] = obj
                            latch.countDown()
                        }
                    } else if (obj.optString("event") == "frame_ready") {
                        readMmapFrame()
                    } else if (obj.optString("event") == "log") {
                        logs.game("CLI", obj.optString("msg"))
                    }
                }
            }.onFailure {
                logs.game("Socket", "Ngắt kết nối socket: ${it.message}", LogLevel.WARN)
            }
            if (_status.value == GameStatus.RUNNING) {
                _status.value = GameStatus.STOPPED
            }
        }
    }

    private fun startBuiltInHarness(jarFile: File, gId: String, title: String): JSONObject {
        _isNativeActive.value = false
        _backendLabel.value = "Built-in Harness"
        resetArenaToDefaults()
        harnessScore = 0
        harnessHp = 100
        harnessMaxHp = 100
        harnessMp = 50
        harnessLevel = 1
        playerX = 120
        playerY = 205
        enemyX = 120
        enemyY = 104
        enemyDir = 2
        lastAttackFlash = 0
        lastActionLabel = "READY"
        syncArenaFromFields()

        _status.value = GameStatus.RUNNING
        logs.game(
            "Harness",
            "Đã nạp $title (${jarFile.name}, ${jarFile.length()} B) bằng Built-in Harness (chưa có libnj2me_cli.so).",
            LogLevel.OK
        )

        harnessLoopJob?.cancel()
        harnessLoopJob = scope.launch {
            while (isActive && _status.value != GameStatus.STOPPED) {
                if (_status.value == GameStatus.RUNNING) {
                    tickHarness()
                    renderHarnessFrame()
                }
                delay(66L) // ~15 FPS smooth & light on battery
            }
        }

        // Render first frame synchronously so screenshot/get_text work right away
        renderHarnessFrame()
        return JSONObject()
            .put("ok", true)
            .put("backend", "built_in_harness")
            .put("note", "Chưa đóng gói libnj2me_cli.so — đang chạy Built-in Canvas/RAM/Text Harness.")
            .put("gameId", gId)
            .put("title", title)
    }

    fun restart(): JSONObject {
        val current = _activeJarPath.value.ifBlank { "@internal/workspace/hello.jar" }
        return startJar(current)
    }

    fun pause(enabled: Boolean): JSONObject {
        if (_status.value != GameStatus.RUNNING && _status.value != GameStatus.PAUSED) {
            return JSONObject().put("ok", false).put("error", "NOT_RUNNING")
        }
        _status.value = if (enabled) GameStatus.PAUSED else GameStatus.RUNNING
        if (nativeSocket != null) {
            return sendNativeCommand(JSONObject().put("cmd", "pause").put("enabled", enabled))
        }
        logs.game("State", if (enabled) "Đã tạm dừng game." else "Tiếp tục chạy game.")
        return JSONObject().put("ok", true).put("status", _status.value.name)
    }

    fun stop(): JSONObject {
        harnessLoopJob?.cancel()
        harnessLoopJob = null
        stopNativeOnly()
        _status.value = GameStatus.STOPPED
        return JSONObject().put("ok", true).put("status", GameStatus.STOPPED.name)
    }

    private fun stopNativeOnly() {
        readerJob?.cancel()
        readerJob = null
        runCatching { nativeWriter?.close() }
        runCatching { nativeSocket?.close() }
        nativeWriter = null
        nativeSocket = null
        runCatching { nativeProcess?.destroy() }
        nativeProcess = null
        pendingReplies.values.forEach { (latch, _) -> latch.countDown() }
        pendingReplies.clear()
    }

    fun sendKey(rawKey: String, fromAi: Boolean): JSONObject {
        val key = rawKey.trim().uppercase()
        if (fromAi) {
            if (_controlMode.value == ControlMode.USER_ONLY) {
                return blockedByControl("Đang ở chế độ Người chơi.")
            }
            if (_controlMode.value == ControlMode.DUAL &&
                System.currentTimeMillis() - lastUserInputAtMs < userGracePeriodMs
            ) {
                return JSONObject()
                    .put("ok", false)
                    .put("deferred", true)
                    .put("reason", "Người dùng đang thao tác, AI tạm nhường (${userGracePeriodMs}ms).")
            }
        } else {
            if (_controlMode.value == ControlMode.AI_ONLY) {
                return blockedByControl("Đang ở chế độ AI chơi.")
            }
            lastUserInputAtMs = System.currentTimeMillis()
        }

        if (_status.value != GameStatus.RUNNING && _status.value != GameStatus.PAUSED) {
            return JSONObject().put("ok", false).put("error", "NOT_RUNNING")
        }

        if (fromAi) {
            postMarker(
                TapMarker(
                    id = markerSeq.getAndIncrement(),
                    targetLabel = key,
                    xFraction = 0.5f,
                    yFraction = 0.5f
                )
            )
        }

        if (nativeSocket != null) {
            return sendNativeCommand(
                JSONObject()
                    .put("cmd", "key")
                    .put("code", key)
                    .put("src", if (fromAi) "ai" else "user")
            )
        }

        applyHarnessKey(key, fromAi)
        renderHarnessFrame()
        logs.game("Input", "${if (fromAi) "AI" else "USER"} key=$key -> x=$playerX y=$playerY hp=$harnessHp score=$harnessScore")
        return JSONObject()
            .put("ok", true)
            .put("key", key)
            .put("src", if (fromAi) "ai" else "user")
            .put("playerX", playerX)
            .put("playerY", playerY)
            .put("score", harnessScore)
            .put("hp", harnessHp)
    }

    fun sendTap(x: Int, y: Int, fromAi: Boolean): JSONObject {
        if (fromAi) {
            if (_controlMode.value == ControlMode.USER_ONLY) {
                return blockedByControl("Đang ở chế độ Người chơi.")
            }
            if (_controlMode.value == ControlMode.DUAL &&
                System.currentTimeMillis() - lastUserInputAtMs < userGracePeriodMs
            ) {
                return JSONObject().put("ok", false).put("deferred", true)
                    .put("reason", "Người dùng đang thao tác, AI tạm nhường.")
            }
        } else {
            if (_controlMode.value == ControlMode.AI_ONLY) {
                return blockedByControl("Đang ở chế độ AI chơi.")
            }
            lastUserInputAtMs = System.currentTimeMillis()
        }

        val cx = x.coerceIn(0, frameWidth)
        val cy = y.coerceIn(0, frameHeight)
        if (fromAi) {
            postMarker(
                TapMarker(
                    id = markerSeq.getAndIncrement(),
                    targetLabel = "TAP($cx,$cy)",
                    xFraction = cx.toFloat() / frameWidth,
                    yFraction = cy.toFloat() / frameHeight
                )
            )
        }

        if (nativeSocket != null) {
            return sendNativeCommand(
                JSONObject()
                    .put("cmd", "touch")
                    .put("x", cx)
                    .put("y", cy)
                    .put("src", if (fromAi) "ai" else "user")
            )
        }

        playerX = cx.coerceIn(18, frameWidth - 18)
        playerY = cy.coerceIn(60, frameHeight - 40)
        lastActionLabel = "TAP $cx,$cy"
        syncArenaFromFields()
        renderHarnessFrame()
        return JSONObject().put("ok", true).put("x", playerX).put("y", playerY)
    }

    fun sendSwipe(x1: Int, y1: Int, x2: Int, y2: Int, fromAi: Boolean): JSONObject {
        if (fromAi && _controlMode.value == ControlMode.USER_ONLY) {
            return blockedByControl("Đang ở chế độ Người chơi.")
        }
        val cx1 = x1.coerceIn(0, frameWidth)
        val cy1 = y1.coerceIn(0, frameHeight)
        val cx2 = x2.coerceIn(0, frameWidth)
        val cy2 = y2.coerceIn(0, frameHeight)
        if (fromAi) {
            postMarker(
                TapMarker(
                    id = markerSeq.getAndIncrement(),
                    targetLabel = "SWIPE",
                    xFraction = cx1.toFloat() / frameWidth,
                    yFraction = cy1.toFloat() / frameHeight,
                    isSwipe = true,
                    endXFraction = cx2.toFloat() / frameWidth,
                    endYFraction = cy2.toFloat() / frameHeight
                )
            )
        }
        val dx = cx2 - cx1
        val dy = cy2 - cy1
        val key = when {
            abs(dx) > abs(dy) && dx > 0 -> "RIGHT"
            abs(dx) > abs(dy) && dx < 0 -> "LEFT"
            dy < 0 -> "UP"
            else -> "DOWN"
        }
        return sendKey(key, fromAi)
    }

    fun runMacro(macro: GameMacro): JSONObject {
        var last = JSONObject().put("ok", true)
        if (macro.keys.isNotEmpty()) {
            macro.keys.forEach { k ->
                last = sendKey(k, fromAi = false)
            }
        } else if (macro.tapX != null && macro.tapY != null) {
            last = sendTap(macro.tapX, macro.tapY, fromAi = false)
        }
        logs.game("Macro", "Thực thi nút macro '${macro.label}'")
        return last
    }

    fun getText(): JSONObject {
        if (nativeSocket != null) {
            return sendNativeCommand(JSONObject().put("cmd", "get_text"))
        }
        val snap = synchronized(textLock) { activeTexts }
        val arr = JSONArray()
        snap.forEach { item ->
            arr.put(
                JSONObject()
                    .put("text", item.text)
                    .put("x", item.x)
                    .put("y", item.y)
                    .put("anchor", item.anchor)
            )
        }
        return JSONObject()
            .put("ok", true)
            .put("frameId", frameCounter)
            .put("count", snap.size)
            .put("items", arr)
    }

    fun readRam(offset: Int, len: Int): JSONObject {
        val safeLen = len.coerceIn(1, 4096)
        if (nativeSocket != null) {
            return sendNativeCommand(JSONObject().put("cmd", "read_ram").put("offset", offset).put("len", safeLen))
        }
        synchronized(arenaLock) {
            if (offset < 0 || offset + safeLen > arena.capacity()) {
                return JSONObject().put("ok", false).put("error", "OUT_OF_BOUNDS")
                    .put("arenaSize", arena.capacity())
            }
            val hex = StringBuilder(safeLen * 2)
            for (i in 0 until safeLen) {
                val b = arena.get(offset + i).toInt() and 0xFF
                hex.append(String.format("%02X", b))
            }
            return JSONObject()
                .put("ok", true)
                .put("offset", offset)
                .put("len", safeLen)
                .put("arenaSize", arena.capacity())
                .put("hex", hex.toString())
                .put(
                    "decoded",
                    JSONObject()
                        .put("hp", arena.getInt(0))
                        .put("max_hp", arena.getInt(4))
                        .put("mp", arena.getInt(8))
                        .put("score", arena.getInt(12))
                        .put("player_x", arena.getInt(16))
                        .put("player_y", arena.getInt(20))
                        .put("level", arena.getInt(24))
                )
        }
    }

    fun writeRam(offset: Int, hexStr: String): JSONObject {
        val clean = hexStr.replace(" ", "").replace("0x", "").uppercase()
        if (clean.isEmpty() || clean.length % 2 != 0 || !clean.all { it in '0'..'9' || it in 'A'..'F' }) {
            return JSONObject().put("ok", false).put("error", "INVALID_HEX")
        }
        if (nativeSocket != null) {
            return sendNativeCommand(JSONObject().put("cmd", "write_ram").put("offset", offset).put("hex", clean))
        }
        val bytes = ByteArray(clean.length / 2) { idx ->
            clean.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
        synchronized(arenaLock) {
            if (offset < 0 || offset + bytes.size > arena.capacity()) {
                return JSONObject().put("ok", false).put("error", "OUT_OF_BOUNDS")
            }
            bytes.forEachIndexed { idx, b -> arena.put(offset + idx, b) }
            syncFieldsFromArena()
        }
        renderHarnessFrame()
        logs.game("RAM", "Ghi ${bytes.size} byte tại offset=$offset ($clean)", LogLevel.OK)
        return JSONObject().put("ok", true).put("offset", offset).put("written", bytes.size)
    }

    fun saveState(zonePath: String? = null): JSONObject {
        val name = zonePath?.substringAfterLast('/')?.ifBlank { null }
            ?: "${_gameId.value.ifBlank { "slot" }}.sav"
        val outFile = File(storage.statesDir, name)
        if (nativeSocket != null) {
            return sendNativeCommand(JSONObject().put("cmd", "save_state").put("path", outFile.absolutePath))
        }
        synchronized(arenaLock) {
            val copy = ByteArray(arena.capacity())
            arena.position(0)
            arena.get(copy)
            arena.position(0)
            outFile.writeBytes(copy)
        }
        logs.game("State", "Đã lưu state -> @internal/runtime/j2me/states/$name", LogLevel.OK)
        return JSONObject().put("ok", true).put("path", "@internal/runtime/j2me/states/$name")
    }

    fun loadState(zonePath: String? = null): JSONObject {
        val name = zonePath?.substringAfterLast('/')?.ifBlank { null }
            ?: "${_gameId.value.ifBlank { "slot" }}.sav"
        val inFile = File(storage.statesDir, name)
        if (nativeSocket != null) {
            return sendNativeCommand(JSONObject().put("cmd", "load_state").put("path", inFile.absolutePath))
        }
        if (!inFile.exists()) {
            return JSONObject().put("ok", false).put("error", "STATE_NOT_FOUND")
        }
        val bytes = inFile.readBytes()
        synchronized(arenaLock) {
            if (bytes.size > arena.capacity()) return JSONObject().put("ok", false).put("error", "INVALID_STATE")
            arena.position(0)
            arena.put(bytes)
            arena.position(0)
            syncFieldsFromArena()
        }
        renderHarnessFrame()
        logs.game("State", "Đã nạp state <- @internal/runtime/j2me/states/$name", LogLevel.OK)
        return JSONObject().put("ok", true).put("path", "@internal/runtime/j2me/states/$name")
    }

    fun captureScreenshot(): JSONObject {
        val bmp = _frameBitmap.value ?: run {
            renderHarnessFrame()
            _frameBitmap.value
        } ?: return JSONObject().put("ok", false).put("error", "NO_FRAME")

        return runCatching {
            FileOutputStream(screenshotFile).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 92, out)
            }
            JSONObject()
                .put("ok", true)
                .put("width", bmp.width)
                .put("height", bmp.height)
                .put("bytes", screenshotFile.length())
                .put("imageUrl", "https://app-shell.local/media/last_screenshot.png?t=${System.currentTimeMillis()}")
        }.getOrElse {
            JSONObject().put("ok", false).put("error", it.message ?: "SCREENSHOT_FAILED")
        }
    }

    fun reloadActiveProfile() {
        val id = _gameId.value
        if (id.isNotBlank()) {
            _activeProfile.value = storage.loadGameProfile(id)
        }
    }

    fun getStatusJson(): JSONObject = JSONObject()
        .put("ok", true)
        .put("status", _status.value.name)
        .put("title", _gameTitle.value)
        .put("gameId", _gameId.value)
        .put("backend", _backendLabel.value)
        .put("nativeAvailable", hasNativeBinary())
        .put("controlMode", _controlMode.value.name)
        .put("frameId", frameCounter)

    fun resetMemoryCaches(): JSONObject {
        stop()
        _frameBitmap.value = null
        _lastMarker.value = null
        if (socketFile.exists()) socketFile.delete()
        System.gc()
        logs.app("RAM", "Đã reset socket & bộ đệm hình ảnh J2ME.", LogLevel.OK)
        return JSONObject().put("ok", true)
    }

    fun screenshotFileRef(): File = screenshotFile

    private fun blockedByControl(reason: String): JSONObject {
        logs.game("Control", reason, LogLevel.WARN)
        return JSONObject().put("ok", false).put("blocked", true).put("reason", reason)
    }

    private fun postMarker(marker: TapMarker) {
        _lastMarker.value = marker
        scope.launch {
            delay(2200L)
            if (_lastMarker.value?.id == marker.id) {
                _lastMarker.value = null
            }
        }
    }

    private fun sendNativeCommand(cmdObj: JSONObject): JSONObject {
        val writer = nativeWriter ?: return JSONObject().put("ok", false).put("error", "SOCKET_CLOSED")
        val id = cmdSeq.getAndIncrement()
        cmdObj.put("id", id)
        val latch = CountDownLatch(1)
        val slot = arrayOfNulls<JSONObject>(1)
        pendingReplies[id] = latch to slot
        return runCatching {
            synchronized(writer) {
                writer.write(cmdObj.toString())
                writer.write("\n")
                writer.flush()
            }
            if (latch.await(5, TimeUnit.SECONDS)) {
                slot[0] ?: JSONObject().put("ok", false).put("error", "EMPTY_REPLY")
            } else {
                pendingReplies.remove(id)
                JSONObject().put("ok", false).put("error", "SOCKET_TIMEOUT")
            }
        }.getOrElse {
            pendingReplies.remove(id)
            JSONObject().put("ok", false).put("error", it.message ?: "SOCKET_WRITE_ERR")
        }
    }

    private fun ensureFrameMmap() {
        val size = headerSize + frameWidth * frameHeight * 4
        val raf = RandomAccessFile(framebufferFile, "rw")
        raf.setLength(size.toLong())
        mappedFrameBuffer = raf.channel.map(FileChannel.MapMode.READ_WRITE, 0, size.toLong())
        mappedFrameBuffer?.order(ByteOrder.LITTLE_ENDIAN)
    }

    private fun readMmapFrame() {
        val buf = mappedFrameBuffer ?: return
        runCatching {
            buf.position(0)
            val magic = buf.int
            if (magic != ipcMagic) return
            val seq = buf.int
            val w = buf.int
            val h = buf.int
            val byteCount = buf.int
            if (w <= 0 || h <= 0 || byteCount != w * h * 4) return
            val pixels = ByteArray(byteCount)
            buf.position(headerSize)
            buf.get(pixels)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.copyPixelsFromBuffer(ByteBuffer.wrap(pixels))
            frameCounter = seq.toLong()
            _frameBitmap.value = bmp
        }
    }

    private fun resetArenaToDefaults() {
        synchronized(arenaLock) {
            arena.clear()
            syncArenaFromFields()
        }
    }

    private fun syncArenaFromFields() {
        synchronized(arenaLock) {
            arena.putInt(0, harnessHp)
            arena.putInt(4, harnessMaxHp)
            arena.putInt(8, harnessMp)
            arena.putInt(12, harnessScore)
            arena.putInt(16, playerX)
            arena.putInt(20, playerY)
            arena.putInt(24, harnessLevel)
            arena.putInt(28, enemyX)
            arena.putInt(32, enemyY)
        }
    }

    private fun syncFieldsFromArena() {
        harnessHp = arena.getInt(0).coerceIn(0, 9999)
        harnessMaxHp = arena.getInt(4).coerceIn(1, 9999)
        harnessMp = arena.getInt(8).coerceIn(0, 9999)
        harnessScore = arena.getInt(12).coerceIn(0, 999999)
        playerX = arena.getInt(16).coerceIn(16, frameWidth - 16)
        playerY = arena.getInt(20).coerceIn(58, frameHeight - 36)
        harnessLevel = arena.getInt(24).coerceIn(1, 999)
    }

    private fun tickHarness() {
        enemyX += enemyDir
        if (enemyX < 28 || enemyX > frameWidth - 28) {
            enemyDir = -enemyDir
        }
        if (lastAttackFlash > 0) lastAttackFlash--
        syncArenaFromFields()
    }

    private fun applyHarnessKey(key: String, fromAi: Boolean) {
        val step = 12
        when (key) {
            "LEFT", "NUM4" -> { playerX = (playerX - step).coerceAtLeast(18); lastActionLabel = "MOVE L" }
            "RIGHT", "NUM6" -> { playerX = (playerX + step).coerceAtMost(frameWidth - 18); lastActionLabel = "MOVE R" }
            "UP", "NUM2" -> { playerY = (playerY - step).coerceAtLeast(62); lastActionLabel = "MOVE U" }
            "DOWN", "NUM8" -> { playerY = (playerY + step).coerceAtMost(frameHeight - 40); lastActionLabel = "MOVE D" }
            "FIRE", "OK", "NUM5" -> {
                lastAttackFlash = 6
                val dist = abs(playerX - enemyX) + abs(playerY - enemyY)
                if (dist < 135) {
                    harnessScore += 10
                    if (harnessScore % 50 == 0) harnessLevel++
                    lastActionLabel = if (fromAi) "AI HIT +10" else "HIT +10"
                } else {
                    harnessScore += 2
                    lastActionLabel = "STRIKE"
                }
            }
            "NUM1" -> {
                if (harnessMp >= 5) {
                    harnessMp -= 5
                    harnessHp = (harnessHp + 20).coerceAtMost(harnessMaxHp)
                    lastActionLabel = "HEAL +20"
                } else {
                    lastActionLabel = "NO MP"
                }
            }
            "LSK" -> { harnessScore += 5; lastActionLabel = "MENU+" }
            "RSK" -> { harnessMp = (harnessMp + 10).coerceAtMost(100); lastActionLabel = "CHARGE MP" }
            else -> lastActionLabel = key
        }
        syncArenaFromFields()
    }

    private fun renderHarnessFrame() {
        val bmp = Bitmap.createBitmap(frameWidth, frameHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val captured = mutableListOf<GameTextItem>()

        fun drawText(txt: String, x: Float, y: Float, paint: Paint, anchor: Int = 0) {
            canvas.drawText(txt, x, y, paint)
            captured.add(GameTextItem(txt, x.toInt(), y.toInt(), anchor))
        }

        // Background gradient
        val bgPaint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, frameHeight.toFloat(),
                Color.parseColor("#0B111C"),
                Color.parseColor("#132238"),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, frameWidth.toFloat(), frameHeight.toFloat(), bgPaint)

        // Subtle retro grid
        val gridPaint = Paint().apply {
            color = Color.argb(26, 46, 230, 166)
            strokeWidth = 1f
        }
        var gx = 0f
        while (gx < frameWidth) {
            canvas.drawLine(gx, 46f, gx, frameHeight - 28f, gridPaint)
            gx += 24f
        }
        var gy = 46f
        while (gy < frameHeight - 28f) {
            canvas.drawLine(0f, gy, frameWidth.toFloat(), gy, gridPaint)
            gy += 24f
        }

        // Top HUD bar
        val hudPaint = Paint().apply { color = Color.parseColor("#0F1724") }
        canvas.drawRect(0f, 0f, frameWidth.toFloat(), 46f, hudPaint)

        val monoTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2EE6A6")
            textSize = 11f
            typeface = Typeface.MONOSPACE
            isFakeBoldText = true
        }
        val monoWhite = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E6EDF7")
            textSize = 10f
            typeface = Typeface.MONOSPACE
        }
        val monoAmber = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F5A623")
            textSize = 10f
            typeface = Typeface.MONOSPACE
            isFakeBoldText = true
        }

        drawText("HELLO J2ME  LV.$harnessLevel", 8f, 16f, monoTitle)
        drawText("HP:$harnessHp/$harnessMaxHp  MP:$harnessMp", 8f, 30f, monoWhite)
        drawText("SCORE:$harnessScore", 148f, 16f, monoAmber)
        drawText("ACT:$lastActionLabel", 148f, 30f, monoWhite)

        // HP Bar
        val barBg = Paint().apply { color = Color.parseColor("#232C3E") }
        val barFill = Paint().apply { color = Color.parseColor("#2EE6A6") }
        canvas.drawRoundRect(RectF(8f, 36f, 232f, 41f), 2f, 2f, barBg)
        val hpFrac = (harnessHp.toFloat() / harnessMaxHp.coerceAtLeast(1)).coerceIn(0f, 1f)
        canvas.drawRoundRect(RectF(8f, 36f, 8f + 224f * hpFrac, 41f), 2f, 2f, barFill)

        // Enemy Drone
        val enemyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF5C6C") }
        canvas.drawRoundRect(
            RectF((enemyX - 15).toFloat(), (enemyY - 11).toFloat(), (enemyX + 15).toFloat(), (enemyY + 11).toFloat()),
            5f, 5f, enemyPaint
        )
        val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawCircle((enemyX - 5).toFloat(), enemyY.toFloat(), 2.5f, eyePaint)
        canvas.drawCircle((enemyX + 5).toFloat(), enemyY.toFloat(), 2.5f, eyePaint)

        // Attack laser flash
        if (lastAttackFlash > 0) {
            val laserPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(210, 245, 166, 35)
                strokeWidth = 3f
            }
            canvas.drawLine(playerX.toFloat(), (playerY - 14).toFloat(), playerX.toFloat(), 50f, laserPaint)
        }

        // Player Ship
        val pPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2EE6A6") }
        canvas.drawCircle(playerX.toFloat(), playerY.toFloat(), 12f, pPaint)
        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0B111C") }
        canvas.drawCircle(playerX.toFloat(), playerY.toFloat(), 5f, corePaint)
        drawText("P($playerX,$playerY)", (playerX - 24).coerceIn(6, 175).toFloat(), (playerY + 25).coerceAtMost(284).toFloat(), monoTitle)

        // Bottom Softkey bar
        canvas.drawRect(0f, (frameHeight - 28).toFloat(), frameWidth.toFloat(), frameHeight.toFloat(), hudPaint)
        drawText("MENU", 10f, (frameHeight - 10).toFloat(), monoWhite)
        drawText("FIRE=OK", 96f, (frameHeight - 10).toFloat(), monoAmber)
        drawText("MP+", 202f, (frameHeight - 10).toFloat(), monoWhite)

        frameCounter++
        synchronized(textLock) {
            activeTexts = captured
        }
        _lastTextSnapshot.value = captured
        _frameBitmap.value = bmp
    }

    private fun readMidletName(jar: File): String? {
        return runCatching {
            ZipFile(jar).use { zf ->
                val entry = zf.getEntry("META-INF/MANIFEST.MF") ?: return null
                val text = zf.getInputStream(entry).bufferedReader().readText()
                text.lines()
                    .firstOrNull { it.startsWith("MIDlet-Name:", ignoreCase = true) }
                    ?.substringAfter(':')
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
    }
}
