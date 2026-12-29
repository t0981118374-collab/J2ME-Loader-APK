package com.example.ui.screens

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.NanoShellViewModel
import com.example.core.TerminalEntry
import com.example.core.TerminalLineKind
import com.example.ui.theme.MonoFontFamily
import kotlinx.coroutines.launch
import org.json.JSONObject

private class TerminalJsBridge(
    private val mainHandler: Handler,
    private val onReady: () -> Unit,
    private val onCommand: (String) -> Unit,
    private val onClear: () -> Unit
) {
    @JavascriptInterface
    fun onReady() {
        mainHandler.post { onReady() }
    }

    @JavascriptInterface
    fun sendCommand(cmd: String?) {
        val clean = cmd?.trim().orEmpty()
        if (clean.isNotEmpty()) {
            mainHandler.post { onCommand(clean) }
        }
    }

    @JavascriptInterface
    fun clear() {
        mainHandler.post { onClear() }
    }

    @JavascriptInterface
    fun onResize(cols: Int, rows: Int) {
        // Reserved for PTY/native CLI resize events
    }
}

private fun formatAnsiLine(entry: TerminalEntry): String {
    val colorCode = when (entry.kind) {
        TerminalLineKind.INPUT -> "\u001B[1;32m"
        TerminalLineKind.OUTPUT -> "\u001B[37m"
        TerminalLineKind.SYSTEM -> "\u001B[34m"
        TerminalLineKind.ERROR -> "\u001B[1;31m"
        TerminalLineKind.SUCCESS -> "\u001B[1;33m"
    }
    return "$colorCode${entry.text}\u001B[0m"
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TerminalScreen(vm: NanoShellViewModel) {
    val lines by vm.terminalEngine.lines.collectAsStateWithLifecycle()
    val history by vm.terminalEngine.history.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    var input by remember { mutableStateOf("") }
    var historyIdx by remember { mutableIntStateOf(-1) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var isTermReady by remember { mutableStateOf(false) }
    val syncedIds = remember { mutableSetOf<Long>() }

    val quickCmds = listOf(
        "help",
        "status",
        "ls @internal/workspace/samples",
        "run @internal/workspace/samples/textdemo.jar",
        "text",
        "ram 0 32",
        "ls @shared",
        "clear"
    )

    fun flushAllLinesToXterm(view: WebView, entries: List<TerminalEntry>) {
        val sb = StringBuilder()
        sb.append("window.termClear && window.termClear();")
        syncedIds.clear()
        entries.forEach { e ->
            syncedIds.add(e.id)
            sb.append("window.termWriteln && window.termWriteln(${JSONObject.quote(formatAnsiLine(e))});")
        }
        view.evaluateJavascript(sb.toString(), null)
    }

    fun submit(cmd: String) {
        val clean = cmd.trim()
        if (clean.isEmpty()) return
        input = ""
        historyIdx = -1
        scope.launch {
            vm.terminalEngine.execute(clean)
        }
    }

    LaunchedEffect(lines, isTermReady, webViewRef) {
        val view = webViewRef ?: return@LaunchedEffect
        if (!isTermReady) return@LaunchedEffect
        if (lines.isEmpty() || (syncedIds.isNotEmpty() && lines.first().id > syncedIds.max())) {
            flushAllLinesToXterm(view, lines)
            return@LaunchedEffect
        }
        val missing = lines.filterNot { syncedIds.contains(it.id) }
        if (missing.size == lines.size || (lines.size == 1 && syncedIds.size > 1)) {
            flushAllLinesToXterm(view, lines)
        } else if (missing.isNotEmpty()) {
            val js = buildString {
                missing.forEach { e ->
                    syncedIds.add(e.id)
                    append("window.termWriteln && window.termWriteln(${JSONObject.quote(formatAnsiLine(e))});")
                }
            }
            view.evaluateJavascript(js, null)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.destroy()
            webViewRef = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Header strip
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainer
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Default.Terminal,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text("NanoShell xterm.js 5.5", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Offline Hub + /system/bin/sh • Tách biệt AppStudio",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row {
                    IconButton(
                        onClick = {
                            if (history.isNotEmpty()) {
                                historyIdx = if (historyIdx <= 0) history.lastIndex else historyIdx - 1
                                input = history[historyIdx]
                            }
                        },
                        modifier = Modifier.testTag("terminal_history_button")
                    ) {
                        Icon(Icons.Default.History, contentDescription = "Lệnh trước")
                    }
                    IconButton(
                        onClick = {
                            syncedIds.clear()
                            vm.terminalEngine.clear()
                        },
                        modifier = Modifier.testTag("terminal_clear_button")
                    ) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = "Xóa màn hình")
                    }
                }
            }
        }

        // Quick command chips
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(horizontal = 2.dp)
        ) {
            items(quickCmds) { cmd ->
                val chipLabel = cmd.substringAfterLast('/').ifBlank { cmd }
                Surface(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { submit(cmd) }
                        .testTag("term_chip_${chipLabel.replace(" ", "_").replace("@", "").replace(".", "_")}"),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    ) {
                        Text(
                            text = if (cmd.startsWith("run ")) "run $chipLabel" else if (cmd.startsWith("ls @internal/workspace/")) "ls samples" else cmd,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily, fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        // Offline xterm.js 5.5.0 WebView (isolated: only TermHost, NO AppStudio bridge)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            shape = RoundedCornerShape(16.dp),
            color = Color(0xFF070A0F)
        ) {
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(16.dp))
                    .testTag("terminal_xterm_webview"),
                factory = { context ->
                    WebView(context).apply {
                        setBackgroundColor(android.graphics.Color.parseColor("#070A0F"))
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = false
                        settings.allowFileAccess = true
                        settings.allowContentAccess = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        // Intentionally ONLY TermHost is exposed here (never AppStudio)
                        addJavascriptInterface(
                            TerminalJsBridge(
                                mainHandler = mainHandler,
                                onReady = { isTermReady = true },
                                onCommand = { cmd -> submit(cmd) },
                                onClear = {
                                    syncedIds.clear()
                                    vm.terminalEngine.clear()
                                }
                            ),
                            "TermHost"
                        )
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                isTermReady = true
                            }
                        }
                        loadUrl("file:///android_asset/terminal/index.html")
                        webViewRef = this
                    }
                }
            )
        }

        // Command input bar (convenient mobile IME input alongside direct xterm typing)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = {
                    Text(
                        "Nhập lệnh hub hoặc shell...",
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = MonoFontFamily)
                    )
                },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = MonoFontFamily),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit(input) }),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("terminal_input")
            )
            FilledIconButton(
                onClick = { submit(input) },
                modifier = Modifier
                    .size(52.dp)
                    .testTag("terminal_send_button")
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Gửi lệnh")
            }
        }
    }
}
