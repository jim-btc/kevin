package dev.kevin.android.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalView
import java.io.ByteArrayOutputStream
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.kevin.android.ui.theme.ChatVisualPalette
import dev.kevin.android.ui.theme.KevinColors
import dev.kevin.android.viewmodel.AgyWrapperPromptState
import dev.kevin.android.viewmodel.DetailSurface
import dev.kevin.android.viewmodel.KevinViewModel

private enum class MainTab(val label: String) {
    AGENTS("Agents"),
    QUEUE("Queue"),
    SWARMS("Swarms"),
    SHELL("Shell"),
    HOSTS("Hosts"),
}

@Composable
fun KevinApp(
    deepLinkSurfaceId: String? = null,
    onConsumeDeepLink: () -> Unit = {},
    vm: KevinViewModel = viewModel(),
) {
    val hosts by vm.hosts.collectAsStateWithLifecycle()
    val lastHostId by vm.lastHostId.collectAsStateWithLifecycle()
    val activeHost by vm.activeHost.collectAsStateWithLifecycle()
    val connectionState by vm.connectionState.collectAsStateWithLifecycle()
    val acknowledgedErrorHostIds by vm.acknowledgedErrorHostIds.collectAsStateWithLifecycle()
    val agents by vm.agents.collectAsStateWithLifecycle()
    val actionQueue by vm.actionQueue.collectAsStateWithLifecycle()
    val cmuxGrids by vm.cmuxGrids.collectAsStateWithLifecycle()
    val chatState by vm.chatState.collectAsStateWithLifecycle()
    val diffState by vm.diffState.collectAsStateWithLifecycle()
    val quotas by vm.quotas.collectAsStateWithLifecycle()
    val isLoadingQuotas by vm.isLoadingQuotas.collectAsStateWithLifecycle()
    val swarms by vm.swarms.collectAsStateWithLifecycle()
    val selectedSwarm by vm.selectedSwarm.collectAsStateWithLifecycle()
    val isLoadingSwarms by vm.isLoadingSwarms.collectAsStateWithLifecycle()
    val isRefreshingSwarmDetail by vm.isRefreshingSwarmDetail.collectAsStateWithLifecycle()
    val isRefreshingAgents by vm.isRefreshingAgents.collectAsStateWithLifecycle()
    val isRefreshingQueue by vm.isRefreshingQueue.collectAsStateWithLifecycle()
    val backgroundAlertsEnabled by vm.backgroundAlertsEnabled.collectAsStateWithLifecycle()
    val selectedSurfaceId by vm.selectedSurfaceId.collectAsStateWithLifecycle()
    val detailSurface by vm.detailSurface.collectAsStateWithLifecycle()
    val fallbackShellSnapshot by vm.fallbackShellSnapshot.collectAsStateWithLifecycle()
    val fallbackShellConnected by vm.fallbackShellConnected.collectAsStateWithLifecycle()
    val toastMessage by vm.toastMessage.collectAsStateWithLifecycle()

    // V3 states
    val pinnedSurfaceIds by vm.pinnedSurfaceIds.collectAsStateWithLifecycle()
    val customTitles by vm.customTitles.collectAsStateWithLifecycle()
    val isCreatingAgent by vm.isCreatingAgent.collectAsStateWithLifecycle()
    val createAgentError by vm.createAgentError.collectAsStateWithLifecycle()
    val slashCommands by vm.slashCommands.collectAsStateWithLifecycle()
    val pendingAttachmentName by vm.pendingAttachmentName.collectAsStateWithLifecycle()
    val pendingAttachmentRemotePath by vm.pendingAttachmentRemotePath.collectAsStateWithLifecycle()
    val isUploadingAttachment by vm.isUploadingAttachment.collectAsStateWithLifecycle()
    val attachmentError by vm.attachmentError.collectAsStateWithLifecycle()
    val answeredQuestionKeys by vm.answeredQuestionKeys.collectAsStateWithLifecycle()
    val chatImageBase64 by vm.chatImageBase64.collectAsStateWithLifecycle()
    val loadingChatImages by vm.loadingChatImages.collectAsStateWithLifecycle()
    val chatRemoteFile by vm.chatRemoteFile.collectAsStateWithLifecycle()
    val isSendingSwarmMessage by vm.isSendingSwarmMessage.collectAsStateWithLifecycle()
    val swarmSendError by vm.swarmSendError.collectAsStateWithLifecycle()
    val workerLogsByKey by vm.workerLogsByKey.collectAsStateWithLifecycle()
    val loadingWorkerLogsKey by vm.loadingWorkerLogsKey.collectAsStateWithLifecycle()
    val pendingHostKeyChallenge by vm.pendingHostKeyChallenge.collectAsStateWithLifecycle()
    val hostKeyFingerprints by vm.hostKeyFingerprints.collectAsStateWithLifecycle()
    val isReconnecting by vm.isReconnecting.collectAsStateWithLifecycle()
    val migratingHostId by vm.migratingHostId.collectAsStateWithLifecycle()
    val usingFastEdge by vm.usingFastEdge.collectAsStateWithLifecycle()
    val remoteLogsEnabled by vm.remoteLogsEnabled.collectAsStateWithLifecycle()

    // V4 states
    val diffstatsByCwd by vm.diffstatsByCwd.collectAsStateWithLifecycle()
    val snippets by vm.snippets.collectAsStateWithLifecycle()
    val agyWrapperPrompt by vm.agyWrapperPrompt.collectAsStateWithLifecycle()
    val snippetItems = remember(snippets) {
        snippets.map { PromptSnippetItem(id = it.id, title = it.title, body = it.body, category = it.category) }
    }

    // V6 states: Kev Voice & Chat Coordinator + Bug Report
    val kevConfig by vm.kevConfig.collectAsStateWithLifecycle()
    val kevUiState by vm.kevUiState.collectAsStateWithLifecycle()
    val kevWorldSnapshot by vm.kevWorldSnapshot.collectAsStateWithLifecycle()
    val isSubmittingBugReport by vm.isSubmittingBugReport.collectAsStateWithLifecycle()
    val lastBugReportPath by vm.lastBugReportPath.collectAsStateWithLifecycle()
    val bugReportError by vm.bugReportError.collectAsStateWithLifecycle()
    val showSwimlanes by vm.showSwimlanes.collectAsStateWithLifecycle()

    var showKevCoordinator by remember { mutableStateOf(false) }
    var showReportBugDialog by remember { mutableStateOf(false) }
    var capturedBugScreenshot by remember { mutableStateOf<ByteArray?>(null) }
    val rootView = LocalView.current

    var currentTab by remember {
        mutableStateOf(if (hosts.isEmpty()) MainTab.HOSTS else MainTab.AGENTS)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        vm.onAppResumed()
    }

    LaunchedEffect(deepLinkSurfaceId) {
        if (!deepLinkSurfaceId.isNullOrBlank()) {
            vm.openAgent(deepLinkSurfaceId, DetailSurface.CHAT)
            onConsumeDeepLink()
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(toastMessage) {
        val msg = toastMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            vm.clearToast()
        }
    }

    if (showKevCoordinator) {
        BackHandler {
            if (kevUiState.isDriveMode) {
                vm.setKevDriveMode(false)
            } else {
                showKevCoordinator = false
            }
        }
        Scaffold(
            containerColor = KevinColors.Background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding),
            ) {
                KevCoordinatorScreen(
                    state = kevUiState,
                    config = kevConfig,
                    snapshot = kevWorldSnapshot,
                    onBack = {
                        vm.setKevDriveMode(false)
                        showKevCoordinator = false
                    },
                    onSendText = { text, driveMode -> vm.sendKevMessage(text, driveMode) },
                    onConfirmStaged = { vm.confirmStagedKevAction() },
                    onCancelStaged = { vm.cancelStagedKevAction() },
                    onToggleDriveMode = { vm.setKevDriveMode(it) },
                    onSaveConfig = { vm.saveKevConfig(it) },
                    onClearChat = { vm.clearKevChat() },
                    onClearScope = { vm.clearKevAgentScope() },
                    onOpenAgentChat = { sid ->
                        vm.setKevDriveMode(false)
                        showKevCoordinator = false
                        vm.openAgent(sid, DetailSurface.CHAT)
                    },
                )
            }
        }
        return
    }

    if (selectedSurfaceId != null) {
        val sid = selectedSurfaceId!!
        val agent = agents.firstOrNull { it.surfaceId == sid }
        val blockedItem = actionQueue.firstOrNull { it.agent.surfaceId == sid }
        val activeSwarm = remember(agent, swarms) { vm.activeSwarmForAgent(agent) }

        BackHandler {
            if (detailSurface == DetailSurface.DIFFS && diffState.selectedFilePath != null) {
                vm.clearSelectedDiffFile()
            } else {
                vm.closeAgentDetail()
            }
        }

        Scaffold(
            containerColor = KevinColors.Background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding),
            ) {
                ReconnectingBanner(
                    visible = isReconnecting,
                    hostName = activeHost?.name?.ifBlank { activeHost?.host } ?: "Mac",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    when (detailSurface) {
                        DetailSurface.CHAT -> ChatScreen(
                            agent = agent,
                            chatState = chatState,
                            blockedQueueItem = blockedItem,
                            queueCount = actionQueue.size,
                            onBack = { vm.closeAgentDetail() },
                            onSwitchSurface = { vm.switchDetailSurface(it) },
                            onJumpNext = { vm.jumpToNextQueueAgent() },
                            onRefresh = { vm.refreshChat(sid) },
                            onLoadOlder = { vm.loadOlderChatRows() },
                            onSendMessage = { vm.sendChatMessage(sid, it) },
                            onSubmitChoice = { vm.submitPromptChoice(sid, it) },
                            onRefreshPrompt = { vm.enrichPrompt(sid) },
                            onDismissPrompt = { vm.dismissBlockedAgent(sid) },
                            onPersistAgyRule = { cwd, rulesText, approve ->
                                vm.persistAgyProjectRules(sid, cwd, rulesText, approve)
                            },
                            onAmendCommandPrompt = { note -> vm.amendCommandPrompt(sid, note) },
                            slashCommands = slashCommands,
                            pendingAttachmentName = pendingAttachmentName,
                            pendingAttachmentRemotePath = pendingAttachmentRemotePath,
                            isUploadingAttachment = isUploadingAttachment,
                            attachmentError = attachmentError,
                            answeredQuestionKeys = answeredQuestionKeys,
                            chatImageBase64 = chatImageBase64,
                            loadingChatImages = loadingChatImages,
                            chatRemoteFile = chatRemoteFile,
                            activeSwarm = activeSwarm,
                            snippets = snippetItems,
                            onStopAgent = { vm.stopAgent(sid) },
                            onResendPendingEcho = { echo -> vm.resendPendingEcho(sid, echo.id) },
                            onForceSendPendingEcho = { echo -> vm.forceSendQueuedEcho(sid, echo.id) },
                            onDismissPendingEcho = { echoId -> vm.dismissPendingEcho(sid, echoId) },
                            onUploadAttachment = { name, bytes -> vm.uploadChatAttachment(name, bytes) },
                            onClearAttachment = { vm.clearPendingAttachment() },
                            onAnswerInteractiveQuestion = { q, opt -> vm.answerInteractiveQuestion(sid, q, opt) },
                            onSubmitInteractiveWizard = { qs, sels -> vm.submitInteractiveWizardAnswers(sid, qs, sels) },
                            onRequestLoadImage = { ref -> vm.loadChatImage(ref) },
                            onOpenRemoteFile = { path, title, line -> vm.openChatRemoteFile(path, title, line) },
                            onCloseRemoteFile = { vm.closeChatRemoteFile() },
                            onOpenSwarm = { brainDir ->
                                vm.closeAgentDetail()
                                currentTab = MainTab.SWARMS
                                vm.selectSwarm(brainDir)
                            },
                            onSaveSnippet = { id, title, body, category ->
                                vm.saveSnippet(id, title, body, category)
                            },
                            onDeleteSnippet = { vm.deleteSnippet(it) },
                            onTalkToAgentWithKev = {
                                vm.openKevScopedToAgent(sid, driveMode = false)
                                showKevCoordinator = true
                            },
                            onShowMessage = { vm.showToast(it) },
                        )

                        DetailSurface.TERMINAL -> CmuxTerminalScreen(
                            agent = agent,
                            grid = cmuxGrids[sid],
                            queueCount = actionQueue.size,
                            onBack = { vm.closeAgentDetail() },
                            onSwitchSurface = { vm.switchDetailSurface(it) },
                            onJumpNext = { vm.jumpToNextQueueAgent() },
                            onResize = { c, r -> vm.resizeTerminal(sid, c, r) },
                            onSubmitLine = { line -> vm.submitTerminalLine(sid, line) },
                            onSendKey = { key -> vm.sendTerminalKey(sid, key) },
                            onScrollLines = { lines -> vm.scrollCmuxPane(sid, lines) },
                            onAttachImage = { name, bytes -> vm.uploadAndPasteImageToTerminal(sid, name, bytes) },
                        )

                        DetailSurface.DIFFS -> DiffsScreen(
                            agent = agent,
                            state = diffState,
                            queueCount = actionQueue.size,
                            onBack = { vm.closeAgentDetail() },
                            onSwitchSurface = { vm.switchDetailSurface(it) },
                            onJumpNext = { vm.jumpToNextQueueAgent() },
                            onRefresh = { vm.loadDiffsForSurface(sid) },
                            onRefreshFile = { vm.refreshSelectedDiffFile() },
                            onSelectFile = { vm.selectDiffFile(it) },
                            onClearSelectedFile = { vm.clearSelectedDiffFile() },
                            onToggleFullFile = { vm.toggleDiffFullFile(it) },
                        )
                    }
                }
            }
        }
        pendingHostKeyChallenge?.let { challenge ->
            TofuHostKeyDialog(
                host = challenge.host,
                port = challenge.port,
                keyType = challenge.keyType,
                fingerprint = challenge.sha256Fingerprint,
                previousFingerprint = challenge.previousFingerprint,
                onDecision = { trusted -> vm.respondToHostKeyChallenge(trusted) },
            )
        }
        return
    }

    if (currentTab == MainTab.SWARMS && selectedSwarm != null) {
        BackHandler { vm.clearSelectedSwarm() }
    }

    Scaffold(
        containerColor = KevinColors.Background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar(
                containerColor = KevinColors.Surface,
            ) {
                NavigationBarItem(
                    selected = currentTab == MainTab.AGENTS,
                    onClick = { currentTab = MainTab.AGENTS },
                    icon = { Icon(Icons.Default.SmartToy, contentDescription = "Agents") },
                    label = { Text(MainTab.AGENTS.label) },
                    colors = navItemColors(),
                )
                NavigationBarItem(
                    selected = currentTab == MainTab.QUEUE,
                    onClick = { currentTab = MainTab.QUEUE },
                    icon = {
                        BadgedBox(
                            badge = {
                                if (actionQueue.isNotEmpty()) {
                                    Badge(containerColor = KevinColors.StatusNeedsYou) {
                                        Text("${actionQueue.size}", color = KevinColors.Background)
                                    }
                                }
                            },
                        ) {
                            Icon(Icons.Default.Inbox, contentDescription = "Queue")
                        }
                    },
                    label = { Text(MainTab.QUEUE.label) },
                    colors = navItemColors(),
                )
                NavigationBarItem(
                    selected = currentTab == MainTab.SWARMS,
                    onClick = {
                        currentTab = MainTab.SWARMS
                        vm.refreshSwarms()
                    },
                    icon = {
                        BadgedBox(
                            badge = {
                                if (swarms.isNotEmpty()) {
                                    Badge(containerColor = KevinColors.StatusWorking) {
                                        Text("${swarms.size}", color = KevinColors.Background)
                                    }
                                }
                            },
                        ) {
                            Icon(Icons.Default.Hub, contentDescription = "Swarms")
                        }
                    },
                    label = { Text(MainTab.SWARMS.label) },
                    colors = navItemColors(),
                )
                NavigationBarItem(
                    selected = currentTab == MainTab.SHELL,
                    onClick = { currentTab = MainTab.SHELL },
                    icon = { Icon(Icons.Default.Terminal, contentDescription = "Shell") },
                    label = { Text(MainTab.SHELL.label) },
                    colors = navItemColors(),
                )
                NavigationBarItem(
                    selected = currentTab == MainTab.HOSTS,
                    onClick = { currentTab = MainTab.HOSTS },
                    icon = { Icon(Icons.Default.Computer, contentDescription = "Hosts") },
                    label = { Text(MainTab.HOSTS.label) },
                    colors = navItemColors(),
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding),
        ) {
            ReconnectingBanner(
                visible = isReconnecting,
                hostName = activeHost?.name?.ifBlank { activeHost?.host } ?: "Mac",
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                when (currentTab) {
                    MainTab.AGENTS -> AgentsScreen(
                        connectionState = connectionState,
                        hosts = hosts,
                        lastHostId = lastHostId,
                        activeHost = activeHost,
                        agents = agents,
                        queue = actionQueue,
                        quotas = quotas,
                        isLoadingQuotas = isLoadingQuotas,
                        isRefreshing = isRefreshingAgents,
                        onRefresh = { vm.refreshInventory() },
                        onRefreshQuotas = { vm.refreshQuotas() },
                        onConnectHost = { vm.connectHost(it) },
                        onGoToHosts = { currentTab = MainTab.HOSTS },
                        onOpenAgent = { sid, surface -> vm.openAgent(sid, surface) },
                        onEnrichPrompt = { vm.enrichPrompt(it) },
                        onSubmitChoice = { sid, choice -> vm.submitPromptChoice(sid, choice) },
                        onDismissBlocked = { vm.dismissBlockedAgent(it) },
                        pinnedSurfaceIds = pinnedSurfaceIds,
                        customTitles = customTitles,
                        diffstatsByCwd = diffstatsByCwd,
                        isCreatingAgent = isCreatingAgent,
                        createAgentError = createAgentError,
                        onClearCreateAgentError = { vm.clearCreateAgentError() },
                        onCreateNewAgent = { preset, cwd, title, wsId ->
                            vm.createNewAgent(preset, cwd, title, wsId)
                        },
                        onTogglePin = { vm.togglePinAgent(it) },
                        onRenameAgent = { sid, title -> vm.renameAgent(sid, title) },
                        onResetAgentTitle = { vm.resetAgentTitle(it) },
                        onStopAgent = { vm.stopAgent(it) },
                        onCloseAgent = { sid, force -> vm.closeAgentSurface(sid, force) },
                        onOpenKev = {
                            vm.setKevDriveMode(false)
                            showKevCoordinator = true
                        },
                        onOpenKevDriveMode = {
                            vm.setKevDriveMode(true)
                            showKevCoordinator = true
                        },
                        swarms = swarms,
                        showSwimlanes = showSwimlanes,
                        onOpenSwarm = { brainDir ->
                            currentTab = MainTab.SWARMS
                            vm.selectSwarm(brainDir)
                        },
                        acknowledgedErrorHostIds = acknowledgedErrorHostIds,
                        onAcknowledgeHostError = { vm.acknowledgeHostError(it) },
                        onPersistAgyRule = { sid, cwd, rulesText, approve ->
                            vm.persistAgyProjectRules(sid, cwd, rulesText, approve)
                        },
                        onAmendCommandPrompt = { sid, note -> vm.amendCommandPrompt(sid, note) },
                    )

                    MainTab.QUEUE -> QueueScreen(
                        queue = actionQueue,
                        isRefreshing = isRefreshingQueue,
                        onRefresh = { vm.refreshQueue() },
                        onEnrichPrompt = { vm.enrichPrompt(it) },
                        onSubmitChoice = { sid, choice -> vm.submitPromptChoice(sid, choice) },
                        onOpenAgent = { sid, surface -> vm.openAgent(sid, surface) },
                        onDismissItem = { vm.dismissQueueItem(it) },
                        onMarkAllRead = { vm.markAllRead() },
                        onSendReply = { sid, msg -> vm.sendChatMessage(sid, msg) },
                        onPersistAgyRule = { sid, cwd, rulesText, approve ->
                            vm.persistAgyProjectRules(sid, cwd, rulesText, approve)
                        },
                        onAmendCommandPrompt = { sid, note -> vm.amendCommandPrompt(sid, note) },
                    )

                    MainTab.SWARMS -> SwarmsScreen(
                        connectionState = connectionState,
                        swarms = swarms,
                        selectedSwarm = selectedSwarm,
                        isLoading = isLoadingSwarms,
                        isRefreshingDetail = isRefreshingSwarmDetail,
                        onRefresh = { vm.refreshSwarms() },
                        onRefreshSelected = { vm.refreshSelectedSwarm() },
                        onSelectSwarm = { vm.selectSwarm(it) },
                        onClearSelection = { vm.clearSelectedSwarm() },
                        isSendingMessage = isSendingSwarmMessage,
                        sendError = swarmSendError,
                        workerLogsByKey = workerLogsByKey,
                        loadingWorkerLogsKey = loadingWorkerLogsKey,
                        onSendMessage = { room, text, target -> vm.sendSwarmMessage(room, text, target) },
                        onLoadWorkerLogs = { room, agentName -> vm.loadSwarmWorkerLogs(room, agentName) },
                    )

                    MainTab.SHELL -> FallbackShellScreen(
                        connectionState = connectionState,
                        snapshot = fallbackShellSnapshot,
                        isShellConnected = fallbackShellConnected,
                        onOpenShell = { c, r -> vm.openFallbackShell(c, r) },
                        onResize = { c, r -> vm.resizeFallbackShell(c, r) },
                        onSendBytes = { vm.sendFallbackShellInput(it) },
                        onGoToHosts = { currentTab = MainTab.HOSTS },
                    )

                    MainTab.HOSTS -> HostsScreen(
                        hosts = hosts,
                        activeHost = activeHost,
                        connectionState = connectionState,
                        backgroundAlertsEnabled = backgroundAlertsEnabled,
                        onToggleBackgroundAlerts = { vm.setBackgroundAlertsEnabled(it) },
                        onNotificationPermissionDenied = { vm.notifyNotificationPermissionDenied() },
                        onConnect = {
                            vm.connectHost(it)
                            currentTab = MainTab.AGENTS
                        },
                        onDisconnect = { vm.disconnect() },
                        onSaveHost = { vm.saveHost(it) },
                        onDeleteHost = { vm.deleteHost(it) },
                        hostKeyFingerprints = hostKeyFingerprints,
                        onResetHostKey = { vm.resetHostKey(it) },
                        migratingHostId = migratingHostId,
                        onMigrateToSshKey = { vm.migrateHostToSshKey(it) },
                        usingFastEdge = usingFastEdge,
                        remoteLogsEnabled = remoteLogsEnabled,
                        onToggleRemoteLogs = { vm.setRemoteLogsEnabled(it) },
                        onFlushRemoteLogs = { vm.flushRemoteLogsNow() },
                        onOpenReportBug = {
                            vm.resetBugReportState()
                            capturedBugScreenshot = captureViewScreenshotPng(rootView)
                            showReportBugDialog = true
                        },
                        showSwimlanes = showSwimlanes,
                        onToggleShowSwimlanes = { vm.setShowSwimlanes(it) },
                    )
                }
            }
        }
    }

    if (showReportBugDialog) {
        ReportBugDialog(
            hostName = activeHost?.name?.ifBlank { activeHost?.host },
            recentLogCount = vm.recentLogCount(),
            isSubmitting = isSubmittingBugReport,
            submittedPath = lastBugReportPath,
            error = bugReportError,
            onSubmit = { note, includeScreenshot, extraPhotos ->
                vm.submitBugReport(
                    userNote = note,
                    screenshotPng = if (includeScreenshot) capturedBugScreenshot else null,
                    extraPhotos = extraPhotos,
                )
            },
            onDismiss = {
                showReportBugDialog = false
                capturedBugScreenshot = null
                vm.resetBugReportState()
            },
        )
    }

    pendingHostKeyChallenge?.let { challenge ->
        TofuHostKeyDialog(
            host = challenge.host,
            port = challenge.port,
            keyType = challenge.keyType,
            fingerprint = challenge.sha256Fingerprint,
            previousFingerprint = challenge.previousFingerprint,
            onDecision = { trusted -> vm.respondToHostKeyChallenge(trusted) },
        )
    }

    if (pendingHostKeyChallenge == null && !showReportBugDialog) {
        agyWrapperPrompt?.let { prompt ->
            AgyProjectWrapperInstallDialog(
                state = prompt,
                onInstall = { vm.installAgyProjectWrapper() },
                onDismiss = { vm.dismissAgyProjectWrapperPrompt() },
            )
        }
    }
}

