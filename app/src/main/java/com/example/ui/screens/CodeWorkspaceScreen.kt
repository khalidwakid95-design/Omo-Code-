package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.NorthWest
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.llm.FetchedModelInfo
import com.example.data.llm.TodoStatus
import com.example.data.local.AgentMode
import com.example.data.local.AppPreferences
import com.example.data.local.MessageEntity
import com.example.data.local.MessageRole
import com.example.data.local.ProviderConfigEntity
import com.example.data.local.ProviderType
import com.example.data.local.SessionEntity
import com.example.data.local.WorkspaceEntity
import com.example.data.workspace.WorkspaceFileItem
import com.example.domain.AgentOrchestrator
import com.example.opencode.ModelOption
import com.example.opencode.OpenCodeUiState
import com.example.runtime.IdeRuntimeState
import com.example.ui.AgentUiStatus
import com.example.ui.AppDestination
import com.example.ui.components.PlanProposalCard
import com.example.ui.components.RichMarkdownContent
import com.example.ui.components.TodoListCard
import com.example.ui.components.ToolCallCard
import com.example.ui.theme.CyanAgent
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RoseError
import com.example.ui.theme.TerracottaPrimary
import com.example.ui.theme.VioletPlan
import com.example.ui.PocketCodeViewModel
import kotlin.math.cos
import kotlin.math.sin

private data class SlashCommandOption(val cmd: String, val desc: String)

