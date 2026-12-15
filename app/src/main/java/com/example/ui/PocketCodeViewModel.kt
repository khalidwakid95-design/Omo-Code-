package com.example.ui

import android.app.Application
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.UUID

enum class AppDestination(val route: String, val label: String) {
    CODE("code", "Chat"),
    OPENCODE("opencode", "OpenCode"),
    FILES("files", "Changes"),
    TERMINAL("terminal", "Terminal"),
    VSCODE("vscode", "VS Code"),
    PROVIDERS("providers", "Keys")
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

    private var activeTurnJob: Job? = null
    private var ubuntuBootstrapJob: Job? = null
    private var approvalDeferred: CompletableDeferred<AgentOrchestrator.ApprovalDecision>? = null
    private var questionDeferred: CompletableDeferred<String>? = null

    init {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val (ws, _) = repository.ensureInitialized()
                    val currentPref = preferences.value
                    val sess = repository.getOrCreateActiveSession(ws.id, currentPref.activeSessionId)
                    prefsManager.setActiveSessionId(sess.id)
                    prefsManager.setActiveWorkspaceId(ws.id)
                    ws
                }
            }.onSuccess { ws ->
                refreshFiles(ws)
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
        viewModelScope.launch {
            repository.updateSession(sess.copy(activeProviderId = provider.id))
            showToast("Active model: ${provider.label} (${provider.modelId})")
        }
    }

    fun toggleAttachedFile(relativePath: String) {
        val current = _attachedFiles.value.toMutableList()
        if (current.contains(relativePath)) current.remove(relativePath) else current.add(relativePath)
        _attachedFiles.value = current
    }

    fun clearAttachedFiles() {
        _attachedFiles.value = emptyList()
    }

    fun sendPrompt(
        rawInput: String,
        onNavigate: (AppDestination) -> Unit
    ) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return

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
