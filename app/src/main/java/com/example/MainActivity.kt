package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.workspace.UbuntuSetupPhase
import com.example.ui.AppDestination
import com.example.ui.PocketCodeViewModel
import com.example.ui.components.SessionsDrawerSheet
import com.example.runtime.IdeRuntime
import com.example.ui.IdeSetupContent
import com.example.ui.IdeSetupSheet
import com.example.ui.VsCodeFullScreenDialog
import com.example.ui.screens.CodeWorkspaceScreen
import com.example.ui.screens.FilesScreen
import com.example.ui.screens.ProvidersAnalyticsScreen
import com.example.ui.screens.TerminalScreen
import com.example.ui.theme.PocketCodeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        IdeRuntime.init(applicationContext)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            runCatching {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 2)
            }
        }
        runCatching {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            )
        }
        setContent {
            val vm: PocketCodeViewModel = viewModel()
            val prefs by vm.preferences.collectAsStateWithLifecycle()

            LaunchedEffect(prefs.darkTheme) {
                runCatching {
                    enableEdgeToEdge(
                        statusBarStyle = if (prefs.darkTheme) {
                            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                        } else {
                            SystemBarStyle.light(
                                android.graphics.Color.TRANSPARENT,
                                android.graphics.Color.TRANSPARENT
                            )
                        },
                        navigationBarStyle = if (prefs.darkTheme) {
                            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                        } else {
                            SystemBarStyle.light(
                                android.graphics.Color.TRANSPARENT,
                                android.graphics.Color.TRANSPARENT
                            )
                        }
                    )
                }
            }

            PocketCodeTheme(darkTheme = prefs.darkTheme) {
                OmoCodeRoot(viewModel = vm)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmoCodeRoot(viewModel: PocketCodeViewModel) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: AppDestination.CODE.route

    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    val activeSession by viewModel.activeSession.collectAsStateWithLifecycle()
    val workspaces by viewModel.workspaces.collectAsStateWithLifecycle()
    val activeWorkspace by viewModel.activeWorkspace.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val providers by viewModel.providers.collectAsStateWithLifecycle()
    val usageLogs by viewModel.usageLogs.collectAsStateWithLifecycle()
    val terminalHistory by viewModel.terminalHistory.collectAsStateWithLifecycle()
    val agentStatus by viewModel.agentStatus.collectAsStateWithLifecycle()
    val fileViewer by viewModel.fileViewer.collectAsStateWithLifecycle()
    val isTerminalRunning by viewModel.isTerminalRunning.collectAsStateWithLifecycle()
    val liveTerminalOutput by viewModel.liveTerminalOutput.collectAsStateWithLifecycle()
    val terminalCwd by viewModel.terminalCwd.collectAsStateWithLifecycle()
    val attachedFiles by viewModel.attachedFiles.collectAsStateWithLifecycle()
    val testingProviderIds by viewModel.testingProviderIds.collectAsStateWithLifecycle()
    val fetchedModelsByType by viewModel.fetchedModelsByType.collectAsStateWithLifecycle()
    val isFetchingModels by viewModel.isFetchingModels.collectAsStateWithLifecycle()
    val modelFetchError by viewModel.modelFetchError.collectAsStateWithLifecycle()
    val ubuntuSetupState by viewModel.ubuntuSetupState.collectAsStateWithLifecycle()
    val toastEvent by viewModel.toastEvent.collectAsStateWithLifecycle()
    val openCodeState by viewModel.openCodeState.collectAsStateWithLifecycle()
    val ideRuntimeState by IdeRuntime.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var showSessionsSheet by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showIdeSetup by remember { mutableStateOf(false) }
    var showVsCode by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(toastEvent) {
        val msg = toastEvent
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeToast()
        }
    }

    val safFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            viewModel.onSafFolderLinked(uri)
        }
    }

    val navigateTo: (AppDestination) -> Unit = { dest ->
        navController.navigate(dest.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BackHandler(enabled = currentRoute == AppDestination.FILES.route && fileViewer.selectedPath != null) {
        viewModel.closeFileViewer()
    }

    Scaffold(
        contentWindowInsets = WindowInsets.systemBars,
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding()
        ) {
            // Top Reference Header: [ = ]  [Folder] Project Workspace      [ Compose | ⋮ ]
            Surface(
                color = MaterialTheme.colorScheme.background
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Circular menu/drawer button
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .clickable { showSessionsSheet = true }
                                .testTag("sessions_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Outlined.DragHandle,
                                    contentDescription = "Sessions & Workspaces",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        // Workspace label
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { showSessionsSheet = true }
                                .padding(vertical = 4.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.FolderOpen,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = activeWorkspace?.name?.takeIf { it != "pocket-studio" }
                                    ?: "Project Workspace",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        // Right Pill Action Group: [ New Chat | ⋮ ]
                        Box {
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(CircleShape)
                                            .clickable {
                                                viewModel.createNewSession()
                                                navigateTo(AppDestination.CODE)
                                            }
                                            .testTag("new_chat_button"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.EditNote,
                                            contentDescription = "New session",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(CircleShape)
                                            .clickable { showOverflowMenu = true }
                                            .testTag("overflow_menu_button"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.MoreVert,
                                            contentDescription = "More options",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                }
                            }

                            DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("API Keys & Usage Analytics") },
                                    onClick = {
                                        showOverflowMenu = false
                                        navigateTo(AppDestination.PROVIDERS)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Settings & Runtime (OpenCode / VS Code)") },
                                    onClick = {
                                        showOverflowMenu = false
                                        showSettingsSheet = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Sessions & Workspaces") },
                                    onClick = {
                                        showOverflowMenu = false
                                        showSessionsSheet = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Select Phone Folder (SAF)") },
                                    onClick = {
                                        showOverflowMenu = false
                                        safFolderLauncher.launch(null)
                                    }
                                )
                            }
                        }
                    }

                    // Reference Top Segmented Tab Strip: Chat | Changes | Terminal | Keys
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 14.dp)
                            .padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AppDestination.entries.forEach { dest ->
                            val selected = currentRoute == dest.route
                            val tabLabel = if (dest == AppDestination.TERMINAL) {
                                when {
                                    ubuntuSetupState.isSettingUp -> {
                                        val pct = ubuntuSetupState.progressFraction?.let { " ${(it * 100).toInt()}%" } ?: "..."
                                        "Terminal ·$pct"
                                    }
                                    ubuntuSetupState.phase == UbuntuSetupPhase.PAUSED_OR_FAILED -> "Terminal · Paused"
                                    else -> dest.label
                                }
                            } else {
                                dest.label
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { navigateTo(dest) }
                                    .testTag("nav_${dest.route}")
                            ) {
                                Text(
                                    text = tabLabel,
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                    ),
                                    color = if (selected) MaterialTheme.colorScheme.onSurface
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }

            // Main NavHost Content Area
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                NavHost(
                    navController = navController,
                    startDestination = AppDestination.CODE.route
                ) {
                    composable(AppDestination.CODE.route) {
                        CodeWorkspaceScreen(
                            session = activeSession,
                            workspace = activeWorkspace,
                            messages = messages,
                            providers = providers,
                            workspaceFiles = fileViewer.files,
                            attachedFiles = attachedFiles,
                            agentStatus = agentStatus,
                            preferences = prefs,
                            fetchedModelsByType = fetchedModelsByType,
                            isFetchingModels = isFetchingModels,
                            onSetMode = viewModel::setMode,
                            onSendPrompt = { prompt -> viewModel.sendPrompt(prompt, navigateTo) },
                            onStopAgent = viewModel::stopAgentRun,
                            onResolveApproval = viewModel::resolveToolApproval,
                            onSubmitUserQuestion = viewModel::submitUserQuestionAnswer,
                            onToggleWebSearch = { viewModel.setWebSearchEnabled(!prefs.webSearchEnabled) },
                            onToggleFreeModelMode = viewModel::setFreeModelMode,
                            onFetchModels = viewModel::fetchModelsForProvider,
                            onSwitchProviderModel = viewModel::switchProviderModel,
                            onApprovePlan = viewModel::approveAndExecutePlan,
                            onUndoFile = viewModel::undoFileEdit,
                            onToggleAttachFile = viewModel::toggleAttachedFile,
                            onSelectProvider = viewModel::selectActiveProvider,
                            onLinkSafFolder = { safFolderLauncher.launch(null) },
                            onSaveCodeBlock = viewModel::saveCodeBlockToWorkspace,
                            onRunCodeBlock = viewModel::runTerminalCommand,
                            onShowToast = viewModel::showToast,
                            openCodeState = openCodeState,
                            ideState = ideRuntimeState,
                            onFetchOpenCodeModels = viewModel::fetchOpenCodeModels,
                            onSelectOpenCodeModel = viewModel::selectOpenCodeModel,
                            onStartRuntime = { IdeRuntime.startService(context) },
                            onOpenSetup = { showIdeSetup = true },
                            onOpenVsCode = { showVsCode = true },
                            onNavigate = navigateTo
                        )
                    }

                    composable(AppDestination.FILES.route) {
                        FilesScreen(
                            workspace = activeWorkspace,
                            fileViewer = fileViewer,
                            onRefresh = { viewModel.refreshFiles() },
                            onOpenFile = viewModel::openFile,
                            onCloseFile = viewModel::closeFileViewer,
                            onSetEditing = viewModel::setFileEditing,
                            onSaveFile = viewModel::saveFileContent,
                            onCreateFile = viewModel::createNewFile,
                            onCreateFolder = viewModel::createNewFolder,
                            onDeleteFile = viewModel::deleteWorkspaceFile,
                            onLinkSafFolder = { safFolderLauncher.launch(null) },
                            onAttachToAgent = { path ->
                                viewModel.toggleAttachedFile(path)
                                navigateTo(AppDestination.CODE)
                            }
                        )
                    }

                    composable(AppDestination.TERMINAL.route) {
                        TerminalScreen(
                            workspace = activeWorkspace,
                            history = terminalHistory,
                            liveOutput = liveTerminalOutput,
                            currentCwd = terminalCwd,
                            isRunning = isTerminalRunning,
                            ubuntuSetupState = ubuntuSetupState,
                            onRunCommand = viewModel::runTerminalCommand,
                            onCancelCommand = viewModel::cancelTerminalCommand,
                            onClearTerminal = viewModel::clearTerminal,
                            onResetUbuntu = viewModel::resetUbuntuEnvironment,
                            onResumeUbuntuSetup = viewModel::resumeUbuntuSetup,
                            onPauseUbuntuSetup = viewModel::pauseUbuntuSetup,
                            onShowToast = viewModel::showToast
                        )
                    }

                    composable(AppDestination.PROVIDERS.route) {
                        ProvidersAnalyticsScreen(
                            providers = providers,
                            usageLogs = usageLogs,
                            testingProviderIds = testingProviderIds,
                            multiKeyFailover = prefs.multiKeyFailover,
                            routingStrategy = prefs.routingStrategy,
                            freeModelMode = prefs.freeModelMode,
                            fetchedModelsByType = fetchedModelsByType,
                            isFetchingModels = isFetchingModels,
                            modelFetchError = modelFetchError,
                            onToggleFreeModelMode = viewModel::setFreeModelMode,
                            onFetchModels = viewModel::fetchModelsForProvider,
                            onToggleFailover = viewModel::setMultiKeyFailover,
                            onSelectRoutingStrategy = viewModel::setRoutingStrategy,
                            onSaveProvider = viewModel::saveProvider,
                            onSaveMultipleKeys = viewModel::saveMultipleProviderKeys,
                            onToggleProviderEnabled = viewModel::toggleProviderEnabled,
                            onDeleteProvider = viewModel::deleteProvider,
                            onTestProvider = viewModel::testProvider,
                            onClearUsageLogs = viewModel::clearUsageAnalytics
                        )
                    }
                }
            }
        }
    }

    if (showSessionsSheet) {
        SessionsDrawerSheet(
            sessions = sessions,
            activeSessionId = activeSession?.id.orEmpty(),
            workspaces = workspaces,
            activeWorkspaceId = activeWorkspace?.id.orEmpty(),
            onSelectSession = viewModel::selectSession,
            onNewSession = { viewModel.createNewSession() },
            onTogglePin = viewModel::togglePinSession,
            onDeleteSession = viewModel::deleteSession,
            onSwitchWorkspace = viewModel::switchWorkspace,
            onCreateWorkspace = viewModel::createLocalWorkspace,
            onLinkSafFolder = { safFolderLauncher.launch(null) },
            onDismiss = { showSessionsSheet = false }
        )
    }

    if (showSettingsSheet) {
        ModalBottomSheet(onDismissRequest = { showSettingsSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text("Omo Code Settings", style = MaterialTheme.typography.titleLarge)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Free Model Mode", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Fetch models from API and auto-select best free model per provider",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = prefs.freeModelMode, onCheckedChange = viewModel::setFreeModelMode)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Dark Theme", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Warm charcoal developer studio",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = prefs.darkTheme, onCheckedChange = viewModel::setDarkTheme)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Google / Web Search Tool", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Allow AI to search the live web before coding",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = prefs.webSearchEnabled, onCheckedChange = viewModel::setWebSearchEnabled)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Ask Folder & File Read Permission", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Prompt Approve / Reject when AI enters folders or reads files",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = prefs.askFolderAccessPermission,
                        onCheckedChange = viewModel::setAskFolderAccessPermission
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-Approve All Agent Tools", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Skip Approve / Reject prompts for file writes & shell",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = prefs.autoApproveTools, onCheckedChange = viewModel::setAutoApproveTools)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Multi-Key Token Pooling & Failover", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Automatically switch keys/providers on rate limit or quota",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = prefs.multiKeyFailover, onCheckedChange = viewModel::setMultiKeyFailover)
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                IdeSetupContent(
                    showTitle = true,
                    scrollable = false,
                    horizontalPadding = 0.dp,
                    bottomPadding = 0.dp,
                    onOpenVsCode = {
                        showSettingsSheet = false
                        showVsCode = true
                    }
                )
            }
        }
    }

    if (showIdeSetup) {
        IdeSetupSheet(
            onDismiss = { showIdeSetup = false },
            onOpenVsCode = { showVsCode = true }
        )
    }

    if (showVsCode) {
        VsCodeFullScreenDialog(onClose = { showVsCode = false })
    }
}
