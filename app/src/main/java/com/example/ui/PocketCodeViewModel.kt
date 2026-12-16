package com.example.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.llm.FetchedModelInfo
import com.example.data.llm.MultiProviderLlmClient
import com.example.data.llm.PendingToolApproval
import com.example.data.llm.PendingUserQuestion
import com.example.data.llm.TodoItem
import com.example.data.local.AgentMode
import com.example.data.local.AppDatabase
import com.example.data.local.AppPreferences
import com.example.data.local.MessageEntity
import com.example.data.local.MessageRole
import com.example.data.local.PocketCodeRepository
import com.example.data.local.PreferencesManager
import com.example.data.local.ProviderConfigEntity
import com.example.data.local.ProviderType
import com.example.data.local.RoutingStrategy
import com.example.data.local.SessionEntity
import com.example.data.local.ShellTarget
import com.example.data.local.TerminalHistoryEntity
import com.example.data.local.UsageLogEntity
import com.example.data.local.WorkspaceEntity
import com.example.data.workspace.GoogleFontsClient
import com.example.data.workspace.LocalShellExecutor
import com.example.data.workspace.UbuntuManager
import com.example.data.workspace.UbuntuSetupPhase
import com.example.data.workspace.UbuntuSetupState
import com.example.data.workspace.WebSearchClient
import com.example.data.workspace.WorkspaceFileItem
import com.example.data.workspace.WorkspaceFileManager
import com.example.domain.AgentOrchestrator
import com.example.opencode.AgentOption
import com.example.opencode.ModelOption
import com.example.opencode.OpenCodeClient
import com.example.opencode.OpenCodeUiState
import com.example.runtime.IdeRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.UUID

enum class AppDestination(val route: String, val label: String) {
    CODE("code", "Chat"),
    FILES("files", "Changes"),
    TERMINAL("terminal", "Terminal"),
    PROVIDERS("providers", "Keys"),
    SETTINGS("settings", "Settings")
}

data class AgentUiStatus(
    val isRunning: Boolean = false,
    val statusText: String = "",
    val todos: List<TodoItem> = emptyList(),
    val pendingApproval: PendingToolApproval? = null,
    val pendingQuestion: PendingUserQuestion? = null
)

