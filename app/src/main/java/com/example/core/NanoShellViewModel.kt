package com.example.core

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

class NanoShellViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx = app.applicationContext
    private val markerSeq = AtomicLong(100L)

    val logs = AppLogs(ctx)
    val storage = StorageRouter(ctx, logs)
    val browserFeatures = BrowserFeatures(ctx, logs)

    private val _activeTab = MutableStateFlow(MainTab.SCREEN)
    val activeTab: StateFlow<MainTab> = _activeTab.asStateFlow()

    private val _screenMode = MutableStateFlow(ScreenMode.J2ME)
    val screenMode: StateFlow<ScreenMode> = _screenMode.asStateFlow()

    private val _darkTheme = MutableStateFlow(true)
    val darkTheme: StateFlow<Boolean> = _darkTheme.asStateFlow()

    private val _noticeBanner = MutableStateFlow<NoticeBanner?>(null)
    val noticeBanner: StateFlow<NoticeBanner?> = _noticeBanner.asStateFlow()

    private val _progress = MutableStateFlow(ProgressState())
    val progress: StateFlow<ProgressState> = _progress.asStateFlow()

    private val _permissions = MutableStateFlow(BridgePermissions())
    val permissions: StateFlow<BridgePermissions> = _permissions.asStateFlow()

    private val _playground = MutableStateFlow(PlaygroundState())
    val playground: StateFlow<PlaygroundState> = _playground.asStateFlow()

    private val _htmlContent = MutableStateFlow(DEFAULT_HTML_PREVIEW)
    val htmlContent: StateFlow<String> = _htmlContent.asStateFlow()

    private val _toastEvent = MutableSharedFlow<String>(extraBufferCapacity = 12)
    val toastEvent: SharedFlow<String> = _toastEvent.asSharedFlow()

    private val _pendingJsCommand = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 8)
    val pendingJsCommand: SharedFlow<Pair<String, String>> = _pendingJsCommand.asSharedFlow()

    private val _allowedDomains = MutableStateFlow(browserFeatures.getAllowedDomains())
    val allowedDomains: StateFlow<List<String>> = _allowedDomains.asStateFlow()

    // Multi-tab AI Browser (up to 6 live WebView tabs)
    private val initialTabId = "ai_1"
    private val _aiTabs = MutableStateFlow(
        listOf(AiTabItem(id = initialTabId, title = "AI 1", url = BridgePromptBuilder.DEFAULT_AI_URL))
    )
    val aiTabs: StateFlow<List<AiTabItem>> = _aiTabs.asStateFlow()

    private val _activeAiTabId = MutableStateFlow(initialTabId)
    val activeAiTabId: StateFlow<String> = _activeAiTabId.asStateFlow()

    // File Explorer state (2 zones)
    private val _explorerZone = MutableStateFlow(StorageZone.INTERNAL)
    val explorerZone: StateFlow<StorageZone> = _explorerZone.asStateFlow()

    private val _explorerPath = MutableStateFlow("@internal/workspace")
    val explorerPath: StateFlow<String> = _explorerPath.asStateFlow()

    private val _explorerEntries = MutableStateFlow<List<FileEntry>>(emptyList())
    val explorerEntries: StateFlow<List<FileEntry>> = _explorerEntries.asStateFlow()

    private val _explorerError = MutableStateFlow<String?>(null)
    val explorerError: StateFlow<String?> = _explorerError.asStateFlow()

    private val _sharedGranted = MutableStateFlow(storage.isSharedGranted())
    val sharedGranted: StateFlow<Boolean> = _sharedGranted.asStateFlow()

    private val _clipboardEntry = MutableStateFlow<Pair<FileEntry, Boolean>?>(null) // entry, isCut
    val clipboardEntry: StateFlow<Pair<FileEntry, Boolean>?> = _clipboardEntry.asStateFlow()

    private val _lastDiagnosticResult = MutableStateFlow<String?>(null)
    val lastDiagnosticResult: StateFlow<String?> = _lastDiagnosticResult.asStateFlow()

    val j2meClient = J2meClient(
        context = ctx,
        storage = storage,
        logs = logs,
        onProgress = { _progress.value = it },
        onNotifyUser = { banner ->
            if (_activeTab.value != banner.targetTab ||
                (banner.targetScreenMode != null && _screenMode.value != banner.targetScreenMode)
            ) {
                _noticeBanner.value = banner
            }
        }
    )

    val terminalEngine = TerminalEngine(storage, j2meClient, logs)

    val studioBridge = StudioBridge(
        storage = storage,
        j2meClient = j2meClient,
        terminal = terminalEngine,
        logs = logs,
        apiKeyProvider = { browserFeatures.apiKey },
        permissionsProvider = { _permissions.value },
        onConsumeAutoReply = { consumeAutoReplyTurn() },
        onPlaygroundAction = { cmd, args -> handlePlaygroundCommand(cmd, args) },
        onShowHtml = { html -> _htmlContent.value = html },
        onProgress = { _progress.value = it },
        onNotify = { banner -> _noticeBanner.value = banner },
        onResetRam = { j2meClient.resetMemoryCaches() },
        onRefreshExplorer = { refreshExplorer() }
    )

    init {
        logs.app("Init", "NanoShell khởi động | backend=${j2meClient.backendLabel.value}", LogLevel.OK)
        refreshExplorer()
    }

    fun switchTab(tab: MainTab) {
        _activeTab.value = tab
        if (_noticeBanner.value?.targetTab == tab) _noticeBanner.value = null
    }

    fun switchScreenMode(mode: ScreenMode) {
        _screenMode.value = mode
        if (_noticeBanner.value?.targetScreenMode == mode) _noticeBanner.value = null
    }

    fun toggleTheme() {
        _darkTheme.value = !_darkTheme.value
    }

    fun dismissNoticeAndOpen() {
        val banner = _noticeBanner.value ?: return
        _activeTab.value = banner.targetTab
        banner.targetScreenMode?.let { _screenMode.value = it }
        _noticeBanner.value = null
    }

    fun dismissNotice() {
        _noticeBanner.value = null
    }

    // Bridge security & one-shot lock
    fun armSingleTurn(showToast: Boolean = true) {
        _permissions.update {
            it.copy(
                allowAutoCommands = true,
                allowAutoReplyToPerchance = true,
                oneShotAutoReplyOnly = true,
                autoReplyQuota = 1
            )
        }
        logs.app("Security", "Đã mở khóa tự trả lời AI cho 1 lượt duy nhất.", LogLevel.WARN)
        if (showToast) toast("Đã mở khóa 1 lượt [APP_RESULT]")
    }

    fun lockAutoReply() {
        _permissions.update {
            it.copy(allowAutoReplyToPerchance = false, autoReplyQuota = 0)
        }
        logs.app("Security", "Đã khóa tự trả lời AI.")
        toast("Đã khóa tự gửi phản hồi")
    }

    fun toggleQuickLock() {
        val p = _permissions.value
        if (p.allowAutoReplyToPerchance && p.autoReplyQuota > 0) lockAutoReply()
        else armSingleTurn()
    }

    fun consumeAutoReplyTurn(): Boolean {
        val p = _permissions.value
        if (!p.allowAutoReplyToPerchance) return false
        if (!p.oneShotAutoReplyOnly) return true
        if (p.autoReplyQuota <= 0) return false
        val next = p.autoReplyQuota - 1
        _permissions.update {
            it.copy(
                autoReplyQuota = next,
                allowAutoReplyToPerchance = if (next <= 0) false else it.allowAutoReplyToPerchance
            )
        }
        logs.app("Security", "Đã dùng 1 lượt [APP_RESULT] -> tự khóa lại.", LogLevel.OK)
        return true
    }

    fun updatePermissions(transform: (BridgePermissions) -> BridgePermissions) {
        _permissions.update(transform)
    }

    fun pushPromptToAiAndSend() {
        val prompt = BridgePromptBuilder.buildSamplePrompt()
        copyToClipboard("NanoShell Prompt", prompt)
        armSingleTurn(showToast = false)
        _activeTab.value = MainTab.AI
        val escaped = JSONObject.quote(prompt)
        _pendingJsCommand.tryEmit(
            _activeAiTabId.value to "window.__seedBridgeBaseline && window.__seedBridgeBaseline(); window.__fillPromptToChat && window.__fillPromptToChat($escaped, true);"
        )
        toast("Đã đẩy Prompt & mở khóa 1 lượt!")
    }

    fun copyPromptOnly() {
        copyToClipboard("NanoShell Prompt", BridgePromptBuilder.buildSamplePrompt())
        armSingleTurn(showToast = false)
        toast("Đã sao chép Prompt & mở khóa 1 lượt")
    }

    fun copyToClipboard(label: String, text: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    // AI Browser tab management
    fun addAiTab() {
        if (_aiTabs.value.size >= 6) {
            toast("Tối đa 6 tab AI song song.")
            return
        }
        val num = _aiTabs.value.size + 1
        val newId = "ai_${UUID.randomUUID().toString().take(6)}"
        val tab = AiTabItem(id = newId, title = "AI $num", url = BridgePromptBuilder.DEFAULT_AI_URL)
        _aiTabs.update { it + tab }
        _activeAiTabId.value = newId
    }

    fun selectAiTab(id: String) {
        _activeAiTabId.value = id
    }

    fun closeAiTab(id: String) {
        val cur = _aiTabs.value
        if (cur.size <= 1) {
            toast("Cần giữ ít nhất 1 tab AI.")
            return
        }
        val filtered = cur.filterNot { it.id == id }
        _aiTabs.value = filtered
        if (_activeAiTabId.value == id) _activeAiTabId.value = filtered.first().id
    }

    fun renameAiTab(id: String, newTitle: String) {
        val clean = newTitle.trim().take(18)
        if (clean.isEmpty()) return
        _aiTabs.update { list -> list.map { if (it.id == id) it.copy(title = clean) else it } }
    }

    fun updateAiTabMeta(id: String, url: String? = null, progress: Int? = null, isLoading: Boolean? = null) {
        _aiTabs.update { list ->
            list.map { item ->
                if (item.id == id) item.copy(
                    url = url ?: item.url,
                    progress = progress ?: item.progress,
                    isLoading = isLoading ?: item.isLoading
                ) else item
            }
        }
    }

    fun toggleAiTabDesktopMode(id: String) {
        _aiTabs.update { list ->
            list.map { if (it.id == id) it.copy(desktopMode = !it.desktopMode) else it }
        }
    }

    fun addDomain(domain: String) {
        browserFeatures.addAllowedDomain(domain)
        _allowedDomains.value = browserFeatures.getAllowedDomains()
    }

    fun removeDomain(domain: String) {
        browserFeatures.removeAllowedDomain(domain)
        _allowedDomains.value = browserFeatures.getAllowedDomains()
    }

    // Playground actions
    fun emergencyUnlockPlayground() {
        _playground.update { it.copy(isLockedByAi = false, statusText = "Đã mở khóa khẩn cấp bởi người dùng.") }
        logs.app("Playground", "Người dùng đã nhấn Mở khóa khẩn cấp.", LogLevel.WARN)
        toast("Đã mở khóa Vùng thử")
    }

    fun setPlaygroundColor(color: String) {
        _playground.update { it.copy(selectedColor = color, statusText = "Màu đang chọn: ${color.uppercase()}") }
    }

    fun setPlaygroundToggle(name: String, value: Boolean) {
        _playground.update { s ->
            when (name) {
                "power" -> s.copy(powerOn = value, statusText = "Power = ${if (value) "BẬT" else "TẮT"}")
                "turbo" -> s.copy(turboOn = value, statusText = "Turbo = ${if (value) "BẬT" else "TẮT"}")
                "alert" -> s.copy(alertOn = value, statusText = "Alert = ${if (value) "BẬT" else "TẮT"}")
                else -> s
            }
        }
    }

    fun setPlaygroundLevel(value: Float) {
        val v = value.coerceIn(0f, 1f)
        _playground.update { it.copy(level = v, statusText = "Mức cường độ: ${(v * 100).toInt()}%") }
    }

    private fun handlePlaygroundCommand(cmd: String, args: JSONObject): JSONObject {
        val marker = TapMarker(
            id = markerSeq.getAndIncrement(),
            targetLabel = cmd.uppercase(),
            xFraction = 0.5f,
            yFraction = 0.45f
        )
        when (cmd) {
            "start_work" -> {
                val reason = args.optString("reason", "AI đang làm việc...")
                if (_permissions.value.autoLockPlaygroundDuringWork) {
                    _playground.update { it.copy(isLockedByAi = true, lockReason = reason) }
                }
            }
            "done_work" -> _playground.update { it.copy(isLockedByAi = false) }
            "set_color" -> {
                val c = args.optString("color", "mint").lowercase()
                _playground.update { it.copy(selectedColor = c, statusText = "AI đổi màu -> ${c.uppercase()}", lastMarker = marker) }
            }
            "set_text" -> {
                val t = args.optString("text", "")
                _playground.update { it.copy(statusText = t, lastMarker = marker) }
            }
            "set_level" -> {
                val v = args.optDouble("value", 0.5).toFloat().coerceIn(0f, 1f)
                _playground.update { it.copy(level = v, statusText = "AI chỉnh mức -> ${(v * 100).toInt()}%", lastMarker = marker) }
            }
            "toggle" -> {
                val name = args.optString("name", "power").lowercase()
                val valBool = args.optBoolean("value", true)
                setPlaygroundToggle(name, valBool)
                _playground.update { it.copy(lastMarker = marker) }
            }
            "tap" -> {
                val target = args.optString("target", "btn_mint").lowercase()
                when {
                    target.contains("red") -> setPlaygroundColor("red")
                    target.contains("green") || target.contains("mint") -> setPlaygroundColor("mint")
                    target.contains("blue") -> setPlaygroundColor("blue")
                    target.contains("amber") -> setPlaygroundColor("amber")
                    target.contains("power") -> setPlaygroundToggle("power", !_playground.value.powerOn)
                    target.contains("turbo") -> setPlaygroundToggle("turbo", !_playground.value.turboOn)
                    target.contains("alert") -> setPlaygroundToggle("alert", !_playground.value.alertOn)
                }
                _playground.update { it.copy(lastMarker = marker.copy(targetLabel = target)) }
            }
        }
        viewModelScope.launch {
            delay(1800L)
            if (_playground.value.lastMarker?.id == marker.id) {
                _playground.update { it.copy(lastMarker = null) }
            }
        }
        return JSONObject().put("ok", true).put("cmd", cmd)
    }

    // Explorer (2 zones)
    fun switchExplorerZone(zone: StorageZone) {
        _explorerZone.value = zone
        _explorerPath.value = if (zone == StorageZone.INTERNAL) "@internal/workspace" else "@shared"
        refreshExplorer()
    }

    fun navigateExplorer(path: String) {
        _explorerPath.value = path
        _explorerZone.value = if (path.startsWith("@shared")) StorageZone.SHARED else StorageZone.INTERNAL
        refreshExplorer()
    }

    fun navigateExplorerUp() {
        val cur = _explorerPath.value.trimEnd('/')
        if (cur == "@internal" || cur == "@internal/workspace" || cur == "@shared") return
        val parent = cur.substringBeforeLast('/')
        navigateExplorer(parent.ifEmpty { if (_explorerZone.value == StorageZone.SHARED) "@shared" else "@internal/workspace" })
    }

    fun refreshExplorer() {
        viewModelScope.launch(Dispatchers.IO) {
            when (val r = storage.listEntries(_explorerPath.value)) {
                is StorageResult.Ok -> {
                    _explorerEntries.value = r.data
                    _explorerError.value = null
                }
                is StorageResult.Err -> {
                    _explorerEntries.value = emptyList()
                    _explorerError.value = r.message
                }
            }
        }
    }

    fun onSharedTreeSelected(uri: Uri) {
        storage.setSharedTreeUri(uri)
        _sharedGranted.value = storage.isSharedGranted()
        if (_explorerZone.value == StorageZone.SHARED) refreshExplorer()
        toast("Đã kết nối thư mục @shared!")
    }

    fun disconnectSharedTree() {
        storage.clearSharedTreeUri()
        _sharedGranted.value = false
        if (_explorerZone.value == StorageZone.SHARED) refreshExplorer()
        toast("Đã hủy liên kết @shared")
    }

    fun createFolder(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        val target = "${_explorerPath.value.trimEnd('/')}/$clean"
        viewModelScope.launch(Dispatchers.IO) {
            when (val r = storage.createDirectory(target)) {
                is StorageResult.Ok -> {
                    logs.app("FS", "Tạo thư mục ${r.data}")
                    refreshExplorer()
                }
                is StorageResult.Err -> toast(r.message)
            }
        }
    }

    fun createFile(name: String, content: String = "") {
        val clean = name.trim()
        if (clean.isEmpty()) return
        val target = "${_explorerPath.value.trimEnd('/')}/$clean"
        viewModelScope.launch(Dispatchers.IO) {
            when (val r = storage.writeText(target, content, backupExisting = false)) {
                is StorageResult.Ok -> {
                    logs.app("FS", "Tạo tệp ${r.data}")
                    refreshExplorer()
                }
                is StorageResult.Err -> toast(r.message)
            }
        }
    }

    fun saveEditedFile(path: String, content: String) {
        viewModelScope.launch(Dispatchers.IO) {
            when (val r = storage.writeText(path, content)) {
                is StorageResult.Ok -> {
                    logs.app("FS", "Đã lưu ${r.data}", LogLevel.OK)
                    toast("Đã lưu tệp")
                    refreshExplorer()
                }
                is StorageResult.Err -> toast(r.message)
            }
        }
    }

    fun deleteFileEntry(entry: FileEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            when (val r = storage.deleteEntry(entry.path)) {
                is StorageResult.Ok -> {
                    logs.app("FS", "Đã xóa ${entry.path}")
                    refreshExplorer()
                }
                is StorageResult.Err -> toast(r.message)
            }
        }
    }

    fun importExternalFile(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            var name = "imported_${System.currentTimeMillis()}"
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0) ?: name
            }
            when (val r = storage.importUriIntoCurrent(uri, _explorerPath.value, name)) {
                is StorageResult.Ok -> {
                    toast("Đã nhập: $name")
                    refreshExplorer()
                }
                is StorageResult.Err -> toast(r.message)
            }
        }
    }

    fun setClipboardFile(entry: FileEntry, isCut: Boolean) {
        _clipboardEntry.value = entry to isCut
        toast("${if (isCut) "Đã cắt" else "Đã chép"}: ${entry.name}")
    }

    fun clearClipboard() {
        _clipboardEntry.value = null
    }

    fun pasteClipboard() {
        val (src, isCut) = _clipboardEntry.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            when (val r = storage.copyOrMoveInternal(src.path, _explorerPath.value, isCut)) {
                is StorageResult.Ok -> {
                    if (isCut) _clipboardEntry.value = null
                    toast("Đã dán tới ${r.data}")
                    refreshExplorer()
                }
                is StorageResult.Err -> toast(r.message)
            }
        }
    }

    fun unzipFile(entry: FileEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            val outDir = "${_explorerPath.value.trimEnd('/')}/${entry.name.substringBeforeLast('.')}_unzipped"
            when (val r = storage.unzipPath(entry.path, outDir)) {
                is StorageResult.Ok -> {
                    toast("Đã giải nén -> ${r.data}")
                    refreshExplorer()
                }
                is StorageResult.Err -> toast(r.message)
            }
        }
    }

    fun openJarInGameScreen(path: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = j2meClient.startJar(path)
            if (res.optBoolean("ok")) {
                _activeTab.value = MainTab.SCREEN
                _screenMode.value = ScreenMode.J2ME
            } else {
                toast(res.optString("message", "Không mở được tệp JAR"))
            }
        }
    }

    fun openHtmlInScreen(path: String) {
        viewModelScope.launch(Dispatchers.IO) {
            when (val r = storage.readText(path)) {
                is StorageResult.Ok -> {
                    _htmlContent.value = r.data
                    _activeTab.value = MainTab.SCREEN
                    _screenMode.value = ScreenMode.HTML
                }
                is StorageResult.Err -> toast(r.message)
            }
        }
    }

    // 4+2 Diagnostic Tests (Step 3 verification ladder)
    fun runDiagTest1StartHello() {
        viewModelScope.launch(Dispatchers.IO) {
            val res = j2meClient.startJar("@internal/workspace/hello.jar")
            val msg = "Test 1 [Start Hello]: ${if (res.optBoolean("ok")) "PASS" else "FAIL"} (${res.optString("backend")})"
            _lastDiagnosticResult.value = msg
            logs.build("Diag1", msg, if (res.optBoolean("ok")) LogLevel.OK else LogLevel.ERROR)
            toast(msg)
            if (res.optBoolean("ok")) {
                _activeTab.value = MainTab.SCREEN
                _screenMode.value = ScreenMode.J2ME
            }
        }
    }

    fun runDiagTest2GetText() {
        val res = j2meClient.getText()
        val count = res.optInt("count", 0)
        val first = res.optJSONArray("items")?.optJSONObject(0)
        val preview = if (first != null) "${first.optString("text")} @ (${first.optInt("x")},${first.optInt("y")})" else "Trống"
        val msg = "Test 2 [get_text]: ${count} chuỗi | Đầu tiên: $preview"
        _lastDiagnosticResult.value = msg
        logs.game("Diag2", msg, if (count > 0) LogLevel.OK else LogLevel.WARN)
        toast(msg)
    }

    fun runDiagTest3ReadRam() {
        val res = j2meClient.readRam(0, 64)
        val hexShort = res.optString("hex").take(24)
        val decoded = res.optJSONObject("decoded")
        val msg = "Test 3 [read_ram 64B]: HP=${decoded?.optInt("hp")} SCR=${decoded?.optInt("score")} | $hexShort..."
        _lastDiagnosticResult.value = msg
        logs.game("Diag3", res.toString(), if (res.optBoolean("ok")) LogLevel.OK else LogLevel.ERROR)
        toast(msg)
    }

    fun runDiagTest4WriteShared() {
        viewModelScope.launch(Dispatchers.IO) {
            val target = if (storage.isSharedGranted()) "@shared/exports/test.txt" else "@internal/workspace/exports_test.txt"
            val r = storage.writeText(target, "NanoShell diagnostic OK @ ${System.currentTimeMillis()}\n", backupExisting = false)
            val msg = when (r) {
                is StorageResult.Ok -> "Test 4 [Ghi tệp]: PASS -> ${r.data}"
                is StorageResult.Err -> "Test 4 [Ghi tệp]: ${r.message}"
            }
            _lastDiagnosticResult.value = msg
            logs.app("Diag4", msg, if (r is StorageResult.Ok) LogLevel.OK else LogLevel.WARN)
            refreshExplorer()
            toast(msg)
        }
    }

    fun runDiagPlaygroundScenario() {
        viewModelScope.launch {
            handlePlaygroundCommand("start_work", JSONObject().put("reason", "Kịch bản test Vùng thử..."))
            _activeTab.value = MainTab.SCREEN
            _screenMode.value = ScreenMode.PLAYGROUND
            delay(500)
            handlePlaygroundCommand("set_color", JSONObject().put("color", "amber"))
            delay(500)
            handlePlaygroundCommand("set_level", JSONObject().put("value", 0.85))
            delay(500)
            handlePlaygroundCommand("done_work", JSONObject())
            toast("Test Vùng thử: Hoàn tất!")
        }
    }

    fun runDiagResetMemory() {
        j2meClient.resetMemoryCaches()
        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        val msg = "Đã reset socket & cache | Heap đang dùng: ${usedMb}MB"
        _lastDiagnosticResult.value = msg
        toast(msg)
    }

    fun toast(msg: String) {
        _toastEvent.tryEmit(msg)
    }

    override fun onCleared() {
        super.onCleared()
        j2meClient.stop()
    }

    companion object {
        val DEFAULT_HTML_PREVIEW = """
<!DOCTYPE html>
<html lang="vi">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<style>
  body { margin:0; padding:24px; font-family: system-ui, sans-serif; background:#0B0E14; color:#E6EDF7; }
  .card { background:#121721; border:1px solid #232C3E; border-radius:16px; padding:20px; }
  h1 { font-size:20px; margin:0 0 8px; color:#2EE6A6; }
  p { font-size:14px; line-height:1.5; color:#9FB0C8; margin:0 0 12px; }
  .tag { display:inline-block; padding:4px 10px; border-radius:999px; background:#1A2434; color:#5BA8FF; font-size:12px; }
</style>
</head>
<body>
  <div class="card">
    <h1>Sandbox HTML View</h1>
    <p>Màn hình này tách biệt hoàn toàn với cầu nối <code>AppStudio</code> của AI để hiển thị an toàn kết quả từ lệnh <code>show_html</code> hoặc <code>show_file</code>.</p>
    <span class="tag">Không gắn JS Bridge</span>
  </div>
</body>
</html>
        """.trimIndent()
    }
}
