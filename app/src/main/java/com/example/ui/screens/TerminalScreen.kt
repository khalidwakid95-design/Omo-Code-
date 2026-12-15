package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.TerminalHistoryEntity
import com.example.data.local.WorkspaceEntity
import com.example.data.workspace.UbuntuSetupPhase
import com.example.data.workspace.UbuntuSetupState
import com.example.ui.components.copyToClipboard
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.CyanAgent
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RoseError
import com.example.ui.theme.TerracottaPrimary

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TerminalScreen(
    workspace: WorkspaceEntity?,
    history: List<TerminalHistoryEntity>,
    liveOutput: String,
    currentCwd: String,
    isRunning: Boolean,
    ubuntuSetupState: UbuntuSetupState = UbuntuSetupState(),
    onRunCommand: (String) -> Unit,
    onCancelCommand: () -> Unit,
    onClearTerminal: () -> Unit,
    onResetUbuntu: () -> Unit,
    onResumeUbuntuSetup: () -> Unit = {},
    onPauseUbuntuSetup: () -> Unit = {},
    onShowToast: (String) -> Unit
) {
    val context = LocalContext.current
    var cmdInput by rememberSaveable { mutableStateOf("") }
    var historyCursor by remember { mutableIntStateOf(-1) }
    var showUbuntuInfoSheet by remember { mutableStateOf(false) }
    val isImeVisible = WindowInsets.isImeVisible

    val hasLiveStream = (isRunning || ubuntuSetupState.isSettingUp) && liveOutput.isNotBlank()
    val listState = rememberLazyListState()
    LaunchedEffect(history.size, liveOutput.length, hasLiveStream) {
        val totalItems = history.size + if (hasLiveStream) 1 else 0
        if (totalItems > 0) {
            listState.animateScrollToItem(totalItems - 1)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Unified Built-in Ubuntu 24.04 Terminal Header
        Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Terminal,
                        contentDescription = null,
                        tint = EmeraldSuccess,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Ubuntu 24.04 · Terminal",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "${workspace?.name ?: "workspace"} · ${currentCwd.ifBlank { "/workspace" }}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = { showUbuntuInfoSheet = true },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = "Ubuntu environment details",
                            tint = EmeraldSuccess,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "Ubuntu 24.04",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    IconButton(onClick = onClearTerminal) {
                        Icon(Icons.Outlined.DeleteSweep, contentDescription = "Clear terminal")
                    }
                }

                if (isRunning || ubuntuSetupState.isSettingUp) {
                    val frac = ubuntuSetupState.progressFraction
                    if (ubuntuSetupState.isSettingUp && frac != null && !isRunning) {
                        LinearProgressIndicator(
                            progress = { frac },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp),
                            color = EmeraldSuccess
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = EmeraldSuccess
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }

        AnimatedVisibility(
            visible = ubuntuSetupState.isSettingUp || ubuntuSetupState.phase == UbuntuSetupPhase.PAUSED_OR_FAILED
        ) {
            val isPaused = !ubuntuSetupState.isSettingUp && ubuntuSetupState.phase == UbuntuSetupPhase.PAUSED_OR_FAILED
            Surface(
                color = if (isPaused) AmberWarn.copy(alpha = 0.12f) else EmeraldSuccess.copy(alpha = 0.10f),
                border = BorderStroke(
                    1.dp,
                    if (isPaused) AmberWarn.copy(alpha = 0.45f) else EmeraldSuccess.copy(alpha = 0.4f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (isPaused) Icons.Outlined.ErrorOutline else Icons.Outlined.Terminal,
                            contentDescription = null,
                            tint = if (isPaused) AmberWarn else EmeraldSuccess,
                            modifier = Modifier.size(18.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    isPaused -> "Ubuntu 24.04 Download Paused"
                                    ubuntuSetupState.phase == UbuntuSetupPhase.EXTRACTING -> "Extracting Ubuntu 24.04 Rootfs..."
                                    ubuntuSetupState.phase == UbuntuSetupPhase.INSTALLING_TOOLS -> "Installing Python 3, curl, nano, unzip..."
                                    ubuntuSetupState.hasPartialDownload -> "Downloading / Resuming Ubuntu 24.04..."
                                    else -> "Downloading Ubuntu 24.04 Environment..."
                                },
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = ubuntuSetupState.statusMessage.ifBlank {
                                    "First-time setup runs automatically and resumes from the exact spot if interrupted."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (isPaused) {
                            Button(
                                onClick = onResumeUbuntuSetup,
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.testTag("ubuntu_resume_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.PlayArrow,
                                    contentDescription = "Resume download",
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Resume", style = MaterialTheme.typography.labelLarge)
                            }
                        } else {
                            OutlinedButton(
                                onClick = onPauseUbuntuSetup,
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier.testTag("ubuntu_pause_button")
                            ) {
                                Text("Pause", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }

                    val barFrac = ubuntuSetupState.progressFraction
                    if (barFrac != null) {
                        LinearProgressIndicator(
                            progress = { barFrac },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = if (isPaused) AmberWarn else EmeraldSuccess
                        )
                    } else if (ubuntuSetupState.isSettingUp) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = EmeraldSuccess
                        )
                    }
                }
            }
        }

        // Terminal Output Buffer
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color(0xFF07090D))
        ) {
            if (history.isEmpty() && !isRunning && !ubuntuSetupState.isSettingUp &&
                ubuntuSetupState.phase != UbuntuSetupPhase.PAUSED_OR_FAILED && liveOutput.isBlank()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Terminal,
                        contentDescription = null,
                        tint = EmeraldSuccess.copy(alpha = 0.85f),
                        modifier = Modifier.size(40.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Ubuntu 24.04 Built-in Terminal",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color(0xFFE6EDF3)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Includes apt, pkg, python3 (3.12), curl, nano, and unzip natively inside Omo Code — zero external apps or setup needed. Your project is mounted at /workspace.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF93A1B5),
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val starters = listOf("python3 --version", "pkg update", "apt --version", "sysinfo", "ls -la")
                        starters.forEach { starter ->
                            OutlinedButton(
                                onClick = { onRunCommand(starter) },
                                border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.5f)),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = "$ $starter",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.sp,
                                    color = EmeraldSuccess
                                )
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(history, key = { it.id }) { entry ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF0D1117))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "$ ${entry.command}",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = EmeraldSuccess,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "exit ${entry.exitCode} · ${entry.durationMs}ms",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 10.sp,
                                    color = if (entry.exitCode == 0) Color(0xFF93A1B5) else RoseError
                                )
                                IconButton(
                                    onClick = {
                                        copyToClipboard(context, entry.output)
                                        onShowToast("Output copied")
                                    },
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.ContentCopy,
                                        contentDescription = "Copy output",
                                        tint = Color(0xFF93A1B5),
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                            Box(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                                Text(
                                    text = entry.output,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp,
                                    color = Color(0xFFE6EDF3)
                                )
                            }
                        }
                    }

                    if (hasLiveStream) {
                        item(key = "live_stream") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF0D1117))
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (ubuntuSetupState.isSettingUp && !isRunning) "UBUNTU SETUP..." else "RUNNING IN UBUNTU...",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (ubuntuSetupState.isSettingUp && !isRunning) EmeraldSuccess else AmberWarn,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = if (ubuntuSetupState.isSettingUp && !isRunning) "Pause" else "Ctrl+C",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 11.sp,
                                        color = RoseError,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable {
                                                if (ubuntuSetupState.isSettingUp && !isRunning) {
                                                    onPauseUbuntuSetup()
                                                } else {
                                                    onCancelCommand()
                                                }
                                            }
                                            .padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                                Box(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                                    Text(
                                        text = liveOutput.trimEnd(),
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 11.5.sp,
                                        lineHeight = 16.sp,
                                        color = Color(0xFFE6EDF3)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Quick Commands & Touch Accessory Bar
        Surface(color = MaterialTheme.colorScheme.surface) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = if (isImeVisible) 4.dp else 6.dp),
                verticalArrangement = Arrangement.spacedBy(if (isImeVisible) 4.dp else 6.dp)
            ) {
                val quickCmds = listOf("pkg update", "python3 --version", "ls -la", "tree", "sysinfo", "help", "clear")
                AnimatedVisibility(visible = !isImeVisible) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        quickCmds.forEach { q ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onRunCommand(q) }
                            ) {
                                Text(
                                    text = q,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.sp,
                                    color = CyanAgent,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }

                // Touch terminal accessory keys
                val keys = listOf("~/", "/", "-", "|", ">", "&&", "--", "Ctrl+C", "↑")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    keys.forEach { k ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (k == "Ctrl+C") RoseError.copy(alpha = 0.14f)
                            else MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                1.dp,
                                if (k == "Ctrl+C") RoseError.copy(alpha = 0.5f)
                                else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    when (k) {
                                        "Ctrl+C" -> onCancelCommand()
                                        "↑" -> {
                                            if (history.isNotEmpty()) {
                                                val nextIdx = if (historyCursor < 0) history.lastIndex else (historyCursor - 1).coerceAtLeast(0)
                                                historyCursor = nextIdx
                                                cmdInput = history[nextIdx].command
                                            }
                                        }
                                        else -> cmdInput += k
                                    }
                                }
                        ) {
                            Text(
                                text = k,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 12.sp,
                                color = if (k == "Ctrl+C") RoseError else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = cmdInput,
                        onValueChange = { cmdInput = it },
                        placeholder = {
                            Text(
                                if (isRunning) "send stdin to Ubuntu process..."
                                else "$ apt, pkg, python3, curl, bash..."
                            )
                        },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("terminal_input")
                    )
                    if (isRunning && cmdInput.isBlank()) {
                        Button(
                            onClick = onCancelCommand,
                            colors = ButtonDefaults.buttonColors(containerColor = RoseError),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .height(50.dp)
                                .testTag("terminal_stop_button")
                        ) {
                            Icon(Icons.Outlined.Stop, contentDescription = "Stop command", modifier = Modifier.size(18.dp))
                        }
                    } else {
                        Button(
                            onClick = {
                                if (cmdInput.isNotBlank()) {
                                    val cmd = cmdInput
                                    cmdInput = ""
                                    historyCursor = -1
                                    onRunCommand(cmd)
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .height(50.dp)
                                .testTag("terminal_run_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Run command", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }

    // Unified Ubuntu 24.04 Environment Info & Maintenance Sheet
    if (showUbuntuInfoSheet) {
        ModalBottomSheet(onDismissRequest = { showUbuntuInfoSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CheckCircle,
                        contentDescription = null,
                        tint = EmeraldSuccess
                    )
                    Column {
                        Text("Built-in Ubuntu 24.04 LTS", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Single unified Linux environment inside Omo Code",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("Pre-installed Tools", style = MaterialTheme.typography.titleSmall, color = TerracottaPrimary)
                        Text(
                            "• apt / apt-get / pkg (install packages directly: pkg install git, pkg install nodejs)\n" +
                                "• python3 (Python 3.12) + sqlite3 + openssl\n" +
                                "• curl + ca-certificates (full HTTPS support)\n" +
                                "• nano + unzip + GNU bash + coreutils\n" +
                                "• /workspace automatically synced with your active project folder",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                OutlinedButton(
                    onClick = {
                        onResetUbuntu()
                        showUbuntuInfoSheet = false
                    },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, AmberWarn.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, tint = AmberWarn, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Reset / Reinstall Ubuntu Rootfs", color = AmberWarn)
                }
            }
        }
    }
}
