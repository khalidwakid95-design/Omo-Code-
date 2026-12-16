package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.runtime.IdeRuntime
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IdeSetupSheet(
    onDismiss: () -> Unit,
    onOpenKiloCli: (() -> Unit)? = null
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        IdeSetupContent(
            scrollable = true,
            onOpenKiloCli = onOpenKiloCli?.let { open ->
                {
                    onDismiss()
                    open()
                }
            }
        )
    }
}

@Composable
fun IdeSetupContent(
    showTitle: Boolean = true,
    scrollable: Boolean = true,
    horizontalPadding: Dp = 18.dp,
    bottomPadding: Dp = 28.dp,
    onOpenKiloCli: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by IdeRuntime.state.collectAsState()
    var config by remember { mutableStateOf(IdeRuntime.opencodeConfig()) }
    var showResetConfirm by remember { mutableStateOf(false) }

    val scrollState = rememberScrollState()
    val columnModifier = if (scrollable) {
        Modifier
            .fillMaxWidth()
            .verticalScroll(scrollState)
    } else {
        Modifier.fillMaxWidth()
    }

    Column(
        modifier = columnModifier
            .padding(horizontal = horizontalPadding)
            .padding(bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (showTitle) {
            Text(
                "OpenCode & VS Code Runtime",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        }

        // Shared Ubuntu 24.04 PRoot runtime status
        Card(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("Ubuntu 24.04 Runtime", fontWeight = FontWeight.Bold)
                Text(
                    "Rootfs: " +
                        if (state.rootfsInstalled) "installed ✓" else "not installed ✗",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "Workspace: " +
                        (state.workspaceHostPath ?: "active Omo Code workspace") +
                        " → ${IdeRuntime.WORKSPACE_GUEST}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (state.starting) {
                    Text("Starting servers…", style = MaterialTheme.typography.bodySmall)
                }
                state.lastError?.takeIf { it.isNotBlank() }?.let { err ->
                    Text(
                        "Error: $err",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        if (state.setupActive) {
            val frac = state.downloadFraction
            if (frac != null) {
                LinearProgressIndicator(
                    progress = { frac.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            Text(
                text = state.setupMessage.ifBlank { "Setting up Ubuntu runtime…" },
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedButton(
                onClick = { IdeRuntime.stopService(context) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Cancel Setup")
            }
        }

        // OpenCode component card
        Card(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("OpenCode (v2 server)", fontWeight = FontWeight.Bold)
                        Text(
                            if (state.rootfsInstalled) "Installed ✓ · chat models ke liye"
                            else "Not downloaded yet",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        if (state.openCodeRunning) "Running ✓" else "Stopped",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (state.openCodeRunning) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    "Server: 127.0.0.1:${IdeRuntime.OPENCODE_PORT} · Basic auth automatic",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!state.rootfsInstalled) {
                    Button(
                        onClick = { IdeRuntime.startService(context) },
                        enabled = !state.setupActive && !state.starting,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            when {
                                state.setupActive -> "Downloading runtime…"
                                else -> "Download & Install OpenCode"
                            }
                        )
                    }
                }
            }
        }

        // Kilo Code CLI component card
        Card(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Kilo Code CLI", fontWeight = FontWeight.Bold)
                        Text(
                            if (state.rootfsInstalled) "Installed ✓ · CLI coding assistant"
                            else "Not downloaded yet",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        if (state.kiloCliRunning) "Running ✓" else "Stopped",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (state.kiloCliRunning) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    "Server: 127.0.0.1:${IdeRuntime.KILO_CLI_PORT} · folder /workspace",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!state.rootfsInstalled) {
                    OutlinedButton(
                        onClick = { IdeRuntime.startService(context) },
                        enabled = !state.setupActive && !state.starting,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            when {
                                state.setupActive -> "Downloading runtime…"
                                else -> "Download & Install Kilo CLI"
                            }
                        )
                    }
                } else if (onOpenKiloCli != null) {
                    OutlinedButton(
                        onClick = onOpenKiloCli,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Open Kilo CLI")
                    }
                }
            }
        }

        if (!state.rootfsInstalled) {
             Text(
                "OpenCode aur Kilo Code CLI dono ek hi Ubuntu 24.04 runtime (~600 MB download, " +
                    "~2 GB extracted space) me aate hain — ek baar download dono install kar deta hai. " +
                    "Rootfs me Node 24, OpenCode v2 aur Kilo CLI pehle se hain.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { IdeRuntime.startService(context) },
                    enabled = !state.starting &&
                        !(state.openCodeRunning && state.kiloCliRunning),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        if (state.openCodeRunning && state.kiloCliRunning) "Running"
                        else "Start Servers"
                    )
                }
                OutlinedButton(
                    onClick = { IdeRuntime.stopService(context) },
                    enabled = state.openCodeRunning || state.kiloCliRunning || state.starting,
                    enabled = state.openCodeRunning || state.kiloCliRunning || state.starting,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Stop Servers")
                }
            }
            Text(
                "Active Omo Code workspace guest me /workspace par mount hota hai. " +
                    "Workspace badalne par servers restart karein.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            TextButton(
                onClick = { showResetConfirm = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Re-download / Reset Runtime Rootfs")
            }
        }

        HorizontalDivider()

        Text("OpenCode config (opencode.json)", fontWeight = FontWeight.Bold)
        Text(
            "Providers/models/auth yahan JSON me daalein. Save karne par " +
                "/root/.config/opencode/opencode.json me likha jata hai. Restart servers to apply.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(
            value = config,
            onValueChange = { config = it },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 140.dp),
            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
        )
        Button(
            onClick = {
                IdeRuntime.setOpencodeConfig(config)
                IdeRuntime.appendLog("setup", "Saved opencode.json config from setup")
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Save Config")
        }

        HorizontalDivider()

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Logs", fontWeight = FontWeight.Bold)
            TextButton(onClick = { IdeRuntime.clearLogs() }) { Text("Clear") }
        }
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = if (state.logs.isEmpty()) "(no logs yet)"
                else state.logs.takeLast(100).joinToString("\n"),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                modifier = Modifier.padding(8.dp)
            )
        }
        Spacer(Modifier.height(8.dp))
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("Reset runtime rootfs?") },
            text = {
                Text(
                    "Downloaded Ubuntu runtime (OpenCode + VS Code) delete ho jayega aur " +
                        "next start par ~592 MB dobara download hoga. Aapka workspace/code safe rahega."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showResetConfirm = false
                    scope.launch { IdeRuntime.resetRuntime() }
                }) { Text("Reset & Re-download") }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text("Cancel") }
            }
        )
    }
}
