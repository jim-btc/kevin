package dev.kevin.android.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.kevin.android.data.HostStore
import dev.kevin.android.model.ActionQueueEngine
import dev.kevin.android.model.ActionQueueItem
import dev.kevin.android.model.AgentItem
import dev.kevin.android.model.AgentStatus
import dev.kevin.android.model.AgentSummary
import dev.kevin.android.model.CmuxGrid
import dev.kevin.android.model.ConnectionState
import dev.kevin.android.model.HostProfile
import dev.kevin.android.model.ProjectedTranscriptRow
import dev.kevin.android.model.PromptChoice
import dev.kevin.android.model.PromptSnapshot
import dev.kevin.android.model.SwarmRoomSnapshot
import dev.kevin.android.model.SwarmSource
import dev.kevin.android.service.KevinMonitorService
import dev.kevin.android.ssh.CmuxClient
import dev.kevin.android.ssh.CmuxConnectionStatus
import dev.kevin.android.ssh.GitChangedFile
import dev.kevin.android.ssh.GitDiffClient
import dev.kevin.android.ssh.GitRepoDiffState
import dev.kevin.android.ssh.InventorySnapshot
import dev.kevin.android.ssh.KevindClient
import dev.kevin.android.ssh.PromptParser
import dev.kevin.android.ssh.ProviderQuota
import dev.kevin.android.ssh.PtyShellStream
import dev.kevin.android.ssh.QuotaFetcher
import dev.kevin.android.ssh.SshSessionManager
import dev.kevin.android.ssh.SwarmCliClient
import dev.kevin.android.ssh.UnixSocketBridge
import dev.kevin.android.ssh.UnreadDeltaEvent
import dev.kevin.android.terminal.TerminalBuffer
import dev.kevin.android.terminal.TerminalSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

enum class DetailSurface {
    CHAT,
    TERMINAL,
    DIFFS,
}

data class ChatSessionState(
    val surfaceId: String = "",
    val transcriptPath: String? = null,
    val rows: List<ProjectedTranscriptRow> = emptyList(),
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val hasMoreOlder: Boolean = false,
    val error: String? = null,
    val isSending: Boolean = false,
)

class KevinViewModel(application: Application) : AndroidViewModel(application) {
    private val hostStore = HostStore(application)
    private val clientId = hostStore.getOrCreateClientId()
    private val ssh = SshSessionManager()

    private var unixBridge: UnixSocketBridge? = null
    private var kevind: KevindClient? = null
    private var cmux: CmuxClient? = null
    private var collectorJobs = mutableListOf<Job>()

    private var ptyShell: PtyShellStream? = null
    private var ptyReaderJob: Job? = null
    private var ptyResizeJob: Job? = null
    private val ptyWriteMutex = Mutex()
    private var connectJob: Job? = null
    private var chatLoadJob: Job? = null
    private var diffLoadJob: Job? = null
    private val fallbackTerminalBuffer = TerminalBuffer(initialCols = 80, initialRows = 28)

    private val _hosts = MutableStateFlow(hostStore.loadHosts())
    val hosts: StateFlow<List<HostProfile>> = _hosts

    private val _lastHostId = MutableStateFlow(hostStore.getLastHostId())
    val lastHostId: StateFlow<String?> = _lastHostId

    private val _activeHost = MutableStateFlow<HostProfile?>(null)
    val activeHost: StateFlow<HostProfile?> = _activeHost

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connectionState: StateFlow<ConnectionState> = _connectionState

    private val _rawCmuxAgents = MutableStateFlow<List<AgentItem>>(emptyList())
    private val _helperInventory = MutableStateFlow(InventorySnapshot())
    private val _unreadState = MutableStateFlow(UnreadDeltaEvent(0, 0L, emptyMap()))
    private val _promptsBySurface = MutableStateFlow<Map<String, PromptSnapshot>>(emptyMap())
    private val _dismissedBlockedAt = MutableStateFlow<Map<String, Long>>(emptyMap())
    private val _enrichingSurfaces = MutableStateFlow<Set<String>>(emptySet())
    private val _transcriptPaths = MutableStateFlow<Map<String, String>>(emptyMap())

    private val _cmuxGrids = MutableStateFlow<Map<String, CmuxGrid>>(emptyMap())
    val cmuxGrids: StateFlow<Map<String, CmuxGrid>> = _cmuxGrids

    private val _fallbackShellSnapshot = MutableStateFlow(fallbackTerminalBuffer.snapshot())
    val fallbackShellSnapshot: StateFlow<TerminalSnapshot> = _fallbackShellSnapshot

    private val _fallbackShellConnected = MutableStateFlow(false)
    val fallbackShellConnected: StateFlow<Boolean> = _fallbackShellConnected

    private val _chatState = MutableStateFlow(ChatSessionState())
    val chatState: StateFlow<ChatSessionState> = _chatState

    private val _selectedSurfaceId = MutableStateFlow<String?>(null)
    val selectedSurfaceId: StateFlow<String?> = _selectedSurfaceId

    private val _detailSurface = MutableStateFlow(DetailSurface.CHAT)
    val detailSurface: StateFlow<DetailSurface> = _detailSurface

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage

    // V2: Quota Headroom, Git Diffs/Files, Swarms, Background Alerts
    private val _quotas = MutableStateFlow<List<ProviderQuota>>(emptyList())
    val quotas: StateFlow<List<ProviderQuota>> = _quotas

    private val _isLoadingQuotas = MutableStateFlow(false)
    val isLoadingQuotas: StateFlow<Boolean> = _isLoadingQuotas

    private val _diffState = MutableStateFlow(GitRepoDiffState())
    val diffState: StateFlow<GitRepoDiffState> = _diffState

    private val _swarms = MutableStateFlow<List<SwarmRoomSnapshot>>(emptyList())
    val swarms: StateFlow<List<SwarmRoomSnapshot>> = _swarms

