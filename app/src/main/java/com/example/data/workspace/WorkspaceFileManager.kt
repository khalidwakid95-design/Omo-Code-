package com.example.data.workspace

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.example.data.local.WorkspaceEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class WorkspaceFileItem(
    val relativePath: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModified: Long,
    val depth: Int
)

data class FileEditResult(
    val relativePath: String,
    val created: Boolean,
    val diff: String,
    val previousContent: String?,
    val newContent: String
)

data class GrepMatch(
    val relativePath: String,
    val lineNumber: Int,
    val lineContent: String
)

class WorkspaceFileManager(private val context: Context) {

    private val workspacesRoot: File
        get() = File(context.filesDir, "workspaces").apply { mkdirs() }

    private val undoStack = mutableListOf<Triple<String, String, String?>>() // workspaceId, relPath, prevContent (null = delete)
    private val lastSafSyncAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val cachedMirrorSnapshots = java.util.concurrent.ConcurrentHashMap<String, MutableMap<String, Long>>()

    fun getDefaultWorkspaceDir(slug: String = "pocket-studio"): File {
        val dir = File(workspacesRoot, slug)
        if (!dir.exists()) {
            dir.mkdirs()
            seedStarterWorkspace(dir)
        }
        return dir
    }

    fun createLocalWorkspaceDir(name: String): File {
        val safeSlug = name.lowercase()
            .replace(Regex("[^a-z0-9_-]+"), "-")
            .trim('-')
            .ifBlank { "project-${UUID.randomUUID().toString().take(4)}" }
        val dir = File(workspacesRoot, safeSlug)
        dir.mkdirs()
        return dir
    }

    private fun seedStarterWorkspace(dir: File) {
        File(dir, "README.md").writeText(
            """
            # Omo Code Workspace

            This directory lives directly on your Android device and is mounted at `/workspace` inside the built-in **Ubuntu 24.04** terminal:
            `${dir.absolutePath}`

            ## Quick Start
            - Switch to **Agent** mode to create, edit, and run Python, Bash, or Android files directly on your phone.
            - Switch to **Plan** mode to design multi-file UI & architecture blueprints before executing.
            - Use **Terminal** for built-in Ubuntu 24.04 (`apt`, `pkg`, `python3`, `curl`, `nano`, `unzip`) — zero external apps required.
            """.trimIndent()
        )
    }

