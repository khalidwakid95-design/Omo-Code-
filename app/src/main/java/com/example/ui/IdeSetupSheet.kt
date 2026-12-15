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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.runtime.IdeRuntime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IdeSetupSheet(onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        IdeSetupContent()
    }
}

@Composable
fun IdeSetupContent() {
    val context = LocalContext.current
    val state by IdeRuntime.state.collectAsState()
    var config by remember { mutableStateOf(IdeRuntime.opencodeConfig()) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "OpenCode + VS Code Runtime",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )

        Card(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("Status", fontWeight = FontWeight.Bold)
                Text(
                    "Ubuntu 24.04 rootfs: " +
                        (if (state.rootfsInstalled) "installed ✓" else "not installed ✗")
                )
                Text(
                    "OpenCode server (127.0.0.1:${IdeRuntime.OPENCODE_PORT}): " +
                        (if (state.openCodeRunning) "running ✓" else "stopped")
                )
                Text(
                    "VS Code / code-server (127.0.0.1:${IdeRuntime.CODE_SERVER_PORT}): " +
                        (if (state.codeServerRunning) "running ✓" else "stopped")
                )
                Text(
                    "Workspace: " +
                        (state.workspaceHostPath ?: "active Omo Code workspace") +
                        " → ${IdeRuntime.WORKSPACE_GUEST}",
                    style = MaterialTheme.typography.bodySmall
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
        } else if (!state.rootfsInstalled) {
            Text(
                "Pehli baar runtime (~600 MB download, extract ke baad ~2 GB storage) install hoga. " +
                    "Rootfs me Node 24, OpenCode aur code-server pehle se hain.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = { IdeRuntime.startService(context) },
                enabled = !state.starting,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Download Runtime & Start Servers")
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { IdeRuntime.startService(context) },
                    enabled = !state.starting &&
                        !(state.openCodeRunning && state.codeServerRunning),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        if (state.openCodeRunning && state.codeServerRunning) "Running"
                        else "Start Servers"
                    )
                }
                OutlinedButton(
                    onClick = { IdeRuntime.stopService(context) },
                    enabled = state.openCodeRunning || state.codeServerRunning || state.starting,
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
}
