package com.example.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

sealed class StorageResult<out T> {
    data class Ok<T>(val data: T) : StorageResult<T>()
    data class Err(val code: String, val message: String) : StorageResult<Nothing>()
}

class StorageRouter(private val context: Context, private val logs: AppLogs) {
    private val prefs = context.getSharedPreferences("nanoshell_storage", Context.MODE_PRIVATE)
    private val keySharedTreeUri = "shared_tree_uri"

    val internalRoot: File = context.filesDir
    val workspaceDir: File = File(internalRoot, "workspace").apply { mkdirs() }
    val backupDir: File = File(internalRoot, "workspace_bak").apply { mkdirs() }
    val trashDir: File = File(internalRoot, "workspace_trash").apply { mkdirs() }
    val runtimeDir: File = File(internalRoot, "runtime").apply { mkdirs() }
    val socketsDir: File = File(runtimeDir, "sockets").apply { mkdirs() }
    val stagedJarsDir: File = File(runtimeDir, "j2me/staged").apply { mkdirs() }
    val statesDir: File = File(runtimeDir, "j2me/states").apply { mkdirs() }
    val rmsDir: File = File(runtimeDir, "j2me/rms").apply { mkdirs() }
    val internalModsDir: File = File(internalRoot, "mods").apply { mkdirs() }
    val ipcDir: File = File(internalRoot, "j2me_ipc").apply { mkdirs() }

    init {
        ensureSeedSamples()
    }

    fun getSharedTreeUri(): Uri? {
        val raw = prefs.getString(keySharedTreeUri, null) ?: return null
        return runCatching { Uri.parse(raw) }.getOrNull()?.takeIf { hasPersistedReadWrite(it) }
    }

