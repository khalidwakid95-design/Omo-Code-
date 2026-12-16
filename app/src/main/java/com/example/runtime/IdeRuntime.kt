package com.example.runtime

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.data.local.AppDatabase
import com.example.data.local.PreferencesManager
import com.example.data.local.WorkspaceEntity
import com.example.data.workspace.UbuntuManager
import com.example.data.workspace.UbuntuSetupPhase
import com.example.data.workspace.UbuntuSetupState
import com.example.data.workspace.WorkspaceFileManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

data class IdeRuntimeState(
    val rootfsInstalled: Boolean = false,
    val setupActive: Boolean = false,
    val setupMessage: String = "",
    val downloadFraction: Float? = null,
    val starting: Boolean = false,
    val openCodeRunning: Boolean = false,
    val codeServerRunning: Boolean = false,
    val lastError: String? = null,
    val logs: List<String> = emptyList(),
    val workspaceId: String? = null,
    val workspaceHostPath: String? = null
)

/**
 * Runs OpenCode (v2 HTTP API) and code-server inside the app's built-in
 * Ubuntu 24.04 PRoot environment (see UbuntuManager).
 *
 * Both servers bind to 127.0.0.1 and serve the active Omo Code workspace
 * mounted at /workspace inside the guest.
 */
object IdeRuntime {
    const val OPENCODE_PORT = 4096
    const val CODE_SERVER_PORT = 8080
    const val WORKSPACE_GUEST = "/workspace"

    private const val PREFS_NAME = "omo_ide_runtime"
    private const val TAG = "IdeRuntime"

    private const val DEFAULT_OPENCODE_CONFIG = """{
  "${'$'}schema": "https://opencode.ai/config.json",
  "providers": {
    "kilo": {
      "name": "Kilo Gateway (Free)",
      "env": ["KILO_API_KEY"],
      "package": "@opencode/ai/providers/openai-compatible",
      "settings": {
        "baseURL": "https://ai-gateway.kilo.ai/api/v1"
      },
      "models": {
        "kilo-auto/free": { "name": "Kilo Auto (free)" },
        "kilo-auto/balanced": { "name": "Kilo Auto Balanced" },
        "kilo-auto/efficient": { "name": "Kilo Auto Efficient" },
        "kilo-auto/small": { "name": "Kilo Auto Small" }
      }
    }
  }
}"""

    private const val KILO_PROVIDER_JSON = """{
  "name": "Kilo Gateway (Free)",
  "env": ["KILO_API_KEY"],
  "package": "@opencode/ai/providers/openai-compatible",
  "settings": {
    "baseURL": "https://ai-gateway.kilo.ai/api/v1"
  },
  "models": {
    "kilo-auto/free": { "name": "Kilo Auto (free)" },
    "kilo-auto/balanced": { "name": "Kilo Auto Balanced" },
    "kilo-auto/efficient": { "name": "Kilo Auto Efficient" },
    "kilo-auto/small": { "name": "Kilo Auto Small" }
  }
}"""

    private const val LITE_CODE_SERVER_SETTINGS = """{
  "workbench.startupEditor": "none",
  "workbench.tips.enabled": false,
  "workbench.welcomePage.walkthroughs.openOnInstall": false,
  "extensions.autoUpdate": false,
  "extensions.autoCheckUpdates": false,
  "telemetry.telemetryLevel": "off",
  "update.mode": "none",
  "editor.minimap.enabled": false,
  "editor.renderWhitespace": "none",
  "workbench.layoutControl.enabled": false,
  "window.commandCenter": false,
  "files.watcherExclude": {
    "**/.git/objects/**": true,
    "**/node_modules/**": true,
    "**/.gradle/**": true
  },
  "search.followSymlinks": false
}"""

    private lateinit var appContext: Context
    private lateinit var ubuntuManager: UbuntuManager

    private val startMutex = Mutex()
    private val logLock = Any()
    private val logBuffer = ArrayDeque<String>()

