package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.example.data.local.AppPreferences
import com.example.ui.IdeSetupContent

@Composable
fun SettingsScreen(
    preferences: AppPreferences,
    onToggleDarkTheme: (Boolean) -> Unit,
    onToggleWebSearch: (Boolean) -> Unit,
    onToggleAutoApprove: (Boolean) -> Unit,
    onToggleAskFolder: (Boolean) -> Unit,
    onToggleMultiKeyFailover: (Boolean) -> Unit,
    onToggleFreeModelMode: (Boolean) -> Unit,
    onToggleFreeFallback: (Boolean) -> Unit,
    onKiloKeySaved: (String) -> Unit,
    onActivateKiloFree: () -> Unit,
    onInstallKiloCli: () -> Unit,
    onRunKiloCommand: (String) -> Unit,
    onOpenKiloCli: () -> Unit
) {
    val context = LocalContext.current
    var cliCommand by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            "Settings",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )

        // ---------- Appearance ----------
        SettingsSection(title = "Appearance") {
            SettingsToggle(
                title = "Dark theme",
                subtitle = "Warm charcoal studio. Off par light theme.",
                checked = preferences.darkTheme,
                onCheckedChange = onToggleDarkTheme
            )
        }

        // ---------- Free AI ----------
        SettingsSection(title = "Free AI (no login required)") {
            Text(
                "Kilo Gateway ka anonymous free tier — bina provider login, bina API key. " +
                    "Default model: kilo-auto/free (200 requests/hour per IP).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Kilo Free provider", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Status: enabled · model kilo-auto/free",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(onClick = onActivateKiloFree) { Text("Use now") }
            }
            SettingsToggle(
                title = "Auto fallback on OpenCode free limit",
                subtitle = "OpenCode ka free quota khatam ho to same prompt Kilo Free par retry hota hai.",
                checked = preferences.freeAiAutoFallback,
                onCheckedChange = onToggleFreeFallback
            )
            KiloKeyField(
                initialKey = preferences.kiloApiKey,
                onSave = onKiloKeySaved
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        try {
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("https://app.kilo.ai/signup")
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        } catch (_: Exception) {
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Browser Signup") }
                OutlinedButton(
                    onClick = {
                        try {
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("https://app.kilo.ai")
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        } catch (_: Exception) {
                        }
                    }
                ) { Text("Kilo Website") }
            }
        }

        // ---------- Kilo Code CLI ----------
        SettingsSection(title = "Kilo Code CLI (bina VS Code)") {
            Text(
                "Kilo Code CLI ek lightweight coding assistant hai jo free models deta hai. " +
                    "VS Code ki zaroorat nahi — CLI seedha terminal se chalta hai.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onInstallKiloCli,
                    modifier = Modifier.weight(1f)
                ) { Text("Install Kilo CLI") }
                Button(
                    onClick = onOpenKiloCli,
                    modifier = Modifier.weight(1f)
                ) { Text("Open CLI") }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = cliCommand,
                    onValueChange = { cliCommand = it },
                    singleLine = true,
                    label = { Text("kilo <args>") },
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        if (cliCommand.isNotBlank()) {
                            onRunKiloCommand(cliCommand.trim())
                            cliCommand = ""
                        }
                    }
                ) { Text("Run") }
            }
        }

        // ---------- Agent behaviour ----------
        SettingsSection(title = "Agent behaviour") {
            SettingsToggle(
                title = "Free Model Mode",
                subtitle = "Har provider ka best free model auto-select karein.",
                checked = preferences.freeModelMode,
                onCheckedChange = onToggleFreeModelMode
            )
            SettingsToggle(
                title = "Google / Web search tool",
                subtitle = "AI coding se pehle live web search kar sakta hai.",
                checked = preferences.webSearchEnabled,
                onCheckedChange = onToggleWebSearch
            )
            SettingsToggle(
                title = "Ask folder & file read permission",
                subtitle = "Folder/file access par Approve / Reject prompt.",
                checked = preferences.askFolderAccessPermission,
                onCheckedChange = onToggleAskFolder
            )
            SettingsToggle(
                title = "Auto-approve all agent tools",
                subtitle = "File writes aur shell commands ke prompts skip karein.",
                checked = preferences.autoApproveTools,
                onCheckedChange = onToggleAutoApprove
            )
            SettingsToggle(
                title = "Multi-key pooling & failover",
                subtitle = "Rate limit / quota par agla key ya provider auto try karein.",
                checked = preferences.multiKeyFailover,
                onCheckedChange = onToggleMultiKeyFailover
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // ---------- Runtime ----------
        IdeSetupContent(
            showTitle = true,
            scrollable = false,
            horizontalPadding = 0.dp,
            bottomPadding = 0.dp,
            onOpenKiloCli = onOpenKiloCli
        )
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            content()
        }
    }
}

@Composable
private fun SettingsToggle(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun KiloKeyField(initialKey: String, onSave: (String) -> Unit) {
    var key by remember(initialKey) { mutableStateOf(initialKey) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedTextField(
            value = key,
            onValueChange = { key = it },
            label = { Text("Optional Kilo API key") },
            singleLine = true,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = { onSave(key) }) { Text("Save") }
    }
}