    fun setSharedTreeUri(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, flags)
        }
        prefs.edit().putString(keySharedTreeUri, uri.toString()).apply()
        logs.app("Storage", "Đã gắn thư mục @shared: $uri", LogLevel.OK)
        ensureSharedFolders()
    }

    fun clearSharedTreeUri() {
        prefs.edit().remove(keySharedTreeUri).apply()
        logs.app("Storage", "Đã hủy liên kết thư mục @shared")
    }

    fun isSharedGranted(): Boolean = getSharedTreeUri() != null

    fun ensureSharedFolders() {
        val tree = getSharedTreeUri() ?: return
        listOf("jars", "mods", "exports").forEach { folder ->
            ensureSafDirectory(tree, folder)
        }
    }

    fun resolveZone(rawPath: String): Pair<StorageZone, String> {
        val clean = rawPath.trim().replace('\\', '/')
        return when {
            clean == "@shared" || clean.startsWith("@shared/") ->
                StorageZone.SHARED to clean.removePrefix("@shared").trim('/')
            clean == "@internal" || clean.startsWith("@internal/") ->
                StorageZone.INTERNAL to clean.removePrefix("@internal").trim('/')
            else -> StorageZone.INTERNAL to "workspace/${clean.trim('/')}".trimEnd('/')
        }
    }

    fun resolveInternalFile(rel: String): File {
        val normalizedRel = rel.trim('/').ifEmpty { "workspace" }
        val target = File(internalRoot, normalizedRel).canonicalFile
        val rootCanonical = internalRoot.canonicalFile
        if (!target.path.startsWith(rootCanonical.path)) {
            throw SecurityException("Đường dẫn vượt khỏi @internal: $rel")
        }
        return target
    }

    fun listEntries(zonePath: String): StorageResult<List<FileEntry>> {
        val (zone, rel) = resolveZone(zonePath)
        return when (zone) {
            StorageZone.INTERNAL -> runCatching {
                val dir = resolveInternalFile(rel.ifEmpty { "workspace" })
                if (!dir.exists()) return StorageResult.Err("NOT_FOUND", "Không tìm thấy thư mục: $zonePath")
                if (!dir.isDirectory) return StorageResult.Err("NOT_DIR", "Đây không phải thư mục: $zonePath")
                val entries = dir.listFiles().orEmpty()
                    .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })
                    .map { f ->
                        val childRel = f.canonicalPath.removePrefix(internalRoot.canonicalPath).trimStart('/')
                        FileEntry(
                            name = f.name,
                            path = "@internal/$childRel",
                            isDirectory = f.isDirectory,
                            sizeBytes = if (f.isDirectory) 0L else f.length(),
                            lastModifiedMs = f.lastModified(),
                            zone = StorageZone.INTERNAL
                        )
                    }
                StorageResult.Ok(entries)
            }.getOrElse { StorageResult.Err("IO_ERROR", it.message ?: "Lỗi đọc thư mục") }

            StorageZone.SHARED -> {
                val tree = getSharedTreeUri()
                    ?: return StorageResult.Err(
                        "CHUA_CAP_QUYEN_SHARED",
                        "Chưa cấp quyền thư mục @shared. Hãy chọn Documents/AiWork."
                    )
                runCatching {
                    val docId = findSafDocumentId(tree, rel)
                        ?: return StorageResult.Err("NOT_FOUND", "Không tìm thấy: $zonePath")
                    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
                    val out = mutableListOf<FileEntry>()
                    val projection = arrayOf(
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                        DocumentsContract.Document.COLUMN_SIZE,
                        DocumentsContract.Document.COLUMN_LAST_MODIFIED
                    )
                    context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
                        while (c.moveToNext()) {
                            val name = c.getString(0) ?: continue
                            val mime = c.getString(1) ?: ""
                            val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                            val size = if (c.isNull(2)) 0L else c.getLong(2)
                            val mod = if (c.isNull(3)) 0L else c.getLong(3)
                            val childPath = if (rel.isEmpty()) "@shared/$name" else "@shared/$rel/$name"
                            out.add(
                                FileEntry(
                                    name = name,
                                    path = childPath,
                                    isDirectory = isDir,
                                    sizeBytes = if (isDir) 0L else size,
                                    lastModifiedMs = mod,
                                    zone = StorageZone.SHARED
                                )
                            )
                        }
                    }
                    StorageResult.Ok(
                        out.sortedWith(compareByDescending<FileEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
                    )
                }.getOrElse { StorageResult.Err("SAF_ERROR", it.message ?: "Lỗi đọc SAF") }
            }
        }
    }

    fun readText(zonePath: String, maxBytes: Int = 256_000): StorageResult<String> {
        val (zone, rel) = resolveZone(zonePath)
        return when (zone) {
            StorageZone.INTERNAL -> runCatching {
                val f = resolveInternalFile(rel)
                if (!f.exists() || f.isDirectory) return StorageResult.Err("NOT_FOUND", "Không tìm thấy tệp: $zonePath")
                val bytes = f.readBytes()
                val text = if (bytes.size > maxBytes) {
                    String(bytes, 0, maxBytes, Charsets.UTF_8) + "\n...[Cắt bớt ${bytes.size - maxBytes} byte]"
                } else {
                    String(bytes, Charsets.UTF_8)
                }
                StorageResult.Ok(text)
            }.getOrElse { StorageResult.Err("IO_ERROR", it.message ?: "Lỗi đọc tệp") }

            StorageZone.SHARED -> {
                val tree = getSharedTreeUri()
                    ?: return StorageResult.Err("CHUA_CAP_QUYEN_SHARED", "Chưa cấp quyền thư mục @shared.")
                runCatching {
                    val docId = findSafDocumentId(tree, rel)
                        ?: return StorageResult.Err("NOT_FOUND", "Không tìm thấy tệp: $zonePath")
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(tree, docId)
                    context.contentResolver.openInputStream(docUri)?.use { input ->
                        val buffer = ByteArrayOutputStream()
                        val chunk = ByteArray(4096)
                        var total = 0
                        while (true) {
                            val r = input.read(chunk)
                            if (r <= 0) break
                            val keep = minOf(r, maxBytes - total)
                            if (keep > 0) buffer.write(chunk, 0, keep)
                            total += r
                            if (total >= maxBytes) break
                        }
                        StorageResult.Ok(buffer.toString("UTF-8"))
                    } ?: StorageResult.Err("IO_ERROR", "Không mở được luồng đọc SAF")
                }.getOrElse { StorageResult.Err("SAF_ERROR", it.message ?: "Lỗi đọc SAF") }
            }
        }
    }

    fun writeText(zonePath: String, content: String, backupExisting: Boolean = true): StorageResult<String> {
        val (zone, rel) = resolveZone(zonePath)
        if (rel.isBlank()) return StorageResult.Err("INVALID_PATH", "Đường dẫn tệp trống.")
        return when (zone) {
            StorageZone.INTERNAL -> runCatching {
                val f = resolveInternalFile(rel)
                f.parentFile?.mkdirs()
                if (backupExisting && f.exists() && f.isFile) {
                    val bak = File(backupDir, "${f.name}.${System.currentTimeMillis()}.bak")
                    runCatching { f.copyTo(bak, overwrite = true) }
                }
                f.writeText(content, Charsets.UTF_8)
                StorageResult.Ok("@internal/${rel.trim('/')}")
            }.getOrElse { StorageResult.Err("IO_ERROR", it.message ?: "Lỗi ghi tệp") }

            StorageZone.SHARED -> {
                val tree = getSharedTreeUri()
                    ?: return StorageResult.Err("CHUA_CAP_QUYEN_SHARED", "Chưa cấp quyền thư mục @shared.")
                runCatching {
                    val parts = rel.split('/').filter { it.isNotBlank() }
                    val fileName = parts.lastOrNull()
                        ?: return StorageResult.Err("INVALID_PATH", "Tên tệp không hợp lệ.")
                    var parentId = DocumentsContract.getTreeDocumentId(tree)
                    for (seg in parts.dropLast(1)) {
                        parentId = ensureSafChildDir(tree, parentId, seg)
                            ?: return StorageResult.Err("SAF_ERROR", "Không tạo được thư mục con: $seg")
                    }
                    val existingId = findSafChildId(tree, parentId, fileName)
                    val targetUri = if (existingId != null) {
                        DocumentsContract.buildDocumentUriUsingTree(tree, existingId)
                    } else {
                        val parentUri = DocumentsContract.buildDocumentUriUsingTree(tree, parentId)
                        val mime = guessMime(fileName)
                        DocumentsContract.createDocument(context.contentResolver, parentUri, mime, fileName)
                            ?: return StorageResult.Err("SAF_ERROR", "Không tạo được tệp: $fileName")
                    }
                    context.contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                        out.write(content.toByteArray(Charsets.UTF_8))
                    } ?: return StorageResult.Err("IO_ERROR", "Không mở được luồng ghi SAF")
                    StorageResult.Ok("@shared/${parts.joinToString("/")}")
                }.getOrElse { StorageResult.Err("SAF_ERROR", it.message ?: "Lỗi ghi SAF") }
            }
        }
    }

    fun createDirectory(zonePath: String): StorageResult<String> {
        val (zone, rel) = resolveZone(zonePath)
        if (rel.isBlank()) return StorageResult.Err("INVALID_PATH", "Tên thư mục trống.")
        return when (zone) {
            StorageZone.INTERNAL -> runCatching {
                val d = resolveInternalFile(rel)
                if (!d.exists() && !d.mkdirs()) {
                    return StorageResult.Err("IO_ERROR", "Không thể tạo thư mục.")
                }
                StorageResult.Ok("@internal/${rel.trim('/')}")
            }.getOrElse { StorageResult.Err("IO_ERROR", it.message ?: "Lỗi tạo thư mục") }

            StorageZone.SHARED -> {
                val tree = getSharedTreeUri()
                    ?: return StorageResult.Err("CHUA_CAP_QUYEN_SHARED", "Chưa cấp quyền thư mục @shared.")
                runCatching {
                    val parts = rel.split('/').filter { it.isNotBlank() }
                    var parentId = DocumentsContract.getTreeDocumentId(tree)
                    for (seg in parts) {
                        parentId = ensureSafChildDir(tree, parentId, seg)
                            ?: return StorageResult.Err("SAF_ERROR", "Không tạo được thư mục: $seg")
                    }
                    StorageResult.Ok("@shared/${parts.joinToString("/")}")
                }.getOrElse { StorageResult.Err("SAF_ERROR", it.message ?: "Lỗi tạo thư mục SAF") }
            }
        }
    }

    fun deleteEntry(zonePath: String): StorageResult<Unit> {
        val (zone, rel) = resolveZone(zonePath)
        return when (zone) {
            StorageZone.INTERNAL -> runCatching {
                val f = resolveInternalFile(rel)
                if (!f.exists()) return StorageResult.Err("NOT_FOUND", "Không tìm thấy: $zonePath")
                val trashTarget = File(trashDir, "${f.name}.${System.currentTimeMillis()}")
                val moved = f.renameTo(trashTarget)
                if (!moved) f.deleteRecursively()
                StorageResult.Ok(Unit)
            }.getOrElse { StorageResult.Err("IO_ERROR", it.message ?: "Lỗi xóa tệp") }

            StorageZone.SHARED -> {
                val tree = getSharedTreeUri()
                    ?: return StorageResult.Err("CHUA_CAP_QUYEN_SHARED", "Chưa cấp quyền thư mục @shared.")
                runCatching {
                    val docId = findSafDocumentId(tree, rel)
                        ?: return StorageResult.Err("NOT_FOUND", "Không tìm thấy: $zonePath")
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(tree, docId)
                    val ok = DocumentsContract.deleteDocument(context.contentResolver, docUri)
                    if (ok) StorageResult.Ok(Unit)
                    else StorageResult.Err("SAF_ERROR", "Không thể xóa mục này.")
                }.getOrElse { StorageResult.Err("SAF_ERROR", it.message ?: "Lỗi xóa SAF") }
            }
        }
    }

    fun replaceInFile(zonePath: String, find: String, replace: String): StorageResult<Int> {
        val read = readText(zonePath)
        if (read is StorageResult.Err) return read
        val content = (read as StorageResult.Ok).data
        if (find.isEmpty()) return StorageResult.Err("INVALID_ARG", "Chuỗi tìm kiếm rỗng.")
        var count = 0
        var idx = content.indexOf(find)
        while (idx >= 0) {
            count++
            idx = content.indexOf(find, idx + find.length)
        }
        if (count == 0) return StorageResult.Ok(0)
        val updated = content.replace(find, replace)
        return when (val w = writeText(zonePath, updated)) {
            is StorageResult.Ok -> StorageResult.Ok(count)
            is StorageResult.Err -> w
        }
    }

    fun searchInDir(zonePath: String, query: String, maxHits: Int = 40): StorageResult<List<String>> {
        val (zone, rel) = resolveZone(zonePath)
        if (query.isBlank()) return StorageResult.Ok(emptyList())
        if (zone == StorageZone.SHARED) {
            val listing = listEntries(zonePath)
            if (listing is StorageResult.Err) return listing
            val hits = (listing as StorageResult.Ok).data
                .filter { it.name.contains(query, ignoreCase = true) }
                .take(maxHits)
                .map { it.path }
            return StorageResult.Ok(hits)
        }
        return runCatching {
            val root = resolveInternalFile(rel.ifEmpty { "workspace" })
            val hits = mutableListOf<String>()
            root.walkTopDown().maxDepth(5).forEach { f ->
                if (hits.size >= maxHits) return@forEach
                val childRel = f.canonicalPath.removePrefix(internalRoot.canonicalPath).trimStart('/')
                if (f.name.contains(query, ignoreCase = true)) {
                    hits.add("@internal/$childRel")
                } else if (f.isFile && f.length() < 64_000L && isTextExt(f.name)) {
                    val lineIdx = runCatching {
                        f.useLines { seq -> seq.indexOfFirst { it.contains(query, ignoreCase = true) } }
                    }.getOrDefault(-1)
                    if (lineIdx >= 0) hits.add("@internal/$childRel:${lineIdx + 1}")
                }
            }
            StorageResult.Ok(hits)
        }.getOrElse { StorageResult.Err("IO_ERROR", it.message ?: "Lỗi tìm kiếm") }
    }

    fun copyOrMoveInternal(srcPath: String, dstDirPath: String, move: Boolean): StorageResult<String> {
        return runCatching {
            val (_, srcRel) = resolveZone(srcPath)
            val (_, dstRel) = resolveZone(dstDirPath)
            val src = resolveInternalFile(srcRel)
            val dstDir = resolveInternalFile(dstRel.ifEmpty { "workspace" })
            if (!src.exists()) return StorageResult.Err("NOT_FOUND", "Không tìm thấy nguồn: $srcPath")
            dstDir.mkdirs()
            val target = File(dstDir, src.name)
            if (src.isDirectory) {
                src.copyRecursively(target, overwrite = true)
                if (move) src.deleteRecursively()
            } else {
                src.copyTo(target, overwrite = true)
                if (move) src.delete()
            }
            val relOut = target.canonicalPath.removePrefix(internalRoot.canonicalPath).trimStart('/')
            StorageResult.Ok("@internal/$relOut")
        }.getOrElse { StorageResult.Err("IO_ERROR", it.message ?: "Lỗi sao chép/di chuyển") }
    }

    fun importUriIntoCurrent(uri: Uri, targetDirZonePath: String, displayName: String): StorageResult<String> {
        val safeName = displayName.replace(Regex("[^a-zA-Z0-9._\\- ]"), "_").ifBlank { "imported_${System.currentTimeMillis()}" }
        val (zone, rel) = resolveZone(targetDirZonePath)
        return when (zone) {
            StorageZone.INTERNAL -> runCatching {
                val dir = resolveInternalFile(rel.ifEmpty { "workspace" }).apply { mkdirs() }
                val dest = File(dir, safeName)
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(dest).use { output -> input.copyTo(output) }
                } ?: return StorageResult.Err("IO_ERROR", "Không đọc được tệp đã chọn.")
                val outRel = dest.canonicalPath.removePrefix(internalRoot.canonicalPath).trimStart('/')
                StorageResult.Ok("@internal/$outRel")
            }.getOrElse { StorageResult.Err("IO_ERROR", it.message ?: "Lỗi nhập tệp") }

            StorageZone.SHARED -> {
                val tree = getSharedTreeUri()
                    ?: return StorageResult.Err("CHUA_CAP_QUYEN_SHARED", "Chưa cấp quyền thư mục @shared.")
                runCatching {
                    var parentId = DocumentsContract.getTreeDocumentId(tree)
                    for (seg in rel.split('/').filter { it.isNotBlank() }) {
                        parentId = ensureSafChildDir(tree, parentId, seg)
                            ?: return StorageResult.Err("SAF_ERROR", "Không tạo được thư mục: $seg")
                    }
                    val parentUri = DocumentsContract.buildDocumentUriUsingTree(tree, parentId)
                    val destUri = DocumentsContract.createDocument(
                        context.contentResolver,
                        parentUri,
                        guessMime(safeName),
                        safeName
                    ) ?: return StorageResult.Err("SAF_ERROR", "Không tạo được tệp đích trên @shared.")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        context.contentResolver.openOutputStream(destUri, "wt")?.use { out ->
                            input.copyTo(out)
                        }
                    } ?: return StorageResult.Err("IO_ERROR", "Không đọc được tệp nguồn.")
                    val path = if (rel.isEmpty()) "@shared/$safeName" else "@shared/$rel/$safeName"
                    StorageResult.Ok(path)
                }.getOrElse { StorageResult.Err("SAF_ERROR", it.message ?: "Lỗi nhập tệp vào @shared") }
            }
        }
    }

    fun stageJarForRuntime(zonePath: String): StorageResult<File> {
        val (zone, rel) = resolveZone(zonePath)
        return when (zone) {
            StorageZone.INTERNAL -> runCatching {
                val file = resolveInternalFile(rel)
                if (!file.exists() || !file.isFile) {
                    return StorageResult.Err("NOT_FOUND", "Không tìm thấy tệp JAR: $zonePath")
                }
                StorageResult.Ok(file)
            }.getOrElse { StorageResult.Err("IO_ERROR", it.message ?: "Lỗi nạp JAR") }

            StorageZone.SHARED -> {
                val tree = getSharedTreeUri()
                    ?: return StorageResult.Err("CHUA_CAP_QUYEN_SHARED", "Chưa cấp quyền thư mục @shared.")
                runCatching {
                    val docId = findSafDocumentId(tree, rel)
                        ?: return StorageResult.Err("NOT_FOUND", "Không tìm thấy tệp JAR trên @shared: $zonePath")
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(tree, docId)
                    var size = 0L
                    var mod = 0L
                    var name = rel.substringAfterLast('/')
                    context.contentResolver.query(
                        docUri,
                        arrayOf(
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                            DocumentsContract.Document.COLUMN_SIZE,
                            DocumentsContract.Document.COLUMN_LAST_MODIFIED
                        ),
                        null, null, null
                    )?.use { c ->
                        if (c.moveToFirst()) {
                            name = c.getString(0) ?: name
                            size = if (c.isNull(1)) 0L else c.getLong(1)
                            mod = if (c.isNull(2)) 0L else c.getLong(2)
                        }
                    }
                    val baseName = name.substringBeforeLast('.').replace(Regex("[^a-zA-Z0-9._\\-]"), "_")
                    val staged = File(stagedJarsDir, "${baseName}_${size}_${mod}.jar")
                    if (!staged.exists() || staged.length() == 0L) {
                        context.contentResolver.openInputStream(docUri)?.use { input ->
                            FileOutputStream(staged).use { out -> input.copyTo(out) }
                        } ?: return StorageResult.Err("IO_ERROR", "Không copy được JAR từ @shared.")
                        logs.game("Stage", "Đã stage JAR từ @shared -> ${staged.name} (${staged.length()} B)")
                    }
                    StorageResult.Ok(staged)
                }.getOrElse { StorageResult.Err("SAF_ERROR", it.message ?: "Lỗi stage JAR") }
            }
        }
    }

    fun zipPath(srcZonePath: String, outZonePath: String): StorageResult<String> {
        return runCatching {
            val (_, srcRel) = resolveZone(srcZonePath)
            val (_, outRel) = resolveZone(outZonePath)
            val src = resolveInternalFile(srcRel)
            val outFile = resolveInternalFile(outRel)
            if (!src.exists()) return StorageResult.Err("NOT_FOUND", "Không tìm thấy: $srcZonePath")
            outFile.parentFile?.mkdirs()
            ZipOutputStream(FileOutputStream(outFile)).use { zos ->
                if (src.isDirectory) {
                    src.walkTopDown().filter { it.isFile }.forEach { f ->
                        val entryName = f.relativeTo(src).path.replace('\\', '/')
                        zos.putNextEntry(ZipEntry(entryName))
                        FileInputStream(f).use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                } else {
                    zos.putNextEntry(ZipEntry(src.name))
                    FileInputStream(src).use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            StorageResult.Ok("@internal/${outRel.trim('/')}")
        }.getOrElse { StorageResult.Err("ZIP_ERROR", it.message ?: "Lỗi nén zip") }
    }

    fun unzipPath(zipZonePath: String, outDirZonePath: String): StorageResult<String> {
        return runCatching {
            val (_, zipRel) = resolveZone(zipZonePath)
            val (_, outRel) = resolveZone(outDirZonePath)
            val zipFile = resolveInternalFile(zipRel)
            val outDir = resolveInternalFile(outRel).apply { mkdirs() }
            if (!zipFile.exists()) return StorageResult.Err("NOT_FOUND", "Không tìm thấy tệp zip: $zipZonePath")
            val outCanonical = outDir.canonicalFile
            ZipInputStream(FileInputStream(zipFile)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val dest = File(outDir, entry.name).canonicalFile
                    if (!dest.path.startsWith(outCanonical.path)) {
                        throw SecurityException("Zip slip detected: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        dest.mkdirs()
                    } else {
                        dest.parentFile?.mkdirs()
                        FileOutputStream(dest).use { out -> zis.copyTo(out) }
                    }
                    zis.closeEntry()
                }
            }
            StorageResult.Ok("@internal/${outRel.trim('/')}")
        }.getOrElse { StorageResult.Err("UNZIP_ERROR", it.message ?: "Lỗi giải nén") }
    }

    fun saveGameProfile(profile: GameProfile): StorageResult<String> {
        val json = profile.toJson().toString(2)
        val fileName = "${profile.gameId.replace(Regex("[^a-zA-Z0-9._\\-]"), "_")}.json"
        return if (isSharedGranted()) {
            writeText("@shared/mods/$fileName", json, backupExisting = false)
        } else {
            writeText("@internal/mods/$fileName", json, backupExisting = false)
        }
    }

    fun loadGameProfile(gameId: String): GameProfile? {
        val fileName = "${gameId.replace(Regex("[^a-zA-Z0-9._\\-]"), "_")}.json"
        val candidates = listOf("@shared/mods/$fileName", "@internal/mods/$fileName")
        for (p in candidates) {
            val r = readText(p)
            if (r is StorageResult.Ok) {
                return runCatching { GameProfile.fromJson(gameId, org.json.JSONObject(r.data)) }.getOrNull()
            }
        }
        return null
    }

    private fun ensureSeedSamples() {
        val helloJar = File(workspaceDir, "hello.jar")
        if (!helloJar.exists()) {
            runCatching {
                ZipOutputStream(FileOutputStream(helloJar)).use { zos ->
                    zos.putNextEntry(ZipEntry("META-INF/MANIFEST.MF"))
                    val manifest = """
                        Manifest-Version: 1.0
                        MIDlet-Name: HelloMidlet
                        MIDlet-Version: 1.0.0
                        MIDlet-Vendor: NanoShell
                        MIDlet-1: HelloMidlet, , com.nanoshell.HelloMidlet
                        MicroEdition-Configuration: CLDC-1.1
                        MicroEdition-Profile: MIDP-2.0
                    """.trimIndent() + "\n"
                    zos.write(manifest.toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                    zos.putNextEntry(ZipEntry("game_info.txt"))
                    zos.write("NanoShell built-in test MIDlet package for verifying IPC, get_text, read_ram, Dual Control, and macros.\n".toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                }
            }
        }
        val defaultProfileFile = File(internalModsDir, "hello_midlet.json")
        if (!defaultProfileFile.exists()) {
            val sample = GameProfile(
                gameId = "hello_midlet",
                title = "HelloMidlet",
                ramOffsets = linkedMapOf(
                    "hp" to 0,
                    "max_hp" to 4,
                    "mp" to 8,
                    "score" to 12,
                    "player_x" to 16,
                    "player_y" to 20,
                    "level" to 24
                ),
                macros = listOf(
                    GameMacro(label = "Bơm máu", keys = listOf("NUM1")),
                    GameMacro(label = "Tấn công", keys = listOf("FIRE")),
                    GameMacro(label = "Lướt phải", keys = listOf("RIGHT", "RIGHT", "FIRE")),
                    GameMacro(label = "Nhảy", keys = listOf("UP"))
                ),
                notes = "Profile mẫu cho hello.jar để kiểm thử Macro Bar và đọc/ghi RAM Arena."
            )
            defaultProfileFile.writeText(sample.toJson().toString(2), Charsets.UTF_8)
        }
        val samplesDir = File(workspaceDir, "samples").apply { mkdirs() }
        runCatching {
            val bundled = context.assets.list("samples").orEmpty().filter { it.endsWith(".jar", ignoreCase = true) }
            bundled.forEach { name ->
                val outFile = File(samplesDir, name)
                if (!outFile.exists() || outFile.length() == 0L) {
                    context.assets.open("samples/$name").use { input ->
                        FileOutputStream(outFile).use { output -> input.copyTo(output) }
                    }
                }
            }
        }
        val readme = File(workspaceDir, "README.txt")
        if (!readme.exists()) {
            readme.writeText(
                "NanoShell Workspace (@internal/workspace)\n" +
                    "- Chạm vào hello.jar hoặc các mẫu chính thức trong samples/ (textdemo.jar, keysdemo.jar, colordemo.jar, audiodemo.jar, mididemo.jar).\n" +
                    "- Bật vùng @shared (SAF) để kết nối trực tiếp tới Documents/AiWork/ mà không cần quyền bộ nhớ rộng.\n"
            )
        }
    }

    private fun hasPersistedReadWrite(uri: Uri): Boolean {
        return context.contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission && it.isWritePermission
        }
    }

    private fun ensureSafDirectory(tree: Uri, name: String) {
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        ensureSafChildDir(tree, rootId, name)
    }

    private fun ensureSafChildDir(tree: Uri, parentId: String, name: String): String? {
        findSafChildId(tree, parentId, name)?.let { return it }
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(tree, parentId)
        val created = DocumentsContract.createDocument(
            context.contentResolver,
            parentUri,
            DocumentsContract.Document.MIME_TYPE_DIR,
            name
        ) ?: return null
        return DocumentsContract.getDocumentId(created)
    }

    private fun findSafDocumentId(tree: Uri, rel: String): String? {
        var current = DocumentsContract.getTreeDocumentId(tree)
        if (rel.isBlank()) return current
        for (seg in rel.split('/').filter { it.isNotBlank() }) {
            current = findSafChildId(tree, current, seg) ?: return null
        }
        return current
    }

    private fun findSafChildId(tree: Uri, parentId: String, name: String): String? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        context.contentResolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            ),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(1) == name) return c.getString(0)
            }
        }
        return null
    }

    private fun isTextExt(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in setOf("txt", "json", "java", "kt", "c", "h", "js", "html", "css", "md", "xml", "log", "mf")
    }

    private fun guessMime(fileName: String): String {
        return when (fileName.substringAfterLast('.', "").lowercase()) {
            "json" -> "application/json"
            "txt", "log", "md", "java", "c", "h" -> "text/plain"
            "html" -> "text/html"
            "js" -> "application/javascript"
            "jar" -> "application/java-archive"
            "zip" -> "application/zip"
            "png" -> "image/png"
            else -> "application/octet-stream"
        }
    }
}
