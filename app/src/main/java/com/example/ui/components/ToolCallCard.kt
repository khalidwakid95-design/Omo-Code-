package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.llm.TodoStatus
import com.example.data.local.MessageEntity
import com.example.domain.AgentOrchestrator
import com.example.ui.theme.CyanAgent
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RoseContainer
import com.example.ui.theme.RoseError
import com.example.ui.theme.TerracottaPrimary

@Composable
fun ToolCallCard(
    message: MessageEntity,
    onUndoFile: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(message.toolDiff.isNotBlank() || !message.toolSuccess) }

    val toolIcon = when (message.toolName) {
        "run_command" -> Icons.Outlined.Terminal
        "write_file", "edit_file" -> Icons.Outlined.EditNote
        "read_file" -> Icons.Outlined.Description
        "delete_file" -> Icons.Outlined.DeleteOutline
        "grep_search" -> Icons.Outlined.Search
        "list_files" -> Icons.Outlined.FolderOpen
        else -> Icons.Outlined.Code
    }

    val toolLabel = when (message.toolName) {
        "run_command" -> "Bash"
        "write_file" -> "Write"
        "edit_file" -> "Edit"
        "read_file" -> "Read"
        "delete_file" -> "Delete"
        "grep_search" -> "Grep"
        "list_files" -> "Glob"
        else -> message.toolName.ifBlank { "Tool" }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            if (message.toolSuccess) MaterialTheme.colorScheme.outline else RoseError.copy(alpha = 0.6f)
        )
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = toolIcon,
                    contentDescription = toolLabel,
                    tint = if (message.toolSuccess) CyanAgent else RoseError,
                    modifier = Modifier.size(18.dp)
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Text(
                        text = toolLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = CyanAgent,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Text(
                    text = message.toolTarget.ifBlank { message.content },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (message.toolExitCode != null) {
                    Text(
                        text = "exit ${message.toolExitCode}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (message.toolExitCode == 0) EmeraldSuccess else RoseError
                    )
                } else if (message.latencyMs > 0) {
                    Text(
                        text = "${message.latencyMs}ms",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = if (message.toolSuccess) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                    contentDescription = if (message.toolSuccess) "Success" else "Failed",
                    tint = if (message.toolSuccess) EmeraldSuccess else RoseError,
                    modifier = Modifier.size(16.dp)
                )
                Icon(
                    imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (message.toolDiff.isNotBlank()) {
                        DiffViewer(diff = message.toolDiff)
                        if (message.toolName in setOf("write_file", "edit_file") && message.toolSuccess) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(onClick = { onUndoFile(message.toolTarget) }) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.Undo,
                                        contentDescription = "Undo edit",
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("Undo file change")
                                }
                            }
                        }
                    } else if (message.content.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                        ) {
                            Text(
                                text = message.content,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                color = if (message.toolSuccess) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    RoseError
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DiffViewer(diff: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .horizontalScroll(rememberScrollState())
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        for (line in diff.lines()) {
            val (bg, fg) = when {
                line.startsWith("+++") || line.startsWith("---") ->
                    Color.Transparent to MaterialTheme.colorScheme.onSurfaceVariant
                line.startsWith("+") ->
                    EmeraldContainer.copy(alpha = 0.65f) to EmeraldSuccess
                line.startsWith("-") ->
                    RoseContainer.copy(alpha = 0.65f) to RoseError
                else ->
                    Color.Transparent to MaterialTheme.colorScheme.onSurfaceVariant
            }
            Text(
                text = line,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = fg,
                modifier = Modifier
                    .background(bg)
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            )
        }
    }
}

@Composable
fun TodoListCard(
    todoJson: String,
    fallbackText: String,
    modifier: Modifier = Modifier
) {
    val (title, items) = remember(todoJson) {
        AgentOrchestrator.parseTodoListJson(todoJson)
    }
    var expanded by remember { mutableStateOf(true) }
    val doneCount = items.count { it.status == TodoStatus.COMPLETED }
    val allDone = items.isNotEmpty() && doneCount == items.size
    val progress = if (items.isEmpty()) 0f else doneCount.toFloat() / items.size.toFloat()

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("todo_list_card"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            if (allDone) EmeraldSuccess.copy(alpha = 0.65f) else TerracottaPrimary.copy(alpha = 0.55f)
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Checklist,
                    contentDescription = "Todo List",
                    tint = if (allDone) EmeraldSuccess else TerracottaPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (allDone) EmeraldContainer else MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = if (items.isEmpty()) fallbackText else "$doneCount/${items.size}",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = if (allDone) EmeraldSuccess else TerracottaPrimary,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (expanded) "Collapse todos" else "Expand todos",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }

            if (items.isNotEmpty()) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth(),
                    color = if (allDone) EmeraldSuccess else TerracottaPrimary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                )
            }

            AnimatedVisibility(visible = expanded && items.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    items.forEach { item ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            when (item.status) {
                                TodoStatus.COMPLETED -> Icon(
                                    imageVector = Icons.Outlined.CheckCircle,
                                    contentDescription = "Completed",
                                    tint = EmeraldSuccess,
                                    modifier = Modifier.size(16.dp)
                                )
                                TodoStatus.IN_PROGRESS -> CircularProgressIndicator(
                                    modifier = Modifier.size(15.dp),
                                    strokeWidth = 2.dp,
                                    color = TerracottaPrimary
                                )
                                TodoStatus.PENDING -> Icon(
                                    imageVector = Icons.Outlined.RadioButtonUnchecked,
                                    contentDescription = "Pending",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontWeight = if (item.status == TodoStatus.IN_PROGRESS) FontWeight.SemiBold else FontWeight.Normal,
                                    textDecoration = if (item.status == TodoStatus.COMPLETED) TextDecoration.LineThrough else TextDecoration.None
                                ),
                                color = when (item.status) {
                                    TodoStatus.COMPLETED -> MaterialTheme.colorScheme.onSurfaceVariant
                                    TodoStatus.IN_PROGRESS -> MaterialTheme.colorScheme.onSurface
                                    TodoStatus.PENDING -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}
