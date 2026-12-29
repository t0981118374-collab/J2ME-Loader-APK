package com.example.core

import org.json.JSONArray
import org.json.JSONObject

enum class MainTab(val label: String) {
    SCREEN("Màn hình"),
    AI("AI Web"),
    PROJECT("Dự án"),
    SETTINGS("Cài đặt")
}

enum class ScreenMode(val label: String) {
    J2ME("Game J2ME"),
    TERMINAL("Terminal"),
    PLAYGROUND("Vùng thử"),
    HTML("HTML")
}

enum class ControlMode(val label: String, val shortLabel: String) {
    DUAL("Song song (ưu tiên người)", "Song song"),
    USER_ONLY("Người chơi", "Người"),
    AI_ONLY("AI chơi", "AI chơi")
}

enum class GameStatus(val label: String) {
    STOPPED("Đã dừng"),
    INSTALLING("Đang nạp..."),
    STARTING("Đang khởi động..."),
    RUNNING("Đang chạy"),
    PAUSED("Tạm dừng"),
    ERROR("Lỗi")
}

enum class StorageZone(val prefix: String, val label: String) {
    INTERNAL("@internal", "@internal"),
    SHARED("@shared", "@shared")
}

data class GameTextItem(
    val text: String,
    val x: Int,
    val y: Int,
    val anchor: Int
)

data class GameMacro(
    val label: String,
    val keys: List<String> = emptyList(),
    val tapX: Int? = null,
    val tapY: Int? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("label", label)
        if (keys.isNotEmpty()) put("keys", JSONArray(keys))
        if (tapX != null && tapY != null) put("tap", JSONArray(listOf(tapX, tapY)))
    }

    companion object {
        fun fromJson(obj: JSONObject): GameMacro? {
            val label = obj.optString("label").trim()
            if (label.isEmpty()) return null
            val keysList = mutableListOf<String>()
            obj.optJSONArray("keys")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val k = arr.optString(i).trim()
                    if (k.isNotEmpty()) keysList.add(k)
                }
            }
            var tx: Int? = null
            var ty: Int? = null
            obj.optJSONArray("tap")?.let { tapArr ->
                if (tapArr.length() >= 2) {
                    tx = tapArr.optInt(0)
                    ty = tapArr.optInt(1)
                }
            }
            return GameMacro(label = label, keys = keysList, tapX = tx, tapY = ty)
        }
    }
}

data class GameProfile(
    val gameId: String,
    val title: String,
    val ramOffsets: Map<String, Int> = emptyMap(),
    val macros: List<GameMacro> = emptyList(),
    val notes: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("gameId", gameId)
        put("title", title)
        val ramObj = JSONObject()
        ramOffsets.forEach { (k, v) -> ramObj.put(k, v) }
        put("ramOffsets", ramObj)
        val macroArr = JSONArray()
        macros.forEach { macroArr.put(it.toJson()) }
        put("macros", macroArr)
        put("notes", notes)
    }

    companion object {
        fun fromJson(gameIdFallback: String, obj: JSONObject): GameProfile {
            val id = obj.optString("gameId").ifBlank { gameIdFallback }
            val title = obj.optString("title").ifBlank { id }
            val offsets = linkedMapOf<String, Int>()
            obj.optJSONObject("ramOffsets")?.let { ro ->
                val it = ro.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    offsets[k] = ro.optInt(k, 0)
                }
            }
            val macroList = mutableListOf<GameMacro>()
            obj.optJSONArray("macros")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { mo ->
                        GameMacro.fromJson(mo)?.let(macroList::add)
                    }
                }
            }
            return GameProfile(
                gameId = id,
                title = title,
                ramOffsets = offsets,
                macros = macroList,
                notes = obj.optString("notes", "")
            )
        }
    }
}

data class BridgePermissions(
    val allowAutoCommands: Boolean = true,
    val allowAutoReplyToPerchance: Boolean = false,
    val oneShotAutoReplyOnly: Boolean = true,
    val autoReplyQuota: Int = 0,
    val autoLockPlaygroundDuringWork: Boolean = true,
    val allowTerminalExec: Boolean = true,
    val allowAllDomains: Boolean = false
)