@Composable
private fun AgyProjectWrapperInstallDialog(
    state: AgyWrapperPromptState,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!state.isInstalling) onDismiss() },
        containerColor = ChatVisualPalette.SurfaceElevated,
        titleContentColor = ChatVisualPalette.TextPrimary,
        textContentColor = ChatVisualPalette.MutedInk,
        title = {
            Text(
                text = "Install Antigravity Project Wrapper?",
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "So \"Always allow for project\" works automatically on ${state.hostName}, Kevin can install agy-project-flag and add a fenced wrapper to your shell config without touching custom agy definitions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = ChatVisualPalette.MutedInk,
                )
                if (state.status.plannedDisplayPaths.isNotEmpty()) {
                    Text(
                        text = "Files to update:\n" + state.status.plannedDisplayPaths.joinToString("\n") { "• $it" },
                        style = MaterialTheme.typography.labelSmall,
                        color = ChatVisualPalette.TextPrimary,
                    )
                }
                if (state.status.skippedCustomDisplayPaths.isNotEmpty()) {
                    Text(
                        text = "Custom agy definitions left untouched:\n" +
                            state.status.skippedCustomDisplayPaths.joinToString("\n") { "• $it" },
                        style = MaterialTheme.typography.labelSmall,
                        color = ChatVisualPalette.AmberInk,
                    )
                }
                state.error?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = KevinColors.StatusError,
                    )
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !state.isInstalling,
            ) {
                Text("Not Now", color = ChatVisualPalette.MutedInk)
            }
        },
        confirmButton = {
            Button(
                onClick = onInstall,
                enabled = !state.isInstalling,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ChatVisualPalette.Emerald,
                    contentColor = ChatVisualPalette.EmeraldOnAccent,
                ),
            ) {
                if (state.isInstalling) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = ChatVisualPalette.EmeraldOnAccent,
                    )
                } else {
                    Text("Install Wrapper")
                }
            }
        },
    )
}

