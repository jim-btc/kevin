package dev.kevin.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Difference
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kevin.android.data.HostStore
import dev.kevin.android.model.ActionQueueItem
import dev.kevin.android.model.ActionQueueKind
import dev.kevin.android.model.AgentFilterMode
import dev.kevin.android.model.AgentItem
import dev.kevin.android.model.AgentOrderFreezer
import dev.kevin.android.model.AgentSearchFilter
import dev.kevin.android.model.AgentStatus
import dev.kevin.android.model.AuthType
import dev.kevin.android.model.ConnectionState
import dev.kevin.android.model.FrozenAgentOrderState
import dev.kevin.android.model.HostProfile
import dev.kevin.android.model.PromptChoice
import dev.kevin.android.model.SwarmRoomSnapshot
import dev.kevin.android.ssh.ProviderQuota
import dev.kevin.android.ssh.RepoDiffstat
import dev.kevin.android.ui.theme.KevinColors
import dev.kevin.android.viewmodel.DetailSurface

@Composable
fun AgentsScreen(
    connectionState: ConnectionState,
    hosts: List<HostProfile>,
    lastHostId: String?,
    activeHost: HostProfile?,
    agents: List<AgentItem>,
    queue: List<ActionQueueItem>,
    quotas: List<ProviderQuota>,
    isLoadingQuotas: Boolean,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onRefreshQuotas: () -> Unit,
    onConnectHost: (HostProfile) -> Unit,
    onGoToHosts: () -> Unit,
    onOpenAgent: (surfaceId: String, surface: DetailSurface) -> Unit,
    onEnrichPrompt: (String) -> Unit,
    onSubmitChoice: (String, PromptChoice) -> Unit,
    onDismissBlocked: (String) -> Unit,
    pinnedSurfaceIds: Set<String> = emptySet(),
    customTitles: Map<String, String> = emptyMap(),
    diffstatsByCwd: Map<String, RepoDiffstat> = emptyMap(),
    isCreatingAgent: Boolean = false,
    createAgentError: String? = null,
    onClearCreateAgentError: () -> Unit = {},
    onCreateNewAgent: (preset: AgentLaunchPreset, cwd: String, title: String?, workspaceId: String?) -> Unit = { _, _, _, _ -> },
    onTogglePin: (String) -> Unit = {},
    onRenameAgent: (String, String) -> Unit = { _, _ -> },
    onResetAgentTitle: (String) -> Unit = {},
    onStopAgent: (String) -> Unit = {},
    onCloseAgent: (String, Boolean) -> Unit = { _, _ -> },
    onOpenKev: () -> Unit = {},
    onOpenKevDriveMode: () -> Unit = {},
    swarms: List<SwarmRoomSnapshot> = emptyList(),
    showSwimlanes: Boolean = true,
    onOpenSwarm: (String) -> Unit = {},
    acknowledgedErrorHostIds: Set<String> = emptySet(),
    onAcknowledgeHostError: (String) -> Unit = {},
    onPersistAgyRule: (surfaceId: String, cwd: String, rulesText: String, approveAfterSave: Boolean) -> Unit = { _, _, _, _ -> },
    onAmendCommandPrompt: (surfaceId: String, note: String) -> Unit = { _, _ -> },
) {
    val needsYou = queue.filter { it.kind == ActionQueueKind.BLOCKED }
    var showQuotaDetails by remember { mutableStateOf(false) }
    val collapsedGroups = remember { mutableStateMapOf<String, Boolean>() }
    var pinnedCollapsed by remember { mutableStateOf(false) }
    var showNewAgentSheet by remember { mutableStateOf(false) }
    var wasCreating by remember { mutableStateOf(false) }
    var renamingAgent by remember { mutableStateOf<AgentItem?>(null) }
    var closingAgent by remember { mutableStateOf<AgentItem?>(null) }
    var inspectingSwarm by remember { mutableStateOf<SwarmRoomSnapshot?>(null) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedFilterMode by rememberSaveable { mutableStateOf(AgentFilterMode.ALL) }

    LaunchedEffect(isCreatingAgent, createAgentError) {
        if (wasCreating && !isCreatingAgent && createAgentError == null && showNewAgentSheet) {
            showNewAgentSheet = false
        }
        wasCreating = isCreatingAgent
    }

    val listState = rememberLazyListState()
    val isScrolledMidList by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0
        }
    }
    val frozenOrderRef = remember { arrayOf(FrozenAgentOrderState()) }

    val filterCounts = remember(agents) { AgentSearchFilter.countByMode(agents) }
    val filterOptions = remember(filterCounts) {
        AgentFilterMode.entries.map { mode ->
            FilterChipOption(
                key = mode.name,
                label = mode.label,
                count = filterCounts[mode] ?: 0,
            )
        }
    }
    val rawFilteredAgents = remember(agents, searchQuery, selectedFilterMode, customTitles) {
        AgentSearchFilter.filter(agents, searchQuery, selectedFilterMode, customTitles)
    }
    val filterSignature = remember(searchQuery, selectedFilterMode) {
        "${selectedFilterMode.name}|${searchQuery.trim()}"
    }
    val filteredAgents = remember(rawFilteredAgents, isScrolledMidList, pinnedSurfaceIds, filterSignature) {
        val (stabilized, nextState) = AgentOrderFreezer.stabilize(
            agents = rawFilteredAgents,
            isFrozen = isScrolledMidList,
            pinnedSurfaceIds = pinnedSurfaceIds,
            filterSignature = filterSignature,
            previousState = frozenOrderRef[0],
        )
        frozenOrderRef[0] = nextState
        stabilized
    }
    val filteredIds = remember(filteredAgents) {
        filteredAgents.mapTo(HashSet()) { it.surfaceId }
    }
    val hasActiveFilter = searchQuery.isNotBlank() || selectedFilterMode != AgentFilterMode.ALL
    val visibleNeedsYou = remember(needsYou, filteredIds, hasActiveFilter) {
        if (hasActiveFilter) needsYou.filter { it.agent.surfaceId in filteredIds } else needsYou
    }

    val pinnedAgents = remember(filteredAgents, pinnedSurfaceIds) {
        filteredAgents.filter { it.surfaceId in pinnedSurfaceIds }
    }
    val agentGroups = remember(filteredAgents) { groupAgentsForDisplay(filteredAgents) }
    val recentCwds = remember(agents) {
        agents.map { it.cwd.trim() }.filter { it.isNotEmpty() }.distinct()
    }
    val existingWorkspaces = remember(agents) {
        agents.map {
            val wsTitle = AgentItem.stripLeadingStatusGlyphs(it.workspaceTitle).ifBlank { it.displayName }
            it.workspaceId to wsTitle
        }.distinctBy { it.first }
    }

    KevinPullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        enabled = connectionState is ConnectionState.Connected || connectionState is ConnectionState.Error,
        modifier = Modifier
            .fillMaxSize()
            .background(KevinColors.Background),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "Agents",
                            style = MaterialTheme.typography.titleLarge,
                            color = KevinColors.TextPrimary,
                        )
                        val errorHostId = activeHost?.id ?: lastHostId
                        val showErrorBanner = HostStore.shouldShowHostErrorBanner(errorHostId, acknowledgedErrorHostIds)
                        val subtitle = when (connectionState) {
                            is ConnectionState.Connected -> "${connectionState.hostName} · ${agents.size} active panes"
                            is ConnectionState.Connecting -> connectionState.stage
                            is ConnectionState.Error -> if (showErrorBanner) {
                                "Connection error · pull to retry"
                            } else {
                                "Disconnected · pull to retry"
                            }
                            is ConnectionState.Disconnected -> "Not connected"
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = KevinColors.TextSecondary,
                        )
                    }

                    if (connectionState is ConnectionState.Connected || connectionState is ConnectionState.Error) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (connectionState is ConnectionState.Connected) {
                                IconButton(
                                    onClick = {
                                        onClearCreateAgentError()
                                        showNewAgentSheet = true
                                    },
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = "New agent or terminal",
                                        tint = KevinColors.Accent,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                            RefreshHeaderButton(
                                isRefreshing = isRefreshing,
                                onClick = onRefresh,
                                contentDescription = "Refresh agents",
                            )
                        }
                    }
                }
            }

        if (connectionState !is ConnectionState.Connected) {
            if (connectionState is ConnectionState.Connecting) {
                item {
                    Surface(
                        color = KevinColors.SurfaceElevated,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, KevinColors.Border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = KevinColors.Accent,
                            )
                            Text(
                                text = connectionState.stage,
                                style = MaterialTheme.typography.bodyMedium,
                                color = KevinColors.TextPrimary,
                            )
                        }
                    }
                }
            } else if (connectionState is ConnectionState.Error) {
                val errorHostId = activeHost?.id ?: lastHostId
                if (HostStore.shouldShowHostErrorBanner(errorHostId, acknowledgedErrorHostIds)) {
                    item {
                        Surface(
                            color = KevinColors.StatusError.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, KevinColors.StatusError.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = connectionState.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = KevinColors.StatusError,
                                    modifier = Modifier.weight(1f),
                                )
                                if (errorHostId != null) {
                                    IconButton(
                                        onClick = { onAcknowledgeHostError(errorHostId) },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Dismiss connection error",
                                            tint = KevinColors.StatusError,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (hosts.isNotEmpty()) {
                val orderedHosts = hosts.sortedByDescending { it.id == lastHostId }
                item {
                    Text(
                        text = "RECENT HOSTS",
                        style = MaterialTheme.typography.labelMedium,
                        color = KevinColors.TextMuted,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                items(orderedHosts, key = { "recent-host-${it.id}" }) { host ->
                    val isLastUsed = host.id == lastHostId
                    val isConnectingThis = connectionState is ConnectionState.Connecting && activeHost?.id == host.id
                    Card(
                        colors = CardDefaults.cardColors(containerColor = KevinColors.Surface),
                        border = BorderStroke(
                            1.dp,
                            if (isLastUsed) KevinColors.Accent.copy(alpha = 0.5f) else KevinColors.Border,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = connectionState !is ConnectionState.Connecting) {
                                onConnectHost(host)
                            },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Computer,
                                contentDescription = null,
                                tint = if (isLastUsed) KevinColors.Accent else KevinColors.TextSecondary,
                                modifier = Modifier.size(22.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = host.name.ifBlank { host.host },
                                        style = MaterialTheme.typography.titleSmall,
                                        color = KevinColors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (isLastUsed) {
                                        Surface(
                                            color = KevinColors.AccentSoft,
                                            shape = RoundedCornerShape(999.dp),
                                        ) {
                                            Text(
                                                text = "Last used",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = KevinColors.Accent,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = "${host.username}@${host.host}:${host.port} · ${if (host.authType == AuthType.PRIVATE_KEY) "SSH Key" else "Password"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = KevinColors.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Button(
                                onClick = { onConnectHost(host) },
                                enabled = connectionState !is ConnectionState.Connecting,
                                colors = ButtonDefaults.buttonColors(containerColor = KevinColors.Accent),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                if (isConnectingThis) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                        color = KevinColors.TextPrimary,
                                    )
                                } else {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(3.dp))
                                    Text("Connect", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
                item {
                    OutlinedButton(
                        onClick = onGoToHosts,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Manage Hosts")
                    }
                }
            } else {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = KevinColors.Surface),
                        border = BorderStroke(1.dp, KevinColors.Border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "Connect to your Mac",
                                style = MaterialTheme.typography.titleMedium,
                                color = KevinColors.TextPrimary,
                            )
                            Text(
                                text = "Add your Mac in the Hosts tab to stream cmux workspaces, coding agents (Antigravity, Claude Code, Codex), and Action Queue prompts over SSH.",
                                style = MaterialTheme.typography.bodySmall,
                                color = KevinColors.TextSecondary,
                            )
                            Button(
                                onClick = onGoToHosts,
                                colors = ButtonDefaults.buttonColors(containerColor = KevinColors.Accent),
                            ) {
                                Text("Open Hosts")
                            }
                        }
                    }
                }
            }
            return@LazyColumn
        }

        if (!connectionState.cmuxConnected && !connectionState.cmuxWarning.isNullOrBlank()) {
            item {
                Surface(
                    color = KevinColors.StatusNeedsYou.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, KevinColors.StatusNeedsYou.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "cmux: ${connectionState.cmuxWarning}. You can still open a live SSH Shell from the Shell tab.",
                        style = MaterialTheme.typography.bodySmall,
                        color = KevinColors.StatusNeedsYou,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
        }

        // V6: Pinned Kev Supervisor Quick-Access Card (Chat + Hands-Free Drive Mode)
        item(key = "kev-quick-access-card") {
            val workingCount = remember(agents) { agents.count { it.status == AgentStatus.WORKING } }
            val blockedCount = remember(agents, needsYou) {
                maxOf(needsYou.size, agents.count { it.status == AgentStatus.BLOCKED })
            }
            KevQuickAccessCard(
                workingCount = workingCount,
                blockedCount = blockedCount,
                onOpenKev = onOpenKev,
                onOpenDriveMode = onOpenKevDriveMode,
            )
        }

        // V2: Subscription Quota Headroom strip + expandable dropdown
        item {
            QuotaHeadroomStrip(
                quotas = quotas,
                isLoading = isLoadingQuotas,
                expanded = showQuotaDetails,
                onToggleExpanded = { showQuotaDetails = !showQuotaDetails },
                onRefresh = onRefreshQuotas,
            )
        }

        // V7: Collapsible Subagent / Swarm Swimlanes card (upstream 953e451 / 3b6b203 / 5351836)
        if (showSwimlanes && swarms.isNotEmpty()) {
            item(key = "agents-swimlanes-card") {
                AgentsSwimlaneCard(
                    swarms = swarms,
                    onInspectSwarm = { inspectingSwarm = it },
                    onOpenFullSwarm = onOpenSwarm,
                )
            }
        }

        // V4: Agent Search & Filter bar
        if (agents.isNotEmpty()) {
            item(key = "agent-search-filter-bar") {
                AgentSearchAndFilterBar(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    options = filterOptions,
                    selectedKey = selectedFilterMode.name,
                    onSelectKey = { key ->
                        selectedFilterMode = AgentFilterMode.entries.firstOrNull { it.name == key }
                            ?: AgentFilterMode.ALL
                    },
                )
            }
        }

        // Inline Needs You triage deck at top (just like Kevin iOS!)
        if (visibleNeedsYou.isNotEmpty()) {
            item {
                Text(
                    text = "NEEDS YOU (${visibleNeedsYou.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = KevinColors.StatusNeedsYou,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            items(visibleNeedsYou.take(3), key = { "needs-${it.agent.surfaceId}" }) { item ->
                LaunchedEffect(item.agent.surfaceId) {
                    if (item.prompt == null && !item.isEnriching) {
                        onEnrichPrompt(item.agent.surfaceId)
                    }
                }
                NeedsYouInlineCard(
                    item = item,
                    onSubmitChoice = { choice -> onSubmitChoice(item.agent.surfaceId, choice) },
                    onOpenChat = { onOpenAgent(item.agent.surfaceId, DetailSurface.CHAT) },
                    onOpenTerminal = { onOpenAgent(item.agent.surfaceId, DetailSurface.TERMINAL) },
                    onDismiss = { onDismissBlocked(item.agent.surfaceId) },
                    onPersistAgyRule = { rulesText, approve ->
                        onPersistAgyRule(item.agent.surfaceId, item.agent.cwd, rulesText, approve)
                    },
                    onAmendCommandPrompt = { note ->
                        onAmendCommandPrompt(item.agent.surfaceId, note)
                    },
                )
            }
        }

        if (agents.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = KevinColors.Surface),
                    border = BorderStroke(1.dp, KevinColors.Border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                        Text(
                            text = "No cmux panes reported yet. Start cmux on your Mac or pull down to refresh.",
                            style = MaterialTheme.typography.bodySmall,
                            color = KevinColors.TextSecondary,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            } else if (filteredAgents.isEmpty()) {
                item(key = "empty-filter-result") {
                    val queryLabel = searchQuery.trim().ifEmpty { selectedFilterMode.label }
                    Card(
                        colors = CardDefaults.cardColors(containerColor = KevinColors.Surface),
                        border = BorderStroke(1.dp, KevinColors.Border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "No agents match '$queryLabel'",
                                style = MaterialTheme.typography.bodyMedium,
                                color = KevinColors.TextPrimary,
                            )
                            OutlinedButton(
                                onClick = {
                                    searchQuery = ""
                                    selectedFilterMode = AgentFilterMode.ALL
                                },
                                border = BorderStroke(1.dp, KevinColors.Accent.copy(alpha = 0.6f)),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                Text("Clear filter", color = KevinColors.Accent)
                            }
                        }
                    }
                }
            } else {
                if (pinnedAgents.isNotEmpty()) {
                    item(key = "group-__pinned__") {
                        AgentGroupSection(
                            group = AgentGroupBucket(
                                key = "__pinned__",
                                title = "Pinned",
                                order = -1,
                                defaultCollapsed = false,
                                agents = pinnedAgents,
                            ),
                            isPinnedSection = true,
                            isCollapsed = pinnedCollapsed,
                            pinnedSurfaceIds = pinnedSurfaceIds,
                            customTitles = customTitles,
                            diffstatsByCwd = diffstatsByCwd,
                            onToggleCollapse = { pinnedCollapsed = !pinnedCollapsed },
                            onOpenAgent = onOpenAgent,
                            onTogglePin = onTogglePin,
                            onRequestRename = { renamingAgent = it },
                            onStopAgent = onStopAgent,
                            onRequestClose = { closingAgent = it },
                        )
                    }
                }
                items(agentGroups, key = { "group-${it.key}" }) { group ->
                    val hasUrgent = group.agents.any { it.status == AgentStatus.BLOCKED || it.status == AgentStatus.ERROR }
                    val isCollapsed = collapsedGroups[group.key] ?: (group.defaultCollapsed && !hasUrgent)
                    AgentGroupSection(
                        group = group,
                        isPinnedSection = false,
                        isCollapsed = isCollapsed,
                        pinnedSurfaceIds = pinnedSurfaceIds,
                        customTitles = customTitles,
                        diffstatsByCwd = diffstatsByCwd,
                        onToggleCollapse = { collapsedGroups[group.key] = !isCollapsed },
                        onOpenAgent = onOpenAgent,
                        onTogglePin = onTogglePin,
                        onRequestRename = { renamingAgent = it },
                        onStopAgent = onStopAgent,
                        onRequestClose = { closingAgent = it },
                    )
                }
            }
        }
    }

    if (showNewAgentSheet) {
        NewAgentSheetDialog(
            recentCwds = recentCwds,
            existingWorkspaces = existingWorkspaces,
            isSubmitting = isCreatingAgent,
            errorMessage = createAgentError,
            onDismiss = {
                if (!isCreatingAgent) {
                    onClearCreateAgentError()
                    showNewAgentSheet = false
                }
            },
            onCreate = { preset, cwd, title, workspaceId ->
                onCreateNewAgent(preset, cwd, title, workspaceId)
            },
        )
    }

    renamingAgent?.let { target ->
        val currentTitle = customTitles[target.surfaceId]?.takeIf { it.isNotBlank() } ?: target.displayName
        val hasCustom = target.surfaceId in customTitles
        RenameAgentDialog(
            currentTitle = currentTitle,
            onDismiss = { renamingAgent = null },
            onSave = { newTitle ->
                onRenameAgent(target.surfaceId, newTitle)
                renamingAgent = null
            },
            onResetDefault = if (hasCustom) {
                {
                    onResetAgentTitle(target.surfaceId)
                    renamingAgent = null
                }
            } else {
                null
            },
        )
    }

    closingAgent?.let { target ->
        val title = customTitles[target.surfaceId]?.takeIf { it.isNotBlank() } ?: target.displayName
        CloseAgentConfirmDialog(
            agentTitle = title,
            isWorking = target.status == AgentStatus.WORKING,
            onDismiss = { closingAgent = null },
            onConfirm = { force ->
                onCloseAgent(target.surfaceId, force)
                closingAgent = null
            },
        )
    }

    inspectingSwarm?.let { room ->
        AgentSwimlaneSheetDialog(
            room = room,
            onOpenFullSwarm = { onOpenSwarm(room.brain) },
            onDismiss = { inspectingSwarm = null },
        )
    }
}

data class AgentGroupBucket(
    val key: String,
    val title: String,
    val order: Int,
    val defaultCollapsed: Boolean,
    val agents: List<AgentItem>,
)

internal fun groupAgentsForDisplay(agents: List<AgentItem>): List<AgentGroupBucket> {
    if (agents.isEmpty()) return emptyList()
    val hasExplicitCmuxGroups = agents.any { !it.groupName.isNullOrBlank() }

    val grouped = linkedMapOf<String, MutableList<AgentItem>>()
    val meta = mutableMapOf<String, Triple<String, Int, Boolean>>()

    for (agent in agents) {
        val key: String
        val title: String
        val order: Int
        val collapsed: Boolean

        if (!agent.groupName.isNullOrBlank()) {
            key = "cmux:${agent.groupId ?: agent.groupName}"
            title = agent.groupName
            order = agent.groupOrder
            collapsed = agent.groupCollapsedByDefault
        } else if (!hasExplicitCmuxGroups && !agent.repoName.isNullOrBlank()) {
            key = "repo:${agent.repoName}"
            title = agent.repoName
            order = Int.MAX_VALUE - 1
            collapsed = false
        } else {
            key = "ungrouped"
            title = if (hasExplicitCmuxGroups) "Other" else "All Agents"
            order = Int.MAX_VALUE
            collapsed = false
        }

        grouped.getOrPut(key) { mutableListOf() }.add(agent)
        if (key !in meta) {
            meta[key] = Triple(title, order, collapsed)
        }
    }

    return grouped.entries.map { (key, list) ->
        val (title, order, collapsed) = meta[key]!!
        AgentGroupBucket(
            key = key,
            title = title,
            order = order,
            defaultCollapsed = collapsed,
            agents = list,
        )
    }.sortedWith(compareBy<AgentGroupBucket> { it.order }.thenBy { it.title.lowercase() })
}

@Composable
private fun AgentGroupSection(
    group: AgentGroupBucket,
    isPinnedSection: Boolean = false,
    isCollapsed: Boolean,
    pinnedSurfaceIds: Set<String> = emptySet(),
    customTitles: Map<String, String> = emptyMap(),
    diffstatsByCwd: Map<String, RepoDiffstat> = emptyMap(),
    onToggleCollapse: () -> Unit,
    onOpenAgent: (surfaceId: String, surface: DetailSurface) -> Unit,
    onTogglePin: (String) -> Unit = {},
    onRequestRename: (AgentItem) -> Unit = {},
    onStopAgent: (String) -> Unit = {},
    onRequestClose: (AgentItem) -> Unit = {},
) {
    val groupDotColor = when {
        group.agents.any { it.status == AgentStatus.BLOCKED } -> KevinColors.StatusNeedsYou
        group.agents.any { it.status == AgentStatus.ERROR } -> KevinColors.StatusError
        group.agents.any { it.status == AgentStatus.WORKING } -> KevinColors.StatusWorking
        else -> null
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onToggleCollapse)
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = if (isCollapsed) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Default.ExpandMore,
                contentDescription = if (isCollapsed) "Expand group" else "Collapse group",
                tint = KevinColors.TextMuted,
                modifier = Modifier.size(18.dp),
            )
            if (isPinnedSection) {
                Icon(
                    imageVector = Icons.Default.PushPin,
                    contentDescription = null,
                    tint = KevinColors.Accent,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = group.title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = if (isPinnedSection) KevinColors.Accent else KevinColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (groupDotColor != null) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(groupDotColor),
                )
            }
            Text(
                text = "${group.agents.size}",
                style = MaterialTheme.typography.labelSmall,
                color = KevinColors.TextMuted,
                modifier = Modifier.padding(end = 4.dp),
            )
        }

        if (!isCollapsed) {
            Surface(
                color = KevinColors.Surface,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(
                    1.dp,
                    if (isPinnedSection) KevinColors.Accent.copy(alpha = 0.45f) else KevinColors.Border.copy(alpha = 0.7f),
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    group.agents.forEachIndexed { idx, agent ->
                        val isPinned = agent.surfaceId in pinnedSurfaceIds
                        val displayTitle = customTitles[agent.surfaceId]?.takeIf { it.isNotBlank() } ?: agent.displayName
                        val diffstat = agent.cwd.takeIf { it.isNotBlank() }?.let { diffstatsByCwd[it] }
                        AgentRowItem(
                            agent = agent,
                            displayTitle = displayTitle,
                            isPinned = isPinned,
                            diffstat = diffstat,
                            onClickChat = { onOpenAgent(agent.surfaceId, DetailSurface.CHAT) },
                            onClickTerminal = { onOpenAgent(agent.surfaceId, DetailSurface.TERMINAL) },
                            onClickDiffs = { onOpenAgent(agent.surfaceId, DetailSurface.DIFFS) },
                            onTogglePin = { onTogglePin(agent.surfaceId) },
                            onRename = { onRequestRename(agent) },
                            onStop = { onStopAgent(agent.surfaceId) },
                            onClose = { onRequestClose(agent) },
                        )
                        if (idx < group.agents.lastIndex) {
                            HorizontalDivider(
                                color = KevinColors.Border.copy(alpha = 0.45f),
                                modifier = Modifier.padding(horizontal = 12.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AgentStatusDot(status: AgentStatus, sizeDp: Int = 9) {
    val color = statusColor(status)
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(color),
    )
}

fun statusColor(status: AgentStatus): Color = when (status) {
    AgentStatus.BLOCKED -> KevinColors.StatusNeedsYou
    AgentStatus.ERROR -> KevinColors.StatusError
    AgentStatus.WORKING -> KevinColors.StatusWorking
    AgentStatus.DONE -> KevinColors.StatusReview
    AgentStatus.IDLE -> KevinColors.StatusIdle
    AgentStatus.UNKNOWN -> KevinColors.TextMuted
}

@Composable
private fun QuotaHeadroomStrip(
    quotas: List<ProviderQuota>,
    isLoading: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onRefresh: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item {
                Surface(
                    onClick = if (quotas.isEmpty()) onRefresh else onToggleExpanded,
                    color = KevinColors.Surface,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, KevinColors.Border),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            Icons.Default.Speed,
                            contentDescription = null,
                            tint = KevinColors.TextSecondary,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = if (isLoading) "Quota…" else if (quotas.isEmpty()) "Check Quota" else "Quota",
                            style = MaterialTheme.typography.labelSmall,
                            color = KevinColors.TextSecondary,
                        )
                    }
                }
            }
            items(quotas, key = { it.provider }) { q ->
                val rem = q.minRemainingPercent ?: 100
                val borderColor = quotaRemainingColor(rem)
                val compactWindows = q.windows.take(2)
                Surface(
                    onClick = onToggleExpanded,
                    color = borderColor.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, borderColor.copy(alpha = 0.38f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            text = q.provider,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = KevinColors.TextPrimary,
                        )
                        if (compactWindows.size >= 2) {
                            compactWindows.forEachIndexed { idx, w ->
                                if (idx > 0) {
                                    Text(
                                        text = "·",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = KevinColors.TextMuted,
                                    )
                                }
                                val shortLabel = shortQuotaWindowLabel(w.label)
                                Text(
                                    text = if (shortLabel.isNotEmpty()) "$shortLabel ${w.remainingPercent}%" else "${w.remainingPercent}%",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = quotaRemainingColor(w.remainingPercent),
                                )
                            }
                        } else {
                            Text(
                                text = "${rem}%",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = borderColor,
                            )
                        }
                    }
                }
            }
        }

        if (expanded && quotas.isNotEmpty()) {
            Card(
                colors = CardDefaults.cardColors(containerColor = KevinColors.Surface),
                border = BorderStroke(1.dp, KevinColors.Border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Subscription Headroom", style = MaterialTheme.typography.titleSmall, color = KevinColors.TextPrimary)
                        RefreshHeaderButton(
                            isRefreshing = isLoading,
                            onClick = onRefresh,
                            contentDescription = "Refresh quota",
                            buttonSize = 26.dp,
                            iconSize = 16.dp,
                        )
                    }
                    quotas.forEach { provider ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(provider.provider, style = MaterialTheme.typography.labelMedium, color = KevinColors.TextPrimary)
                            provider.windows.forEach { w ->
                                val barColor = quotaRemainingColor(w.remainingPercent)
                                val resetLabel = dev.kevin.android.ssh.QuotaFetcher.formatResetCountdown(w.resetsAt)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = if (resetLabel != null) "${w.label} · $resetLabel" else w.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = KevinColors.TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text("${w.remainingPercent}% left", style = MaterialTheme.typography.labelSmall, color = barColor)
                                }
                                LinearProgressIndicator(
                                    progress = { (w.remainingPercent / 100f).coerceIn(0f, 1f) },
                                    color = barColor,
                                    trackColor = KevinColors.SurfaceHighlight,
                                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AgentRowItem(
    agent: AgentItem,
    displayTitle: String = agent.displayName,
    isPinned: Boolean = false,
    diffstat: RepoDiffstat? = null,
    onClickChat: () -> Unit,
    onClickTerminal: () -> Unit,
    onClickDiffs: () -> Unit,
    onTogglePin: () -> Unit = {},
    onRename: () -> Unit = {},
    onStop: () -> Unit = {},
    onClose: () -> Unit = {},
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClickChat)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // Line 1: status dot, display name, pin badge, harness pill, unread dot, relative time
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            AgentStatusDot(agent.status)
            Text(
                text = displayTitle,
                style = MaterialTheme.typography.titleSmall,
                color = KevinColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (isPinned) {
                Icon(
                    imageVector = Icons.Default.PushPin,
                    contentDescription = "Pinned",
                    tint = KevinColors.Accent,
                    modifier = Modifier.size(13.dp),
                )
            }
            if (!agent.agentSource.isNullOrBlank()) {
                Text(
                    text = agent.agentSource,
                    style = MaterialTheme.typography.labelSmall,
                    color = KevinColors.TextMuted,
                )
            }
            if (diffstat?.hasChanges == true) {
                DiffstatBadge(
                    additions = diffstat.additions,
                    deletions = diffstat.deletions,
                    changedFiles = diffstat.changedFiles,
                )
            }
            if (agent.isUnread) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(KevinColors.StatusReview),
                )
            }
            Text(
                text = formatRelativeTime(agent.lastActivityMs),
                style = MaterialTheme.typography.labelSmall,
                color = KevinColors.TextMuted,
            )
        }

        // Line 2: prominent repo/workspace token + secondary cwd + quick surface icons + overflow menu
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val cleanWs = AgentItem.stripLeadingStatusGlyphs(agent.workspaceTitle)
            val primaryRepo = agent.repoName?.takeIf { it.isNotBlank() }
                ?: cleanWs.takeIf { it.isNotBlank() && it != displayTitle && it != agent.groupName }
            val secondaryParts = buildList {
                if (cleanWs.isNotBlank() && cleanWs != displayTitle && cleanWs != agent.groupName && cleanWs != primaryRepo) {
                    add(cleanWs)
                }
                if (agent.shortCwd.isNotBlank() && agent.shortCwd != primaryRepo) {
                    add(agent.shortCwd)
                }
            }.joinToString(" · ")

            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (!primaryRepo.isNullOrBlank()) {
                    Icon(
                        imageVector = Icons.Default.Folder,
                        contentDescription = null,
                        tint = KevinColors.TextSecondary,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = primaryRepo,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = KevinColors.TextPrimary.copy(alpha = 0.9f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (secondaryParts.isNotBlank()) {
                        Text(
                            text = "· $secondaryParts",
                            style = MaterialTheme.typography.bodySmall,
                            color = KevinColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                } else {
                    Text(
                        text = secondaryParts.ifBlank { agent.hostName },
                        style = MaterialTheme.typography.bodySmall,
                        color = KevinColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
            IconButton(
                onClick = onClickChat,
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    Icons.Default.ChatBubbleOutline,
                    contentDescription = "Open Chat",
                    tint = KevinColors.TextSecondary,
                    modifier = Modifier.size(16.dp),
                )
            }
            IconButton(
                onClick = onClickTerminal,
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    Icons.Default.Terminal,
                    contentDescription = "Open Terminal",
                    tint = KevinColors.TextSecondary,
                    modifier = Modifier.size(16.dp),
                )
            }
            IconButton(
                onClick = onClickDiffs,
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    Icons.Default.Difference,
                    contentDescription = "Open Diffs",
                    tint = KevinColors.TextSecondary,
                    modifier = Modifier.size(16.dp),
                )
            }
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "Agent actions",
                        tint = KevinColors.TextSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = KevinColors.SurfaceElevated,
                ) {
                    DropdownMenuItem(
                        text = { Text(if (isPinned) "Unpin" else "Pin", color = KevinColors.TextPrimary) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.PushPin,
                                contentDescription = null,
                                tint = if (isPinned) KevinColors.Accent else KevinColors.TextSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onTogglePin()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Rename", color = KevinColors.TextPrimary) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = null,
                                tint = KevinColors.TextSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onRename()
                        },
                    )
                    if (agent.status == AgentStatus.WORKING) {
                        DropdownMenuItem(
                            text = { Text("Stop Agent", color = KevinColors.StatusError) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Stop,
                                    contentDescription = null,
                                    tint = KevinColors.StatusError,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onStop()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Close Pane", color = KevinColors.StatusError) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = null,
                                tint = KevinColors.StatusError,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onClose()
                        },
                    )
                }
            }
        }

        // Line 3: concise 1-2 line summary preview
        val summaryText = agent.summary?.text?.takeIf { it.isNotBlank() }
        if (summaryText != null) {
            Text(
                text = summaryText,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontWeight = if (agent.status == AgentStatus.BLOCKED) FontWeight.Medium else FontWeight.Normal,
                ),
                color = if (agent.status == AgentStatus.BLOCKED) {
                    KevinColors.StatusNeedsYou
                } else {
                    KevinColors.TextMuted
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

fun formatRelativeTime(timestampMs: Long): String {
    if (timestampMs <= 0L) return ""
    val diffSec = ((System.currentTimeMillis() - timestampMs) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60 -> "${diffSec}s"
        diffSec < 3600 -> "${diffSec / 60}m"
        diffSec < 86400 -> "${diffSec / 3600}h"
        else -> "${diffSec / 86400}d"
    }
}

private fun quotaRemainingColor(remainingPercent: Int): Color = when {
    remainingPercent <= 15 -> KevinColors.StatusError
    remainingPercent <= 40 -> KevinColors.StatusNeedsYou
    else -> KevinColors.StatusWorking
}

internal fun shortQuotaWindowLabel(label: String): String {
    val l = label.trim().lowercase()
    return when {
        l.contains("5h") || l.contains("5-hour") || l.contains("5 hour") -> "5h"
        l.contains("7d") || l.contains("7-day") || l.contains("7 day") || l.contains("weekly") -> "7d"
        l.contains("daily") || l.contains("24h") -> "24h"
        l.contains("flash") -> "flash"
        l.contains("pro") -> "pro"
        else -> label.trim().take(6)
    }
}
