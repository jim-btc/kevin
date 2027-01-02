package dev.kevin.android.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.speech.RecognizerIntent
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.ByteArrayInputStream
import java.io.File
import dev.kevin.android.model.ActionQueueItem
import dev.kevin.android.model.AgentItem
import dev.kevin.android.model.AgentStatus
import dev.kevin.android.model.ChatFindEngine
import dev.kevin.android.model.ChatImageRef
import dev.kevin.android.model.ChatRowFilter
import dev.kevin.android.model.ChatTimelineItem
import dev.kevin.android.model.ComposerAutocompleteEngine
import dev.kevin.android.model.ComposerSuggestion
import dev.kevin.android.model.ComposerSuggestionKind
import dev.kevin.android.model.InteractiveQuestion
import dev.kevin.android.model.InteractiveQuestionOption
import dev.kevin.android.model.PromptChoice
import dev.kevin.android.model.SnippetCandidate
import dev.kevin.android.model.SwarmRoomSnapshot
import dev.kevin.android.model.ToolActivityEntry
import dev.kevin.android.ui.theme.ChatVisualPalette
import dev.kevin.android.ui.theme.KevinColors
import dev.kevin.android.viewmodel.ChatRemoteFileState
import dev.kevin.android.viewmodel.ChatSessionState
import dev.kevin.android.viewmodel.DetailSurface
import dev.kevin.android.viewmodel.PendingChatEcho
import java.net.URLDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AgentDetailTopBar(
    agent: AgentItem?,
    surface: DetailSurface,
    queueCount: Int,
    onBack: () -> Unit,
    onSwitchSurface: (DetailSurface) -> Unit,
    onJumpNext: () -> Unit,
    isSearchOpen: Boolean = false,
    onToggleSearch: (() -> Unit)? = null,
) {
    Surface(
        color = KevinColors.Surface,
        border = BorderStroke(1.dp, KevinColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = KevinColors.TextPrimary)
            }

            if (agent != null) {
                if (agent.status == AgentStatus.WORKING) {
                    PulsingWorkingDot(sizeDp = 8)
                } else {
                    AgentStatusDot(agent.status, sizeDp = 8)
                }
                Spacer(Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = agent.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        color = KevinColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitleBase = listOfNotNull(
                        agent.groupName,
                        agent.agentSource,
                        agent.repoName?.takeIf { it != agent.groupName && it != agent.displayName },
                    ).joinToString(" · ").ifBlank { agent.shortCwd }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (agent.status == AgentStatus.WORKING) {
                            Text(
                                text = "Working",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = ChatVisualPalette.Emerald,
                            )
                            if (subtitleBase.isNotBlank()) {
                                Text(
                                    text = "· $subtitleBase",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = KevinColors.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                            }
                        } else {
                            Text(
                                text = subtitleBase,
                                style = MaterialTheme.typography.labelSmall,
                                color = KevinColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            } else {
                Spacer(Modifier.weight(1f))
            }

            if (onToggleSearch != null) {
                IconButton(onClick = onToggleSearch, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = "Search chat",
                        tint = if (isSearchOpen) ChatVisualPalette.Emerald else KevinColors.TextSecondary,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }

            if (queueCount > 0) {
                Surface(
                    onClick = onJumpNext,
                    color = KevinColors.StatusNeedsYou.copy(alpha = 0.18f),
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, KevinColors.StatusNeedsYou.copy(alpha = 0.5f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "Next ($queueCount)",
                            style = MaterialTheme.typography.labelSmall,
                            color = KevinColors.StatusNeedsYou,
                        )
                        Icon(
                            Icons.Default.SkipNext,
                            contentDescription = "Next queued agent",
                            tint = KevinColors.StatusNeedsYou,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }

            // Segmented Chat / Term / Diffs toggle
            Surface(
                color = KevinColors.SurfaceElevated,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, KevinColors.Border),
            ) {
                Row(modifier = Modifier.padding(2.dp)) {
                    SurfaceToggleChip(
                        label = "Chat",
                        selected = surface == DetailSurface.CHAT,
                        onClick = { onSwitchSurface(DetailSurface.CHAT) },
                    )
                    SurfaceToggleChip(
                        label = "Term",
                        selected = surface == DetailSurface.TERMINAL,
                        onClick = { onSwitchSurface(DetailSurface.TERMINAL) },
                    )
                    SurfaceToggleChip(
                        label = "Diffs",
                        selected = surface == DetailSurface.DIFFS,
                        onClick = { onSwitchSurface(DetailSurface.DIFFS) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SurfaceToggleChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        color = if (selected) KevinColors.Accent else KevinColors.SurfaceElevated,
        shape = RoundedCornerShape(6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) KevinColors.TextPrimary else KevinColors.TextSecondary,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(
    agent: AgentItem?,
    chatState: ChatSessionState,
    blockedQueueItem: ActionQueueItem?,
    queueCount: Int,
    onBack: () -> Unit,
    onSwitchSurface: (DetailSurface) -> Unit,
    onJumpNext: () -> Unit,
    onRefresh: () -> Unit,
    onLoadOlder: () -> Unit,
    onSendMessage: (String) -> Unit,
    onSubmitChoice: (PromptChoice) -> Unit,
    onRefreshPrompt: () -> Unit,
    onDismissPrompt: () -> Unit,
    onPersistAgyRule: (cwd: String, rulesText: String, approveAfterSave: Boolean) -> Unit = { _, _, _ -> },
    onAmendCommandPrompt: (note: String) -> Unit = {},
    slashCommands: List<SlashCommandDisplayItem> = emptyList(),
    pendingAttachmentName: String? = null,
    pendingAttachmentRemotePath: String? = null,
    isUploadingAttachment: Boolean = false,
    attachmentError: String? = null,
    answeredQuestionKeys: Set<String> = emptySet(),
    chatImageBase64: Map<String, String> = emptyMap(),
    loadingChatImages: Set<String> = emptySet(),
    chatRemoteFile: ChatRemoteFileState? = null,
    activeSwarm: SwarmRoomSnapshot? = null,
    snippets: List<PromptSnippetItem> = emptyList(),
    onStopAgent: () -> Unit = {},
    onResendPendingEcho: (PendingChatEcho) -> Unit = {},
    onForceSendPendingEcho: (PendingChatEcho) -> Unit = {},
    onDismissPendingEcho: (String) -> Unit = {},
    onUploadAttachment: (fileName: String, bytes: ByteArray) -> Unit = { _, _ -> },
    onClearAttachment: () -> Unit = {},
    onAnswerInteractiveQuestion: (InteractiveQuestion, InteractiveQuestionOption) -> Unit = { _, _ -> },
    onSubmitInteractiveWizard: (List<InteractiveQuestion>, Map<Int, Set<Int>>) -> Unit = { _, _ -> },
    onRequestLoadImage: (ChatImageRef) -> Unit = {},
    onOpenRemoteFile: (path: String, title: String?, highlightLine: Int?) -> Unit = { _, _, _ -> },
    onCloseRemoteFile: () -> Unit = {},
    onOpenSwarm: (String) -> Unit = {},
    onSaveSnippet: (id: String?, title: String, body: String, category: String) -> Unit = { _, _, _, _ -> },
    onDeleteSnippet: (String) -> Unit = {},
    onTalkToAgentWithKev: () -> Unit = {},
    onShowMessage: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var draft by remember { mutableStateOf("") }
    val timelineItems = remember(chatState.rows) { ChatRowFilter.buildTimeline(chatState.rows) }
    var initialScrollSettled by remember(chatState.surfaceId) { mutableStateOf(false) }
    var lastAutoScrolledSeq by remember(chatState.surfaceId) { mutableStateOf(-1) }
    var lastAutoScrolledEchoCount by remember(chatState.surfaceId) { mutableStateOf(0) }
    val newestSeq = timelineItems.lastOrNull()?.lastSeq ?: -1
    val latestRowSignature = remember(chatState.rows) {
        val last = chatState.rows.lastOrNull()
        if (last == null) "" else "${last.seq}:${last.text.length}:${last.tools.size}:${last.images.size}"
    }
    var lastAutoScrolledSignature by remember(chatState.surfaceId) { mutableStateOf("") }
    val isAgentWorking = agent?.status == AgentStatus.WORKING
    var wasAgentWorking by remember(chatState.surfaceId) { mutableStateOf(false) }
    val bottomAnchorIndex = (if (chatState.hasMoreOlder) 1 else 0) +
        timelineItems.size +
        (if (isAgentWorking) 1 else 0) +
        chatState.pendingEchoes.size
    var galleryState by remember { mutableStateOf<Pair<List<ChatImageRef>, Int>?>(null) }
    var showSnippetsSheet by remember { mutableStateOf(false) }
    var showComposerMenu by remember { mutableStateOf(false) }
    var showChatSearch by remember(chatState.surfaceId) { mutableStateOf(false) }
    var searchQuery by remember(chatState.surfaceId) { mutableStateOf("") }
    var activeSearchMatchPos by remember(chatState.surfaceId, searchQuery) { mutableIntStateOf(0) }
    val searchMatchIndices = remember(timelineItems, searchQuery, showChatSearch) {
        if (!showChatSearch || searchQuery.isBlank()) emptyList()
        else ChatFindEngine.findMatchingIndices(timelineItems, searchQuery)
    }
    val focusedMatchTimelineIndex = if (searchMatchIndices.isNotEmpty()) {
        searchMatchIndices[activeSearchMatchPos.coerceIn(0, searchMatchIndices.lastIndex)]
    } else {
        -1
    }
    val activeAtMention = remember(draft) { ComposerAutocompleteEngine.extractAtQuery(draft) }
    val mentionablePaths = remember(timelineItems) {
        ComposerAutocompleteEngine.extractMentionablePaths(timelineItems)
    }
    val snippetCandidates = remember(snippets) {
        snippets.map { SnippetCandidate(it.id, it.title, it.body, it.category) }
    }
    val atSuggestions = remember(activeAtMention, mentionablePaths, snippetCandidates) {
        if (activeAtMention == null) emptyList()
        else ComposerAutocompleteEngine.suggest(activeAtMention.second, mentionablePaths, snippetCandidates)
    }
    LaunchedEffect(focusedMatchTimelineIndex) {
        if (focusedMatchTimelineIndex >= 0) {
            val lazyIdx = (if (chatState.hasMoreOlder) 1 else 0) + focusedMatchTimelineIndex
            listState.animateScrollToItem(lazyIdx)
        }
    }
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }
    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { saved ->
        val file = pendingCameraFile
        pendingCameraFile = null
        if (saved && file != null && file.exists()) {
            coroutineScope.launch {
                val bytes = withContext(Dispatchers.IO) {
                    runCatching { file.readBytes() }.getOrNull()
                        .also { runCatching { file.delete() } }
                }
                if (bytes != null && bytes.isNotEmpty()) {
                    onUploadAttachment("photo-${System.currentTimeMillis()}.jpg", bytes)
                }
            }
        } else if (file != null) {
            runCatching { file.delete() }
        }
    }

    val latestInteractiveKey = remember(timelineItems) {
        timelineItems.lastOrNull {
            it is ChatTimelineItem.AssistantMessage && it.interactiveQuestions.isNotEmpty()
        }?.stableKey
    }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val resolved = withContext(Dispatchers.IO) {
                    val fileName = resolveDisplayFileName(context, uri)
                    val bytes = runCatching {
                        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    }.getOrNull()
                    fileName to bytes
                }
                val (fileName, bytes) = resolved
                if (bytes != null) {
                    onUploadAttachment(fileName, bytes)
                } else {
                    onShowMessage("Unable to read selected image")
                }
            }
        }
    }

    val speechLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
            if (!spoken.isNullOrEmpty()) {
                draft = if (draft.isBlank()) spoken else "${draft.trimEnd()} $spoken"
            }
        }
    }

    // Auto-scroll flush to the bottom anchor on open (instant), when a newer turn arrives, or when sending a message
    LaunchedEffect(
        chatState.surfaceId,
        chatState.isLoading,
        newestSeq,
        latestRowSignature,
        chatState.pendingEchoes.size,
        isAgentWorking,
        bottomAnchorIndex,
        timelineItems.isEmpty(),
    ) {
        if ((chatState.isLoading && timelineItems.isEmpty()) ||
            (timelineItems.isEmpty() && chatState.pendingEchoes.isEmpty() && !isAgentWorking)
        ) {
            initialScrollSettled = false
            lastAutoScrolledSeq = -1
            lastAutoScrolledSignature = ""
            lastAutoScrolledEchoCount = 0
            wasAgentWorking = false
            return@LaunchedEffect
        }
        val echoAdded = chatState.pendingEchoes.size > lastAutoScrolledEchoCount
        lastAutoScrolledEchoCount = chatState.pendingEchoes.size
        val startedWorking = isAgentWorking && !wasAgentWorking
        wasAgentWorking = isAgentWorking
        val latestRowGrew = latestRowSignature.isNotEmpty() && latestRowSignature != lastAutoScrolledSignature
        if (!initialScrollSettled) {
            listState.scrollToItem(bottomAnchorIndex)
            kotlinx.coroutines.yield()
            if (listState.canScrollForward) {
                listState.scrollToItem(bottomAnchorIndex)
            }
            lastAutoScrolledSeq = newestSeq
            lastAutoScrolledSignature = latestRowSignature
            initialScrollSettled = true
        } else if (newestSeq > lastAutoScrolledSeq || echoAdded) {
            lastAutoScrolledSeq = maxOf(lastAutoScrolledSeq, newestSeq)
            lastAutoScrolledSignature = latestRowSignature
            listState.animateScrollToItem(bottomAnchorIndex)
        } else if (latestRowGrew || startedWorking) {
            lastAutoScrolledSignature = latestRowSignature
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            if (lastVisible >= bottomAnchorIndex - 3) {
                listState.animateScrollToItem(bottomAnchorIndex)
            }
        }
    }

    val showJumpToLatest by remember(chatState.surfaceId, bottomAnchorIndex, initialScrollSettled) {
        derivedStateOf {
            val lastVisibleIdx = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
            initialScrollSettled &&
                timelineItems.isNotEmpty() &&
                listState.canScrollForward &&
                lastVisibleIdx != null &&
                lastVisibleIdx < bottomAnchorIndex - 1
        }
    }

    val stickyUserPrompt by remember(timelineItems, chatState.hasMoreOlder) {
        derivedStateOf {
            findStickyUserPrompt(
                timelineItems = timelineItems,
                firstVisibleItemIndex = listState.firstVisibleItemIndex,
                firstVisibleScrollOffset = listState.firstVisibleItemScrollOffset,
                hasLoadOlderHeader = chatState.hasMoreOlder,
            )
        }
    }

    // Smoothly prefetch earlier turns as the user approaches the top of the scrollback (only after initial bottom scroll settles)
    val nearTop by remember(chatState.surfaceId) {
        derivedStateOf { listState.firstVisibleItemIndex <= 3 }
    }
    LaunchedEffect(chatState.surfaceId, initialScrollSettled, nearTop, chatState.hasMoreOlder, chatState.isLoading, timelineItems.size) {
        if (initialScrollSettled && nearTop && chatState.hasMoreOlder && !chatState.isLoading && timelineItems.size > 4) {
            onLoadOlder()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ChatVisualPalette.Canvas)
            .imePadding(),
    ) {
        AgentDetailTopBar(
            agent = agent,
            surface = DetailSurface.CHAT,
            queueCount = queueCount,
            onBack = onBack,
            onSwitchSurface = onSwitchSurface,
            onJumpNext = onJumpNext,
            isSearchOpen = showChatSearch,
            onToggleSearch = {
                showChatSearch = !showChatSearch
                if (!showChatSearch) searchQuery = ""
            },
        )

        if (showChatSearch) {
            ChatFindBar(
                query = searchQuery,
                onQueryChange = {
                    searchQuery = it
                    activeSearchMatchPos = 0
                },
                matchCount = searchMatchIndices.size,
                activeMatchIndex = activeSearchMatchPos,
                onPrev = {
                    if (searchMatchIndices.isNotEmpty()) {
                        activeSearchMatchPos = (activeSearchMatchPos - 1 + searchMatchIndices.size) % searchMatchIndices.size
                    }
                },
                onNext = {
                    if (searchMatchIndices.isNotEmpty()) {
                        activeSearchMatchPos = (activeSearchMatchPos + 1) % searchMatchIndices.size
                    }
                },
                onClose = {
                    showChatSearch = false
                    searchQuery = ""
                },
            )
        }

        if (activeSwarm != null) {
            ChatSwarmLiveBar(
                swarmTitle = activeSwarm.displayTitle,
                activeCount = activeSwarm.workingCount,
                blockedCount = activeSwarm.stuckOrErrorCount,
                totalCount = activeSwarm.memberCount,
                onOpenSwarm = { onOpenSwarm(activeSwarm.brain) },
            )
        }

        KevinPullToRefreshBox(
            isRefreshing = chatState.isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            when {
                chatState.isLoading && chatState.rows.isEmpty() -> {
                    ChatLoadingShimmerSkeleton(modifier = Modifier.fillMaxSize())
                }

                chatState.error != null && chatState.rows.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = chatState.error,
                                style = MaterialTheme.typography.bodyMedium,
                                color = KevinColors.TextSecondary,
                            )
                            OutlinedButton(onClick = { onSwitchSurface(DetailSurface.TERMINAL) }) {
                                Text("Switch to Live Terminal")
                            }
                        }
                    }
                }

                else -> {
                    Box(modifier = Modifier.fillMaxSize()) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            if (chatState.hasMoreOlder) {
                                item(key = "load-older") {
                                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                        TextButton(onClick = onLoadOlder, enabled = !chatState.isLoading) {
                                            Text(
                                                text = if (chatState.isLoading) "Loading…" else "Load earlier turns",
                                                color = KevinColors.TextSecondary,
                                            )
                                        }
                                    }
                                }
                            }

                            items(timelineItems.size, key = { timelineItems[it].stableKey }) { timelineIdx ->
                                val item = timelineItems[timelineIdx]
                                val isSearchMatch = timelineIdx == focusedMatchTimelineIndex
                                Box(
                                    modifier = if (isSearchMatch) {
                                        Modifier
                                            .fillMaxWidth()
                                            .background(ChatVisualPalette.EmeraldPillFill.copy(alpha = 0.35f))
                                    } else {
                                        Modifier.fillMaxWidth()
                                    },
                                ) {
                                    when (item) {
                                        is ChatTimelineItem.UserMessage -> UserPromptRow(
                                            item = item,
                                            chatImageBase64 = chatImageBase64,
                                            loadingChatImages = loadingChatImages,
                                            onRequestLoadImage = onRequestLoadImage,
                                            onOpenGallery = { imgs, idx -> galleryState = imgs to idx },
                                        )
                                        is ChatTimelineItem.AssistantMessage -> AssistantOutputRow(
                                            item = item,
                                            surfaceId = chatState.surfaceId,
                                            isLatestInteractive = item.stableKey == latestInteractiveKey,
                                            answeredQuestionKeys = answeredQuestionKeys,
                                            chatImageBase64 = chatImageBase64,
                                            loadingChatImages = loadingChatImages,
                                            onAnswerQuestion = onAnswerInteractiveQuestion,
                                            onSubmitWizard = onSubmitInteractiveWizard,
                                            onRequestLoadImage = onRequestLoadImage,
                                            onOpenGallery = { imgs, idx -> galleryState = imgs to idx },
                                            onOpenRemoteFile = onOpenRemoteFile,
                                        )
                                        is ChatTimelineItem.ToolGroup -> CollapsibleToolGroupRow(
                                            group = item,
                                            chatImageBase64 = chatImageBase64,
                                            loadingChatImages = loadingChatImages,
                                            onRequestLoadImage = onRequestLoadImage,
                                            onOpenGallery = { imgs, idx -> galleryState = imgs to idx },
                                        )
                                        is ChatTimelineItem.ErrorMessage -> ErrorOutputRow(item = item)
                                        is ChatTimelineItem.ContextCompacted -> ContextCompactedRow(item = item)
                                    }
                                }
                            }

                            if (isAgentWorking) {
                                item(key = "agent-working-indicator") {
                                    AgentWorkingIndicatorRow(
                                        statusHint = agent?.summary?.text?.takeIf { it.isNotBlank() },
                                        surfaceKey = chatState.surfaceId,
                                    )
                                }
                            }

                            items(chatState.pendingEchoes, key = { it.id }) { echo ->
                                PendingEchoRow(
                                    echo = echo,
                                    agentWorking = agent?.status == AgentStatus.WORKING,
                                    onResend = { onResendPendingEcho(echo) },
                                    onForceSend = { onForceSendPendingEcho(echo) },
                                    onDismiss = { onDismissPendingEcho(echo.id) },
                                )
                            }

                            item(key = "bottom-anchor") {
                                Spacer(modifier = Modifier.height(2.dp))
                            }
                        }

                        // Sticky active user prompt pill pinned to top while scrolling long replies (upstream 698274b)
                        androidx.compose.animation.AnimatedVisibility(
                            visible = stickyUserPrompt != null,
                            enter = fadeIn(),
                            exit = fadeOut(),
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            stickyUserPrompt?.let { pinned ->
                                Surface(
                                    onClick = {
                                        coroutineScope.launch {
                                            listState.animateScrollToItem(pinned.listIndex)
                                        }
                                    },
                                    color = ChatVisualPalette.SurfaceElevated.copy(alpha = 0.94f),
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, ChatVisualPalette.UserBubbleBorder),
                                    tonalElevation = 4.dp,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width(3.dp)
                                                .height(14.dp)
                                                .clip(RoundedCornerShape(2.dp))
                                                .background(ChatVisualPalette.Emerald),
                                        )
                                        Text(
                                            text = pinned.text,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = ChatVisualPalette.TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Icon(
                                            imageVector = Icons.Default.ArrowUpward,
                                            contentDescription = "Jump to prompt",
                                            tint = ChatVisualPalette.MutedInk,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                }
                            }
                        }

                        val userTurnIndices = remember(timelineItems, chatState.hasMoreOlder) {
                            ChatTurnNavigator.collectUserTurnIndices(
                                items = timelineItems,
                                indexOffset = if (chatState.hasMoreOlder) 1 else 0,
                            )
                        }
                        val firstVisibleIdx by remember {
                            derivedStateOf { listState.firstVisibleItemIndex }
                        }
                        val prevTurnIdx = remember(userTurnIndices, firstVisibleIdx) {
                            ChatTurnNavigator.findPreviousTurnIndex(userTurnIndices, firstVisibleIdx)
                        }
                        val nextTurnIdx = remember(userTurnIndices, firstVisibleIdx) {
                            ChatTurnNavigator.findNextTurnIndex(userTurnIndices, firstVisibleIdx)
                        }
                        if (userTurnIndices.size >= 2) {
                            ChatTurnJumpControl(
                                canJumpUp = prevTurnIdx != null,
                                canJumpDown = nextTurnIdx != null || listState.canScrollForward,
                                onJumpUp = {
                                    prevTurnIdx?.let { target ->
                                        coroutineScope.launch { listState.animateScrollToItem(target) }
                                    }
                                },
                                onJumpDown = {
                                    val target = nextTurnIdx ?: bottomAnchorIndex
                                    coroutineScope.launch { listState.animateScrollToItem(target) }
                                },
                                onJumpBottom = {
                                    coroutineScope.launch { listState.animateScrollToItem(bottomAnchorIndex) }
                                },
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(end = 12.dp, bottom = 14.dp),
                            )
                        }

                        androidx.compose.animation.AnimatedVisibility(
                            visible = showJumpToLatest,
                            enter = fadeIn() + slideInVertically { it / 2 },
                            exit = fadeOut() + slideOutVertically { it / 2 },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 12.dp),
                        ) {
                            Surface(
                                onClick = {
                                    coroutineScope.launch {
                                        listState.animateScrollToItem(bottomAnchorIndex)
                                    }
                                },
                                color = ChatVisualPalette.SurfaceElevated.copy(alpha = 0.95f),
                                shape = RoundedCornerShape(999.dp),
                                border = BorderStroke(1.dp, ChatVisualPalette.EmeraldPillBorder),
                                shadowElevation = 4.dp,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ArrowDownward,
                                        contentDescription = "Jump to latest",
                                        tint = ChatVisualPalette.Emerald,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = "Latest",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = ChatVisualPalette.Emerald,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Only pin inline prompt card in Chat when there is an actual actionable prompt (not an idle terminal dump)
        val hasActionablePrompt = blockedQueueItem != null &&
            agent?.status == AgentStatus.BLOCKED &&
            blockedQueueItem.prompt != null &&
            !blockedQueueItem.prompt.isIdleTerminal &&
            blockedQueueItem.prompt.choices.isNotEmpty()
        if (hasActionablePrompt) {
            Box(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                NeedsYouInlineCard(
                    item = blockedQueueItem!!,
                    onSubmitChoice = onSubmitChoice,
                    onOpenChat = {},
                    onOpenTerminal = { onSwitchSurface(DetailSurface.TERMINAL) },
                    onRefreshPrompt = onRefreshPrompt,
                    onDismiss = onDismissPrompt,
                    showOpenChatButton = false,
                    useChatTheme = true,
                    onPersistAgyRule = { rulesText, approve ->
                        onPersistAgyRule(blockedQueueItem.agent.cwd, rulesText, approve)
                    },
                    onAmendCommandPrompt = onAmendCommandPrompt,
                )
            }
        }

        if (draft.startsWith("/") && !draft.contains(" ") && !draft.contains("\n")) {
            SlashCommandSuggestionPopup(
                query = draft,
                commands = slashCommands,
                onSelect = { cmd -> draft = "$cmd " },
            )
        } else if (activeAtMention != null && atSuggestions.isNotEmpty()) {
            AtAutocompletePopup(
                suggestions = atSuggestions,
                onSelect = { suggestion ->
                    draft = ComposerAutocompleteEngine.applySuggestion(
                        draft = draft,
                        atIndex = activeAtMention.first,
                        insertion = suggestion.insertion,
                    )
                },
            )
        }

        if (pendingAttachmentName != null || isUploadingAttachment || !attachmentError.isNullOrBlank()) {
            PendingAttachmentChip(
                fileName = pendingAttachmentName ?: "attachment",
                isUploading = isUploadingAttachment,
                error = attachmentError,
                onRemove = onClearAttachment,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }

        // Composer bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(ChatVisualPalette.Canvas),
        ) {
            HorizontalDivider(color = ChatVisualPalette.DividerLine)
            val canSend = (draft.isNotBlank() || pendingAttachmentRemotePath != null) &&
                !chatState.isSending &&
                !isUploadingAttachment
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box {
                    IconButton(
                        enabled = !isUploadingAttachment && !chatState.isSending,
                        onClick = { showComposerMenu = true },
                        colors = IconButtonDefaults.iconButtonColors(
                            containerColor = if (showComposerMenu || pendingAttachmentRemotePath != null) {
                                ChatVisualPalette.EmeraldPillFill
                            } else {
                                ChatVisualPalette.ComposerPillFill
                            },
                            contentColor = if (showComposerMenu || pendingAttachmentRemotePath != null) {
                                ChatVisualPalette.Emerald
                            } else {
                                ChatVisualPalette.MutedInk
                            },
                        ),
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "More composer actions",
                            modifier = Modifier.size(21.dp),
                        )
                    }
                    if (pendingAttachmentRemotePath != null) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(3.dp)
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(ChatVisualPalette.Emerald),
                        )
                    }
                    DropdownMenu(
                        expanded = showComposerMenu,
                        onDismissRequest = { showComposerMenu = false },
                        containerColor = ChatVisualPalette.SurfaceElevated,
                    ) {
                        DropdownMenuItem(
                            text = { Text("Choose Photo", color = ChatVisualPalette.TextPrimary) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Image,
                                    contentDescription = null,
                                    tint = ChatVisualPalette.Emerald,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            onClick = {
                                showComposerMenu = false
                                imagePickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Take Photo", color = ChatVisualPalette.TextPrimary) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.PhotoCamera,
                                    contentDescription = null,
                                    tint = ChatVisualPalette.Emerald,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            onClick = {
                                showComposerMenu = false
                                runCatching {
                                    val (file, uri) = createTempCameraPhoto(context)
                                    pendingCameraFile = file
                                    cameraLauncher.launch(uri)
                                }.onFailure {
                                    pendingCameraFile = null
                                    onShowMessage("Camera unavailable on this device")
                                }
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Prompt Snippets", color = ChatVisualPalette.TextPrimary) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.BookmarkBorder,
                                    contentDescription = null,
                                    tint = ChatVisualPalette.MutedInk,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            onClick = {
                                showComposerMenu = false
                                showSnippetsSheet = true
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Voice Input", color = ChatVisualPalette.TextPrimary) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Mic,
                                    contentDescription = null,
                                    tint = ChatVisualPalette.MutedInk,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            onClick = {
                                showComposerMenu = false
                                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to ${agent?.displayName ?: "agent"}")
                                }
                                runCatching { speechLauncher.launch(intent) }
                                    .onFailure { onShowMessage("Voice input unavailable on this device") }
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Talk via Kev", color = ChatVisualPalette.TextPrimary) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.GraphicEq,
                                    contentDescription = null,
                                    tint = ChatVisualPalette.Emerald,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            onClick = {
                                showComposerMenu = false
                                onTalkToAgentWithKev()
                            },
                        )
                    }
                }
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = {
                        Text(
                            text = "Message ${agent?.displayName ?: "agent"}…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = ChatVisualPalette.ComposerPlaceholder,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    maxLines = 4,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ChatVisualPalette.Emerald,
                        unfocusedBorderColor = ChatVisualPalette.ComposerPillBorder,
                        focusedContainerColor = ChatVisualPalette.ComposerPillFill,
                        unfocusedContainerColor = ChatVisualPalette.ComposerPillFill,
                        focusedTextColor = ChatVisualPalette.TextPrimary,
                        unfocusedTextColor = ChatVisualPalette.TextPrimary,
                    ),
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier
                        .weight(1f)
                        .receiveClipboardImages(context) { name, bytes ->
                            onUploadAttachment(name, bytes)
                        },
                )
                if (agent?.status == AgentStatus.WORKING) {
                    IconButton(
                        onClick = onStopAgent,
                        colors = IconButtonDefaults.iconButtonColors(
                            containerColor = KevinColors.StatusError.copy(alpha = 0.18f),
                            contentColor = KevinColors.StatusError,
                        ),
                        modifier = Modifier.size(38.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Stop,
                            contentDescription = "Stop agent",
                            tint = KevinColors.StatusError,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                IconButton(
                    enabled = canSend,
                    onClick = {
                        val toSend = draft
                        draft = ""
                        onSendMessage(toSend)
                    },
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = if (canSend) ChatVisualPalette.Emerald else ChatVisualPalette.ToolSurface,
                        contentColor = if (canSend) ChatVisualPalette.EmeraldOnAccent else ChatVisualPalette.DimInk,
                        disabledContainerColor = ChatVisualPalette.ToolSurface,
                        disabledContentColor = ChatVisualPalette.DimInk,
                    ),
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape),
                ) {
                    if (chatState.isSending) {
                        CircularProgressIndicator(
                            color = ChatVisualPalette.Emerald,
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send",
                            tint = if (canSend) ChatVisualPalette.EmeraldOnAccent else ChatVisualPalette.DimInk,
                        )
                    }
                }
            }
        }
    }

    chatRemoteFile?.let { fileState ->
        ChatRemoteFileViewerDialog(
            state = fileState,
            chatImageBase64 = chatImageBase64,
            loadingChatImages = loadingChatImages,
            onRequestLoadImage = onRequestLoadImage,
            onOpenGallery = { imgs, idx -> galleryState = imgs to idx },
            onOpenRemoteFile = onOpenRemoteFile,
            onDismiss = onCloseRemoteFile,
        )
    }

    galleryState?.let { (galleryImages, startIdx) ->
        FullScreenImageGalleryDialog(
            images = galleryImages,
            initialIndex = startIdx,
            chatImageBase64 = chatImageBase64,
            loadingChatImages = loadingChatImages,
            onRequestLoadImage = onRequestLoadImage,
            onDismiss = { galleryState = null },
        )
    }

    if (showSnippetsSheet) {
        SnippetsSheetDialog(
            snippets = snippets,
            onInsert = { snippetBody ->
                val cleanBody = snippetBody.trim()
                if (cleanBody.isNotEmpty()) {
                    draft = if (draft.isBlank()) {
                        cleanBody
                    } else {
                        "${draft.trimEnd()}\n$cleanBody"
                    }
                }
            },
            onSaveSnippet = onSaveSnippet,
            onDeleteSnippet = onDeleteSnippet,
            onDismiss = { showSnippetsSheet = false },
        )
    }
}

@Composable
private fun ChatFindBar(
    query: String,
    onQueryChange: (String) -> Unit,
    matchCount: Int,
    activeMatchIndex: Int,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
) {
    Surface(
        color = ChatVisualPalette.SurfaceElevated,
        border = BorderStroke(1.dp, ChatVisualPalette.DividerLine),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = {
                    Text(
                        text = "Find in chat…",
                        style = MaterialTheme.typography.bodySmall,
                        color = ChatVisualPalette.ComposerPlaceholder,
                    )
                },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall.copy(color = ChatVisualPalette.TextPrimary),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ChatVisualPalette.Emerald,
                    unfocusedBorderColor = ChatVisualPalette.ComposerPillBorder,
                    focusedContainerColor = ChatVisualPalette.ComposerPillFill,
                    unfocusedContainerColor = ChatVisualPalette.ComposerPillFill,
                    focusedTextColor = ChatVisualPalette.TextPrimary,
                    unfocusedTextColor = ChatVisualPalette.TextPrimary,
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f),
            )
            Text(
                text = when {
                    query.isBlank() -> ""
                    matchCount == 0 -> "0/0"
                    else -> "${activeMatchIndex + 1}/$matchCount"
                },
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = if (matchCount > 0) ChatVisualPalette.EmeraldPillInk else ChatVisualPalette.MutedInk,
            )
            IconButton(
                enabled = matchCount > 0,
                onClick = onPrev,
                modifier = Modifier.size(30.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowUp,
                    contentDescription = "Previous match",
                    tint = if (matchCount > 0) ChatVisualPalette.TextPrimary else ChatVisualPalette.DimInk,
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(
                enabled = matchCount > 0,
                onClick = onNext,
                modifier = Modifier.size(30.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "Next match",
                    tint = if (matchCount > 0) ChatVisualPalette.TextPrimary else ChatVisualPalette.DimInk,
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier.size(30.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Close search",
                    tint = ChatVisualPalette.MutedInk,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun AtAutocompletePopup(
    suggestions: List<ComposerSuggestion>,
    onSelect: (ComposerSuggestion) -> Unit,
) {
    Surface(
        color = ChatVisualPalette.SurfaceElevated,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, ChatVisualPalette.DividerLine),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .heightIn(max = 210.dp),
    ) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
            suggestions.forEachIndexed { idx, suggestion ->
                if (idx > 0) {
                    HorizontalDivider(color = ChatVisualPalette.DividerLine.copy(alpha = 0.5f))
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(suggestion) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = if (suggestion.kind == ComposerSuggestionKind.FILE) {
                            Icons.Rounded.Description
                        } else {
                            Icons.Rounded.BookmarkBorder
                        },
                        contentDescription = null,
                        tint = if (suggestion.kind == ComposerSuggestionKind.FILE) {
                            ChatVisualPalette.Emerald
                        } else {
                            ChatVisualPalette.AmberInk
                        },
                        modifier = Modifier.size(16.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = suggestion.title,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = ChatVisualPalette.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = suggestion.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = ChatVisualPalette.MutedInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Surface(
                        color = ChatVisualPalette.ToolSurface,
                        shape = RoundedCornerShape(4.dp),
                    ) {
                        Text(
                            text = if (suggestion.kind == ComposerSuggestionKind.FILE) "FILE" else "SNIPPET",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                            color = ChatVisualPalette.MutedInk,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun resolveDisplayFileName(context: Context, uri: Uri): String {
    val queried = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
        }
    }.getOrNull()
    if (!queried.isNullOrBlank()) return queried
    val lastSeg = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    return lastSeg ?: "image_${System.currentTimeMillis()}.jpg"
}

private val TERMINAL_BRAILLE_FRAMES = listOf("⠋", "⠙", "⠹", "⠸", "⠼", "⠴", "⠦", "⠧", "⠇", "⠏")

internal fun formatWorkingElapsed(seconds: Long): String = when {
    seconds < 2L -> ""
    seconds < 60L -> "${seconds}s"
    else -> "${seconds / 60}m ${seconds % 60}s"
}

@Composable
private fun PulsingWorkingDot(sizeDp: Int = 8) {
    val transition = rememberInfiniteTransition(label = "working-dot")
    val haloAlpha by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 0.10f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "halo-alpha",
    )
    Box(
        modifier = Modifier.size((sizeDp + 6).dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size((sizeDp + 6).dp)
                .clip(CircleShape)
                .background(ChatVisualPalette.Emerald.copy(alpha = haloAlpha)),
        )
        Box(
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(CircleShape)
                .background(ChatVisualPalette.Emerald),
        )
    }
}

/**
 * Terminal-native live working spinner (`⠋ Working… · 12s`) shown at the bottom of the
 * Chat timeline while the agent is actively running so Chat never looks frozen.
 */
@Composable
private fun AgentWorkingIndicatorRow(
    statusHint: String?,
    surfaceKey: String,
) {
    var tick by remember(surfaceKey) { mutableIntStateOf(0) }
    LaunchedEffect(surfaceKey) {
        while (true) {
            delay(90L)
            tick++
        }
    }
    val transition = rememberInfiniteTransition(label = "working-label")
    val labelAlpha by transition.animateFloat(
        initialValue = 0.65f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "label-alpha",
    )
    val frame = TERMINAL_BRAILLE_FRAMES[tick % TERMINAL_BRAILLE_FRAMES.size]
    val elapsed = formatWorkingElapsed((tick * 90L) / 1000L)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = frame,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                ),
                color = ChatVisualPalette.Emerald,
            )
            Text(
                text = "Working…",
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = ChatVisualPalette.Emerald.copy(alpha = labelAlpha),
            )
            if (elapsed.isNotEmpty()) {
                Text(
                    text = "· $elapsed",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = ChatVisualPalette.MutedInk,
                )
            }
        }
        if (!statusHint.isNullOrBlank()) {
            Text(
                text = statusHint,
                style = MaterialTheme.typography.labelSmall,
                color = ChatVisualPalette.DimInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 20.dp),
            )
        }
    }
}

/**
 * Asymmetric bordered charcoal user prompt bubble (`#18191D` fill + `#2A2D34` border,
 * smaller bottom-trailing accent radius) with crisp emerald `❯` prompt.
 */
@Composable
private fun PendingEchoRow(
    echo: PendingChatEcho,
    agentWorking: Boolean,
    onResend: () -> Unit = {},
    onForceSend: () -> Unit = {},
    onDismiss: () -> Unit = {},
) {
    val context = LocalContext.current
    val bubbleShape = RoundedCornerShape(
        topStart = 18.dp,
        topEnd = 18.dp,
        bottomStart = 18.dp,
        bottomEnd = 5.dp,
    )
    val isQueuedNow = !echo.isSending && (echo.isQueued || agentWorking)
    val showResendAction = !echo.isSending && !agentWorking && echo.isQueued
    val showForceSendAction = !echo.isSending && agentWorking && isQueuedNow
    val statusText = when {
        echo.isSending -> "Sending…"
        showResendAction -> "Queued · Agent idle"
        isQueuedNow -> "Queued"
        else -> "Sent"
    }
    val statusColor = when {
        echo.isSending -> KevinColors.TextMuted
        isQueuedNow -> ChatVisualPalette.AmberInk
        else -> ChatVisualPalette.Emerald
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 36.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Surface(
            color = ChatVisualPalette.UserBubbleFill.copy(alpha = 0.85f),
            shape = bubbleShape,
            border = BorderStroke(
                1.dp,
                if (isQueuedNow) ChatVisualPalette.AmberInk.copy(alpha = 0.45f)
                else ChatVisualPalette.Emerald.copy(alpha = 0.45f),
            ),
        ) {
            Row(
                modifier = Modifier.padding(start = 14.dp, end = 12.dp, top = 10.dp, bottom = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    text = "❯",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = statusColor,
                )
                Column(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SelectionContainer {
                        val echoAnnotated = remember(echo.text) {
                            linkifyPlainText(echo.text) { url -> openUrlInBrowser(context, url) }
                        }
                        Text(
                            text = echoAnnotated,
                            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
                            color = ChatVisualPalette.TextPrimary.copy(alpha = 0.92f),
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (echo.isSending) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(10.dp),
                                strokeWidth = 1.5.dp,
                                color = statusColor,
                            )
                        }
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = statusColor,
                        )
                        if (showForceSendAction) {
                            Surface(
                                onClick = onForceSend,
                                color = ChatVisualPalette.AmberInk.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(999.dp),
                                border = BorderStroke(1.dp, ChatVisualPalette.AmberInk.copy(alpha = 0.55f)),
                            ) {
                                Text(
                                    text = "Force Send",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = ChatVisualPalette.AmberInk,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                            Surface(
                                onClick = onDismiss,
                                color = Color.Transparent,
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Text(
                                    text = "×",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ChatVisualPalette.MutedInk,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                )
                            }
                        } else if (showResendAction) {
                            Surface(
                                onClick = onResend,
                                color = ChatVisualPalette.Emerald.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(999.dp),
                                border = BorderStroke(1.dp, ChatVisualPalette.Emerald.copy(alpha = 0.45f)),
                            ) {
                                Text(
                                    text = "Resend",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ChatVisualPalette.Emerald,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                            Surface(
                                onClick = onDismiss,
                                color = Color.Transparent,
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Text(
                                    text = "×",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ChatVisualPalette.MutedInk,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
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
private fun UserPromptRow(
    item: ChatTimelineItem.UserMessage,
    chatImageBase64: Map<String, String> = emptyMap(),
    loadingChatImages: Set<String> = emptySet(),
    onRequestLoadImage: (ChatImageRef) -> Unit = {},
    onOpenGallery: (images: List<ChatImageRef>, initialIndex: Int) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val bubbleShape = RoundedCornerShape(
        topStart = 18.dp,
        topEnd = 18.dp,
        bottomStart = 18.dp,
        bottomEnd = 5.dp,
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 36.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Surface(
            color = ChatVisualPalette.UserBubbleFill,
            shape = bubbleShape,
            border = BorderStroke(1.dp, ChatVisualPalette.UserBubbleBorder),
        ) {
            Row(
                modifier = Modifier.padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    text = "❯",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = ChatVisualPalette.Emerald,
                )
                Column(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (item.text.isNotBlank()) {
                        val userAnnotated = remember(item.text) {
                            linkifyPlainText(item.text) { url -> openUrlInBrowser(context, url) }
                        }
                        SelectionContainer {
                            Text(
                                text = userAnnotated,
                                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
                                color = ChatVisualPalette.TextPrimary,
                                softWrap = true,
                            )
                        }
                    }
                    if (item.images.isNotEmpty()) {
                        ChatImagesColumn(
                            images = item.images,
                            chatImageBase64 = chatImageBase64,
                            loadingChatImages = loadingChatImages,
                            onRequestLoadImage = onRequestLoadImage,
                            onOpenGallery = onOpenGallery,
                        )
                    }
                }
                if (item.text.isNotBlank()) {
                    CompactCopyChip(textToCopy = item.text)
                }
            }
        }
    }
}

/**
 * Flat, full-width assistant output directly on the background canvas — reads cleanly
 * like CLI output with real Markdown typography, full text selection, and one-tap copy.
 */
@Composable
private fun AssistantOutputRow(
    item: ChatTimelineItem.AssistantMessage,
    surfaceId: String,
    isLatestInteractive: Boolean,
    answeredQuestionKeys: Set<String>,
    chatImageBase64: Map<String, String> = emptyMap(),
    loadingChatImages: Set<String> = emptySet(),
    onAnswerQuestion: (InteractiveQuestion, InteractiveQuestionOption) -> Unit = { _, _ -> },
    onSubmitWizard: (List<InteractiveQuestion>, Map<Int, Set<Int>>) -> Unit = { _, _ -> },
    onRequestLoadImage: (ChatImageRef) -> Unit = {},
    onOpenGallery: (images: List<ChatImageRef>, initialIndex: Int) -> Unit = { _, _ -> },
    onOpenRemoteFile: (path: String, title: String?, highlightLine: Int?) -> Unit = { _, _, _ -> },
) {
    val context = LocalContext.current
    val linkedFileImages = remember(item.text) { extractFileImagesFromMarkdown(item.text) }
    val allImages = remember(item.images, linkedFileImages) {
        mergeUniqueChatImages(item.images, linkedFileImages)
    }
    val handleChatLink: (String) -> Unit = remember(context, allImages, onRequestLoadImage, onOpenGallery, onOpenRemoteFile) {
        { url ->
            val fileLink = parseFileUrl(url)
            if (fileLink != null) {
                if (fileLink.isImage) {
                    val targetRef = ChatImageRef(localPath = fileLink.path, alt = fileLink.label)
                    val galleryList = mergeUniqueChatImages(allImages, listOf(targetRef))
                    val targetIdx = galleryList.indexOfFirst { it.localPath == fileLink.path }.coerceAtLeast(0)
                    onRequestLoadImage(galleryList[targetIdx])
                    onOpenGallery(galleryList, targetIdx)
                } else {
                    onOpenRemoteFile(fileLink.path, fileLink.label, fileLink.lineStart)
                }
            } else {
                openUrlInBrowser(context, url)
            }
        }
    }
    val fullCopyText = remember(item.text, item.questions) {
        buildList {
            if (item.text.isNotBlank()) add(item.text)
            addAll(item.questions)
        }.joinToString("\n\n")
    }
    val answeredLabels = remember(answeredQuestionKeys, item.interactiveQuestions, surfaceId) {
        item.interactiveQuestions.flatMap { q ->
            q.options.filter { opt ->
                "$surfaceId|${q.prompt}|${opt.label}" in answeredQuestionKeys
            }.map { it.label }
        }.toSet()
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (item.text.isNotBlank()) {
            MarkdownBlocks(
                text = item.text,
                onOpenUrl = handleChatLink,
            )
        }
        if (item.interactiveQuestions.isEmpty()) {
            item.questions.forEach { q ->
                Surface(
                    color = ChatVisualPalette.ApprovalCardBackground,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, ChatVisualPalette.ApprovalCardBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(18.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(ChatVisualPalette.AmberInk),
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = "QUESTION",
                                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.6.sp),
                                color = ChatVisualPalette.AmberInk,
                            )
                            val questionAnnotated = remember(q) {
                                linkifyPlainText(q) { url -> openUrlInBrowser(context, url) }
                            }
                            SelectionContainer {
                                Text(
                                    text = questionAnnotated,
                                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
                                    color = ChatVisualPalette.TextPrimary,
                                    softWrap = true,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (item.interactiveQuestions.isNotEmpty()) {
            AskUserQuestionCard(
                questions = item.interactiveQuestions,
                isLatest = isLatestInteractive,
                answeredLabels = answeredLabels,
                onSelectOption = onAnswerQuestion,
                onSubmitWizard = onSubmitWizard,
            )
        }
        if (allImages.isNotEmpty()) {
            ChatImagesColumn(
                images = allImages,
                chatImageBase64 = chatImageBase64,
                loadingChatImages = loadingChatImages,
                onRequestLoadImage = onRequestLoadImage,
                onOpenGallery = onOpenGallery,
            )
        }
        if (fullCopyText.isNotBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                CompactCopyChip(textToCopy = fullCopyText, label = "Copy")
            }
        }
    }
    HorizontalDivider(
        color = ChatVisualPalette.DividerLine.copy(alpha = 0.55f),
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}

@Composable
private fun ContextCompactedRow(item: ChatTimelineItem.ContextCompacted) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HorizontalDivider(
                color = ChatVisualPalette.DividerLine,
                modifier = Modifier.weight(1f),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(ChatVisualPalette.VioletBadgeFill),
                )
                Text(
                    text = "Context compacted",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = ChatVisualPalette.MutedInk,
                )
            }
            HorizontalDivider(
                color = ChatVisualPalette.DividerLine,
                modifier = Modifier.weight(1f),
            )
        }
        if (!item.detail.isNullOrBlank()) {
            var expanded by remember(item.stableKey) { mutableStateOf(false) }
            Text(
                text = item.detail,
                style = MaterialTheme.typography.bodySmall,
                color = ChatVisualPalette.DimInk,
                maxLines = if (expanded) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
    }
}

internal data class StickyUserPrompt(
    val listIndex: Int,
    val text: String,
)

/**
 * Finds the active [ChatTimelineItem.UserMessage] governing the current viewport scroll position
 * once that user bubble has scrolled past the top edge (ported from upstream `STRML/kevin` commit `698274b`).
 */
internal fun findStickyUserPrompt(
    timelineItems: List<ChatTimelineItem>,
    firstVisibleItemIndex: Int,
    firstVisibleScrollOffset: Int,
    hasLoadOlderHeader: Boolean,
): StickyUserPrompt? {
    if (timelineItems.isEmpty()) return null
    val headerOffset = if (hasLoadOlderHeader) 1 else 0
    val currentTimelineIdx = (firstVisibleItemIndex - headerOffset).coerceAtMost(timelineItems.lastIndex)
    if (currentTimelineIdx < 0) return null

    var userIdx = -1
    for (i in currentTimelineIdx downTo 0) {
        if (timelineItems[i] is ChatTimelineItem.UserMessage) {
            userIdx = i
            break
        }
    }
    if (userIdx < 0) return null
    // Don't duplicate the prompt bubble while it is still sitting cleanly at the top of the screen
    if (userIdx == currentTimelineIdx && firstVisibleScrollOffset <= 40) return null
    val userMsg = timelineItems[userIdx] as ChatTimelineItem.UserMessage
    val summary = userMsg.text
        .replace(Regex("\\s+"), " ")
        .trim()
        .ifEmpty { if (userMsg.images.isNotEmpty()) "[Image attachment]" else return null }
    return StickyUserPrompt(
        listIndex = userIdx + headerOffset,
        text = summary,
    )
}

@Composable
private fun ErrorOutputRow(item: ChatTimelineItem.ErrorMessage) {
    Surface(
        color = ChatVisualPalette.RosePillFill,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, ChatVisualPalette.RosePillBorder),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                text = "!",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = ChatVisualPalette.DiffRemovedInk,
            )
            SelectionContainer(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = ChatVisualPalette.DiffRemovedInk,
                    softWrap = true,
                )
            }
            CompactCopyChip(textToCopy = item.text)
        }
    }
}

/**
 * Whisper-quiet, collapsed-by-default disclosure row for tool calls & tool outputs.
 * Eliminates the walls of nested tool boxes while keeping full details one tap away.
 */
@Composable
private fun CollapsibleToolGroupRow(
    group: ChatTimelineItem.ToolGroup,
    chatImageBase64: Map<String, String> = emptyMap(),
    loadingChatImages: Set<String> = emptySet(),
    onRequestLoadImage: (ChatImageRef) -> Unit = {},
    onOpenGallery: (images: List<ChatImageRef>, initialIndex: Int) -> Unit = { _, _ -> },
) {
    var expanded by remember(group.stableKey) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
    ) {
        Surface(
            onClick = { expanded = !expanded },
            color = ChatVisualPalette.ToolSurface,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, ChatVisualPalette.ToolBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(RoundedCornerShape(4.5.dp))
                        .background(ChatVisualPalette.VioletBadgeFill),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Build,
                        contentDescription = null,
                        tint = ChatVisualPalette.VioletBadgeInk,
                        modifier = Modifier.size(11.dp),
                    )
                }
                Text(
                    text = group.collapsedLabel,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = ChatVisualPalette.ToolInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (group.resultCount > 0 && group.callEntries.isNotEmpty()) {
                    Text(
                        text = "${group.resultCount} out",
                        style = MaterialTheme.typography.labelSmall,
                        color = ChatVisualPalette.DimInk,
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandMore else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = if (expanded) "Collapse tool activity" else "Expand tool activity",
                    tint = ChatVisualPalette.DimInk,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, top = 4.dp, bottom = 4.dp, end = 2.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                group.entries.forEach { entry ->
                    ToolActivityLine(
                        entry = entry,
                        chatImageBase64 = chatImageBase64,
                        loadingChatImages = loadingChatImages,
                        onRequestLoadImage = onRequestLoadImage,
                        onOpenGallery = onOpenGallery,
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolActivityLine(
    entry: ToolActivityEntry,
    chatImageBase64: Map<String, String> = emptyMap(),
    loadingChatImages: Set<String> = emptySet(),
    onRequestLoadImage: (ChatImageRef) -> Unit = {},
    onOpenGallery: (images: List<ChatImageRef>, initialIndex: Int) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    var showDetail by remember(entry) { mutableStateOf(false) }
    val hasExpandableDetail = !entry.detail.isNullOrBlank()
    val copyPayload = entry.detail?.takeIf { it.isNotBlank() } ?: entry.summary

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(if (entry.isResult) ChatVisualPalette.CodeHeaderBackground else ChatVisualPalette.ToolSurface)
            .clickable(enabled = hasExpandableDetail) { showDetail = !showDetail }
            .padding(start = 8.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = entry.name,
                style = MaterialTheme.typography.labelSmall,
                color = if (entry.isResult) ChatVisualPalette.DimInk else ChatVisualPalette.EmeraldPillInk,
            )
            SelectionContainer(modifier = Modifier.weight(1f)) {
                val summaryAnnotated = remember(entry.summary) {
                    linkifyPlainText(entry.summary) { url -> openUrlInBrowser(context, url) }
                }
                Text(
                    text = summaryAnnotated,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = if (entry.isResult) ChatVisualPalette.MutedInk else ChatVisualPalette.TextPrimary,
                    maxLines = if (showDetail) Int.MAX_VALUE else 3,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = true,
                )
            }
            if (copyPayload.isNotBlank()) {
                CompactCopyChip(textToCopy = copyPayload)
            }
        }
        if (entry.editDiff != null) {
            InlineEditDiffCard(
                diff = entry.editDiff,
                modifier = Modifier.padding(end = 4.dp, top = 2.dp),
            )
        }
        if (entry.images.isNotEmpty()) {
            ChatImagesColumn(
                images = entry.images,
                chatImageBase64 = chatImageBase64,
                loadingChatImages = loadingChatImages,
                onRequestLoadImage = onRequestLoadImage,
                onOpenGallery = onOpenGallery,
            )
        }
        if (showDetail && !entry.detail.isNullOrBlank()) {
            val detailAnnotated = remember(entry.detail) {
                linkifyPlainText(entry.detail.take(4000)) { url -> openUrlInBrowser(context, url) }
            }
            SelectionContainer {
                Text(
                    text = detailAnnotated,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 16.sp,
                    ),
                    color = KevinColors.TextSecondary,
                    softWrap = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun ChatImagesColumn(
    images: List<ChatImageRef>,
    chatImageBase64: Map<String, String>,
    loadingChatImages: Set<String>,
    onRequestLoadImage: (ChatImageRef) -> Unit,
    onOpenGallery: (images: List<ChatImageRef>, initialIndex: Int) -> Unit,
) {
    if (images.size <= 1) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            images.forEachIndexed { idx, ref ->
                val key = ref.cacheKey()
                InlineChatImageThumbnail(
                    imageRef = ref,
                    base64Data = chatImageBase64[key],
                    isLoading = key in loadingChatImages,
                    onRequestLoad = { onRequestLoadImage(ref) },
                    onOpenFullscreen = { onOpenGallery(images, idx) },
                )
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "${images.size} images · tap to zoom & swipe",
                style = MaterialTheme.typography.labelSmall,
                color = ChatVisualPalette.Emerald,
            )
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(images, key = { idx, ref -> "${ref.cacheKey()}-$idx" }) { idx, ref ->
                    val key = ref.cacheKey()
                    InlineChatImageThumbnail(
                        imageRef = ref,
                        base64Data = chatImageBase64[key],
                        isLoading = key in loadingChatImages,
                        onRequestLoad = { onRequestLoadImage(ref) },
                        onOpenFullscreen = { onOpenGallery(images, idx) },
                    )
                }
            }
        }
    }
}

internal data class ParsedFileLink(
    val path: String,
    val label: String,
    val lineStart: Int? = null,
    val lineEnd: Int? = null,
    val isImage: Boolean,
)

private data class TextSegment(val content: String, val isCode: Boolean, val lang: String = "")

private fun parseFencedBlocks(input: String): List<TextSegment> {
    val segments = mutableListOf<TextSegment>()
    val lines = input.lines()
    val buf = StringBuilder()
    var inCode = false
    var codeLang = ""

    for (line in lines) {
        if (line.trimStart().startsWith("```")) {
            if (buf.isNotEmpty()) {
                segments.add(TextSegment(buf.toString().trimEnd('\n'), isCode = inCode, lang = codeLang))
                buf.clear()
            }
            if (!inCode) {
                inCode = true
                codeLang = line.trimStart().removePrefix("```").trim()
            } else {
                inCode = false
                codeLang = ""
            }
        } else {
            buf.append(line).append('\n')
        }
    }
    if (buf.isNotEmpty()) {
        segments.add(TextSegment(buf.toString().trimEnd('\n'), isCode = inCode, lang = codeLang))
    }
    return segments
}

private val IMAGE_FILE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic")
private val FILE_LINE_ANCHOR_REGEX = Regex("""^L(\d+)(?:-L?(\d+))?$""", RegexOption.IGNORE_CASE)
private val MD_IMAGE_OR_FILE_LINK_REGEX = Regex(
    """(!?)\[([^\]\n]*)\]\(<?((?:file://[^\s\n<>")]+|/[^)\n]+\.(?:png|jpe?g|webp|gif|bmp|heic)(?:#[^)\s]+)?))>?\)|<(file://[^\s<>"]+)>|(file://[^\s<>"]+)""",
    RegexOption.IGNORE_CASE,
)

internal fun isImageFilePath(path: String): Boolean {
    val clean = path.substringBefore('#').substringBefore('?')
    val ext = clean.substringAfterLast('.', "").lowercase()
    return ext in IMAGE_FILE_EXTENSIONS
}

internal fun parseFileUrl(rawUrl: String, explicitLabel: String? = null): ParsedFileLink? {
    val trimmed = rawUrl.trim()
    val rawBody = when {
        trimmed.startsWith("file://", ignoreCase = true) -> {
            val withoutScheme = trimmed.substring(7)
            when {
                withoutScheme.startsWith("/") -> withoutScheme
                withoutScheme.startsWith("localhost/", ignoreCase = true) -> withoutScheme.substring(9)
                else -> return null
            }
        }
        trimmed.startsWith("/") -> trimmed
        else -> return null
    }

    val hashIdx = rawBody.indexOf('#')
    val pathPartRaw = if (hashIdx >= 0) rawBody.substring(0, hashIdx) else rawBody
    val anchorPart = if (hashIdx >= 0) rawBody.substring(hashIdx + 1) else null

    val decodedPath = runCatching {
        URLDecoder.decode(pathPartRaw.replace("+", "%2B"), "UTF-8")
    }.getOrDefault(pathPartRaw).trim()

    if (!decodedPath.startsWith("/") || decodedPath.length < 2) return null

    var lineStart: Int? = null
    var lineEnd: Int? = null
    if (!anchorPart.isNullOrBlank()) {
        val anchorMatch = FILE_LINE_ANCHOR_REGEX.matchEntire(anchorPart.trim())
        if (anchorMatch != null) {
            lineStart = anchorMatch.groupValues[1].toIntOrNull()
            lineEnd = anchorMatch.groupValues[2].toIntOrNull()
        }
    }

    val fallbackName = decodedPath.substringAfterLast('/').ifBlank { decodedPath }
    val label = explicitLabel?.trim()?.takeIf { it.isNotEmpty() } ?: fallbackName
    return ParsedFileLink(
        path = decodedPath,
        label = label,
        lineStart = lineStart,
        lineEnd = lineEnd,
        isImage = isImageFilePath(decodedPath),
    )
}

internal fun extractFileImagesFromMarkdown(text: String): List<ChatImageRef> {
    if (!text.contains("file://", ignoreCase = true) && !text.contains("![")) return emptyList()
    val seen = LinkedHashSet<String>()
    val result = mutableListOf<ChatImageRef>()
    for (seg in parseFencedBlocks(text)) {
        if (seg.isCode) continue
        for (match in MD_IMAGE_OR_FILE_LINK_REGEX.findAll(seg.content)) {
            val explicitLabel = match.groupValues[2].takeIf { it.isNotBlank() }
            val rawTarget = match.groupValues[3].ifBlank {
                match.groupValues[4].ifBlank { match.groupValues[5] }
            }
            if (rawTarget.isBlank()) continue
            val (cleanTarget, _) = trimBareUrlTrailingPunct(rawTarget)
            val parsed = parseFileUrl(cleanTarget, explicitLabel = explicitLabel) ?: continue
            if (parsed.isImage && seen.add(parsed.path)) {
                result.add(ChatImageRef(localPath = parsed.path, alt = parsed.label))
            }
        }
    }
    return result
}

internal fun mergeUniqueChatImages(
    primary: List<ChatImageRef>,
    extra: List<ChatImageRef>,
): List<ChatImageRef> {
    if (extra.isEmpty()) return primary
    if (primary.isEmpty()) return extra
    val seen = LinkedHashSet<String>()
    val merged = ArrayList<ChatImageRef>(primary.size + extra.size)
    for (img in primary) {
        val key = img.cacheKey()
        if (key.isEmpty() || seen.add(key)) merged.add(img)
    }
    for (img in extra) {
        val key = img.cacheKey()
        if (key.isEmpty() || seen.add(key)) merged.add(img)
    }
    return merged
}

private val INLINE_MD_TOKEN = Regex(
    """(`[^`\n]+`|!?\[[^\]\n]*\]\((?:<(?:https?|file)://[^\s\n<>"]+>|(?:https?|file)://[^\s\n)]+(?:\([^\s\n)]*\)[^\s\n)]*)*)\)|!\[[^\]\n]*\]\(/[^)\n]+\.(?:png|jpe?g|webp|gif|bmp|heic)(?:#[^)\s]+)?\)|<(?:https?|file)://[^\s<>"]+>|(?:https?|file)://[^\s<>"]+|\*\*[^*\n]+\*\*|\*[^*\n]+\*)""",
    RegexOption.IGNORE_CASE,
)
private val MD_LINK_REGEX = Regex(
    """^(!?)\[([^\]\n]*)\]\(<?((?:https?|file)://[^>]+|/[^)>\n]+)>?\)$""",
    RegexOption.IGNORE_CASE,
)
private val BARE_URL_REGEX = Regex("""(?:https?|file)://[^\s<>"]+""", RegexOption.IGNORE_CASE)
private val CHAT_TRAILING_URL_PUNCT = setOf('.', ',', ';', ':', '!', '?', '\'', '"', '>', '`')

/**
 * Rewrites empty-label Markdown web links (`[](https://...)` or `[  ](https://...)`) to
 * `<https://...>` outside fenced code blocks and inline code spans so links are never dropped
 * or rendered invisible (ported from upstream `STRML/kevin` commit `9f5bf95`).
 */
internal fun normalizeEmptyWebLinks(source: String): String {
    if (!source.contains("](")) return source
    val lines = source.split("\n")
    val out = ArrayList<String>(lines.size)
    var fenceChar: Char? = null
    var fenceLength = 0
    var changed = false

    for (line in lines) {
        val trimmed = line.trimStart(' ', '\t')
        val activeFence = fenceChar
        if (activeFence != null) {
            val run = trimmed.takeWhile { it == activeFence }.length
            if (run >= fenceLength && trimmed.drop(run).all { it == ' ' || it == '\t' }) {
                fenceChar = null
                fenceLength = 0
            }
            out.add(line)
            continue
        }
        val first = trimmed.firstOrNull()
        if (first == '`' || first == '~') {
            val run = trimmed.takeWhile { it == first }.length
            if (run >= 3) {
                fenceChar = first
                fenceLength = run
                out.add(line)
                continue
            }
        }
        val rewritten = rewriteEmptyWebLinksInLine(line)
        if (rewritten != line) changed = true
        out.add(rewritten)
    }
    return if (changed) out.joinToString("\n") else source
}

private fun rewriteEmptyWebLinksInLine(line: String): String {
    if (!line.contains("](")) return line
    val sb = StringBuilder(line.length)
    var i = 0
    var inlineCodeTicks = 0
    while (i < line.length) {
        val ch = line[i]
        if (ch == '`') {
            var end = i
            while (end < line.length && line[end] == '`') end++
            val run = end - i
            inlineCodeTicks = when {
                inlineCodeTicks == 0 -> run
                inlineCodeTicks == run -> 0
                else -> inlineCodeTicks
            }
            sb.append(line, i, end)
            i = end
            continue
        }
        if (inlineCodeTicks == 0 && ch == '[') {
            val precededByBangOrEscape = i > 0 && (line[i - 1] == '!' || line[i - 1] == '\\')
            if (!precededByBangOrEscape) {
                val matched = matchEmptyWebLinkAt(line, i)
                if (matched != null) {
                    sb.append('<').append(matched.first).append('>')
                    i = matched.second
                    continue
                }
            }
        }
        sb.append(ch)
        i++
    }
    return sb.toString()
}

private fun matchEmptyWebLinkAt(line: String, openBracket: Int): Pair<String, Int>? {
    var idx = openBracket + 1
    while (idx < line.length && (line[idx] == ' ' || line[idx] == '\t')) idx++
    if (idx >= line.length || line[idx] != ']') return null
    idx++
    if (idx >= line.length || line[idx] != '(') return null
    val urlStart = idx + 1
    val tail = line.substring(urlStart)
    val lowered = tail.take(8).lowercase()
    if (!lowered.startsWith("https://") && !lowered.startsWith("http://")) return null
    var scan = urlStart
    var parenDepth = 0
    while (scan < line.length) {
        val c = line[scan]
        if (c.isWhitespace()) return null
        when (c) {
            '(' -> parenDepth++
            ')' -> {
                if (parenDepth == 0) {
                    val url = line.substring(urlStart, scan)
                    return if (url.isNotEmpty()) url to (scan + 1) else null
                }
                parenDepth--
            }
        }
        scan++
    }
    return null
}

private fun trimBareUrlTrailingPunct(raw: String): Pair<String, String> {
    var url = raw
    while (url.isNotEmpty()) {
        val last = url.last()
        val drop = when (last) {
            ')' -> url.count { it == ')' } > url.count { it == '(' }
            ']' -> url.count { it == ']' } > url.count { it == '[' }
            in CHAT_TRAILING_URL_PUNCT -> true
            else -> false
        }
        if (!drop) break
        url = url.dropLast(1)
    }
    return url to raw.substring(url.length)
}

private fun openUrlInBrowser(context: Context, url: String) {
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}

private fun makeUrlLinkAnnotation(
    url: String,
    styles: TextLinkStyles,
    onOpenUrl: ((String) -> Unit)?,
): LinkAnnotation.Url = LinkAnnotation.Url(
    url = url,
    styles = styles,
    linkInteractionListener = onOpenUrl?.let { handler ->
        LinkInteractionListener { handler(url) }
    },
)

internal fun linkifyPlainText(
    text: String,
    onOpenUrl: ((String) -> Unit)? = null,
): AnnotatedString = buildAnnotatedString {
    val linkStyles = TextLinkStyles(
        style = SpanStyle(
            color = ChatVisualPalette.Emerald,
            textDecoration = TextDecoration.Underline,
        ),
    )
    var cursor = 0
    for (match in BARE_URL_REGEX.findAll(text)) {
        if (match.range.first > cursor) {
            append(text.substring(cursor, match.range.first))
        }
        val raw = match.value
        val (url, trailing) = trimBareUrlTrailingPunct(raw)
        if (url.length > "https://".length) {
            withLink(makeUrlLinkAnnotation(url, linkStyles, onOpenUrl)) {
                append(url)
            }
            if (trailing.isNotEmpty()) append(trailing)
        } else {
            append(raw)
        }
        cursor = match.range.last + 1
    }
    if (cursor < text.length) {
        append(text.substring(cursor))
    }
}

internal fun linkifyAnnotatedString(
    base: AnnotatedString,
    onOpenUrl: ((String) -> Unit)? = null,
): AnnotatedString {
    val rawText = base.text
    if (!rawText.contains("http://", ignoreCase = true) && !rawText.contains("https://", ignoreCase = true)) {
        return base
    }
    val linkStyles = TextLinkStyles(
        style = SpanStyle(
            color = ChatVisualPalette.Emerald,
            textDecoration = TextDecoration.Underline,
        ),
    )
    return buildAnnotatedString {
        append(base)
        for (match in BARE_URL_REGEX.findAll(rawText)) {
            val (url, _) = trimBareUrlTrailingPunct(match.value)
            if (url.length > "https://".length) {
                val start = match.range.first
                val end = (start + url.length).coerceAtMost(rawText.length)
                if (end > start) {
                    addLink(
                        url = makeUrlLinkAnnotation(url, linkStyles, onOpenUrl),
                        start = start,
                        end = end,
                    )
                }
            }
        }
    }
}

internal fun parseInlineMarkdown(
    text: String,
    onOpenUrl: ((String) -> Unit)? = null,
): AnnotatedString = buildAnnotatedString {
    val normalized = normalizeEmptyWebLinks(text)
    val linkStyles = TextLinkStyles(
        style = SpanStyle(
            color = ChatVisualPalette.Emerald,
            textDecoration = TextDecoration.Underline,
        ),
    )
    val codeLinkStyles = TextLinkStyles(
        style = SpanStyle(
            fontFamily = FontFamily.Monospace,
            background = ChatVisualPalette.InlineCodeBackground,
            color = ChatVisualPalette.Emerald,
            fontSize = 13.sp,
            textDecoration = TextDecoration.Underline,
        ),
    )
    appendInlineMarkdownTokens(
        source = normalized,
        linkStyles = linkStyles,
        codeLinkStyles = codeLinkStyles,
        onOpenUrl = onOpenUrl,
        baseSpanStyle = null,
    )
}

private fun AnnotatedString.Builder.appendInlineMarkdownTokens(
    source: String,
    linkStyles: TextLinkStyles,
    codeLinkStyles: TextLinkStyles,
    onOpenUrl: ((String) -> Unit)?,
    baseSpanStyle: SpanStyle?,
) {
    var cursor = 0
    for (match in INLINE_MD_TOKEN.findAll(source)) {
        if (match.range.first > cursor) {
            val plainStart = length
            append(source.substring(cursor, match.range.first))
            if (baseSpanStyle != null) addStyle(baseSpanStyle, plainStart, length)
        }
        val token = match.value
        val start = length
        when {
            token.startsWith("`") && token.endsWith("`") && token.length >= 2 -> {
                val inner = token.substring(1, token.length - 1)
                val trimmedInner = inner.trim()
                val (candidateUrl, trailing) = if (
                    trimmedInner.startsWith("http://", ignoreCase = true) ||
                    trimmedInner.startsWith("https://", ignoreCase = true)
                ) {
                    trimBareUrlTrailingPunct(trimmedInner)
                } else {
                    "" to ""
                }
                if (candidateUrl.length > "https://".length && trailing.isEmpty() && !candidateUrl.any { it.isWhitespace() }) {
                    withLink(makeUrlLinkAnnotation(candidateUrl, codeLinkStyles, onOpenUrl)) {
                        append(inner)
                    }
                } else {
                    append(inner)
                    addStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = ChatVisualPalette.InlineCodeBackground,
                            color = ChatVisualPalette.InlineCodeInk,
                            fontSize = 13.sp,
                        ),
                        start,
                        length,
                    )
                    // Linkify any embedded URLs inside inline code spans (e.g., `curl https://...`)
                    for (urlMatch in BARE_URL_REGEX.findAll(inner)) {
                        val (url, _) = trimBareUrlTrailingPunct(urlMatch.value)
                        if (url.length > "https://".length) {
                            val uStart = start + urlMatch.range.first
                            val uEnd = (uStart + url.length).coerceAtMost(length)
                            if (uEnd > uStart) {
                                addLink(
                                    url = makeUrlLinkAnnotation(url, codeLinkStyles, onOpenUrl),
                                    start = uStart,
                                    end = uEnd,
                                )
                            }
                        }
                    }
                }
            }
            (token.startsWith("[") || token.startsWith("![")) && token.endsWith(")") -> {
                val linkMatch = MD_LINK_REGEX.matchEntire(token)
                if (linkMatch != null) {
                    val isImageEmbed = linkMatch.groupValues[1] == "!"
                    val rawLabel = linkMatch.groupValues[2].trim()
                    val rawTarget = linkMatch.groupValues[3].trim()
                    val url = if (rawTarget.startsWith("/")) "file://$rawTarget" else rawTarget
                    val fallbackLabel = parseFileUrl(url)?.label ?: url
                    val displayLabel = when {
                        isImageEmbed -> "🖼 ${rawLabel.ifEmpty { fallbackLabel }}"
                        rawLabel.isNotEmpty() -> rawLabel
                        else -> fallbackLabel
                    }
                    val effectiveLinkStyles = if (baseSpanStyle != null) {
                        TextLinkStyles(style = baseSpanStyle.merge(linkStyles.style))
                    } else {
                        linkStyles
                    }
                    withLink(makeUrlLinkAnnotation(url, effectiveLinkStyles, onOpenUrl)) {
                        append(displayLabel)
                    }
                } else {
                    append(token)
                    if (baseSpanStyle != null) addStyle(baseSpanStyle, start, length)
                }
            }
            token.startsWith("<") && token.endsWith(">") -> {
                val url = token.substring(1, token.length - 1)
                val displayLabel = parseFileUrl(url)?.label ?: url
                withLink(makeUrlLinkAnnotation(url, linkStyles, onOpenUrl)) {
                    append(displayLabel)
                }
            }
            token.startsWith("http://", ignoreCase = true) ||
                token.startsWith("https://", ignoreCase = true) ||
                token.startsWith("file://", ignoreCase = true) -> {
                val (url, trailing) = trimBareUrlTrailingPunct(token)
                if (url.length > "file://".length) {
                    val effectiveLinkStyles = if (baseSpanStyle != null) {
                        TextLinkStyles(style = baseSpanStyle.merge(linkStyles.style))
                    } else {
                        linkStyles
                    }
                    val displayLabel = parseFileUrl(url)?.label ?: url
                    withLink(makeUrlLinkAnnotation(url, effectiveLinkStyles, onOpenUrl)) {
                        append(displayLabel)
                    }
                    if (trailing.isNotEmpty()) {
                        val trailStart = length
                        append(trailing)
                        if (baseSpanStyle != null) addStyle(baseSpanStyle, trailStart, length)
                    }
                } else {
                    append(token)
                    if (baseSpanStyle != null) addStyle(baseSpanStyle, start, length)
                }
            }
            token.startsWith("**") && token.endsWith("**") && token.length >= 4 -> {
                val boldStyle = SpanStyle(
                    fontWeight = FontWeight.SemiBold,
                    color = ChatVisualPalette.TextPrimary,
                )
                val mergedStyle = baseSpanStyle?.merge(boldStyle) ?: boldStyle
                appendInlineMarkdownTokens(
                    source = token.substring(2, token.length - 2),
                    linkStyles = linkStyles,
                    codeLinkStyles = codeLinkStyles,
                    onOpenUrl = onOpenUrl,
                    baseSpanStyle = mergedStyle,
                )
            }
            token.startsWith("*") && token.endsWith("*") && token.length >= 2 -> {
                val italicStyle = SpanStyle(fontStyle = FontStyle.Italic)
                val mergedStyle = baseSpanStyle?.merge(italicStyle) ?: italicStyle
                appendInlineMarkdownTokens(
                    source = token.substring(1, token.length - 1),
                    linkStyles = linkStyles,
                    codeLinkStyles = codeLinkStyles,
                    onOpenUrl = onOpenUrl,
                    baseSpanStyle = mergedStyle,
                )
            }
            else -> {
                append(token)
                if (baseSpanStyle != null) addStyle(baseSpanStyle, start, length)
            }
        }
        cursor = match.range.last + 1
    }
    if (cursor < source.length) {
        val tailStart = length
        append(source.substring(cursor))
        if (baseSpanStyle != null) addStyle(baseSpanStyle, tailStart, length)
    }
}

@Composable
private fun MarkdownBlocks(
    text: String,
    onOpenUrl: ((String) -> Unit)? = null,
) {
    val latestOnOpenUrl by rememberUpdatedState(onOpenUrl)
    val dispatchOpenUrl: (String) -> Unit = remember {
        { url -> latestOnOpenUrl?.invoke(url) }
    }
    val segments = remember(text) { parseFencedBlocks(text) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        segments.forEach { seg ->
            if (seg.isCode) {
                Surface(
                    color = ChatVisualPalette.CodeCardBackground,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, ChatVisualPalette.CodeBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ChatVisualPalette.CodeHeaderBackground)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = seg.lang.ifBlank { "code" },
                                style = MaterialTheme.typography.labelSmall,
                                color = ChatVisualPalette.DimInk,
                            )
                            Surface(
                                color = Color.Transparent,
                                shape = RoundedCornerShape(6.dp),
                                border = BorderStroke(1.dp, ChatVisualPalette.CodeBorder),
                            ) {
                                CompactCopyChip(textToCopy = seg.content, label = "Copy")
                            }
                        }
                        HorizontalDivider(color = ChatVisualPalette.CodeBorder)
                        val highlightedCode = remember(seg.content, seg.lang) {
                            linkifyAnnotatedString(
                                base = SyntaxHighlighter.highlight(seg.content, seg.lang),
                                onOpenUrl = dispatchOpenUrl,
                            )
                        }
                        SelectionContainer {
                            Text(
                                text = highlightedCode,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 18.sp,
                                ),
                                color = ChatVisualPalette.TextPrimary,
                                softWrap = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            } else if (seg.content.isNotBlank()) {
                val lines = remember(seg.content) { seg.content.lines() }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    lines.forEach { rawLine ->
                        val trimmed = rawLine.trimStart()
                        when {
                            trimmed.isEmpty() -> Spacer(Modifier.height(4.dp))
                            trimmed.startsWith("### ") -> SelectionContainer {
                                Text(
                                    text = remember(trimmed) {
                                        parseInlineMarkdown(trimmed.removePrefix("### "), dispatchOpenUrl)
                                    },
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = KevinColors.TextPrimary,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                            trimmed.startsWith("## ") -> SelectionContainer {
                                Text(
                                    text = remember(trimmed) {
                                        parseInlineMarkdown(trimmed.removePrefix("## "), dispatchOpenUrl)
                                    },
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = KevinColors.TextPrimary,
                                    modifier = Modifier.padding(top = 6.dp),
                                )
                            }
                            trimmed.startsWith("# ") -> SelectionContainer {
                                Text(
                                    text = remember(trimmed) {
                                        parseInlineMarkdown(trimmed.removePrefix("# "), dispatchOpenUrl)
                                    },
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = KevinColors.TextPrimary,
                                    modifier = Modifier.padding(top = 6.dp),
                                )
                            }
                            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(start = 4.dp),
                            ) {
                                Text("•", color = KevinColors.TextSecondary, style = MaterialTheme.typography.bodyMedium)
                                SelectionContainer(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = remember(trimmed) {
                                            parseInlineMarkdown(trimmed.drop(2), dispatchOpenUrl)
                                        },
                                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
                                        color = KevinColors.TextPrimary,
                                    )
                                }
                            }
                            else -> SelectionContainer {
                                Text(
                                    text = remember(rawLine) { parseInlineMarkdown(rawLine, dispatchOpenUrl) },
                                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
                                    color = KevinColors.TextPrimary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun isHtmlFilePath(path: String): Boolean {
    val clean = path.substringBefore('#').substringBefore('?').lowercase()
    return clean.endsWith(".html") || clean.endsWith(".htm")
}

/**
 * Prepares a Host HTML file for dark-mode rendering inside a sandboxed WebView without clobbering
 * pages that already specify their own background or `color-scheme` (upstream `1b5b9be`).
 */
internal fun prepareSandboxedHtmlForDarkMode(rawHtml: String): String {
    val lowered = rawHtml.lowercase()
    val hasExplicitStyling = lowered.contains("background-color") ||
        lowered.contains("background:") ||
        lowered.contains("color-scheme")
    if (hasExplicitStyling) return rawHtml
    val darkFallbackCss =
        "<style>:root{color-scheme:dark;}html,body{background:#0D0D0F;color:#F0F6FC;font-family:-apple-system,system-ui,sans-serif;padding:12px;margin:0;line-height:1.5;}a{color:#10B981;}pre,code{background:#161619;border-radius:6px;padding:2px 5px;}</style>"
    val headClose = lowered.indexOf("</head>")
    return if (headClose >= 0) {
        rawHtml.substring(0, headClose) + darkFallbackCss + rawHtml.substring(headClose)
    } else {
        darkFallbackCss + rawHtml
    }
}

@Composable
private fun ChatRemoteFileViewerDialog(
    state: ChatRemoteFileState,
    chatImageBase64: Map<String, String>,
    loadingChatImages: Set<String>,
    onRequestLoadImage: (ChatImageRef) -> Unit,
    onOpenGallery: (images: List<ChatImageRef>, initialIndex: Int) -> Unit,
    onOpenRemoteFile: (path: String, title: String?, highlightLine: Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val isMarkdown = remember(state.path) {
        val lower = state.path.lowercase()
        lower.endsWith(".md") || lower.endsWith(".markdown")
    }
    val isHtml = remember(state.path) { isHtmlFilePath(state.path) }
    var showHtmlSource by remember(state.path) { mutableStateOf(false) }
    val embeddedImages = remember(state.content, isMarkdown) {
        if (isMarkdown && !state.content.isNullOrBlank()) {
            extractFileImagesFromMarkdown(state.content)
        } else {
            emptyList()
        }
    }
    val handleNestedLink: (String) -> Unit = remember(context, embeddedImages, onRequestLoadImage, onOpenGallery, onOpenRemoteFile) {
        { url ->
            val fileLink = parseFileUrl(url)
            if (fileLink != null) {
                if (fileLink.isImage) {
                    val targetRef = ChatImageRef(localPath = fileLink.path, alt = fileLink.label)
                    val galleryList = mergeUniqueChatImages(embeddedImages, listOf(targetRef))
                    val targetIdx = galleryList.indexOfFirst { it.localPath == fileLink.path }.coerceAtLeast(0)
                    onRequestLoadImage(galleryList[targetIdx])
                    onOpenGallery(galleryList, targetIdx)
                } else {
                    onOpenRemoteFile(fileLink.path, fileLink.label, fileLink.lineStart)
                }
            } else {
                openUrlInBrowser(context, url)
            }
        }
    }
    val shortPath = remember(state.path) {
        state.path.replaceFirst(Regex("^/(Users|home)/[^/]+"), "~")
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .padding(horizontal = 12.dp, vertical = 16.dp),
            color = ChatVisualPalette.SurfaceElevated,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, ChatVisualPalette.EmeraldPillBorder),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Description,
                        contentDescription = null,
                        tint = ChatVisualPalette.Emerald,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = state.title,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = ChatVisualPalette.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (state.highlightLine != null) "$shortPath · L${state.highlightLine}" else shortPath,
                            style = MaterialTheme.typography.labelSmall,
                            color = ChatVisualPalette.MutedInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (isHtml && !state.content.isNullOrBlank()) {
                        Surface(
                            onClick = { showHtmlSource = !showHtmlSource },
                            color = ChatVisualPalette.EmeraldPillFill,
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, ChatVisualPalette.EmeraldPillBorder),
                        ) {
                            Text(
                                text = if (showHtmlSource) "Rendered" else "Source",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = ChatVisualPalette.Emerald,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                    if (!state.content.isNullOrBlank()) {
                        CompactCopyChip(textToCopy = state.content, label = "Copy")
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close file preview",
                            tint = ChatVisualPalette.MutedInk,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                HorizontalDivider(color = ChatVisualPalette.DividerLine)

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(ChatVisualPalette.Canvas),
                ) {
                    when {
                        state.isLoading -> {
                            Column(
                                modifier = Modifier.align(Alignment.Center),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CircularProgressIndicator(
                                    color = ChatVisualPalette.Emerald,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(26.dp),
                                )
                                Text(
                                    text = "Reading from Mac…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ChatVisualPalette.MutedInk,
                                )
                            }
                        }
                        !state.error.isNullOrBlank() -> {
                            Text(
                                text = state.error,
                                style = MaterialTheme.typography.bodySmall,
                                color = KevinColors.StatusError,
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(20.dp),
                            )
                        }
                        state.content != null && isHtml && !showHtmlSource -> {
                            val preparedHtml = remember(state.content) {
                                prepareSandboxedHtmlForDarkMode(state.content)
                            }
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { ctx ->
                                    WebView(ctx).apply {
                                        setBackgroundColor(android.graphics.Color.parseColor("#0D0D0F"))
                                        settings.javaScriptEnabled = false
                                        settings.allowFileAccess = false
                                        settings.allowContentAccess = false
                                        settings.domStorageEnabled = false
                                        settings.builtInZoomControls = true
                                        settings.displayZoomControls = false
                                        webViewClient = object : WebViewClient() {
                                            override fun shouldInterceptRequest(
                                                view: WebView?,
                                                request: WebResourceRequest?,
                                            ): WebResourceResponse? {
                                                val scheme = request?.url?.scheme?.lowercase()
                                                if (scheme == "http" || scheme == "https") {
                                                    return WebResourceResponse(
                                                        "text/plain",
                                                        "utf-8",
                                                        204,
                                                        "Blocked",
                                                        emptyMap(),
                                                        ByteArrayInputStream(ByteArray(0)),
                                                    )
                                                }
                                                return super.shouldInterceptRequest(view, request)
                                            }
                                        }
                                        loadDataWithBaseURL(null, preparedHtml, "text/html", "UTF-8", null)
                                    }
                                },
                                update = { webView ->
                                    if (webView.tag != preparedHtml) {
                                        webView.tag = preparedHtml
                                        webView.loadDataWithBaseURL(null, preparedHtml, "text/html", "UTF-8", null)
                                    }
                                },
                            )
                        }
                        state.content != null -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                if (embeddedImages.isNotEmpty()) {
                                    ChatImagesColumn(
                                        images = embeddedImages,
                                        chatImageBase64 = chatImageBase64,
                                        loadingChatImages = loadingChatImages,
                                        onRequestLoadImage = onRequestLoadImage,
                                        onOpenGallery = onOpenGallery,
                                    )
                                }
                                if (isMarkdown) {
                                    MarkdownBlocks(
                                        text = state.content,
                                        onOpenUrl = handleNestedLink,
                                    )
                                } else {
                                    val lang = state.path.substringAfterLast('.', "")
                                    val highlighted = remember(state.content, lang) {
                                        SyntaxHighlighter.highlight(state.content, lang)
                                    }
                                    SelectionContainer {
                                        Text(
                                            text = highlighted,
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontFamily = FontFamily.Monospace,
                                                lineHeight = 18.sp,
                                            ),
                                            color = ChatVisualPalette.TextPrimary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
