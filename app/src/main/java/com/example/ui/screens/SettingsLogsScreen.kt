package com.example.ui.screens

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.LogChannel
import com.example.core.LogEntry
import com.example.core.LogLevel
import com.example.core.NanoShellViewModel
import com.example.ui.theme.MonoFontFamily

@Composable
fun SettingsLogsScreen(vm: NanoShellViewModel) {
    val context = LocalContext.current
    val perms by vm.permissions.collectAsStateWithLifecycle()
    val allLogs by vm.logs.entries.collectAsStateWithLifecycle()
    val diagMsg by vm.lastDiagnosticResult.collectAsStateWithLifecycle()
    val backend by vm.j2meClient.backendLabel.collectAsStateWithLifecycle()

    var activeChannel by remember { mutableStateOf(LogChannel.ALL) }
    var logsPaused by remember { mutableStateOf(false) }
    var expandedLogId by remember { mutableStateOf<Long?>(null) }

    val shownLogs = remember(allLogs, activeChannel) {
        allLogs.filter { activeChannel == LogChannel.ALL || it.channel == activeChannel }.takeLast(120).reversed()
    }

    fun shareLogs() {
        runCatching {
            val file = vm.logs.exportAllToFile()
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Chia sẻ nhật ký NanoShell"))
        }.onFailure { vm.toast("Không chia sẻ được tệp log: ${it.message}") }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Prompt push card
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 2.dp
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Kết nối Prompt mẫu cho AI", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Prompt hướng dẫn AI ưu tiên `get_text` -> `load_profile`/`read_ram` trước khi dùng `screenshot`, và tự mở khóa 1 lượt `[APP_RESULT]`.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { vm.pushPromptToAiAndSend() },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("push_prompt_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Đẩy & Gửi", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { vm.copyPromptOnly() },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("copy_prompt_button")
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Sao chép", maxLines = 1)
                        }
                    }
                }
            }
        }

        // 2. Quick Diagnostic Tests (Step 3 verification ladder)
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Kiểm tra tại chỗ (4 bài Test)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = backend,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { vm.runDiagTest1StartHello() },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("diag_test_1")
                        ) { Text("1. Chạy hello.jar", maxLines = 1) }
                        OutlinedButton(
                            onClick = { vm.runDiagTest2GetText() },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("diag_test_2")
                        ) { Text("2. Test get_text", maxLines = 1) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { vm.runDiagTest3ReadRam() },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("diag_test_3")
                        ) { Text("3. Test read_ram", maxLines = 1) }
                        OutlinedButton(
                            onClick = { vm.runDiagTest4WriteShared() },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("diag_test_4")
                        ) { Text("4. Ghi @shared", maxLines = 1) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { vm.runDiagPlaygroundScenario() },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("diag_test_playground")
                        ) {
                            Icon(Icons.Default.BugReport, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Test Vùng thử", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { vm.runDiagResetMemory() },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("diag_reset_ram")
                        ) {
                            Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Reset RAM/Sock", maxLines = 1)
                        }
                    }

                    diagMsg?.let { msg ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            }
        }

        // 3. Bridge Permissions & Safety Lock
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Quyền cầu nối & Khóa an toàn", style = MaterialTheme.typography.titleMedium)
                    PermSwitchRow(
                        title = "Cho phép thực thi <app_cmd>",
                        subtitle = "Nhận lệnh JSON từ AI trên trang được phép",
                        checked = perms.allowAutoCommands,
                        tag = "perm_auto_cmds"
                    ) { v -> vm.updatePermissions { it.copy(allowAutoCommands = v) } }

                    PermSwitchRow(
                        title = "Tự gửi lại [APP_RESULT] (quota=${perms.autoReplyQuota})",
                        subtitle = "Mặc định khóa để tránh AI tự lặp tin nhắn",
                        checked = perms.allowAutoReplyToPerchance,
                        tag = "perm_auto_reply"
                    ) { v ->
                        vm.updatePermissions {
                            it.copy(allowAutoReplyToPerchance = v, autoReplyQuota = if (v) 1 else 0)
                        }
                    }

                    PermSwitchRow(
                        title = "Chế độ khóa 1 lượt (one-shot)",
                        subtitle = "Tự khóa lại ngay sau khi gửi xong 1 phản hồi",
                        checked = perms.oneShotAutoReplyOnly,
                        tag = "perm_one_shot"
                    ) { v -> vm.updatePermissions { it.copy(oneShotAutoReplyOnly = v) } }

                    PermSwitchRow(
                        title = "Tự khóa Vùng thử khi AI làm việc",
                        subtitle = "Ngăn chạm nhầm khi AI đang chạy kịch bản",
                        checked = perms.autoLockPlaygroundDuringWork,
                        tag = "perm_lock_playground"
                    ) { v -> vm.updatePermissions { it.copy(autoLockPlaygroundDuringWork = v) } }

                    PermSwitchRow(
                        title = "Cho phép lệnh term_exec",
                        subtitle = "Cho phép AI gửi lệnh tới Hub Terminal",
                        checked = perms.allowTerminalExec,
                        tag = "perm_term_exec"
                    ) { v -> vm.updatePermissions { it.copy(allowTerminalExec = v) } }
                }
            }
        }

        // 4. 3-Channel Log Header & Actions
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Nhật ký 3 kênh (${shownLogs.size})", style = MaterialTheme.typography.titleMedium)
                        Row {
                            IconButton(onClick = {
                                logsPaused = !logsPaused
                                vm.logs.setPaused(logsPaused)
                            }) {
                                Icon(
                                    imageVector = if (logsPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                    contentDescription = if (logsPaused) "Tiếp tục cập nhật log" else "Tạm dừng cập nhật log"
                                )
                            }
                            IconButton(onClick = {
                                vm.copyToClipboard("NanoShell Logs", vm.logs.formatAsText(activeChannel))
                                vm.toast("Đã sao chép log")
                            }) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy tất cả log")
                            }
                            IconButton(onClick = { shareLogs() }) {
                                Icon(Icons.Default.Share, contentDescription = "Chia sẻ file log")
                            }
                            IconButton(onClick = { vm.logs.clear(activeChannel) }) {
                                Icon(Icons.Default.DeleteSweep, contentDescription = "Xóa log")
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        LogChannel.entries.forEach { ch ->
                            FilterChip(
                                selected = activeChannel == ch,
                                onClick = { activeChannel = ch },
                                label = { Text(ch.label, maxLines = 1) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("log_channel_${ch.key}")
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            vm.copyToClipboard("NanoShell Errors", vm.logs.formatAsText(activeChannel, errorsOnly = true))
                            vm.toast("Đã sao chép dòng lỗi")
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text("Copy riêng các dòng lỗi")
                    }
                }
            }
        }

        if (shownLogs.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Chưa có dòng nhật ký nào trong kênh này.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(shownLogs, key = { it.id }) { entry ->
                LogRowCard(
                    entry = entry,
                    expanded = expandedLogId == entry.id,
                    onToggle = {
                        expandedLogId = if (expandedLogId == entry.id) null else entry.id
                    }
                )
            }
        }
    }
}

@Composable
private fun PermSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    tag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = Modifier.testTag(tag))
    }
}

@Composable
private fun LogRowCard(entry: LogEntry, expanded: Boolean, onToggle: () -> Unit) {
    val badgeColor = when (entry.level) {
        LogLevel.OK -> MaterialTheme.colorScheme.primary
        LogLevel.WARN -> MaterialTheme.colorScheme.secondary
        LogLevel.ERROR -> MaterialTheme.colorScheme.error
        LogLevel.INFO -> MaterialTheme.colorScheme.tertiary
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onToggle),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "[${entry.timeLabel}][${entry.channel.key.uppercase()}] ${entry.tag}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                    color = badgeColor
                )
                Text(
                    text = entry.level.badge,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                    color = badgeColor
                )
            }
            Text(
                text = entry.message,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = if (expanded) 40 else 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