private val SLASH_COMMANDS = listOf(
    SlashCommandOption("/agent", "Switch to autonomous Agent mode"),
    SlashCommandOption("/plan", "Switch to Plan mode before coding"),
    SlashCommandOption("/chat", "Switch to Chat Q&A mode"),
    SlashCommandOption("/tree", "Show local workspace file tree"),
    SlashCommandOption("/status", "Show session, tokens & provider status"),
    SlashCommandOption("/compact", "Summarize & compact session context"),
    SlashCommandOption("/terminal", "Open built-in Ubuntu 24.04 terminal"),
    SlashCommandOption("/providers", "Manage API keys, models & usage analytics"),
    SlashCommandOption("/clear", "Clear messages in current session")
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CodeWorkspaceScreen(
    session: SessionEntity?,
    workspace: WorkspaceEntity?,
    messages: List<MessageEntity>,
    providers: List<ProviderConfigEntity>,
    workspaceFiles: List<WorkspaceFileItem>,
    attachedFiles: List<String>,
    agentStatus: AgentUiStatus,
    preferences: AppPreferences,
    fetchedModelsByType: Map<String, List<FetchedModelInfo>>,
    isFetchingModels: Boolean,
    onSetMode: (AgentMode) -> Unit,
    onSendPrompt: (String) -> Unit,
    onStopAgent: () -> Unit,
    onResolveApproval: (AgentOrchestrator.ApprovalDecision) -> Unit,
    onSubmitUserQuestion: (String) -> Unit,
    onToggleWebSearch: () -> Unit,
    onToggleFreeModelMode: (Boolean) -> Unit,
    onFetchModels: (ProviderType, String, String, ((FetchedModelInfo) -> Unit)?) -> Unit,
    onSwitchProviderModel: (ProviderConfigEntity, FetchedModelInfo) -> Unit,
    onApprovePlan: (String, String) -> Unit,
    onUndoFile: (String) -> Unit,
    onToggleAttachFile: (String) -> Unit,
    onSelectProvider: (ProviderConfigEntity) -> Unit,
    onLinkSafFolder: () -> Unit,
    onSaveCodeBlock: (String, String) -> Unit,
    onRunCodeBlock: (String) -> Unit,
    onShowToast: (String) -> Unit,
    openCodeState: OpenCodeUiState,
    ideState: IdeRuntimeState,
    onFetchOpenCodeModels: () -> Unit,
    onSelectOpenCodeModel: (ModelOption?) -> Unit,
    onStartRuntime: () -> Unit,
    onOpenSetup: () -> Unit,
    onOpenKiloCli: () -> Unit,
    onNavigate: (AppDestination) -> Unit,
    viewModel: PocketCodeViewModel
) {
    var inputText by rememberSaveable { mutableStateOf("") }
    var showSlashMenu by remember { mutableStateOf(false) }
    var showFilePicker by remember { mutableStateOf(false) }
    var showProviderPicker by remember { mutableStateOf(false) }
    var showModeDropdown by remember { mutableStateOf(false) }
    val isImeVisible = WindowInsets.isImeVisible

    val listState = rememberLazyListState()
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    val currentMode = remember(session?.mode) {
        runCatching { AgentMode.valueOf(session?.mode ?: AgentMode.AGENT.name) }.getOrDefault(AgentMode.AGENT)
    }
    val enabledProviders = remember(providers) { providers.filter { it.isEnabled } }
    val activeProvider = remember(enabledProviders, session?.activeProviderId) {
        enabledProviders.firstOrNull { it.id == session?.activeProviderId } ?: enabledProviders.firstOrNull()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Scrollable Content Area (Hero Welcome or Active Conversation Stream)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (messages.isEmpty()) {
                OmoCodeHeroEmptyState(
                    onPromptClick = { prompt ->
                        if (enabledProviders.isEmpty() && openCodeState.selectedModel == null) {
                            onShowToast("Chat me model select karein (OpenCode ya API key)")
                            showProviderPicker = true
                        } else {
                            onSendPrompt(prompt)
                        }
                    }
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(messages, key = { it.id }) { msg ->
                        MessageStreamItem(
                            message = msg,
                            onApprovePlan = onApprovePlan,
                            onUndoFile = onUndoFile,
                            onSaveCodeBlock = onSaveCodeBlock,
                            onRunCodeBlock = { cmd ->
                                onRunCodeBlock(cmd)
                                onNavigate(AppDestination.TERMINAL)
                            },
                            onCopied = onShowToast,
                            agentStatus = agentStatus,
                            viewModel = viewModel
                        )
                    }
                }
            }
        }

        // Live Agent Progress Strip
        AnimatedVisibility(visible = agentStatus.isRunning) {
            Column(modifier = Modifier.fillMaxWidth()) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = TerracottaPrimary
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = TerracottaPrimary
                    )
                    val doneTodos = agentStatus.todos.count { it.status == TodoStatus.COMPLETED }
                    val todoSuffix = if (agentStatus.todos.isNotEmpty()) {
                        " · Todo $doneTodos/${agentStatus.todos.size}"
                    } else ""
                    Text(
                        text = (agentStatus.statusText.ifBlank { "Working on device..." }) + todoSuffix,
                        style = MaterialTheme.typography.labelMedium,
                        color = TerracottaPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "STOP",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = RoseError,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onStopAgent() }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }

        // Interactive Claude Code Tool Permission Prompt (Approve / Approve All / Reject)
        agentStatus.pendingApproval?.let { pending ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, TerracottaPrimary),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .testTag("tool_approval_card")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Shield,
                            contentDescription = null,
                            tint = TerracottaPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Permission Required",
                            style = MaterialTheme.typography.titleSmall,
                            color = TerracottaPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = TerracottaPrimary.copy(alpha = 0.16f)
                        ) {
                            Text(
                                text = pending.categoryLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = TerracottaPrimary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Text(text = pending.description, style = MaterialTheme.typography.bodyMedium)
                    if (pending.preview.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLowest
                        ) {
                            Text(
                                text = pending.preview,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(8.dp)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onResolveApproval(AgentOrchestrator.ApprovalDecision.DENY) },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = RoseError),
                            border = BorderStroke(1.dp, RoseError.copy(alpha = 0.6f)),
                            modifier = Modifier.weight(1f).testTag("reject_tool_button"),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                        ) { Text("Reject", maxLines = 1) }
                        OutlinedButton(
                            onClick = { onResolveApproval(AgentOrchestrator.ApprovalDecision.ALLOW_ONCE) },
                            modifier = Modifier.weight(1f).testTag("approve_tool_button"),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                        ) { Text("Approve", maxLines = 1) }
                        Button(
                            onClick = { onResolveApproval(AgentOrchestrator.ApprovalDecision.ALLOW_SESSION) },
                            modifier = Modifier.weight(1.25f).testTag("approve_all_tool_button"),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                        ) { Text("Approve All", maxLines = 1) }
                    }
                }
            }
        }

        // Interactive AI Clarifying Question Card (ask_user tool)
        agentStatus.pendingQuestion?.let { pendingQ ->
            var customReply by remember(pendingQ.question) { mutableStateOf("") }
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, CyanAgent),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .testTag("user_question_card")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.HelpOutline,
                            contentDescription = null,
                            tint = CyanAgent,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Omo Code Question",
                            style = MaterialTheme.typography.titleSmall,
                            color = CyanAgent
                        )
                    }
                    Text(
                        text = pendingQ.question,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (pendingQ.options.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            pendingQ.options.forEach { option ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(1.dp, CyanAgent.copy(alpha = 0.45f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { onSubmitUserQuestion(option) }
                                ) {
                                    Text(
                                        text = option,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                    )
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = customReply,
                            onValueChange = { customReply = it },
                            placeholder = { Text("Or type your answer...") },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { onSubmitUserQuestion(customReply) },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("user_question_reply_button")
                        ) {
                            Text("Reply")
                        }
                    }
                }
            }
        }

        // Slash Command Palette
        AnimatedVisibility(visible = showSlashMenu || inputText.startsWith("/")) {
            val query = if (inputText.startsWith("/")) inputText.lowercase() else "/"
            val filtered = SLASH_COMMANDS.filter { it.cmd.startsWith(query) || query == "/" }
            if (filtered.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .heightIn(max = 190.dp)
                ) {
                    LazyColumn {
                        items(filtered) { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showSlashMenu = false
                                        inputText = ""
                                        onSendPrompt(item.cmd)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = item.cmd,
                                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFontFamily),
                                    color = TerracottaPrimary
                                )
                                Text(
                                    text = item.desc,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
            }
        }

        // Attached @Files Chips
        AnimatedVisibility(visible = attachedFiles.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                attachedFiles.forEach { path ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = CyanContainer,
                        modifier = Modifier.clickable { onToggleAttachFile(path) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "@$path",
                                style = MaterialTheme.typography.labelSmall,
                                color = CyanAgent
                            )
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Remove attachment",
                                tint = CyanAgent,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }
        }

        // Reference-Styled Bottom Composer Card + Project Path Dock
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .padding(top = 4.dp, bottom = if (isImeVisible) 6.dp else 10.dp),
            verticalArrangement = Arrangement.spacedBy(if (isImeVisible) 6.dp else 10.dp)
        ) {
            // Outer Rounded Composer Card
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(if (isImeVisible) 10.dp else 12.dp),
                    verticalArrangement = Arrangement.spacedBy(if (isImeVisible) 8.dp else 10.dp)
                ) {
                    // Inner Text Input Box
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(
                                min = if (isImeVisible) 48.dp else 66.dp,
                                max = if (isImeVisible) 110.dp else 140.dp
                            )
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = if (isImeVisible) 10.dp else 12.dp)
                        ) {
                            if (inputText.isEmpty()) {
                                Text(
                                    text = "Message Omo Code...",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            BasicTextField(
                                value = inputText,
                                onValueChange = { inputText = it },
                                textStyle = MaterialTheme.typography.bodyLarge.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(TerracottaPrimary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("prompt_input")
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // Action Row: +, Paperclip, Globe, and Circular Send Button
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable { showSlashMenu = !showSlashMenu }
                                .testTag("slash_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Add,
                                contentDescription = "Slash commands",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(21.dp)
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable { showFilePicker = true }
                                .testTag("attach_file_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AttachFile,
                                contentDescription = "Attach workspace files",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        Surface(
                            shape = CircleShape,
                            color = if (preferences.webSearchEnabled) CyanContainer else Color.Transparent,
                            border = if (preferences.webSearchEnabled) BorderStroke(1.dp, CyanAgent.copy(alpha = 0.6f)) else null,
                            modifier = Modifier
                                .height(38.dp)
                                .clip(CircleShape)
                                .clickable { onToggleWebSearch() }
                                .testTag("web_search_toggle_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Language,
                                    contentDescription = "Toggle Google & Web Search",
                                    tint = if (preferences.webSearchEnabled) CyanAgent else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(19.dp)
                                )
                                if (preferences.webSearchEnabled) {
                                    Text(
                                        text = "Web",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = CyanAgent
                                    )
                                }
                            }
                        }

                        Surface(
                            shape = CircleShape,
                            color = Color.Transparent,
                            modifier = Modifier
                                .height(38.dp)
                                .clip(CircleShape)
                                .clickable { onOpenKiloCli() }
                                .testTag("kilocli_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Code,
                                    contentDescription = "Open VS Code",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(19.dp)
                                )
                                Text(
                                    text = "VS Code",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Spacer(Modifier.weight(1f))

                        val canSend = inputText.isNotBlank()
                        Surface(
                            shape = CircleShape,
                            color = when {
                                agentStatus.isRunning -> RoseError
                                canSend -> TerracottaPrimary
                                else -> MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable {
                                    if (agentStatus.isRunning) {
                                        onStopAgent()
                                    } else if (canSend) {
                                        val prompt = inputText
                                        inputText = ""
                                        showSlashMenu = false
                                        onSendPrompt(prompt)
                                    }
                                }
                                .testTag("send_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (agentStatus.isRunning) Icons.Outlined.Stop else Icons.Outlined.ArrowUpward,
                                    contentDescription = if (agentStatus.isRunning) "Stop" else "Send",
                                    tint = if (canSend || agentStatus.isRunning) MaterialTheme.colorScheme.onPrimary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    // Bottom Dual Pill Selectors: [ ❖ Agent ⌄ ] [ Claude Sonnet ⌄ ]
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Left Pill: Mode Selector (Agent / Plan / Chat)
                        Box(modifier = Modifier.weight(1f)) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { showModeDropdown = true }
                                    .testTag("mode_selector_pill")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    val modeTint = when (currentMode) {
                                        AgentMode.AGENT -> MaterialTheme.colorScheme.onSurface
                                        AgentMode.PLAN -> VioletPlan
                                        AgentMode.CHAT -> TerracottaPrimary
                                    }
                                    Text(
                                        text = "❖",
                                        fontSize = 13.sp,
                                        color = modeTint
                                    )
                                    Text(
                                        text = currentMode.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Icon(
                                        imageVector = Icons.Outlined.KeyboardArrowDown,
                                        contentDescription = "Select mode",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = showModeDropdown,
                                onDismissRequest = { showModeDropdown = false }
                            ) {
                                AgentMode.entries.forEach { mode ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(mode.label, style = MaterialTheme.typography.titleSmall)
                                                Text(
                                                    mode.shortDesc,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        },
                                        onClick = {
                                            onSetMode(mode)
                                            showModeDropdown = false
                                        }
                                    )
                                }
                            }
                        }

                        // Right Pill: Model / Provider Selector
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { showProviderPicker = true }
                                .testTag("provider_selector_chip")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                val modelLabel = openCodeState.selectedModel?.let {
                                    "OC · ${it.name}"
                                } ?: activeProvider?.let {
                                    formatFriendlyModelName(it.modelId)
                                } ?: "Select Model"
                                Text(
                                    text = modelLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Icon(
                                    imageVector = Icons.Outlined.KeyboardArrowDown,
                                    contentDescription = "Select model",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Bottom Project Path Dock Card (collapsed while keyboard is open to keep composer spacious)
            AnimatedVisibility(visible = !isImeVisible) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Folder,
                            contentDescription = null,
                            tint = TerracottaPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Project path",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = workspace?.let {
                                    if (it.isSafTree) "${it.name} (Phone Folder)" else it.pathOrUri
                                } ?: "No project selected",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = onLinkSafFolder,
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("select_folder_button")
                        ) {
                            Text(
                                text = "Select folder",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }

    // @ File Context Picker Modal
    if (showFilePicker) {
        ModalBottomSheet(onDismissRequest = { showFilePicker = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Attach Workspace Files", style = MaterialTheme.typography.titleMedium)
                val fileItems = workspaceFiles.filter { !it.isDirectory }
                if (fileItems.isEmpty()) {
                    Text(
                        "No files in workspace yet. Create files in Changes or ask Agent Mode to generate them.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(fileItems) { item ->
                            val isAttached = item.relativePath in attachedFiles
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (isAttached) CyanContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onToggleAttachFile(item.relativePath) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = item.relativePath,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (isAttached) CyanAgent else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = if (isAttached) "Attached" else "${item.sizeBytes}B",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
                Button(
                    onClick = { showFilePicker = false },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Done") }
            }
        }
    }

    // Unified Chat Model Picker: OpenCode (OpenCode/VS Code runtime) + Omo providers
    if (showProviderPicker) {
        val activeType = activeProvider?.let {
            runCatching { ProviderType.valueOf(it.providerType) }.getOrNull()
        }
        val activeFetched = activeType?.let { fetchedModelsByType[it.name] }.orEmpty()

        LaunchedEffect(showProviderPicker, activeProvider?.id) {
            if (activeProvider != null && activeType != null && activeFetched.isEmpty()) {
                onFetchModels(activeType, activeProvider.baseUrl, activeProvider.apiKey, null)
            }
        }
        LaunchedEffect(showProviderPicker, openCodeState.serverReady) {
            if (showProviderPicker && openCodeState.serverReady &&
                openCodeState.models.isEmpty() && !openCodeState.loadingModels
            ) {
                onFetchOpenCodeModels()
            }
        }

        ModalBottomSheet(onDismissRequest = { showProviderPicker = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Select Model", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = {
                        showProviderPicker = false
                        onNavigate(AppDestination.PROVIDERS)
                    }) { Text("Keys & Usage") }
                }

                // OpenCode models from the built-in OpenCode runtime
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(
                        1.dp,
                        if (openCodeState.selectedModel != null) TerracottaPrimary
                        else MaterialTheme.colorScheme.outlineVariant
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "OpenCode (Runtime)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = when {
                                        !ideState.rootfsInstalled -> "Runtime not installed"
                                        ideState.setupActive -> "Installing runtime…"
                                        ideState.starting -> "Starting server…"
                                        openCodeState.serverReady -> "Connected · ${openCodeState.models.size} model(s)"
                                        else -> "Server stopped"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (openCodeState.serverReady) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (openCodeState.serverReady) {
                                TextButton(
                                    onClick = { onFetchOpenCodeModels() },
                                    enabled = !openCodeState.loadingModels
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }

                        // Search
                        var searchQuery by remember { mutableStateOf("") }
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = {
                                searchQuery = it
                                viewModel.setOpenCodeSearchQuery(it)
                            },
                            singleLine = true,
                            label = { Text("Search models…") },
                            modifier = Modifier.fillMaxWidth()
                        )

                        // Free models only toggle
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val freeOnly = preferences.freeModelMode
                            Switch(
                                checked = freeOnly,
                                onCheckedChange = { checked ->
                                    viewModel.setFreeModelMode(checked)
                                }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Free models only",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    "Show only kilo-auto/free and other free models",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        // Effort level selector
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Effort Level",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    "How much model should think before answering",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            androidx.compose.material3.DropdownMenu(
                                expanded = true,
                                onDismissRequest = {}
                            ) {
                                listOf("low", "medium", "high").forEach { level ->
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = { Text(level.capitalize()) },
                                        onClick = {
                                            viewModel.setEffortLevel(level)
                                        }
                                    )
                                }
                            }
                        }

                        val filteredModels = viewModel.getFilteredOpenCodeModels(preferences.freeModelMode)
                        if (filteredModels.isEmpty()) {
                            Text(
                                "No models found",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            filteredModels.forEach { model ->
                                val isSelected = openCodeState.selectedModel?.let {
                                    it.id == model.id && it.providerID == model.providerID
                                } == true
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isSelected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceContainerLowest,
                                    border = BorderStroke(
                                        1.dp,
                                        if (isSelected) TerracottaPrimary
                                        else MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            onSelectOpenCodeModel(model)
                                            showProviderPicker = false
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                model.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                "${model.providerID} · ${model.id}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (isSelected) {
                                            Text(
                                                "✓ Selected",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = TerracottaPrimary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        TextButton(
                            onClick = {
                                showProviderPicker = false
                                onOpenSetup()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("OpenCode config / setup") }
                    }
                }

                when {
                    !ideState.rootfsInstalled -> {
                                Text(
                                    "OpenCode aur VS Code download nahi hue. Settings me runtime install karein.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Button(
                                    onClick = {
                                        showProviderPicker = false
                                        onOpenSetup()
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Download in Settings")
                                }
                            }

                            ideState.setupActive || ideState.starting -> {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                Text(
                                    ideState.setupMessage.ifBlank {
                                        if (ideState.starting) "OpenCode server start ho raha hai…"
                                        else "Runtime install ho raha hai…"
                                    },
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }

                            !openCodeState.serverReady -> {
                                Text(
                                    "OpenCode server band hai. Start karke models load karein.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Button(
                                    onClick = { onStartRuntime() },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Start OpenCode Server")
                                }
                            }

                            else -> {
                                openCodeState.error?.let { err ->
                                    Text(
                                        "Error: $err",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                                if (openCodeState.loadingModels) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp
                                        )
                                        Text(
                                            "Models load ho rahe hain…",
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                } else if (openCodeState.models.isEmpty()) {
                                    Text(
                                        "Koi model nahi mila. opencode.json me provider/model config karein.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(
                                            onClick = { onFetchOpenCodeModels() },
                                            modifier = Modifier.weight(1f)
                                        ) { Text("Refresh") }
                                        OutlinedButton(
                                            onClick = {
                                                showProviderPicker = false
                                                onOpenSetup()
                                            },
                                            modifier = Modifier.weight(1f)
                                        ) { Text("OpenCode Setup") }
                                    }
                                } else {
                                    openCodeState.models.forEach { model ->
                                        val isSelected = openCodeState.selectedModel?.let {
                                            it.id == model.id && it.providerID == model.providerID
                                        } == true
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer
                                            else MaterialTheme.colorScheme.surfaceContainerLowest,
                                            border = BorderStroke(
                                                1.dp,
                                                if (isSelected) TerracottaPrimary
                                                else MaterialTheme.colorScheme.outlineVariant
                                            ),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable {
                                                    onSelectOpenCodeModel(model)
                                                    showProviderPicker = false
                                                }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        model.name,
                                                        style = MaterialTheme.typography.titleSmall,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        "${model.providerID} · ${model.id}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                if (isSelected) {
                                                    Text(
                                                        "✓ Selected",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = TerracottaPrimary
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    TextButton(
                                        onClick = {
                                            showProviderPicker = false
                                            onOpenSetup()
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("OpenCode config / setup")
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    "Omo Code API Keys & Models",
                    style = MaterialTheme.typography.labelMedium,
                    color = CyanAgent
                )

                // Free Model Mode Toggle right in Model Picker
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (preferences.freeModelMode) EmeraldSuccess.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, if (preferences.freeModelMode) EmeraldSuccess else MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            tint = if (preferences.freeModelMode) EmeraldSuccess else TerracottaPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Free Model Mode", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Auto-pick best free model per provider",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = preferences.freeModelMode,
                            onCheckedChange = onToggleFreeModelMode
                        )
                    }
                }

                // Configured Keys
                if (enabledProviders.isEmpty()) {
                    OutlinedButton(
                        onClick = {
                            showProviderPicker = false
                            onNavigate(AppDestination.PROVIDERS)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Add API Key / Provider")
                    }
                }
                enabledProviders.forEach { p ->
                    val selected = p.id == activeProvider?.id && openCodeState.selectedModel == null
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, if (selected) TerracottaPrimary else MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelectOpenCodeModel(null)
                                onSelectProvider(p)
                                showProviderPicker = false
                            }
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(p.label, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${p.providerType} · ${p.modelId}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Live Fetched Models for Active Provider
                if (activeProvider != null && activeType != null) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Models from ${activeType.displayName} API",
                            style = MaterialTheme.typography.labelMedium,
                            color = CyanAgent,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = {
                                onFetchModels(activeType, activeProvider.baseUrl, activeProvider.apiKey, null)
                            },
                            enabled = !isFetchingModels,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            if (isFetchingModels) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                            }
                            Spacer(Modifier.width(4.dp))
                            Text("Fetch", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (activeFetched.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            activeFetched.take(35).forEach { m ->
                                val isCurrent = openCodeState.selectedModel == null && m.id == activeProvider.modelId
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (isCurrent) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(
                                        1.dp,
                                        if (isCurrent) TerracottaPrimary else if (m.isFree) EmeraldSuccess.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            onSwitchProviderModel(activeProvider, m)
                                            showProviderPicker = false
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Text(
                                            text = m.id.substringAfterLast('/'),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (isCurrent) TerracottaPrimary else MaterialTheme.colorScheme.onSurface
                                        )
                                        if (m.isFree) {
                                            Text(
                                                text = "FREE",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = EmeraldSuccess
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OmoCodeHeroEmptyState(
    onPromptClick: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        // Warm Terracotta Claude-inspired Spark / Asterisk Emblem
        OmoSparkAsterisk(
            color = TerracottaPrimary,
            modifier = Modifier.size(34.dp)
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = "Omo Code",
            style = MaterialTheme.typography.headlineMedium.copy(
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold
            ),
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "What would you like to work on?",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.85f),
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Explore your codebase, research and build with AI.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(22.dp))

        val suggestions = listOf(
            "Explore my project" to "Explore my workspace files, summarize the project structure in a clean table, and inspect any code or scripts present.",
            "Find and fix bugs" to "Inspect all files in my workspace, check for bugs or edge cases, and fix them directly on my device.",
            "Build an Android application" to "Create a structured plan and starter implementation in my workspace for a new app, with a data analysis summary table."
        )

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            suggestions.forEach { (label, fullPrompt) ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onPromptClick(fullPrompt) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.Outlined.NorthWest,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OmoSparkAsterisk(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = size.minDimension * 0.42f
        val stroke = size.minDimension * 0.11f
        for (i in 0 until 8) {
            val angle = Math.toRadians((i * 45.0) - 90.0)
            val ex = cx + (r * cos(angle)).toFloat()
            val ey = cy + (r * sin(angle)).toFloat()
            drawLine(
                color = color,
                start = Offset(cx, cy),
                end = Offset(ex, ey),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
        }
    }
}

private fun formatFriendlyModelName(modelId: String): String {
    val clean = modelId.substringAfterLast('/')
    return when {
        clean.contains("sonnet", ignoreCase = true) -> "Claude Sonnet"
        clean.contains("haiku", ignoreCase = true) -> "Claude Haiku"
        clean.contains("opus", ignoreCase = true) -> "Claude Opus"
        clean.contains("gemini-2.5-pro", ignoreCase = true) -> "Gemini 2.5 Pro"
        clean.contains("gemini-2.5-flash", ignoreCase = true) -> "Gemini 2.5 Flash"
        clean.contains("gpt-4o", ignoreCase = true) -> "GPT-4o"
        clean.contains("deepseek", ignoreCase = true) -> "DeepSeek"
        clean.contains("qwen", ignoreCase = true) -> "Qwen Local"
        else -> clean.take(18)
    }
}

@Composable
private fun MessageStreamItem(
    message: MessageEntity,
    onApprovePlan: (String, String) -> Unit,
    onUndoFile: (String) -> Unit,
    onSaveCodeBlock: (String, String) -> Unit,
    onRunCodeBlock: (String) -> Unit,
    onCopied: (String) -> Unit,
    agentStatus: AgentUiStatus,
    viewModel: PocketCodeViewModel
) {
    val role = runCatching { MessageRole.valueOf(message.role) }.getOrDefault(MessageRole.ASSISTANT)
    when (role) {
        MessageRole.USER -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    border = BorderStroke(1.dp, TerracottaPrimary.copy(alpha = 0.4f)),
                    modifier = Modifier.widthIn(max = 340.dp)
                ) {
                    Text(
                        text = message.content,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }
        }

        MessageRole.TOOL -> {
            ToolCallCard(message = message, onUndoFile = onUndoFile)
        }

        MessageRole.TODO_CARD -> {
            TodoListCard(
                todoJson = message.planJson,
                fallbackText = message.content
            )
        }

        MessageRole.PLAN_CARD -> {
            val cleanedBody = remember(message.content) {
                message.content.replace(Regex("```plan\\s*\\{.*?\\}\\s*```", RegexOption.DOT_MATCHES_ALL), "").trim()
            }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, VioletPlan.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AssistantMetaHeader(
                        message,
                        isThinking = agentStatus.isRunning,
                        effortLevel = viewModel.getEffortLevel()
                    )
                    PlanProposalCard(
                        planJson = message.planJson,
                        markdownBody = cleanedBody,
                        onSaveCodeBlock = onSaveCodeBlock,
                        onRunCodeBlock = onRunCodeBlock,
                        onCopied = onCopied,
                        onApproveAndExecute = onApprovePlan
                    )
                }
            }
        }

        MessageRole.SYSTEM -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(modifier = Modifier.padding(12.dp)) {
                    RichMarkdownContent(
                        markdown = message.content,
                        onSaveCodeBlock = onSaveCodeBlock,
                        onRunCodeBlock = onRunCodeBlock,
                        onCopied = onCopied
                    )
                }
            }
        }

        MessageRole.ASSISTANT -> {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    1.dp,
                    if (message.isError) RoseError.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AssistantMetaHeader(
                        message,
                        isThinking = agentStatus.isRunning,
                        effortLevel = viewModel.getEffortLevel()
                    )
                    RichMarkdownContent(
                        markdown = message.content,
                        onSaveCodeBlock = onSaveCodeBlock,
                        onRunCodeBlock = onRunCodeBlock,
                        onCopied = onCopied
                    )
                }
            }
        }
    }
}

@Composable
private fun AssistantMetaHeader(message: MessageEntity, isThinking: Boolean = false, effortLevel: String = "") {
    if (message.providerName.isBlank() && message.inputTokens == 0) return
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = if (isThinking) Icons.Outlined.Lightbulb else Icons.Outlined.Terminal,
            contentDescription = null,
            tint = if (isThinking) EmeraldSuccess else TerracottaPrimary,
            modifier = Modifier.size(14.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "${message.providerName} · ${message.modelName}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (effortLevel.isNotBlank()) {
                Text(
                    text = "Effort: $effortLevel${if (isThinking) " · Thinking…" else ""}",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = if (isThinking) EmeraldSuccess else MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (isThinking) {
                Text(
                    text = "Thinking…",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = EmeraldSuccess
                )
            }
        }
        if (message.inputTokens + message.outputTokens > 0) {
            Text(
                text = "${message.inputTokens + message.outputTokens} tok · ${message.latencyMs}ms",
                style = MaterialTheme.typography.labelSmall,
                color = EmeraldSuccess
            )
        }
    }
}
