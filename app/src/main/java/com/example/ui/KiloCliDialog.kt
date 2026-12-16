package com.example.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.verticalArrangement
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.runtime.IdeRuntime

/**
 * Kilo Code CLI opens as a full-screen overlay from Chat/Settings.
 * Instead of a heavy WebView editor, it shows CLI status and offers
 * browser redirect for Kilo signup/login (Kilo Code style).
 */
@Composable
fun KiloCliDialog(onClose: () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        KiloCliScreen(onClose = onClose)
    }
}

@Composable
fun KiloCliScreen(onClose: () -> Unit = {}) {
    val context = LocalContext.current
    val state by IdeRuntime.state.collectAsState()
    var showBrowser by remember { mutableStateOf(false) }
    var cliCommand by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Kilo Code CLI",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = when {
                        state.kiloCliRunning -> "Running · 127.0.0.1:${IdeRuntime.KILO_CLI_PORT}"
                        state.setupActive -> "Setting up runtime…"
                        state.starting -> "Starting CLI…"
                        else -> "CLI stopped"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.kiloCliRunning) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = { showBrowser = true }) { Text("Browser Signup") }
            if (state.kiloCliRunning) {
                TextButton(onClick = { /* reload placeholder */ }) { Text("Reload") }
            } else {
                Button(
                    onClick = { IdeRuntime.startService(context) },
                    enabled = !state.starting && !state.setupActive
                ) {
                    Text(if (state.rootfsInstalled) "Start" else "Install & Start")
                }
            }
            TextButton(onClick = onClose) { Text("Close") }
        }

        state.lastError?.takeIf { it.isNotBlank() }?.let { err ->
            Text(
                text = "Error: $err",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(vertical = 2.dp)
            )
        }

        // Kilo CLI command runner
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            androidx.compose.material3.OutlinedTextField(
                value = cliCommand,
                onValueChange = { cliCommand = it },
                singleLine = true,
                label = { Text("kilo <args>") },
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = {
                    if (cliCommand.isNotBlank()) {
                        // TODO: wire to ViewModel to run kilo command
                        IdeRuntime.appendLog("kilo-cli", "UI command: $cliCommand")
                    }
                }
            ) { Text("Run") }
        }

        // Browser redirect info
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "Kilo Code free tier — signup/login kholne ke liye browser redirect hoga.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (!state.kiloCliRunning) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = when {
                        state.setupActive -> state.setupMessage.ifBlank { "Runtime install ho raha hai…" }
                        state.starting -> "Kilo CLI start ho raha hai…"
                        else -> "Kilo CLI band hai.\n" +
                            "Upar Start dabayein ya Setup kholkar Start Servers dabayein."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Kilo CLI chal raha hai — 127.0.0.1:${IdeRuntime.KILO_CLI_PORT} par available hai.\n" +
                        "Browser signup ke liye neeche button dabayein.",
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center
                )
            }
        }
    }

    if (showBrowser) {
        BrowserRedirectDialog(onDismiss = { showBrowser = false })
    }
}

/**
 * Simple browser redirect dialog for Kilo signup/login.
 * Opens the Kilo web URL in an external browser.
 */
@Composable
fun BrowserRedirectDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp)
                .background(MaterialTheme.colorScheme.surface)
        ) {
            verticalArrangement = Arrangement.spacedBy(12.dp)
            Text(
                "Kilo Code — Browser Redirect",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                "Kilo signup/login ke liye external browser khulega. " +
                    "Yahan se free API key aur coding models available hain.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse("https://app.kilo.ai/signup"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }.onFailure { }
                        onDismiss()
                    }
                ) { Text("Open Browser") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    }
}
