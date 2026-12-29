package com.example.core

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.FileInputStream
import java.util.UUID

class BrowserFeatures(
    private val context: Context,
    private val logs: AppLogs
) {
    private val prefs = context.getSharedPreferences("nanoshell_browser", Context.MODE_PRIVATE)
    private val keyApiUuid = "virtual_api_key"
    private val keyDomains = "allowed_domains"
    private val keyAllowAll = "allow_all_domains"

    val virtualHost = "app-shell.local"

    val apiKey: String by lazy {
        prefs.getString(keyApiUuid, null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString(keyApiUuid, it).apply()
        }
    }

    val bridgeSdkScript: String by lazy {
        runCatching {
            context.assets.open("bridge_sdk.js").bufferedReader().use { it.readText() }
        }.getOrElse {
            logs.app("Bridge", "Không đọc được assets/bridge_sdk.js: ${it.message}", LogLevel.ERROR)
            ""
        }
    }

    fun getAllowedDomains(): List<String> {
        val raw = prefs.getString(keyDomains, null) ?: return BridgePromptBuilder.DEFAULT_ALLOWED_DOMAINS
        val parsed = raw.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        return parsed.ifEmpty { BridgePromptBuilder.DEFAULT_ALLOWED_DOMAINS }
    }

    fun addAllowedDomain(domain: String) {
        val clean = domain.trim().lowercase()
            .removePrefix("https://").removePrefix("http://")
            .substringBefore('/').substringBefore(':')
        if (clean.isEmpty()) return
        val updated = (getAllowedDomains() + clean).distinct()
        prefs.edit().putString(keyDomains, updated.joinToString(",")).apply()
    }

    fun removeAllowedDomain(domain: String) {
        val updated = getAllowedDomains().filterNot { it.equals(domain.trim(), ignoreCase = true) }
        prefs.edit().putString(keyDomains, updated.joinToString(",")).apply()
    }

    fun isAllowAllDomains(): Boolean = prefs.getBoolean(keyAllowAll, false)

    fun setAllowAllDomains(allow: Boolean) {
        prefs.edit().putBoolean(keyAllowAll, allow).apply()
    }

    fun isUrlAllowed(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        if (isAllowAllDomains()) return true
        val host = runCatching { Uri.parse(url).host?.lowercase() }.getOrNull() ?: return false
        return getAllowedDomains().any { allowed ->
            host == allowed || host.endsWith(".$allowed")
        }
    }

    fun handleVirtualRequest(
        request: WebResourceRequest,
        bridge: StudioBridge,
        j2meClient: J2meClient
    ): WebResourceResponse? {
        val uri = request.url ?: return null
        if (!uri.host.equals(virtualHost, ignoreCase = true)) return null
        val path = uri.path ?: "/"

        return when {
            path == "/sdk.js" -> {
                WebResourceResponse(
                    "application/javascript",
                    "UTF-8",
                    200,
                    "OK",
                    mapOf("Access-Control-Allow-Origin" to "*"),
                    ByteArrayInputStream(bridgeSdkScript.toByteArray(Charsets.UTF_8))
                )
            }
            path == "/media/last_screenshot.png" -> {
                val f = j2meClient.screenshotFileRef()
                if (!f.exists()) {
                    jsonResponse(404, JSONObject().put("ok", false).put("error", "NO_SCREENSHOT"))
                } else {
                    WebResourceResponse(
                        "image/png",
                        null,
                        200,
                        "OK",
                        mapOf("Cache-Control" to "no-store"),
                        FileInputStream(f)
                    )
                }
            }
            path.startsWith("/api/") -> {
                val suppliedKey = uri.getQueryParameter("key")
                if (suppliedKey != apiKey) {
                    return jsonResponse(403, JSONObject().put("ok", false).put("error", "INVALID_KEY"))
                }
                val cmd = path.removePrefix("/api/").trim('/')
                val args = JSONObject()
                uri.queryParameterNames.forEach { name ->
                    if (name != "key") args.put(name, uri.getQueryParameter(name))
                }
                val out = bridge.call(cmd, args.toString())
                WebResourceResponse(
                    "application/json",
                    "UTF-8",
                    200,
                    "OK",
                    mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "no-store"),
                    ByteArrayInputStream(out.toByteArray(Charsets.UTF_8))
                )
            }
            else -> jsonResponse(404, JSONObject().put("ok", false).put("error", "UNKNOWN_ENDPOINT"))
        }
    }

    private fun jsonResponse(status: Int, body: JSONObject): WebResourceResponse {
        return WebResourceResponse(
            "application/json",
            "UTF-8",
            status,
            if (status == 200) "OK" else "Error",
            mapOf("Cache-Control" to "no-store"),
            ByteArrayInputStream(body.toString().toByteArray(Charsets.UTF_8))
        )
    }
}