    private val _selectedSwarmBrain = MutableStateFlow<String?>(null)
    val selectedSwarm: StateFlow<SwarmRoomSnapshot?> = combine(_swarms, _selectedSwarmBrain) { list, brain ->
        if (brain == null) null else list.firstOrNull { it.brain == brain }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _isLoadingSwarms = MutableStateFlow(false)
    val isLoadingSwarms: StateFlow<Boolean> = _isLoadingSwarms

    private val _isRefreshingSwarmDetail = MutableStateFlow(false)
    val isRefreshingSwarmDetail: StateFlow<Boolean> = _isRefreshingSwarmDetail

    private val _isRefreshingAgents = MutableStateFlow(false)
    val isRefreshingAgents: StateFlow<Boolean> = _isRefreshingAgents

    private val _isRefreshingQueue = MutableStateFlow(false)
    val isRefreshingQueue: StateFlow<Boolean> = _isRefreshingQueue

    private val _backgroundAlertsEnabled = MutableStateFlow(hostStore.isBackgroundAlertsEnabled())
    val backgroundAlertsEnabled: StateFlow<Boolean> = _backgroundAlertsEnabled

    private val lastAlertedStatus = mutableMapOf<String, AgentStatus>()

    val agents: StateFlow<List<AgentItem>> = combine(
        _rawCmuxAgents,
        _helperInventory,
        _unreadState,
        _transcriptPaths,
        _dismissedBlockedAt,
    ) { rawList, helperInv, unreadEv, pathMap, dismissedBlocked ->
        val statusPanes = helperInv.statuses?.panes.orEmpty().entries.associate { it.key.lowercase() to it.value }
        val summaryPanes = helperInv.summaries?.panes.orEmpty().entries.associate { it.key.lowercase() to it.value }

        rawList.map { agent ->
            val sidKey = agent.surfaceId.lowercase()
            val hStatus = statusPanes[sidKey]
            val hSummary = summaryPanes[sidKey]
            val mergedSummary = hSummary?.let {
                AgentSummary(it.k, it.text, it.at)
            } ?: agent.summary

            val lastActivity = maxOf(agent.lastActivityMs, mergedSummary?.atMs ?: 0L)
            var resolvedStatus = AgentStatus.resolve(
                agentState = agent.rawAgentState,
                helperStatus = hStatus?.status,
                summaryKind = mergedSummary?.kind,
                hasAgentSource = !agent.agentSource.isNullOrBlank(),
            )
            // If user dismissed this blocked alert or live screen inspection proved the terminal is idle,
            // suppress stale BLOCKED until newer activity arrives.
            val dismissedAt = dismissedBlocked[agent.surfaceId]
            if (resolvedStatus == AgentStatus.BLOCKED && dismissedAt != null && lastActivity <= dismissedAt) {
                resolvedStatus = AgentStatus.IDLE
            }
            val wm = unreadEv.watermarks[agent.wireAgentId]
            val isUnread = when {
                wm != null -> wm.unread
                unreadEv.markAllReadAt > 0L && agent.lastActivityMs <= unreadEv.markAllReadAt -> false
                else -> agent.isUnread
            }
            val sessionId = hStatus?.session ?: hSummary?.session ?: agent.sessionId
            val resolvedPid = hStatus?.pid ?: hSummary?.pid ?: agent.foregroundPid
            agent.copy(
                status = resolvedStatus,
                summary = mergedSummary,
                isUnread = isUnread,
                sessionId = sessionId,
                foregroundPid = resolvedPid,
                transcriptPath = pathMap[agent.surfaceId] ?: agent.transcriptPath,
                waitingSinceMs = mergedSummary?.atMs ?: agent.waitingSinceMs,
                lastActivityMs = lastActivity,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val actionQueue: StateFlow<List<ActionQueueItem>> = combine(
        agents,
        _promptsBySurface,
        _enrichingSurfaces,
    ) { agentList, prompts, enriching ->
        ActionQueueEngine.buildQueue(agentList, prompts, enriching)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun clearToast() {
        _toastMessage.value = null
    }

    private fun showToast(msg: String) {
        _toastMessage.value = msg
    }

    fun saveHost(profile: HostProfile) {
        val withId = if (profile.id.isBlank()) {
            profile.copy(id = UUID.randomUUID().toString())
        } else {
            profile
        }
        _hosts.value = hostStore.upsertHost(withId)
    }

    fun deleteHost(hostId: String) {
        if (_activeHost.value?.id == hostId) disconnect()
        _hosts.value = hostStore.deleteHost(hostId)
    }

    fun connectHost(profile: HostProfile) {
        connectJob?.cancel()
        connectJob = viewModelScope.launch(Dispatchers.IO) {
            disconnectInternal()
            _activeHost.value = profile
            _lastHostId.value = profile.id
            hostStore.setLastHostId(profile.id)
            _connectionState.value = ConnectionState.Connecting("Connecting to ${profile.username}@${profile.host}…")

            try {
                ssh.connect(profile)
                _connectionState.value = ConnectionState.Connecting("Starting kevind & cmux bridges…")

                // 1. Start kevind Unix socket bridge + WebSocket client
                val bridge = ssh.startUnixSocketBridge(viewModelScope, profile.helperSocketPath)
                unixBridge = bridge
                val kClient = KevindClient(viewModelScope, bridge.localPort)
                kevind = kClient
                kClient.start()

                // 2. Start cmux host loop using Kevin's exact bundled Python script
                val loopSource = getApplication<Application>().assets
                    .open("cmux_host_loop.py")
                    .bufferedReader(Charsets.UTF_8)
                    .use { it.readText() }

                val cClient = CmuxClient(
                    scope = viewModelScope,
                    ssh = ssh,
                    hostId = profile.id,
                    hostName = profile.name.ifBlank { profile.host },
                    clientId = clientId,
                    hostLoopPythonSource = loopSource,
                )
                cmux = cClient
                cClient.start()

                // Collect flows
                collectorJobs += viewModelScope.launch {
                    cClient.rawAgents.collect { _rawCmuxAgents.value = it }
                }
                collectorJobs += viewModelScope.launch {
                    cClient.grids.collect { _cmuxGrids.value = it }
                }
                collectorJobs += viewModelScope.launch {
                    kClient.inventory.collect { _helperInventory.value = it }
                }
                collectorJobs += viewModelScope.launch {
                    kClient.unread.collect { _unreadState.value = it }
                }
                collectorJobs += viewModelScope.launch {
                    kClient.chatUpdates.collect { update ->
                        val cur = _chatState.value
                        if (cur.transcriptPath == update.path) {
                            val mergedRows = if (update.reset) {
                                update.rows
                            } else {
                                val existingSeqs = cur.rows.map { it.seq }.toHashSet()
                                cur.rows + update.rows.filterNot { it.seq in existingSeqs }
                            }
                            _chatState.value = cur.copy(rows = mergedRows)
                        }
                    }
                }
                collectorJobs += viewModelScope.launch {
                    kClient.swarmUpdates.collect { incoming ->
                        upsertSwarmSnapshot(incoming)
                    }
                }
                collectorJobs += viewModelScope.launch {
                    agents.collect { list ->
                        handleAgentNotifications(list, profile.name.ifBlank { profile.host })
                    }
                }
                // Kick off initial V2 quota & swarm discovery in background
                refreshQuotas()
                refreshSwarms()
                collectorJobs += viewModelScope.launch {
                    combine(cClient.status, kClient.connected) { cmuxStatus, kevindOk ->
                        val cmuxOk = cmuxStatus is CmuxConnectionStatus.Connected
                        val warn = (cmuxStatus as? CmuxConnectionStatus.Unavailable)?.detail
                        ConnectionState.Connected(
                            hostName = profile.name.ifBlank { profile.host },
                            cmuxConnected = cmuxOk,
                            kevindConnected = kevindOk,
                            cmuxWarning = warn,
                        )
                    }.collect { _connectionState.value = it }
                }
            } catch (t: Throwable) {
                disconnectInternal()
                _connectionState.value = ConnectionState.Error(t.message ?: "SSH connection failed")
            }
        }
    }

    fun disconnect() {
        connectJob?.cancel()
        connectJob = null
        viewModelScope.launch(Dispatchers.IO) {
            disconnectInternal()
            _activeHost.value = null
            _connectionState.value = ConnectionState.Disconnected
        }
    }

    private fun disconnectInternal() {
        chatLoadJob?.cancel()
        chatLoadJob = null
        diffLoadJob?.cancel()
        diffLoadJob = null
        collectorJobs.forEach { it.cancel() }
        collectorJobs.clear()
        closeFallbackShell()
        runCatching { cmux?.close() }
        cmux = null
        runCatching { kevind?.close() }
        kevind = null
        runCatching { unixBridge?.close() }
        unixBridge = null
        ssh.disconnect()
        _rawCmuxAgents.value = emptyList()
        _cmuxGrids.value = emptyMap()
        _promptsBySurface.value = emptyMap()
        _dismissedBlockedAt.value = emptyMap()
        _chatState.value = ChatSessionState()
        _diffState.value = GitRepoDiffState()
        _swarms.value = emptyList()
        _selectedSwarmBrain.value = null
        _quotas.value = emptyList()
        _isRefreshingAgents.value = false
        _isRefreshingQueue.value = false
        _isLoadingSwarms.value = false
        _isRefreshingSwarmDetail.value = false
        lastAlertedStatus.clear()
        KevinMonitorService.stop(getApplication())
    }

    private suspend inline fun runWithMinRefreshDuration(
        minDurationMs: Long = 450L,
        crossinline block: suspend () -> Unit,
    ) {
        val started = System.currentTimeMillis()
        try {
            block()
        } finally {
            val elapsed = System.currentTimeMillis() - started
            if (elapsed < minDurationMs) {
                delay(minDurationMs - elapsed)
            }
        }
    }

    fun refreshInventory() {
        if (_isRefreshingAgents.value) return
        if (!ssh.isConnected) {
            _activeHost.value?.let { connectHost(it) }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _isRefreshingAgents.value = true
            try {
                runWithMinRefreshDuration {
                    coroutineScope {
                        launch { runCatching { cmux?.refreshInventory() } }
                        launch { runCatching { kevind?.subscribeInventory() } }
                        launch { runCatching { kevind?.subscribeUnread() } }
                    }
                    refreshQuotas()
                }
            } finally {
                _isRefreshingAgents.value = false
            }
        }
    }

    fun refreshQueue() {
        if (_isRefreshingQueue.value) return
        if (!ssh.isConnected) {
            _activeHost.value?.let { connectHost(it) }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _isRefreshingQueue.value = true
            try {
                runWithMinRefreshDuration {
                    coroutineScope {
                        launch { runCatching { cmux?.refreshInventory() } }
                        launch { runCatching { kevind?.subscribeInventory() } }
                        launch { runCatching { kevind?.subscribeUnread() } }
                        val blockedIds = actionQueue.value
                            .filter { it.kind == dev.kevin.android.model.ActionQueueKind.BLOCKED }
                            .map { it.agent.surfaceId }
                        for (sid in blockedIds) {
                            launch {
                                runCatching { cmux?.readLiveGrid(sid) }
                                    .getOrNull()
                                    ?.let { grid ->
                                        applyParsedPrompt(sid, PromptParser.parse(grid))
                                    }
                            }
                        }
                    }
                }
            } finally {
                _isRefreshingQueue.value = false
            }
        }
    }

    fun openAgent(surfaceId: String, surface: DetailSurface = _detailSurface.value) {
        val prevSurface = _selectedSurfaceId.value
        if (prevSurface != null && prevSurface != surfaceId) {
            viewModelScope.launch(Dispatchers.IO) {
                cmux?.clearViewport(prevSurface)
            }
        }
        _selectedSurfaceId.value = surfaceId
        _detailSurface.value = surface

        val agent = agents.value.firstOrNull { it.surfaceId == surfaceId }
        if (agent != null && agent.isUnread) {
            markAgentRead(agent)
        }

        when (surface) {
            DetailSurface.CHAT -> openChatForSurface(surfaceId)
            DetailSurface.TERMINAL -> attachTerminal(surfaceId)
            DetailSurface.DIFFS -> loadDiffsForSurface(surfaceId)
        }
    }

    fun switchDetailSurface(surface: DetailSurface) {
        _detailSurface.value = surface
        val sid = _selectedSurfaceId.value ?: return
        when (surface) {
            DetailSurface.CHAT -> {
                viewModelScope.launch(Dispatchers.IO) { cmux?.clearViewport(sid) }
                openChatForSurface(sid)
            }
            DetailSurface.TERMINAL -> attachTerminal(sid)
            DetailSurface.DIFFS -> {
                viewModelScope.launch(Dispatchers.IO) { cmux?.clearViewport(sid) }
                loadDiffsForSurface(sid)
            }
        }
    }

    fun closeAgentDetail() {
        val sid = _selectedSurfaceId.value
        _selectedSurfaceId.value = null
        if (sid != null) {
            viewModelScope.launch(Dispatchers.IO) {
                cmux?.clearViewport(sid)
                _chatState.value.transcriptPath?.let { kevind?.unsubscribeChat(it) }
            }
        }
    }

    /** Jumps straight to the next waiting item in the Action Queue while preserving Chat/Terminal mode. */
    fun jumpToNextQueueAgent(): String? {
        val queue = actionQueue.value
        if (queue.isEmpty()) return null
        val current = _selectedSurfaceId.value
        val nextItem = queue.firstOrNull { it.agent.surfaceId != current } ?: queue.first()
        openAgent(nextItem.agent.surfaceId, _detailSurface.value)
        return nextItem.agent.surfaceId
    }

    fun markAgentRead(agent: AgentItem) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { kevind?.markRead(agent.wireAgentId) }
        }
    }

    fun dismissBlockedAgent(surfaceId: String) {
        val agent = agents.value.firstOrNull { it.surfaceId == surfaceId }
        val activityMs = agent?.lastActivityMs ?: System.currentTimeMillis()
        _dismissedBlockedAt.update { it + (surfaceId to activityMs) }
        _promptsBySurface.update { it - surfaceId }
        if (agent != null && agent.isUnread) {
            markAgentRead(agent)
        }
    }

    fun dismissQueueItem(item: ActionQueueItem) {
        if (item.kind == dev.kevin.android.model.ActionQueueKind.BLOCKED) {
            dismissBlockedAgent(item.agent.surfaceId)
        } else {
            markAgentRead(item.agent)
        }
    }

    private fun applyParsedPrompt(surfaceId: String, snap: PromptSnapshot) {
        if (snap.isIdleTerminal) {
            val activityMs = agents.value.firstOrNull { it.surfaceId == surfaceId }?.lastActivityMs
                ?: System.currentTimeMillis()
            _dismissedBlockedAt.update { it + (surfaceId to activityMs) }
            _promptsBySurface.update { it - surfaceId }
        } else {
            _promptsBySurface.update { it + (surfaceId to snap) }
        }
    }

    fun markAllRead() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { kevind?.markAllRead() }
                .onSuccess { showToast("Marked all agents read") }
        }
    }

    fun enrichPrompt(surfaceId: String) {
        if (surfaceId in _enrichingSurfaces.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _enrichingSurfaces.update { it + surfaceId }
            try {
                val grid = cmux?.readLiveGrid(surfaceId)
                if (grid != null) {
                    applyParsedPrompt(surfaceId, PromptParser.parse(grid))
                }
            } catch (_: Throwable) {
            } finally {
                _enrichingSurfaces.update { it - surfaceId }
            }
        }
    }

    fun submitPromptChoice(surfaceId: String, choice: PromptChoice) {
        val snapshot = _promptsBySurface.value[surfaceId] ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val res = cmux?.submitVerifiedChoice(surfaceId, snapshot.fingerprint, choice.key)
                ?: Result.failure(IllegalStateException("cmux not connected"))
            res.onSuccess {
                showToast("Sent \"${choice.label}\"")
                _promptsBySurface.update { it - surfaceId }
                cmux?.refreshInventory()
            }.onFailure { err ->
                showToast(err.message ?: "Prompt changed — refreshed")
                enrichPrompt(surfaceId)
            }
        }
    }

