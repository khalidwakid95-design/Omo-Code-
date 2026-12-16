package com.example.data.local

import com.example.data.workspace.WorkspaceFileManager
import kotlinx.coroutines.flow.Flow
import java.util.UUID

class PocketCodeRepository(
    private val db: AppDatabase,
    private val prefs: PreferencesManager,
    private val fileManager: WorkspaceFileManager
) {
    val sessionsFlow: Flow<List<SessionEntity>> = db.sessionDao().observeAllSessions()
    val providersFlow: Flow<List<ProviderConfigEntity>> = db.providerDao().observeProviders()
    val usageLogsFlow: Flow<List<UsageLogEntity>> = db.usageLogDao().observeRecentLogs()
    val workspacesFlow: Flow<List<WorkspaceEntity>> = db.workspaceDao().observeWorkspaces()
    val preferencesFlow: Flow<AppPreferences> = prefs.preferencesFlow

    fun observeMessages(sessionId: String): Flow<List<MessageEntity>> =
        db.messageDao().observeMessagesForSession(sessionId)

    fun observeTerminalHistory(workspaceId: String): Flow<List<TerminalHistoryEntity>> =
        db.terminalHistoryDao().observeHistory(workspaceId)

    suspend fun ensureInitialized(): Pair<WorkspaceEntity, SessionEntity> {
        val existingWorkspaces = db.workspaceDao().getAllWorkspaces()
        val workspace = if (existingWorkspaces.isEmpty()) {
            val dir = fileManager.getDefaultWorkspaceDir()
            val ws = WorkspaceEntity(
                id = UUID.randomUUID().toString(),
                name = "pocket-studio",
                pathOrUri = dir.absolutePath,
                isSafTree = false,
                shellTarget = ShellTarget.UBUNTU_PROOT.name
            )
            db.workspaceDao().upsertWorkspace(ws)
            prefs.setActiveWorkspaceId(ws.id)
            ws
        } else {
            existingWorkspaces.first()
        }

        val allProviders = db.providerDao().getAllProviders()
        if (allProviders.isEmpty()) {
            // Seed a local AirLLM endpoint preset (disabled until user enables or adds cloud keys)
            db.providerDao().upsertProvider(
                ProviderConfigEntity(
                    label = "Local AirLLM (Phone/LAN)",
                    providerType = ProviderType.AIRLLM_LOCAL.name,
                    baseUrl = ProviderType.AIRLLM_LOCAL.defaultBaseUrl,
                    modelId = ProviderType.AIRLLM_LOCAL.defaultModel,
                    apiKey = "",
                    isEnabled = false,
                    priorityOrder = 99,
                    dailyTokenCap = 10_000_000L,
                    inputPricePer1M = 0.0,
                    outputPricePer1M = 0.0
                )
            )
        }

        val existingSessions = db.sessionDao().getLatestSessionForWorkspace(workspace.id)
        val session = existingSessions ?: run {
            val created = SessionEntity(
                id = UUID.randomUUID().toString(),
                title = "New Coding Session",
                workspaceId = workspace.id,
                mode = AgentMode.AGENT.name
            )
            db.sessionDao().upsertSession(created)
            prefs.setActiveSessionId(created.id)
            created
        }

        return workspace to session
    }

    suspend fun getOrCreateActiveSession(workspaceId: String, requestedId: String): SessionEntity {
        if (requestedId.isNotBlank()) {
            db.sessionDao().getSessionById(requestedId)?.let { return it }
        }
        val created = SessionEntity(
            id = UUID.randomUUID().toString(),
            title = "New Coding Session",
            workspaceId = workspaceId,
            mode = AgentMode.AGENT.name
        )
        db.sessionDao().upsertSession(created)
        prefs.setActiveSessionId(created.id)
        return created
    }

    suspend fun createSession(workspaceId: String, mode: AgentMode, title: String = "New Coding Session"): SessionEntity {
        val session = SessionEntity(
            id = UUID.randomUUID().toString(),
            title = title,
            workspaceId = workspaceId,
            mode = mode.name
        )
        db.sessionDao().upsertSession(session)
        prefs.setActiveSessionId(session.id)
        return session
    }

    suspend fun updateSession(session: SessionEntity) = db.sessionDao().upsertSession(session)

    suspend fun deleteSession(sessionId: String) {
        db.messageDao().clearSessionMessages(sessionId)
        db.sessionDao().deleteSession(sessionId)
    }

    suspend fun addMessage(message: MessageEntity) {
        db.messageDao().upsertMessage(message)
    }

    suspend fun getMessages(sessionId: String): List<MessageEntity> =
        db.messageDao().getMessagesForSession(sessionId)

    suspend fun deleteMessage(messageId: String) =
        db.messageDao().deleteMessage(messageId)

    suspend fun clearSessionMessages(sessionId: String) =
        db.messageDao().clearSessionMessages(sessionId)

    suspend fun upsertProvider(provider: ProviderConfigEntity) =
        db.providerDao().upsertProvider(provider)

    suspend fun deleteProvider(id: String) = db.providerDao().deleteProvider(id)

    suspend fun getAllProviders(): List<ProviderConfigEntity> =
        db.providerDao().getAllProviders()

    suspend fun recordUsage(
        sessionId: String,
        provider: ProviderConfigEntity,
        inputTokens: Int,
        outputTokens: Int,
        cachedTokens: Int,
        latencyMs: Long,
        success: Boolean,
        wasFailover: Boolean,
        errorMessage: String = "",
        contextTokensEstimate: Long = 0L
    ) {
        val cost = (inputTokens / 1_000_000.0) * provider.inputPricePer1M +
            (outputTokens / 1_000_000.0) * provider.outputPricePer1M
        val hint = if (provider.apiKey.length >= 6) {
            "${provider.apiKey.take(4)}...${provider.apiKey.takeLast(4)}"
        } else if (provider.apiKey.isBlank()) {
            "local-no-key"
        } else {
            "***"
        }

        db.usageLogDao().insertLog(
            UsageLogEntity(
                sessionId = sessionId,
                providerId = provider.id,
                providerLabel = provider.label,
                providerType = provider.providerType,
                modelId = provider.modelId,
                keyHint = hint,
                inputTokens = inputTokens,
                outputTokens = outputTokens,
                cachedTokens = cachedTokens,
                estimatedCostUsd = cost,
                latencyMs = latencyMs,
                success = success,
                wasFailover = wasFailover,
                errorMessage = errorMessage
            )
        )

        val totalDelta = (inputTokens + outputTokens).toLong()
        val isRateLimited = !success && (errorMessage.contains("429") || errorMessage.contains("quota", ignoreCase = true) || errorMessage.contains("rate", ignoreCase = true))
        val newCooldown = when {
            success -> 0L
            isRateLimited -> System.currentTimeMillis() + 60_000L
            else -> provider.cooldownUntil
        }
        db.providerDao().updateProvider(
            provider.copy(
                tokensUsedToday = provider.tokensUsedToday + totalDelta,
                totalTokensAllTime = provider.totalTokensAllTime + totalDelta,
                totalRequests = provider.totalRequests + 1,
                lastStatus = if (success) "OK" else if (isRateLimited) "RATE_LIMITED" else "ERROR",
                lastError = if (success) "" else errorMessage.take(180),
                lastLatencyMs = latencyMs,
                cooldownUntil = newCooldown
            )
        )

        if (success) {
            db.sessionDao().addTokenUsage(
                sessionId = sessionId,
                inTok = inputTokens.toLong(),
                outTok = outputTokens.toLong(),
                cost = cost,
                ctxTok = contextTokensEstimate
            )
        }
    }

    suspend fun clearUsageLogs() = db.usageLogDao().clearAllLogs()

    suspend fun upsertWorkspace(workspace: WorkspaceEntity) =
        db.workspaceDao().upsertWorkspace(workspace)

    suspend fun getWorkspace(id: String): WorkspaceEntity? =
        db.workspaceDao().getWorkspaceById(id)

    suspend fun addTerminalHistory(entry: TerminalHistoryEntity) =
        db.terminalHistoryDao().insertEntry(entry)

    suspend fun clearTerminalHistory(workspaceId: String) =
        db.terminalHistoryDao().clearHistory(workspaceId)
}
