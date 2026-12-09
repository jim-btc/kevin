package dev.kevin.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.kevin.android.ui.theme.KevinColors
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

    var currentTab by remember {
        mutableStateOf(if (hosts.isEmpty()) MainTab.HOSTS else MainTab.AGENTS)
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

    if (selectedSurfaceId != null) {
        val sid = selectedSurfaceId!!
        val agent = agents.firstOrNull { it.surfaceId == sid }
        val blockedItem = actionQueue.firstOrNull { it.agent.surfaceId == sid }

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
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding),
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
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding),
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