    // --- Chat Timeline ---

    private fun openChatForSurface(surfaceId: String) {
        chatLoadJob?.cancel()
        chatLoadJob = viewModelScope.launch(Dispatchers.IO) {
            val prevPath = _chatState.value.transcriptPath
            if (prevPath != null) {
                kevind?.unsubscribeChat(prevPath)
            }
            _chatState.value = ChatSessionState(surfaceId = surfaceId, isLoading = true)

            // Also grab live grid so prompt bar & idle-check work immediately
            runCatching { cmux?.readLiveGrid(surfaceId) }?.getOrNull()?.let { grid ->
                applyParsedPrompt(surfaceId, PromptParser.parse(grid))
            }

            if (_selectedSurfaceId.value != surfaceId) return@launch
            val agent = agents.value.firstOrNull { it.surfaceId == surfaceId }
            val path = agent?.transcriptPath ?: discoverTranscriptPath(agent)
            if (_selectedSurfaceId.value != surfaceId) return@launch
            if (path == null) {
                _chatState.value = ChatSessionState(
                    surfaceId = surfaceId,
                    isLoading = false,
                    error = "No structured transcript file found for this pane yet. Switch to Terminal for live output.",
                )
                return@launch
            }
            _transcriptPaths.update { it + (surfaceId to path) }

            val kClient = kevind
            if (kClient == null || !kClient.connected.value) {
                _chatState.value = ChatSessionState(
                    surfaceId = surfaceId,
                    transcriptPath = path,
                    isLoading = false,
                    error = "kevind host helper is not running on this Mac. Run Kevin's Host Helper or use Terminal.",
                )
                return@launch
            }

            runCatching { kClient.subscribeChat(path, limit = 80) }
                .onSuccess { tail ->
                    if (_selectedSurfaceId.value != surfaceId) return@onSuccess
                    val oldestSeq = tail.rows.firstOrNull()?.seq ?: 0
                    _chatState.value = ChatSessionState(
                        surfaceId = surfaceId,
                        transcriptPath = path,
                        rows = tail.rows,
                        isLoading = false,
                        hasMoreOlder = oldestSeq > 0,
                    )
                }
                .onFailure { err ->
                    if (_selectedSurfaceId.value != surfaceId) return@onFailure
                    _chatState.value = ChatSessionState(
                        surfaceId = surfaceId,
                        transcriptPath = path,
                        isLoading = false,
                        error = err.message ?: "Failed to load chat transcript",
                    )
                }
        }
    }

