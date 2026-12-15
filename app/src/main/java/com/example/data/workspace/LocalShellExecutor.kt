package com.example.data.workspace

import android.content.Context
import android.os.Build
import com.example.data.local.ShellTarget
import com.example.data.local.WorkspaceEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedWriter
import java.io.File
import java.io.OutputStreamWriter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class ShellExecutionResult(
    val stdout: String,
    val stderr: String,
    val exitCode: Int,
    val durationMs: Long,
    val workingDir: String,
    val shellTarget: ShellTarget = ShellTarget.UBUNTU_PROOT
) {
    val combinedOutput: String
        get() = buildString {
            if (stdout.isNotBlank()) append(stdout.trimEnd())
            if (stderr.isNotBlank()) {
                if (isNotEmpty()) append("\n")
                append(stderr.trimEnd())
            }
            if (isEmpty()) append("(no output)")
        }
}

class LocalShellExecutor(
    private val context: Context,
    private val client: OkHttpClient,
    private val fileManager: WorkspaceFileManager? = null,
    private val ubuntuManager: UbuntuManager = UbuntuManager(context)
) {
    private val ubuntuCwdMap = ConcurrentHashMap<String, String>()
    private val envMap = ConcurrentHashMap<String, MutableMap<String, String>>()

    @Volatile
    private var activeProcess: Process? = null

    @Volatile
    private var activeStdinWriter: BufferedWriter? = null

    fun getCurrentWorkingDir(workspace: WorkspaceEntity): String {
        return ubuntuCwdMap[workspace.id] ?: "/workspace"
    }

    private fun resolveHostBindDir(workspace: WorkspaceEntity): File {
        val raw = if (!workspace.isSafTree) {
            File(workspace.pathOrUri).apply { if (!exists()) mkdirs() }
        } else {
            // Always bind app-private POSIX saf_mirrors directory for SAF workspaces so PRoot
            // avoids Android FUSE /storage/emulated/0 permission & statx/ENOTDIR issues.
            fileManager?.getSafMirrorDir(workspace.id)
                ?: File(context.filesDir, "saf_mirrors/${workspace.id}").apply { mkdirs() }
        }
        return runCatching { raw.canonicalFile }.getOrDefault(raw)
    }

    private fun isSafMirrored(workspace: WorkspaceEntity): Boolean = workspace.isSafTree

    private fun getWorkspaceEnv(workspaceId: String): MutableMap<String, String> {
        return envMap.getOrPut(workspaceId) { ConcurrentHashMap() }
    }

    fun cancelActiveCommand(): Boolean {
        val proc = activeProcess ?: return false
        runCatching { activeStdinWriter?.close() }
        activeStdinWriter = null
        proc.destroyForcibly()
        activeProcess = null
        return true
    }

    fun sendStdinLine(line: String): Boolean {
        val writer = activeStdinWriter ?: return false
        return runCatching {
            writer.write(line)
            writer.newLine()
            writer.flush()
            true
        }.getOrDefault(false)
    }

    suspend fun resetUbuntuEnvironment(): Result<Unit> {
        ubuntuCwdMap.clear()
        return ubuntuManager.resetRootfs()
    }

    fun initialUbuntuSetupState(): UbuntuSetupState {
        if (!ubuntuManager.isProotAvailable()) {
            return UbuntuSetupState(
                isSettingUp = false,
                phase = UbuntuSetupPhase.IDLE,
                statusMessage = "ARM64/ARMv7 device required for built-in Ubuntu PRoot."
            )
        }
        if (ubuntuManager.isFullyReady()) {
            return UbuntuSetupState(
                isSettingUp = false,
                phase = UbuntuSetupPhase.READY,
                progressFraction = 1f,
                statusMessage = "Ubuntu 24.04 LTS ready."
            )
        }
        val partial = ubuntuManager.getPartialDownloadInfo()
        return if (partial != null) {
            val frac = if (partial.second > 0L) (partial.first.toFloat() / partial.second.toFloat()).coerceIn(0f, 1f) else null
            UbuntuSetupState(
                isSettingUp = false,
                phase = UbuntuSetupPhase.PAUSED_OR_FAILED,
                downloadedBytes = partial.first,
                totalBytes = partial.second,
                progressFraction = frac,
                statusMessage = "Paused at ${UbuntuManager.formatMb(partial.first)}${if (partial.second > 0L) " / ${UbuntuManager.formatMb(partial.second)}" else ""} — ready to resume",
                hasPartialDownload = true
            )
        } else {
            UbuntuSetupState()
        }
    }

    suspend fun bootstrapUbuntu(
        onStateChange: (UbuntuSetupState) -> Unit,
        onOutputLine: (String) -> Unit
    ): Result<File> {
        return ubuntuManager.ensureExtracted(
            onStateChange = onStateChange,
            onProgress = { msg -> onOutputLine("[setup] $msg") }
        )
    }

    fun cancelUbuntuSetup() {
        ubuntuManager.cancelOngoingSetup()
    }

    suspend fun execute(
        workspace: WorkspaceEntity,
        command: String,
        onOutputLine: ((String) -> Unit)? = null
    ): ShellExecutionResult = withContext(Dispatchers.IO) {
        executeUbuntuProot(workspace, command, onOutputLine)
    }

    private suspend fun executeUbuntuProot(
        workspace: WorkspaceEntity,
        rawCommand: String,
        onOutputLine: ((String) -> Unit)?
    ): ShellExecutionResult {
        val start = System.currentTimeMillis()
        val trimmed = rawCommand.trim()
        val guestCwd = ubuntuCwdMap[workspace.id] ?: "/workspace"

        val parts = tokenizeCommand(trimmed)
        val cmd = parts.firstOrNull()?.lowercase().orEmpty()
        val hasShellOperators = trimmed.contains("|") || trimmed.contains("&&") ||
            trimmed.contains(";") || trimmed.contains(">") || trimmed.contains("<")

        when {
            cmd == "help" || cmd == "?" -> {
                val out = """
                    Ubuntu 24.04 LTS — Built-in Omo Code Terminal
                    
                    Pre-installed inside Omo Code (zero external setup):
                      apt / pkg          Ubuntu apt-get & pkg install/update/search
                      python3 / python   Python 3.12 interpreter & standard library
                      curl / http        HTTP/HTTPS client with CA certificates
                      nano / unzip       Terminal editor & archive extractor
                      bash / sh          GNU Bash + Ubuntu coreutils
                      tree / sysinfo     Workspace tree & Ubuntu environment info
                      export K=V         Persist session environment variable
                      omo <prompt>       Run Omo Code AI Agent directly from terminal
                    
                    Workspace Mount:
                      Your active project is mounted at /workspace
                """.trimIndent()
                onOutputLine?.invoke(out)
                return ShellExecutionResult(out, "", 0, System.currentTimeMillis() - start, guestCwd)
            }
            cmd == "tree" && !hasShellOperators -> {
                val files = fileManager?.listFiles(workspace).orEmpty()
                val out = if (files.isEmpty()) {
                    "(empty workspace)"
                } else {
                    files.joinToString("\n") { item ->
                        val indent = "  ".repeat(item.depth)
                        val icon = if (item.isDirectory) "📁" else "📄"
                        val size = if (item.isDirectory) "" else " (${item.sizeBytes}B)"
                        "$indent$icon ${item.name}$size"
                    }
                }
                onOutputLine?.invoke(out)
                return ShellExecutionResult(out, "", 0, System.currentTimeMillis() - start, guestCwd)
            }
            cmd == "http" && !hasShellOperators -> {
                return executeBuiltInHttp(parts, guestCwd, start, onOutputLine)
            }
            cmd == "export" && !hasShellOperators -> {
                val env = getWorkspaceEnv(workspace.id)
                val out = if (parts.size == 1) {
                    env.entries.joinToString("\n") { "${it.key}=${it.value}" }.ifBlank { "(no custom exports)" }
                } else {
                    parts.drop(1).forEach { assign ->
                        val eqIdx = assign.indexOf('=')
                        if (eqIdx > 0) {
                            val k = assign.substring(0, eqIdx).trim()
                            val v = assign.substring(eqIdx + 1).trim().trim('"', '\'')
                            if (k.isNotEmpty()) env[k] = v
                        }
                    }
                    "Updated ${parts.drop(1).joinToString(", ")}"
                }
                onOutputLine?.invoke(out)
                return ShellExecutionResult(out, "", 0, System.currentTimeMillis() - start, guestCwd)
            }
            cmd == "unset" && !hasShellOperators && parts.size >= 2 -> {
                val env = getWorkspaceEnv(workspace.id)
                parts.drop(1).forEach { env.remove(it) }
                val out = "Unset ${parts.drop(1).joinToString(", ")}"
                onOutputLine?.invoke(out)
                return ShellExecutionResult(out, "", 0, System.currentTimeMillis() - start, guestCwd)
            }
        }

        if (!ubuntuManager.isProotAvailable()) {
            val errMsg = "Built-in Ubuntu 24.04 PRoot requires an ARM64 or ARMv7 device (detected ABIs: ${Build.SUPPORTED_ABIS.joinToString()})."
            onOutputLine?.invoke("[err] $errMsg")
            return ShellExecutionResult("", errMsg, 126, System.currentTimeMillis() - start, guestCwd)
        }

        val rootfsResult = ubuntuManager.ensureExtracted { progressMsg ->
            onOutputLine?.invoke("[setup] $progressMsg")
        }
        if (rootfsResult.isFailure) {
            val errMsg = rootfsResult.exceptionOrNull()?.message ?: "Rootfs extraction failed"
            onOutputLine?.invoke("[err] Ubuntu setup failed: $errMsg")
            return ShellExecutionResult("", "Ubuntu setup failed: $errMsg", 1, System.currentTimeMillis() - start, guestCwd)
        }

        // Sync SAF phone folder into local mirror before Ubuntu executes so /workspace matches SAF
        val mirrorSnapshot = if (isSafMirrored(workspace) && fileManager != null) {
            fileManager.mirrorSafToLocal(workspace)
        } else emptyMap()

        val bindDir = resolveHostBindDir(workspace)
        val effectiveGuestCwd = if (guestCwd.startsWith("/workspace/")) {
            val sub = guestCwd.removePrefix("/workspace/").trim('/')
            if (sub.isNotEmpty() && !File(bindDir, sub).isDirectory) "/workspace" else guestCwd
        } else guestCwd

        if (cmd == "sysinfo" || cmd == "neofetch") {
            val archLabel = if (ubuntuManager.isArm64Device()) "aarch64 (arm64-v8a)" else "armv7l (armeabi-v7a)"
            val sysOut = """
                Ubuntu 24.04 LTS (Built-in PRoot)
                ────────────────────────────────
                Arch        $archLabel
                Tools       apt, pkg, python3 (3.12), curl, nano, unzip
                PRoot       ${ubuntuManager.prootBinary().absolutePath}
                Rootfs      ${ubuntuManager.rootfsDir.absolutePath}
                Workspace   ${workspace.name} -> /workspace
                Host Bind   ${bindDir.absolutePath}
                CWD         $effectiveGuestCwd
            """.trimIndent()
            onOutputLine?.invoke(sysOut)
            return ShellExecutionResult(sysOut, "", 0, System.currentTimeMillis() - start, effectiveGuestCwd)
        }

        val marker = "__OMOCODE_PWD__"
        val wrapped = "$trimmed\n__ec=$?\necho \"$marker$(pwd)\"\nexit \$__ec"

        return try {
            val pb = ubuntuManager.buildProotProcessBuilder(
                wrappedBashCommand = wrapped,
                workspaceBindDir = bindDir,
                guestCwd = effectiveGuestCwd,
                sessionEnv = getWorkspaceEnv(workspace.id)
            )
            val process = pb.start()
            activeProcess = process
            activeStdinWriter = BufferedWriter(OutputStreamWriter(process.outputStream))

            val stdoutBuilder = StringBuilder()
            val stderrBuilder = StringBuilder()

            val outThread = Thread {
                process.inputStream.bufferedReader().forEachLine { line ->
                    if (line.startsWith(marker)) {
                        val newPwd = line.removePrefix(marker).trim()
                        if (newPwd.isNotBlank()) ubuntuCwdMap[workspace.id] = newPwd
                    } else {
                        stdoutBuilder.appendLine(line)
                        onOutputLine?.invoke(line)
                    }
                }
            }
            val errThread = Thread {
                process.errorStream.bufferedReader().forEachLine { line ->
                    stderrBuilder.appendLine(line)
                    onOutputLine?.invoke("[err] $line")
                }
            }
            outThread.start()
            errThread.start()

            // Allow up to 180s for apt/pkg installs inside Ubuntu
            val finished = process.waitFor(180, TimeUnit.SECONDS)
            activeProcess = null
            runCatching { activeStdinWriter?.close() }
            activeStdinWriter = null

            if (!finished) {
                process.destroyForcibly()
                outThread.join(500)
                errThread.join(500)
                if (isSafMirrored(workspace) && fileManager != null) {
                    fileManager.syncLocalMirrorBackToSaf(workspace, mirrorSnapshot)
                }
                return ShellExecutionResult(
                    stdout = stdoutBuilder.toString().trimEnd(),
                    stderr = "Ubuntu command timed out after 180s (or was stopped).",
                    exitCode = 124,
                    durationMs = System.currentTimeMillis() - start,
                    workingDir = ubuntuCwdMap[workspace.id] ?: guestCwd
                )
            }
            outThread.join(1000)
            errThread.join(1000)

            if (isSafMirrored(workspace) && fileManager != null) {
                fileManager.syncLocalMirrorBackToSaf(workspace, mirrorSnapshot)
            }

            ShellExecutionResult(
                stdout = stdoutBuilder.toString().trimEnd(),
                stderr = stderrBuilder.toString().trimEnd(),
                exitCode = process.exitValue(),
                durationMs = System.currentTimeMillis() - start,
                workingDir = ubuntuCwdMap[workspace.id] ?: guestCwd
            )
        } catch (e: Exception) {
            activeProcess = null
            activeStdinWriter = null
            ShellExecutionResult(
                stdout = "",
                stderr = "Ubuntu error: ${e.message}",
                exitCode = 1,
                durationMs = System.currentTimeMillis() - start,
                workingDir = guestCwd
            )
        }
    }

    private fun executeBuiltInHttp(
        parts: List<String>,
        currentCwd: String,
        start: Long,
        onOutputLine: ((String) -> Unit)?
    ): ShellExecutionResult {
        if (parts.size == 1 || parts.contains("--help") || parts.contains("-h")) {
            val help = "Usage: http [GET|POST|PUT|DELETE] <url> [-H \"Header: Value\"] [-d BODY]"
            onOutputLine?.invoke(help)
            return ShellExecutionResult(help, "", 0, System.currentTimeMillis() - start, currentCwd)
        }

        var method = if (parts[0].equals("http", true) && parts.size >= 3 &&
            parts[1].uppercase() in setOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD")
        ) parts[1].uppercase() else "GET"

        var headOnly = false
        var bodyData: String? = null
        val headers = mutableListOf<Pair<String, String>>()
        var targetUrl = ""

        var i = 1
        while (i < parts.size) {
            when (val token = parts[i]) {
                "-I", "--head" -> {
                    headOnly = true
                    method = "HEAD"
                }
                "-X", "--request" -> {
                    i++
                    if (i < parts.size) method = parts[i].uppercase()
                }
                "-H", "--header" -> {
                    i++
                    if (i < parts.size) {
                        val rawH = parts[i]
                        val colon = rawH.indexOf(':')
                        if (colon > 0) {
                            headers += rawH.substring(0, colon).trim() to rawH.substring(colon + 1).trim()
                        }
                    }
                }
                "-d", "--data", "--data-raw" -> {
                    i++
                    if (i < parts.size) {
                        bodyData = parts[i]
                        if (method == "GET") method = "POST"
                    }
                }
                else -> {
                    if (!token.startsWith("-") && (token.startsWith("http://") || token.startsWith("https://") || !token.uppercase().let {
                            it in setOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD") && i == 1 && parts[0].equals("http", true)
                        })
                    ) {
                        targetUrl = if (token.startsWith("http://") || token.startsWith("https://")) token else "https://$token"
                    }
                }
            }
            i++
        }

        if (targetUrl.isBlank()) {
            val err = "http: missing URL. Example: http https://api.github.com"
            onOutputLine?.invoke(err)
            return ShellExecutionResult("", err, 2, System.currentTimeMillis() - start, currentCwd)
        }

        return try {
            val builder = Request.Builder().url(targetUrl)
            headers.forEach { (k, v) -> builder.addHeader(k, v) }
            val reqBody = bodyData?.toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
            when (method) {
                "HEAD" -> builder.head()
                "POST" -> builder.post(reqBody ?: "".toRequestBody(null))
                "PUT" -> builder.put(reqBody ?: "".toRequestBody(null))
                "PATCH" -> builder.patch(reqBody ?: "".toRequestBody(null))
                "DELETE" -> if (reqBody != null) builder.delete(reqBody) else builder.delete()
                else -> builder.get()
            }
            onOutputLine?.invoke("HTTP $method $targetUrl ...")
            client.newCall(builder.build()).execute().use { resp ->
                val out = buildString {
                    appendLine("HTTP/${resp.protocol} ${resp.code} ${resp.message}")
                    if (headOnly) {
                        resp.headers.forEach { (name, value) -> appendLine("$name: $value") }
                    } else {
                        val bodyStr = resp.body?.string().orEmpty()
                        append(bodyStr.take(24_000))
                        if (bodyStr.length > 24_000) append("\n... [truncated]")
                    }
                }.trimEnd()
                onOutputLine?.invoke(out)
                ShellExecutionResult(
                    stdout = out,
                    stderr = "",
                    exitCode = if (resp.isSuccessful) 0 else 1,
                    durationMs = System.currentTimeMillis() - start,
                    workingDir = currentCwd
                )
            }
        } catch (e: Exception) {
            val err = "HTTP request failed: ${e.message}"
            onOutputLine?.invoke(err)
            ShellExecutionResult("", err, 7, System.currentTimeMillis() - start, currentCwd)
        }
    }

    private fun tokenizeCommand(input: String): List<String> {
        val result = mutableListOf<String>()
        val cur = StringBuilder()
        var inSingle = false
        var inDouble = false
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            when {
                ch == '\'' && !inDouble -> inSingle = !inSingle
                ch == '"' && !inSingle -> inDouble = !inDouble
                ch.isWhitespace() && !inSingle && !inDouble -> {
                    if (cur.isNotEmpty()) {
                        result += cur.toString()
                        cur.clear()
                    }
                }
                else -> cur.append(ch)
            }
            i++
        }
        if (cur.isNotEmpty()) result += cur.toString()
        return result
    }
}
