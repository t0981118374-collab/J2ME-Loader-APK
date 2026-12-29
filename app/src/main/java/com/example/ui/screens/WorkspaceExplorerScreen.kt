package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderShared
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.R
import com.example.core.FileEntry
import com.example.core.NanoShellViewModel
import com.example.core.StorageResult
import com.example.core.StorageZone
import com.example.ui.theme.MonoFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun WorkspaceExplorerScreen(vm: NanoShellViewModel) {
    val zone by vm.explorerZone.collectAsStateWithLifecycle()
    val path by vm.explorerPath.collectAsStateWithLifecycle()
    val entries by vm.explorerEntries.collectAsStateWithLifecycle()
    val error by vm.explorerError.collectAsStateWithLifecycle()
    val sharedGranted by vm.sharedGranted.collectAsStateWithLifecycle()
    val clipboard by vm.clipboardEntry.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var showNewFolder by remember { mutableStateOf(false) }
    var showNewFile by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var editingEntry by remember { mutableStateOf<FileEntry?>(null) }
    var editorText by remember { mutableStateOf("") }

    val safTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) vm.onSharedTreeSelected(uri)
    }

    val importFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.importExternalFile(uri)
    }

    fun openEntry(entry: FileEntry) {
        if (entry.isDirectory) {
            vm.navigateExplorer(entry.path)
            return
        }
        val lower = entry.name.lowercase()
        when {
            lower.endsWith(".jar") -> vm.openJarInGameScreen(entry.path)
            lower.endsWith(".zip") -> vm.unzipFile(entry)
            lower.endsWith(".html") || lower.endsWith(".htm") -> vm.openHtmlInScreen(entry.path)
            else -> {
                scope.launch {
                    val res = withContext(Dispatchers.IO) { vm.storage.readText(entry.path) }
                    when (res) {
                        is StorageResult.Ok -> {
                            editingEntry = entry
                            editorText = res.data
                        }
                        is StorageResult.Err -> vm.toast(res.message)
                    }
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Dual-zone switcher (@internal vs @shared SAF)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = zone == StorageZone.INTERNAL,
                    onClick = { vm.switchExplorerZone(StorageZone.INTERNAL) },
                    label = { Text("Nội bộ (@internal)") },
                    leadingIcon = { Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("zone_internal_chip")
                )
                FilterChip(
                    selected = zone == StorageZone.SHARED,
                    onClick = { vm.switchExplorerZone(StorageZone.SHARED) },
                    label = { Text("Chia sẻ (@shared)") },
                    leadingIcon = { Icon(Icons.Default.FolderShared, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("zone_shared_chip")
                )
            }

            // Breadcrumb + Quick Actions
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { vm.navigateExplorerUp() },
                        modifier = Modifier.testTag("explorer_up_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Thư mục cha")
                    }
                    Text(
                        text = path,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { importFileLauncher.launch(arrayOf("*/*")) }) {
                        Icon(Icons.Default.UploadFile, contentDescription = "Nhập tệp")
                    }
                    IconButton(onClick = {
                        newName = ""
                        showNewFolder = true
                    }) {
                        Icon(Icons.Default.CreateNewFolder, contentDescription = "Tạo thư mục")
                    }
                    IconButton(onClick = { vm.refreshExplorer() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Làm mới")
                    }
                }
            }

            // Clipboard Bar (Cut/Copy -> Paste)
            clipboard?.let { (clipItem, isCut) ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${if (isCut) "Cắt" else "Chép"}: ${clipItem.name}",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Row {
                            TextButton(onClick = { vm.clearClipboard() }) { Text("Hủy") }
                            Button(onClick = { vm.pasteClipboard() }) {
                                Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Dán")
                            }
                        }
                    }
                }
            }

            // Shared folder permission CTA if not granted
            if (zone == StorageZone.SHARED && !sharedGranted) {
                EmptyWorkspaceBanner(
                    title = "Kết nối thư mục chia sẻ (@shared)",
                    subtitle = "Cấp quyền 1 lần qua Android SAF để đọc/ghi Documents/AiWork (jars/, mods/, exports/) mà không cần quyền bộ nhớ rộng.",
                    actionLabel = "Chọn thư mục Documents/AiWork",
                    onAction = { safTreeLauncher.launch(null) }
                )
            } else if (error != null) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = error.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            } else if (entries.isEmpty()) {
                EmptyWorkspaceBanner(
                    title = "Thư mục trống",
                    subtitle = "Nhấn + để tạo tệp mới hoặc nhập tệp .jar / .json từ thiết bị.",
                    actionLabel = "Nhập tệp",
                    onAction = { importFileLauncher.launch(arrayOf("*/*")) }
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = 84.dp)
                ) {
                    items(entries, key = { it.path }) { entry ->
                        FileRowCard(
                            entry = entry,
                            onClick = { openEntry(entry) },
                            onCopy = { vm.setClipboardFile(entry, false) },
                            onCut = { vm.setClipboardFile(entry, true) },
                            onDelete = { vm.deleteFileEntry(entry) }
                        )
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = {
                newName = ""
                showNewFile = true
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .testTag("explorer_fab_new_file")
        ) {
            Icon(Icons.Default.Add, contentDescription = "Tạo tệp mới")
        }
    }

    if (showNewFolder) {
        AlertDialog(
            onDismissRequest = { showNewFolder = false },
            title = { Text("Tạo thư mục mới") },
            text = {
                OutlinedTextField(value = newName, onValueChange = { newName = it }, singleLine = true, label = { Text("Tên thư mục") })
            },
            confirmButton = {
                Button(onClick = {
                    vm.createFolder(newName)
                    showNewFolder = false
                }) { Text("Tạo") }
            },
            dismissButton = { TextButton(onClick = { showNewFolder = false }) { Text("Hủy") } }
        )
    }

    if (showNewFile) {
        AlertDialog(
            onDismissRequest = { showNewFile = false },
            title = { Text("Tạo tệp mới") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    placeholder = { Text("vd: note.txt hoặc mod.json") },
                    label = { Text("Tên tệp") }
                )
            },
            confirmButton = {
                Button(onClick = {
                    vm.createFile(newName)
                    showNewFile = false
                }) { Text("Tạo") }
            },
            dismissButton = { TextButton(onClick = { showNewFile = false }) { Text("Hủy") } }
        )
    }

    editingEntry?.let { entry ->
        AlertDialog(
            onDismissRequest = { editingEntry = null },
            title = {
                Text(entry.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            },
            text = {
                OutlinedTextField(
                    value = editorText,
                    onValueChange = { editorText = it },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 340.dp)
                )
            },
            confirmButton = {
                Button(onClick = {
                    vm.saveEditedFile(entry.path, editorText)
                    editingEntry = null
                }) { Text("Lưu (có backup)") }
            },
            dismissButton = {
                TextButton(onClick = { editingEntry = null }) { Text("Đóng") }
            }
        )
    }
}