    @Volatile
    private var stopRequested = false

    @Volatile
    private var opencodeProcess: Process? = null

    @Volatile
    private var codeServerProcess: Process? = null

    private val _state = MutableStateFlow(IdeRuntimeState())
    val state: StateFlow<IdeRuntimeState> = _state.asStateFlow()

    private val prefs
        get() = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val logsDir: File
        get() = File(appContext.filesDir, "ide_logs").apply { mkdirs() }

    fun init(context: Context) {
        if (::appContext.isInitialized) {
            _state.update { it.copy(rootfsInstalled = ubuntuManager.isFullyReady()) }
            return
        }
        appContext = context.applicationContext
        ubuntuManager = UbuntuManager(appContext)
        _state.update { it.copy(rootfsInstalled = ubuntuManager.isFullyReady()) }
    }

    val serverPassword: String
        get() {
            prefs.getString("opencode_password", null)?.let { return it }
            val chars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
            val pw = buildString { repeat(40) { append(chars.random()) } }
            prefs.edit().putString("opencode_password", pw).apply()
            return pw
        }

    fun opencodeConfig(): String =
        prefs.getString("opencode_config", null) ?: DEFAULT_OPENCODE_CONFIG

    /**
     * Kilo Gateway accepts anonymous traffic ("anonymous" placeholder) and
     * also works with an optional personal key. Default keeps free mode.
     */
    private fun kiloApiKey(): String =
        prefs.getString("kilo_api_key", null)?.takeIf { it.isNotBlank() } ?: "anonymous"

    fun setKiloApiKey(key: String) {
        prefs.edit().putString("kilo_api_key", key.trim()).apply()
    }

    fun setOpencodeConfig(json: String) {
        prefs.edit().putString("opencode_config", json).apply()
    }

    fun isRootfsInstalled(): Boolean =
        ::appContext.isInitialized && ubuntuManager.isFullyReady()

    fun cancelSetup() {
        if (::appContext.isInitialized) {
            ubuntuManager.cancelOngoingSetup()
        }
    }

    fun appendLog(tag: String, line: String) {
        if (!::appContext.isInitialized) return
        val text = "[$tag] $line"
        synchronized(logLock) {
            logBuffer.addLast(text)
            while (logBuffer.size > 400) logBuffer.removeFirst()
            _state.update { it.copy(logs = logBuffer.toList()) }
            try {
                File(logsDir, "all.log").appendText(text + "\n")
            } catch (_: Exception) {
            }
        }
    }

    fun clearLogs() {
        synchronized(logLock) {
            logBuffer.clear()
            _state.update { it.copy(logs = emptyList()) }
        }
    }

    fun startService(context: Context) {
        val intent = Intent(context, IdeService::class.java).setAction(IdeService.ACTION_START)
        ContextCompat.startForegroundService(context, intent)
    }

    fun stopService(context: Context) {
        val intent = Intent(context, IdeService::class.java).setAction(IdeService.ACTION_STOP)
        runCatching { context.startService(intent) }
    }

