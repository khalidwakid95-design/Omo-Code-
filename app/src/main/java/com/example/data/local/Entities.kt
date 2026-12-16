package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.UUID

enum class AgentMode(val label: String, val shortDesc: String) {
    CHAT("Chat", "Ask, analyze, explain"),
    PLAN("Plan", "Architect step-by-step"),
    AGENT("Agent", "Autonomous files & shell")
}

enum class MessageRole {
    USER,
    ASSISTANT,
    TOOL,
    PLAN_CARD,
    TODO_CARD,
    SYSTEM
}

enum class ProviderType(
    val displayName: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val suggestedModels: List<String>,
    val defaultInputPricePer1M: Double,
    val defaultOutputPricePer1M: Double,
    val requiresApiKey: Boolean = true
) {
    ANTHROPIC(
        displayName = "Anthropic Claude",
        defaultBaseUrl = "https://api.anthropic.com/v1/messages",
        defaultModel = "claude-sonnet-4-20250514",
        suggestedModels = listOf(
            "claude-sonnet-4-20250514",
            "claude-3-7-sonnet-20250219",
            "claude-3-5-haiku-20241022"
        ),
        defaultInputPricePer1M = 3.0,
        defaultOutputPricePer1M = 15.0
    ),
    GEMINI(
        displayName = "Google Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        defaultModel = "gemini-2.5-flash",
        suggestedModels = listOf(
            "gemini-2.5-pro",
            "gemini-2.5-flash",
            "gemini-2.0-flash"
        ),
        defaultInputPricePer1M = 0.15,
        defaultOutputPricePer1M = 0.60
    ),
    OPENAI(
        displayName = "OpenAI",
        defaultBaseUrl = "https://api.openai.com/v1/chat/completions",
        defaultModel = "gpt-4o",
        suggestedModels = listOf("gpt-4o", "gpt-4o-mini", "o3-mini"),
        defaultInputPricePer1M = 2.5,
        defaultOutputPricePer1M = 10.0
    ),
    OPENROUTER(
        displayName = "OpenRouter",
        defaultBaseUrl = "https://openrouter.ai/api/v1/chat/completions",
        defaultModel = "anthropic/claude-sonnet-4",
        suggestedModels = listOf(
            "anthropic/claude-sonnet-4",
            "deepseek/deepseek-r1:free",
            "qwen/qwen-2.5-coder-32b-instruct",
            "google/gemini-2.5-flash"
        ),
        defaultInputPricePer1M = 1.0,
        defaultOutputPricePer1M = 3.0
    ),
    GROQ(
        displayName = "Groq Cloud",
        defaultBaseUrl = "https://api.groq.com/openai/v1/chat/completions",
        defaultModel = "llama-3.3-70b-versatile",
        suggestedModels = listOf(
            "llama-3.3-70b-versatile",
            "qwen-2.5-coder-32b",
            "deepseek-r1-distill-llama-70b"
        ),
        defaultInputPricePer1M = 0.59,
        defaultOutputPricePer1M = 0.79
    ),
    DEEPSEEK(
        displayName = "DeepSeek",
        defaultBaseUrl = "https://api.deepseek.com/chat/completions",
        defaultModel = "deepseek-chat",
        suggestedModels = listOf("deepseek-chat", "deepseek-reasoner"),
        defaultInputPricePer1M = 0.27,
        defaultOutputPricePer1M = 1.10
    ),
    AIRLLM_LOCAL(
        displayName = "AirLLM / Local (Phone/LAN)",
        defaultBaseUrl = "http://127.0.0.1:8000/v1/chat/completions",
        defaultModel = "Qwen/Qwen2.5-Coder-7B-Instruct",
        suggestedModels = listOf(
            "Qwen/Qwen2.5-Coder-7B-Instruct",
            "deepseek-ai/deepseek-coder-6.7b-instruct",
            "llama3.2:3b",
            "qwen2.5-coder:7b"
        ),
        defaultInputPricePer1M = 0.0,
        defaultOutputPricePer1M = 0.0,
        requiresApiKey = false
    ),
    KILO_FREE(
        displayName = "Kilo Gateway — Free (No Key)",
        defaultBaseUrl = "https://ai-gateway.kilo.ai/api/v1/chat/completions",
        defaultModel = "kilo-auto/free",
        suggestedModels = listOf(
            "kilo-auto/free",
            "kilo-auto/balanced",
            "kilo-auto/efficient",
            "kilo-auto/small",
            "nvidia/nemotron-3.5-super-vl:free",
            "z-ai/glm-5.3:free",
            "openrouter/free"
        ),
        defaultInputPricePer1M = 0.0,
        defaultOutputPricePer1M = 0.0,
        requiresApiKey = false
    ),
    CUSTOM_OPENAI(
        displayName = "Custom OpenAI-Compatible",
        defaultBaseUrl = "http://127.0.0.1:11434/v1/chat/completions",
        defaultModel = "qwen2.5-coder:7b",
        suggestedModels = listOf("qwen2.5-coder:7b", "codellama:7b"),
        defaultInputPricePer1M = 0.0,
        defaultOutputPricePer1M = 0.0,
        requiresApiKey = false
    )
}