data class FileViewerState(
    val files: List<WorkspaceFileItem> = emptyList(),
    val selectedPath: String? = null,
    val selectedContent: String = "",
    val isEditing: Boolean = false,
    val isLoading: Boolean = false,
    val error: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class PocketCodeViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.getInstance(application)
    private val prefsManager = PreferencesManager(application)
    private val fileManager = WorkspaceFileManager(application)
    private val okHttpClient = OkHttpClient()
    private val ubuntuManager = UbuntuManager(application, okHttpClient)
    private val shellExecutor = LocalShellExecutor(application, okHttpClient, fileManager, ubuntuManager)
    private val webSearchClient = WebSearchClient(okHttpClient)
    private val googleFontsClient = GoogleFontsClient(okHttpClient)
    private val llmClient = MultiProviderLlmClient(okHttpClient)
    private val repository = PocketCodeRepository(db, prefsManager, fileManager)
    private val orchestrator = AgentOrchestrator(repository, llmClient, fileManager, shellExecutor, webSearchClient, googleFontsClient)

    val preferences: StateFlow<AppPreferences> = repository.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppPreferences())

    val sessions: StateFlow<List<SessionEntity>> = repository.sessionsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val providers: StateFlow<List<ProviderConfigEntity>> = repository.providersFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val usageLogs: StateFlow<List<UsageLogEntity>> = repository.usageLogsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val workspaces: StateFlow<List<WorkspaceEntity>> = repository.workspacesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeSession: StateFlow<SessionEntity?> = combine(sessions, preferences) { list, pref ->
        list.firstOrNull { it.id == pref.activeSessionId } ?: list.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val activeWorkspace: StateFlow<WorkspaceEntity?> = combine(workspaces, activeSession, preferences) { wsList, sess, pref ->
        val targetId = sess?.workspaceId ?: pref.activeWorkspaceId
        wsList.firstOrNull { it.id == targetId } ?: wsList.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val messages: StateFlow<List<MessageEntity>> = activeSession.flatMapLatest { sess ->
        if (sess == null) flowOf(emptyList()) else repository.observeMessages(sess.id)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val terminalHistory: StateFlow<List<TerminalHistoryEntity>> = activeWorkspace.flatMapLatest { ws ->
        if (ws == null) flowOf(emptyList()) else repository.observeTerminalHistory(ws.id)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _agentStatus = MutableStateFlow(AgentUiStatus())
    val agentStatus: StateFlow<AgentUiStatus> = _agentStatus.asStateFlow()

    private val _fileViewer = MutableStateFlow(FileViewerState())
    val fileViewer: StateFlow<FileViewerState> = _fileViewer.asStateFlow()

    private val _isTerminalRunning = MutableStateFlow(false)
    val isTerminalRunning: StateFlow<Boolean> = _isTerminalRunning.asStateFlow()

    private val _liveTerminalOutput = MutableStateFlow("")
    val liveTerminalOutput: StateFlow<String> = _liveTerminalOutput.asStateFlow()

    private val _terminalCwd = MutableStateFlow("/workspace")
    val terminalCwd: StateFlow<String> = _terminalCwd.asStateFlow()

    private val _attachedFiles = MutableStateFlow<List<String>>(emptyList())
    val attachedFiles: StateFlow<List<String>> = _attachedFiles.asStateFlow()

    private val _toastEvent = MutableStateFlow<String?>(null)
    val toastEvent: StateFlow<String?> = _toastEvent.asStateFlow()

    private val _testingProviderIds = MutableStateFlow<Set<String>>(emptySet())
    val testingProviderIds: StateFlow<Set<String>> = _testingProviderIds.asStateFlow()

    private val _fetchedModelsByType = MutableStateFlow<Map<String, List<FetchedModelInfo>>>(emptyMap())
    val fetchedModelsByType: StateFlow<Map<String, List<FetchedModelInfo>>> = _fetchedModelsByType.asStateFlow()

    private val _isFetchingModels = MutableStateFlow(false)
    val isFetchingModels: StateFlow<Boolean> = _isFetchingModels.asStateFlow()

    private val _modelFetchError = MutableStateFlow<String?>(null)
    val modelFetchError: StateFlow<String?> = _modelFetchError.asStateFlow()

    private val _ubuntuSetupState = MutableStateFlow(shellExecutor.initialUbuntuSetupState())
    val ubuntuSetupState: StateFlow<UbuntuSetupState> = _ubuntuSetupState.asStateFlow()

    // --- OpenCode (v2 HTTP API) integrated into the normal chat ---

    private val openCodePrefs = application.getSharedPreferences("opencode_chat", Context.MODE_PRIVATE)
    private val openCodeClient: OpenCodeClient
    private val _openCodeState = MutableStateFlow(OpenCodeUiState())
    val openCodeState: StateFlow<OpenCodeUiState> = _openCodeState.asStateFlow()

    private var openCodeEventJob: Job? = null
    private var openCodeEventCall: okhttp3.Call? = null
    private var openCodeTurnDone: CompletableDeferred<Unit>? = null
    private var activeOpenCodeSessionId: String? = null
    private var activeOpenCodeOmoSessionId: String? = null
    private var activeOpenCodeModel: ModelOption? = null
    private var activeOpenCodeTurnError: String? = null
    private var activeOpenCodeTurnStartedAt: Long = 0L
    private val openCodeTextByMessage = HashMap<String, StringBuilder>()
    private val openCodeMessageCreatedAt = HashMap<String, Long>()
    private var openCodeMessageSeq = 0
    private var openCodeLastFlushAt = 0L
    private var freeLimitRetried = false
    private var pendingFreeLimitRetry: Pair<String, AgentMode>? = null
    private var openCodeSearchQuery: String = ""
    private var showThinking: Boolean = true
    private var effortLevel: String = "medium"

    private var activeTurnJob: Job? = null
    private var ubuntuBootstrapJob: Job? = null
    private var approvalDeferred: CompletableDeferred<AgentOrchestrator.ApprovalDecision>? = null
    private var questionDeferred: CompletableDeferred<String>? = null

    init {
        IdeRuntime.init(application)
        openCodeClient = OpenCodeClient(IdeRuntime.serverPassword)
        val savedModelId = openCodePrefs.getString("model_id", null)
        val savedModelProvider = openCodePrefs.getString("model_provider", null)
        val savedModelName = openCodePrefs.getString("model_name", null)
        val savedModel = if (!savedModelId.isNullOrBlank() && !savedModelProvider.isNullOrBlank()) {
            ModelOption(savedModelId, savedModelProvider, savedModelName?.takeIf { it.isNotBlank() } ?: savedModelId)
        } else {
            null
        }
        val savedAgentId = openCodePrefs.getString("agent_id", null)
        val savedAgentName = openCodePrefs.getString("agent_name", null)
        val savedAgent = if (!savedAgentId.isNullOrBlank()) {
            AgentOption(savedAgentId, savedAgentName?.takeIf { it.isNotBlank() } ?: savedAgentId)
        } else {
            null
        }
        _openCodeState.value = OpenCodeUiState(
            selectedModel = savedModel,
            selectedAgent = savedAgent
        )

        viewModelScope.launch {
            IdeRuntime.state.collect { rt ->
                val ready = rt.openCodeRunning && !rt.starting
                if (ready && !_openCodeState.value.serverReady) {
                    _openCodeState.update { it.copy(serverReady = true, error = null) }
                    startOpenCodeEventLoop()
                    fetchOpenCodeModelsInternal()
                } else if (!ready && _openCodeState.value.serverReady) {
                    disconnectOpenCode()
                }
            }
        }

        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val (ws, _) = repository.ensureInitialized()
                    runCatching { ensureKiloFreeProvider() }
                    val currentPref = preferences.value
                    val sess = repository.getOrCreateActiveSession(ws.id, currentPref.activeSessionId)
                    prefsManager.setActiveSessionId(sess.id)
                    prefsManager.setActiveWorkspaceId(ws.id)
                    ws
                }
            }.onSuccess { ws ->
                refreshFiles(ws)
                runCatching { ensureKiloFreeProvider() }
                startUbuntuBootstrapIfNeeded(ws, forceResume = false)
            }.onFailure { err ->
                showToast("Startup warning: ${err.message ?: "storage init failed"}")
            }
        }
    }

    fun consumeToast() {
        _toastEvent.value = null
    }

    fun showToast(msg: String) {
        _toastEvent.value = msg
    }

    /**
     * Kilo AI Gateway offers anonymous free models (no login / no API key).
     * It is seeded as a normal Omo provider so chat keeps working even when
     * the OpenCode runtime is not installed or its free quota is exhausted.
     */
    private suspend fun ensureKiloFreeProvider() {
        val all = repository.getAllProviders()
        val existing = all.firstOrNull { it.providerType == ProviderType.KILO_FREE.name }
        if (existing == null) {
            repository.upsertProvider(
                ProviderConfigEntity(
                    label = "Kilo Gateway — Free (No Key)",
                    providerType = ProviderType.KILO_FREE.name,
                    baseUrl = ProviderType.KILO_FREE.defaultBaseUrl,
                    modelId = ProviderType.KILO_FREE.defaultModel,
                    apiKey = preferences.value.kiloApiKey,
                    isEnabled = true,
                    priorityOrder = 0,
                    dailyTokenCap = 0L,
                    inputPricePer1M = 0.0,
                    outputPricePer1M = 0.0
                )
            )
        } else {
            if (!existing.isEnabled) {
                repository.upsertProvider(existing.copy(isEnabled = true))
            }
            val key = preferences.value.kiloApiKey
            if (key.isNotBlank() && existing.apiKey != key) {
                repository.upsertProvider(existing.copy(apiKey = key))
            }
        }
    }

    /** Makes Kilo Free the active chat model (clears any OpenCode model). */
    fun activateKiloFree() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { ensureKiloFreeProvider() }
            val kilo = repository.getAllProviders()
                .firstOrNull { it.providerType == ProviderType.KILO_FREE.name }
            if (kilo == null) {
                showToast("Kilo Free provider could not be created")
                return@launch
            }
            clearSelectedOpenCodeModel()
            activeSession.value?.let { sess ->
                repository.updateSession(sess.copy(activeProviderId = kilo.id))
            }
            showToast("Kilo Free active — no API key needed")
        }
    }

    fun installKiloCli() {
        viewModelScope.launch {
            showToast("Kilo CLI install ho raha hai…")
            val result = withContext(Dispatchers.IO) { IdeRuntime.installKiloCli() }
            result.fold(
                onSuccess = { output ->
                    showToast("Kilo CLI install hua ✓")
                    IdeRuntime.appendLog("kilo", "Install output: ${output.takeLast(200)}")
                },
                onFailure = { err ->
                    showToast("Kilo CLI install failed: ${err.message?.take(140)}")
                }
            )
        }
    }

    fun runKiloCommand(args: String) {
        viewModelScope.launch {
            showToast("Kilo command chal raha hai: $args")
            val result = withContext(Dispatchers.IO) { IdeRuntime.runKiloCommand(args) }
            result.fold(
                onSuccess = { output ->
                    showToast("Kilo command done ✓")
                    IdeRuntime.appendLog("kilo", "$args: ${output.takeLast(200)}")
                },
                onFailure = { err ->
                    showToast("Kilo command failed: ${err.message?.take(140)}")
                }
            )
        }
    }

    fun setFreeAiAutoFallback(enabled: Boolean) {
        viewModelScope.launch {
            prefsManager.setFreeAiAutoFallback(enabled)
            showToast(if (enabled) "Auto fallback to Kilo Free enabled" else "Free-limit auto fallback off")
        }
    }

    fun setKiloApiKey(key: String) {
        viewModelScope.launch {
            prefsManager.setKiloApiKey(key)
            withContext(Dispatchers.IO) {
                repository.getAllProviders()
                    .filter { it.providerType == ProviderType.KILO_FREE.name }
                    .forEach { repository.upsertProvider(it.copy(apiKey = key.trim())) }
            }
            showToast(if (key.isBlank()) "Kilo key cleared — anonymous free mode" else "Kilo API key saved")
        }
    }

    fun runKiloCommandFromUi(args: String) {
        viewModelScope.launch {
            showToast("Kilo command chal raha hai: $args")
            val result = withContext(Dispatchers.IO) { IdeRuntime.runKiloCommand(args) }
            result.fold(
                onSuccess = { output ->
                    showToast("Kilo command done ✓")
                    IdeRuntime.appendLog("kilo", "$args: ${output.takeLast(200)}")
                },
                onFailure = { err ->
                    showToast("Kilo command failed: ${err.message?.take(140)}")
                }
            )
        }
    }

    private fun isFreeUsageLimit(message: String?): Boolean {
        val text = message?.lowercase() ?: return false
        return text.contains("free usage limit") ||
            text.contains("free limit reached") ||
            (text.contains("usage limit") && text.contains("free"))
    }

    /**
     * When OpenCode reports its server-side free quota, switch this session to
     * the native Kilo Gateway free provider (anonymous, no key) and retry the
     * same prompt once. Returns true when the fallback was applied.
     */
    private suspend fun fallbackToKiloFree(
        sess: SessionEntity,
        userMessageId: String,
        promptText: String,
        mode: AgentMode
    ): Boolean {
        if (!preferences.value.freeAiAutoFallback) return false
        if (pendingFreeLimitRetry != null) return false
        val kilo = runCatching {
            ensureKiloFreeProvider()
            repository.getAllProviders()
                .firstOrNull { it.providerType == ProviderType.KILO_FREE.name && it.isEnabled }
        }.getOrNull() ?: return false
        clearSelectedOpenCodeModel()
        repository.updateSession(sess.copy(activeProviderId = kilo.id))
        if (userMessageId.isNotBlank()) {
            runCatching { repository.deleteMessage(userMessageId) }
        }
        repository.addMessage(
            MessageEntity(
                sessionId = sess.id,
                role = MessageRole.ASSISTANT.name,
                content = "⚡ OpenCode free limit reached — Kilo Free (no API key) par switch karke " +
                    "same prompt retry kiya ja raha hai…",
                mode = mode.name,
                providerName = "Kilo Free",
                modelName = kilo.modelId
            )
        )
        pendingFreeLimitRetry = promptText to mode
        return true
    }

    // --- Mode, Session & Composer actions ---

    fun setMode(mode: AgentMode) {
        val sess = activeSession.value ?: return
        viewModelScope.launch {
            repository.updateSession(sess.copy(mode = mode.name, updatedAt = System.currentTimeMillis()))
        }
    }

    fun selectSession(session: SessionEntity) {
        viewModelScope.launch {
            prefsManager.setActiveSessionId(session.id)
            prefsManager.setActiveWorkspaceId(session.workspaceId)
            repository.getWorkspace(session.workspaceId)?.let { refreshFiles(it) }
        }
    }

    fun createNewSession(mode: AgentMode = AgentMode.AGENT) {
        val ws = activeWorkspace.value ?: return
        viewModelScope.launch {
            repository.createSession(ws.id, mode, "Session ${sessions.value.size + 1}")
        }
    }

    fun togglePinSession(session: SessionEntity) {
        viewModelScope.launch {
            repository.updateSession(session.copy(isPinned = !session.isPinned))
        }
    }

    fun deleteSession(session: SessionEntity) {
        viewModelScope.launch {
            clearOpenCodeMapping(session.id)
            repository.deleteSession(session.id)
            val remaining = sessions.value.filter { it.id != session.id }
            if (remaining.isEmpty()) {
                val ws = activeWorkspace.value ?: return@launch
                repository.createSession(ws.id, AgentMode.AGENT)
            } else if (activeSession.value?.id == session.id) {
                prefsManager.setActiveSessionId(remaining.first().id)
            }
        }
    }

    fun selectActiveProvider(provider: ProviderConfigEntity) {
        val sess = activeSession.value ?: return
        clearSelectedOpenCodeModel()
        viewModelScope.launch {
            repository.updateSession(sess.copy(activeProviderId = provider.id))
            showToast("Active model: ${provider.label} (${provider.modelId})")
        }
    }

    fun selectOpenCodeModel(model: ModelOption?) {
        _openCodeState.update { it.copy(selectedModel = model) }
        openCodePrefs.edit().apply {
            if (model == null) {
                remove("model_id")
                remove("model_provider")
                remove("model_name")
            } else {
                putString("model_id", model.id)
                putString("model_provider", model.providerID)
                putString("model_name", model.name)
            }
        }.apply()
        if (model != null) {
            showToast(
                if (_openCodeState.value.serverReady) "OpenCode model: ${model.name}"
                else "OpenCode model selected — server start karein"
            )
        }
    }

    private fun clearSelectedOpenCodeModel() {
        _openCodeState.update { it.copy(selectedModel = null) }
        openCodePrefs.edit()
            .remove("model_id")
            .remove("model_provider")
            .remove("model_name")
            .apply()
    }

    fun toggleAttachedFile(relativePath: String) {
        val current = _attachedFiles.value.toMutableList()
        if (current.contains(relativePath)) current.remove(relativePath) else current.add(relativePath)
        _attachedFiles.value = current
    }

    fun clearAttachedFiles() {
        _attachedFiles.value = emptyList()
    }

    // --- Model Search & Filter ---

    fun setOpenCodeSearchQuery(query: String) {
        openCodeSearchQuery = query
    }

    fun setShowThinking(enabled: Boolean) {
        showThinking = enabled
    }

    fun setEffortLevel(level: String) {
        effortLevel = level
    }

    /**
     * Returns OpenCode models filtered by search query and optionally free-only.
     * Kilo free models are always prioritized at the top.
     */
    fun getFilteredOpenCodeModels(freeOnly: Boolean): List<ModelOption> {
        val all = _openCodeState.value.models
        var filtered = all
        if (openCodeSearchQuery.isNotBlank()) {
            val q = openCodeSearchQuery.lowercase()
            filtered = filtered.filter { m ->
                m.id.lowercase().contains(q) ||
                    m.name.lowercase().contains(q) ||
                    m.providerID.lowercase().contains(q)
            }
        }
        if (freeOnly) {
            filtered = filtered.filter { m ->
                m.id.endsWith(":free", true) ||
                    m.id.endsWith("-free", true) ||
                    m.id.startsWith("kilo-auto/") ||
                    m.providerID == "kilo"
            }
        }
        // Re-prioritize: Kilo free first, then other free, then everything else
        return filtered.sortedWith(
            compareBy<ModelOption> { m ->
                when {
                    m.id == "kilo-auto/free" -> 0
                    m.id.startsWith("kilo-auto/") -> 1
                    m.id.endsWith(":free", true) || m.id.endsWith("-free", true) -> 2
                    m.providerID == "kilo" -> 3
                    m.providerID == "opencode" -> 4
                    else -> 5
                }
            }.thenBy { it.name.lowercase() }
        )
    }

    fun getOpenCodeSearchQuery(): String = openCodeSearchQuery

    fun getShowThinking(): Boolean = showThinking

    fun getEffortLevel(): String = effortLevel

    // --- OpenCode server bridge (models + routing inside normal chat) ---

    private fun openCodeMappingKey(omoSessionId: String) = "oc_session_$omoSessionId"
    private fun openCodeMappingModelKey(omoSessionId: String) = "oc_session_model_$omoSessionId"

    private fun clearOpenCodeMapping(omoSessionId: String) {
        openCodePrefs.edit()
            .remove(openCodeMappingKey(omoSessionId))
            .remove(openCodeMappingModelKey(omoSessionId))
            .apply()
    }

    fun fetchOpenCodeModels() {
        viewModelScope.launch { fetchOpenCodeModelsInternal() }
    }

    private suspend fun fetchOpenCodeModelsInternal() {
        if (!_openCodeState.value.serverReady) return
        _openCodeState.update { it.copy(loadingModels = true, error = null) }
        val result = withContext(Dispatchers.IO) {
            runCatching { openCodeClient.listModels() to openCodeClient.listAgents() }
        }
        result.fold(
            onSuccess = { (models, agents) ->
                val prioritized = models.sortedWith(
                    compareBy<ModelOption> { m ->
                        when {
                            m.id == "kilo-auto/free" -> 0
                            m.id.startsWith("kilo-auto/") -> 1
                            m.id.endsWith(":free", true) || m.id.endsWith("-free", true) -> 2
                            m.providerID == "kilo" -> 3
                            m.providerID == "opencode" -> 4
                            else -> 5
                        }
                    }.thenBy { it.name.lowercase() }
                )
                _openCodeState.update { st ->
                    val current = st.selectedModel
                    val matched = current?.let { sel ->
                        prioritized.firstOrNull { it.id == sel.id && it.providerID == sel.providerID }
                    }
                    st.copy(
                        loadingModels = false,
                        models = prioritized,
                        agents = agents,
                        selectedModel = matched ?: current,
                        error = null
                    )
                }
                IdeRuntime.appendLog(
                    "opencode",
                    "Loaded ${prioritized.size} model(s), ${agents.size} agent(s)"
                )
            },
            onFailure = { err ->
                _openCodeState.update {
                    it.copy(
                        loadingModels = false,
                        error = err.message ?: "Models load failed"
                    )
                }
            }
        )
    }

    private fun disconnectOpenCode() {
        try {
            openCodeEventCall?.cancel()
        } catch (_: Exception) {
        }
        openCodeEventCall = null
        openCodeEventJob?.cancel()
        openCodeEventJob = null
        if (activeOpenCodeSessionId != null) {
            activeOpenCodeTurnError = "OpenCode server stopped"
            openCodeTurnDone?.complete(Unit)
        }
        _openCodeState.update {
            it.copy(
                serverReady = false,
                loadingModels = false,
                models = emptyList(),
                error = null
            )
        }
    }

    private fun startOpenCodeEventLoop() {
        if (openCodeEventJob?.isActive == true) return
        openCodeEventJob = viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                try {
                    val request = Request.Builder()
                        .url(openCodeClient.eventUrl())
                        .header("Authorization", openCodeClient.authHeader())
                        .build()
                    val call = openCodeClient.sseHttp.newCall(request)
                    openCodeEventCall = call
                    call.execute().use { resp ->
                        if (!resp.isSuccessful) throw IllegalStateException("SSE HTTP ${resp.code}")
                        val source = resp.body?.source() ?: throw IllegalStateException("SSE empty body")
                        while (isActive && !source.exhausted()) {
                            val line = source.readUtf8Line() ?: break
                            if (line.startsWith("data:")) {
                                val json = runCatching {
                                    JSONObject(line.removePrefix("data:").trim())
                                }.getOrNull()
                                if (json != null) handleOpenCodeEvent(json)
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (isActive) delay(2000)
                }
            }
        }
    }

    private suspend fun handleOpenCodeEvent(ev: JSONObject) {
        val type = ev.optString("type")
        val data = ev.optJSONObject("data") ?: JSONObject()

        if (type == "permission.asked") {
            val requestId = data.optString("id")
            val eventSid = data.optString("sessionID")
            val action = data.optString("action")
            if (eventSid.isNotEmpty() && requestId.isNotEmpty()) {
                if (eventSid == activeOpenCodeSessionId) {
                    _agentStatus.value = _agentStatus.value.copy(
                        statusText = "Auto-approving permission: $action"
                    )
                }
                viewModelScope.launch(Dispatchers.IO) {
                    runCatching { openCodeClient.replyPermission(eventSid, requestId, "once") }
                }
            }
            return
        }

        val sid = activeOpenCodeSessionId ?: return
        if (data.optString("sessionID") != sid) return
        val omoSessionId = activeOpenCodeOmoSessionId ?: return
        val model = activeOpenCodeModel

        when (type) {
            "session.text.started" -> {
                _agentStatus.value = _agentStatus.value.copy(statusText = "Responding…")
            }

            "session.text.delta" -> {
                val aid = data.optString("assistantMessageID").ifEmpty { data.optString("messageID") }
                if (aid.isEmpty()) return
                val sb = openCodeTextByMessage.getOrPut(aid) { StringBuilder() }
                sb.append(data.optString("delta"))
                val now = System.currentTimeMillis()
                if (now - openCodeLastFlushAt >= 350L) {
                    openCodeLastFlushAt = now
                    upsertOpenCodeAssistantMessage(omoSessionId, sid, aid, sb.toString(), model)
                }
            }

            "session.text.ended" -> {
                val aid = data.optString("assistantMessageID").ifEmpty { data.optString("messageID") }
                if (aid.isEmpty()) return
                val full = data.optString("text")
                val sb = openCodeTextByMessage.getOrPut(aid) { StringBuilder() }
                if (full.isNotEmpty()) {
                    sb.clear()
                    sb.append(full)
                }
                upsertOpenCodeAssistantMessage(omoSessionId, sid, aid, sb.toString(), model)
            }

            "session.execution.started" -> {
                _agentStatus.value = _agentStatus.value.copy(isRunning = true, statusText = "Working…")
            }

            "session.tool.called" -> {
                val name = data.optString("name").ifEmpty { data.optString("tool") }
                _agentStatus.value = _agentStatus.value.copy(
                    statusText = if (name.isNotEmpty()) "Tool: $name" else "Running tool…"
                )
            }

            "session.tool.success", "session.tool.failed" -> {
                _agentStatus.value = _agentStatus.value.copy(statusText = "Working…")
            }

            "session.execution.succeeded", "session.execution.failed", "session.idle" -> {
                if (type == "session.execution.failed") {
                    val errObj = data.optJSONObject("error")
                    activeOpenCodeTurnError = errObj?.let { e ->
                        e.optString("message").ifEmpty { e.toString() }
                    } ?: data.optString("error").takeIf { it.isNotBlank() }
                        ?: "Execution failed"
                }
                openCodeTurnDone?.complete(Unit)
            }
        }
    }

    private fun openCodeSessionFor(
        omoSessionId: String,
        title: String,
        model: ModelOption,
        agent: AgentOption?
    ): String {
        val modelKey = "${model.providerID}/${model.id}"
        val existing = openCodePrefs.getString(openCodeMappingKey(omoSessionId), null)
        val existingModel = openCodePrefs.getString(openCodeMappingModelKey(omoSessionId), null)
        if (!existing.isNullOrBlank() && existingModel == modelKey) return existing
        val created = openCodeClient.createSession(
            title = title.take(40),
            directory = IdeRuntime.WORKSPACE_GUEST,
            model = model,
            agent = agent
        )
        openCodePrefs.edit()
            .putString(openCodeMappingKey(omoSessionId), created)
            .putString(openCodeMappingModelKey(omoSessionId), modelKey)
            .apply()
        return created
    }

    private suspend fun upsertOpenCodeAssistantMessage(
        omoSessionId: String,
        sid: String,
        assistantId: String,
        text: String,
        model: ModelOption?
    ) {
        val roomId = "oc-$sid-$assistantId"
        val createdAt = openCodeMessageCreatedAt.getOrPut(roomId) {
            activeOpenCodeTurnStartedAt + (openCodeMessageSeq++)
        }
        repository.addMessage(
            MessageEntity(
                id = roomId,
                sessionId = omoSessionId,
                role = MessageRole.ASSISTANT.name,
                content = text.ifBlank { "…" },
                mode = activeSession.value?.mode ?: AgentMode.AGENT.name,
                providerName = "OpenCode",
                modelName = model?.id.orEmpty(),
                createdAt = createdAt
            )
        )
    }

    private suspend fun persistOpenCodeAssistantMessages(
        omoSessionId: String,
        sid: String,
        model: ModelOption?
    ) {
        val raw = runCatching { openCodeClient.getMessages(sid) }.getOrDefault(emptyList())
        if (raw.isEmpty()) return
        val existing = repository.getMessages(omoSessionId).associateBy { it.id }
        raw.reversed().forEach { o ->
            if (o.optString("type") != "assistant") return@forEach
            val messageId = o.optString("id")
            if (messageId.isEmpty()) return@forEach
            val parsed = parseOpenCodeAssistant(o) ?: return@forEach
            val roomId = "oc-$sid-$messageId"
            val old = existing[roomId]
            val createdAt = old?.createdAt ?: openCodeMessageCreatedAt.getOrPut(roomId) {
                activeOpenCodeTurnStartedAt + (openCodeMessageSeq++)
            }
            repository.addMessage(
                MessageEntity(
                    id = roomId,
                    sessionId = omoSessionId,
                    role = MessageRole.ASSISTANT.name,
                    content = parsed.first,
                    mode = old?.mode ?: AgentMode.AGENT.name,
                    providerName = "OpenCode",
                    modelName = model?.id.orEmpty(),
                    isError = parsed.second,
                    createdAt = createdAt
                )
            )
        }
    }

    private fun parseOpenCodeAssistant(o: JSONObject): Pair<String, Boolean>? {
        val id = o.optString("id")
        if (id.isEmpty()) return null
        val text = StringBuilder()
        val reasoning = StringBuilder()
        val tools = ArrayList<String>()
        val content = o.optJSONArray("content")
        if (content != null) {
            for (i in 0 until content.length()) {
                val part = content.optJSONObject(i) ?: continue
                when (part.optString("type")) {
                    "text" -> text.append(part.optString("text"))
                    "reasoning" -> reasoning.append(part.optString("text"))
                    "tool" -> {
                        val name = part.optString("name")
                        val status = part.optJSONObject("state")?.optString("status").orEmpty()
                        tools.add(name + if (status.isNotEmpty()) " ($status)" else "")
                    }
                }
            }
        }
        val error = o.optJSONObject("error")?.let { e ->
            e.optString("message").ifEmpty { e.toString() }
        }
        val body = when {
            text.isNotBlank() -> text.toString()
            error != null -> "OpenCode error: $error"
            tools.isNotEmpty() -> tools.joinToString("\n") { "🔧 $it" }
            reasoning.isNotBlank() -> reasoning.toString()
            else -> "Done."
        }
        return body to (error != null)
    }

    private suspend fun openCodeHasError(omoSessionId: String, sid: String): Boolean =
        repository.getMessages(omoSessionId).any { it.id.startsWith("oc-$sid-") && it.isError }

    private fun sendOpenCodePrompt(
        sess: SessionEntity,
        ws: WorkspaceEntity,
        promptText: String,
        mode: AgentMode,
        model: ModelOption,
        attachedFiles: List<String>,
        addUserMessage: Boolean = true
    ) {
        val agent = _openCodeState.value.selectedAgent
        val effectivePrompt = if (attachedFiles.isNotEmpty()) {
            "$promptText\n\nAttached workspace files: ${attachedFiles.joinToString(", ") { "@$it" }}"
        } else {
            promptText
        }

        activeTurnJob = viewModelScope.launch {
            _agentStatus.value = AgentUiStatus(isRunning = true, statusText = "Connecting to OpenCode…")
            val userMessage = MessageEntity(
                sessionId = sess.id,
                role = MessageRole.USER.name,
                content = promptText,
                mode = mode.name
            )
            if (addUserMessage) {
                repository.addMessage(userMessage)
            }
            activeOpenCodeTurnStartedAt = userMessage.createdAt + 1
            activeOpenCodeTurnError = null
            openCodeTextByMessage.clear()
            openCodeMessageCreatedAt.clear()
            openCodeMessageSeq = 0
            openCodeLastFlushAt = 0L
            var ocSid: String? = null
            try {
                ocSid = withContext(Dispatchers.IO) {
                    openCodeSessionFor(
                        omoSessionId = sess.id,
                        title = promptText.replace("\n", " ").trim(),
                        model = model,
                        agent = agent
                    )
                }
                activeOpenCodeSessionId = ocSid
                activeOpenCodeOmoSessionId = sess.id
                activeOpenCodeModel = model

                val done = CompletableDeferred<Unit>()
                openCodeTurnDone = done
                _agentStatus.value = _agentStatus.value.copy(statusText = "Sending to OpenCode…")
                withContext(Dispatchers.IO) { openCodeClient.prompt(ocSid, effectivePrompt) }
                _agentStatus.value = _agentStatus.value.copy(statusText = "Thinking…")
                withTimeoutOrNull(15 * 60 * 1000L) { done.await() }
                if (!isActive) return@launch

                _agentStatus.value = _agentStatus.value.copy(statusText = "Saving response…")
                withContext(Dispatchers.IO) {
                    persistOpenCodeAssistantMessages(sess.id, ocSid, model)
                }
                val failedError = activeOpenCodeTurnError
                if (failedError != null) {
                    val fellBack = if (isFreeUsageLimit(failedError) && !freeLimitRetried) {
                        freeLimitRetried = true
                        fallbackToKiloFree(sess, userMessage.id.takeIf { addUserMessage }.orEmpty(), promptText, mode)
                    } else {
                        false
                    }
                    if (!fellBack && !openCodeHasError(sess.id, ocSid)) {
                        repository.addMessage(
                            MessageEntity(
                                sessionId = sess.id,
                                role = MessageRole.ASSISTANT.name,
                                content = "OpenCode error: $failedError",
                                mode = mode.name,
                                providerName = "OpenCode",
                                modelName = model.id,
                                isError = true,
                                createdAt = System.currentTimeMillis()
                            )
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val errText = e.message ?: "request failed"
                val fellBack = if (isFreeUsageLimit(errText) && !freeLimitRetried) {
                    freeLimitRetried = true
                    fallbackToKiloFree(sess, userMessage.id.takeIf { addUserMessage }.orEmpty(), promptText, mode)
                } else {
                    false
                }
                if (!fellBack) {
                    repository.addMessage(
                        MessageEntity(
                            sessionId = sess.id,
                            role = MessageRole.ASSISTANT.name,
                            content = "OpenCode error: $errText",
                            mode = mode.name,
                            providerName = "OpenCode",
                            modelName = model.id,
                            isError = true
                        )
                    )
                    _openCodeState.update { it.copy(error = errText) }
                }
            } finally {
                if (activeOpenCodeSessionId == ocSid) {
                    activeOpenCodeSessionId = null
                    activeOpenCodeOmoSessionId = null
                    activeOpenCodeModel = null
                    openCodeTurnDone = null
                }
                _agentStatus.value = AgentUiStatus(isRunning = false)
                if (isActive) refreshFiles(ws)
                val retry = pendingFreeLimitRetry
                pendingFreeLimitRetry = null
                if (retry != null && isActive) {
                    viewModelScope.launch {
                        delay(700)
                        freeLimitRetried = false
                        sendPromptInternal(retry.first, retry.second)
                    }
                }
            }
        }
    }

    fun sendPrompt(
        rawInput: String,
        onNavigate: (AppDestination) -> Unit
    ) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return
        freeLimitRetried = false

        // Handle Claude Code Slash Commands directly
        if (trimmed.startsWith("/")) {
            val parts = trimmed.split(Regex("\\s+"), limit = 2)
            val cmd = parts[0].lowercase()
            val arg = parts.getOrNull(1).orEmpty()
            when (cmd) {
                "/chat" -> { setMode(AgentMode.CHAT); return }
                "/plan" -> {
                    setMode(AgentMode.PLAN)
                    if (arg.isNotBlank()) sendPromptInternal(arg, AgentMode.PLAN)
                    return
                }
                "/agent" -> {
                    setMode(AgentMode.AGENT)
                    if (arg.isNotBlank()) sendPromptInternal(arg, AgentMode.AGENT)
                    return
                }
                "/clear" -> {
                    activeSession.value?.let { sess ->
                        clearOpenCodeMapping(sess.id)
                        viewModelScope.launch { repository.clearSessionMessages(sess.id) }
                    }
                    return
                }
                "/terminal" -> { onNavigate(AppDestination.TERMINAL); return }
                "/files" -> { onNavigate(AppDestination.FILES); return }
                "/providers", "/keys", "/usage", "/cost" -> { onNavigate(AppDestination.PROVIDERS); return }
                "/tree" -> {
                    postWorkspaceTreeMessage()
                    return
                }
                "/status" -> {
                    postStatusMessage()
                    return
                }
                "/compact" -> {
                    compactActiveSession()
                    return
                }
            }
        }

        val currentMode = runCatching {
            AgentMode.valueOf(activeSession.value?.mode ?: AgentMode.AGENT.name)
        }.getOrDefault(AgentMode.AGENT)
        sendPromptInternal(trimmed, currentMode)
    }

    private fun sendPromptInternal(promptText: String, mode: AgentMode) {
        val sess = activeSession.value ?: return
        val ws = activeWorkspace.value ?: return
        if (_agentStatus.value.isRunning) return

        // Auto-title first prompt
        if (sess.title.startsWith("New Coding Session") || sess.title.startsWith("Session ")) {
            val autoTitle = promptText.replace("\n", " ").take(38).trim()
            if (autoTitle.isNotBlank()) {
                viewModelScope.launch {
                    repository.updateSession(sess.copy(title = autoTitle, updatedAt = System.currentTimeMillis()))
                }
            }
        }

        val attached = _attachedFiles.value
        _attachedFiles.value = emptyList()

        val openCodeModel = _openCodeState.value.selectedModel
        if (openCodeModel != null) {
            if (!_openCodeState.value.serverReady) {
                showToast("OpenCode server band hai — Settings → OpenCode Start Servers")
                return
            }
            sendOpenCodePrompt(sess, ws, promptText, mode, openCodeModel, attached)
            return
        }

        activeTurnJob = viewModelScope.launch {
            val allEnabled = providers.value.filter { it.isEnabled }
            val prefs = preferences.value
            val orderedProviders = buildOrderedCandidateList(
                allEnabled,
                sess.activeProviderId,
                prefs.routingStrategy,
                prefs.freeModelMode
            )

            _agentStatus.value = AgentUiStatus(isRunning = true, statusText = "Connecting...")

            orchestrator.runTurn(
                sessionId = sess.id,
                workspace = ws,
                mode = mode,
                userPrompt = promptText,
                attachedFiles = attached,
                providers = orderedProviders,
                allowFailover = prefs.routingStrategy != RoutingStrategy.SINGLE_KEY && prefs.multiKeyFailover,
                autoApproveTools = prefs.autoApproveTools,
                askFolderAccessPermission = prefs.askFolderAccessPermission,
                webSearchEnabled = prefs.webSearchEnabled,
                onStatusUpdate = { status ->
                    _agentStatus.value = _agentStatus.value.copy(statusText = status)
                },
                onTodosUpdated = { todos ->
                    _agentStatus.value = _agentStatus.value.copy(todos = todos)
                },
                awaitToolApproval = { pending ->
                    val deferred = CompletableDeferred<AgentOrchestrator.ApprovalDecision>()
                    approvalDeferred = deferred
                    _agentStatus.value = _agentStatus.value.copy(pendingApproval = pending)
                    val decision = deferred.await()
                    _agentStatus.value = _agentStatus.value.copy(pendingApproval = null)
                    decision
                },
                awaitUserQuestion = { question ->
                    val deferred = CompletableDeferred<String>()
                    questionDeferred = deferred
                    _agentStatus.value = _agentStatus.value.copy(pendingQuestion = question)
                    val answer = deferred.await()
                    _agentStatus.value = _agentStatus.value.copy(pendingQuestion = null)
                    answer
                }
            )

            _agentStatus.value = AgentUiStatus(isRunning = false)
            refreshFiles(ws)
        }
    }

    fun resolveToolApproval(decision: AgentOrchestrator.ApprovalDecision) {
        if (decision == AgentOrchestrator.ApprovalDecision.ALLOW_SESSION) {
            viewModelScope.launch { prefsManager.setAutoApproveTools(true) }
        }
        approvalDeferred?.complete(decision)
        approvalDeferred = null
    }

    fun submitUserQuestionAnswer(answer: String) {
        questionDeferred?.complete(answer.ifBlank { "Proceed with your recommended default." })
        questionDeferred = null
    }

    fun stopAgentRun() {
        val ocSid = activeOpenCodeSessionId
        if (ocSid != null && activeTurnJob?.isActive == true) {
            val omoSessionId = activeOpenCodeOmoSessionId ?: activeSession.value?.id
            activeTurnJob?.cancel()
            activeTurnJob = null
            openCodeTurnDone?.complete(Unit)
            openCodeTurnDone = null
            activeOpenCodeSessionId = null
            activeOpenCodeOmoSessionId = null
            openCodeTextByMessage.clear()
            _agentStatus.value = AgentUiStatus(isRunning = false)
            viewModelScope.launch {
                runCatching {
                    withContext(Dispatchers.IO) { openCodeClient.interrupt(ocSid) }
                }
                if (omoSessionId != null) {
                    repository.addMessage(
                        MessageEntity(
                            sessionId = omoSessionId,
                            role = MessageRole.SYSTEM.name,
                            content = "Execution stopped by user."
                        )
                    )
                }
            }
            return
        }

        approvalDeferred?.complete(AgentOrchestrator.ApprovalDecision.DENY)
        approvalDeferred = null
        questionDeferred?.complete("User cancelled.")
        questionDeferred = null
        activeTurnJob?.cancel()
        activeTurnJob = null
        _agentStatus.value = AgentUiStatus(isRunning = false)
        activeSession.value?.let { sess ->
            viewModelScope.launch {
                repository.addMessage(
                    MessageEntity(
                        sessionId = sess.id,
                        role = MessageRole.SYSTEM.name,
                        content = "Execution stopped by user."
                    )
                )
            }
        }
    }

    fun approveAndExecutePlan(planTitle: String, planJson: String) {
        val sess = activeSession.value ?: return
        viewModelScope.launch {
            repository.updateSession(sess.copy(mode = AgentMode.AGENT.name))
            val plan = AgentOrchestrator.parsePlanProposal(planJson)
            val stepsSummary = plan?.steps?.mapIndexed { idx, s ->
                "${idx + 1}. ${s.title}: ${s.detail}"
            }?.joinToString("\n") ?: planTitle
            sendPromptInternal(
                "Execute the approved plan \"$planTitle\" step-by-step on this device:\n$stepsSummary",
                AgentMode.AGENT
            )
        }
    }

    fun undoFileEdit(path: String?) {
        val ws = activeWorkspace.value ?: return
        viewModelScope.launch {
            fileManager.undoLastEdit(ws, path).fold(
                onSuccess = { msg ->
                    showToast(msg)
                    refreshFiles(ws)
                },
                onFailure = { err -> showToast(err.message ?: "Nothing to undo") }
            )
        }
    }

    private fun compactActiveSession() {
        val sess = activeSession.value ?: return
        viewModelScope.launch {
            _agentStatus.value = AgentUiStatus(isRunning = true, statusText = "Compacting context...")
            val ordered = buildOrderedCandidateList(providers.value.filter { it.isEnabled }, sess.activeProviderId)
            orchestrator.compactSession(sess.id, ordered, preferences.value.multiKeyFailover)
                .onFailure { showToast(it.message ?: "Compact failed") }
            _agentStatus.value = AgentUiStatus(isRunning = false)
        }
    }

    private fun postWorkspaceTreeMessage() {
        val sess = activeSession.value ?: return
        val ws = activeWorkspace.value ?: return
        viewModelScope.launch {
            val files = fileManager.listFiles(ws)
            val tree = files.joinToString("\n") {
                "${"  ".repeat(it.depth)}${if (it.isDirectory) "📁" else "📄"} ${it.name}"
            }.ifBlank { "(empty workspace)" }
            repository.addMessage(
                MessageEntity(
                    sessionId = sess.id,
                    role = MessageRole.SYSTEM.name,
                    content = "**Workspace Tree: `${ws.name}`**\n```\n$tree\n```"
                )
            )
        }
    }

    private fun postStatusMessage() {
        val sess = activeSession.value ?: return
        val ws = activeWorkspace.value ?: return
        val enabled = providers.value.filter { it.isEnabled }
        val activeProv = enabled.firstOrNull { it.id == sess.activeProviderId } ?: enabled.firstOrNull()
        viewModelScope.launch {
            val statusMd = """
                **Omo Code Status**

                | Property | Value |
                |---|---|
                | Workspace | `${ws.name}` |
                | Path / URI | `${ws.pathOrUri}` |
                | Shell Target | `${ws.shellTarget}` |
                | Active Provider | `${activeProv?.label ?: "None"}` |
                | Pool Keys Enabled | `${enabled.size}` |
                | Session Tokens | `${sess.totalInputTokens + sess.totalOutputTokens}` |
                | Session Cost | `$${"%.4f".format(sess.totalCostUsd)}` |
            """.trimIndent()
            repository.addMessage(
                MessageEntity(
                    sessionId = sess.id,
                    role = MessageRole.SYSTEM.name,
                    content = statusMd
                )
            )
        }
    }

    private fun buildOrderedCandidateList(
        enabled: List<ProviderConfigEntity>,
        preferredId: String?,
        strategy: RoutingStrategy = preferences.value.routingStrategy,
        freeModelMode: Boolean = preferences.value.freeModelMode
    ): List<ProviderConfigEntity> {
        val now = System.currentTimeMillis()
        val notCapped = enabled.filter {
            (it.dailyTokenCap <= 0L || it.tokensUsedToday < it.dailyTokenCap) &&
                it.cooldownUntil <= now
        }.ifEmpty {
            enabled.filter { it.dailyTokenCap <= 0L || it.tokensUsedToday < it.dailyTokenCap }
                .ifEmpty { enabled }
        }

        val isFreeFriendly: (ProviderConfigEntity) -> Int = { p ->
            if (!freeModelMode) 0
            else when {
                p.modelId.endsWith(":free", true) -> 0
                p.inputPricePer1M == 0.0 && p.outputPricePer1M == 0.0 -> 0
                p.providerType in setOf(ProviderType.GROQ.name, ProviderType.GEMINI.name, ProviderType.OPENROUTER.name, ProviderType.AIRLLM_LOCAL.name) -> 1
                else -> 2
            }
        }

        val sorted = when (strategy) {
            RoutingStrategy.TIER_ROUND_ROBIN -> {
                notCapped.sortedWith(
                    compareBy<ProviderConfigEntity> { isFreeFriendly(it) }
                        .thenBy { it.keySlotIndex }
                        .thenBy { it.priorityOrder }
                        .thenBy { it.createdAt }
                )
            }
            RoutingStrategy.PROVIDER_FIRST -> {
                notCapped.sortedWith(
                    compareBy<ProviderConfigEntity> { isFreeFriendly(it) }
                        .thenBy { it.priorityOrder }
                        .thenBy { it.keySlotIndex }
                        .thenBy { it.createdAt }
                )
            }
            RoutingStrategy.SINGLE_KEY -> {
                val chosen = notCapped.firstOrNull { it.id == preferredId } ?: notCapped.firstOrNull()
                return listOfNotNull(chosen)
            }
        }

        val preferred = sorted.firstOrNull { it.id == preferredId }
        return if (preferred != null) {
            listOf(preferred) + sorted.filter { it.id != preferred.id }
        } else {
            sorted
        }
    }

    // --- File Explorer & Workspace management ---

    fun refreshFiles(ws: WorkspaceEntity? = activeWorkspace.value) {
        val target = ws ?: return
        viewModelScope.launch {
            _fileViewer.value = _fileViewer.value.copy(isLoading = true, error = null)
            val list = fileManager.listFiles(target)
            _fileViewer.value = _fileViewer.value.copy(files = list, isLoading = false)
        }
    }

    fun openFile(relativePath: String) {
        val ws = activeWorkspace.value ?: return
        viewModelScope.launch {
            _fileViewer.value = _fileViewer.value.copy(isLoading = true, error = null)
            fileManager.readFile(ws, relativePath).fold(
                onSuccess = { text ->
                    _fileViewer.value = _fileViewer.value.copy(
                        selectedPath = relativePath,
                        selectedContent = text,
                        isEditing = false,
                        isLoading = false
                    )
                },
                onFailure = { err ->
                    _fileViewer.value = _fileViewer.value.copy(
                        isLoading = false,
                        error = err.message
                    )
                }
            )
        }
    }

    fun closeFileViewer() {
        _fileViewer.value = _fileViewer.value.copy(selectedPath = null, isEditing = false)
    }

    fun setFileEditing(editing: Boolean) {
        _fileViewer.value = _fileViewer.value.copy(isEditing = editing)
    }

    fun saveFileContent(relativePath: String, newContent: String) {
        val ws = activeWorkspace.value ?: return
        viewModelScope.launch {
            fileManager.writeFile(ws, relativePath, newContent).fold(
                onSuccess = {
                    _fileViewer.value = _fileViewer.value.copy(
                        selectedContent = newContent,
                        isEditing = false
                    )
                    showToast("Saved $relativePath")
                    refreshFiles(ws)
                },
                onFailure = { showToast(it.message ?: "Save failed") }
            )
        }
    }

    fun createNewFile(relativePath: String, content: String = "") {
        val ws = activeWorkspace.value ?: return
        viewModelScope.launch {
            fileManager.writeFile(ws, relativePath, content).fold(
                onSuccess = {
                    refreshFiles(ws)
                    openFile(relativePath)
                    showToast("Created $relativePath")
                },
                onFailure = { showToast(it.message ?: "Failed to create file") }
            )
        }
    }

    fun createNewFolder(relativePath: String) {
        val ws = activeWorkspace.value ?: return
        viewModelScope.launch {
            fileManager.createDirectory(ws, relativePath).fold(
                onSuccess = {
                    refreshFiles(ws)
                    showToast("Created folder $relativePath")
                },
                onFailure = { showToast(it.message ?: "Failed to create folder") }
            )
        }
    }

    fun deleteWorkspaceFile(relativePath: String) {
        val ws = activeWorkspace.value ?: return
        viewModelScope.launch {
            fileManager.deleteFile(ws, relativePath).fold(
                onSuccess = {
                    if (_fileViewer.value.selectedPath == relativePath) closeFileViewer()
                    refreshFiles(ws)
                    showToast("Deleted $relativePath")
                },
                onFailure = { showToast(it.message ?: "Delete failed") }
            )
        }
    }

    fun saveCodeBlockToWorkspace(language: String, code: String) {
        val ext = when (language.lowercase()) {
            "python", "py" -> "py"
            "kotlin", "kt" -> "kt"
            "javascript", "js" -> "js"
            "typescript", "ts" -> "ts"
            "bash", "sh" -> "sh"
            "json" -> "json"
            "csv" -> "csv"
            "sql" -> "sql"
            else -> "txt"
        }
        val filename = "snippet_${System.currentTimeMillis() % 10000}.$ext"
        createNewFile(filename, code)
    }

    fun onSafFolderLinked(uri: Uri) {
        val app = getApplication<Application>()
        runCatching {
            app.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        val name = uri.lastPathSegment?.substringAfterLast(':')?.ifBlank { "Phone Folder" } ?: "Phone Folder"
        viewModelScope.launch {
            val ws = WorkspaceEntity(
                id = UUID.randomUUID().toString(),
                name = name,
                pathOrUri = uri.toString(),
                isSafTree = true,
                shellTarget = ShellTarget.UBUNTU_PROOT.name
            )
            repository.upsertWorkspace(ws)
            prefsManager.setActiveWorkspaceId(ws.id)
            val sess = repository.createSession(ws.id, AgentMode.AGENT, "Session in $name")
            prefsManager.setActiveSessionId(sess.id)
            refreshFiles(ws)
            showToast("Linked phone folder: $name")
        }
    }

    fun createLocalWorkspace(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val dir = fileManager.createLocalWorkspaceDir(name)
            val ws = WorkspaceEntity(
                id = UUID.randomUUID().toString(),
                name = name.trim(),
                pathOrUri = dir.absolutePath,
                isSafTree = false,
                shellTarget = ShellTarget.UBUNTU_PROOT.name
            )
            repository.upsertWorkspace(ws)
            prefsManager.setActiveWorkspaceId(ws.id)
            val sess = repository.createSession(ws.id, AgentMode.AGENT, "Session in ${ws.name}")
            prefsManager.setActiveSessionId(sess.id)
            refreshFiles(ws)
            showToast("Created local workspace: ${ws.name}")
        }
    }

    fun switchWorkspace(ws: WorkspaceEntity) {
        viewModelScope.launch {
            repository.upsertWorkspace(ws.copy(lastOpenedAt = System.currentTimeMillis()))
            prefsManager.setActiveWorkspaceId(ws.id)
            val matchSession = sessions.value.firstOrNull { it.workspaceId == ws.id }
                ?: repository.createSession(ws.id, AgentMode.AGENT, "Session in ${ws.name}")
            prefsManager.setActiveSessionId(matchSession.id)
            refreshFiles(ws)
        }
    }

    // --- Unified Built-in Ubuntu 24.04 Terminal ---

    fun startUbuntuBootstrapIfNeeded(
        workspace: WorkspaceEntity? = activeWorkspace.value,
        forceResume: Boolean = false
    ) {
        if (!ubuntuManager.isProotAvailable()) {
            _ubuntuSetupState.value = shellExecutor.initialUbuntuSetupState()
            return
        }
        if (ubuntuManager.isFullyReady()) {
            _ubuntuSetupState.value = UbuntuSetupState(
                isSettingUp = false,
                phase = UbuntuSetupPhase.READY,
                progressFraction = 1f,
                statusMessage = "Ubuntu 24.04 LTS ready."
            )
            return
        }
        if (ubuntuBootstrapJob?.isActive == true) return

        ubuntuBootstrapJob = viewModelScope.launch {
            val startMs = System.currentTimeMillis()
            val setupCmd = if (forceResume || ubuntuManager.getPartialDownloadInfo() != null) {
                "ubuntu-setup --resume"
            } else {
                "ubuntu-setup --auto"
            }
            val logBuffer = StringBuilder()
            if (!_isTerminalRunning.value) {
                _liveTerminalOutput.value = "$ $setupCmd\n"
            }

            val res = shellExecutor.bootstrapUbuntu(
                onStateChange = { state ->
                    _ubuntuSetupState.value = state
                },
                onOutputLine = { line ->
                    logBuffer.appendLine(line)
                    if (!_isTerminalRunning.value) {
                        val current = _liveTerminalOutput.value
                        _liveTerminalOutput.value = if (current.length > 24_000) {
                            current.takeLast(18_000) + "\n" + line
                        } else {
                            "$current$line\n"
                        }
                    }
                }
            )

            val wsTarget = workspace ?: activeWorkspace.value
            if (wsTarget != null) {
                val finalOutput = logBuffer.toString().trimEnd().ifBlank {
                    _ubuntuSetupState.value.statusMessage.ifBlank { "Ubuntu setup finished." }
                }
                repository.addTerminalHistory(
                    TerminalHistoryEntity(
                        workspaceId = wsTarget.id,
                        command = setupCmd,
                        output = finalOutput,
                        exitCode = if (res.isSuccess) 0 else 1,
                        shellTarget = ShellTarget.UBUNTU_PROOT.name,
                        durationMs = System.currentTimeMillis() - startMs
                    )
                )
            }
            if (!_isTerminalRunning.value) {
                _liveTerminalOutput.value = ""
            }
        }
    }

    fun pauseUbuntuSetup() {
        shellExecutor.cancelUbuntuSetup()
        showToast("Download paused — progress saved so it resumes from the same spot.")
    }

    fun resumeUbuntuSetup() {
        startUbuntuBootstrapIfNeeded(activeWorkspace.value, forceResume = true)
    }

    fun resetUbuntuEnvironment() {
        viewModelScope.launch {
            if (_isTerminalRunning.value) {
                shellExecutor.cancelActiveCommand()
            }
            shellExecutor.cancelUbuntuSetup()
            ubuntuBootstrapJob?.join()
            shellExecutor.resetUbuntuEnvironment().fold(
                onSuccess = {
                    _terminalCwd.value = "/workspace"
                    _ubuntuSetupState.value = shellExecutor.initialUbuntuSetupState()
                    showToast("Ubuntu 24.04 reset. Starting fresh download...")
                    startUbuntuBootstrapIfNeeded(activeWorkspace.value, forceResume = true)
                },
                onFailure = { err ->
                    showToast("Reset failed: ${err.message}")
                }
            )
        }
    }

    fun runTerminalCommand(command: String) {
        val cmd = command.trim()
        if (cmd.isEmpty()) return

        // If a user process is currently running, treat input as stdin
        if (_isTerminalRunning.value) {
            sendTerminalStdin(cmd)
            return
        }

        if (cmd.equals("clear", ignoreCase = true) || cmd.equals("cls", ignoreCase = true)) {
            clearTerminal()
            return
        }

        val ws = activeWorkspace.value ?: return

        if (cmd.startsWith("omo ", ignoreCase = true)) {
            val promptArg = cmd.substring(4).trim()
            if (promptArg.isNotBlank()) {
                viewModelScope.launch {
                    repository.addTerminalHistory(
                        TerminalHistoryEntity(
                            workspaceId = ws.id,
                            command = cmd,
                            output = "Dispatched prompt to Omo Code Agent: \"$promptArg\"\nSwitch to Chat tab to view live execution.",
                            exitCode = 0,
                            shellTarget = ShellTarget.UBUNTU_PROOT.name,
                            durationMs = 1L
                        )
                    )
                    sendPromptInternal(promptArg, AgentMode.AGENT)
                }
                return
            }
        }

        viewModelScope.launch {
            // If Ubuntu auto-download/setup is still in progress (or paused with partial bytes),
            // finish/resume it cleanly with live UI progress first before executing the command.
            if (ubuntuManager.isProotAvailable() && !ubuntuManager.isFullyReady()) {
                if (ubuntuBootstrapJob?.isActive != true) {
                    startUbuntuBootstrapIfNeeded(ws, forceResume = true)
                }
                ubuntuBootstrapJob?.join()
            }

            _isTerminalRunning.value = true
            _liveTerminalOutput.value = "$ $cmd\n"
            val res = shellExecutor.execute(
                workspace = ws,
                command = cmd,
                onOutputLine = { line ->
                    val current = _liveTerminalOutput.value
                    _liveTerminalOutput.value = if (current.length > 24_000) {
                        current.takeLast(18_000) + "\n" + line
                    } else {
                        "$current$line\n"
                    }
                }
            )
            _terminalCwd.value = res.workingDir
            repository.addTerminalHistory(
                TerminalHistoryEntity(
                    workspaceId = ws.id,
                    command = cmd,
                    output = res.combinedOutput,
                    exitCode = res.exitCode,
                    shellTarget = ShellTarget.UBUNTU_PROOT.name,
                    durationMs = res.durationMs
                )
            )
            _liveTerminalOutput.value = ""
            _isTerminalRunning.value = false
            refreshFiles(ws)
        }
    }

    fun sendTerminalStdin(line: String) {
        if (shellExecutor.sendStdinLine(line)) {
            _liveTerminalOutput.value += "> $line\n"
        }
    }

    fun cancelTerminalCommand() {
        if (_ubuntuSetupState.value.isSettingUp) {
            pauseUbuntuSetup()
            return
        }
        if (shellExecutor.cancelActiveCommand()) {
            _liveTerminalOutput.value += "^C (terminated)\n"
        }
    }

    fun clearTerminal() {
        val ws = activeWorkspace.value ?: return
        viewModelScope.launch { repository.clearTerminalHistory(ws.id) }
    }

    // --- Providers, Multi-Key Pooling & Usage Analytics ---

    fun saveProvider(provider: ProviderConfigEntity) {
        viewModelScope.launch {
            repository.upsertProvider(provider.copy(cooldownUntil = 0L))
            showToast("Saved ${provider.label}")
        }
    }

    fun saveMultipleProviderKeys(
        template: ProviderConfigEntity,
        rawKeys: List<String>
    ) {
        val cleanedKeys = rawKeys.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        viewModelScope.launch {
            val existingSameType = providers.value.filter { it.providerType == template.providerType }
            val startSlot = existingSameType.maxOfOrNull { it.keySlotIndex } ?: 0
            val basePriority = existingSameType.minOfOrNull { it.priorityOrder } ?: template.priorityOrder
            if (cleanedKeys.isEmpty()) {
                val nextSlot = startSlot + 1
                repository.upsertProvider(
                    template.copy(
                        priorityOrder = basePriority,
                        keySlotIndex = nextSlot,
                        cooldownUntil = 0L
                    )
                )
                showToast("Saved ${template.label} (Slot #$nextSlot)")
                return@launch
            }
            val baseLabel = template.label.substringBefore(" #").trim().ifBlank { template.providerType }
            cleanedKeys.forEachIndexed { idx, key ->
                val slot = startSlot + idx + 1
                val entity = ProviderConfigEntity(
                    label = "$baseLabel #$slot",
                    providerType = template.providerType,
                    baseUrl = template.baseUrl,
                    modelId = template.modelId,
                    apiKey = key,
                    isEnabled = true,
                    priorityOrder = basePriority,
                    keySlotIndex = slot,
                    dailyTokenCap = template.dailyTokenCap,
                    inputPricePer1M = template.inputPricePer1M,
                    outputPricePer1M = template.outputPricePer1M
                )
                repository.upsertProvider(entity)
            }
            showToast("Added ${cleanedKeys.size} key(s) to $baseLabel (Total: ${existingSameType.size + cleanedKeys.size})")
        }
    }

    fun toggleProviderEnabled(provider: ProviderConfigEntity) {
        viewModelScope.launch {
            repository.upsertProvider(provider.copy(isEnabled = !provider.isEnabled))
        }
    }

    fun deleteProvider(provider: ProviderConfigEntity) {
        viewModelScope.launch {
            repository.deleteProvider(provider.id)
            showToast("Removed ${provider.label}")
        }
    }

    fun testProvider(provider: ProviderConfigEntity) {
        viewModelScope.launch {
            _testingProviderIds.value = _testingProviderIds.value + provider.id
            val result = llmClient.testConnection(provider)
            result.fold(
                onSuccess = { (latency, reply) ->
                    repository.upsertProvider(
                        provider.copy(
                            lastStatus = "OK",
                            lastError = "",
                            lastLatencyMs = latency,
                            cooldownUntil = 0L
                        )
                    )
                    showToast("${provider.label}: OK (${latency}ms) — $reply")
                },
                onFailure = { err ->
                    repository.upsertProvider(
                        provider.copy(
                            lastStatus = if ((err.message ?: "").contains("429")) "RATE_LIMITED" else "ERROR",
                            lastError = (err.message ?: "Connection failed").take(180)
                        )
                    )
                    showToast("${provider.label} failed: ${err.message}")
                }
            )
            _testingProviderIds.value = _testingProviderIds.value - provider.id
        }
    }

    fun fetchModelsForProvider(
        providerType: ProviderType,
        baseUrl: String,
        apiKey: String,
        onBestFreeFound: ((FetchedModelInfo) -> Unit)? = null
    ) {
        viewModelScope.launch {
            _isFetchingModels.value = true
            _modelFetchError.value = null
            llmClient.fetchAvailableModels(providerType, baseUrl, apiKey).fold(
                onSuccess = { models ->
                    _fetchedModelsByType.value = _fetchedModelsByType.value + (providerType.name to models)
                    if (preferences.value.freeModelMode) {
                        MultiProviderLlmClient.rankBestFreeModel(providerType, models)?.let { best ->
                            onBestFreeFound?.invoke(best)
                        }
                    }
                },
                onFailure = { err ->
                    _modelFetchError.value = err.message ?: "Failed to fetch models"
                }
            )
            _isFetchingModels.value = false
        }
    }

    fun switchProviderModel(provider: ProviderConfigEntity, model: FetchedModelInfo) {
        clearSelectedOpenCodeModel()
        viewModelScope.launch {
            val updated = provider.copy(
                modelId = model.id,
                inputPricePer1M = if (model.isFree) 0.0 else (model.promptPricePer1M ?: provider.inputPricePer1M),
                outputPricePer1M = if (model.isFree) 0.0 else (model.completionPricePer1M ?: provider.outputPricePer1M)
            )
            repository.upsertProvider(updated)
            activeSession.value?.let { sess ->
                repository.updateSession(sess.copy(activeProviderId = updated.id))
            }
            showToast("Model set to ${model.id}${if (model.isFree) " (FREE)" else ""}")
        }
    }

    fun clearUsageAnalytics() {
        viewModelScope.launch {
            repository.clearUsageLogs()
            showToast("Usage analytics cleared")
        }
    }

    // --- Settings ---

    fun setDarkTheme(enabled: Boolean) {
        viewModelScope.launch { prefsManager.setDarkTheme(enabled) }
    }

    fun setAutoApproveTools(enabled: Boolean) {
        viewModelScope.launch { prefsManager.setAutoApproveTools(enabled) }
    }

    fun setAskFolderAccessPermission(enabled: Boolean) {
        viewModelScope.launch { prefsManager.setAskFolderAccessPermission(enabled) }
    }

    fun setMultiKeyFailover(enabled: Boolean) {
        viewModelScope.launch { prefsManager.setMultiKeyFailover(enabled) }
    }

    fun setRoutingStrategy(strategy: RoutingStrategy) {
        viewModelScope.launch { prefsManager.setRoutingStrategy(strategy) }
    }

    fun setWebSearchEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefsManager.setWebSearchEnabled(enabled)
            showToast(if (enabled) "Google/Web search enabled" else "Web search disabled")
        }
    }

    fun setFreeModelMode(enabled: Boolean) {
        viewModelScope.launch {
            prefsManager.setFreeModelMode(enabled)
            if (enabled) {
                applyFreeModelModeToAllProviders()
            } else {
                showToast("Free Model Mode disabled")
            }
        }
    }

    private suspend fun applyFreeModelModeToAllProviders() {
        val currentProviders = repository.getAllProviders()
        if (currentProviders.isEmpty()) {
            showToast("Free Model Mode enabled")
            return
        }
        _isFetchingModels.value = true
        val groupedByType = currentProviders.groupBy { it.providerType }
        var updatedCount = 0
        val chosenSummary = mutableListOf<String>()

        for ((typeName, list) in groupedByType) {
            val type = runCatching { ProviderType.valueOf(typeName) }.getOrNull() ?: continue
            val sample = list.firstOrNull { it.apiKey.isNotBlank() } ?: list.first()
            val fetched = _fetchedModelsByType.value[typeName]
                ?: llmClient.fetchAvailableModels(type, sample.baseUrl, sample.apiKey).getOrNull()?.also { models ->
                    _fetchedModelsByType.value = _fetchedModelsByType.value + (typeName to models)
                }

            val bestFree = fetched?.let { MultiProviderLlmClient.rankBestFreeModel(type, it) }
            val bestId = bestFree?.id ?: MultiProviderLlmClient.defaultBestFreeModelId(type)
            val isConfirmedFree = bestFree?.isFree ?: (type != ProviderType.ANTHROPIC && type != ProviderType.OPENAI)

            list.forEach { p ->
                repository.upsertProvider(
                    p.copy(
                        modelId = bestId,
                        inputPricePer1M = if (isConfirmedFree) 0.0 else p.inputPricePer1M,
                        outputPricePer1M = if (isConfirmedFree) 0.0 else p.outputPricePer1M
                    )
                )
                updatedCount++
            }
            chosenSummary += "${type.displayName.substringBefore(' ')}: ${bestId.substringAfterLast('/')}"
        }
        _isFetchingModels.value = false
        showToast("Free Mode ON ($updatedCount keys): ${chosenSummary.take(2).joinToString(" · ")}")
    }
}