@Composable
private fun FileRowCard(
    entry: FileEntry,
    onClick: () -> Unit,
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onDelete: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    val lower = entry.name.lowercase()
    val icon = when {
        entry.isDirectory -> Icons.Default.Folder
        lower.endsWith(".jar") -> Icons.Default.SportsEsports
        lower.endsWith(".zip") -> Icons.Default.Archive
        else -> Icons.AutoMirrored.Filled.InsertDriveFile
    }
    val tint = when {
        entry.isDirectory -> MaterialTheme.colorScheme.secondary
        lower.endsWith(".jar") -> MaterialTheme.colorScheme.primary
        lower.endsWith(".zip") -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag("file_row_${entry.name}"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(26.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val hint = when {
                    entry.isDirectory -> "Thư mục"
                    lower.endsWith(".jar") -> "Chạm để chạy Game • ${entry.sizeBytes} B"
                    lower.endsWith(".zip") -> "Chạm để giải nén • ${entry.sizeBytes} B"
                    lower.endsWith(".html") -> "Chạm để xem HTML • ${entry.sizeBytes} B"
                    else -> "${entry.sizeBytes} B"
                }
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Tùy chọn tệp")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (entry.zone == StorageZone.INTERNAL) {
                        DropdownMenuItem(
                            text = { Text("Sao chép") },
                            leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                            onClick = { menuOpen = false; onCopy() }
                        )
                        DropdownMenuItem(
                            text = { Text("Cắt") },
                            leadingIcon = { Icon(Icons.Default.ContentCut, contentDescription = null) },
                            onClick = { menuOpen = false; onCut() }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Xóa") },
                        leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) },
                        onClick = { menuOpen = false; onDelete() }
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyWorkspaceBanner(
    title: String,
    subtitle: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_empty_workspace_1798472324178)
    } else null

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            AsyncImage(
                model = R.drawable.img_empty_workspace_1798472324178,
                contentDescription = "Minh họa workspace NanoShell",
                placeholder = previewPainter,
                error = previewPainter,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(14.dp))
            )
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = onAction,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("empty_workspace_action_button")
            ) {
                Text(actionLabel)
            }
        }
    }
}
