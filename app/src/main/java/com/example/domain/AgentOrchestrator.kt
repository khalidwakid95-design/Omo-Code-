package com.example.domain

import com.example.data.llm.LlmChatMessage
import com.example.data.llm.LlmToolCall
import com.example.data.llm.LlmToolDefinition
import com.example.data.llm.MultiProviderLlmClient
import com.example.data.llm.PendingToolApproval
import com.example.data.llm.PendingUserQuestion
import com.example.data.llm.PlanProposal
import com.example.data.llm.PlanStep
import com.example.data.llm.TodoItem
import com.example.data.llm.TodoStatus
import com.example.data.local.AgentMode
import com.example.data.local.MessageEntity
import com.example.data.local.MessageRole
import com.example.data.local.PocketCodeRepository
import com.example.data.local.ProviderConfigEntity
import com.example.data.local.WorkspaceEntity
import com.example.data.workspace.GoogleFontsClient
import com.example.data.workspace.LocalShellExecutor
import com.example.data.workspace.WebSearchClient
import com.example.data.workspace.WorkspaceFileManager
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class AgentOrchestrator(
    private val repository: PocketCodeRepository,
    private val llmClient: MultiProviderLlmClient,
    private val fileManager: WorkspaceFileManager,
    private val shellExecutor: LocalShellExecutor,
    private val webSearchClient: WebSearchClient,
    private val googleFontsClient: GoogleFontsClient
) {

    enum class ApprovalDecision { ALLOW_ONCE, ALLOW_SESSION, DENY }

    private val allAgentTools: List<LlmToolDefinition> by lazy { buildAgentTools() }
    private val researchTools: List<LlmToolDefinition> by lazy { buildResearchTools() }

    suspend fun runTurn(
        sessionId: String,
        workspace: WorkspaceEntity,
        mode: AgentMode,
        userPrompt: String,
        attachedFiles: List<String>,
        providers: List<ProviderConfigEntity>,
        allowFailover: Boolean,
        autoApproveTools: Boolean,
        askFolderAccessPermission: Boolean,
        webSearchEnabled: Boolean,
        onStatusUpdate: (String) -> Unit,
        onTodosUpdated: (List<TodoItem>) -> Unit = {},
        awaitToolApproval: suspend (PendingToolApproval) -> ApprovalDecision,
        awaitUserQuestion: suspend (PendingUserQuestion) -> String
    ): Result<Unit> {
        val contextAppendix = buildAttachedFilesContext(workspace, attachedFiles)
        val effectiveUserPrompt = if (contextAppendix.isNotBlank()) {
            "$userPrompt\n\n$contextAppendix"
        } else {
            userPrompt
        }

        repository.addMessage(
            MessageEntity(
                sessionId = sessionId,
                role = MessageRole.USER.name,
                content = userPrompt,
                mode = mode.name
            )
        )

        val historyMessages = repository.getMessages(sessionId)
            .filter { it.role == MessageRole.USER.name || it.role == MessageRole.ASSISTANT.name }
            .takeLast(20)
            .dropLast(1)
            .map {
                LlmChatMessage(
                    role = if (it.role == MessageRole.USER.name) "user" else "assistant",
                    text = it.content
                )
            }
            .toMutableList()

        historyMessages += LlmChatMessage(role = "user", text = effectiveUserPrompt)

        val workspaceTree = fileManager.listFiles(workspace, maxDepth = 3)
            .take(60)
            .joinToString("\n") { item ->
                val indent = "  ".repeat(item.depth)
                val suffix = if (item.isDirectory) "/" else " (${item.sizeBytes}B)"
                "$indent- ${item.name}$suffix"
            }
            .ifBlank { "(empty workspace)" }

        val systemPrompt = buildSystemPrompt(mode, workspace, workspaceTree, webSearchEnabled)
        val toolsForMode = when (mode) {
            AgentMode.AGENT -> if (webSearchEnabled) allAgentTools else allAgentTools.filterNot { it.name == "web_search" || it.name == "fetch_url" }
            AgentMode.CHAT, AgentMode.PLAN -> if (webSearchEnabled) researchTools else researchTools.filter { it.name in setOf("ask_user", "todo_write") }
        }

        var sessionAutoApproved = autoApproveTools
        var sessionFolderApproved = !askFolderAccessPermission || autoApproveTools
        var step = 0
        val recentToolSignatures = mutableMapOf<String, Int>()
        var webSearchCount = 0
        var emptySearchCount = 0
        var activeTodoMessageId: String? = null
        var activeTodoCreatedAt = 0L
        var activeTodos: List<TodoItem> = emptyList()

        while (true) {
            currentCoroutineContext().ensureActive()
            step++
            val activeTodo = activeTodos.firstOrNull { it.status == TodoStatus.IN_PROGRESS }
            onStatusUpdate(
                when {
                    activeTodo != null -> "${activeTodo.title} (Step $step)"
                    mode == AgentMode.CHAT -> if (step == 1) "Thinking..." else "Researching (Step $step)..."
                    mode == AgentMode.PLAN -> if (step == 1) "Designing UI & architecture..." else "Refining plan (Step $step)..."
                    else -> if (step == 1) "Creating Todo & analyzing..." else "Working (Step $step)..."
                }
            )

            val completionResult = llmClient.completeWithFailover(
                candidates = providers,
                systemPrompt = systemPrompt,
                messages = historyMessages,
                tools = toolsForMode,
                allowFailover = allowFailover,
                onAttemptFailed = { failedProvider, _, reason ->
                    repository.recordUsage(
                        sessionId = sessionId,
                        provider = failedProvider,
                        inputTokens = 0,
                        outputTokens = 0,
                        cachedTokens = 0,
                        latencyMs = 0L,
                        success = false,
                        wasFailover = false,
                        errorMessage = reason
                    )
                    onStatusUpdate("Routing around ${failedProvider.label}...")
                }
            )

            val result = completionResult.getOrElse { err ->
                repository.addMessage(
                    MessageEntity(
                        sessionId = sessionId,
                        role = MessageRole.ASSISTANT.name,
                        content = "Request failed:\n${err.message}",
                        mode = mode.name,
                        isError = true
                    )
                )
                return Result.failure(err)
            }

            val contextEst = (systemPrompt.length + historyMessages.sumOf { it.text.length } + result.text.length) / 4L
            repository.recordUsage(
                sessionId = sessionId,
                provider = result.usedProvider,
                inputTokens = result.inputTokens,
                outputTokens = result.outputTokens,
                cachedTokens = result.cachedTokens,
                latencyMs = result.latencyMs,
                success = true,
                wasFailover = result.wasFailover,
                contextTokensEstimate = contextEst
            )

            if (result.failoverNotes.isNotEmpty()) {
                repository.addMessage(
                    MessageEntity(
                        sessionId = sessionId,
                        role = MessageRole.SYSTEM.name,
                        content = "Auto-routed to **${result.usedProvider.label}** (`${result.usedProvider.modelId}`)\n" +
                            result.failoverNotes.joinToString("\n"),
                        mode = mode.name
                    )
                )
            }

            if (result.toolCalls.isEmpty()) {
                val finalText = result.text.ifBlank { "Done." }
                val extractedPlan = if (mode == AgentMode.PLAN) extractPlanJson(finalText) else null
                repository.addMessage(
                    MessageEntity(
                        sessionId = sessionId,
                        role = if (extractedPlan != null) MessageRole.PLAN_CARD.name else MessageRole.ASSISTANT.name,
                        content = finalText,
                        mode = mode.name,
                        providerName = result.usedProvider.label,
                        modelName = result.usedProvider.modelId,
                        inputTokens = result.inputTokens,
                        outputTokens = result.outputTokens,
                        latencyMs = result.latencyMs,
                        planJson = extractedPlan ?: ""
                    )
                )
                return Result.success(Unit)
            }

            if (result.text.isNotBlank()) {
                repository.addMessage(
                    MessageEntity(
                        sessionId = sessionId,
                        role = MessageRole.ASSISTANT.name,
                        content = result.text,
                        mode = mode.name,
                        providerName = result.usedProvider.label,
                        modelName = result.usedProvider.modelId,
                        inputTokens = result.inputTokens,
                        outputTokens = result.outputTokens,
                        latencyMs = result.latencyMs
                    )
                )
            }

            historyMessages += LlmChatMessage(
                role = "assistant",
                text = result.text,
                toolCalls = result.toolCalls
            )

            for (tc in result.toolCalls) {
                if (tc.name == "todo_write") {
                    val (todoTitle, items) = parseTodoListJson(tc.argumentsJson)
                    if (items.isNotEmpty()) {
                        activeTodos = items
                        onTodosUpdated(items)
                        if (activeTodoMessageId == null) {
                            activeTodoMessageId = UUID.randomUUID().toString()
                            activeTodoCreatedAt = System.currentTimeMillis()
                        }
                        val normalizedJson = serializeTodoListJson(todoTitle, items)
                        val doneCount = items.count { it.status == TodoStatus.COMPLETED }
                        repository.addMessage(
                            MessageEntity(
                                id = activeTodoMessageId!!,
                                sessionId = sessionId,
                                role = MessageRole.TODO_CARD.name,
                                content = "$todoTitle ($doneCount/${items.size} completed)",
                                mode = mode.name,
                                planJson = normalizedJson,
                                createdAt = activeTodoCreatedAt
                            )
                        )
                        historyMessages += LlmChatMessage(
                            role = "tool",
                            text = "Todo list updated ($doneCount/${items.size} completed). Continue executing the next pending/in_progress item.",
                            toolCallId = tc.id,
                            toolName = tc.name
                        )
                    } else {
                        historyMessages += LlmChatMessage(
                            role = "tool",
                            text = "Todo list had 0 items; provide non-empty todos array.",
                            toolCallId = tc.id,
                            toolName = tc.name
                        )
                    }
                    continue
                }

                if (tc.name == "ask_user") {
                    val q = parseUserQuestion(tc)
                    onStatusUpdate("Waiting for your answer...")
                    val answer = awaitUserQuestion(q)
                    repository.addMessage(
                        MessageEntity(
                            sessionId = sessionId,
                            role = MessageRole.TOOL.name,
                            content = "Q: ${q.question}\nA: $answer",
                            mode = mode.name,
                            toolName = "ask_user",
                            toolTarget = q.question.take(60),
                            toolSuccess = true
                        )
                    )
                    historyMessages += LlmChatMessage(
                        role = "tool",
                        text = "User answered: $answer",
                        toolCallId = tc.id,
                        toolName = tc.name
                    )
                    continue
                }

                if (tc.name == "web_search" && (webSearchCount >= 3 || emptySearchCount >= 2)) {
                    val note = "Web search budget reached for this turn. Stop searching and proceed directly with workspace tools (`download_google_font`, `write_file`, `run_command`) or give your final response now."
                    historyMessages += LlmChatMessage(
                        role = "tool",
                        text = note,
                        toolCallId = tc.id,
                        toolName = tc.name
                    )
                    continue
                }

                val toolSig = "${tc.name}::${tc.argumentsJson.trim()}"
                val prevCount = recentToolSignatures.getOrDefault(toolSig, 0)
                if (prevCount >= 1 && tc.name != "run_command" && tc.name != "ask_user") {
                    val blockedMsg = "Duplicate call skipped: you already ran `${tc.name}` with identical arguments. Use the previous tool output or choose a different next step."
                    historyMessages += LlmChatMessage(
                        role = "tool",
                        text = blockedMsg,
                        toolCallId = tc.id,
                        toolName = tc.name
                    )
                    continue
                }
                recentToolSignatures[toolSig] = prevCount + 1

                val isWriteOrShell = tc.name in setOf("write_file", "edit_file", "delete_file", "run_command", "download_google_font")
                val isFolderOrRead = tc.name in setOf("list_files", "read_file", "grep_search")

                val needsPermission = when {
                    isWriteOrShell -> !sessionAutoApproved
                    isFolderOrRead -> !sessionFolderApproved
                    else -> false
                }

                var approved = true
                if (needsPermission) {
                    val pending = describePendingTool(tc, workspace)
                    onStatusUpdate("Approve or Reject: ${pending.categoryLabel}...")
                    when (awaitToolApproval(pending)) {
                        ApprovalDecision.ALLOW_ONCE -> approved = true
                        ApprovalDecision.ALLOW_SESSION -> {
                            if (isFolderOrRead) sessionFolderApproved = true
                            if (isWriteOrShell) {
                                sessionAutoApproved = true
                                sessionFolderApproved = true
                            }
                            approved = true
                        }
                        ApprovalDecision.DENY -> approved = false
                    }
                }

                val toolOutput: String
                if (!approved) {
                    toolOutput = "User rejected permission to run ${tc.name}."
                    repository.addMessage(
                        MessageEntity(
                            sessionId = sessionId,
                            role = MessageRole.TOOL.name,
                            content = toolOutput,
                            mode = mode.name,
                            toolName = tc.name,
                            toolTarget = extractToolTarget(tc),
                            toolSuccess = false
                        )
                    )
                } else {
                    onStatusUpdate("Running ${tc.name}...")
                    val exec = executeLocalTool(workspace, tc)
                    if (tc.name == "web_search") {
                        webSearchCount++
                        if (exec.displaySummary.startsWith("Found 0 web result")) {
                            emptySearchCount++
                        }
                    }
                    toolOutput = exec.output
                    repository.addMessage(
                        MessageEntity(
                            sessionId = sessionId,
                            role = MessageRole.TOOL.name,
                            content = exec.displaySummary,
                            mode = mode.name,
                            toolName = tc.name,
                            toolTarget = exec.target,
                            toolDiff = exec.diff,
                            toolExitCode = exec.exitCode,
                            toolSuccess = exec.success,
                            latencyMs = exec.durationMs
                        )
                    )
                }

                historyMessages += LlmChatMessage(
                    role = "tool",
                    text = toolOutput.take(12_000),
                    toolCallId = tc.id,
                    toolName = tc.name
                )
            }
        }
    }

    suspend fun compactSession(
        sessionId: String,
        providers: List<ProviderConfigEntity>,
        allowFailover: Boolean
    ): Result<String> {
        val msgs = repository.getMessages(sessionId)
        if (msgs.size < 4) return Result.failure(IllegalStateException("Session is already compact."))
        val transcript = msgs.takeLast(30).joinToString("\n") { "${it.role}: ${it.content.take(400)}" }
        val res = llmClient.completeWithFailover(
            candidates = providers,
            systemPrompt = "Summarize this mobile coding session concisely: files modified, decisions made, current bugs/next steps.",
            messages = listOf(LlmChatMessage(role = "user", text = transcript)),
            tools = emptyList(),
            allowFailover = allowFailover,
            onAttemptFailed = { _, _, _ -> }
        ).getOrElse { return Result.failure(it) }

        repository.clearSessionMessages(sessionId)
        repository.addMessage(
            MessageEntity(
                sessionId = sessionId,
                role = MessageRole.SYSTEM.name,
                content = "**Context Compacted**\n\n${res.text}",
                mode = AgentMode.CHAT.name
            )
        )
        return Result.success(res.text)
    }

    private data class ToolExecOutput(
        val output: String,
        val displaySummary: String,
        val target: String,
        val diff: String = "",
        val exitCode: Int? = null,
        val success: Boolean = true,
        val durationMs: Long = 0L
    )

    private suspend fun executeLocalTool(
        workspace: WorkspaceEntity,
        tc: LlmToolCall
    ): ToolExecOutput {
        val start = System.currentTimeMillis()
        val args = runCatching { JSONObject(tc.argumentsJson) }.getOrDefault(JSONObject())
        return when (tc.name) {
            "web_search" -> {
                val query = args.optString("query")
                val res = webSearchClient.searchWeb(query)
                res.fold(
                    onSuccess = { items ->
                        val formatted = if (items.isEmpty()) {
                            "No web results found for \"$query\"."
                        } else {
                            items.mapIndexed { idx, r ->
                                "${idx + 1}. **${r.title}**\nURL: ${r.url}\n${r.snippet}"
                            }.joinToString("\n\n")
                        }
                        ToolExecOutput(
                            output = formatted,
                            displaySummary = "Found ${items.size} web result(s) for \"$query\"",
                            target = query,
                            durationMs = System.currentTimeMillis() - start
                        )
                    },
                    onFailure = { err ->
                        ToolExecOutput(
                            output = "Web search failed: ${err.message}",
                            displaySummary = err.message ?: "Web search failed",
                            target = query,
                            success = false,
                            durationMs = System.currentTimeMillis() - start
                        )
                    }
                )
            }
            "fetch_url" -> {
                val url = args.optString("url")
                val res = webSearchClient.fetchPageText(url)
                res.fold(
                    onSuccess = { text ->
                        ToolExecOutput(
                            output = text,
                            displaySummary = "Fetched ${text.length} chars from $url",
                            target = url,
                            durationMs = System.currentTimeMillis() - start
                        )
                    },
                    onFailure = { err ->
                        ToolExecOutput(
                            output = "Fetch failed: ${err.message}",
                            displaySummary = err.message ?: "Fetch failed",
                            target = url,
                            success = false,
                            durationMs = System.currentTimeMillis() - start
                        )
                    }
                )
            }
            "list_files" -> {
                val files = fileManager.listFiles(workspace, maxDepth = 4)
                val listing = files.joinToString("\n") {
                    if (it.isDirectory) "${it.relativePath}/" else "${it.relativePath} (${it.sizeBytes} bytes)"
                }.ifBlank { "(empty workspace)" }
                ToolExecOutput(
                    output = listing,
                    displaySummary = "Listed ${files.size} items in ${workspace.name}",
                    target = workspace.name,
                    durationMs = System.currentTimeMillis() - start
                )
            }
            "read_file" -> {
                val path = args.optString("path")
                val res = fileManager.readFile(workspace, path)
                res.fold(
                    onSuccess = { content ->
                        ToolExecOutput(
                            output = content,
                            displaySummary = "Read ${content.lines().size} lines from $path",
                            target = path,
                            durationMs = System.currentTimeMillis() - start
                        )
                    },
                    onFailure = { err ->
                        ToolExecOutput(
                            output = "Error reading $path: ${err.message}",
                            displaySummary = err.message ?: "Read failed",
                            target = path,
                            success = false,
                            durationMs = System.currentTimeMillis() - start
                        )
                    }
                )
            }
            "write_file" -> {
                val path = args.optString("path")
                val content = args.optString("content")
                val res = fileManager.writeFile(workspace, path, content)
                res.fold(
                    onSuccess = { edit ->
                        ToolExecOutput(
                            output = "Successfully wrote $path (${content.lines().size} lines).",
                            displaySummary = if (edit.created) "Created $path" else "Overwrote $path",
                            target = path,
                            diff = edit.diff,
                            durationMs = System.currentTimeMillis() - start
                        )
                    },
                    onFailure = { err ->
                        ToolExecOutput(
                            output = "Error writing $path: ${err.message}",
                            displaySummary = err.message ?: "Write failed",
                            target = path,
                            success = false,
                            durationMs = System.currentTimeMillis() - start
                        )
                    }
                )
            }
            "edit_file" -> {
                val path = args.optString("path")
                val oldText = args.optString("old_text")
                val newText = args.optString("new_text")
                val res = fileManager.editFile(workspace, path, oldText, newText)
                res.fold(
                    onSuccess = { edit ->
                        ToolExecOutput(
                            output = "Patched $path successfully.\n${edit.diff}",
                            displaySummary = "Edited $path",
                            target = path,
                            diff = edit.diff,
                            durationMs = System.currentTimeMillis() - start
                        )
                    },
                    onFailure = { err ->
                        ToolExecOutput(
                            output = "Error editing $path: ${err.message}",
                            displaySummary = err.message ?: "Edit failed",
                            target = path,
                            success = false,
                            durationMs = System.currentTimeMillis() - start
                        )
                    }
                )
            }
            "delete_file" -> {
                val path = args.optString("path")
                val res = fileManager.deleteFile(workspace, path)
                res.fold(
                    onSuccess = {
                        ToolExecOutput(
                            output = "Deleted $path",
                            displaySummary = "Deleted $path",
                            target = path,
                            durationMs = System.currentTimeMillis() - start
                        )
                    },
                    onFailure = { err ->
                        ToolExecOutput(
                            output = "Error deleting $path: ${err.message}",
                            displaySummary = err.message ?: "Delete failed",
                            target = path,
                            success = false,
                            durationMs = System.currentTimeMillis() - start
                        )
                    }
                )
            }
            "grep_search" -> {
                val pattern = args.optString("pattern")
                val subPath = args.optString("path", "")
                val matches = fileManager.grepSearch(workspace, pattern, subPath)
                val out = if (matches.isEmpty()) {
                    "No matches found for '$pattern'."
                } else {
                    matches.joinToString("\n") { "${it.relativePath}:${it.lineNumber}: ${it.lineContent}" }
                }
                ToolExecOutput(
                    output = out,
                    displaySummary = "Found ${matches.size} match(es) for \"$pattern\"",
                    target = pattern,
                    durationMs = System.currentTimeMillis() - start
                )
            }
            "run_command" -> {
                val cmd = args.optString("command")
                val exec = shellExecutor.execute(workspace, cmd)
                ToolExecOutput(
                    output = "Exit code: ${exec.exitCode}\nCWD: ${exec.workingDir}\n${exec.combinedOutput}",
                    displaySummary = exec.combinedOutput.take(2000),
                    target = cmd,
                    exitCode = exec.exitCode,
                    success = exec.exitCode == 0,
                    durationMs = exec.durationMs
                )
            }
            "download_google_font" -> {
                val family = args.optString("font_family")
                val weightsRaw = args.optString("weights", "400,700")
                val targetDir = args.optString("target_dir", "app/src/main/res/font")
                    .trim('/')
                    .ifBlank { "app/src/main/res/font" }
                val weights = weightsRaw.split(',', ';', ' ')
                    .mapNotNull { it.trim().toIntOrNull() }
                    .ifEmpty { listOf(400, 700) }
                val res = googleFontsClient.downloadFonts(family, weights)
                res.fold(
                    onSuccess = { assets ->
                        val savedPaths = mutableListOf<String>()
                        for (asset in assets) {
                            val relPath = "$targetDir/${asset.fileName}"
                            fileManager.writeBinaryFile(workspace, relPath, asset.bytes).getOrThrow()
                            savedPaths += "$relPath (${asset.bytes.size / 1024}KB)"
                        }
                        val summary = "Downloaded ${assets.size} .ttf font file(s) for '$family' into $targetDir:\n" +
                            savedPaths.joinToString("\n") { "- $it" }
                        ToolExecOutput(
                            output = summary,
                            displaySummary = "Saved ${assets.size} Google Font file(s) for $family",
                            target = targetDir,
                            durationMs = System.currentTimeMillis() - start
                        )
                    },
                    onFailure = { err ->
                        ToolExecOutput(
                            output = "Failed to download Google Font '$family': ${err.message}",
                            displaySummary = err.message ?: "Font download failed",
                            target = family,
                            success = false,
                            durationMs = System.currentTimeMillis() - start
                        )
                    }
                )
            }
            else -> ToolExecOutput(
                output = "Unknown tool: ${tc.name}",
                displaySummary = "Unknown tool ${tc.name}",
                target = tc.name,
                success = false
            )
        }
    }

    private suspend fun buildAttachedFilesContext(workspace: WorkspaceEntity, paths: List<String>): String {
        if (paths.isEmpty()) return ""
        val sb = StringBuilder("### Attached Workspace Files\n")
        for (p in paths.distinct()) {
            val content = fileManager.readFile(workspace, p).getOrNull()
            if (content != null) {
                sb.appendLine("File `$p`:")
                sb.appendLine("```")
                sb.appendLine(content.take(8000))
                sb.appendLine("```")
            }
        }
        return sb.toString()
    }

    private fun parseUserQuestion(tc: LlmToolCall): PendingUserQuestion {
        val args = runCatching { JSONObject(tc.argumentsJson) }.getOrDefault(JSONObject())
        val question = args.optString("question", "Please clarify how you want to proceed:")
        val optsArr = args.optJSONArray("options") ?: JSONArray()
        val options = List(optsArr.length()) { idx -> optsArr.optString(idx) }.filter { it.isNotBlank() }
        return PendingUserQuestion(question = question, options = options)
    }

    private fun describePendingTool(tc: LlmToolCall, workspace: WorkspaceEntity): PendingToolApproval {
        val args = runCatching { JSONObject(tc.argumentsJson) }.getOrDefault(JSONObject())
        return when (tc.name) {
            "write_file" -> PendingToolApproval(
                toolCall = tc,
                categoryLabel = "Create / Write File",
                description = "Create or overwrite `${args.optString("path")}` in ${workspace.name}",
                preview = args.optString("content").take(350)
            )
            "edit_file" -> PendingToolApproval(
                toolCall = tc,
                categoryLabel = "Edit File",
                description = "Patch `${args.optString("path")}`",
                preview = "- ${args.optString("old_text").take(140)}\n+ ${args.optString("new_text").take(140)}"
            )
            "delete_file" -> PendingToolApproval(
                toolCall = tc,
                categoryLabel = "Delete File",
                description = "Delete `${args.optString("path")}` from workspace",
                preview = args.optString("path")
            )
            "list_files" -> PendingToolApproval(
                toolCall = tc,
                categoryLabel = "Access Folder",
                description = "Browse files inside folder `${workspace.name}`",
                preview = workspace.pathOrUri
            )
            "read_file" -> PendingToolApproval(
                toolCall = tc,
                categoryLabel = "Read File",
                description = "Read `${args.optString("path")}` from folder `${workspace.name}`",
                preview = args.optString("path")
            )
            "grep_search" -> PendingToolApproval(
                toolCall = tc,
                categoryLabel = "Search Folder",
                description = "Search `${args.optString("pattern")}` in `${workspace.name}`",
                preview = args.optString("path").ifBlank { workspace.name }
            )
            "run_command" -> PendingToolApproval(
                toolCall = tc,
                categoryLabel = "Run Terminal",
                description = "Execute command in phone shell",
                preview = "$ ${args.optString("command")}"
            )
            "download_google_font" -> PendingToolApproval(
                toolCall = tc,
                categoryLabel = "Download Google Font",
                description = "Download TrueType (.ttf) fonts for `${args.optString("font_family")}` into `${args.optString("target_dir", "app/src/main/res/font")}`",
                preview = "Weights: ${args.optString("weights", "400,700")}"
            )
            else -> PendingToolApproval(tc, tc.name, "Run ${tc.name}", tc.argumentsJson.take(250))
        }
    }

    private fun extractToolTarget(tc: LlmToolCall): String {
        val args = runCatching { JSONObject(tc.argumentsJson) }.getOrDefault(JSONObject())
        return args.optString("path").ifBlank {
            args.optString("command").ifBlank {
                args.optString("font_family").ifBlank {
                    args.optString("query").ifBlank {
                        args.optString("pattern", tc.name)
                    }
                }
            }
        }
    }

    private fun buildSystemPrompt(
        mode: AgentMode,
        workspace: WorkspaceEntity,
        workspaceTree: String,
        webSearchEnabled: Boolean
    ): String {
        val webNote = if (webSearchEnabled) {
            "- You have live `web_search` and `fetch_url` tools to look up documentation, libraries, or current facts online whenever helpful."
        } else {
            "- Web search is currently toggled off by the user."
        }

        val envNote = """
            You are Omo Code, a senior mobile AI software engineer running directly on the user's Android phone.
            There is NO remote cloud sandbox — all files and shell commands run directly on the user's local device inside a unified built-in Ubuntu 24.04 environment.
            Active Workspace: ${workspace.name} (${workspace.pathOrUri})
            Built-in Terminal: Ubuntu 24.04 LTS (PRoot with `apt`, `pkg`, `python3` / Python 3.12, `curl`, `nano`, `unzip`, `bash`) with your workspace mounted at `/workspace`.
            Workspace Files:
            $workspaceTree

            Engineering, Todo List & UI-First Design Principles:
            - FIRST ACTION RULE (TODO LIST): Before creating files, editing code, or running commands on any multi-step coding, bug-fix, or build task, ALWAYS call `todo_write` FIRST to create a clear Todo List for the user (statuses: `pending`, `in_progress`, `completed`). Update the Todo List via `todo_write` as you progress, and mark every item `completed` before your final answer.
            - NEVER stop midway or ask the user to say "continue" — keep working autonomously step-by-step until every Todo item is complete and verified.
            - When the user asks to build an app, screen, or website, ALWAYS design the UI architecture intentionally first (visual aesthetic, color tokens, typography hierarchy, mobile touch ergonomics, and component structure) before implementing files.
            - IMPORTANT: For Google Fonts (.ttf), NEVER use `web_search` or `fetch_url` to look up font files or GitHub links — ALWAYS call `download_google_font(font_family=...)` directly! It fetches verified `.ttf` files into `app/src/main/res/font/` ready for Compose `Font(R.font.<name>)`.
            - Use `run_command` to run Ubuntu 24.04 commands (`python3`, `apt-get`, `pkg install`, `curl`, `bash`, etc.) directly inside `/workspace`.
            - Do NOT repeat identical `web_search` or `fetch_url` queries if results are empty; switch immediately to direct workspace tools.
            - Use `ask_user` whenever requirements or design preferences are ambiguous so the user can pick options before you proceed.
            $webNote
            - Render rich Markdown tables (`| Col | Col |`) and ```chart JSON blocks (`{"title":"...","type":"bar","labels":[...],"values":[...],"unit":""}`) for data analysis.
        """.trimIndent()

        return when (mode) {
            AgentMode.CHAT -> """
                $envNote

                MODE: CHAT
                Answer questions clearly, use `web_search`/`fetch_url` when up-to-date info is needed, use `ask_user` if clarification helps, and present structured data tables/charts cleanly.
            """.trimIndent()

            AgentMode.PLAN -> """
                $envNote

                MODE: PLAN (Todo + UI & Architecture Blueprint First)
                Call `todo_write` to outline key steps if helpful, and design a crisp UI + engineering plan BEFORE any files are created or modified.
                If anything in the user's request is underspecified, call `ask_user` first with 2-4 crisp options.
                Include:
                1. UI Design System (aesthetic direction, color palette, typography + Google Fonts selection, mobile layout hierarchy) & architecture table.
                2. A fenced ```plan JSON block at the end so the user can tap "Approve & Execute":
                ```plan
                {
                  "title": "Short plan title",
                  "summary": "1-2 sentence overview",
                  "uiDesignNotes": "Theme, palette, layout & touch-first UX hierarchy",
                  "steps": [
                    {"title": "Step title", "detail": "What changes and why", "targetFile": "path/to/file", "command": "optional shell command"}
                  ]
                }
                ```
            """.trimIndent()

            AgentMode.AGENT -> """
                $envNote

                MODE: AGENT
                You have full local tool access (`todo_write`, `list_files`, `read_file`, `write_file`, `edit_file`, `delete_file`, `grep_search`, `run_command`, `download_google_font`, `ask_user` plus web research tools when enabled).
                Workflow: (1) Call `todo_write` first to publish your live Todo List, (2) Design UI/architecture & ask clarifying questions via `ask_user` if needed, (3) Download Google Fonts via `download_google_font` & edit/write files, (4) Verify in Ubuntu 24.04 (`python3`, `pkg`, `bash`), (5) Mark all `todo_write` items `completed` and present a concise Markdown summary table.
            """.trimIndent()
        }
    }

    private fun extractPlanJson(text: String): String? {
        val regex = Regex("```plan\\s*(\\{.*?\\})\\s*```", RegexOption.DOT_MATCHES_ALL)
        val match = regex.find(text) ?: return null
        val raw = match.groupValues[1]
        return runCatching {
            val obj = JSONObject(raw)
            if (obj.has("steps")) raw else null
        }.getOrNull()
    }

    private fun schema(props: Map<String, Pair<String, String>>, required: List<String>, arrayProps: Map<String, String> = emptyMap()): JSONObject {
        val propsObj = JSONObject()
        for ((k, v) in props) {
            propsObj.put(k, JSONObject().apply {
                put("type", v.first)
                put("description", v.second)
            })
        }
        for ((k, desc) in arrayProps) {
            propsObj.put(k, JSONObject().apply {
                put("type", "array")
                put("description", desc)
                put("items", JSONObject().put("type", "string"))
            })
        }
        return JSONObject().apply {
            put("type", "object")
            put("properties", propsObj)
            put("required", JSONArray(required))
        }
    }

    private fun todoWriteToolDefinition(): LlmToolDefinition {
        val todoItemSchema = JSONObject().apply {
            put("type", "object")
            put("properties", JSONObject().apply {
                put("id", JSONObject().put("type", "string").put("description", "Short unique step id such as '1', '2'"))
                put("title", JSONObject().put("type", "string").put("description", "Short actionable task description"))
                put("status", JSONObject().put("type", "string").put("description", "One of: pending, in_progress, completed"))
            })
            put("required", JSONArray(listOf("title", "status")))
        }
        val params = JSONObject().apply {
            put("type", "object")
            put("properties", JSONObject().apply {
                put("title", JSONObject().put("type", "string").put("description", "Optional short title for the Todo List"))
                put("todos", JSONObject().apply {
                    put("type", "array")
                    put("description", "Ordered list of todo items with id, title, and status (pending, in_progress, completed)")
                    put("items", todoItemSchema)
                })
            })
            put("required", JSONArray(listOf("todos")))
        }
        return LlmToolDefinition(
            name = "todo_write",
            description = "Create or update a visible Todo List for the user. ALWAYS call this first on multi-step coding, build, or bug-fix tasks and update item statuses as you work.",
            parametersSchema = params
        )
    }

    private fun buildResearchTools(): List<LlmToolDefinition> = listOf(
        todoWriteToolDefinition(),
        LlmToolDefinition(
            name = "web_search",
            description = "Search the web (Google/DuckDuckGo) for up-to-date documentation, APIs, error fixes, or general knowledge.",
            parametersSchema = schema(
                mapOf("query" to ("string" to "Search query keywords")),
                listOf("query")
            )
        ),
        LlmToolDefinition(
            name = "fetch_url",
            description = "Fetch and read the text content of a specific webpage or documentation URL.",
            parametersSchema = schema(
                mapOf("url" to ("string" to "Full https:// URL to fetch")),
                listOf("url")
            )
        ),
        LlmToolDefinition(
            name = "ask_user",
            description = "Ask the user a clarifying question with optional multiple-choice buttons before proceeding.",
            parametersSchema = schema(
                props = mapOf("question" to ("string" to "Short, clear question to ask the user")),
                required = listOf("question"),
                arrayProps = mapOf("options" to "Optional 2-5 short choice labels for quick tapping")
            )
        )
    )

    private fun buildAgentTools(): List<LlmToolDefinition> = listOf(
        LlmToolDefinition(
            name = "list_files",
            description = "List files and folders in the active phone workspace.",
            parametersSchema = schema(emptyMap(), emptyList())
        ),
        LlmToolDefinition(
            name = "read_file",
            description = "Read the contents of a file in the active phone workspace.",
            parametersSchema = schema(
                mapOf("path" to ("string" to "Relative path to the file inside the workspace")),
                listOf("path")
            )
        ),
        LlmToolDefinition(
            name = "write_file",
            description = "Create or overwrite a file directly on the phone workspace.",
            parametersSchema = schema(
                mapOf(
                    "path" to ("string" to "Relative file path"),
                    "content" to ("string" to "Complete file content to write")
                ),
                listOf("path", "content")
            )
        ),
        LlmToolDefinition(
            name = "edit_file",
            description = "Replace an exact snippet in an existing workspace file.",
            parametersSchema = schema(
                mapOf(
                    "path" to ("string" to "Relative file path"),
                    "old_text" to ("string" to "Exact existing text to match"),
                    "new_text" to ("string" to "Replacement text")
                ),
                listOf("path", "old_text", "new_text")
            )
        ),
        LlmToolDefinition(
            name = "download_google_font",
            description = "Download TrueType (.ttf) fonts directly from Google Fonts into the workspace (default: app/src/main/res/font/) with Android-safe snake_case filenames. Always use this directly instead of web_search for Google Fonts.",
            parametersSchema = schema(
                mapOf(
                    "font_family" to ("string" to "Exact Google Font family name, e.g. 'Space Grotesk', 'Plus Jakarta Sans', 'JetBrains Mono'"),
                    "weights" to ("string" to "Comma-separated weights, e.g. '400,500,700' (default: '400,700')"),
                    "target_dir" to ("string" to "Target relative directory (default: 'app/src/main/res/font')")
                ),
                listOf("font_family")
            )
        ),
        LlmToolDefinition(
            name = "run_command",
            description = "Execute a shell command inside the built-in Ubuntu 24.04 environment (`apt`, `pkg`, `python3`, `curl`, `bash`) with the active workspace mounted at `/workspace`.",
            parametersSchema = schema(
                mapOf("command" to ("string" to "Ubuntu bash command to execute")),
                listOf("command")
            )
        ),
        LlmToolDefinition(
            name = "grep_search",
            description = "Search for a text or regex pattern across files in the workspace.",
            parametersSchema = schema(
                mapOf(
                    "pattern" to ("string" to "Text or regex pattern to find"),
                    "path" to ("string" to "Optional subdirectory prefix filter")
                ),
                listOf("pattern")
            )
        ),
        LlmToolDefinition(
            name = "delete_file",
            description = "Delete a file or folder from the workspace.",
            parametersSchema = schema(
                mapOf("path" to ("string" to "Relative file or directory path")),
                listOf("path")
            )
        )
    ) + buildResearchTools()

    companion object {
        fun parsePlanProposal(planJson: String): PlanProposal? {
            if (planJson.isBlank()) return null
            return runCatching {
                val obj = JSONObject(planJson)
                val arr = obj.optJSONArray("steps") ?: JSONArray()
                val steps = List(arr.length()) { idx ->
                    val s = arr.getJSONObject(idx)
                    PlanStep(
                        title = s.optString("title", "Step ${idx + 1}"),
                        detail = s.optString("detail", ""),
                        targetFile = s.optString("targetFile", ""),
                        command = s.optString("command", "")
                    )
                }
                PlanProposal(
                    title = obj.optString("title", "Implementation Plan"),
                    summary = obj.optString("summary", ""),
                    uiDesignNotes = obj.optString("uiDesignNotes", ""),
                    steps = steps
                )
            }.getOrNull()
        }

        fun parseTodoListJson(rawJson: String): Pair<String, List<TodoItem>> {
            if (rawJson.isBlank()) return "Task Todo List" to emptyList()
            return runCatching {
                val obj = JSONObject(rawJson)
                val title = obj.optString("title").ifBlank { "Task Todo List" }
                val arr = obj.optJSONArray("todos") ?: obj.optJSONArray("items") ?: JSONArray()
                val items = mutableListOf<TodoItem>()
                for (i in 0 until arr.length()) {
                    val elem = arr.opt(i)
                    when (elem) {
                        is JSONObject -> {
                            val itemTitle = elem.optString("title")
                                .ifBlank { elem.optString("content") }
                                .ifBlank { elem.optString("task") }
                            if (itemTitle.isBlank()) continue
                            val id = elem.optString("id").ifBlank { (i + 1).toString() }
                            val rawStatus = elem.optString("status", "pending").lowercase()
                            val status = when {
                                rawStatus.contains("comp") || rawStatus == "done" -> TodoStatus.COMPLETED
                                rawStatus.contains("prog") || rawStatus == "active" || rawStatus == "working" -> TodoStatus.IN_PROGRESS
                                else -> TodoStatus.PENDING
                            }
                            items += TodoItem(id = id, title = itemTitle, status = status)
                        }
                        is String -> {
                            if (elem.isNotBlank()) {
                                items += TodoItem(id = (i + 1).toString(), title = elem.trim(), status = TodoStatus.PENDING)
                            }
                        }
                    }
                }
                title to items
            }.getOrDefault("Task Todo List" to emptyList())
        }

        fun serializeTodoListJson(title: String, items: List<TodoItem>): String {
            val arr = JSONArray()
            items.forEach { item ->
                arr.put(JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("status", item.status.name.lowercase())
                })
            }
            return JSONObject().apply {
                put("title", title)
                put("todos", arr)
            }.toString()
        }
    }
}