enum class ShellTarget(val label: String, val subtitle: String) {
    UBUNTU_PROOT("Ubuntu 24.04", "Built-in PRoot + apt/pkg + Python 3.12 (No Termux)")
}

enum class RoutingStrategy(val label: String, val desc: String) {
    TIER_ROUND_ROBIN(
        "Key-Tier Failover (Recommended)",
        "Uses Key #1 of every provider first, then switches to Key #2s when limits run out"
    ),
    PROVIDER_FIRST(
        "Provider-First Failover",
        "Uses all keys of Provider #1 before moving to the next provider"
    ),
    SINGLE_KEY(
        "Single Key Only",
        "No automatic switching on rate limits"
    )
}

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val title: String,
    val workspaceId: String,
    val mode: String = AgentMode.AGENT.name,
    val activeProviderId: String? = null,
    val totalInputTokens: Long = 0L,
    val totalOutputTokens: Long = 0L,
    val totalCostUsd: Double = 0.0,
    val contextTokensUsed: Long = 0L,
    val isPinned: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "messages")
data class MessageEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val sessionId: String,
    val role: String,
    val content: String,
    val mode: String = AgentMode.AGENT.name,
    val providerName: String = "",
    val modelName: String = "",
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val latencyMs: Long = 0L,
    val toolName: String = "",
    val toolTarget: String = "",
    val toolDiff: String = "",
    val toolExitCode: Int? = null,
    val toolSuccess: Boolean = true,
    val planJson: String = "",
    val isError: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "provider_configs")
data class ProviderConfigEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val label: String,
    val providerType: String,
    val baseUrl: String,
    val modelId: String,
    val apiKey: String,
    val isEnabled: Boolean = true,
    val priorityOrder: Int = 0,
    val keySlotIndex: Int = 1,
    val cooldownUntil: Long = 0L,
    val dailyTokenCap: Long = 1_000_000L,
    val tokensUsedToday: Long = 0L,
    val totalTokensAllTime: Long = 0L,
    val totalRequests: Int = 0,
    val lastStatus: String = "UNTESTED", // UNTESTED, OK, RATE_LIMITED, ERROR
    val lastError: String = "",
    val lastLatencyMs: Long = 0L,
    val inputPricePer1M: Double = 0.0,
    val outputPricePer1M: Double = 0.0,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "usage_logs")
data class UsageLogEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val sessionId: String,
    val providerId: String,
    val providerLabel: String,
    val providerType: String,
    val modelId: String,
    val keyHint: String,
    val inputTokens: Int,
    val outputTokens: Int,
    val cachedTokens: Int = 0,
    val estimatedCostUsd: Double,
    val latencyMs: Long,
    val success: Boolean,
    val wasFailover: Boolean = false,
    val errorMessage: String = "",
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "workspaces")
data class WorkspaceEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String,
    val pathOrUri: String,
    val isSafTree: Boolean = false,
    val shellTarget: String = ShellTarget.UBUNTU_PROOT.name,
    val bridgeUrl: String = "http://127.0.0.1:7681",
    val createdAt: Long = System.currentTimeMillis(),
    val lastOpenedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "terminal_history")
data class TerminalHistoryEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val workspaceId: String,
    val command: String,
    val output: String,
    val exitCode: Int,
    val shellTarget: String,
    val durationMs: Long,
    val timestamp: Long = System.currentTimeMillis()
)