@Composable
private fun ReconnectingBanner(
    visible: Boolean,
    hostName: String,
) {
    AnimatedVisibility(visible = visible) {
        Surface(
            color = KevinColors.SurfaceElevated,
            border = BorderStroke(1.dp, KevinColors.StatusNeedsYou.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = KevinColors.StatusNeedsYou,
                )
                Text(
                    text = "Reconnecting to $hostName…",
                    style = MaterialTheme.typography.labelMedium,
                    color = KevinColors.StatusNeedsYou,
                )
            }
        }
    }
}

@Composable
private fun navItemColors() = NavigationBarItemDefaults.colors(
    selectedIconColor = KevinColors.Accent,
    selectedTextColor = KevinColors.Accent,
    indicatorColor = KevinColors.AccentSoft,
    unselectedIconColor = KevinColors.TextSecondary,
    unselectedTextColor = KevinColors.TextSecondary,
)

private fun captureViewScreenshotPng(view: View): ByteArray? = runCatching {
    val width = view.width
    val height = view.height
    if (width <= 0 || height <= 0) return null
    val rawBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(rawBitmap)
        view.draw(canvas)
        val maxDim = 1280
        val outBitmap = if (width > maxDim || height > maxDim) {
            val scale = maxDim.toFloat() / maxOf(width, height).toFloat()
            val scaledW = (width * scale).toInt().coerceAtLeast(1)
            val scaledH = (height * scale).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(rawBitmap, scaledW, scaledH, true)
        } else {
            rawBitmap
        }
        try {
            ByteArrayOutputStream().use { baos ->
                outBitmap.compress(Bitmap.CompressFormat.PNG, 90, baos)
                baos.toByteArray()
            }
        } finally {
            if (outBitmap !== rawBitmap) {
                outBitmap.recycle()
            }
        }
    } finally {
        rawBitmap.recycle()
    }
}.getOrNull()
