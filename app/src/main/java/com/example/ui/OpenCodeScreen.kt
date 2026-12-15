package com.example.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.opencode.AgentOption
import com.example.opencode.ModelOption
import com.example.opencode.OpenCodeChatViewModel
import com.example.opencode.UiMessage
import com.example.runtime.IdeRuntime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenCodeScreen(
    viewModel: OpenCodeChatViewModel = viewModel()
) {
    val state by viewModel.state.collectAsState()
    val ideState by IdeRuntime.state.collectAsState()
    val listState = rememberLazyListState()
    var showModels by remember { mutableStateOf(false) }
    var showAgents by remember { mutableStateOf(false) }
    var showSetup by remember { mutableStateOf(false) }

    LaunchedEffect(state.messages.size, state.messages.lastOrNull()?.text?.length, state.busy) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "OpenCode",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = when {
                        state.serverReady -> "Connected · /workspace"
                        ideState.setupActive -> "Setting up runtime…"
                        ideState.starting -> "Starting server…"
                        else -> "Server stopped"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.serverReady) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = { viewModel.newChat() }) { Text("New") }
            TextButton(onClick = { showSetup = true }) { Text("Setup") }
        }

        if (!state.serverReady) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = when {
                            ideState.setupActive ->
                                ideState.setupMessage.ifBlank { "Ubuntu runtime install ho raha hai…" }
                            ideState.starting -> "OpenCode server start ho raha hai…"
                            else -> "OpenCode server connected nahi hai. Setup se servers start karein."
                        },
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall
                    )
                    TextButton(onClick = { showSetup = true }) { Text("Setup") }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AssistChip(
                onClick = { showModels = true },
                label = {
                    Text(
                        "Model: " + (state.selectedModel?.name ?: "default"),
                        maxLines = 1
                    )
                }
            )
            AssistChip(
                onClick = { showAgents = true },
                label = {
                    Text(
                        "Agent: " + (state.selectedAgent?.name ?: "default"),
                        maxLines = 1
                    )
                }
            )
        }

        state.error?.let { err ->
            Text(
                text = "Error: $err",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)
            )
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (state.messages.isEmpty()) {
                item {
                    Text(
                        "Active workspace /workspace me mounted hai. Message bhejo aur OpenCode kaam shuru karega.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            items(state.messages, key = { it.id }) { msg ->
                val isLastAssistant = state.busy &&
                    msg.role == "assistant" &&
                    msg.id == state.messages.lastOrNull()?.id
                MessageBubble(msg, streaming = isLastAssistant)
            }
        }

        if (state.busy && state.statusLine.isNotEmpty()) {
            Text(
                state.statusLine,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 12.dp)
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = state.input,
                onValueChange = { viewModel.updateInput(it) },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Message…") },
                maxLines = 5,
                enabled = state.serverReady
            )
            if (state.busy) {
                OutlinedButton(onClick = { viewModel.stop() }) { Text("Stop") }
            } else {
                Button(
                    onClick = { viewModel.send() },
                    enabled = state.serverReady && state.input.isNotBlank()
                ) {
                    Text("Send")
                }
            }
        }
    }

    if (showModels) {
        PickerDialog(
            title = "Model (naye chat par apply hoga)",
            options = listOf<Pair<String, ModelOption?>>("Default" to null) +
                state.models.map { it.name to (it as ModelOption?) },
            selectedLabel = state.selectedModel?.name ?: "Default",
            onDismiss = { showModels = false },
            onPick = {
                viewModel.selectModel(it)
                showModels = false
            }
        )
    }

    if (showAgents) {
        PickerDialog(
            title = "Agent (naye chat par apply hoga)",
            options = listOf<Pair<String, AgentOption?>>("Default" to null) +
                state.agents.map { it.name to (it as AgentOption?) },
            selectedLabel = state.selectedAgent?.name ?: "Default",
            onDismiss = { showAgents = false },
            onPick = {
                viewModel.selectAgent(it)
                showAgents = false
            }
        )
    }

    if (showSetup) {
        IdeSetupSheet(onDismiss = { showSetup = false })
    }
}

@Composable
private fun <T> PickerDialog(
    title: String,
    options: List<Pair<String, T?>>,
    selectedLabel: String,
    onDismiss: () -> Unit,
    onPick: (T?) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 400.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                options.forEach { (label, value) ->
                    val selected = label == selectedLabel
                    Text(
                        text = (if (selected) "✓ " else "   ") + label,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(value) }
                            .padding(vertical = 12.dp),
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun MessageBubble(msg: UiMessage, streaming: Boolean) {
    val isUser = msg.role == "user"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            color = if (isUser) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(0.94f)
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (!isUser && msg.reasoning.isNotBlank()) {
                    Text(
                        msg.reasoning,
                        style = MaterialTheme.typography.bodySmall,
                        fontStyle = FontStyle.Italic,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                    )
                }
                if (!isUser && msg.tools.isNotEmpty()) {
                    Text(
                        msg.tools.joinToString("\n") { "🔧 $it" },
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                val shownText = when {
                    streaming && msg.text.isNotEmpty() -> msg.text + " ▍"
                    streaming && msg.text.isEmpty() -> "…"
                    else -> msg.text
                }
                if (shownText.isNotEmpty()) {
                    SelectionContainer {
                        Text(shownText, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                msg.error?.let {
                    Text(
                        "Error: $it",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}
