package com.example.ui.screens

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.view.View
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.LogLevel
import com.example.core.NanoShellViewModel
import com.example.ui.theme.MonoFontFamily

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun AiBrowserScreen(vm: NanoShellViewModel, isTabVisible: Boolean = true) {
    val context = LocalContext.current
    val tabs by vm.aiTabs.collectAsStateWithLifecycle()
    val activeTabId by vm.activeAiTabId.collectAsStateWithLifecycle()
    val perms by vm.permissions.collectAsStateWithLifecycle()
    val allowedDomains by vm.allowedDomains.collectAsStateWithLifecycle()

    val activeTab = tabs.firstOrNull { it.id == activeTabId } ?: tabs.firstOrNull()
    var urlInput by remember { mutableStateOf(activeTab?.url.orEmpty()) }
    var menuOpen by remember { mutableStateOf(false) }
    var showDomainsDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }
    var newDomainInput by remember { mutableStateOf("") }

    val webViews = remember { mutableStateMapOf<String, WebView>() }
    var fileUploadCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }

    val fileChooserLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        fileUploadCallback?.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
        fileUploadCallback = null
    }

    LaunchedEffect(activeTabId, activeTab?.url) {
        if (activeTab != null) urlInput = activeTab.url
    }

    LaunchedEffect(Unit) {
        vm.pendingJsCommand.collect { (tabId, script) ->
            webViews[tabId]?.evaluateJavascript(script, null)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViews.values.forEach { wv ->
                runCatching { wv.destroy() }
            }
            webViews.clear()
        }
    }

    fun normalizeUrl(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return "https://perchance.org/ai-chat"
        if (t.startsWith("http://") || t.startsWith("https://")) return t
        return if (t.contains('.')) "https://$t" else "https://perchance.org/$t"
    }

    fun resetAiContext(wv: WebView?) {
        if (wv == null) return
        wv.evaluateJavascript(
            "try{localStorage.clear();sessionStorage.clear();if(window.indexedDB&&indexedDB.databases){indexedDB.databases().then(d=>d.forEach(x=>indexedDB.deleteDatabase(x.name)));}}catch(e){}",
            null
        )
        wv.clearCache(true)
        CookieManager.getInstance().removeSessionCookies(null)
        wv.reload()
        vm.logs.app("AI", "Đã làm mới ngữ cảnh tab ${activeTab?.title ?: ""}", LogLevel.OK)
        vm.toast("Đã reset ngữ cảnh AI mới")
    }

    val isUnlocked = perms.allowAutoReplyToPerchance && (!perms.oneShotAutoReplyOnly || perms.autoReplyQuota > 0)

    Column(modifier = Modifier.fillMaxSize()) {
        // Address Bar
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                        placeholder = { Text("https://perchance.org/ai-chat") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = {
                            val target = normalizeUrl(urlInput)
                            urlInput = target
                            webViews[activeTabId]?.loadUrl(target)
                        }),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("ai_url_input")
                    )
                    IconButton(
                        onClick = { webViews[activeTabId]?.reload() },
                        modifier = Modifier.testTag("ai_reload_button")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "Tải lại trang")
                    }
                    IconButton(
                        onClick = { resetAiContext(webViews[activeTabId]) },
                        modifier = Modifier.testTag("ai_new_session_button")
                    ) {
                        Icon(Icons.Default.RestartAlt, contentDescription = "AI mới (xóa ngữ cảnh)")
                    }
                    Box {
                        IconButton(
                            onClick = { menuOpen = true },
                            modifier = Modifier.testTag("ai_menu_button")
                        ) {
                            Icon(Icons.Default.MoreVert, contentDescription = "Menu trình duyệt")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = {
                                    Text(if (activeTab?.desktopMode == true) "Chuyển giao diện Mobile" else "Chuyển giao diện Desktop")
                                },
                                onClick = {
                                    menuOpen = false
                                    activeTab?.let { tab ->
                                        vm.toggleAiTabDesktopMode(tab.id)
                                        val wv = webViews[tab.id]
                                        val nextDesktop = !tab.desktopMode
                                        wv?.settings?.userAgentString = if (nextDesktop) {
                                            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
                                        } else null
                                        wv?.reload()
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Quản lý domain cầu nối") },
                                onClick = {
                                    menuOpen = false
                                    showDomainsDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Mở bằng trình duyệt ngoài") },
                                onClick = {
                                    menuOpen = false
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(normalizeUrl(urlInput))))
                                    }
                                }
                            )
                        }
                    }
                }

                if (activeTab?.isLoading == true) {
                    LinearProgressIndicator(
                        progress = { (activeTab.progress / 100f).coerceIn(0.05f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                    )
                }

                // Multi-tab chatBar + Quick Lock button
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Quick 1-turn safety lock pill
                    Surface(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { vm.toggleQuickLock() }
                            .testTag("ai_quick_lock_button"),
                        shape = RoundedCornerShape(10.dp),
                        color = if (isUnlocked) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.errorContainer
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (isUnlocked) Icons.Default.LockOpen else Icons.Default.Lock,
                                contentDescription = "Khóa tự gửi phản hồi",
                                tint = if (isUnlocked) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (isUnlocked) "1 lượt" else "Khóa",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isUnlocked) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }

                    LazyRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(end = 4.dp)
                    ) {
                        items(tabs, key = { it.id }) { tab ->
                            val selected = tab.id == activeTabId
                            Surface(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { vm.selectAiTab(tab.id) }
                                    .testTag("ai_tab_${tab.id}"),
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = tab.title,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (selected) {
                                        Icon(
                                            Icons.Default.Edit,
                                            contentDescription = "Đổi tên tab",
                                            modifier = Modifier
                                                .size(16.dp)
                                                .clickable {
                                                    renameText = tab.title
                                                    showRenameDialog = true
                                                }
                                        )
                                    }
                                    if (tabs.size > 1) {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = "Đóng tab ${tab.title}",
                                            modifier = Modifier
                                                .size(16.dp)
                                                .clickable {
                                                    webViews.remove(tab.id)?.destroy()
                                                    vm.closeAiTab(tab.id)
                                                }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    IconButton(
                        onClick = { vm.addAiTab() },
                        modifier = Modifier.testTag("ai_add_tab_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Thêm tab AI")
                    }
                }
            }
        }

        // Live WebView Pool container (preserves state across tab switches!)
        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .testTag("ai_webview_container"),
            factory = { ctx -> FrameLayout(ctx) },
            update = { container ->
                // Add missing WebViews
                tabs.forEach { tab ->
                    if (!webViews.containsKey(tab.id)) {
                        val wv = WebView(container.context).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.databaseEnabled = true
                            settings.setSupportZoom(true)
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            addJavascriptInterface(vm.studioBridge, "AppStudio")

                            webViewClient = object : WebViewClient() {
                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): WebResourceResponse? {
                                    if (request != null) {
                                        vm.browserFeatures.handleVirtualRequest(
                                            request,
                                            vm.studioBridge,
                                            vm.j2meClient
                                        )?.let { return it }
                                    }
                                    return super.shouldInterceptRequest(view, request)
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    vm.updateAiTabMeta(tab.id, url = url, isLoading = false, progress = 100)
                                    if (vm.browserFeatures.isUrlAllowed(url)) {
                                        val sdk = vm.browserFeatures.bridgeSdkScript
                                        if (sdk.isNotEmpty()) {
                                            view?.evaluateJavascript(sdk, null)
                                        }
                                        vm.logs.app("Bridge", "Đã bơm bridge_sdk.js vào ${url?.take(60)}")
                                    }
                                }
                            }

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    vm.updateAiTabMeta(
                                        tab.id,
                                        progress = newProgress,
                                        isLoading = newProgress < 100
                                    )
                                }

                                override fun onShowFileChooser(
                                    webView: WebView?,
                                    callback: ValueCallback<Array<Uri>>?,
                                    params: FileChooserParams?
                                ): Boolean {
                                    fileUploadCallback?.onReceiveValue(null)
                                    fileUploadCallback = callback
                                    fileChooserLauncher.launch(arrayOf("*/*"))
                                    return true
                                }
                            }

                            loadUrl(tab.url)
                        }
                        webViews[tab.id] = wv
                        container.addView(
                            wv,
                            FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT
                            )
                        )
                    }
                }

                // Toggle visibility without destroying
                container.visibility = if (isTabVisible) View.VISIBLE else View.INVISIBLE
                webViews.forEach { (id, wv) ->
                    val isActive = isTabVisible && id == activeTabId
                    wv.visibility = if (isActive) View.VISIBLE else View.INVISIBLE
                    if (isActive) wv.bringToFront()
                }
            }
        )
    }

    if (showRenameDialog && activeTab != null) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("Đổi tên tab") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text("Tên tab") }
                )
            },
            confirmButton = {
                Button(onClick = {
                    vm.renameAiTab(activeTab.id, renameText)
                    showRenameDialog = false
                }) { Text("Lưu") }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) { Text("Hủy") }
            }
        )
    }

    if (showDomainsDialog) {
        AlertDialog(
            onDismissRequest = { showDomainsDialog = false },
            title = { Text("Domain được phép nối Bridge") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Cho phép mọi trang web", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = perms.allowAllDomains,
                            onCheckedChange = { allow ->
                                vm.browserFeatures.setAllowAllDomains(allow)
                                vm.updatePermissions { it.copy(allowAllDomains = allow) }
                            }
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedTextField(
                            value = newDomainInput,
                            onValueChange = { newDomainInput = it },
                            placeholder = { Text("vd: deepseek.com") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(onClick = {
                            vm.addDomain(newDomainInput)
                            newDomainInput = ""
                        }) { Text("Thêm") }
                    }
                    allowedDomains.forEach { d ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(d, style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily))
                            IconButton(onClick = { vm.removeDomain(d) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Xóa $d", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDomainsDialog = false }) { Text("Đóng") }
            }
        )
    }
}