    /**
     * Ensures the runtime rootfs is extracted (downloading the prebuilt rootfs
     * release asset on first run), then starts OpenCode and code-server.
     */
    suspend fun startServers() {
        if (!::appContext.isInitialized) return
        startMutex.withLock {
            if (_state.value.starting) return@withLock
            stopRequested = false
            _state.update { it.copy(starting = true, lastError = null) }

            try {
                withContext(Dispatchers.IO) {
                    if (!ubuntuManager.isProotAvailable()) {
                        throw IllegalStateException(
                            "Built-in Ubuntu PRoot requires an ARM64/ARMv7 device " +
                                "(detected ABIs: ${android.os.Build.SUPPORTED_ABIS.joinToString()})."
                        )
                    }
                    ensureRootfsInternal()
                    prepareOpencodeConfig()

                    val (workspace, bindDir) = resolveActiveWorkspace()
                    val prevWorkspaceId = _state.value.workspaceId
                    if (prevWorkspaceId != null && workspace?.id != prevWorkspaceId) {
                        appendLog("runtime", "Active workspace changed — restarting servers")
                        stopProcessesLocked()
                    }

                    val rootfs = ubuntuManager.rootfsDir
                    val missing = buildList {
                        if (!hasOpenCodeBinary(rootfs)) add("OpenCode")
                        if (!hasCodeServerBinary(rootfs)) add("code-server")
                    }
                    if (missing.isNotEmpty()) {
                        throw IllegalStateException(
                            "Rootfs me ${missing.joinToString(" aur ")} nahi mile. " +
                                "Purana rootfs ho sakta hai — app ka rootfs reset karke naya runtime install karein."
                        )
                    }

                    _state.update {
                        it.copy(
                            workspaceId = workspace?.id,
                            workspaceHostPath = bindDir.absolutePath
                        )
                    }
                    appendLog(
                        "runtime",
                        "Workspace: ${workspace?.name ?: "(default)"} -> ${bindDir.absolutePath} -> $WORKSPACE_GUEST"
                    )

                    if (opencodeProcess?.isAlive != true) {
                        opencodeProcess = launchGuest(
                            name = "opencode",
                            command = "exec /usr/local/bin/opencode serve " +
                                "--hostname 127.0.0.1 --port $OPENCODE_PORT",
                            bindDir = bindDir,
                            extraEnv = mapOf(
                                "OPENCODE_SERVER_PASSWORD" to serverPassword,
                                "OPENCODE_DISABLE_AUTOUPDATE" to "1",
                                "KILO_API_KEY" to kiloApiKey()
                            )
                        )
                    }
                    if (codeServerProcess?.isAlive != true) {
                        codeServerProcess = launchGuest(
                            name = "code-server",
                            command = "exec /usr/local/bin/code-server " +
                                "--bind-addr 127.0.0.1:$CODE_SERVER_PORT " +
                                "--auth none --disable-telemetry --disable-update-check $WORKSPACE_GUEST",
                            bindDir = bindDir,
                            extraEnv = mapOf("SHELL" to "/bin/bash")
                        )
                    }
                }

                val ocProcess = opencodeProcess
                val csProcess = codeServerProcess
                val ocOk = waitForPort(OPENCODE_PORT, ocProcess, 120_000L) &&
                    ocProcess?.isAlive == true && !stopRequested
                val csOk = waitForPort(CODE_SERVER_PORT, csProcess, 120_000L) &&
                    csProcess?.isAlive == true && !stopRequested

                if (stopRequested) {
                    _state.update {
                        it.copy(
                            starting = false,
                            openCodeRunning = false,
                            codeServerRunning = false,
                            lastError = null
                        )
                    }
                    return@withLock
                }

                _state.update {
                    it.copy(
                        starting = false,
                        openCodeRunning = ocOk,
                        codeServerRunning = csOk,
                        lastError = when {
                            !ocOk && !csOk -> "Servers start nahi hue — logs check karein"
                            !ocOk -> "OpenCode server start nahi hua — logs check karein"
                            !csOk -> "VS Code (code-server) start nahi hua — logs check karein"
                            else -> null
                        }
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "startServers failed", e)
                appendLog("runtime", "Start failed: ${e.message}")
                _state.update {
                    it.copy(
                        starting = false,
                        rootfsInstalled = ubuntuManager.isFullyReady(),
                        openCodeRunning = opencodeProcess?.isAlive == true &&
                            portOpen(OPENCODE_PORT),
                        codeServerRunning = codeServerProcess?.isAlive == true &&
                            portOpen(CODE_SERVER_PORT),
                        lastError = e.message ?: "Failed to start servers"
                    )
                }
            }
        }
    }

    suspend fun stopServers() = withContext(Dispatchers.IO) {
        stopRequested = true
        if (::appContext.isInitialized) {
            ubuntuManager.cancelOngoingSetup()
        }
        stopProcessesLocked()
        _state.update {
            it.copy(
                starting = false,
                openCodeRunning = false,
                codeServerRunning = false,
                setupActive = false,
                lastError = null
            )
        }
        appendLog("runtime", "Servers stopped")
    }

    /** Wipes the extracted rootfs (and partial download) so the next start re-downloads it. */
    suspend fun resetRuntime() {
        if (!::appContext.isInitialized) return
        stopServers()
        val result = withContext(Dispatchers.IO) { ubuntuManager.resetRootfs() }
        result.fold(
            onSuccess = {
                appendLog("setup", "Runtime rootfs reset — next start will download/extract it again")
            },
            onFailure = { err ->
                appendLog("setup", "Runtime reset failed: ${err.message}")
            }
        )
        _state.value = IdeRuntimeState(
            rootfsInstalled = ubuntuManager.isFullyReady(),
            setupMessage = "",
            lastError = result.exceptionOrNull()?.message,
            logs = synchronized(logLock) { logBuffer.toList() }
        )
    }

    // ---------------------------------------------------------------- internals

    /**
     * The guest has /usr/local/bin/opencode -> /root/.opencode/bin/opencode.
     * On the Android host that absolute symlink target cannot be resolved, so
     * File.exists() on the symlink returns false even though the binary is
     * present (and works inside PRoot). Check the real target too.
     */
    private fun hasOpenCodeBinary(rootfs: File): Boolean =
        File(rootfs, "usr/local/bin/opencode").exists() ||
            File(rootfs, "root/.opencode/bin/opencode").exists()

    private fun hasCodeServerBinary(rootfs: File): Boolean =
        File(rootfs, "usr/local/bin/code-server").exists() ||
            File(rootfs, "usr/local/lib/node_modules/code-server/bin/code-server").exists() ||
            File(rootfs, "usr/local/lib/node_modules/code-server/out/node/entry.js").exists()

    private suspend fun ensureRootfsInternal() {
        val result = ubuntuManager.ensureExtracted(
            onStateChange = { st -> handleSetupState(st) },
            onProgress = { msg ->
                _state.update { it.copy(setupMessage = msg) }
            }
        )
        result.getOrElse { err ->
            _state.update {
                it.copy(
                    rootfsInstalled = ubuntuManager.isFullyReady(),
                    setupActive = false,
                    lastError = err.message ?: "Rootfs setup failed"
                )
            }
            throw IllegalStateException(err.message ?: "Rootfs setup failed", err)
        }
        _state.update {
            it.copy(
                rootfsInstalled = ubuntuManager.isFullyReady(),
                setupActive = false,
                downloadFraction = 1f,
                lastError = null
            )
        }
    }

    private fun handleSetupState(st: UbuntuSetupState) {
        val partial = if (st.phase == UbuntuSetupPhase.PAUSED_OR_FAILED) {
            runCatching { ubuntuManager.getPartialDownloadInfo() }.getOrNull()
        } else null
        _state.update { cur ->
            cur.copy(
                rootfsInstalled = ubuntuManager.isFullyReady(),
                setupActive = st.isSettingUp,
                setupMessage = st.statusMessage,
                downloadFraction = st.progressFraction ?: partial?.let { (d, t) ->
                    if (t > 0L) (d.toFloat() / t.toFloat()).coerceIn(0f, 1f) else null
                } ?: cur.downloadFraction,
                lastError = when {
                    st.phase == UbuntuSetupPhase.PAUSED_OR_FAILED ->
                        st.lastError ?: st.statusMessage.takeIf { it.isNotBlank() } ?: cur.lastError
                    st.phase == UbuntuSetupPhase.READY -> null
                    else -> cur.lastError
                }
            )
        }
    }

    private suspend fun resolveActiveWorkspace(): Pair<WorkspaceEntity?, File> {
        return try {
            val prefsManager = PreferencesManager(appContext)
            val appPrefs = prefsManager.preferencesFlow.first()
            val db = AppDatabase.getInstance(appContext)
            val workspace = appPrefs.activeWorkspaceId
                .takeIf { it.isNotBlank() }
                ?.let { db.workspaceDao().getWorkspaceById(it) }
                ?: db.workspaceDao().getAllWorkspaces().firstOrNull()
            val fm = WorkspaceFileManager(appContext)
            if (workspace == null) {
                null to canonical(fm.getDefaultWorkspaceDir())
            } else {
                val dir = if (workspace.isSafTree) {
                    runCatching { fm.mirrorSafToLocal(workspace, force = true) }
                    fm.getSafMirrorDir(workspace.id)
                } else {
                    File(workspace.pathOrUri).apply { mkdirs() }
                }
                workspace to canonical(dir)
            }
        } catch (e: Exception) {
            appendLog("runtime", "Workspace resolve warning: ${e.message}")
            val dir = WorkspaceFileManager(appContext).getDefaultWorkspaceDir()
            null to canonical(dir)
        }
    }

    private fun canonical(file: File): File =
        runCatching { file.canonicalFile }.getOrDefault(file)

    private fun prepareOpencodeConfig() {
        val dir = File(ubuntuManager.rootfsDir, "root/.config/opencode").apply { mkdirs() }
        runCatching {
            val merged = mergeKiloProvider(opencodeConfig())
            File(dir, "opencode.json").writeText(merged)
            appendLog("setup", "Wrote /root/.config/opencode/opencode.json")
        }.onFailure { err ->
            appendLog("setup", "Config write failed: ${err.message}")
        }
        writeCodeServerSettings()
    }

    /**
     * Adds the anonymous Kilo Gateway provider (free, no login / no API key)
     * to whatever config the user already has, without touching their entries.
     */
    private fun mergeKiloProvider(rawConfig: String): String {
        return runCatching {
            val root = JSONObject(rawConfig)
            val providers = root.optJSONObject("providers") ?: JSONObject().also {
                root.put("providers", it)
            }
            if (!providers.has("kilo")) {
                providers.put("kilo", JSONObject(KILO_PROVIDER_JSON))
            }
            root.toString(2)
        }.getOrElse {
            appendLog("setup", "Config merge warning: ${it.message} — using Kilo defaults")
            DEFAULT_OPENCODE_CONFIG
        }
    }

    /** Lean code-server settings (lite mode by default) inside the rootfs. */
    private fun writeCodeServerSettings() {
        runCatching {
            val userDir = File(
                ubuntuManager.rootfsDir,
                "root/.local/share/code-server/User"
            ).apply { mkdirs() }
            val target = File(userDir, "settings.json")
            val lite = prefs.getBoolean("vscode_lite_mode", true)
            if (lite || !target.exists()) {
                val base = JSONObject(LITE_CODE_SERVER_SETTINGS)
                if (target.exists()) {
                    runCatching { JSONObject(target.readText()) }
                        .getOrNull()
                        ?.let { existing ->
                            existing.keys().forEach { key ->
                                if (!base.has(key)) base.put(key, existing.get(key))
                            }
                        }
                }
                target.writeText(base.toString(2))
                appendLog("setup", "code-server settings written (lite=${lite})")
            }
            File(ubuntuManager.rootfsDir, "root/.local/share/code-server/extensions")
                .apply { mkdirs() }
        }.onFailure { err ->
            appendLog("setup", "code-server settings failed: ${err.message}")
        }
    }

    fun setVsCodeLiteMode(enabled: Boolean) {
        prefs.edit().putBoolean("vscode_lite_mode", enabled).apply()
        if (::appContext.isInitialized) writeCodeServerSettings()
    }

    /**
     * Runs a shell command inside the PRoot guest against the active workspace
     * and returns its combined stdout/stderr. Used for extension installs and
     * other runtime maintenance from the native UI.
     */
    suspend fun runGuestCommand(command: String, timeoutMs: Long = 180_000L): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!::appContext.isInitialized) error("Runtime not initialised")
                val (_, bindDir) = resolveActiveWorkspace()
                val pb = ubuntuManager.buildProotProcessBuilder(
                    wrappedBashCommand = command,
                    workspaceBindDir = bindDir,
                    guestCwd = WORKSPACE_GUEST,
                    sessionEnv = mapOf("SHELL" to "/bin/bash")
                )
                pb.redirectErrorStream(true)
                val process = pb.start()
                val output = StringBuilder()
                val reader = process.inputStream.bufferedReader()
                val deadline = System.currentTimeMillis() + timeoutMs
                while (true) {
                    val line = reader.readLine()
                    if (line == null) break
                    output.appendLine(line)
                    if (System.currentTimeMillis() > deadline) {
                        process.destroy()
                        break
                    }
                }
                val finished = runCatching { process.waitFor() }.isSuccess
                if (!finished) process.destroy()
                appendLog("command", "$command -> ${output.take(200)}")
                output.toString()
            }
        }

    fun installExtension(extensionId: String): Result<String> {
        val id = extensionId.trim()
        if (id.isBlank()) return Result.failure(IllegalArgumentException("Extension id required"))
        val cmd = "code-server --install-extension ${id.replace("\"", "")} " +
            "--extensions-dir /root/.local/share/code-server/extensions 2>&1"
        val result = runBlocking { runGuestCommand(cmd, timeoutMs = 240_000L) }
        return result
    }

    private fun launchGuest(
        name: String,
        command: String,
        bindDir: File,
        extraEnv: Map<String, String> = emptyMap()
    ): Process {
        val pb = ubuntuManager.buildProotProcessBuilder(
            wrappedBashCommand = command,
            workspaceBindDir = bindDir,
            guestCwd = WORKSPACE_GUEST,
            sessionEnv = extraEnv
        )
        pb.redirectErrorStream(true)
        appendLog(name, "Starting in PRoot: $command")
        val process = pb.start()
        val logFile = File(logsDir, "$name.log")

        Thread {
            try {
                process.inputStream.bufferedReader().use { reader ->
                    var line = reader.readLine()
                    while (line != null) {
                        try {
                            logFile.appendText(line + "\n")
                        } catch (_: Exception) {
                        }
                        if (line.isNotBlank()) appendLog(name, line.take(500))
                        line = reader.readLine()
                    }
                }
            } catch (_: Exception) {
            }
        }.apply {
            isDaemon = true
            setName("log-$name")
            start()
        }

        Thread {
            try {
                val code = process.waitFor()
                appendLog(name, "Process exited with code $code")
                onProcessExit(name, process)
            } catch (_: Exception) {
            }
        }.apply {
            isDaemon = true
            setName("wait-$name")
            start()
        }
        return process
    }

    private fun onProcessExit(name: String, process: Process) {
        _state.update { st ->
            when (name) {
                "opencode" -> if (opencodeProcess === process) {
                    st.copy(openCodeRunning = false)
                } else st
                "code-server" -> if (codeServerProcess === process) {
                    st.copy(codeServerRunning = false)
                } else st
                else -> st
            }
        }
    }

    private fun stopProcessesLocked() {
        val oc = opencodeProcess
        val cs = codeServerProcess
        opencodeProcess = null
        codeServerProcess = null
        listOf(oc, cs).forEach { proc ->
            if (proc != null) {
                runCatching { proc.destroy() }
            }
        }
        // Give PRoot a moment to kill the guest tree, then force.
        runCatching {
            Thread.sleep(300)
            listOf(oc, cs).forEach { proc ->
                if (proc != null && proc.isAlive) runCatching { proc.destroyForcibly() }
            }
        }
    }

    private suspend fun waitForPort(port: Int, process: Process?, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (stopRequested) return false
            if (portOpen(port)) return true
            if (process != null && !process.isAlive) return false
            delay(400)
        }
        return portOpen(port)
    }

    private fun portOpen(port: Int): Boolean = try {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), 300)
            true
        }
    } catch (_: Exception) {
        false
    }
}