    fun refreshChat(surfaceId: String) {
        val cur = _chatState.value
        if (cur.isRefreshing) return
        viewModelScope.launch(Dispatchers.IO) {
            _chatState.value = cur.copy(isRefreshing = true)
            try {
                runWithMinRefreshDuration {
                    runCatching { cmux?.readLiveGrid(surfaceId) }?.getOrNull()?.let { grid ->
                        applyParsedPrompt(surfaceId, PromptParser.parse(grid))
                    }

                    if (_selectedSurfaceId.value != surfaceId) return@runWithMinRefreshDuration
                    val agent = agents.value.firstOrNull { it.surfaceId == surfaceId }
                    val path = _chatState.value.transcriptPath
                        ?: agent?.transcriptPath
                        ?: discoverTranscriptPath(agent)

                    if (_selectedSurfaceId.value != surfaceId) return@runWithMinRefreshDuration
                    if (path == null) {
                        _chatState.value = _chatState.value.copy(
                            surfaceId = surfaceId,
                            error = "No structured transcript file found for this pane yet. Switch to Terminal for live output.",
                        )
                        return@runWithMinRefreshDuration
                    }
                    _transcriptPaths.update { it + (surfaceId to path) }

                    val kClient = kevind
                    if (kClient == null || !kClient.connected.value) {
                        _chatState.value = _chatState.value.copy(
                            surfaceId = surfaceId,
                            transcriptPath = path,
                            error = "kevind host helper is not running on this Mac. Run Kevin's Host Helper or use Terminal.",
                        )
                        return@runWithMinRefreshDuration
                    }

                    val limit = maxOf(80, _chatState.value.rows.size)
                    runCatching { kClient.subscribeChat(path, limit = limit) }
                        .onSuccess { tail ->
                            val oldestSeq = tail.rows.firstOrNull()?.seq ?: 0
                            _chatState.value = _chatState.value.copy(
                                surfaceId = surfaceId,
                                transcriptPath = path,
                                rows = tail.rows,
                                hasMoreOlder = oldestSeq > 0,
                                error = null,
                            )
                        }
                        .onFailure { err ->
                            showToast(err.message ?: "Failed to refresh transcript")
                        }
                }
            } finally {
                _chatState.value = _chatState.value.copy(isRefreshing = false)
            }
        }
    }

