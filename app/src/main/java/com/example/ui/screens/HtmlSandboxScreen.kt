package com.example.ui.screens

import android.annotation.SuppressLint
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.NanoShellViewModel

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun HtmlSandboxScreen(vm: NanoShellViewModel) {
    val html by vm.htmlContent.collectAsStateWithLifecycle()
    val lastLoaded = remember { arrayOf("") }

    AndroidView(
        modifier = Modifier
            .fillMaxSize()
            .testTag("html_sandbox_webview"),
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                // Intentionally NO AppStudio JavascriptInterface attached here (sandboxed HTML view)
                webViewClient = WebViewClient()
                loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
                lastLoaded[0] = html
            }
        },
        update = { webView ->
            if (lastLoaded[0] != html) {
                webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
                lastLoaded[0] = html
            }
        }
    )
}
