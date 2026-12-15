package com.example.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
 * VS Code (code-server) is opened as a full-screen overlay from Chat/Settings
 * instead of occupying its own bottom-navigation page.
 */
@Composable
fun VsCodeFullScreenDialog(onClose: () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        VsCodeScreen(onClose = onClose)
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun VsCodeScreen(onClose: () -> Unit = {}) {
    val context = LocalContext.current
    val state by IdeRuntime.state.collectAsState()
    var showSetup by remember { mutableStateOf(false) }
    // Holder avoids recomposition when the WebView instance is attached.
    val webViewHolder = remember { arrayOfNulls<WebView>(1) }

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
                    "VS Code (code-server)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = when {
                        state.codeServerRunning -> "Connected · 127.0.0.1:${IdeRuntime.CODE_SERVER_PORT}"
                        state.setupActive -> "Setting up runtime…"
                        state.starting -> "Starting server…"
                        else -> "Server stopped"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.codeServerRunning) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = { showSetup = true }) { Text("Setup") }
            if (state.codeServerRunning) {
                TextButton(onClick = { webViewHolder[0]?.reload() }) { Text("Reload") }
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

        if (!state.codeServerRunning) {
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
                        state.starting -> "VS Code server start ho raha hai…"
                        else -> "VS Code server band hai.\n" +
                            "Upar Start dabayein ya Setup kholkar Start Servers dabayein."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            AndroidView(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.databaseEnabled = true
                        settings.allowFileAccess = true
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        settings.mediaPlaybackRequiresUserGesture = false
                        webViewClient = WebViewClient()
                        webChromeClient = WebChromeClient()
                        setBackgroundColor(Color.rgb(30, 30, 30))
                        loadUrl(
                            "http://127.0.0.1:${IdeRuntime.CODE_SERVER_PORT}/?folder=${IdeRuntime.WORKSPACE_GUEST}"
                        )
                        webViewHolder[0] = this
                    }
                }
            )
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            try {
                webViewHolder[0]?.destroy()
            } catch (_: Exception) {
            }
            webViewHolder[0] = null
        }
    }

    if (showSetup) {
        IdeSetupSheet(onDismiss = { showSetup = false })
    }
}