data class TapMarker(
    val id: Long,
    val targetLabel: String,
    val xFraction: Float,
    val yFraction: Float,
    val isSwipe: Boolean = false,
    val endXFraction: Float = xFraction,
    val endYFraction: Float = yFraction,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class PlaygroundState(
    val selectedColor: String = "mint",
    val statusText: String = "Sẵn sàng kiểm thử cầu nối AI.",
    val powerOn: Boolean = true,
    val turboOn: Boolean = false,
    val alertOn: Boolean = false,
    val level: Float = 0.45f,
    val isLockedByAi: Boolean = false,
    val lockReason: String = "AI đang làm việc...",
    val lastMarker: TapMarker? = null
)

data class AiTabItem(
    val id: String,
    val title: String,
    val url: String,
    val progress: Int = 0,
    val isLoading: Boolean = false,
    val desktopMode: Boolean = false
)

data class TerminalEntry(
    val id: Long,
    val text: String,
    val kind: TerminalLineKind
)

enum class TerminalLineKind {
    INPUT,
    OUTPUT,
    SYSTEM,
    ERROR,
    SUCCESS
}

data class FileEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val zone: StorageZone
)

data class NoticeBanner(
    val message: String,
    val targetTab: MainTab,
    val targetScreenMode: ScreenMode? = null
)

data class ProgressState(
    val visible: Boolean = false,
    val label: String = "",
    val fraction: Float? = null
)

object BridgePromptBuilder {
    const val DEFAULT_AI_URL = "https://perchance.org/ai-chat"

    val DEFAULT_ALLOWED_DOMAINS = listOf(
        "perchance.org",
        "gemini.google.com",
        "aistudio.google.com",
        "chatgpt.com",
        "chat.openai.com",
        "localhost",
        "127.0.0.1"
    )

    fun buildSamplePrompt(): String = """
Bạn đang kết nối với ứng dụng Android **NanoShell** qua cầu nối `<app_cmd>`.
Khi cần gọi công cụ trên thiết bị, hãy xuất ĐÚNG một thẻ JSON:
`<app_cmd>{"cmd":"TEN_LENH","args":{...}}</app_cmd>`
Ứng dụng sẽ thực thi và trả kết quả về dạng `[APP_RESULT]`.

Quy trình tối ưu khi chơi/phân tích game J2ME (nhẹ trước, nặng sau):
1. Gọi `get_text` để đọc toàn bộ chuỗi chữ + tọa độ `(x, y)` trong frame hiện tại (nhanh, ít token).
2. Gọi `load_profile` để kiểm tra offset RAM & nút macro đã lưu ở `@shared/mods/<game_id>.json`.
3. Gọi `read_ram` với `{offset, len}` (tối đa 4096 byte) để theo dõi HP/Điểm/Tọa độ.
4. Chỉ gọi `screenshot` khi `get_text` rỗng (chữ vẽ bằng sprite) hoặc lần đầu lập profile.

Các lệnh hỗ trợ chính:
- Trạng thái & game: `ping`, `help`, `game_status`, `run_jar` `{path}`, `stop_game`, `pause_game` `{enabled}`, `get_text`, `read_ram` `{offset, len}`, `write_ram` `{offset, hex}`, `save_state` `{path}`, `load_state` `{path}`, `key` `{code}`, `tap` `{x, y}`, `swipe` `{x1, y1, x2, y2}`, `screenshot`
- Profile & Macro: `load_profile` `{gameId}`, `save_profile` `{gameId, data}`
- Tệp 2 vùng (`@internal/` & `@shared/`): `list_dir` `{path}`, `read_file` `{path}`, `write_file` `{path, content}`, `replace` `{path, find, replace}`, `search` `{path, query}`, `zip` `{path, out}`, `unzip` `{path, out}`
- Vùng thử & UI: `start_work` `{reason}`, `done_work`, `set_color` `{color}`, `set_text` `{text}`, `set_level` `{value}`, `toggle` `{name, value}`, `show_html` `{html}`, `show_progress` `{label, value}`, `hide_progress`
- Terminal & Log: `term_exec` `{command}`, `read_log` `{channel}`, `memory_status`, `reset_ram`

Hãy bắt đầu bằng cách gửi: `<app_cmd>{"cmd":"ping","args":{}}</app_cmd>`
""".trimIndent()
}
