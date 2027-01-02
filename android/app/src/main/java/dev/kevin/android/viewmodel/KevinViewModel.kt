package dev.kevin.android.viewmodel

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.kevin.android.BuildConfig
import dev.kevin.android.coordinator.KevChatMessage
import dev.kevin.android.coordinator.KevCoordinatorEngine
import dev.kevin.android.coordinator.KevEndpointConfig
import dev.kevin.android.coordinator.KevRole
import dev.kevin.android.coordinator.KevSpokenGateIntent
import dev.kevin.android.coordinator.KevStagedActionKind
import dev.kevin.android.coordinator.KevUiState
import dev.kevin.android.coordinator.KevWorldSnapshot
import dev.kevin.android.data.BugReportBundler
import dev.kevin.android.data.BugReportContext
import dev.kevin.android.data.ChatTranscriptDiskCache
import dev.kevin.android.data.HostStore
import dev.kevin.android.data.KevinRemoteLogger
import dev.kevin.android.data.PromptSnippet
import dev.kevin.android.model.ActionQueueEngine
import dev.kevin.android.model.ActionQueueItem
import dev.kevin.android.model.ActionQueueKind
import dev.kevin.android.model.AgentItem
import dev.kevin.android.model.AgentStatus
import dev.kevin.android.model.AgentSummary
import dev.kevin.android.model.AuthType
import dev.kevin.android.model.ChatImageRef
import dev.kevin.android.model.ChatPathResolver
import dev.kevin.android.model.ChoiceStyle
import dev.kevin.android.model.CmuxGrid
import dev.kevin.android.model.ConnectionState
import dev.kevin.android.model.DismissedBlockedEntry
import dev.kevin.android.model.HostProfile
import dev.kevin.android.model.InteractiveQuestion
import dev.kevin.android.model.InteractiveQuestionOption
import dev.kevin.android.model.ProjectedTranscriptRow
import dev.kevin.android.model.PromptChoice
import dev.kevin.android.model.PromptSnapshot
import dev.kevin.android.model.QuestionWizardState
import dev.kevin.android.model.SwarmRoomSnapshot
import dev.kevin.android.model.SwarmSource
import dev.kevin.android.service.KevinMonitorService
import dev.kevin.android.ssh.AgyProjectPermissionRule
import dev.kevin.android.ssh.AgyProjectWrapperInstaller
import dev.kevin.android.ssh.CmuxClient
import dev.kevin.android.ssh.CmuxConnectionStatus
import dev.kevin.android.ssh.GitChangedFile
import dev.kevin.android.ssh.GitDiffClient
import dev.kevin.android.ssh.GitRepoDiffState
import dev.kevin.android.ssh.HostKeyChallenge
import dev.kevin.android.ssh.HostKeyRejectedException
import dev.kevin.android.ssh.InventorySnapshot
import dev.kevin.android.ssh.KevindClient
import dev.kevin.android.ssh.NetworkConnectivityMonitor
import dev.kevin.android.ssh.PromptParser
import dev.kevin.android.ssh.ProviderQuota
import dev.kevin.android.ssh.PtyShellStream
import dev.kevin.android.ssh.QuotaFetcher
import dev.kevin.android.ssh.RepoDiffstat
import dev.kevin.android.ssh.SkillsDiscoveryClient
import dev.kevin.android.ssh.SlashCommandItem
import dev.kevin.android.ssh.SshSessionManager
import dev.kevin.android.ssh.SwarmCliClient
import dev.kevin.android.ssh.SwarmWatchStream
import dev.kevin.android.ssh.UnixSocketBridge
import dev.kevin.android.ssh.UnreadDeltaEvent
import dev.kevin.android.ssh.buildAutoPairScript
import dev.kevin.android.ssh.parsePairResponse
import dev.kevin.android.terminal.TerminalBuffer
import dev.kevin.android.terminal.TerminalSnapshot
import dev.kevin.android.ui.AgentLaunchPreset
import dev.kevin.android.ui.SlashCommandDisplayItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class DetailSurface {
    CHAT,
    TERMINAL,
    DIFFS,
}

data class PendingChatEcho(
    val id: String,
    val text: String,
    val sentAtMs: Long,
    val minSeqExclusive: Int = -1,
    val isSending: Boolean = true,
    val isQueued: Boolean = false,
)

data class ChatSessionState(
    val surfaceId: String = "",
    val transcriptPath: String? = null,
    val rows: List<ProjectedTranscriptRow> = emptyList(),
    val pendingEchoes: List<PendingChatEcho> = emptyList(),
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val hasMoreOlder: Boolean = false,
    val error: String? = null,
    val isSending: Boolean = false,
)

data class CachedTranscriptPath(
    val key: Triple<String, Int?, String?>,
    val path: String,
)

data class AgyWrapperPromptState(
    val hostId: String,
    val hostName: String,
    val status: AgyProjectWrapperInstaller.WrapperStatus,
    val isInstalling: Boolean = false,
    val error: String? = null,
)

data class ChatRemoteFileState(
    val path: String,
    val title: String,
    val content: String? = null,
    val isLoading: Boolean = false,
    val error: String? = null,
    val highlightLine: Int? = null,
)

class KevinViewModel(application: Application) : AndroidViewModel(application) {
    private val hostStore = HostStore(application)
    private val chatDiskCache = ChatTranscriptDiskCache.forContext(application)
    private val remoteLogger = KevinRemoteLogger(initialEnabled = hostStore.isRemoteLogsEnabled())
    private val clientId = hostStore.getOrCreateClientId()
    private val ssh = SshSessionManager()

    private var unixBridge: UnixSocketBridge? = null
    private var kevind: KevindClient? = null
    private var cmux: CmuxClient? = null
    private var swarmWatchStream: SwarmWatchStream? = null
    private var collectorJobs = mutableListOf<Job>()

    private var ptyShell: PtyShellStream? = null
    private var ptyReaderJob: Job? = null
    private var ptyResizeJob: Job? = null
    private val ptyWriteMutex = Mutex()
    private var connectJob: Job? = null
    private var reconnectLoopJob: Job? = null
    private var chatLoadJob: Job? = null
    private var chatRefreshJob: Job? = null
    private var diffLoadJob: Job? = null
    private var skillsLoadJob: Job? = null
    private val fallbackTerminalBuffer = TerminalBuffer(initialCols = 80, initialRows = 28)
    private val remoteSkillsCache = ConcurrentHashMap<String, List<SlashCommandItem>>()

    @Volatile
    private var manualDisconnect: Boolean = false
    private var hostKeyChallengeDeferred: CompletableDeferred<Boolean>? = null

    private val _hosts = MutableStateFlow(hostStore.loadHosts())
    val hosts: StateFlow<List<HostProfile>> = _hosts

    private val _lastHostId = MutableStateFlow(hostStore.getLastHostId())
    val lastHostId: StateFlow<String?> = _lastHostId

    private val _activeHost = MutableStateFlow<HostProfile?>(null)
    val activeHost: StateFlow<HostProfile?> = _activeHost

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connectionState: StateFlow<ConnectionState> = _connectionState

    private val _acknowledgedErrorHostIds = MutableStateFlow(hostStore.loadAcknowledgedErrorHostIds())
    val acknowledgedErrorHostIds: StateFlow<Set<String>> = _acknowledgedErrorHostIds

    private val _rawCmuxAgents = MutableStateFlow<List<AgentItem>>(emptyList())
    private val _helperInventory = MutableStateFlow(InventorySnapshot())
    private val _unreadState = MutableStateFlow(UnreadDeltaEvent(0, 0L, emptyMap()))
    private val _promptsBySurface = MutableStateFlow<Map<String, PromptSnapshot>>(emptyMap())
    private val _dismissedBlocked = MutableStateFlow<Map<String, DismissedBlockedEntry>>(emptyMap())
    private val _enrichingSurfaces = MutableStateFlow<Set<String>>(emptySet())
    private val _transcriptCache = MutableStateFlow<Map<String, CachedTranscriptPath>>(emptyMap())
    private val _pendingEchoesBySurface = MutableStateFlow<Map<String, List<PendingChatEcho>>>(emptyMap())
    private val flushAfterStopJobs = ConcurrentHashMap<String, Job>()
    private val inFlightEnrichJobs = ConcurrentHashMap<String, Job>()
    private val promptEpochCounter = java.util.concurrent.atomic.AtomicLong(0L)
    private val enrichSemaphore = Semaphore(MAX_CONCURRENT_ENRICHMENTS)
    private var prevBlockedSurfaceIds: Set<String> = emptySet()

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

    // V3: Agent Controls (Pin / Rename / Create / Stop)
    private val _pinnedSurfaceIds = MutableStateFlow(hostStore.loadPinnedSurfaceIds())
    val pinnedSurfaceIds: StateFlow<Set<String>> = _pinnedSurfaceIds

    private val _customTitles = MutableStateFlow(hostStore.loadCustomTitles())
    val customTitles: StateFlow<Map<String, String>> = _customTitles

    private val _isCreatingAgent = MutableStateFlow(false)
    val isCreatingAgent: StateFlow<Boolean> = _isCreatingAgent

    private val _createAgentError = MutableStateFlow<String?>(null)
    val createAgentError: StateFlow<String?> = _createAgentError

    // V3: Power Chat Composer (Slash commands, Image attachment, Interactive questions, Inline images)
    private val _slashCommands = MutableStateFlow<List<SlashCommandDisplayItem>>(emptyList())
    val slashCommands: StateFlow<List<SlashCommandDisplayItem>> = _slashCommands

    private val _pendingAttachmentName = MutableStateFlow<String?>(null)
    val pendingAttachmentName: StateFlow<String?> = _pendingAttachmentName

    private val _pendingAttachmentRemotePath = MutableStateFlow<String?>(null)
    val pendingAttachmentRemotePath: StateFlow<String?> = _pendingAttachmentRemotePath

    private val _isUploadingAttachment = MutableStateFlow(false)
    val isUploadingAttachment: StateFlow<Boolean> = _isUploadingAttachment

    private val _attachmentError = MutableStateFlow<String?>(null)
    val attachmentError: StateFlow<String?> = _attachmentError

    private val _answeredQuestionKeys = MutableStateFlow<Set<String>>(emptySet())
    val answeredQuestionKeys: StateFlow<Set<String>> = _answeredQuestionKeys

    private val _chatImageBase64 = MutableStateFlow<Map<String, String>>(emptyMap())
    val chatImageBase64: StateFlow<Map<String, String>> = _chatImageBase64

    private val _loadingChatImages = MutableStateFlow<Set<String>>(emptySet())
    val loadingChatImages: StateFlow<Set<String>> = _loadingChatImages

    private val _chatRemoteFile = MutableStateFlow<ChatRemoteFileState?>(null)
    val chatRemoteFile: StateFlow<ChatRemoteFileState?> = _chatRemoteFile

    // V3: Interactive Swarms
    private val _isSendingSwarmMessage = MutableStateFlow(false)
    val isSendingSwarmMessage: StateFlow<Boolean> = _isSendingSwarmMessage

    private val _swarmSendError = MutableStateFlow<String?>(null)
    val swarmSendError: StateFlow<String?> = _swarmSendError

    private val _workerLogsByKey = MutableStateFlow<Map<String, String>>(emptyMap())
    val workerLogsByKey: StateFlow<Map<String, String>> = _workerLogsByKey

    private val _loadingWorkerLogsKey = MutableStateFlow<String?>(null)
    val loadingWorkerLogsKey: StateFlow<String?> = _loadingWorkerLogsKey

    // V3: TOFU SSH Host Keys & Auto-Reconnect
    private val _pendingHostKeyChallenge = MutableStateFlow<HostKeyChallenge?>(null)
    val pendingHostKeyChallenge: StateFlow<HostKeyChallenge?> = _pendingHostKeyChallenge

    private val _agyWrapperPrompt = MutableStateFlow<AgyWrapperPromptState?>(null)
    val agyWrapperPrompt: StateFlow<AgyWrapperPromptState?> = _agyWrapperPrompt

    private val _hostKeyFingerprints = MutableStateFlow(hostStore.loadAllHostKeyFingerprints())
    val hostKeyFingerprints: StateFlow<Map<String, String>> = _hostKeyFingerprints

    private val _isReconnecting = MutableStateFlow(false)
    val isReconnecting: StateFlow<Boolean> = _isReconnecting

    private val _migratingHostId = MutableStateFlow<String?>(null)
    val migratingHostId: StateFlow<String?> = _migratingHostId

    // V5: Fast-Edge Transport & Remote Diagnostic Log Streaming
    private val _usingFastEdge = MutableStateFlow(false)
    val usingFastEdge: StateFlow<Boolean> = _usingFastEdge

    private val _remoteLogsEnabled = MutableStateFlow(hostStore.isRemoteLogsEnabled())
    val remoteLogsEnabled: StateFlow<Boolean> = _remoteLogsEnabled

    // V4: Inline Diffstats & Saved Prompt Snippets
    private val _diffstatsByCwd = MutableStateFlow<Map<String, RepoDiffstat>>(emptyMap())
    val diffstatsByCwd: StateFlow<Map<String, RepoDiffstat>> = _diffstatsByCwd

    private val _snippets = MutableStateFlow(hostStore.loadSnippets())
    val snippets: StateFlow<List<PromptSnippet>> = _snippets

    // V6: Kev Voice & Chat Coordinator + In-App Bug Report Bundle
    private val _kevConfig = MutableStateFlow(hostStore.loadKevConfig())
    val kevConfig: StateFlow<KevEndpointConfig> = _kevConfig

    private val _kevUiState = MutableStateFlow(KevUiState())
    val kevUiState: StateFlow<KevUiState> = _kevUiState
    private var kevTurnJob: Job? = null

    private data class WatchedKevTarget(
        val surfaceId: String,
        val displayName: String,
        val registeredAtMs: Long,
        val initialStatus: AgentStatus,
        val initialSummary: String?,
        val sawWorking: Boolean,
    )
    private val watchedKevTargets = ConcurrentHashMap<String, WatchedKevTarget>()

    private val _isSubmittingBugReport = MutableStateFlow(false)
    val isSubmittingBugReport: StateFlow<Boolean> = _isSubmittingBugReport

    private val _lastBugReportPath = MutableStateFlow<String?>(null)
    val lastBugReportPath: StateFlow<String?> = _lastBugReportPath

    private val _bugReportError = MutableStateFlow<String?>(null)
    val bugReportError: StateFlow<String?> = _bugReportError

    private val _showSwimlanes = MutableStateFlow(hostStore.isShowSwimlanesEnabled())
    val showSwimlanes: StateFlow<Boolean> = _showSwimlanes

    @Volatile
    private var seenSelectedSurfaceId: String? = null

    @Volatile
    private var isRefreshingDiffstats: Boolean = false
    @Volatile
    private var lastDiffstatRefreshMs: Long = 0L
    @Volatile
    private var initialDiffstatsLoaded: Boolean = false

    private val lastAlertedStatus = mutableMapOf<String, AgentStatus>()

    init {
        viewModelScope.launch {
            NetworkConnectivityMonitor.observeNetworkAvailability(application).collect { available ->
                if (available) {
                    maybeTriggerAutoReconnect("network available")
                }
            }
        }
    }

    private val agentCustomizationsFlow = combine(_pinnedSurfaceIds, _customTitles) { pins, titles ->
        pins to titles
    }

    val agents: StateFlow<List<AgentItem>> = combine(
        combine(_rawCmuxAgents, _helperInventory, _unreadState) { raw, inv, unread ->
            Triple(raw, inv, unread)
        },
        _transcriptCache,
        agentCustomizationsFlow,
    ) { (rawList, helperInv, unreadEv), transcriptCache, (pinnedIds, titleMap) ->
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
            val resolvedStatus = AgentStatus.resolve(
                agentState = agent.rawAgentState,
                helperStatus = hStatus?.status,
                summaryKind = mergedSummary?.kind,
                hasAgentSource = !agent.agentSource.isNullOrBlank(),
            )
            val wm = unreadEv.watermarks[agent.wireAgentId]
            val isUnread = when {
                wm != null -> wm.unread
                unreadEv.markAllReadAt > 0L && agent.lastActivityMs <= unreadEv.markAllReadAt -> false
                else -> agent.isUnread
            }
            val sessionId = hStatus?.session ?: hSummary?.session ?: agent.sessionId
            val resolvedPid = hStatus?.pid ?: hSummary?.pid ?: agent.foregroundPid
            val customTitle = titleMap[agent.surfaceId]?.trim()?.takeIf { it.isNotEmpty() }
            val isPinnedByUser = agent.surfaceId in pinnedIds
            val agentWithIdentity = agent.copy(
                status = resolvedStatus,
                summary = mergedSummary,
                isUnread = isUnread,
                isPinned = agent.isPinned || isPinnedByUser,
                customTitle = customTitle,
                sessionId = sessionId,
                foregroundPid = resolvedPid,
                waitingSinceMs = mergedSummary?.atMs ?: agent.waitingSinceMs,
                lastActivityMs = lastActivity,
            )
            val cachedPath = resolveCachedTranscriptPath(transcriptCache, agentWithIdentity)
            agentWithIdentity.copy(
                transcriptPath = cachedPath ?: agent.transcriptPath,
            )
        }.sortedWith(compareByDescending<AgentItem> { it.surfaceId in pinnedIds })
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val actionQueue: StateFlow<List<ActionQueueItem>> = combine(
        agents,
        _promptsBySurface,
        _enrichingSurfaces,
        _dismissedBlocked,
    ) { agentList, prompts, enriching, dismissed ->
        ActionQueueEngine.buildQueue(agentList, prompts, enriching, dismissed)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        viewModelScope.launch {
            agents.collect { list ->
                checkWatchedKevTargetsForReportBack(list)
                checkSelectedAgentStillAlive(list)
            }
        }
    }

