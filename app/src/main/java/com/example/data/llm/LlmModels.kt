package com.example.data.llm

import com.example.data.local.ProviderConfigEntity
import org.json.JSONObject

data class LlmToolDefinition(
    val name: String,
    val description: String,
    val parametersSchema: JSONObject
)

data class LlmToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String
)

data class LlmChatMessage(
    val role: String, // "user", "assistant", "tool"
    val text: String = "",
    val toolCalls: List<LlmToolCall> = emptyList(),
    val toolCallId: String = "",
    val toolName: String = ""
)

data class LlmCompletionResult(
    val text: String,
    val toolCalls: List<LlmToolCall>,
    val inputTokens: Int,
    val outputTokens: Int,
    val cachedTokens: Int,
    val latencyMs: Long,
    val usedProvider: ProviderConfigEntity,
    val wasFailover: Boolean,
    val failoverNotes: List<String> = emptyList()
)

data class PlanStep(
    val title: String,
    val detail: String,
    val targetFile: String = "",
    val command: String = "",
    val completed: Boolean = false
)

data class PlanProposal(
    val title: String,
    val summary: String,
    val uiDesignNotes: String = "",
    val steps: List<PlanStep>,
    val approved: Boolean = false
)

data class PendingToolApproval(
    val toolCall: LlmToolCall,
    val categoryLabel: String,
    val description: String,
    val preview: String
)

data class PendingUserQuestion(
    val question: String,
    val options: List<String>
)

data class FetchedModelInfo(
    val id: String,
    val displayName: String,
    val isFree: Boolean = false,
    val contextLength: Int = 0,
    val promptPricePer1M: Double? = null,
    val completionPricePer1M: Double? = null
)

enum class TodoStatus {
    PENDING,
    IN_PROGRESS,
    COMPLETED
}

data class TodoItem(
    val id: String,
    val title: String,
    val status: TodoStatus = TodoStatus.PENDING
)