    suspend fun listFiles(workspace: WorkspaceEntity, maxDepth: Int = 5): List<WorkspaceFileItem> =
        withContext(Dispatchers.IO) {
            if (workspace.isSafTree) {
                listSafFiles(Uri.parse(workspace.pathOrUri), maxDepth)
            } else {
                val root = File(workspace.pathOrUri).apply { if (!exists()) mkdirs() }
                val items = mutableListOf<WorkspaceFileItem>()
                fun walk(dir: File, depth: Int) {
                    if (depth > maxDepth) return
                    val children = dir.listFiles()?.sortedWith(
                        compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() }
                    ) ?: return
                    for (child in children) {
                        if (child.name == ".git" || child.name == "node_modules" || child.name == "__pycache__") continue
                        val rel = child.relativeTo(root).path
                        items += WorkspaceFileItem(
                            relativePath = rel,
                            name = child.name,
                            isDirectory = child.isDirectory,
                            sizeBytes = if (child.isFile) child.length() else 0L,
                            lastModified = child.lastModified(),
                            depth = depth
                        )
                        if (child.isDirectory) {
                            walk(child, depth + 1)
                        }
                    }
                }
                walk(root, 0)
                items
            }
        }

    suspend fun readFile(workspace: WorkspaceEntity, relativePath: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanRel = sanitizeRelativePath(relativePath)
                if (workspace.isSafTree) {
                    val uri = findSafDocumentUri(Uri.parse(workspace.pathOrUri), cleanRel)
                        ?: error("File not found in linked folder: $cleanRel")
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        ?: error("Unable to open input stream for $cleanRel")
                } else {
                    val file = resolveSafeLocalFile(workspace.pathOrUri, cleanRel)
                    require(file.exists() && file.isFile) { "File not found: $cleanRel" }
                    if (file.length() > 1_000_000L) {
                        file.bufferedReader().use { reader ->
                            val buf = CharArray(120_000)
                            val read = reader.read(buf)
                            String(buf, 0, read.coerceAtLeast(0)) + "\n\n... [truncated after 120KB]"
                        }
                    } else {
                        file.readText()
                    }
                }
            }
        }

    suspend fun writeFile(
        workspace: WorkspaceEntity,
        relativePath: String,
        content: String
    ): Result<FileEditResult> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanRel = sanitizeRelativePath(relativePath)
            if (workspace.isSafTree) {
                val treeUri = Uri.parse(workspace.pathOrUri)
                val existingUri = findSafDocumentUri(treeUri, cleanRel)
                val previous = existingUri?.let { uri ->
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }
                val targetUri = existingUri ?: createSafFile(treeUri, cleanRel)
                context.contentResolver.openOutputStream(targetUri, "wt")?.bufferedWriter()?.use {
                    it.write(content)
                } ?: error("Failed to write SAF file: $cleanRel")
                runCatching {
                    val mirrorFile = resolveSafeLocalFile(getSafMirrorDir(workspace.id).absolutePath, cleanRel)
                    mirrorFile.parentFile?.mkdirs()
                    mirrorFile.writeText(content)
                    cachedMirrorSnapshots[workspace.id]?.put(cleanRel, mirrorFile.lastModified())
                }
                undoStack.add(Triple(workspace.id, cleanRel, previous))
                FileEditResult(
                    relativePath = cleanRel,
                    created = previous == null,
                    diff = computeUnifiedDiff(cleanRel, previous ?: "", content),
                    previousContent = previous,
                    newContent = content
                )
            } else {
                val file = resolveSafeLocalFile(workspace.pathOrUri, cleanRel)
                val existed = file.exists()
                val previous = if (existed && file.isFile) file.readText() else null
                file.parentFile?.mkdirs()
                file.writeText(content)
                undoStack.add(Triple(workspace.id, cleanRel, previous))
                FileEditResult(
                    relativePath = cleanRel,
                    created = !existed,
                    diff = computeUnifiedDiff(cleanRel, previous ?: "", content),
                    previousContent = previous,
                    newContent = content
                )
            }
        }
    }

    suspend fun writeBinaryFile(
        workspace: WorkspaceEntity,
        relativePath: String,
        bytes: ByteArray
    ): Result<FileEditResult> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanRel = sanitizeRelativePath(relativePath)
            if (workspace.isSafTree) {
                val treeUri = Uri.parse(workspace.pathOrUri)
                val existingUri = findSafDocumentUri(treeUri, cleanRel)
                val targetUri = existingUri ?: createSafFile(treeUri, cleanRel)
                context.contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                    out.write(bytes)
                } ?: error("Failed to write SAF binary file: $cleanRel")
                FileEditResult(
                    relativePath = cleanRel,
                    created = existingUri == null,
                    diff = "Binary asset (${bytes.size} bytes)",
                    previousContent = null,
                    newContent = "[${bytes.size} bytes]"
                )
            } else {
                val file = resolveSafeLocalFile(workspace.pathOrUri, cleanRel)
                val existed = file.exists()
                file.parentFile?.mkdirs()
                file.writeBytes(bytes)
                FileEditResult(
                    relativePath = cleanRel,
                    created = !existed,
                    diff = "Binary asset (${bytes.size} bytes)",
                    previousContent = null,
                    newContent = "[${bytes.size} bytes]"
                )
            }
        }
    }

    suspend fun editFile(
        workspace: WorkspaceEntity,
        relativePath: String,
        oldText: String,
        newText: String
    ): Result<FileEditResult> = withContext(Dispatchers.IO) {
        runCatching {
            val current = readFile(workspace, relativePath).getOrThrow()
            if (!current.contains(oldText)) {
                error("Target snippet not found in $relativePath. Read the file first and match exact text.")
            }
            val updated = current.replaceFirst(oldText, newText)
            writeFile(workspace, relativePath, updated).getOrThrow().copy(created = false)
        }
    }

    suspend fun deleteFile(workspace: WorkspaceEntity, relativePath: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanRel = sanitizeRelativePath(relativePath)
                if (workspace.isSafTree) {
                    val uri = findSafDocumentUri(Uri.parse(workspace.pathOrUri), cleanRel)
                        ?: error("Not found: $cleanRel")
                    DocumentsContract.deleteDocument(context.contentResolver, uri)
                    runCatching {
                        val mirrorFile = resolveSafeLocalFile(getSafMirrorDir(workspace.id).absolutePath, cleanRel)
                        mirrorFile.deleteRecursively()
                        cachedMirrorSnapshots[workspace.id]?.remove(cleanRel)
                    }
                } else {
                    val file = resolveSafeLocalFile(workspace.pathOrUri, cleanRel)
                    if (!file.exists()) error("Not found: $cleanRel")
                    if (file.isFile) {
                        undoStack.add(Triple(workspace.id, cleanRel, file.readText()))
                    }
                    if (!file.deleteRecursively()) error("Failed to delete $cleanRel")
                }
                Unit
            }
        }

    suspend fun createDirectory(workspace: WorkspaceEntity, relativePath: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanRel = sanitizeRelativePath(relativePath)
                if (workspace.isSafTree) {
                    ensureSafDirectories(Uri.parse(workspace.pathOrUri), cleanRel.split('/').filter { it.isNotBlank() })
                    runCatching { resolveSafeLocalFile(getSafMirrorDir(workspace.id).absolutePath, cleanRel).mkdirs() }
                } else {
                    val dir = resolveSafeLocalFile(workspace.pathOrUri, cleanRel)
                    if (!dir.exists() && !dir.mkdirs()) error("Could not create folder $cleanRel")
                }
                Unit
            }
        }

    suspend fun undoLastEdit(workspace: WorkspaceEntity, relativePath: String? = null): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val idx = if (relativePath == null) {
                    undoStack.indexOfLast { it.first == workspace.id }
                } else {
                    undoStack.indexOfLast { it.first == workspace.id && it.second == relativePath }
                }
                if (idx < 0) error("No edit history to undo for this file.")
                val (_, path, prev) = undoStack.removeAt(idx)
                if (prev == null) {
                    deleteFile(workspace, path).getOrThrow()
                    "Reverted creation (deleted $path)"
                } else {
                    writeFile(workspace, path, prev).getOrThrow()
                    "Restored previous version of $path"
                }
            }
        }

    suspend fun grepSearch(
        workspace: WorkspaceEntity,
        pattern: String,
        subPath: String = ""
    ): List<GrepMatch> = withContext(Dispatchers.IO) {
        val files = listFiles(workspace).filter { !it.isDirectory }
        val regex = runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull()
        val matches = mutableListOf<GrepMatch>()
        for (item in files) {
            if (subPath.isNotBlank() && !item.relativePath.startsWith(subPath)) continue
            if (item.sizeBytes > 400_000L) continue
            val content = readFile(workspace, item.relativePath).getOrNull() ?: continue
            content.lines().forEachIndexed { idx, line ->
                val hit = regex?.containsMatchIn(line) ?: line.contains(pattern, ignoreCase = true)
                if (hit) {
                    matches += GrepMatch(item.relativePath, idx + 1, line.trim().take(180))
                    if (matches.size >= 80) return@withContext matches
                }
            }
        }
        matches
    }

    private fun resolveSafeLocalFile(rootPath: String, relativePath: String): File {
        val root = File(rootPath).canonicalFile
        val target = File(root, relativePath).canonicalFile
        require(target.path == root.path || target.path.startsWith(root.path + File.separator)) {
            "Path escapes workspace boundary: $relativePath"
        }
        return target
    }

    private fun sanitizeRelativePath(path: String): String {
        return path.trim()
            .removePrefix("./")
            .removePrefix("/")
            .replace("\\", "/")
    }

    fun getSafMirrorDir(workspaceId: String): File {
        val raw = File(context.filesDir, "saf_mirrors/$workspaceId").apply { mkdirs() }
        return runCatching { raw.canonicalFile }.getOrDefault(raw)
    }

    suspend fun mirrorSafToLocal(workspace: WorkspaceEntity, force: Boolean = false): Map<String, Long> =
        withContext(Dispatchers.IO) {
            val mirrorDir = getSafMirrorDir(workspace.id)
            if (!workspace.isSafTree) return@withContext emptyMap()
            val now = System.currentTimeMillis()
            val lastSync = lastSafSyncAt[workspace.id] ?: 0L
            val existingSnap = cachedMirrorSnapshots[workspace.id]
            if (!force && existingSnap != null && (now - lastSync) < 12_000L) {
                return@withContext existingSnap.toMap()
            }
            val treeUri = Uri.parse(workspace.pathOrUri)
            val snapshot = mutableMapOf<String, Long>()
            val items = listSafFiles(treeUri, maxDepth = 4)
            for (item in items) {
                val clean = sanitizeRelativePath(item.relativePath)
                if (item.isDirectory) {
                    File(mirrorDir, clean).mkdirs()
                } else {
                    if (item.sizeBytes <= 2_000_000L) {
                        val dest = resolveSafeLocalFile(mirrorDir.absolutePath, clean)
                        val needsCopy = !dest.exists() ||
                            dest.length() != item.sizeBytes ||
                            item.lastModified > dest.lastModified()
                        if (needsCopy) {
                            dest.parentFile?.mkdirs()
                            findSafDocumentUri(treeUri, clean)?.let { docUri ->
                                runCatching {
                                    context.contentResolver.openInputStream(docUri)?.use { inp ->
                                        dest.outputStream().use { out -> inp.copyTo(out) }
                                    }
                                    if (item.lastModified > 0L) dest.setLastModified(item.lastModified)
                                }
                            }
                        }
                        if (dest.exists()) {
                            snapshot[clean] = dest.lastModified()
                        }
                    }
                }
            }
            cachedMirrorSnapshots[workspace.id] = snapshot.toMutableMap()
            lastSafSyncAt[workspace.id] = System.currentTimeMillis()
            snapshot
        }

    suspend fun syncLocalMirrorBackToSaf(
        workspace: WorkspaceEntity,
        preSnapshot: Map<String, Long>
    ) = withContext(Dispatchers.IO) {
        if (!workspace.isSafTree) return@withContext
        val mirrorDir = getSafMirrorDir(workspace.id)
        if (!mirrorDir.exists()) return@withContext

        val updatedSnap = cachedMirrorSnapshots.getOrPut(workspace.id) { mutableMapOf() }
        mirrorDir.walkTopDown()
            .onEnter { dir -> dir.name !in setOf(".git", "node_modules", "__pycache__") }
            .filter { it.isFile && it.length() <= 5_000_000L }
            .forEach { child ->
                val rel = child.relativeTo(mirrorDir).path.replace("\\", "/")
                val prevMod = preSnapshot[rel]
                val mod = child.lastModified()
                if (prevMod == null || mod > prevMod) {
                    runCatching {
                        writeBinaryFile(workspace, rel, child.readBytes())
                        updatedSnap[rel] = mod
                    }
                }
            }
    }

    // --- SAF (Storage Access Framework) helpers ---

    private fun listSafFiles(treeUri: Uri, maxDepth: Int): List<WorkspaceFileItem> {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val result = mutableListOf<WorkspaceFileItem>()

        fun walk(parentDocId: String, prefix: String, depth: Int) {
            if (depth > maxDepth) return
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            )
            val entries = mutableListOf<Pair<String, WorkspaceFileItem>>()
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                while (cursor.moveToNext()) {
                    val docId = cursor.getString(idIdx)
                    val name = cursor.getString(nameIdx) ?: continue
                    if (name == ".git" || name == "node_modules") continue
                    val mime = cursor.getString(mimeIdx) ?: ""
                    val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                    val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                    val mod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
                    val rel = if (prefix.isEmpty()) name else "$prefix/$name"
                    entries += docId to WorkspaceFileItem(rel, name, isDir, size, mod, depth)
                }
            }
            entries.sortedWith(
                compareByDescending<Pair<String, WorkspaceFileItem>> { it.second.isDirectory }
                    .thenBy { it.second.name.lowercase() }
            ).forEach { (docId, item) ->
                result += item
                if (item.isDirectory) {
                    walk(docId, item.relativePath, depth + 1)
                }
            }
        }
        walk(rootDocId, "", 0)
        return result
    }

    private fun findSafDocumentUri(treeUri: Uri, relativePath: String): Uri? {
        val parts = relativePath.split('/').filter { it.isNotBlank() }
        if (parts.isEmpty()) return null
        var currentDocId = DocumentsContract.getTreeDocumentId(treeUri)
        for (i in parts.indices) {
            val targetName = parts[i]
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, currentDocId)
            var foundId: String? = null
            context.contentResolver.query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME
                ),
                null,
                null,
                null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    if (cursor.getString(nameIdx) == targetName) {
                        foundId = cursor.getString(idIdx)
                        break
                    }
                }
            }
            currentDocId = foundId ?: return null
        }
        return DocumentsContract.buildDocumentUriUsingTree(treeUri, currentDocId)
    }

    private fun ensureSafDirectories(treeUri: Uri, dirs: List<String>): Uri {
        var currentDocId = DocumentsContract.getTreeDocumentId(treeUri)
        var currentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, currentDocId)
        for (dirName in dirs) {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, currentDocId)
            var foundId: String? = null
            context.contentResolver.query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
                ),
                null,
                null,
                null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    if (cursor.getString(nameIdx) == dirName) {
                        foundId = cursor.getString(idIdx)
                        break
                    }
                }
            }
            if (foundId != null) {
                currentDocId = foundId!!
                currentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, currentDocId)
            } else {
                val created = DocumentsContract.createDocument(
                    context.contentResolver,
                    currentUri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    dirName
                ) ?: error("Failed to create SAF directory $dirName")
                currentUri = created
                currentDocId = DocumentsContract.getDocumentId(created)
            }
        }
        return currentUri
    }

    private fun createSafFile(treeUri: Uri, relativePath: String): Uri {
        val parts = relativePath.split('/').filter { it.isNotBlank() }
        val fileName = parts.lastOrNull() ?: error("Empty file path")
        val parentDirs = parts.dropLast(1)
        val parentUri = ensureSafDirectories(treeUri, parentDirs)
        val mimeType = when {
            fileName.endsWith(".ttf") -> "font/ttf"
            fileName.endsWith(".otf") -> "font/otf"
            fileName.endsWith(".json") -> "application/json"
            fileName.endsWith(".md") -> "text/markdown"
            fileName.endsWith(".csv") -> "text/csv"
            else -> "text/plain"
        }
        return DocumentsContract.createDocument(context.contentResolver, parentUri, mimeType, fileName)
            ?: error("Failed to create SAF file $relativePath")
    }

    companion object {
        fun computeUnifiedDiff(path: String, oldContent: String, newContent: String): String {
            if (oldContent == newContent) return "No changes in $path"
            val oldLines = if (oldContent.isEmpty()) emptyList() else oldContent.lines()
            val newLines = if (newContent.isEmpty()) emptyList() else newContent.lines()
            val sb = StringBuilder()
            sb.appendLine("--- a/$path")
            sb.appendLine("+++ b/$path")

            // Simple LCS-friendly hunk diff for clean mobile display
            val maxPreview = 120
            var i = 0
            var j = 0
            var count = 0
            while ((i < oldLines.size || j < newLines.size) && count < maxPreview) {
                val o = oldLines.getOrNull(i)
                val n = newLines.getOrNull(j)
                when {
                    o == n -> {
                        // Show brief context around changes
                        val nearChange = (1..2).any { offset ->
                            oldLines.getOrNull(i + offset) != newLines.getOrNull(j + offset) ||
                                (i - offset >= 0 && oldLines.getOrNull(i - offset) != newLines.getOrNull(j - offset))
                        }
                        if (nearChange && o != null) {
                            sb.appendLine(" $o")
                            count++
                        }
                        i++
                        j++
                    }
                    o != null && (j >= newLines.size || !newLines.drop(j).take(6).contains(o)) -> {
                        sb.appendLine("-$o")
                        count++
                        i++
                    }
                    n != null -> {
                        sb.appendLine("+$n")
                        count++
                        j++
                    }
                }
            }
            if (i < oldLines.size || j < newLines.size) {
                sb.appendLine("... [diff truncated]")
            }
            return sb.toString().trimEnd()
        }
    }
}