    fun setShowSwimlanes(enabled: Boolean) {
        hostStore.setShowSwimlanesEnabled(enabled)
        _showSwimlanes.value = enabled
    }

    /**
     * Automatically returns to the Agents list if the currently open agent pane exits
     * while connected (ported from upstream `STRML/kevin` commit `d42c3b8`).
     */
    private fun checkSelectedAgentStillAlive(list: List<AgentItem>) {
        val sid = _selectedSurfaceId.value
        if (sid == null) {
            seenSelectedSurfaceId = null
            return
        }
        val exists = list.any { it.surfaceId == sid }
        if (exists) {
            seenSelectedSurfaceId = sid
            return
        }
        if (seenSelectedSurfaceId == sid &&
            _connectionState.value is ConnectionState.Connected &&
            !_isReconnecting.value
        ) {
            seenSelectedSurfaceId = null
            closeAgentDetail()
            showToast("Session exited — returned to Agents")
        }
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    fun showToast(msg: String) {
        _toastMessage.value = msg
    }

    fun saveHost(profile: HostProfile) {
        val withId = if (profile.id.isBlank()) {
            profile.copy(id = UUID.randomUUID().toString())
        } else {
            profile
        }
        _hosts.value = hostStore.upsertHost(withId)
        clearAcknowledgedHostError(withId.id)
    }

    fun deleteHost(hostId: String) {
        if (_activeHost.value?.id == hostId) disconnect()
        _hosts.value = hostStore.deleteHost(hostId)
        clearAcknowledgedHostError(hostId)
    }

    fun acknowledgeHostError(hostId: String) {
        _acknowledgedErrorHostIds.value = hostStore.acknowledgeHostError(hostId)
    }

    private fun clearAcknowledgedHostError(hostId: String) {
        if (hostId in _acknowledgedErrorHostIds.value) {
            _acknowledgedErrorHostIds.value = hostStore.clearAcknowledgedHostError(hostId)
        }
    }

    fun connectHost(profile: HostProfile) {
        manualDisconnect = false
        clearAcknowledgedHostError(profile.id)
        reconnectLoopJob?.cancel()
        reconnectLoopJob = null
        _isReconnecting.value = false
        connectJob?.cancel()
        connectJob = viewModelScope.launch(Dispatchers.IO) {
            establishConnection(profile)
        }
    }

    fun respondToHostKeyChallenge(trusted: Boolean) {
        hostKeyChallengeDeferred?.complete(trusted)
        hostKeyChallengeDeferred = null
        _pendingHostKeyChallenge.value = null
    }

    fun resetHostKey(hostKeyId: String) {
        hostStore.clearHostKeyFingerprint(hostKeyId)
        _hostKeyFingerprints.value = hostStore.loadAllHostKeyFingerprints()
        showToast("Cleared saved host key")
    }

    /**
     * Generates an Ed25519 keypair directly on the Android device, installs its public key
     * into `~/.ssh/authorized_keys` over the active SSH connection, verifies key-only auth
     * succeeds against macOS `sshd`, then saves the key profile, wipes the saved password,
     * and reconnects using the Ed25519 key.
     */
    fun migrateHostToSshKey(profile: HostProfile) {
        if (_migratingHostId.value != null) return
        if (_activeHost.value?.id != profile.id || !ssh.isConnected) {
            showToast("Connect to ${profile.name.ifBlank { profile.host }} first to switch to SSH Key")
            return
        }
        _migratingHostId.value = profile.id
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val safeUser = profile.username.trim().ifBlank { "user" }
                val generated = SshSessionManager.generateSshKeyPair("kevin-android-$safeUser")
                ssh.installPublicKey(generated.publicKeyLine)
                val hostKeyId = HostStore.hostKeyId(profile.host, profile.port)
                val knownFp = hostStore.getHostKeyFingerprint(hostKeyId)
                ssh.verifyPublicKeyAuth(profile, generated.privateKeyOpenSsh, knownFp)

                val upgraded = profile.copy(
                    authType = AuthType.PRIVATE_KEY,
                    privateKey = generated.privateKeyOpenSsh,
                    password = "",
                    passphrase = "",
                )
                val updatedList = hostStore.upsertHost(upgraded)
                _hosts.value = updatedList
                showToast("Switched to SSH Key — password removed!")
                connectHost(upgraded)
            } catch (t: Throwable) {
                showToast("SSH Key switch failed: ${t.message ?: "unknown error"}")
            } finally {
                _migratingHostId.value = null
            }
        }
    }

    fun onAppResumed() {
        val host = _activeHost.value ?: return
        if (manualDisconnect || _pendingHostKeyChallenge.value != null) return
        viewModelScope.launch(Dispatchers.IO) {
            val sshOk = ssh.isAlive()
            val cmuxDown = cmux == null || cmux?.status?.value is CmuxConnectionStatus.Disconnected
            val kevindDown = kevind == null || kevind?.connected?.value != true
            if (!sshOk || (cmuxDown && kevindDown)) {
                if (sshOk) ssh.disconnect()
                maybeTriggerAutoReconnect("app resumed (stale ssh/bridges)", immediate = true)
                return@launch
            }
            if (cmuxDown) {
                ssh.disconnect()
                maybeTriggerAutoReconnect("app resumed (cmux down)", immediate = true)
                return@launch
            }
            if (kevindDown) {
                val kClient = kevind
                if (kClient == null) {
                    ssh.disconnect()
                    maybeTriggerAutoReconnect("app resumed (kevind missing)", immediate = true)
                    return@launch
                }
                kClient.reconnectNow()
                val recovered = withTimeoutOrNull(2_500L) {
                    kClient.connected.first { it }
                } == true
                if (!recovered) {
                    ssh.disconnect()
                    maybeTriggerAutoReconnect("app resumed (kevind bridge stale)", immediate = true)
                    return@launch
                }
            }
            runCatching { cmux?.refreshInventory() }
            restoreActiveDetailAfterResumeOrReconnect(preferRefresh = true, isResume = true)
        }
    }

    private fun restoreActiveDetailAfterResumeOrReconnect(
        preferRefresh: Boolean,
        isResume: Boolean = false,
    ) {
        val sid = _selectedSurfaceId.value ?: return
        when (_detailSurface.value) {
            DetailSurface.CHAT -> {
                val cur = _chatState.value
                val canSoftRefresh = preferRefresh &&
                    cur.surfaceId == sid &&
                    cur.rows.isNotEmpty() &&
                    cur.error == null
                if (canSoftRefresh) {
                    refreshChat(sid, isResume = isResume)
                } else {
                    openChatForSurface(sid)
                }
            }
            DetailSurface.TERMINAL -> attachTerminal(sid)
            DetailSurface.DIFFS -> loadDiffsForSurface(sid)
        }
    }

    private fun maybeTriggerAutoReconnect(
        @Suppress("UNUSED_PARAMETER") reason: String,
        immediate: Boolean = false,
    ) {
        val host = _activeHost.value ?: return
        if (manualDisconnect) return
        if (_pendingHostKeyChallenge.value != null) return
        if (ssh.isConnected) return
        if (connectJob?.isActive == true || reconnectLoopJob?.isActive == true) return

        reconnectLoopJob = viewModelScope.launch(Dispatchers.IO) {
            _isReconnecting.value = true
            val backoffs = if (immediate) {
                listOf(0L, 1_500L, 3_000L, 6_000L)
            } else {
                listOf(1_500L, 3_000L, 6_000L)
            }
            try {
                for (delayMs in backoffs) {
                    if (manualDisconnect || _pendingHostKeyChallenge.value != null || _activeHost.value?.id != host.id || ssh.isConnected) {
                        return@launch
                    }
                    if (delayMs > 0L) delay(delayMs)
                    if (manualDisconnect || _pendingHostKeyChallenge.value != null || _activeHost.value?.id != host.id || ssh.isConnected) {
                        return@launch
                    }
                    val ok = establishConnection(host)
                    if (ok || manualDisconnect || _pendingHostKeyChallenge.value != null) {
                        return@launch
                    }
                }
            } finally {
                _isReconnecting.value = false
                if (!ssh.isConnected && _chatState.value.isLoading && _chatState.value.rows.isEmpty()) {
                    _chatState.value = _chatState.value.copy(
                        isLoading = false,
                        isRefreshing = false,
                        error = "Disconnected from Mac. Pull down to reconnect.",
                    )
                }
            }
        }
    }

    private suspend fun connectSshWithTofu(profile: HostProfile) {
        val hostKeyId = HostStore.hostKeyId(profile.host, profile.port)
        val knownFingerprint = hostStore.getHostKeyFingerprint(hostKeyId)
        val verified = ssh.connect(
            profile = profile,
            knownFingerprint = knownFingerprint,
            onHostKeyChallenge = { challenge ->
                val deferred = CompletableDeferred<Boolean>()
                hostKeyChallengeDeferred?.complete(false)
                hostKeyChallengeDeferred = deferred
                _pendingHostKeyChallenge.value = challenge
                try {
                    deferred.await()
                } finally {
                    if (hostKeyChallengeDeferred === deferred) {
                        hostKeyChallengeDeferred = null
                    }
                    if (_pendingHostKeyChallenge.value == challenge) {
                        _pendingHostKeyChallenge.value = null
                    }
                }
            },
        )
        val fpToSave = verified ?: ssh.lastVerifiedFingerprint
        if (!fpToSave.isNullOrBlank()) {
            hostStore.saveHostKeyFingerprint(hostKeyId, fpToSave)
            _hostKeyFingerprints.value = hostStore.loadAllHostKeyFingerprints()
        }
    }

    private suspend fun establishConnection(profile: HostProfile): Boolean {
        val sameHostReconnect = !manualDisconnect && _activeHost.value?.id == profile.id
        disconnectInternal(preserveUiForSameHostReconnect = sameHostReconnect)
        _activeHost.value = profile
        _lastHostId.value = profile.id
        hostStore.setLastHostId(profile.id)
        _connectionState.value = ConnectionState.Connecting("Connecting to ${profile.username}@${profile.host}…")

        return try {
            connectSshWithTofu(profile)
            clearAcknowledgedHostError(profile.id)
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

            val fePeer = hostStore.getFastEdgePeer(profile.id)
            val feDeviceKeyPair = hostStore.getOrCreateFastEdgeDeviceKeyPair()
            val cClient = CmuxClient(
                scope = viewModelScope,
                ssh = ssh,
                hostId = profile.id,
                hostName = profile.name.ifBlank { profile.host },
                clientId = clientId,
                hostLoopPythonSource = loopSource,
                fastEdgeHost = profile.host.trim(),
                fastEdgePeer = fePeer,
                fastEdgeDeviceKeyPair = feDeviceKeyPair,
                onLog = { level, cat, msg, fields -> remoteLogger.log(level, cat, msg, fields) },
            )
            cmux = cClient
            cClient.start()

            remoteLogger.log(
                "INFO",
                "ssh",
                "Connected to host",
                mapOf(
                    "hostId" to profile.id,
                    "fastEdge" to cClient.usingFastEdge.value.toString(),
                    "sameHostReconnect" to sameHostReconnect.toString(),
                ),
            )

            // Auto-pair Fast-Edge in background over SSH so future reconnects use 2-RTT Noise IK
            collectorJobs += viewModelScope.launch(Dispatchers.IO) {
                runCatching {
                    val pubB64 = Base64.getEncoder().encodeToString(feDeviceKeyPair.publicKey)
                    val script = buildAutoPairScript(pubB64)
                    val res = ssh.execOneShot(script, timeoutMs = 10_000L)
                    val parsed = if (res.exitCode == 0) parsePairResponse(res.stdout) else null
                    if (parsed != null) {
                        hostStore.saveFastEdgePeer(profile.id, parsed)
                        remoteLogger.log(
                            "INFO",
                            "fast-edge",
                            "Auto-paired Fast-Edge peer",
                            mapOf("port" to parsed.port.toString()),
                        )
                    }
                }
            }

            // Periodic remote diagnostic log flusher when enabled
            collectorJobs += viewModelScope.launch(Dispatchers.IO) {
                while (isActive) {
                    delay(12_000L)
                    if (_remoteLogsEnabled.value && ssh.isConnected && remoteLogger.bufferedCount() > 0) {
                        runCatching { remoteLogger.flushToHost(ssh) }
                    }
                }
            }

            // Collect flows
            collectorJobs += viewModelScope.launch {
                cClient.usingFastEdge.collect { _usingFastEdge.value = it }
            }
            collectorJobs += viewModelScope.launch {
                cClient.rawAgents.collect { rawList ->
                    _rawCmuxAgents.value = rawList
                    if (!initialDiffstatsLoaded && rawList.isNotEmpty()) {
                        initialDiffstatsLoaded = true
                        refreshDiffstats()
                    }
                }
            }
            collectorJobs += viewModelScope.launch {
                cClient.grids.collect { incoming ->
                    if (incoming.isNotEmpty()) {
                        _cmuxGrids.update { prev -> prev + incoming }
                    }
                }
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
                        val mergedRows = mergeChatTranscriptRows(cur.rows, update.rows, update.reset)
                        val sid = cur.surfaceId
                        val remainingEchoes = if (sid.isNotBlank()) {
                            updatePendingEchoes(sid) { echoes -> reconcilePendingEchoes(echoes, mergedRows) }
                        } else {
                            reconcilePendingEchoes(cur.pendingEchoes, mergedRows)
                        }
                        _chatState.value = cur.copy(
                            rows = mergedRows,
                            pendingEchoes = remainingEchoes,
                        )
                        val activeHostId = _activeHost.value?.id.orEmpty()
                        if (activeHostId.isNotBlank() && update.path.isNotBlank()) {
                            viewModelScope.launch(Dispatchers.IO) {
                                runCatching {
                                    if (update.reset) {
                                        chatDiskCache.replaceRows(activeHostId, update.path, mergedRows)
                                    } else {
                                        chatDiskCache.appendRows(activeHostId, update.path, update.rows)
                                    }
                                }
                            }
                        }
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
                    reconcileDismissedBlocked(list)
                    pruneStaleTranscriptCache(list)
                    preEnrichNewlyBlocked(list)
                    handleAgentNotifications(list, profile.name.ifBlank { profile.host })
                }
            }
            collectorJobs += viewModelScope.launch {
                actionQueue.collect { queue ->
                    if (_backgroundAlertsEnabled.value && ssh.isConnected) {
                        val hostName = _activeHost.value?.name?.ifBlank { _activeHost.value?.host } ?: "Mac"
                        KevinMonitorService.syncBadgeCount(getApplication(), hostName, queue.size)
                    }
                }
            }
            // Periodic silent diffstat warm while a detail surface is active so returning to Agents is fresh
            collectorJobs += viewModelScope.launch {
                while (isActive) {
                    delay(DIFFSTAT_WARM_INTERVAL_MS)
                    if (ssh.isConnected && _selectedSurfaceId.value != null) {
                        refreshDiffstats()
                    }
                }
            }
            // Kick off initial V2 quota & swarm discovery in background
            refreshQuotas()
            refreshSwarms()
            var sawCmuxConnected = false
            var restoredChatOnThisConnection = false
            collectorJobs += viewModelScope.launch {
                combine(kClient.connected, agents) { kevindOk, agentList ->
                    kevindOk to agentList
                }.collect { (kevindOk, agentList) ->
                    val sid = _selectedSurfaceId.value
                    if (!kevindOk) {
                        restoredChatOnThisConnection = false
                        return@collect
                    }
                    if (sid == null || _detailSurface.value != DetailSurface.CHAT) return@collect
                    val cur = _chatState.value
                    val hasKnownPath = (cur.surfaceId == sid && !cur.transcriptPath.isNullOrBlank()) ||
                        _transcriptCache.value[sid] != null ||
                        agentList.any { it.surfaceId == sid }
                    val needsRestore = !restoredChatOnThisConnection ||
                        cur.surfaceId != sid ||
                        cur.rows.isEmpty() ||
                        cur.error != null ||
                        cur.isRefreshing
                    if (hasKnownPath && needsRestore && chatLoadJob?.isActive != true) {
                        restoredChatOnThisConnection = true
                        restoreActiveDetailAfterResumeOrReconnect(preferRefresh = true)
                    }
                }
            }
            collectorJobs += viewModelScope.launch {
                combine(cClient.status, kClient.connected) { cmuxStatus, kevindOk ->
                    if (cmuxStatus is CmuxConnectionStatus.Connected) {
                        val firstCmuxConnect = !sawCmuxConnected
                        sawCmuxConnected = true
                        if (firstCmuxConnect && _selectedSurfaceId.value != null && _detailSurface.value != DetailSurface.CHAT) {
                            restoreActiveDetailAfterResumeOrReconnect(preferRefresh = false)
                        }
                    } else if (sawCmuxConnected && cmuxStatus is CmuxConnectionStatus.Disconnected && !manualDisconnect) {
                        viewModelScope.launch(Dispatchers.IO) {
                            if (!ssh.isAlive()) {
                                maybeTriggerAutoReconnect("cmux stream disconnected", immediate = true)
                            } else if (cmux === cClient && !manualDisconnect) {
                                // SSH is alive but the cmux host loop died/stalled: restart it seamlessly
                                delay(400)
                                if (cmux === cClient && cClient.status.value is CmuxConnectionStatus.Disconnected && !manualDisconnect) {
                                    runCatching { cClient.start() }
                                        .onFailure { maybeTriggerAutoReconnect("cmux restart failed", immediate = true) }
                                }
                            }
                        }
                    }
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
            true
        } catch (t: Throwable) {
            disconnectInternal(preserveUiForSameHostReconnect = sameHostReconnect)
            if (t is HostKeyRejectedException) {
                manualDisconnect = true
            }
            if (_chatState.value.rows.isEmpty()) {
                _chatState.value = _chatState.value.copy(
                    isLoading = false,
                    isRefreshing = false,
                    error = t.message ?: "SSH connection failed. Pull down to retry.",
                )
            } else {
                _chatState.value = _chatState.value.copy(isLoading = false, isRefreshing = false)
            }
            _connectionState.value = ConnectionState.Error(t.message ?: "SSH connection failed")
            false
        }
    }

    fun disconnect() {
        manualDisconnect = true
        reconnectLoopJob?.cancel()
        reconnectLoopJob = null
        _isReconnecting.value = false
        connectJob?.cancel()
        connectJob = null
        viewModelScope.launch(Dispatchers.IO) {
            disconnectInternal(preserveUiForSameHostReconnect = false)
            _activeHost.value = null
            _connectionState.value = ConnectionState.Disconnected
        }
    }

    private fun disconnectInternal(preserveUiForSameHostReconnect: Boolean = false) {
        hostKeyChallengeDeferred?.complete(false)
        hostKeyChallengeDeferred = null
        _pendingHostKeyChallenge.value = null
        chatLoadJob?.cancel()
        chatLoadJob = null
        diffLoadJob?.cancel()
        diffLoadJob = null
        skillsLoadJob?.cancel()
        skillsLoadJob = null
        flushAfterStopJobs.values.forEach { it.cancel() }
        flushAfterStopJobs.clear()
        runCatching { swarmWatchStream?.stop() }
        swarmWatchStream = null
        collectorJobs.forEach { it.cancel() }
        collectorJobs.clear()
        closeFallbackShell()
        runCatching { cmux?.close() }
        cmux = null
        _usingFastEdge.value = false
        runCatching { kevind?.close() }
        kevind = null
        runCatching { unixBridge?.close() }
        unixBridge = null
        ssh.disconnect()
        _promptsBySurface.value = emptyMap()
        inFlightEnrichJobs.values.forEach { it.cancel() }
        inFlightEnrichJobs.clear()
        _enrichingSurfaces.value = emptySet()
        if (!preserveUiForSameHostReconnect) {
            _cmuxGrids.value = emptyMap()
            _rawCmuxAgents.value = emptyList()
            _dismissedBlocked.value = emptyMap()
            _transcriptCache.value = emptyMap()
            _pendingEchoesBySurface.value = emptyMap()
            prevBlockedSurfaceIds = emptySet()
            _chatState.value = ChatSessionState()
            _diffState.value = GitRepoDiffState()
            _swarms.value = emptyList()
            _selectedSwarmBrain.value = null
            _quotas.value = emptyList()
            _slashCommands.value = emptyList()
            remoteSkillsCache.clear()
            clearPendingAttachment()
            _answeredQuestionKeys.value = emptySet()
            _chatImageBase64.value = emptyMap()
            _chatRemoteFile.value = null
            _agyWrapperPrompt.value = null
            _loadingChatImages.value = emptySet()
            _workerLogsByKey.value = emptyMap()
            _loadingWorkerLogsKey.value = null
            _diffstatsByCwd.value = emptyMap()
        } else {
            val activeSid = _selectedSurfaceId.value
            val curChat = _chatState.value
            if (activeSid != null && _detailSurface.value == DetailSurface.CHAT) {
                _chatState.value = if (curChat.surfaceId == activeSid && curChat.rows.isNotEmpty()) {
                    curChat.copy(isRefreshing = true, error = null)
                } else {
                    ChatSessionState(
                        surfaceId = activeSid,
                        transcriptPath = curChat.transcriptPath?.takeIf { curChat.surfaceId == activeSid },
                        isLoading = true,
                    )
                }
            }
        }
        isRefreshingDiffstats = false
        lastDiffstatRefreshMs = 0L
        initialDiffstatsLoaded = false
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
                    refreshDiffstats()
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
                                val readEpoch = promptEpochCounter.incrementAndGet()
                                runCatching { cmux?.readLiveGrid(sid) }
                                    .getOrNull()
                                    ?.let { grid ->
                                        applyParsedPrompt(sid, PromptParser.parse(grid), readEpoch)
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
        clearPendingAttachment()
        refreshSlashCommandsForAgent(agent)

        when (surface) {
            DetailSurface.CHAT -> openChatForSurface(surfaceId)
            DetailSurface.TERMINAL -> attachTerminal(surfaceId)
            DetailSurface.DIFFS -> loadDiffsForSurface(surfaceId)
        }
    }

    // --- V3: Agent Controls (Pin, Rename, Stop, Create, Close) ---

    fun togglePinAgent(surfaceId: String) {
        val current = _pinnedSurfaceIds.value
        val updated = if (surfaceId in current) current - surfaceId else current + surfaceId
        _pinnedSurfaceIds.value = updated
        hostStore.setPinnedSurfaceIds(updated)
    }

    fun renameAgent(surfaceId: String, newTitle: String) {
        val clean = newTitle.trim()
        if (clean.isEmpty()) return
        val updated = _customTitles.value + (surfaceId to clean)
        _customTitles.value = updated
        hostStore.setCustomTitles(updated)

        val currentAgents = agents.value
        val targetAgent = currentAgents.firstOrNull { it.surfaceId == surfaceId }
        val workspaceId = targetAgent?.workspaceId?.trim()?.takeIf { it.isNotEmpty() }
        val renameWorkspace = workspaceId != null &&
            currentAgents.count { it.workspaceId == workspaceId } <= 1
        val syncCmd = CmuxClient.buildMacCmuxRenameCommand(
            surfaceId = surfaceId,
            workspaceId = workspaceId,
            title = clean,
            renameWorkspace = renameWorkspace,
        )
        if (syncCmd == null || !ssh.isConnected) {
            showToast("Renamed to \"$clean\"")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val res = runCatching { ssh.execOneShot(syncCmd, timeoutMs = 8_000L) }.getOrNull()
            if (res != null && res.exitCode == 0) {
                runCatching { cmux?.refreshInventory() }
                showToast("Renamed to \"$clean\" (synced to Mac)")
            } else {
                showToast("Renamed locally to \"$clean\"")
            }
        }
    }

    fun resetAgentTitle(surfaceId: String) {
        val current = _customTitles.value
        if (surfaceId !in current) return
        val updated = current - surfaceId
        _customTitles.value = updated
        hostStore.setCustomTitles(updated)
        showToast("Title reset to default")
    }

    fun stopAgent(surfaceId: String) {
        val agent = agents.value.firstOrNull { it.surfaceId == surfaceId }
        val displayName = agent?.displayName ?: "agent"
        val hadQueuedEchoes = pendingEchoesFor(surfaceId).isNotEmpty()
        viewModelScope.launch(Dispatchers.IO) {
            val cClient = cmux
            if (cClient == null) {
                showToast("cmux not connected")
                return@launch
            }
            runCatching { cClient.stopAgent(surfaceId, agent?.agentSource) }
                .onSuccess {
                    if (hadQueuedEchoes) {
                        showToast("Stopping $displayName — will send queued message…")
                        scheduleFlushQueuedEchoesAfterStop(surfaceId, displayName)
                    } else {
                        showToast("Sent interrupt to $displayName")
                        delay(250)
                        cClient.refreshInventory()
                    }
                }
                .onFailure { err ->
                    showToast(err.message ?: "Failed to stop agent")
                }
        }
    }

    /**
     * When a user queues message(s) while an agent is busy and then interrupts the running turn,
     * CLIs (Claude Code, agy, Codex) either discard the queued message or pop it back into the
     * prompt box unsubmitted. Wait for the interrupt to settle, reconcile against kevind so we
     * never duplicate an already-consumed message, then submit/resend whatever remains.
     */
    private fun scheduleFlushQueuedEchoesAfterStop(surfaceId: String, displayName: String) {
        flushAfterStopJobs.remove(surfaceId)?.cancel()
        val job = viewModelScope.launch(Dispatchers.IO) {
            val cClient = cmux ?: return@launch
            // Give the CLI time to process the interrupt and abort the active command.
            // Use an explicit loop with `break` (never `return@repeat`) so we exit promptly
            // once the agent leaves WORKING, while waiting up to ~7.5s for long tool calls.
            delay(500L)
            for (attempt in 0 until 24) {
                runCatching { cClient.refreshInventory() }
                val status = agents.value.firstOrNull { it.surfaceId == surfaceId }?.status
                if (status != AgentStatus.WORKING) break
                delay(300L)
            }
            // Brief settle for idle prompt redraw after status leaves WORKING
            delay(250L)

            // Reconcile against the latest transcript tail first so we never resend a consumed message
            val kClient = kevind
            val activeChat = _chatState.value
            val transcriptPath = when {
                activeChat.surfaceId == surfaceId && !activeChat.transcriptPath.isNullOrBlank() -> activeChat.transcriptPath
                else -> _transcriptCache.value[surfaceId]?.path
                    ?: agents.value.firstOrNull { it.surfaceId == surfaceId }?.transcriptPath
            }
            if (kClient != null && kClient.connected.value && !transcriptPath.isNullOrBlank()) {
                val isActiveChatPath = _chatState.value.surfaceId == surfaceId && _chatState.value.transcriptPath == transcriptPath
                runCatching {
                    val limit = if (isActiveChatPath) maxOf(200, _chatState.value.rows.size) else 60
                    val tail = kClient.subscribeChat(transcriptPath, limit = limit)
                    val remaining = updatePendingEchoes(surfaceId) { echoes ->
                        reconcilePendingEchoes(echoes, tail.rows)
                    }
                    val latest = _chatState.value
                    if (latest.surfaceId == surfaceId) {
                        val oldestSeq = tail.rows.firstOrNull()?.seq ?: 0
                        _chatState.value = latest.copy(
                            rows = tail.rows,
                            pendingEchoes = remaining,
                            hasMoreOlder = oldestSeq > 0,
                        )
                    }
                    if (!isActiveChatPath && _chatState.value.transcriptPath != transcriptPath) {
                        runCatching { kClient.unsubscribeChat(transcriptPath) }
                    }
                }
            }

            val toFlush = pendingEchoesFor(surfaceId).filterNot { it.isSending }
            if (toFlush.isEmpty()) return@launch
            val toFlushIds = toFlush.map { it.id }.toSet()

            // Mark queued echoes as actively sending while we flush them
            val markedSending = updatePendingEchoes(surfaceId) { echoes ->
                echoes.map { if (it.id in toFlushIds) it.copy(isSending = true, isQueued = false) else it }
            }
            syncActiveChatPendingEchoes(surfaceId, markedSending)

            val grid = runCatching { cClient.readLiveGrid(surfaceId) }.getOrNull()
            var submittedViaPromptEnter = false
            var sentCount = 0
            var failedError: Throwable? = null

            for (echo in toFlush) {
                val res = runCatching {
                    if (isEchoAlreadyInPrompt(grid, echo.text)) {
                        if (!submittedViaPromptEnter) {
                            cClient.sendKey(surfaceId, "enter")
                            submittedViaPromptEnter = true
                            delay(120L)
                        }
                    } else {
                        cClient.sendChatMessage(surfaceId, echo.text)
                        delay(120L)
                    }
                }
                if (res.isSuccess) {
                    sentCount += 1
                } else {
                    failedError = res.exceptionOrNull()
                    break
                }
            }

            val nowMs = System.currentTimeMillis()
            val stillWorkingAfterFlush =
                agents.value.firstOrNull { it.surfaceId == surfaceId }?.status == AgentStatus.WORKING
            val afterFlush = updatePendingEchoes(surfaceId) { echoes ->
                echoes.map {
                    if (it.id in toFlushIds) {
                        it.copy(isSending = false, isQueued = stillWorkingAfterFlush, sentAtMs = nowMs)
                    } else {
                        it
                    }
                }
            }
            syncActiveChatPendingEchoes(surfaceId, afterFlush)

            if (failedError != null) {
                showToast(failedError.message ?: "Failed to send queued message")
                return@launch
            }

            if (sentCount > 0) {
                showToast(
                    if (sentCount == 1) "Sent queued message to $displayName"
                    else "Sent $sentCount queued messages to $displayName",
                )
                runCatching { cClient.refreshInventory() }
                // Gentle reconcile after the agent begins processing the flushed message
                delay(1_200L)
                val cur = _chatState.value
                if (_selectedSurfaceId.value == surfaceId && cur.surfaceId == surfaceId) {
                    val path = cur.transcriptPath
                    val client = kevind
                    if (!path.isNullOrBlank() && client != null && client.connected.value &&
                        pendingEchoesFor(surfaceId).any { it.id in toFlushIds }
                    ) {
                        runCatching { client.subscribeChat(path, limit = maxOf(200, cur.rows.size)) }
                            .onSuccess { tail ->
                                val remainingEchoes = updatePendingEchoes(surfaceId) { echoes ->
                                    reconcilePendingEchoes(echoes, tail.rows)
                                }
                                val latest = _chatState.value
                                if (latest.surfaceId == surfaceId) {
                                    val oldestSeq = tail.rows.firstOrNull()?.seq ?: 0
                                    _chatState.value = latest.copy(
                                        rows = tail.rows,
                                        pendingEchoes = remainingEchoes,
                                        hasMoreOlder = oldestSeq > 0,
                                    )
                                }
                            }
                    }
                }
            }
        }
        flushAfterStopJobs[surfaceId] = job
        job.invokeOnCompletion {
            flushAfterStopJobs.remove(surfaceId, job)
        }
    }

    private fun syncActiveChatPendingEchoes(surfaceId: String, echoes: List<PendingChatEcho>) {
        val cur = _chatState.value
        if (cur.surfaceId == surfaceId) {
            _chatState.value = cur.copy(pendingEchoes = echoes)
        }
    }

    fun resendPendingEcho(surfaceId: String, echoId: String) {
        val echo = pendingEchoesFor(surfaceId).firstOrNull { it.id == echoId } ?: return
        if (echo.isSending) return
        val agentWorking = agents.value.firstOrNull { it.surfaceId == surfaceId }?.status == AgentStatus.WORKING
        val markedSending = updatePendingEchoes(surfaceId) { echoes ->
            echoes.map { if (it.id == echoId) it.copy(isSending = true, isQueued = agentWorking) else it }
        }
        syncActiveChatPendingEchoes(surfaceId, markedSending)
        viewModelScope.launch(Dispatchers.IO) {
            val cClient = cmux
            if (cClient == null) {
                val restored = updatePendingEchoes(surfaceId) { echoes ->
                    echoes.map { if (it.id == echoId) it.copy(isSending = false) else it }
                }
                syncActiveChatPendingEchoes(surfaceId, restored)
                showToast("cmux not connected")
                return@launch
            }
            val grid = runCatching { cClient.readLiveGrid(surfaceId) }.getOrNull()
            runCatching {
                if (isEchoAlreadyInPrompt(grid, echo.text)) {
                    cClient.sendKey(surfaceId, "enter")
                } else {
                    cClient.sendChatMessage(surfaceId, echo.text)
                }
            }.onSuccess {
                val nowMs = System.currentTimeMillis()
                val updated = updatePendingEchoes(surfaceId) { echoes ->
                    val marked = echoes.map {
                        if (it.id == echoId) it.copy(isSending = false, isQueued = agentWorking, sentAtMs = nowMs) else it
                    }
                    val cur = _chatState.value
                    if (cur.surfaceId == surfaceId && cur.rows.isNotEmpty()) {
                        reconcilePendingEchoes(marked, cur.rows)
                    } else {
                        marked
                    }
                }
                syncActiveChatPendingEchoes(surfaceId, updated)
                delay(1_200L)
                val cur = _chatState.value
                val path = cur.transcriptPath
                val kClient = kevind
                if (_selectedSurfaceId.value == surfaceId && cur.surfaceId == surfaceId &&
                    !path.isNullOrBlank() && kClient != null && kClient.connected.value &&
                    pendingEchoesFor(surfaceId).any { it.id == echoId }
                ) {
                    runCatching { kClient.subscribeChat(path, limit = maxOf(200, cur.rows.size)) }
                        .onSuccess { tail ->
                            val remaining = updatePendingEchoes(surfaceId) { echoes ->
                                reconcilePendingEchoes(echoes, tail.rows)
                            }
                            val latest = _chatState.value
                            if (latest.surfaceId == surfaceId) {
                                val oldestSeq = tail.rows.firstOrNull()?.seq ?: 0
                                _chatState.value = latest.copy(
                                    rows = tail.rows,
                                    pendingEchoes = remaining,
                                    hasMoreOlder = oldestSeq > 0,
                                )
                            }
                        }
                }
            }.onFailure { err ->
                val restored = updatePendingEchoes(surfaceId) { echoes ->
                    echoes.map { if (it.id == echoId) it.copy(isSending = false) else it }
                }
                syncActiveChatPendingEchoes(surfaceId, restored)
                showToast(err.message ?: "Failed to resend message")
            }
        }
    }

    fun forceSendQueuedEcho(surfaceId: String, echoId: String) {
        val echo = pendingEchoesFor(surfaceId).firstOrNull { it.id == echoId } ?: return
        if (echo.isSending) return
        val agent = agents.value.firstOrNull { it.surfaceId == surfaceId }
        val displayName = agent?.displayName ?: "agent"
        val isAgy = isAgyAgent(agent)
        if (!isAgy) {
            // Claude Code / Codex don't support Alt+M mid-turn steer: interrupt & auto-flush cleanly.
            stopAgent(surfaceId)
            return
        }
        val markedSending = updatePendingEchoes(surfaceId) { echoes ->
            echoes.map { if (it.id == echoId) it.copy(isSending = true, isQueued = false) else it }
        }
        syncActiveChatPendingEchoes(surfaceId, markedSending)
        viewModelScope.launch(Dispatchers.IO) {
            val cClient = cmux
            if (cClient == null) {
                val restored = updatePendingEchoes(surfaceId) { echoes ->
                    echoes.map { if (it.id == echoId) it.copy(isSending = false, isQueued = true) else it }
                }
                syncActiveChatPendingEchoes(surfaceId, restored)
                showToast("cmux not connected")
                return@launch
            }
            runCatching {
                cClient.sendKey(surfaceId, "alt-m")
            }.onSuccess {
                val nowMs = System.currentTimeMillis()
                val updated = updatePendingEchoes(surfaceId) { echoes ->
                    val marked = echoes.map {
                        if (it.id == echoId) it.copy(isSending = false, isQueued = false, sentAtMs = nowMs) else it
                    }
                    val cur = _chatState.value
                    if (cur.surfaceId == surfaceId && cur.rows.isNotEmpty()) {
                        reconcilePendingEchoes(marked, cur.rows)
                    } else {
                        marked
                    }
                }
                syncActiveChatPendingEchoes(surfaceId, updated)
                showToast("Force-sent queued message to $displayName (Alt+M)")
                runCatching { cClient.refreshInventory() }
                delay(1_200L)
                val cur = _chatState.value
                val path = cur.transcriptPath
                val kClient = kevind
                if (_selectedSurfaceId.value == surfaceId && cur.surfaceId == surfaceId &&
                    !path.isNullOrBlank() && kClient != null && kClient.connected.value &&
                    pendingEchoesFor(surfaceId).any { it.id == echoId }
                ) {
                    runCatching { kClient.subscribeChat(path, limit = maxOf(200, cur.rows.size)) }
                        .onSuccess { tail ->
                            val remaining = updatePendingEchoes(surfaceId) { echoes ->
                                reconcilePendingEchoes(echoes, tail.rows)
                            }
                            val latest = _chatState.value
                            if (latest.surfaceId == surfaceId) {
                                val oldestSeq = tail.rows.firstOrNull()?.seq ?: 0
                                _chatState.value = latest.copy(
                                    rows = tail.rows,
                                    pendingEchoes = remaining,
                                    hasMoreOlder = oldestSeq > 0,
                                )
                            }
                        }
                }
            }.onFailure { err ->
                val restored = updatePendingEchoes(surfaceId) { echoes ->
                    echoes.map { if (it.id == echoId) it.copy(isSending = false, isQueued = true) else it }
                }
                syncActiveChatPendingEchoes(surfaceId, restored)
                showToast(err.message ?: "Failed to force-send message")
            }
        }
    }

    fun dismissPendingEcho(surfaceId: String, echoId: String) {
        val remaining = updatePendingEchoes(surfaceId) { echoes ->
            echoes.filterNot { it.id == echoId }
        }
        syncActiveChatPendingEchoes(surfaceId, remaining)
    }

    fun clearCreateAgentError() {
        _createAgentError.value = null
    }

    fun createNewAgent(
        preset: AgentLaunchPreset,
        cwd: String,
        title: String?,
        workspaceId: String?,
    ) {
        if (_isCreatingAgent.value) return
        val cClient = cmux
        if (cClient == null || !ssh.isConnected) {
            _createAgentError.value = "Not connected to Mac host"
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _isCreatingAgent.value = true
            _createAgentError.value = null
            runCatching {
                val cleanCwd = cwd.trim().takeIf { it.isNotEmpty() }
                val (_, createdSurfaceId) = if (workspaceId == null) {
                    cClient.createWorkspace(title = title, cwd = cleanCwd, argv = preset.argv)
                } else {
                    cClient.createTerminal(workspaceId = workspaceId, cwd = cleanCwd, argv = preset.argv)
                }
                cClient.refreshInventory()
                createdSurfaceId
            }.onSuccess { createdSurfaceId ->
                _isCreatingAgent.value = false
                val targetSurface = if (preset == AgentLaunchPreset.TERMINAL) {
                    DetailSurface.TERMINAL
                } else {
                    DetailSurface.CHAT
                }
                openAgent(createdSurfaceId, targetSurface)
                showToast("Launched ${preset.label}")
            }.onFailure { err ->
                _isCreatingAgent.value = false
                _createAgentError.value = err.message ?: "Failed to launch agent"
            }
        }
    }

    fun closeAgentSurface(surfaceId: String, force: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val cClient = cmux
            if (cClient == null) {
                showToast("cmux not connected")
                return@launch
            }
            runCatching { cClient.closeSurface(surfaceId, force) }
                .onSuccess {
                    if (_selectedSurfaceId.value == surfaceId) {
                        closeAgentDetail()
                    }
                    if (surfaceId in _pinnedSurfaceIds.value) {
                        val updatedPins = _pinnedSurfaceIds.value - surfaceId
                        _pinnedSurfaceIds.value = updatedPins
                        hostStore.setPinnedSurfaceIds(updatedPins)
                    }
                    cClient.refreshInventory()
                    showToast("Pane closed")
                }
                .onFailure { err ->
                    showToast(err.message ?: "Failed to close pane")
                }
        }
    }

    fun switchDetailSurface(surface: DetailSurface) {
        val prevSurface = _detailSurface.value
        _detailSurface.value = surface
        if (prevSurface == DetailSurface.DIFFS && surface != DetailSurface.DIFFS) {
            refreshDiffstats()
        }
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
        val wasDiffs = _detailSurface.value == DetailSurface.DIFFS
        _selectedSurfaceId.value = null
        if (sid != null) {
            viewModelScope.launch(Dispatchers.IO) {
                cmux?.clearViewport(sid)
                _chatState.value.transcriptPath?.let { kevind?.unsubscribeChat(it) }
            }
        }
        if (wasDiffs) {
            refreshDiffstats()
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

    fun dismissBlockedPrompt(surfaceId: String) {
        val agent = agents.value.firstOrNull { it.surfaceId == surfaceId }
        val fingerprint = _promptsBySurface.value[surfaceId]?.fingerprint
        val dismissEpoch = promptEpochCounter.incrementAndGet()
        inFlightEnrichJobs.remove(surfaceId)?.cancel()
        _enrichingSurfaces.update { it - surfaceId }
        _dismissedBlocked.update {
            it + (surfaceId to DismissedBlockedEntry(
                fingerprint = fingerprint,
                fallbackSummary = agent?.summary?.text,
                dismissedAtMs = System.currentTimeMillis(),
                dismissEpoch = dismissEpoch,
            ))
        }
        _promptsBySurface.update { it - surfaceId }
        if (agent != null && agent.isUnread) {
            markAgentRead(agent)
        }
    }

    fun dismissBlockedAgent(surfaceId: String) = dismissBlockedPrompt(surfaceId)

    fun dismissQueueItem(item: ActionQueueItem) {
        if (item.kind == ActionQueueKind.BLOCKED) {
            dismissBlockedPrompt(item.agent.surfaceId)
        } else {
            markAgentRead(item.agent)
        }
    }

    private fun reconcileDismissedBlocked(list: List<AgentItem>) {
        val current = _dismissedBlocked.value
        if (current.isEmpty()) return
        val pruned = ActionQueueEngine.pruneDismissedBlocked(current, list)
        if (pruned.size != current.size) {
            _dismissedBlocked.value = pruned
        }
    }

    private fun pruneStaleTranscriptCache(list: List<AgentItem>) {
        val current = _transcriptCache.value
        if (current.isEmpty()) return
        val bySurface = list.associateBy { it.surfaceId }
        val staleKeys = current.entries.mapNotNull { (sid, entry) ->
            val agent = bySurface[sid]
            if (agent == null || entry.key != transcriptCacheKey(agent)) sid else null
        }
        if (staleKeys.isNotEmpty()) {
            _transcriptCache.update { it - staleKeys.toSet() }
        }
        if (list.isNotEmpty() && _pendingEchoesBySurface.value.isNotEmpty()) {
            val activeIds = bySurface.keys
            _pendingEchoesBySurface.update { current ->
                prunePendingEchoesBySurface(current, activeIds)
            }
        }
    }

    private fun preEnrichNewlyBlocked(list: List<AgentItem>) {
        val currentBlocked = list
            .asSequence()
            .filter { it.status == AgentStatus.BLOCKED }
            .map { it.surfaceId }
            .toSet()
        val newlyBlocked = currentBlocked - prevBlockedSurfaceIds
        prevBlockedSurfaceIds = currentBlocked
        if (newlyBlocked.isEmpty()) return
        val dismissed = _dismissedBlocked.value
        val prompts = _promptsBySurface.value
        val toEnrich = newlyBlocked.filter { sid ->
            !ActionQueueEngine.isBlockedDismissed(
                surfaceId = sid,
                status = AgentStatus.BLOCKED,
                prompt = prompts[sid],
                dismissedBlocked = dismissed,
            )
        }
        if (toEnrich.isNotEmpty()) {
            enrichVisiblePrompts(toEnrich)
        }
    }

    private fun applyParsedPrompt(
        surfaceId: String,
        snap: PromptSnapshot,
        readEpoch: Long = promptEpochCounter.incrementAndGet(),
    ) {
        val agentSummary = agents.value.firstOrNull { it.surfaceId == surfaceId }?.summary?.text
        val result = ActionQueueEngine.reconcileLivePromptRead(
            surfaceId = surfaceId,
            snap = snap,
            readEpoch = readEpoch,
            prompts = _promptsBySurface.value,
            dismissedBlocked = _dismissedBlocked.value,
            agentSummary = agentSummary,
        )
        if (!result.accepted) return
        _dismissedBlocked.value = result.dismissed
        _promptsBySurface.value = result.prompts
    }

    fun markAllRead() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { kevind?.markAllRead() }
                .onSuccess { showToast("Marked all agents read") }
        }
    }

    fun enrichVisiblePrompts(surfaceIds: List<String>) {
        val targets = surfaceIds
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .filter { sid -> _promptsBySurface.value[sid] == null && sid !in _enrichingSurfaces.value }
            .toList()
        for (sid in targets) {
            enrichPrompt(sid)
        }
    }

    fun enrichPrompt(surfaceId: String) {
        val cClient = cmux ?: return
        var acquired = false
        _enrichingSurfaces.update { current ->
            if (surfaceId in current) {
                current
            } else {
                acquired = true
                current + surfaceId
            }
        }
        if (!acquired) return
        val readEpoch = promptEpochCounter.incrementAndGet()
        val job = viewModelScope.launch(Dispatchers.IO) {
            try {
                enrichSemaphore.withPermit {
                    val grid = cClient.readLiveGrid(surfaceId)
                    if (grid != null) {
                        applyParsedPrompt(surfaceId, PromptParser.parse(grid), readEpoch)
                    }
                }
            } catch (_: Throwable) {
            } finally {
                inFlightEnrichJobs.remove(surfaceId)
                _enrichingSurfaces.update { it - surfaceId }
            }
        }
        inFlightEnrichJobs[surfaceId] = job
    }

    fun submitPromptChoice(surfaceId: String, choice: PromptChoice) {
        val snapshot = _promptsBySurface.value[surfaceId] ?: return
        val targetAgent = agents.value.firstOrNull { it.surfaceId == surfaceId }
        val shouldCheckAgyWrapper = AgyProjectWrapperInstaller.isAgyPersistentProjectChoice(targetAgent, choice)
        viewModelScope.launch(Dispatchers.IO) {
            val res = cmux?.submitVerifiedChoice(surfaceId, snapshot.fingerprint, choice.key)
                ?: Result.failure(IllegalStateException("cmux not connected"))
            res.onSuccess {
                promptEpochCounter.incrementAndGet()
                inFlightEnrichJobs.remove(surfaceId)?.cancel()
                showToast("Sent \"${choice.label}\"")
                _promptsBySurface.update { it - surfaceId }
                cmux?.refreshInventory()
                if (shouldCheckAgyWrapper) {
                    maybePromptAgyProjectWrapper()
                }
            }.onFailure { err ->
                showToast(err.message ?: "Prompt changed — refreshed")
                enrichPrompt(surfaceId)
            }
        }
    }

    fun persistAgyProjectRules(
        surfaceId: String,
        cwd: String,
        rulesText: String,
        approveAfterSave: Boolean = true,
    ) {
        val rules = AgyProjectPermissionRule.normalizeEditedRules(rulesText)
        if (rules.isEmpty()) {
            showToast("Enter at least one valid rule (truncated lines with … or ⋯ are skipped)")
            return
        }
        val script = AgyProjectPermissionRule.buildSaveProjectRulesScript(cwd, rules)
        if (script == null) {
            showToast("Could not determine project folder for this agent")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val res = runCatching { ssh.execOneShot(script, timeoutMs = 10_000L) }.getOrNull()
            val parsed = if (res != null && res.exitCode == 0) {
                AgyProjectPermissionRule.parseSaveResult(res.stdout)
            } else {
                null
            }
            if (parsed == null) {
                val detail = res?.stderr?.trim()?.takeIf { it.isNotEmpty() } ?: "Failed to save project rule"
                showToast(detail)
                return@launch
            }
            val (projectName, addedCount) = parsed
            val summary = if (addedCount > 0) {
                "Saved $addedCount rule${if (addedCount == 1) "" else "s"} to $projectName"
            } else {
                "Rule already in $projectName"
            }
            showToast(summary)
            maybePromptAgyProjectWrapper()
            if (approveAfterSave) {
                val snap = _promptsBySurface.value[surfaceId]
                val yesChoice = snap?.choices?.firstOrNull { it.key == "1" } ?: snap?.choices?.firstOrNull()
                if (yesChoice != null) {
                    submitPromptChoice(surfaceId, yesChoice)
                }
            }
        }
    }

    fun amendCommandPrompt(surfaceId: String, note: String) {
        val clean = note.trim()
        if (clean.isEmpty()) return
        val snapshot = _promptsBySurface.value[surfaceId] ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val res = cmux?.submitVerifiedAmendNote(surfaceId, snapshot.fingerprint, clean)
                ?: Result.failure(IllegalStateException("cmux not connected"))
            res.onSuccess {
                promptEpochCounter.incrementAndGet()
                inFlightEnrichJobs.remove(surfaceId)?.cancel()
                showToast("Approved with amend note")
                _promptsBySurface.update { it - surfaceId }
                cmux?.refreshInventory()
            }.onFailure { err ->
                showToast(err.message ?: "Prompt changed; refreshed")
                enrichPrompt(surfaceId)
            }
        }
    }

    private fun maybePromptAgyProjectWrapper() {
        val host = _activeHost.value ?: return
        if (hostStore.isAgyWrapperPrompted(host.id)) return
        if (_agyWrapperPrompt.value != null) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val out = ssh.execOneShot(AgyProjectWrapperInstaller.buildInspectWrapperScript(), timeoutMs = 8_000L)
                val status = AgyProjectWrapperInstaller.parseInspectOutput(out.stdout)
                if (status.isInstalled || !status.canInstallAnything) {
                    hostStore.markAgyWrapperPrompted(host.id)
                } else {
                    _agyWrapperPrompt.value = AgyWrapperPromptState(
                        hostId = host.id,
                        hostName = host.name.ifBlank { host.host },
                        status = status,
                    )
                }
            }
        }
    }

    fun dismissAgyProjectWrapperPrompt() {
        val current = _agyWrapperPrompt.value
        if (current != null) {
            hostStore.markAgyWrapperPrompted(current.hostId)
        }
        _agyWrapperPrompt.value = null
    }

    fun installAgyProjectWrapper() {
        val current = _agyWrapperPrompt.value ?: return
        if (current.isInstalling) return
        _agyWrapperPrompt.value = current.copy(isInstalling = true, error = null)
        viewModelScope.launch(Dispatchers.IO) {
            val script = AgyProjectWrapperInstaller.buildInstallWrapperScript(current.status)
            runCatching {
                val res = ssh.execOneShot(script, timeoutMs = 12_000L)
                if (res.exitCode != 0 && !res.stdout.contains("OK")) {
                    error(res.stderr.trim().ifEmpty { "Wrapper install exited with ${res.exitCode}" })
                }
            }.onSuccess {
                hostStore.markAgyWrapperPrompted(current.hostId)
                _agyWrapperPrompt.value = null
                showToast("Installed agy project wrapper on ${current.hostName}")
            }.onFailure { err ->
                _agyWrapperPrompt.value = current.copy(
                    isInstalling = false,
                    error = err.message ?: "Failed to install wrapper",
                )
            }
        }
    }

    // --- Chat Timeline ---

    private fun openChatForSurface(surfaceId: String) {
        chatLoadJob?.cancel()
        chatLoadJob = viewModelScope.launch(Dispatchers.IO) {
            val prevChat = _chatState.value
            val prevPath = prevChat.transcriptPath
            if (prevPath != null && prevChat.surfaceId != surfaceId) {
                kevind?.unsubscribeChat(prevPath)
            }
            val retainedPath = prevPath?.takeIf { prevChat.surfaceId == surfaceId && it.isNotBlank() }
                ?: _transcriptCache.value[surfaceId]?.path
            val retainedEchoes = pendingEchoesFor(surfaceId)
            val activeHostId = _activeHost.value?.id.orEmpty()
            val diskCachedRows = if (prevChat.surfaceId != surfaceId && activeHostId.isNotBlank() && !retainedPath.isNullOrBlank()) {
                runCatching { chatDiskCache.loadRows(activeHostId, retainedPath) }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            val initialRows = when {
                prevChat.surfaceId == surfaceId && prevChat.rows.isNotEmpty() -> prevChat.rows
                diskCachedRows.isNotEmpty() -> diskCachedRows
                else -> emptyList()
            }
            _chatState.value = ChatSessionState(
                surfaceId = surfaceId,
                transcriptPath = retainedPath,
                rows = initialRows,
                pendingEchoes = reconcilePendingEchoes(retainedEchoes, initialRows),
                isLoading = initialRows.isEmpty(),
                isRefreshing = initialRows.isNotEmpty(),
            )

            // Fetch live grid in parallel so slow cmux frames never block transcript loading
            launch {
                val readEpoch = promptEpochCounter.incrementAndGet()
                runCatching { cmux?.readLiveGrid(surfaceId) }?.getOrNull()?.let { grid ->
                    if (_selectedSurfaceId.value == surfaceId) {
                        applyParsedPrompt(surfaceId, PromptParser.parse(grid), readEpoch)
                    }
                }
            }

            if (_selectedSurfaceId.value != surfaceId) return@launch
            val agent = agents.value.firstOrNull { it.surfaceId == surfaceId }
                ?: if (retainedPath == null) {
                    withTimeoutOrNull(4_500L) {
                        agents.first { list -> list.any { it.surfaceId == surfaceId } }
                    }?.firstOrNull { it.surfaceId == surfaceId }
                } else {
                    null
                }
            if (_selectedSurfaceId.value != surfaceId) return@launch
            refreshSlashCommandsForAgent(agent)
            val cachedPath = agent?.let { resolveCachedTranscriptPath(_transcriptCache.value, it) }
            val path = if (isAgyAgent(agent)) {
                // Always unwrap potential subagent sessionIds/transcriptPaths from agy SessionStart hooks
                // unless we already resolved & cached the verified parent path for this PID.
                cachedPath ?: discoverTranscriptPath(agent) ?: agent?.transcriptPath ?: retainedPath
            } else {
                cachedPath ?: agent?.transcriptPath ?: retainedPath ?: discoverTranscriptPath(agent)
            }
            if (_selectedSurfaceId.value != surfaceId) return@launch
            if (path == null) {
                remoteLogger.log(
                    level = KevinRemoteLogger.LEVEL_WARN,
                    category = "chat",
                    message = "No transcript file discovered for pane",
                    fields = mapOf(
                        "surfaceId" to surfaceId,
                        "agentSource" to (agent?.agentSource ?: "unknown"),
                        "pid" to (agent?.foregroundPid?.toString() ?: "none"),
                    ),
                )
                _chatState.value = ChatSessionState(
                    surfaceId = surfaceId,
                    pendingEchoes = pendingEchoesFor(surfaceId),
                    isLoading = false,
                    error = "No structured transcript file found for this pane yet. Switch to Terminal for live output.",
                )
                return@launch
            }
            if (agent != null) {
                val key = transcriptCacheKey(agent)
                _transcriptCache.update { it + (surfaceId to CachedTranscriptPath(key, path)) }
            }
            // Instant disk-cache render if path was newly resolved and UI is still empty
            if (_chatState.value.surfaceId == surfaceId && _chatState.value.rows.isEmpty() && activeHostId.isNotBlank()) {
                val warmRows = runCatching { chatDiskCache.loadRows(activeHostId, path) }.getOrDefault(emptyList())
                if (warmRows.isNotEmpty() && _selectedSurfaceId.value == surfaceId) {
                    _chatState.value = _chatState.value.copy(
                        transcriptPath = path,
                        rows = warmRows,
                        pendingEchoes = reconcilePendingEchoes(pendingEchoesFor(surfaceId), warmRows),
                        isLoading = false,
                        isRefreshing = true,
                    )
                }
            }

            val kClient = kevind
            val kevindReady = kClient != null && (
                kClient.connected.value ||
                    withTimeoutOrNull(4_500L) { kClient.connected.first { it } } == true
                )
            if (_selectedSurfaceId.value != surfaceId) return@launch
            if (!kevindReady || kClient == null) {
                _chatState.value = _chatState.value.copy(
                    surfaceId = surfaceId,
                    transcriptPath = path,
                    isLoading = false,
                    isRefreshing = false,
                    error = if (_chatState.value.rows.isEmpty()) {
                        "kevind host helper is not running on this Mac. Run Kevin's Host Helper or use Terminal."
                    } else {
                        null
                    },
                )
                return@launch
            }

            runCatching { kClient.subscribeChat(path, limit = 200) }
                .onSuccess { tail ->
                    if (activeHostId.isNotBlank()) {
                        runCatching { chatDiskCache.replaceRows(activeHostId, path, tail.rows) }
                    }
                    val remainingEchoes = updatePendingEchoes(surfaceId) { echoes ->
                        reconcilePendingEchoes(echoes, tail.rows)
                    }
                    if (_selectedSurfaceId.value != surfaceId) return@onSuccess
                    val oldestSeq = tail.rows.firstOrNull()?.seq ?: 0
                    _chatState.value = ChatSessionState(
                        surfaceId = surfaceId,
                        transcriptPath = path,
                        rows = tail.rows,
                        pendingEchoes = remainingEchoes,
                        isLoading = false,
                        isRefreshing = false,
                        hasMoreOlder = oldestSeq > 0,
                    )
                }
                .onFailure { err ->
                    remoteLogger.log("ERROR", "chat", "subscribeChat failed", mapOf("err" to (err.message ?: "unknown")))
                    if (_selectedSurfaceId.value != surfaceId) return@onFailure
                    _chatState.value = _chatState.value.copy(
                        surfaceId = surfaceId,
                        transcriptPath = path,
                        isLoading = false,
                        isRefreshing = false,
                        error = if (_chatState.value.rows.isEmpty()) (err.message ?: "Failed to load chat transcript") else null,
                    )
                }
        }
    }

    fun refreshChat(surfaceId: String, isResume: Boolean = false) {
        val cur = _chatState.value
        // For manual pull-to-refresh while already refreshing, avoid double-firing;
        // on app resume, cancel any stale/stuck refresh so we always fetch the latest turn.
        if (!isResume && cur.isRefreshing && chatRefreshJob?.isActive == true) return
        chatRefreshJob?.cancel()
        chatRefreshJob = viewModelScope.launch(Dispatchers.IO) {
            if (!ssh.isAlive()) {
                val host = _activeHost.value
                if (host != null && !manualDisconnect) {
                    maybeTriggerAutoReconnect("chat refresh (ssh down)", immediate = true)
                    return@launch
                }
            }
            if (!isResume) {
                _chatState.value = _chatState.value.copy(isRefreshing = true)
            }
            try {
                suspend fun runRefresh() {
                    launch {
                        val readEpoch = promptEpochCounter.incrementAndGet()
                        runCatching { cmux?.readLiveGrid(surfaceId) }?.getOrNull()?.let { grid ->
                            if (_selectedSurfaceId.value == surfaceId) {
                                applyParsedPrompt(surfaceId, PromptParser.parse(grid), readEpoch)
                            }
                        }
                    }

                    if (_selectedSurfaceId.value != surfaceId) return
                    val agent = agents.value.firstOrNull { it.surfaceId == surfaceId }
                    val prevPath = cur.transcriptPath?.takeIf { cur.surfaceId == surfaceId && it.isNotBlank() }
                    // On app resume, reuse the known transcript path immediately for instant sync
                    // (avoiding an 8s SSH discovery stall); manual pull-to-refresh always re-discovers
                    // so session switches or earlier agy subagent hijacks heal immediately.
                    val path = if (isResume && prevPath != null) {
                        prevPath
                    } else {
                        val discoveredPath = discoverTranscriptPath(agent)
                        discoveredPath
                            ?: agent?.transcriptPath
                            ?: prevPath
                            ?: _transcriptCache.value[surfaceId]?.path
                    }

                    if (_selectedSurfaceId.value != surfaceId) return
                    if (path == null) {
                        _chatState.value = _chatState.value.copy(
                            surfaceId = surfaceId,
                            error = "No structured transcript file found for this pane yet. Switch to Terminal for live output.",
                        )
                        return
                    }
                    if (agent != null) {
                        val key = transcriptCacheKey(agent)
                        _transcriptCache.update { it + (surfaceId to CachedTranscriptPath(key, path)) }
                    }

                    val kClient = kevind
                    if (kClient == null) {
                        _chatState.value = _chatState.value.copy(
                            surfaceId = surfaceId,
                            transcriptPath = path,
                            error = "kevind host helper is not running on this Mac. Run Kevin's Host Helper or use Terminal.",
                        )
                        return
                    }
                    if (!kClient.connected.value) {
                        kClient.reconnectNow()
                        val waited = withTimeoutOrNull(4_500L) { kClient.connected.first { it } } == true
                        if (!waited) {
                            if (!manualDisconnect && _activeHost.value != null) {
                                ssh.disconnect()
                                maybeTriggerAutoReconnect("kevind disconnected during chat refresh", immediate = true)
                            }
                            return
                        }
                    }

                    val pathChanged = prevPath != null && prevPath != path
                    if (pathChanged) {
                        runCatching { kClient.unsubscribeChat(prevPath) }
                    }
                    val limit = if (pathChanged) 200 else maxOf(200, _chatState.value.rows.size)
                    val subscribeTimeoutMs = if (isResume) 4_500L else 10_000L
                    var tailResult = runCatching {
                        kClient.subscribeChat(path, limit = limit, timeoutMs = subscribeTimeoutMs)
                    }
                    // If the WebSocket was half-open/zombie after app backgrounding, force a fresh
                    // kevind WebSocket reconnect and retry subscribeChat once automatically.
                    if (tailResult.isFailure && _selectedSurfaceId.value == surfaceId) {
                        kClient.forceReconnect()
                        val reconnected = withTimeoutOrNull(4_500L) { kClient.connected.first { it } } == true
                        if (reconnected) {
                            tailResult = runCatching {
                                kClient.subscribeChat(path, limit = limit, timeoutMs = 8_000L)
                            }
                        } else if (!manualDisconnect && _activeHost.value != null) {
                            ssh.disconnect()
                            maybeTriggerAutoReconnect("kevind bridge hung on chat resume", immediate = true)
                            return
                        }
                    }

                    tailResult
                        .onSuccess { tail ->
                            val activeHostId = _activeHost.value?.id.orEmpty()
                            if (activeHostId.isNotBlank()) {
                                runCatching { chatDiskCache.replaceRows(activeHostId, path, tail.rows) }
                            }
                            val remainingEchoes = updatePendingEchoes(surfaceId) { echoes ->
                                reconcilePendingEchoes(echoes, tail.rows)
                            }
                            if (_selectedSurfaceId.value != surfaceId) return@onSuccess
                            val oldestSeq = tail.rows.firstOrNull()?.seq ?: 0
                            _chatState.value = _chatState.value.copy(
                                surfaceId = surfaceId,
                                transcriptPath = path,
                                rows = tail.rows,
                                pendingEchoes = remainingEchoes,
                                hasMoreOlder = oldestSeq > 0,
                                error = null,
                            )
                            // On resume, if the agent is still working or has queued echoes, run one
                            // quiet follow-up tail sync 1.5s later in case the final turn was mid-flush.
                            if (isResume && (remainingEchoes.isNotEmpty() || agent?.status == AgentStatus.WORKING)) {
                                launch {
                                    delay(1_500L)
                                    if (_selectedSurfaceId.value == surfaceId && kClient.connected.value) {
                                        runCatching {
                                            kClient.subscribeChat(path, limit = maxOf(200, _chatState.value.rows.size), timeoutMs = 5_000L)
                                        }.onSuccess { followTail ->
                                            if (_selectedSurfaceId.value == surfaceId && _chatState.value.transcriptPath == path) {
                                                val followEchoes = updatePendingEchoes(surfaceId) { echoes ->
                                                    reconcilePendingEchoes(echoes, followTail.rows)
                                                }
                                                val followOldest = followTail.rows.firstOrNull()?.seq ?: 0
                                                _chatState.value = _chatState.value.copy(
                                                    rows = followTail.rows,
                                                    pendingEchoes = followEchoes,
                                                    hasMoreOlder = followOldest > 0,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        .onFailure { err ->
                            if (!isResume) {
                                showToast(err.message ?: "Failed to refresh transcript")
                            }
                        }
                }
                if (isResume) {
                    runRefresh()
                } else {
                    runWithMinRefreshDuration { runRefresh() }
                }
            } finally {
                if (!isResume) {
                    _chatState.value = _chatState.value.copy(isRefreshing = false)
                }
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
            runCatching { kevind?.pageChat(path, before = firstSeq, limit = 150) }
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
        val remotePath = _pendingAttachmentRemotePath.value
        val trimmed = text.trim()
        val finalMessage = when {
            remotePath != null && trimmed.isNotEmpty() -> "[Attached image: $remotePath]\n$trimmed"
            remotePath != null -> remotePath
            else -> trimmed
        }
        if (finalMessage.isEmpty()) return
        val echoId = "echo-${UUID.randomUUID()}"
        val agentWorking = agents.value.firstOrNull { it.surfaceId == surfaceId }?.status == AgentStatus.WORKING
        val curBefore = _chatState.value
        val echo = PendingChatEcho(
            id = echoId,
            text = finalMessage,
            sentAtMs = System.currentTimeMillis(),
            minSeqExclusive = if (curBefore.surfaceId == surfaceId) (curBefore.rows.lastOrNull()?.seq ?: -1) else -1,
            isSending = true,
            isQueued = agentWorking,
        )
        val updatedBefore = updatePendingEchoes(surfaceId) { it + echo }
        if (curBefore.surfaceId == surfaceId) {
            _chatState.value = curBefore.copy(
                pendingEchoes = updatedBefore,
                isSending = true,
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { cmux?.sendChatMessage(surfaceId, finalMessage) }
                .onSuccess {
                    val after = _chatState.value
                    val rowsForSurface = if (after.surfaceId == surfaceId) after.rows else emptyList()
                    val updatedEchoes = updatePendingEchoes(surfaceId) { echoes ->
                        val markedSent = echoes.map {
                            if (it.id == echoId) it.copy(isSending = false) else it
                        }
                        if (rowsForSurface.isNotEmpty()) {
                            reconcilePendingEchoes(markedSent, rowsForSurface)
                        } else {
                            markedSent
                        }
                    }
                    if (after.surfaceId == surfaceId) {
                        _chatState.value = after.copy(
                            pendingEchoes = updatedEchoes,
                            isSending = false,
                        )
                    } else {
                        _chatState.value = after.copy(isSending = false)
                    }
                    if (remotePath != null) {
                        clearPendingAttachment()
                    }
                    // Gently reconcile transcript tail in case kevind didn't push an immediate delta
                    launch {
                        delay(1_200L)
                        val cur = _chatState.value
                        if (_selectedSurfaceId.value != surfaceId || cur.surfaceId != surfaceId) return@launch
                        if (pendingEchoesFor(surfaceId).none { it.id == echoId }) return@launch
                        val path = cur.transcriptPath ?: return@launch
                        val kClient = kevind ?: return@launch
                        if (!kClient.connected.value) return@launch
                        runCatching { kClient.subscribeChat(path, limit = maxOf(200, cur.rows.size)) }
                            .onSuccess { tail ->
                                val remainingEchoes = updatePendingEchoes(surfaceId) { echoes ->
                                    reconcilePendingEchoes(echoes, tail.rows)
                                }
                                val latest = _chatState.value
                                if (latest.surfaceId == surfaceId) {
                                    val oldestSeq = tail.rows.firstOrNull()?.seq ?: 0
                                    _chatState.value = latest.copy(
                                        rows = tail.rows,
                                        pendingEchoes = remainingEchoes,
                                        hasMoreOlder = oldestSeq > 0,
                                    )
                                }
                            }
                    }
                }
                .onFailure { err ->
                    remoteLogger.log(
                        level = KevinRemoteLogger.LEVEL_ERROR,
                        category = "cmux-send",
                        message = "sendChatMessage failed: ${err.message}",
                        fields = mapOf("surfaceId" to surfaceId),
                    )
                    val remaining = updatePendingEchoes(surfaceId) { echoes ->
                        echoes.filterNot { it.id == echoId }
                    }
                    val after = _chatState.value
                    _chatState.value = after.copy(
                        pendingEchoes = if (after.surfaceId == surfaceId) remaining else after.pendingEchoes,
                        isSending = false,
                    )
                    showToast(err.message ?: "Failed to send message")
                }
        }
    }

    private fun pendingEchoesFor(surfaceId: String): List<PendingChatEcho> =
        _pendingEchoesBySurface.value[surfaceId].orEmpty()

    private fun updatePendingEchoes(
        surfaceId: String,
        transform: (List<PendingChatEcho>) -> List<PendingChatEcho>,
    ): List<PendingChatEcho> {
        var updatedForSurface: List<PendingChatEcho> = emptyList()
        _pendingEchoesBySurface.update { current ->
            val next = transform(current[surfaceId].orEmpty())
            updatedForSurface = next
            if (next.isEmpty()) current - surfaceId else current + (surfaceId to next)
        }
        return updatedForSurface
    }

    // --- V3: Slash Commands, Attachments, Interactive Questions & Inline Images ---

    private fun refreshSlashCommandsForAgent(agent: AgentItem?) {
        val builtIns = SkillsDiscoveryClient.builtInCommands(agent?.agentSource)
        val hostId = _activeHost.value?.id.orEmpty()
        val cwd = agent?.cwd?.trim().orEmpty()
        val cacheKey = "$hostId|$cwd"

        fun mergeDisplayItems(remote: List<SlashCommandItem>): List<SlashCommandDisplayItem> {
            val seen = HashSet<String>()
            val merged = ArrayList<SlashCommandDisplayItem>(builtIns.size + remote.size)
            for (item in builtIns + remote) {
                val key = item.command.lowercase()
                if (seen.add(key)) {
                    merged.add(SlashCommandDisplayItem(item.command, item.description, item.source))
                }
            }
            return merged
        }

        val cached = remoteSkillsCache[cacheKey]
        _slashCommands.value = mergeDisplayItems(cached.orEmpty())

        if (cached != null || !ssh.isConnected) return
        skillsLoadJob?.cancel()
        skillsLoadJob = viewModelScope.launch(Dispatchers.IO) {
            val discovered = runCatching {
                SkillsDiscoveryClient.discoverRemoteSkills(ssh, cwd.takeIf { it.isNotEmpty() })
            }.getOrDefault(emptyList())
            remoteSkillsCache[cacheKey] = discovered
            _slashCommands.value = mergeDisplayItems(discovered)
        }
    }

    fun uploadChatAttachment(fileName: String, bytes: ByteArray) {
        if (bytes.isEmpty()) {
            _attachmentError.value = "Selected file is empty"
            return
        }
        if (bytes.size > 15 * 1024 * 1024) {
            _pendingAttachmentName.value = fileName
            _pendingAttachmentRemotePath.value = null
            _attachmentError.value = "Image exceeds 15 MB limit"
            return
        }
        if (!ssh.isConnected) {
            _pendingAttachmentName.value = fileName
            _pendingAttachmentRemotePath.value = null
            _attachmentError.value = "Not connected to Mac host"
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _pendingAttachmentName.value = fileName
            _pendingAttachmentRemotePath.value = null
            _isUploadingAttachment.value = true
            _attachmentError.value = null
            runCatching { ssh.uploadFileBytes(fileName, bytes) }
                .onSuccess { remotePath ->
                    _pendingAttachmentRemotePath.value = remotePath
                    _isUploadingAttachment.value = false
                }
                .onFailure { err ->
                    _isUploadingAttachment.value = false
                    _attachmentError.value = err.message ?: "Upload failed"
                }
        }
    }

    fun clearPendingAttachment() {
        _pendingAttachmentName.value = null
        _pendingAttachmentRemotePath.value = null
        _isUploadingAttachment.value = false
        _attachmentError.value = null
    }

    fun interactiveAnswerKey(
        surfaceId: String,
        question: InteractiveQuestion,
        option: InteractiveQuestionOption,
    ): String = "$surfaceId|${question.prompt}|${option.label}"

    fun answerInteractiveQuestion(
        surfaceId: String,
        question: InteractiveQuestion,
        option: InteractiveQuestionOption,
    ) {
        val key = interactiveAnswerKey(surfaceId, question, option)
        val promptSnap = _promptsBySurface.value[surfaceId]
        val matchingChoice = promptSnap?.choices?.firstOrNull { choice ->
            choice.key == option.index.toString() ||
                choice.label.equals(option.label, ignoreCase = true)
        }
        if (promptSnap != null && matchingChoice != null) {
            viewModelScope.launch(Dispatchers.IO) {
                val res = cmux?.submitVerifiedChoice(surfaceId, promptSnap.fingerprint, matchingChoice.key)
                    ?: Result.failure(IllegalStateException("cmux not connected"))
                res.onSuccess {
                    _answeredQuestionKeys.update { it + key }
                    _promptsBySurface.update { it - surfaceId }
                    showToast("Sent \"${option.label}\"")
                    cmux?.refreshInventory()
                }.onFailure {
                    cmux?.let { client ->
                        runCatching { client.sendChatMessage(surfaceId, option.label) }
                            .onSuccess {
                                _answeredQuestionKeys.update { it + key }
                            }
                            .onFailure { err ->
                                showToast(err.message ?: "Failed to send answer")
                            }
                    }
                }
            }
        } else {
            viewModelScope.launch(Dispatchers.IO) {
                _chatState.value = _chatState.value.copy(isSending = true)
                runCatching { cmux?.sendChatMessage(surfaceId, option.label) }
                    .onSuccess {
                        _chatState.value = _chatState.value.copy(isSending = false)
                        _answeredQuestionKeys.update { it + key }
                    }
                    .onFailure { err ->
                        _chatState.value = _chatState.value.copy(isSending = false)
                        showToast(err.message ?: "Failed to send answer")
                    }
            }
        }
    }

    fun submitInteractiveWizardAnswers(
        surfaceId: String,
        questions: List<InteractiveQuestion>,
        selections: Map<Int, Set<Int>>,
    ) {
        val formatted = QuestionWizardState.formatCombinedAnswers(questions, selections)
        if (formatted.isBlank()) return
        val newKeys = buildSet {
            questions.forEachIndexed { qIdx, question ->
                val chosen = selections[qIdx].orEmpty()
                question.options.filter { it.index in chosen }.forEach { opt ->
                    add(interactiveAnswerKey(surfaceId, question, opt))
                }
            }
        }
        if (newKeys.isNotEmpty()) {
            _answeredQuestionKeys.update { it + newKeys }
        }
        sendChatMessage(surfaceId, formatted)
    }

    fun loadChatImage(imageRef: ChatImageRef) {
        val key = imageRef.cacheKey()
        if (key.isEmpty()) return
        if (key in _chatImageBase64.value || key in _loadingChatImages.value) return

        viewModelScope.launch(Dispatchers.IO) {
            _loadingChatImages.update { it + key }
            try {
                var base64: String? = null
                val transcriptPath = _chatState.value.transcriptPath

                // 1. Try kevind blob fetch when offset/length and transcriptPath are available
                val parsedPair = imageRef.blobId?.split(':')?.takeIf { it.size == 2 }?.let { parts ->
                    val off = parts[0].toLongOrNull()
                    val len = parts[1].toIntOrNull()
                    if (off != null && len != null) off to len else null
                }
                val blobOff = imageRef.blobOffset ?: parsedPair?.first
                val blobLen = imageRef.blobLength ?: parsedPair?.second
                if (transcriptPath != null && blobOff != null && blobLen != null && kevind != null) {
                    base64 = runCatching { kevind?.fetchBlobBase64(transcriptPath, blobOff, blobLen) }.getOrNull()
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                }

                // 2. Fallback to safe SSH base64 read for local file paths (capped at 12 MB),
                // resolving slash-alternation shorthands like Dark-SRX-0/1.jpg (upstream 7664cd2).
                val localPath = imageRef.localPath?.trim()?.takeIf { it.isNotEmpty() }
                if (base64 == null && localPath != null && ssh.isConnected) {
                    val candidates = ChatPathResolver.candidatePaths(localPath)
                    val quotedList = candidates.joinToString(" ") { SshSessionManager.shellQuote(it) }
                    val cmd = """
                        FOUND=""
                        for C in $quotedList; do
                          if [ -f "${'$'}C" ]; then FOUND="${'$'}C"; break; fi
                        done
                        [ -n "${'$'}FOUND" ] || exit 1
                        SZ=${'$'}(wc -c < "${'$'}FOUND" | tr -d ' ')
                        [ "${'$'}SZ" -gt 0 ] && [ "${'$'}SZ" -le 12582912 ] || exit 2
                        base64 < "${'$'}FOUND" | tr -d '\n'
                    """.trimIndent()
                    val res = runCatching { ssh.execOneShot(cmd, timeoutMs = 20_000) }.getOrNull()
                    if (res != null && res.exitCode == 0) {
                        base64 = res.stdout.trim().takeIf { it.isNotEmpty() }
                    }
                }

                if (!base64.isNullOrBlank()) {
                    _chatImageBase64.update { it + (key to base64) }
                }
            } finally {
                _loadingChatImages.update { it - key }
            }
        }
    }

    fun openChatRemoteFile(path: String, title: String? = null, highlightLine: Int? = null) {
        val cleanPath = path.trim()
        if (cleanPath.isEmpty()) return
        val displayTitle = title?.trim()?.takeIf { it.isNotEmpty() }
            ?: cleanPath.substringAfterLast('/').ifBlank { cleanPath }
        _chatRemoteFile.value = ChatRemoteFileState(
            path = cleanPath,
            title = displayTitle,
            isLoading = true,
            highlightLine = highlightLine,
        )
        viewModelScope.launch(Dispatchers.IO) {
            if (!ssh.isConnected) {
                _chatRemoteFile.value = ChatRemoteFileState(
                    path = cleanPath,
                    title = displayTitle,
                    isLoading = false,
                    error = "Not connected to Mac host.",
                    highlightLine = highlightLine,
                )
                return@launch
            }
            val candidates = ChatPathResolver.candidatePaths(cleanPath)
            val quotedList = candidates.joinToString(" ") { SshSessionManager.shellQuote(it) }
            val cmd = """
                P=""
                for C in $quotedList; do
                  if [ -f "${'$'}C" ]; then P="${'$'}C"; break; fi
                done
                [ -n "${'$'}P" ] || { printf 'MISSING\n' >&2; exit 1; }
                SZ=${'$'}(wc -c < "${'$'}P" | tr -d ' ')
                [ "${'$'}SZ" -le 524288 ] || { printf 'TOO_LARGE:%s\n' "${'$'}SZ" >&2; exit 2; }
                cat "${'$'}P"
            """.trimIndent()
            val res = runCatching { ssh.execOneShot(cmd, timeoutMs = 10_000) }
            res.onSuccess { exec ->
                if (exec.exitCode == 0) {
                    _chatRemoteFile.value = ChatRemoteFileState(
                        path = cleanPath,
                        title = displayTitle,
                        content = exec.stdout,
                        isLoading = false,
                        highlightLine = highlightLine,
                    )
                } else {
                    val errText = when {
                        exec.stderr.contains("MISSING") -> "File not found on Mac: $cleanPath"
                        exec.stderr.contains("TOO_LARGE") -> "File is larger than 512 KB preview limit."
                        else -> exec.stderr.trim().ifEmpty { "Could not read file (exit ${exec.exitCode})." }
                    }
                    _chatRemoteFile.value = ChatRemoteFileState(
                        path = cleanPath,
                        title = displayTitle,
                        isLoading = false,
                        error = errText,
                        highlightLine = highlightLine,
                    )
                }
            }.onFailure { err ->
                _chatRemoteFile.value = ChatRemoteFileState(
                    path = cleanPath,
                    title = displayTitle,
                    isLoading = false,
                    error = err.message ?: "Failed to read file over SSH.",
                    highlightLine = highlightLine,
                )
            }
        }
    }

    fun closeChatRemoteFile() {
        _chatRemoteFile.value = null
    }

    private suspend fun discoverTranscriptPath(agent: AgentItem?): String? {
        if (agent == null || !ssh.isConnected) return null
        val innerScript = buildDiscoverTranscriptScript(agent)
        val cmd = "/bin/sh -c " + shellSingleQuote(innerScript)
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
                .onFailure {
                    remoteLogger.log(
                        level = KevinRemoteLogger.LEVEL_ERROR,
                        category = "cmux-send",
                        message = "sendTerminalText failed: ${it.message}",
                        fields = mapOf("surfaceId" to surfaceId),
                    )
                    showToast(it.message ?: "Send failed")
                }
        }
    }

    /**
     * Uploads an image picked or pasted in Live Terminal to `/tmp/kevin-uploads/` on the Mac
     * and pastes its remote path directly into the cmux pane (upstream `9eb9bf7`).
     */
    fun uploadAndPasteImageToTerminal(surfaceId: String, fileName: String, bytes: ByteArray) {
        if (bytes.isEmpty()) {
            showToast("Selected image is empty")
            return
        }
        if (bytes.size > 15 * 1024 * 1024) {
            showToast("Image exceeds 15 MB limit")
            return
        }
        if (!ssh.isConnected) {
            showToast("Not connected to Mac host")
            return
        }
        showToast("Uploading $fileName…")
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val remotePath = ssh.uploadFileBytes(fileName, bytes)
                val cClient = cmux ?: error("cmux not connected")
                val grid = runCatching { cClient.readLiveGrid(surfaceId) }.getOrNull()
                val usePaste = grid?.hasBracketedPaste() == true
                cClient.sendInput(surfaceId, "$remotePath ", paste = usePaste)
                remotePath
            }.onSuccess { remotePath ->
                remoteLogger.log(
                    level = KevinRemoteLogger.LEVEL_INFO,
                    category = "terminal-paste",
                    message = "Uploaded and pasted image to terminal",
                    fields = mapOf("surfaceId" to surfaceId, "bytes" to bytes.size.toString()),
                )
                showToast("Pasted $remotePath")
            }.onFailure { err ->
                remoteLogger.log(
                    level = KevinRemoteLogger.LEVEL_ERROR,
                    category = "terminal-paste",
                    message = "Terminal image paste failed: ${err.message}",
                    fields = mapOf("surfaceId" to surfaceId),
                )
                showToast(err.message ?: "Failed to paste image into terminal")
            }
        }
    }

    fun sendTerminalKey(surfaceId: String, key: String) {
        val agent = agents.value.firstOrNull { it.surfaceId == surfaceId }
        val shouldFlushQueued = (key == "escape" || key == "ctrl-c") &&
            agent?.status == AgentStatus.WORKING &&
            pendingEchoesFor(surfaceId).isNotEmpty()
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { cmux?.sendKey(surfaceId, key) }
                .onSuccess {
                    if (shouldFlushQueued) {
                        scheduleFlushQueuedEchoesAfterStop(surfaceId, agent?.displayName ?: "agent")
                    }
                }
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
        if (lines == 0) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { cmux?.scroll(surfaceId, lines) }
        }
    }

    fun scrollCmuxPane(surfaceId: String, lines: Int) {
        scrollTerminal(surfaceId, lines)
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
                runCatching { connectSshWithTofu(host) }.onFailure { err ->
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

    // --- V4: Batch Git Diffstats & Saved Prompt Snippets ---

    fun refreshDiffstats() {
        if (!ssh.isConnected || isRefreshingDiffstats) return
        val now = System.currentTimeMillis()
        if (now - lastDiffstatRefreshMs < DIFFSTAT_THROTTLE_MS) return
        val cwds = agents.value.mapNotNull { it.cwd.takeIf { c -> c.isNotBlank() } }
        if (cwds.isEmpty()) return

        isRefreshingDiffstats = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val stats = GitDiffClient.loadBatchDiffstats(ssh, cwds)
                _diffstatsByCwd.value = stats
                lastDiffstatRefreshMs = System.currentTimeMillis()
            } finally {
                isRefreshingDiffstats = false
            }
        }
    }

    fun saveSnippet(id: String?, title: String, body: String, category: String) {
        val cleanTitle = title.trim()
        val cleanBody = body.trim()
        val cleanCategory = category.trim().ifBlank { "General" }
        if (cleanTitle.isEmpty() || cleanBody.isEmpty()) return
        val snippet = PromptSnippet(
            id = id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
            title = cleanTitle,
            body = cleanBody,
            category = cleanCategory,
        )
        _snippets.value = hostStore.upsertSnippet(snippet)
    }

    fun deleteSnippet(id: String) {
        _snippets.value = hostStore.deleteSnippet(id)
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
        _swarmSendError.value = null
        _selectedSwarmBrain.value = brainDir
        refreshSelectedSwarm(brainDir)
        startSwarmWatchIfCli(brainDir)
    }

    private fun startSwarmWatchIfCli(brainDir: String) {
        runCatching { swarmWatchStream?.stop() }
        swarmWatchStream = null
        val room = _swarms.value.firstOrNull { it.brain == brainDir } ?: return
        if (room.source != SwarmSource.SWARM_CLI || !ssh.isConnected) return
        val roomId = room.roomId?.takeIf { it.isNotBlank() } ?: room.brain.removePrefix("cli:")
        if (roomId.isBlank()) return
        val watcher = SwarmWatchStream(ssh = ssh, scope = viewModelScope)
        swarmWatchStream = watcher
        watcher.startWatching(
            cliPath = "",
            roomId = roomId,
            onMessage = { msg ->
                if (_selectedSwarmBrain.value != brainDir) return@startWatching
                _swarms.update { list ->
                    list.map { cur ->
                        if (cur.brain != brainDir) return@map cur
                        val nextSeq = (cur.posts.maxOfOrNull { it.seq } ?: 0) + 1
                        val post = msg.toSwarmBoardPost(seqFallback = nextSeq)
                        val alreadyExists = cur.posts.any { existing ->
                            (post.streamId.isNotBlank() && existing.streamId == post.streamId) ||
                                (post.seq > 0 && existing.seq == post.seq && existing.displayBody == post.displayBody)
                        }
                        if (alreadyExists) cur else cur.copy(posts = (cur.posts + post).takeLast(120))
                    }
                }
            },
            onDisconnected = { err ->
                if (err != null) {
                    remoteLogger.log("WARN", "swarm", "swarm watch disconnected", mapOf("room" to roomId, "err" to (err.message ?: "eof")))
                }
            },
        )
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
        runCatching { swarmWatchStream?.stop() }
        swarmWatchStream = null
        _swarmSendError.value = null
        _selectedSwarmBrain.value = null
    }

    fun setRemoteLogsEnabled(enabled: Boolean) {
        hostStore.setRemoteLogsEnabled(enabled)
        _remoteLogsEnabled.value = enabled
        remoteLogger.setEnabled(enabled)
        if (enabled) {
            remoteLogger.log("INFO", "app", "Remote diagnostic log streaming enabled")
            flushRemoteLogsNow(silent = true)
            showToast("Streaming logs to ~/.kevin/logs on Mac")
        } else {
            showToast("Remote log streaming off")
        }
    }

    fun flushRemoteLogsNow(silent: Boolean = false) {
        if (!ssh.isConnected) {
            if (!silent) showToast("Connect to a Mac host first")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val flushed = runCatching { remoteLogger.flushToHost(ssh) }.getOrDefault(0)
            if (!silent) {
                showToast(if (flushed > 0) "Flushed $flushed log events to Mac" else "No pending logs to flush")
            }
        }
    }

    fun activeSwarmForAgent(agent: AgentItem?): SwarmRoomSnapshot? {
        if (agent == null) return null
        val list = _swarms.value
        if (list.isEmpty()) return null
        val tPath = agent.transcriptPath?.trim().orEmpty()
        val sid = agent.sessionId?.trim().orEmpty()
        val cwd = agent.cwd.trim()

        val matches = list.filter { room ->
            (tPath.isNotEmpty() && room.brain.isNotBlank() && tPath.startsWith(room.brain)) ||
                (sid.isNotEmpty() && room.brain.contains(sid, ignoreCase = true)) ||
                (cwd.isNotEmpty() && (room.brain == cwd || room.swarmDir == cwd))
        }
        return matches.firstOrNull { it.workingCount > 0 || it.stuckOrErrorCount > 0 }
            ?: matches.firstOrNull()
    }

    fun sendSwarmMessage(room: SwarmRoomSnapshot, text: String, targetAgent: String?) {
        if (_isSendingSwarmMessage.value) return
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            _isSendingSwarmMessage.value = true
            _swarmSendError.value = null
            val res = SwarmCliClient.sendMessage(
                ssh = ssh,
                room = room,
                message = trimmed,
                targetAgent = targetAgent,
            )
            res.onSuccess {
                _isSendingSwarmMessage.value = false
                runCatching { SwarmCliClient.loadRoomDetail(ssh, room) }
                    .onSuccess { loaded -> upsertSwarmSnapshot(loaded, replaceCliDetail = true) }
            }.onFailure { err ->
                _isSendingSwarmMessage.value = false
                _swarmSendError.value = err.message ?: "Failed to send swarm message"
            }
        }
    }

    fun swarmWorkerLogKey(room: SwarmRoomSnapshot, agentName: String): String =
        "${room.brain}|$agentName"

    fun loadSwarmWorkerLogs(room: SwarmRoomSnapshot, agentName: String) {
        if (!room.isCliRoom) return
        val key = swarmWorkerLogKey(room, agentName)
        if (_loadingWorkerLogsKey.value == key) return
        viewModelScope.launch(Dispatchers.IO) {
            _loadingWorkerLogsKey.value = key
            try {
                val logs = SwarmCliClient.fetchWorkerLogs(ssh, room, agentName)
                _workerLogsByKey.update { it + (key to logs) }
            } finally {
                if (_loadingWorkerLogsKey.value == key) {
                    _loadingWorkerLogsKey.value = null
                }
            }
        }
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
            KevinMonitorService.startOrUpdate(ctx, hostName, actionQueue.value.size)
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
        KevinMonitorService.startOrUpdate(ctx, hostName, actionQueue.value.size)

        val dismissed = _dismissedBlocked.value
        val prompts = _promptsBySurface.value
        for (agent in list) {
            val prev = lastAlertedStatus[agent.surfaceId]
            lastAlertedStatus[agent.surfaceId] = agent.status
            if (prev == null) continue // don't spam on initial connect
            if (agent.status == AgentStatus.BLOCKED &&
                ActionQueueEngine.isBlockedDismissed(
                    surfaceId = agent.surfaceId,
                    status = agent.status,
                    prompt = prompts[agent.surfaceId],
                    dismissedBlocked = dismissed,
                )
            ) {
                continue
            }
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
        kevTurnJob?.cancel()
        disconnectInternal()
    }

    // --- V6: Kev Voice & Chat Coordinator ---

    val kevWorldSnapshot: StateFlow<KevWorldSnapshot> = combine(
        combine(agents, _promptsBySurface, _swarms) { agentList, prompts, swarmList ->
            Triple(agentList, prompts, swarmList)
        },
        combine(_activeHost, _connectionState, _usingFastEdge) { host, conn, fastEdge ->
            Triple(host, conn, fastEdge)
        },
    ) { (agentList, prompts, swarmList), (host, conn, fastEdge) ->
        KevCoordinatorEngine.buildWorldSnapshot(
            hostName = host?.name?.ifBlank { host.host },
            connected = conn is ConnectionState.Connected,
            usingFastEdge = fastEdge,
            agents = agentList,
            promptsBySurface = prompts,
            swarms = swarmList,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = KevWorldSnapshot(
            hostName = null,
            connected = false,
            usingFastEdge = false,
        ),
    )

    fun saveKevConfig(config: KevEndpointConfig) {
        val cleaned = config.copy(
            baseUrl = config.baseUrl.trim(),
            model = config.model.trim(),
            apiKey = config.apiKey.trim(),
        )
        hostStore.saveKevConfig(cleaned)
        _kevConfig.value = cleaned
        showToast(
            if (cleaned.isConfigured) {
                "Saved Kev (${cleaned.model})"
            } else {
                "Kev set to offline fleet mode"
            },
        )
    }

    fun setKevDriveMode(enabled: Boolean) {
        _kevUiState.update { it.copy(isDriveMode = enabled) }
    }

    fun openKevScopedToAgent(surfaceId: String, driveMode: Boolean = false) {
        val agent = agents.value.firstOrNull { it.surfaceId == surfaceId }
        _kevUiState.update {
            it.copy(
                isDriveMode = driveMode,
                scopedSurfaceId = surfaceId,
                scopedAgentName = agent?.displayName ?: surfaceId,
            )
        }
    }

    fun clearKevAgentScope() {
        _kevUiState.update { it.copy(scopedSurfaceId = null, scopedAgentName = null) }
    }

    fun clearKevChat() {
        kevTurnJob?.cancel()
        watchedKevTargets.clear()
        _kevUiState.update {
            it.copy(
                messages = emptyList(),
                stagedAction = null,
                isThinking = false,
                statusBanner = null,
            )
        }
    }

    fun sendKevMessage(text: String, driveMode: Boolean = _kevUiState.value.isDriveMode) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return

        // Voice / hands-free confirmation gate ("confirm", "confirm OK", "cancel", etc., upstream ae206ec).
        if (_kevUiState.value.stagedAction != null) {
            when (KevCoordinatorEngine.classifySpokenGateCommand(cleaned)) {
                KevSpokenGateIntent.CONFIRM -> {
                    confirmStagedKevAction()
                    return
                }
                KevSpokenGateIntent.CANCEL -> {
                    cancelStagedKevAction()
                    return
                }
                KevSpokenGateIntent.NONE -> Unit
            }
        }

        val stateBefore = _kevUiState.value
        val historyBefore = stateBefore.messages
        val scopedId = stateBefore.scopedSurfaceId
        val scopedName = stateBefore.scopedAgentName
        val userMsg = KevChatMessage(
            id = "kev-u-${UUID.randomUUID().toString().take(8)}",
            role = KevRole.USER,
            text = cleaned,
        )
        _kevUiState.update {
            it.copy(
                messages = (it.messages + userMsg).takeLast(60),
                isThinking = true,
                statusBanner = null,
            )
        }

        kevTurnJob?.cancel()
        kevTurnJob = viewModelScope.launch {
            val snapshot = kevWorldSnapshot.value
            val config = _kevConfig.value
            remoteLogger.log(
                level = KevinRemoteLogger.LEVEL_INFO,
                category = "kev",
                message = "Kev turn started",
                fields = mapOf(
                    "configured" to config.isConfigured.toString(),
                    "provider" to config.provider.name,
                    "driveMode" to driveMode.toString(),
                    "scoped" to (!scopedId.isNullOrBlank()).toString(),
                    "agentCount" to snapshot.agents.size.toString(),
                ),
            )
            val result = runCatching {
                KevCoordinatorEngine.completeTurn(
                    config = config,
                    snapshot = snapshot,
                    history = historyBefore,
                    userText = cleaned,
                    driveMode = driveMode,
                    scopedSurfaceId = scopedId,
                    scopedAgentName = scopedName,
                )
            }
            result.onSuccess { parsed ->
                val replyMsg = KevChatMessage(
                    id = "kev-a-${UUID.randomUUID().toString().take(8)}",
                    role = KevRole.KEV,
                    text = parsed.replyText,
                    stagedAction = parsed.stagedAction,
                )
                _kevUiState.update { cur ->
                    val nextStaged = when {
                        parsed.stagedAction != null -> parsed.stagedAction
                        parsed.clearStaged -> null
                        else -> cur.stagedAction
                    }
                    cur.copy(
                        messages = (cur.messages + replyMsg).takeLast(60),
                        stagedAction = nextStaged,
                        isThinking = false,
                    )
                }
            }.onFailure { err ->
                remoteLogger.log(
                    level = KevinRemoteLogger.LEVEL_ERROR,
                    category = "kev",
                    message = "Kev turn failed: ${err.message}",
                )
                val errMsg = KevChatMessage(
                    id = "kev-e-${UUID.randomUUID().toString().take(8)}",
                    role = KevRole.KEV,
                    text = err.message?.take(240) ?: "Kev request failed.",
                    isError = true,
                )
                _kevUiState.update { cur ->
                    cur.copy(
                        messages = (cur.messages + errMsg).takeLast(60),
                        isThinking = false,
                    )
                }
            }
        }
    }

    fun confirmStagedKevAction() {
        val action = _kevUiState.value.stagedAction ?: return
        _kevUiState.update { it.copy(stagedAction = null) }

        val confirmationNote = when (action.kind) {
            KevStagedActionKind.SEND_MESSAGE -> {
                registerWatchedKevTarget(action.surfaceId, action.targetAgentName)
                sendChatMessage(action.surfaceId, action.payload)
                "On it — sent message to ${action.targetAgentName}."
            }

            KevStagedActionKind.STOP_AGENT -> {
                watchedKevTargets.remove(action.surfaceId)
                stopAgent(action.surfaceId)
                "Sent stop signal to ${action.targetAgentName}."
            }

            KevStagedActionKind.SUBMIT_PROMPT_CHOICE -> {
                val snapshot = _promptsBySurface.value[action.surfaceId]
                val wantedKey = action.choiceKey?.trim().orEmpty()
                val wantedLabel = action.payload.trim()
                val matchedChoice = snapshot?.choices?.firstOrNull { choice ->
                    (wantedKey.isNotEmpty() && choice.key.equals(wantedKey, ignoreCase = true)) ||
                        (wantedLabel.isNotEmpty() && choice.label.equals(wantedLabel, ignoreCase = true))
                } ?: wantedKey.takeIf { it.isNotEmpty() }?.let { key ->
                    PromptChoice(
                        id = "kev-$key",
                        label = wantedLabel.ifBlank { key },
                        key = key,
                        style = ChoiceStyle.OPTION,
                    )
                }
                if (snapshot == null || matchedChoice == null) {
                    enrichPrompt(action.surfaceId)
                    "Prompt on ${action.targetAgentName} is no longer active — refreshed."
                } else {
                    registerWatchedKevTarget(action.surfaceId, action.targetAgentName)
                    submitPromptChoice(action.surfaceId, matchedChoice)
                    "On it — submitted \"${matchedChoice.label}\" to ${action.targetAgentName}."
                }
            }
        }

        val ackRole = if (_kevUiState.value.isDriveMode || _kevConfig.value.speakRepliesInChat) {
            KevRole.KEV
        } else {
            KevRole.SYSTEM
        }
        val sysMsg = KevChatMessage(
            id = "kev-s-${UUID.randomUUID().toString().take(8)}",
            role = ackRole,
            text = confirmationNote,
        )
        _kevUiState.update { cur ->
            cur.copy(
                messages = (cur.messages + sysMsg).takeLast(60),
                statusBanner = confirmationNote,
            )
        }
    }

    private fun registerWatchedKevTarget(surfaceId: String, displayName: String) {
        val current = agents.value.firstOrNull { it.surfaceId == surfaceId }
        watchedKevTargets[surfaceId] = WatchedKevTarget(
            surfaceId = surfaceId,
            displayName = displayName,
            registeredAtMs = System.currentTimeMillis(),
            initialStatus = current?.status ?: AgentStatus.IDLE,
            initialSummary = current?.summary?.text?.trim(),
            sawWorking = current?.status == AgentStatus.WORKING,
        )
    }

    /**
     * Proactive report-back watcher (ported from upstream `STRML/kevin` commit `939eb25`):
     * when an agent prompted via Kev finishes, blocks, or errors within 30 minutes,
     * posts a terse Kev update so hands-free TTS announces the result automatically.
     */
    private fun checkWatchedKevTargetsForReportBack(agentList: List<AgentItem>) {
        if (watchedKevTargets.isEmpty()) return
        val nowMs = System.currentTimeMillis()
        val ttlMs = 30 * 60_000L
        val byId = agentList.associateBy { it.surfaceId }

        for ((sid, watched) in watchedKevTargets.entries.toList()) {
            if (nowMs - watched.registeredAtMs > ttlMs) {
                watchedKevTargets.remove(sid)
                continue
            }
            val agent = byId[sid] ?: continue
            if (agent.status == AgentStatus.WORKING) {
                if (!watched.sawWorking) {
                    watchedKevTargets[sid] = watched.copy(sawWorking = true)
                }
                continue
            }
            // Proactive idle guard (upstream dca5208): never report a Claude agent as "needs your input"
            // if the live screen parser already confirmed the idle composer is open.
            if (agent.status == AgentStatus.BLOCKED &&
                agent.agentSource?.lowercase()?.contains("claude") == true &&
                _promptsBySurface.value[sid]?.isIdleTerminal == true
            ) {
                continue
            }

            val isTerminalStatus = agent.status == AgentStatus.DONE ||
                agent.status == AgentStatus.BLOCKED ||
                agent.status == AgentStatus.ERROR ||
                (watched.sawWorking && agent.status == AgentStatus.IDLE)
            val newSummary = agent.summary?.text?.trim()?.takeIf { it.isNotEmpty() }
            val changedAfterSend = watched.sawWorking ||
                (nowMs - watched.registeredAtMs >= 1_500L &&
                    (agent.status != watched.initialStatus || (newSummary != null && newSummary != watched.initialSummary)))

            if (isTerminalStatus && changedAfterSend) {
                watchedKevTargets.remove(sid)
                val statusPhrase = when (agent.status) {
                    AgentStatus.BLOCKED -> "needs your input"
                    AgentStatus.ERROR -> "hit an error"
                    else -> "finished"
                }
                val preview = newSummary?.take(140)?.let { ": $it" }.orEmpty()
                val reportText = "${watched.displayName} $statusPhrase$preview."
                val msg = KevChatMessage(
                    id = "kev-rb-${UUID.randomUUID().toString().take(8)}",
                    role = KevRole.KEV,
                    text = reportText,
                )
                _kevUiState.update { cur ->
                    cur.copy(
                        messages = (cur.messages + msg).takeLast(60),
                        statusBanner = reportText,
                    )
                }
            }
        }
    }

    fun cancelStagedKevAction() {
        val action = _kevUiState.value.stagedAction ?: return
        val sysMsg = KevChatMessage(
            id = "kev-s-${UUID.randomUUID().toString().take(8)}",
            role = KevRole.SYSTEM,
            text = "Cancelled staged action for ${action.targetAgentName}.",
        )
        _kevUiState.update { cur ->
            cur.copy(
                stagedAction = null,
                messages = (cur.messages + sysMsg).takeLast(60),
            )
        }
    }

    // --- V6: In-App Bug Report Bundle to Mac ---

    fun recentLogCount(): Int = remoteLogger.bufferedCount()

    fun resetBugReportState() {
        _lastBugReportPath.value = null
        _bugReportError.value = null
    }

    fun submitBugReport(
        userNote: String,
        screenshotPng: ByteArray?,
        extraPhotos: List<Pair<String, ByteArray>> = emptyList(),
    ) {
        if (_isSubmittingBugReport.value) return
        if (!ssh.isConnected) {
            _bugReportError.value = "Connect to your Mac over SSH first to upload a bug report."
            return
        }
        _isSubmittingBugReport.value = true
        _bugReportError.value = null
        _lastBugReportPath.value = null

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val reportId = BugReportBundler.generateReportId()
                val host = _activeHost.value
                val connSummary = when (val c = _connectionState.value) {
                    is ConnectionState.Connected -> "Connected (${if (c.cmuxConnected) "cmux ok" else "cmux offline"})"
                    is ConnectionState.Connecting -> "Connecting (${c.stage})"
                    is ConnectionState.Error -> "Error (${c.message})"
                    ConnectionState.Disconnected -> "Disconnected"
                }
                val activeSid = _selectedSurfaceId.value
                val activeAgent = activeSid?.let { sid -> agents.value.firstOrNull { it.surfaceId == sid } }
                val activeSummary = activeAgent?.let {
                    "${it.displayName} [${it.status.name}] (${it.agentSource ?: "shell"})"
                }
                val ctx = BugReportContext(
                    appVersion = BuildConfig.VERSION_NAME,
                    androidSdk = Build.VERSION.SDK_INT,
                    deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
                    hostName = host?.name?.ifBlank { host.host },
                    connectionSummary = connSummary,
                    usingFastEdge = _usingFastEdge.value,
                    agentCount = agents.value.size,
                    activeSurfaceSummary = activeSummary,
                    userNote = userNote.trim(),
                    recentLogs = remoteLogger.recentLines(150),
                )
                val reportJson = BugReportBundler.buildSanitizedReportJson(reportId, ctx)
                val savedPath = BugReportBundler.uploadToHost(
                    ssh = ssh,
                    reportId = reportId,
                    reportJson = reportJson,
                    screenshotPng = screenshotPng,
                    extraPhotos = extraPhotos,
                )
                remoteLogger.log(
                    level = KevinRemoteLogger.LEVEL_INFO,
                    category = "bug-report",
                    message = "Uploaded diagnostic bug report",
                    fields = mapOf(
                        "reportId" to reportId,
                        "hasScreenshot" to (screenshotPng != null && screenshotPng.isNotEmpty()).toString(),
                        "extraPhotoCount" to extraPhotos.size.toString(),
                    ),
                )
                _lastBugReportPath.value = savedPath
                showToast("Bug report saved to $savedPath")
            } catch (err: Throwable) {
                _bugReportError.value = err.message ?: "Failed to upload bug report"
            } finally {
                _isSubmittingBugReport.value = false
            }
        }
    }

    companion object {
        private const val DIFFSTAT_THROTTLE_MS = 20_000L

        /**
         * Merges incoming `kevind` chat delta rows into the current transcript list by upserting
         * rows with matching `seq` (so in-place updates to the latest turn are never dropped)
         * and keeping rows ordered by `seq`.
         */
        internal fun mergeChatTranscriptRows(
            existing: List<ProjectedTranscriptRow>,
            incoming: List<ProjectedTranscriptRow>,
            reset: Boolean,
        ): List<ProjectedTranscriptRow> {
            if (reset) return incoming
            if (incoming.isEmpty()) return existing
            if (existing.isEmpty()) return incoming
            val bySeq = LinkedHashMap<Int, ProjectedTranscriptRow>(existing.size + incoming.size)
            for (row in existing) {
                bySeq[row.seq] = row
            }
            for (row in incoming) {
                bySeq[row.seq] = row
            }
            return bySeq.values.sortedBy { it.seq }
        }
        private const val DIFFSTAT_WARM_INTERVAL_MS = 25_000L
        private const val MAX_CONCURRENT_ENRICHMENTS = 6

        fun transcriptCacheKey(agent: AgentItem): Triple<String, Int?, String?> =
            Triple(agent.surfaceId, agent.foregroundPid, agent.foregroundStart)

        fun resolveCachedTranscriptPath(
            cache: Map<String, CachedTranscriptPath>,
            agent: AgentItem,
        ): String? {
            val entry = cache[agent.surfaceId] ?: return null
            return if (entry.key == transcriptCacheKey(agent)) entry.path else null
        }

        private const val PENDING_ECHO_TTL_MS = 15 * 60_000L

        fun prunePendingEchoesBySurface(
            current: Map<String, List<PendingChatEcho>>,
            activeSurfaceIds: Set<String>,
            nowMs: Long = System.currentTimeMillis(),
        ): Map<String, List<PendingChatEcho>> {
            if (current.isEmpty() || activeSurfaceIds.isEmpty()) return current
            return current.mapNotNull { (surfaceId, echoes) ->
                if (surfaceId !in activeSurfaceIds) return@mapNotNull null
                val fresh = echoes.filterNot { nowMs - it.sentAtMs > PENDING_ECHO_TTL_MS }
                if (fresh.isEmpty()) null else surfaceId to fresh
            }.toMap()
        }

        private fun normalizeEchoText(text: String): String =
            dev.kevin.android.model.ChatRowFilter.stripInternalScaffolding(text)
                .replace(Regex("\\s+"), " ")
                .trim()

        private val PROMPT_LINE_REGEX = Regex("^\\s*(?:[│┃|]\\s*)?[❯›>]\\s*(.*)$")
        private val HORIZONTAL_RULE_REGEX = Regex("^\\s*[╭╮╰╯├┤┌┐└┘─━═\\-_]{6,}\\s*$")
        private val EMBEDDED_RULE_LABEL_REGEX = Regex("^\\s*[╭╰├┌└]?[─━═]{4,}\\s+[^─━═]+\\s+[─━═]{1,}[╮╯┤┐┘]?\\s*$")
        private val STATUS_FOOTER_REGEX = Regex(
            "(shift\\+tab|ctrl\\+[a-z]|alt\\+[a-z]|esc to interrupt|\\? for shortcuts|\\bctx\\b)",
            RegexOption.IGNORE_CASE,
        )

        /**
         * Matches plain composer rules (`────…`) and Antigravity CLI 1.6.0+ bottom rules with an
         * embedded right-aligned indicator such as `────…──── ctx 87% ──` (upstream PR #2 / `7e435b2`).
         * Rejects centered dividers like `── Conversation compacted ──`.
         */
        fun isComposerBottomRule(line: String): Boolean {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return false
            if (HORIZONTAL_RULE_REGEX.matches(trimmed)) return true
            if (!EMBEDDED_RULE_LABEL_REGEX.matches(trimmed)) return false
            val stripped = trimmed.trimStart('╭', '╰', '├', '┌', '└').trimEnd('╮', '╯', '┤', '┐', '┘')
            val leading = stripped.takeWhile { it == '─' || it == '━' || it == '═' }.length
            val trailing = stripped.takeLastWhile { it == '─' || it == '━' || it == '═' }.length
            return leading >= 4 && trailing >= 1 && leading > trailing
        }

        private val AGY_BRAIN_UUID_REGEX = Regex(
            "/brain/([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})/",
        )

        fun isAgyAgent(agent: AgentItem?): Boolean {
            if (agent == null) return false
            val src = agent.agentSource?.lowercase().orEmpty()
            val title = agent.title.lowercase()
            return src.contains("antigravity") || src.contains("agy") || title.contains("agy")
        }

        fun extractAgySessionIdFromPath(path: String?): String? {
            if (path.isNullOrBlank()) return null
            return AGY_BRAIN_UUID_REGEX.find(path)?.groupValues?.getOrNull(1)
        }

        private fun shellSingleQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

        /**
         * Builds the POSIX `/bin/sh` script that resolves an agent pane's structured transcript file.
         * For Antigravity (`agy`), every candidate UUID is unwrapped through
         * `<root>/brain/<parent>/.system_generated/subagents/<sid>.json` so a subagent's `SessionStart`
         * hook can never hijack the parent conversation's Chat view.
         */
        fun buildDiscoverTranscriptScript(agent: AgentItem): String {
            val sid = agent.sessionId?.trim().orEmpty()
                .ifEmpty { extractAgySessionIdFromPath(agent.transcriptPath).orEmpty() }
            val cwd = agent.cwd.trim()
            val src = agent.agentSource?.lowercase().orEmpty()
            val titleLower = agent.title.lowercase()
            val isAgy = isAgyAgent(agent)
            val isClaude = src.contains("claude") || titleLower.contains("claude")
            val isCodex = src.contains("codex") || titleLower.contains("codex")
            val pid = agent.foregroundPid ?: 0
            val sanitizedCwd = if (cwd.isNotEmpty()) cwd.replace(Regex("[^A-Za-z0-9]"), "-") else ""

            return buildString {
                // Walk up parent pointers if `sid` is a subagent registered in a parent brain's
                // `.system_generated/subagents/<sid>.json` directory (handles nested subagents up to 4 levels).
                appendLine("unwrap_agy_subagent() {")
                appendLine("  cur=\"\$1\"")
                appendLine("  root=\"\$2\"")
                appendLine("  [ -z \"\$cur\" ] || [ -z \"\$root\" ] && { printf '%s\\n' \"\$cur\"; return 0; }")
                appendLine("  depth=0")
                appendLine("  while [ \"\$depth\" -lt 4 ]; do")
                appendLine("    parent=\"\"")
                appendLine("    for subfile in \"\$root/brain\"/*/.system_generated/subagents/\"\$cur\".json; do")
                appendLine("      if [ -f \"\$subfile\" ]; then")
                appendLine("        parent=\$(basename \"\$(dirname \"\$(dirname \"\$(dirname \"\$subfile\")\")\")\")")
                appendLine("        break")
                appendLine("      fi")
                appendLine("    done")
                appendLine("    if [ -z \"\$parent\" ] || [ \"\$parent\" = \"\$cur\" ]; then break; fi")
                appendLine("    cur=\"\$parent\"")
                appendLine("    depth=\$((depth + 1))")
                appendLine("  done")
                appendLine("  printf '%s\\n' \"\$cur\"")
                appendLine("}")

                appendLine("check_agy_sid() {")
                appendLine("  raw_sid=\"\$1\"")
                appendLine("  base=\"\$2\"")
                appendLine("  [ -z \"\$raw_sid\" ] && return 1")
                appendLine("  for root in \"\$base\" \"\$HOME/.gemini/antigravity-cli\" \"\$HOME/.gemini/antigravity\" \"\$HOME\"/.agy*; do")
                appendLine("    [ -d \"\$root/brain\" ] || continue")
                appendLine("    resolved_sid=\$(unwrap_agy_subagent \"\$raw_sid\" \"\$root\")")
                appendLine("    [ -d \"\$root/brain/\$resolved_sid\" ] || continue")
                appendLine("    for f in transcript_full.jsonl transcript.jsonl; do")
                appendLine("      p=\"\$root/brain/\$resolved_sid/.system_generated/logs/\$f\"")
                appendLine("      if [ -f \"\$p\" ]; then printf '%s\\n' \"\$p\"; return 0; fi")
                appendLine("    done")
                appendLine("  done")
                appendLine("  return 1")
                appendLine("}")

                appendLine("resolve_agy_pid() {")
                appendLine("  target_pid=\"\$1\"")
                appendLine("  [ -z \"\$target_pid\" ] || [ \"\$target_pid\" -le 0 ] 2>/dev/null && return 1")
                appendLine("  # Host-side filtered lsof (-nP -Fn) with bounded /brain/ sampling so >1,024 open FDs")
                appendLine("  # never drop presence locks or conversations db (upstream 19d60cc).")
                appendLine("  lsof_filtered=\$(lsof -nP -Fn -p \"\$target_pid\" 2>/dev/null | awk '")
                appendLine("    /^n\\// {")
                appendLine("      p = substr(\$0, 2)")
                appendLine("      if (p ~ /\\/(presence|conversations)\\/[0-9a-fA-F-]{36}/) {")
                appendLine("        if (!seen[p]++) print p")
                appendLine("      } else if (p ~ /\\/brain\\/[0-9a-fA-F-]{36}/ && brains < 16) {")
                appendLine("        if (!seen[p]++) { brains++; print p }")
                appendLine("      }")
                appendLine("    }")
                appendLine("  ')")
                appendLine("  # Prefer active presence lock, then conversations db, then brain dir (and unwrap any subagent)")
                appendLine("  for kind in presence conversations brain; do")
                appendLine("    pairs=\$(printf '%s\\n' \"\$lsof_filtered\" | sed -nE \"s|^(/[^|]+)/\${kind}/([0-9a-fA-F-]{36}).*|\\1|\\2|p\")")
                appendLine("    old_ifs=\"\$IFS\"; IFS='\n'")
                appendLine("    for pair in \$pairs; do")
                appendLine("      IFS=\"\$old_ifs\"")
                appendLine("      [ -n \"\$pair\" ] || continue")
                appendLine("      base=\${pair%%|*}")
                appendLine("      cand_sid=\${pair#*|}")
                appendLine("      check_agy_sid \"\$cand_sid\" \"\$base\" && return 0")
                appendLine("    done")
                appendLine("    IFS=\"\$old_ifs\"")
                appendLine("  done")
                appendLine("  return 1")
                appendLine("}")

                // 1. Direct sessionId lookup (unwraps agy subagents to their root parent conversation)
                if (sid.isNotEmpty()) {
                    val qSid = shellSingleQuote(sid)
                    appendLine("check_agy_sid $qSid '' && exit 0")
                    if (sanitizedCwd.isNotEmpty()) {
                        appendLine("p=\"\$HOME/.claude/projects/${sanitizedCwd}/${sid.replace("'", "")}.jsonl\"; [ -f \"\$p\" ] && printf '%s\\n' \"\$p\" && exit 0")
                    }
                    appendLine("for p in \"\$HOME/.claude/projects\"/*/${sid.replace("'", "")}.jsonl; do [ -f \"\$p\" ] && printf '%s\\n' \"\$p\" && exit 0; done")
                    appendLine("c=\$(find \"\$HOME/.codex/sessions\" -maxdepth 4 -name \"*${sid.replace("'", "")}*.jsonl\" 2>/dev/null | head -n 1); [ -n \"\$c\" ] && printf '%s\\n' \"\$c\" && exit 0")
                }

                // 2. Direct PID inspection walking up parent PIDs (up to 6 hops) so MCP/tool child
                // processes still resolve to their parent agy or claude session (upstream 3f9eb72).
                if (pid > 0) {
                    appendLine("cur_pid=$pid")
                    appendLine("hop=0")
                    appendLine("while [ \"\$hop\" -lt 6 ] && [ -n \"\$cur_pid\" ] && [ \"\$cur_pid\" -gt 1 ] 2>/dev/null; do")
                    appendLine("  resolve_agy_pid \"\$cur_pid\" && exit 0")
                    appendLine("  csid=\$(ps -p \"\$cur_pid\" -o args= 2>/dev/null | sed -nE 's/.*--session-id[= ]+([0-9a-fA-F-]{36}).*/\\1/p' | head -n 1)")
                    appendLine("  if [ -n \"\$csid\" ]; then for p in \"\$HOME/.claude/projects\"/*/\"\$csid\".jsonl; do [ -f \"\$p\" ] && printf '%s\\n' \"\$p\" && exit 0; done; fi")
                    appendLine("  next_pid=\$(ps -p \"\$cur_pid\" -o ppid= 2>/dev/null | tr -d ' ')")
                    appendLine("  if [ -z \"\$next_pid\" ] || [ \"\$next_pid\" = \"\$cur_pid\" ] || [ \"\$next_pid\" -le 1 ] 2>/dev/null; then break; fi")
                    appendLine("  cur_pid=\"\$next_pid\"")
                    appendLine("  hop=\$((hop + 1))")
                    appendLine("done")
                }

                // 3. Match running agy process by working directory -> exact conversation UUID
                if ((isAgy || (!isClaude && !isCodex)) && cwd.isNotEmpty()) {
                    val qCwd = shellSingleQuote(cwd)
                    appendLine("TARGET_CWD=$qCwd")
                    appendLine("for p in \$(ps -eo pid=,comm= 2>/dev/null | awk '\$2 ~ /(^|\\/)agy\$/ {print \$1}'); do")
                    appendLine("  pcwd=\$(lsof -a -p \"\$p\" -d cwd -Fn 2>/dev/null | sed -n 's/^n//p' | head -n 1)")
                    appendLine("  if [ \"\$pcwd\" = \"\$TARGET_CWD\" ]; then")
                    appendLine("    resolve_agy_pid \"\$p\" && exit 0")
                    appendLine("  fi")
                    appendLine("done")
                }

                // 4. Fallback: newest top-level transcript for the known harness (unwrapping subagents)
                if (isAgy) {
                    appendLine("for cand in \$(ls -t \"\$HOME/.gemini/antigravity-cli/brain\"/*/.system_generated/logs/transcript_full.jsonl \"\$HOME/.gemini/antigravity-cli/brain\"/*/.system_generated/logs/transcript.jsonl 2>/dev/null | head -n 8); do")
                    appendLine("  cand_sid=\$(basename \"\$(dirname \"\$(dirname \"\$(dirname \"\$cand\")\")\")\")")
                    appendLine("  check_agy_sid \"\$cand_sid\" \"\$HOME/.gemini/antigravity-cli\" && exit 0")
                    appendLine("done")
                }
                if (sanitizedCwd.isNotEmpty() && (isClaude || (!isAgy && !isCodex))) {
                    appendLine("ls -t \"\$HOME/.claude/projects/${sanitizedCwd}\"/*.jsonl 2>/dev/null | head -n 1")
                }
                if (isCodex) {
                    appendLine("find \"\$HOME/.codex/sessions\" -maxdepth 4 -name \"rollout-*.jsonl\" -print0 2>/dev/null | xargs -0 ls -t 2>/dev/null | head -n 1")
                }
            }
        }

        /**
         * Extracts the current unsubmitted input draft from the bottom prompt box of a live CLI grid.
         * Looks only at the LAST prompt glyph (`❯`, `›`, `>`) near the bottom so earlier user turns
         * higher in the viewport are never mistaken for an active draft.
         */
        fun extractPromptDraftText(grid: CmuxGrid?): String {
            if (grid == null) return ""
            val nonBlank = grid.extractScreenLines()
                .map { it.trimEnd() }
                .filter { it.isNotBlank() }
                .takeLast(12)
            if (nonBlank.isEmpty()) return ""
            val promptIdx = nonBlank.indexOfLast { PROMPT_LINE_REGEX.containsMatchIn(it) }
            if (promptIdx < 0) return ""
            val firstLine = PROMPT_LINE_REGEX.find(nonBlank[promptIdx])
                ?.groupValues?.getOrNull(1).orEmpty()
                .trimEnd()
                .trimEnd('│', '┃', '|')
                .trim()
            val parts = mutableListOf<String>()
            if (firstLine.isNotEmpty()) parts.add(firstLine)
            for (i in (promptIdx + 1) until nonBlank.size) {
                val line = nonBlank[i].trim()
                if (isComposerBottomRule(line) ||
                    STATUS_FOOTER_REGEX.containsMatchIn(line) ||
                    PromptParser.isAgyWorkingHint(line) ||
                    PromptParser.isAgyOverlayHint(line)
                ) break
                if (PROMPT_LINE_REGEX.containsMatchIn(line)) break
                val stripped = line.trimStart('│', '┃', '|').trimEnd('│', '┃', '|').trim()
                if (stripped.isNotEmpty()) parts.add(stripped)
            }
            return parts.joinToString(" ").replace(Regex("\\s+"), " ").trim()
        }

        /**
         * Returns true if [echoText] is already sitting unsubmitted in the CLI's live prompt input box
         * (e.g., Claude Code popped a queued message back into the draft box on Escape), so callers
         * can press Enter instead of pasting duplicate text.
         */
        fun isEchoAlreadyInPrompt(grid: CmuxGrid?, echoText: String): Boolean {
            val draft = normalizeEchoText(extractPromptDraftText(grid))
            val target = normalizeEchoText(echoText)
            if (draft.isEmpty() || target.isEmpty()) return false
            if (draft == target || draft.contains(target)) return true
            if (target.length >= 24) {
                return draft.contains(target.take(24)) || draft.contains(target.takeLast(24))
            }
            return false
        }

        fun reconcilePendingEchoes(
            echoes: List<PendingChatEcho>,
            rows: List<ProjectedTranscriptRow>,
            nowMs: Long = System.currentTimeMillis(),
        ): List<PendingChatEcho> {
            if (echoes.isEmpty()) return emptyList()
            val userRows = rows.filter {
                it.role.equals("user", ignoreCase = true) || it.type.equals("USER_INPUT", ignoreCase = true)
            }
            return echoes.filterNot { echo ->
                if (nowMs - echo.sentAtMs > PENDING_ECHO_TTL_MS) return@filterNot true
                val target = normalizeEchoText(echo.text)
                if (target.isEmpty()) return@filterNot true
                userRows.any { row ->
                    row.seq > echo.minSeqExclusive && normalizeEchoText(row.text) == target
                }
            }
        }
    }
}