    fun loadOlderChatRows() {
        val cur = _chatState.value
        val path = cur.transcriptPath ?: return
        val firstSeq = cur.rows.firstOrNull()?.seq ?: return
        if (firstSeq <= 0 || cur.isLoading) return

        viewModelScope.launch(Dispatchers.IO) {
            _chatState.value = cur.copy(isLoading = true)
            runCatching { kevind?.pageChat(path, before = firstSeq, limit = 50) }
                .onSuccess { page ->
                    if (page != null) {
                        val existing = cur.rows.map { it.seq }.toHashSet()
                        val prepended = page.rows.filterNot { it.seq in existing } + cur.rows
                        _chatState.value = _chatState.value.copy(
                            rows = prepended,
                            isLoading = false,
                            hasMoreOlder = page.hasMore,
                        )
                    } else {
                        _chatState.value = _chatState.value.copy(isLoading = false)
                    }
                }
                .onFailure {
                    _chatState.value = _chatState.value.copy(isLoading = false)
                }
        }
    }

    fun sendChatMessage(surfaceId: String, text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            _chatState.value = _chatState.value.copy(isSending = true)
            runCatching { cmux?.sendChatMessage(surfaceId, trimmed) }
                .onSuccess {
                    _chatState.value = _chatState.value.copy(isSending = false)
                }
                .onFailure { err ->
                    _chatState.value = _chatState.value.copy(isSending = false)
                    showToast(err.message ?: "Failed to send message")
                }
        }
    }

    private suspend fun discoverTranscriptPath(agent: AgentItem?): String? {
        if (agent == null || !ssh.isConnected) return null
        val sid = agent.sessionId?.trim().orEmpty()
        val cwd = agent.cwd.trim()
        val src = agent.agentSource?.lowercase().orEmpty()
        val titleLower = agent.title.lowercase()
        val isAgy = src.contains("antigravity") || src.contains("agy") || titleLower.contains("agy")
        val isClaude = src.contains("claude") || titleLower.contains("claude")
        val isCodex = src.contains("codex") || titleLower.contains("codex")
        val pid = agent.foregroundPid ?: 0

        fun shQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"
        val sanitizedCwd = if (cwd.isNotEmpty()) cwd.replace(Regex("[^A-Za-z0-9]"), "-") else ""

        // Run inside /bin/sh so unmatched globs never abort under macOS zsh
        val innerScript = buildString {
            appendLine("check_agy_sid() {")
            appendLine("  sid=\"\$1\"")
            appendLine("  base=\"\$2\"")
            appendLine("  [ -z \"\$sid\" ] && return 1")
            appendLine("  for root in \"\$base\" \"\$HOME/.gemini/antigravity-cli\" \"\$HOME/.gemini/antigravity\" \"\$HOME\"/.agy*; do")
            appendLine("    [ -d \"\$root/brain/\$sid\" ] || continue")
            appendLine("    for f in transcript_full.jsonl transcript.jsonl; do")
            appendLine("      p=\"\$root/brain/\$sid/.system_generated/logs/\$f\"")
            appendLine("      if [ -f \"\$p\" ]; then printf '%s\\n' \"\$p\"; return 0; fi")
            appendLine("    done")
            appendLine("  done")
            appendLine("  return 1")
            appendLine("}")

            appendLine("resolve_agy_pid() {")
            appendLine("  target_pid=\"\$1\"")
            appendLine("  [ -z \"\$target_pid\" ] || [ \"\$target_pid\" -le 0 ] 2>/dev/null && return 1")
            appendLine("  lsof_out=\$(lsof -p \"\$target_pid\" 2>/dev/null)")
            appendLine("  # Prefer active presence lock, then conversations db, then brain dir (avoids subagent brain dirs)")
            appendLine("  for kind in presence conversations brain; do")
            appendLine("    pairs=\$(printf '%s\\n' \"\$lsof_out\" | sed -nE \"s|.* (/[^ ]+)/\${kind}/([0-9a-fA-F-]{36}).*|\\1|\\2|p\")")
            appendLine("    for pair in \$pairs; do")
            appendLine("      base=\${pair%%|*}")
            appendLine("      sid=\${pair#*|}")
            appendLine("      check_agy_sid \"\$sid\" \"\$base\" && return 0")
            appendLine("    done")
            appendLine("  done")
            appendLine("  return 1")
            appendLine("}")

            // 1. Direct sessionId lookup (from kevind statuses.json / summaries.json)
            if (sid.isNotEmpty()) {
                val qSid = shQuote(sid)
                appendLine("check_agy_sid $qSid '' && exit 0")
                if (sanitizedCwd.isNotEmpty()) {
                    appendLine("p=\"\$HOME/.claude/projects/${sanitizedCwd}/${sid.replace("'", "")}.jsonl\"; [ -f \"\$p\" ] && printf '%s\\n' \"\$p\" && exit 0")
                }
                appendLine("for p in \"\$HOME/.claude/projects\"/*/${sid.replace("'", "")}.jsonl; do [ -f \"\$p\" ] && printf '%s\\n' \"\$p\" && exit 0; done")
                appendLine("c=\$(find \"\$HOME/.codex/sessions\" -maxdepth 4 -name \"*${sid.replace("'", "")}*.jsonl\" 2>/dev/null | head -n 1); [ -n \"\$c\" ] && printf '%s\\n' \"\$c\" && exit 0")
            }

            // 2. Direct PID inspection (works for both agy and claude --session-id when sessionId wasn't in statuses.json)
            if (pid > 0) {
                appendLine("resolve_agy_pid $pid && exit 0")
                appendLine("csid=\$(ps -p $pid -o args= 2>/dev/null | sed -nE 's/.*--session-id[= ]+([0-9a-fA-F-]{36}).*/\\1/p' | head -n 1)")
                appendLine("if [ -n \"\$csid\" ]; then for p in \"\$HOME/.claude/projects\"/*/\"\$csid\".jsonl; do [ -f \"\$p\" ] && printf '%s\\n' \"\$p\" && exit 0; done; fi")
            }

            // 3. Match running agy process by working directory -> exact conversation UUID
            if ((isAgy || (!isClaude && !isCodex)) && cwd.isNotEmpty()) {
                val qCwd = shQuote(cwd)
                appendLine("TARGET_CWD=$qCwd")
                appendLine("for p in \$(ps -eo pid=,comm= 2>/dev/null | awk '\$2 ~ /(^|\\/)agy\$/ {print \$1}'); do")
                appendLine("  pcwd=\$(lsof -a -p \"\$p\" -d cwd -Fn 2>/dev/null | sed -n 's/^n//p' | head -n 1)")
                appendLine("  if [ \"\$pcwd\" = \"\$TARGET_CWD\" ]; then")
                appendLine("    resolve_agy_pid \"\$p\" && exit 0")
                appendLine("  fi")
                appendLine("done")
            }

            // 4. Fallback: newest transcript for the known harness
            if (isAgy) {
                appendLine("ls -t \"\$HOME/.gemini/antigravity-cli/brain\"/*/.system_generated/logs/transcript_full.jsonl \"\$HOME/.gemini/antigravity-cli/brain\"/*/.system_generated/logs/transcript.jsonl 2>/dev/null | head -n 1")
            }
            if (sanitizedCwd.isNotEmpty() && (isClaude || (!isAgy && !isCodex))) {
                appendLine("ls -t \"\$HOME/.claude/projects/${sanitizedCwd}\"/*.jsonl 2>/dev/null | head -n 1")
            }
            if (isCodex) {
                appendLine("find \"\$HOME/.codex/sessions\" -maxdepth 4 -name \"rollout-*.jsonl\" -print0 2>/dev/null | xargs -0 ls -t 2>/dev/null | head -n 1")
            }
        }

        val cmd = "/bin/sh -c " + shQuote(innerScript)
        val result = runCatching { ssh.execOneShot(cmd, timeoutMs = 8_000) }.getOrNull() ?: return null
        return result.stdout.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("/") }
    }

    // --- Live Terminal (cmux) ---

    fun attachTerminal(surfaceId: String, cols: Int = 72, rows: Int = 28) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { cmux?.attach(surfaceId, cols = cols, rows = rows, takeViewport = true) }
        }
    }

    fun resizeTerminal(surfaceId: String, cols: Int, rows: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { cmux?.resizeViewport(surfaceId, cols, rows, take = true) }
        }
    }

    fun sendTerminalText(surfaceId: String, text: String, paste: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { cmux?.sendInput(surfaceId, text, paste = paste) }
                .onFailure { showToast(it.message ?: "Send failed") }
        }
    }

    fun sendTerminalKey(surfaceId: String, key: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { cmux?.sendKey(surfaceId, key) }
                .onFailure { showToast(it.message ?: "Key send failed") }
        }
    }

    /** Sends typed text followed strictly by Enter in one ordered coroutine so Enter can never race ahead. */
    fun submitTerminalLine(surfaceId: String, text: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                if (text.isNotEmpty()) {
                    cmux?.sendInput(surfaceId, text, paste = false)
                }
                cmux?.sendKey(surfaceId, "enter")
            }.onFailure { showToast(it.message ?: "Send failed") }
        }
    }

    fun scrollTerminal(surfaceId: String, lines: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { cmux?.scroll(surfaceId, lines) }
        }
    }

    // --- Direct SSH PTY Shell Fallback (works even without cmux) ---

    fun openFallbackShell(cols: Int = 72, rows: Int = 28) {
        val host = _activeHost.value
        if (!ssh.isConnected && host == null) {
            showToast("Connect to a Mac host first")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            if (!ssh.isConnected && host != null) {
                runCatching { ssh.connect(host) }.onFailure { err ->
                    showToast(err.message ?: "SSH reconnect failed")
                    return@launch
                }
            }
            closeFallbackShell()
            fallbackTerminalBuffer.clear()
            fallbackTerminalBuffer.resize(cols, rows)
            _fallbackShellSnapshot.value = fallbackTerminalBuffer.snapshot()

            runCatching { ssh.openPtyShell(cols, rows) }
                .onSuccess { stream ->
                    ptyShell = stream
                    _fallbackShellConnected.value = true
                    ptyReaderJob = viewModelScope.launch(Dispatchers.IO) {
                        val buf = ByteArray(8192)
                        try {
                            while (isActive) {
                                val n = stream.input.read(buf)
                                if (n < 0) break
                                if (n == 0) continue
                                fallbackTerminalBuffer.feed(buf, n)
                                _fallbackShellSnapshot.value = fallbackTerminalBuffer.snapshot()
                            }
                        } catch (_: Throwable) {
                        } finally {
                            if (ptyShell === stream) {
                                ptyShell = null
                                _fallbackShellConnected.value = false
                            }
                        }
                    }
                }
                .onFailure { err ->
                    showToast(err.message ?: "Failed to open SSH shell")
                }
        }
    }

    fun sendFallbackShellInput(bytes: ByteArray) {
        val stream = ptyShell
        if (stream == null || !stream.channel.isConnected) {
            showToast("Shell disconnected — tap Open Shell")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            ptyWriteMutex.withLock {
                runCatching {
                    stream.output.write(bytes)
                    stream.output.flush()
                }.onFailure { err ->
                    if (ptyShell === stream) {
                        _fallbackShellConnected.value = false
                    }
                    showToast(err.message ?: "Failed to write to shell")
                }
            }
        }
    }

    fun resizeFallbackShell(cols: Int, rows: Int) {
        fallbackTerminalBuffer.resize(cols, rows)
        _fallbackShellSnapshot.value = fallbackTerminalBuffer.snapshot()
        val stream = ptyShell ?: return
        ptyResizeJob?.cancel()
        ptyResizeJob = viewModelScope.launch(Dispatchers.IO) {
            // Debounce rapid keyboard slide animation frames, and always run JSch I/O off the Main thread
            delay(150)
            if (ptyShell === stream && stream.channel.isConnected) {
                stream.resize(cols, rows)
            }
        }
    }

    fun closeFallbackShell() {
        ptyResizeJob?.cancel()
        ptyResizeJob = null
        ptyReaderJob?.cancel()
        ptyReaderJob = null
        val prev = ptyShell
        ptyShell = null
        runCatching { prev?.close() }
        _fallbackShellConnected.value = false
    }

    // --- V2: Quota Headroom ---

    fun refreshQuotas() {
        if (!ssh.isConnected || _isLoadingQuotas.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isLoadingQuotas.value = true
            runCatching { QuotaFetcher.fetchAll(ssh) }
                .onSuccess { _quotas.value = it }
            _isLoadingQuotas.value = false
        }
    }

    // --- V2: Git Diffs & File Viewer ---

    fun loadDiffsForSurface(surfaceId: String) {
        val agent = agents.value.firstOrNull { it.surfaceId == surfaceId }
        val cwd = agent?.cwd.orEmpty()
        diffLoadJob?.cancel()
        diffLoadJob = viewModelScope.launch(Dispatchers.IO) {
            val prev = _diffState.value
            val isSameRepo = prev.cwd.isNotBlank() && (prev.cwd == cwd || cwd.startsWith(prev.cwd.trimEnd('/') + "/"))
            _diffState.value = if (isSameRepo) {
                prev.copy(isLoading = true, error = null)
            } else {
                GitRepoDiffState(cwd = cwd, isLoading = true)
            }
            var loaded: GitRepoDiffState? = null
            runWithMinRefreshDuration(minDurationMs = if (isSameRepo) 450L else 0L) {
                loaded = GitDiffClient.loadRepoStatus(ssh, cwd)
            }
            if (_selectedSurfaceId.value != surfaceId) return@launch
            _diffState.value = loaded ?: _diffState.value.copy(isLoading = false)
        }
    }

    fun refreshSelectedDiffFile() {
        val cur = _diffState.value
        val path = cur.selectedFilePath ?: return
        if (cur.isLoadingDetail) return
        val file = cur.files.firstOrNull { it.path == path } ?: GitChangedFile(path = path, statusCode = "M")
        viewModelScope.launch(Dispatchers.IO) {
            _diffState.value = cur.copy(isLoadingDetail = true)
            try {
                runWithMinRefreshDuration {
                    if (cur.viewingFullFile) {
                        val content = GitDiffClient.loadFileContent(ssh, cur.cwd, path)
                        _diffState.value = _diffState.value.copy(selectedFileContent = content)
                    } else {
                        val lines = GitDiffClient.loadFileDiff(ssh, cur.cwd, file)
                        _diffState.value = _diffState.value.copy(selectedDiffLines = lines)
                    }
                }
            } finally {
                _diffState.value = _diffState.value.copy(isLoadingDetail = false)
            }
        }
    }

    fun selectDiffFile(file: GitChangedFile) {
        val cur = _diffState.value
        viewModelScope.launch(Dispatchers.IO) {
            _diffState.value = cur.copy(
                selectedFilePath = file.path,
                viewingFullFile = false,
                selectedDiffLines = emptyList(),
                selectedFileContent = null,
                isLoadingDetail = true,
            )
            val lines = GitDiffClient.loadFileDiff(ssh, cur.cwd, file)
            _diffState.value = _diffState.value.copy(
                selectedDiffLines = lines,
                isLoadingDetail = false,
            )
        }
    }

    fun clearSelectedDiffFile() {
        _diffState.value = _diffState.value.copy(
            selectedFilePath = null,
            selectedDiffLines = emptyList(),
            selectedFileContent = null,
            viewingFullFile = false,
        )
    }

    fun toggleDiffFullFile(showFull: Boolean) {
        val cur = _diffState.value
        val path = cur.selectedFilePath ?: return
        if (!showFull) {
            _diffState.value = cur.copy(viewingFullFile = false)
            return
        }
        if (cur.selectedFileContent != null) {
            _diffState.value = cur.copy(viewingFullFile = true)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _diffState.value = cur.copy(viewingFullFile = true, isLoadingDetail = true)
            val content = GitDiffClient.loadFileContent(ssh, cur.cwd, path)
            _diffState.value = _diffState.value.copy(
                selectedFileContent = content,
                isLoadingDetail = false,
            )
        }
    }

    // --- V2: Swarms (Antigravity native swarms via kevind + Redis swarm CLI rooms) ---

    fun refreshSwarms() {
        if (!ssh.isConnected || _isLoadingSwarms.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isLoadingSwarms.value = true
            try {
                runWithMinRefreshDuration {
                    coroutineScope {
                        // 1. Discover Antigravity native swarms (.system_generated/swarm/members.json)
                        launch {
                            val cmd = """
                                ls -t \
                                  "${'$'}HOME/.gemini/antigravity-cli/brain"/*/.system_generated/swarm/members.json \
                                  "${'$'}HOME/.gemini/antigravity/brain"/*/.system_generated/swarm/members.json \
                                  "${'$'}HOME"/.agy*/brain/*/.system_generated/swarm/members.json \
                                  2>/dev/null | head -n 16
                            """.trimIndent()
                            val res = runCatching { ssh.execOneShot(cmd, timeoutMs = 5_000) }.getOrNull()
                            val brainDirs = res?.stdout?.lineSequence()
                                ?.map { it.trim() }
                                ?.filter { it.startsWith("/") && it.endsWith("/.system_generated/swarm/members.json") }
                                ?.map { it.removeSuffix("/.system_generated/swarm/members.json") }
                                ?.distinct()
                                ?.toList()
                                .orEmpty()

                            val kClient = kevind
                            if (kClient != null && kClient.connected.value) {
                                for (dir in brainDirs) {
                                    runCatching { kClient.subscribeSwarm(dir) }
                                        .onSuccess { snap -> upsertSwarmSnapshot(snap) }
                                }
                            }
                        }

                        // 2. Discover Redis-backed `swarm` CLI rooms across active local Redis ports
                        launch {
                            val cliRooms = runCatching { SwarmCliClient.discoverRooms(ssh) }.getOrDefault(emptyList())
                            for (room in cliRooms) {
                                upsertSwarmSnapshot(room)
                            }
                        }
                    }
                }
            } finally {
                _isLoadingSwarms.value = false
            }
        }
    }

    fun selectSwarm(brainDir: String) {
        _selectedSwarmBrain.value = brainDir
        refreshSelectedSwarm(brainDir)
    }

    fun refreshSelectedSwarm(brainDir: String? = _selectedSwarmBrain.value) {
        val target = brainDir ?: return
        if (_isRefreshingSwarmDetail.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isRefreshingSwarmDetail.value = true
            try {
                runWithMinRefreshDuration {
                    val existing = _swarms.value.firstOrNull { it.brain == target }
                    if (existing?.source == SwarmSource.SWARM_CLI) {
                        runCatching { SwarmCliClient.loadRoomDetail(ssh, existing) }
                            .onSuccess { loaded -> upsertSwarmSnapshot(loaded, replaceCliDetail = true) }
                    } else {
                        runCatching { kevind?.subscribeSwarm(target) }
                            .onSuccess { snap -> if (snap != null) upsertSwarmSnapshot(snap) }
                    }
                }
            } finally {
                _isRefreshingSwarmDetail.value = false
            }
        }
    }

    fun clearSelectedSwarm() {
        _selectedSwarmBrain.value = null
    }

    private fun upsertSwarmSnapshot(incoming: SwarmRoomSnapshot, replaceCliDetail: Boolean = false) {
        if (incoming.brain.isBlank()) return
        _swarms.update { existingList ->
            val current = existingList.toMutableList()
            val idx = current.indexOfFirst { it.brain == incoming.brain }
            if (idx >= 0) {
                val prev = current[idx]
                if (incoming.source == SwarmSource.SWARM_CLI) {
                    val mergedMembers = if (replaceCliDetail || incoming.members.isNotEmpty()) incoming.members else prev.members
                    val mergedPosts = if (replaceCliDetail || incoming.posts.isNotEmpty()) incoming.posts else prev.posts
                    current[idx] = incoming.copy(
                        title = incoming.title?.takeIf { it.isNotBlank() } ?: prev.title,
                        members = mergedMembers,
                        posts = mergedPosts,
                        summaryMessages = maxOf(incoming.summaryMessages, mergedPosts.size),
                        lastActivityMs = maxOf(incoming.lastActivityMs, prev.lastActivityMs),
                    )
                } else {
                    val mergedMembers = if (incoming.metaUnchanged) prev.members else incoming.members
                    val mergedPosts = if (incoming.reset) {
                        incoming.posts
                    } else {
                        val seen = prev.posts.map { it.seq }.toHashSet()
                        prev.posts + incoming.posts.filterNot { it.seq in seen }
                    }
                    current[idx] = incoming.copy(
                        title = incoming.title?.takeIf { it.isNotBlank() } ?: prev.title,
                        members = mergedMembers,
                        posts = mergedPosts,
                    )
                }
            } else {
                current.add(incoming)
            }
            current.sortedWith(
                compareByDescending<SwarmRoomSnapshot> { it.workingCount > 0 }
                    .thenByDescending { it.lastActivityMs }
                    .thenByDescending { it.postCount },
            )
        }
    }

    // --- V2: Background Android Notifications ---

    fun setBackgroundAlertsEnabled(enabled: Boolean) {
        _backgroundAlertsEnabled.value = enabled
        hostStore.setBackgroundAlertsEnabled(enabled)
        val ctx = getApplication<Application>()
        if (enabled && ssh.isConnected) {
            val hostName = _activeHost.value?.name?.ifBlank { _activeHost.value?.host } ?: "Mac"
            val blocked = agents.value.count { it.status == AgentStatus.BLOCKED }
            KevinMonitorService.startOrUpdate(ctx, hostName, blocked)
            showToast("Background alerts enabled")
        } else if (!enabled) {
            KevinMonitorService.stop(ctx)
        }
    }

    fun notifyNotificationPermissionDenied() {
        showToast("Notification permission denied — enable in Android Settings")
    }

    private fun handleAgentNotifications(list: List<AgentItem>, hostName: String) {
        if (!_backgroundAlertsEnabled.value) return
        val ctx = getApplication<Application>()
        val blockedCount = list.count { it.status == AgentStatus.BLOCKED }
        KevinMonitorService.startOrUpdate(ctx, hostName, blockedCount)

        for (agent in list) {
            val prev = lastAlertedStatus[agent.surfaceId]
            lastAlertedStatus[agent.surfaceId] = agent.status
            if (prev == null) continue // don't spam on initial connect
            if (prev != agent.status && (agent.status == AgentStatus.BLOCKED || agent.status == AgentStatus.ERROR)) {
                val title = if (agent.status == AgentStatus.BLOCKED) {
                    "Needs You: ${agent.displayName}"
                } else {
                    "Agent Error: ${agent.displayName}"
                }
                val body = agent.summary?.text?.takeIf { it.isNotBlank() }
                    ?: "${agent.shortCwd} is waiting for your attention"
                KevinMonitorService.postAgentAlert(ctx, agent.surfaceId, title, body)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        disconnectInternal()
    }
}
