package dev.kevin.android.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.speech.RecognizerIntent
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.kevin.android.coordinator.KevChatMessage
import dev.kevin.android.coordinator.KevEndpointConfig
import dev.kevin.android.coordinator.KevProviderKind
import dev.kevin.android.coordinator.KevRole
import dev.kevin.android.coordinator.KevStagedAction
import dev.kevin.android.coordinator.KevStagedActionKind
import dev.kevin.android.coordinator.KevUiState
import dev.kevin.android.coordinator.KevVoiceController
import dev.kevin.android.coordinator.KevWorldSnapshot
import dev.kevin.android.ui.theme.ChatVisualPalette
import dev.kevin.android.ui.theme.KevinColors

private val KEV_QUICK_PROMPTS = listOf(
    "What's running?",
    "Anything blocked?",
    "Summarize progress",
    "Check swarms",
)

internal data class KevFleetCounts(
    val workingCount: Int,
    val blockedCount: Int,
    val totalCount: Int,
)

internal fun summarizeFleetCounts(snapshot: KevWorldSnapshot): KevFleetCounts {
    var working = 0
    var blocked = 0
    for (agent in snapshot.agents) {
        val status = agent.status.trim()
        val isBlocked = status.equals("BLOCKED", ignoreCase = true) ||
            status.equals("Needs You", ignoreCase = true) ||
            status.equals("NEEDS_YOU", ignoreCase = true) ||
            agent.blockedPromptTitle != null
        val isWorking = status.equals("WORKING", ignoreCase = true) ||
            status.equals("running", ignoreCase = true)
        if (isBlocked) {
            blocked++
        } else if (isWorking) {
            working++
        }
    }
    return KevFleetCounts(
        workingCount = working,
        blockedCount = blocked,
        totalCount = snapshot.agents.size,
    )
}

internal fun stagedActionLabel(kind: KevStagedActionKind): String = when (kind) {
    KevStagedActionKind.SEND_MESSAGE -> "Send Message"
    KevStagedActionKind.STOP_AGENT -> "Stop Agent"
    KevStagedActionKind.SUBMIT_PROMPT_CHOICE -> "Answer Prompt"
}

internal fun providerDisplayName(provider: KevProviderKind): String = when (provider) {
    KevProviderKind.OPENAI_COMPATIBLE -> "OpenAI-Compatible"
    KevProviderKind.ANTHROPIC -> "Anthropic"
    KevProviderKind.GEMINI -> "Gemini"
}

internal fun defaultEndpointForProvider(provider: KevProviderKind): Pair<String, String> = when (provider) {
    KevProviderKind.OPENAI_COMPATIBLE -> "https://api.openai.com/v1" to "gpt-4o-mini"
    KevProviderKind.ANTHROPIC -> "https://api.anthropic.com" to "claude-sonnet-4-20250514"
    KevProviderKind.GEMINI -> "https://generativelanguage.googleapis.com" to "gemini-2.5-flash"
}

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}

/**
 * Pinned compact Kev Supervisor row shown at the top of the Agents list for one-tap access
 * to either Kev Chat or Hands-Free Drive Mode.
 */
@Composable
fun KevQuickAccessCard(
    workingCount: Int,
    blockedCount: Int,
    onOpenKev: () -> Unit,
    onOpenDriveMode: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onOpenKev,
        color = ChatVisualPalette.SurfaceElevated,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (blockedCount > 0) ChatVisualPalette.AmberPillBorder else ChatVisualPalette.EmeraldPillBorder,
        ),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            KevEmeraldOrb(
                size = 36.dp,
                isAnimating = workingCount > 0 || blockedCount > 0,
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Kev Supervisor",
                        style = MaterialTheme.typography.titleSmall,
                        color = ChatVisualPalette.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Surface(
                        color = ChatVisualPalette.EmeraldPillFill,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, ChatVisualPalette.EmeraldPillBorder),
                    ) {
                        Text(
                            text = "VOICE",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                            color = ChatVisualPalette.Emerald,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                val summary = if (workingCount == 0 && blockedCount == 0) {
                    "Ask about agents, swarms, or drive hands-free"
                } else {
                    "$workingCount working · $blockedCount needs you"
                }
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (blockedCount > 0) ChatVisualPalette.AmberInk else ChatVisualPalette.MutedInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Surface(
                onClick = onOpenDriveMode,
                color = ChatVisualPalette.EmeraldPillFill,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, ChatVisualPalette.EmeraldPillBorder),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DirectionsCar,
                        contentDescription = "Open Drive Mode",
                        tint = ChatVisualPalette.Emerald,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = "Drive",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = ChatVisualPalette.Emerald,
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Open Kev",
                tint = ChatVisualPalette.MutedInk,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/**
 * Emerald OLED × Warm Obsidian Supervisor screen supporting both standard chat mode
 * and fullscreen Hands-Free Drive Mode with instant TTS barge-in.
 */
@Composable
fun KevCoordinatorScreen(
    state: KevUiState,
    config: KevEndpointConfig,
    snapshot: KevWorldSnapshot,
    onBack: () -> Unit,
    onSendText: (String, Boolean) -> Unit,
    onConfirmStaged: () -> Unit,
    onCancelStaged: () -> Unit,
    onToggleDriveMode: (Boolean) -> Unit,
    onSaveConfig: (KevEndpointConfig) -> Unit,
    onClearChat: () -> Unit,
    onClearScope: () -> Unit = {},
    onOpenAgentChat: (String) -> Unit = {},
) {
    val context = LocalContext.current
    var ttsSpeaking by remember { mutableStateOf(false) }
    var isRecognizingSpeech by remember { mutableStateOf(false) }
    var speechError by remember { mutableStateOf<String?>(null) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }

    val voiceController = remember(context) {
        KevVoiceController(context) { speaking ->
            ttsSpeaking = speaking
        }
    }

    DisposableEffect(voiceController) {
        onDispose {
            voiceController.shutdown()
        }
    }

    LaunchedEffect(config.speechRate) {
        voiceController.setSpeechRate(config.speechRate)
    }

    // Track initial last Kev message ID so re-opening the screen does not replay historical messages.
    var lastSpokenMessageId by remember {
        mutableStateOf(state.messages.lastOrNull { it.role == KevRole.KEV }?.id)
    }

    val latestKevMessage = state.messages.lastOrNull { it.role == KevRole.KEV }
    LaunchedEffect(latestKevMessage?.id, state.isDriveMode, config.speakRepliesInDriveMode, config.speakRepliesInChat) {
        val newest = latestKevMessage ?: return@LaunchedEffect
        if (newest.id != lastSpokenMessageId) {
            lastSpokenMessageId = newest.id
            val shouldSpeak = if (state.isDriveMode) {
                config.speakRepliesInDriveMode
            } else {
                config.speakRepliesInChat
            }
            if (shouldSpeak) {
                voiceController.speak(newest.text)
            }
        }
    }

    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        isRecognizingSpeech = false
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
            if (!spoken.isNullOrEmpty()) {
                speechError = null
                onSendText(spoken, true)
            }
        }
    }

    val launchSpeechInput: () -> Unit = {
        // Instant barge-in: stop TTS before starting speech capture.
        voiceController.stopSpeaking()
        speechError = null
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(
                RecognizerIntent.EXTRA_PROMPT,
                if (state.stagedAction != null) "Speak to Kev (buttons confirm staged action)" else "Speak to Kev",
            )
        }
        isRecognizingSpeech = true
        runCatching { speechLauncher.launch(intent) }.onFailure {
            isRecognizingSpeech = false
            speechError = "Voice input unavailable on this device"
        }
    }

    val fleetCounts = remember(snapshot) { summarizeFleetCounts(snapshot) }
    val isSpeaking = ttsSpeaking || state.isSpeaking
    val isListening = isRecognizingSpeech || state.isListening

    if (state.isDriveMode) {
        KevDriveModeView(
            state = state,
            snapshot = snapshot,
            fleetCounts = fleetCounts,
            isSpeaking = isSpeaking,
            isListening = isListening,
            speechError = speechError,
            onDismissSpeechError = { speechError = null },
            onMicTap = launchSpeechInput,
            onStopSpeaking = { voiceController.stopSpeaking() },
            onConfirmStaged = onConfirmStaged,
            onCancelStaged = onCancelStaged,
            onExitDriveMode = {
                voiceController.stopSpeaking()
                onToggleDriveMode(false)
            },
            onClearScope = onClearScope,
            onOpenAgentChat = { sid ->
                voiceController.stopSpeaking()
                onOpenAgentChat(sid)
            },
        )
    } else {
        KevStandardChatView(
            state = state,
            config = config,
            snapshot = snapshot,
            fleetCounts = fleetCounts,
            draft = draft,
            onDraftChange = { draft = it },
            isSpeaking = isSpeaking,
            isListening = isListening,
            speechError = speechError,
            onDismissSpeechError = { speechError = null },
            onBack = {
                voiceController.stopSpeaking()
                onBack()
            },
            onSend = { text ->
                val trimmed = text.trim()
                if (trimmed.isNotEmpty()) {
                    voiceController.stopSpeaking()
                    draft = ""
                    onSendText(trimmed, false)
                }
            },
            onQuickPrompt = { prompt ->
                voiceController.stopSpeaking()
                onSendText(prompt, false)
            },
            onMicTap = launchSpeechInput,
            onSpeakText = { text -> voiceController.speak(text) },
            onStopSpeaking = { voiceController.stopSpeaking() },
            onConfirmStaged = onConfirmStaged,
            onCancelStaged = onCancelStaged,
            onEnterDriveMode = {
                voiceController.stopSpeaking()
                onToggleDriveMode(true)
            },
            onOpenSettings = { showSettingsDialog = true },
            onClearChat = {
                voiceController.stopSpeaking()
                onClearChat()
            },
            onClearScope = onClearScope,
            onOpenAgentChat = { sid ->
                voiceController.stopSpeaking()
                onOpenAgentChat(sid)
            },
        )
    }

    if (showSettingsDialog) {
        KevSettingsDialog(
            config = config,
            onSave = { updated ->
                onSaveConfig(updated)
                showSettingsDialog = false
            },
            onDismiss = { showSettingsDialog = false },
        )
    }
}

@Composable
private fun KevStandardChatView(
    state: KevUiState,
    config: KevEndpointConfig,
    snapshot: KevWorldSnapshot,
    fleetCounts: KevFleetCounts,
    draft: String,
    onDraftChange: (String) -> Unit,
    isSpeaking: Boolean,
    isListening: Boolean,
    speechError: String?,
    onDismissSpeechError: () -> Unit,
    onBack: () -> Unit,
    onSend: (String) -> Unit,
    onQuickPrompt: (String) -> Unit,
    onMicTap: () -> Unit,
    onSpeakText: (String) -> Unit,
    onStopSpeaking: () -> Unit,
    onConfirmStaged: () -> Unit,
    onCancelStaged: () -> Unit,
    onEnterDriveMode: () -> Unit,
    onOpenSettings: () -> Unit,
    onClearChat: () -> Unit,
    onClearScope: () -> Unit = {},
    onOpenAgentChat: (String) -> Unit = {},
) {
    val listState = rememberLazyListState()
    LaunchedEffect(state.messages.size, state.isThinking, state.stagedAction?.id) {
        val totalItems = state.messages.size + if (state.isThinking) 1 else 0
        if (totalItems > 0) {
            listState.animateScrollToItem(totalItems - 1)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ChatVisualPalette.Canvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // Header
        Surface(
            color = ChatVisualPalette.SurfaceElevated,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.size(38.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = ChatVisualPalette.TextPrimary,
                        )
                    }
                    KevEmeraldOrb(
                        size = 34.dp,
                        isAnimating = state.isThinking || isSpeaking || isListening,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "Kev",
                                style = MaterialTheme.typography.titleMedium,
                                color = ChatVisualPalette.TextPrimary,
                            )
                            if (!config.isConfigured) {
                                Surface(
                                    color = ChatVisualPalette.ToolSurface,
                                    shape = RoundedCornerShape(999.dp),
                                    border = BorderStroke(1.dp, ChatVisualPalette.ToolBorder),
                                ) {
                                    Text(
                                        text = "Local",
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        color = ChatVisualPalette.MutedInk,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                    )
                                }
                            }
                        }
                        val hostPrefix = snapshot.hostName?.takeIf { snapshot.connected && it.isNotBlank() }
                        val fleetText = "${fleetCounts.workingCount} running · ${fleetCounts.blockedCount} blocked"
                        Text(
                            text = if (hostPrefix != null) "$hostPrefix · $fleetText" else fleetText,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (fleetCounts.blockedCount > 0) ChatVisualPalette.AmberInk else ChatVisualPalette.EmeraldPillInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    // Drive Mode button
                    Surface(
                        onClick = onEnterDriveMode,
                        color = ChatVisualPalette.EmeraldPillFill,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, ChatVisualPalette.EmeraldPillBorder),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DirectionsCar,
                                contentDescription = "Drive Mode",
                                tint = ChatVisualPalette.Emerald,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "Drive",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = ChatVisualPalette.Emerald,
                            )
                        }
                    }

                    IconButton(onClick = onOpenSettings, modifier = Modifier.size(36.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Kev settings",
                            tint = ChatVisualPalette.ToolInk,
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    IconButton(
                        onClick = onClearChat,
                        enabled = state.messages.isNotEmpty() || state.stagedAction != null,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Clear chat",
                            tint = if (state.messages.isNotEmpty() || state.stagedAction != null) {
                                ChatVisualPalette.ToolInk
                            } else {
                                ChatVisualPalette.DimInk
                            },
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                HorizontalDivider(color = ChatVisualPalette.DividerLine, thickness = 1.dp)
            }
        }

        if (!state.scopedSurfaceId.isNullOrBlank()) {
            KevScopedAgentChipBar(
                agentName = state.scopedAgentName ?: state.scopedSurfaceId,
                onOpenChat = { onOpenAgentChat(state.scopedSurfaceId) },
                onClearScope = onClearScope,
            )
        }

        // Quick-action chips
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            contentPadding = PaddingValues(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(KEV_QUICK_PROMPTS) { prompt ->
                Surface(
                    onClick = { if (!state.isThinking) onQuickPrompt(prompt) },
                    color = ChatVisualPalette.SurfaceElevated,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, ChatVisualPalette.DividerLine),
                ) {
                    Text(
                        text = prompt,
                        style = MaterialTheme.typography.labelMedium,
                        color = ChatVisualPalette.TextPrimary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }

        val bannerText = speechError ?: state.statusBanner
        AnimatedVisibility(visible = !bannerText.isNullOrBlank()) {
            Surface(
                color = if (speechError != null) ChatVisualPalette.RosePillFill else ChatVisualPalette.AmberPillFill,
                border = BorderStroke(
                    1.dp,
                    if (speechError != null) ChatVisualPalette.RosePillBorder else ChatVisualPalette.AmberPillBorder,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                shape = RoundedCornerShape(10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = bannerText.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (speechError != null) KevinColors.StatusError else ChatVisualPalette.AmberInk,
                        modifier = Modifier.weight(1f),
                    )
                    if (speechError != null) {
                        IconButton(onClick = onDismissSpeechError, modifier = Modifier.size(24.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss",
                                tint = KevinColors.StatusError,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }

        // Message timeline
        Box(modifier = Modifier.weight(1f)) {
            if (state.messages.isEmpty() && !state.isThinking) {
                KevEmptyTimelineState(
                    fleetCounts = fleetCounts,
                    connected = snapshot.connected,
                    config = config,
                    onOpenSettings = onOpenSettings,
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(state.messages, key = { it.id }) { message ->
                        KevChatMessageRow(
                            message = message,
                            isSpeaking = isSpeaking,
                            onSpeak = { onSpeakText(message.text) },
                            onStopSpeaking = onStopSpeaking,
                        )
                    }
                    if (state.isThinking) {
                        item(key = "kev-thinking") {
                            KevThinkingBubble()
                        }
                    }
                }
            }
        }

        // Two-Step Safety Gate Card
        AnimatedVisibility(
            visible = state.stagedAction != null,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            state.stagedAction?.let { staged ->
                KevStagedActionCard(
                    staged = staged,
                    onConfirm = onConfirmStaged,
                    onCancel = onCancelStaged,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
        }

        // Bottom composer
        Surface(
            color = ChatVisualPalette.Canvas,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column {
                HorizontalDivider(color = ChatVisualPalette.DividerLine, thickness = 1.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    IconButton(
                        onClick = onMicTap,
                        enabled = !state.isThinking,
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(
                                if (isListening) ChatVisualPalette.EmeraldPillFill else ChatVisualPalette.ComposerPillFill,
                            ),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = "Voice input",
                            tint = if (isListening || isSpeaking) ChatVisualPalette.Emerald else ChatVisualPalette.ToolInk,
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    if (isSpeaking) {
                        IconButton(
                            onClick = onStopSpeaking,
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(ChatVisualPalette.RosePillFill),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = "Stop speaking",
                                tint = KevinColors.StatusError,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    OutlinedTextField(
                        value = draft,
                        onValueChange = onDraftChange,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(max = 132.dp),
                        placeholder = {
                            Text(
                                text = "Ask Kev about your fleet…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = ChatVisualPalette.ComposerPlaceholder,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        maxLines = 4,
                        shape = RoundedCornerShape(22.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = ChatVisualPalette.ComposerPillFill,
                            unfocusedContainerColor = ChatVisualPalette.ComposerPillFill,
                            focusedBorderColor = ChatVisualPalette.EmeraldPillBorder,
                            unfocusedBorderColor = ChatVisualPalette.ComposerPillBorder,
                            focusedTextColor = ChatVisualPalette.TextPrimary,
                            unfocusedTextColor = ChatVisualPalette.TextPrimary,
                            cursorColor = ChatVisualPalette.Emerald,
                        ),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                            imeAction = ImeAction.Send,
                        ),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                if (draft.isNotBlank() && !state.isThinking) {
                                    onSend(draft)
                                }
                            },
                        ),
                    )

                    val canSend = draft.isNotBlank() && !state.isThinking
                    IconButton(
                        onClick = { onSend(draft) },
                        enabled = canSend,
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(
                                if (canSend) ChatVisualPalette.Emerald else ChatVisualPalette.ComposerPillFill,
                            ),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send",
                            tint = if (canSend) ChatVisualPalette.EmeraldOnAccent else ChatVisualPalette.DimInk,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KevEmptyTimelineState(
    fleetCounts: KevFleetCounts,
    connected: Boolean,
    config: KevEndpointConfig,
    onOpenSettings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        KevEmeraldOrb(size = 56.dp, isAnimating = true)
        Spacer(Modifier.height(16.dp))
        Text(
            text = "Kev Fleet Supervisor",
            style = MaterialTheme.typography.titleMedium,
            color = ChatVisualPalette.TextPrimary,
        )
        Spacer(Modifier.height(6.dp))
        val subtitle = if (connected) {
            "${fleetCounts.totalCount} pane(s) visible · ${fleetCounts.workingCount} running · ${fleetCounts.blockedCount} blocked."
        } else {
            "Not connected to a Mac host yet. You can still inspect local status or configure an endpoint."
        }
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = ChatVisualPalette.MutedInk,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "Kev can summarize progress and stage actions, but never executes anything on your Mac until you tap Confirm.",
            style = MaterialTheme.typography.bodySmall,
            color = ChatVisualPalette.DimInk,
            textAlign = TextAlign.Center,
        )
        if (!config.isConfigured) {
            Spacer(Modifier.height(14.dp))
            OutlinedButton(
                onClick = onOpenSettings,
                border = BorderStroke(1.dp, ChatVisualPalette.EmeraldPillBorder),
            ) {
                Text(
                    text = "Configure LLM Endpoint (Optional)",
                    color = ChatVisualPalette.Emerald,
                )
            }
        }
    }
}

@Composable
private fun KevChatMessageRow(
    message: KevChatMessage,
    isSpeaking: Boolean,
    onSpeak: () -> Unit,
    onStopSpeaking: () -> Unit,
) {
    when (message.role) {
        KevRole.SYSTEM -> {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    color = ChatVisualPalette.ToolSurface,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, ChatVisualPalette.ToolBorder),
                ) {
                    Text(
                        text = message.text,
                        style = MaterialTheme.typography.labelSmall,
                        color = ChatVisualPalette.MutedInk,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    )
                }
            }
        }

        KevRole.USER -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                Surface(
                    color = ChatVisualPalette.UserBubbleFill,
                    shape = RoundedCornerShape(
                        topStart = 16.dp,
                        topEnd = 16.dp,
                        bottomStart = 16.dp,
                        bottomEnd = 4.dp,
                    ),
                    border = BorderStroke(1.dp, ChatVisualPalette.UserBubbleBorder),
                    modifier = Modifier.widthIn(max = 310.dp),
                ) {
                    SelectionContainer {
                        Text(
                            text = message.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = ChatVisualPalette.TextPrimary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                }
            }
        }

        KevRole.KEV -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start,
            ) {
                Surface(
                    color = if (message.isError) ChatVisualPalette.RosePillFill else ChatVisualPalette.SurfaceElevated,
                    shape = RoundedCornerShape(
                        topStart = 4.dp,
                        topEnd = 16.dp,
                        bottomStart = 16.dp,
                        bottomEnd = 16.dp,
                    ),
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (message.isError) ChatVisualPalette.RosePillBorder else ChatVisualPalette.EmeraldPillBorder,
                    ),
                    modifier = Modifier.widthIn(max = 328.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (message.isError) KevinColors.StatusError else ChatVisualPalette.Emerald,
                                        ),
                                )
                                Text(
                                    text = if (message.isError) "Kev · Error" else "Kev",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (message.isError) KevinColors.StatusError else ChatVisualPalette.Emerald,
                                )
                            }
                            IconButton(
                                onClick = { if (isSpeaking) onStopSpeaking() else onSpeak() },
                                modifier = Modifier.size(24.dp),
                            ) {
                                Icon(
                                    imageVector = if (isSpeaking) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                    contentDescription = if (isSpeaking) "Stop audio" else "Read reply aloud",
                                    tint = ChatVisualPalette.MutedInk,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                        SelectionContainer {
                            Text(
                                text = message.text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = ChatVisualPalette.TextPrimary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KevThinkingBubble() {
    val transition = rememberInfiniteTransition(label = "kev_thinking")
    val pulse by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 700, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "kev_thinking_alpha",
    )
    Surface(
        color = ChatVisualPalette.SurfaceElevated,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, ChatVisualPalette.EmeraldPillBorder),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .alpha(pulse)
                    .clip(CircleShape)
                    .background(ChatVisualPalette.Emerald),
            )
            Text(
                text = "Kev is checking your fleet…",
                style = MaterialTheme.typography.bodySmall,
                color = ChatVisualPalette.EmeraldPillInk,
            )
        }
    }
}

@Composable
private fun KevStagedActionCard(
    staged: KevStagedAction,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDestructive = staged.kind == KevStagedActionKind.STOP_AGENT
    val borderColor = if (isDestructive) ChatVisualPalette.RosePillBorder else ChatVisualPalette.AmberPillBorder
    val badgeFill = if (isDestructive) ChatVisualPalette.RosePillFill else ChatVisualPalette.AmberPillFill
    val badgeInk = if (isDestructive) KevinColors.StatusError else ChatVisualPalette.AmberInk

    Surface(
        color = ChatVisualPalette.ApprovalCardBackground,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.5.dp, borderColor),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = if (isDestructive) Icons.Rounded.WarningAmber else Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = badgeInk,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "CONFIRMATION REQUIRED",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = badgeInk,
                    )
                }
                Surface(
                    color = badgeFill,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, borderColor),
                ) {
                    Text(
                        text = stagedActionLabel(staged.kind),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = badgeInk,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 180.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Target: ${staged.targetAgentName}",
                        style = MaterialTheme.typography.titleSmall,
                        color = ChatVisualPalette.TextPrimary,
                    )
                    if (staged.reason.isNotBlank()) {
                        Text(
                            text = staged.reason,
                            style = MaterialTheme.typography.bodySmall,
                            color = ChatVisualPalette.MutedInk,
                        )
                    }
                }

                if (staged.payload.isNotBlank() || !staged.choiceKey.isNullOrBlank()) {
                    Surface(
                        color = ChatVisualPalette.TerminalBlockBackground,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, ChatVisualPalette.TerminalBlockBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (!staged.choiceKey.isNullOrBlank()) {
                                Text(
                                    text = "Choice: ${staged.choiceKey}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ChatVisualPalette.Emerald,
                                )
                            }
                            if (staged.payload.isNotBlank()) {
                                Text(
                                    text = staged.payload,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = ChatVisualPalette.TextPrimary,
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, ChatVisualPalette.ApprovalSecondaryBorder),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = ChatVisualPalette.ApprovalSecondaryFill,
                        contentColor = ChatVisualPalette.TextPrimary,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Cancel")
                }

                Button(
                    onClick = onConfirm,
                    modifier = Modifier.weight(1.4f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isDestructive) KevinColors.StatusError else ChatVisualPalette.Emerald,
                        contentColor = if (isDestructive) Color.White else ChatVisualPalette.EmeraldOnAccent,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Confirm & Execute",
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun KevDriveModeView(
    state: KevUiState,
    snapshot: KevWorldSnapshot,
    fleetCounts: KevFleetCounts,
    isSpeaking: Boolean,
    isListening: Boolean,
    speechError: String?,
    onDismissSpeechError: () -> Unit,
    onMicTap: () -> Unit,
    onStopSpeaking: () -> Unit,
    onConfirmStaged: () -> Unit,
    onCancelStaged: () -> Unit,
    onExitDriveMode: () -> Unit,
    onClearScope: () -> Unit = {},
    onOpenAgentChat: (String) -> Unit = {},
) {
    val context = LocalContext.current
    DisposableEffect(context) {
        val window = context.findHostActivity()?.window
        val hadKeepScreenOn =
            ((window?.attributes?.flags ?: 0) and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            if (!hadKeepScreenOn) {
                window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    BackHandler(enabled = true) {
        onExitDriveMode()
    }

    val latestKevReply = state.messages.lastOrNull { it.role == KevRole.KEV }?.text
    val transition = rememberInfiniteTransition(label = "drive_orb")
    val haloScale by transition.animateFloat(
        initialValue = 1.0f,
        targetValue = if (isSpeaking || isListening || state.isThinking) 1.24f else 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (isSpeaking || isListening) 650 else 1400,
                easing = FastOutSlowInEasing,
            ),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "drive_orb_scale",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF050507))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Top status bar + Exit button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        color = ChatVisualPalette.EmeraldPillFill,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, ChatVisualPalette.EmeraldPillBorder),
                    ) {
                        Text(
                            text = "DRIVE MODE",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = ChatVisualPalette.Emerald,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                    if (!snapshot.hostName.isNullOrBlank() && snapshot.connected) {
                        Text(
                            text = snapshot.hostName,
                            style = MaterialTheme.typography.labelMedium,
                            color = ChatVisualPalette.MutedInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "${fleetCounts.workingCount} active · ${fleetCounts.blockedCount} needs you",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = if (fleetCounts.blockedCount > 0) ChatVisualPalette.AmberInk else ChatVisualPalette.Emerald,
                )
            }

            OutlinedButton(
                onClick = onExitDriveMode,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, ChatVisualPalette.DividerLine),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = ChatVisualPalette.SurfaceElevated,
                    contentColor = ChatVisualPalette.TextPrimary,
                ),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("Exit Drive Mode")
            }
        }

        Spacer(Modifier.height(12.dp))

        if (!state.scopedSurfaceId.isNullOrBlank()) {
            KevScopedAgentChipBar(
                agentName = state.scopedAgentName ?: state.scopedSurfaceId,
                onOpenChat = { onOpenAgentChat(state.scopedSurfaceId) },
                onClearScope = onClearScope,
            )
            Spacer(Modifier.height(8.dp))
        }

        val banner = speechError ?: state.statusBanner
        if (!banner.isNullOrBlank()) {
            Surface(
                color = if (speechError != null) ChatVisualPalette.RosePillFill else ChatVisualPalette.AmberPillFill,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(
                    1.dp,
                    if (speechError != null) ChatVisualPalette.RosePillBorder else ChatVisualPalette.AmberPillBorder,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = speechError != null) { onDismissSpeechError() },
            ) {
                Text(
                    text = banner,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (speechError != null) KevinColors.StatusError else ChatVisualPalette.AmberInk,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
        }

        // Middle flexible content area so bottom Mic / Mute controls stay pinned on all screens
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Large readable reply card
            Surface(
                color = ChatVisualPalette.SurfaceElevated,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, ChatVisualPalette.DividerLine),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        state.isThinking -> {
                            Text(
                                text = "Checking your Mac fleet…",
                                style = MaterialTheme.typography.titleLarge.copy(fontSize = 22.sp),
                                color = ChatVisualPalette.Emerald,
                                textAlign = TextAlign.Center,
                            )
                        }
                        !latestKevReply.isNullOrBlank() -> {
                            Text(
                                text = latestKevReply,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontSize = 21.sp,
                                    lineHeight = 30.sp,
                                ),
                                color = ChatVisualPalette.TextPrimary,
                                textAlign = TextAlign.Start,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        else -> {
                            Text(
                                text = "Tap the orb below and ask Kev what's running, what's blocked, or to stage a reply.",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontSize = 20.sp,
                                    lineHeight = 28.sp,
                                ),
                                color = ChatVisualPalette.MutedInk,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }

            // Huge safety confirmation controls when an action is staged (bounded body so buttons stay visible)
            state.stagedAction?.let { staged ->
                val isDestructive = staged.kind == KevStagedActionKind.STOP_AGENT
                Surface(
                    color = ChatVisualPalette.ApprovalCardBackground,
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(
                        2.dp,
                        if (isDestructive) ChatVisualPalette.RosePillBorder else ChatVisualPalette.AmberPillBorder,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 110.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "${stagedActionLabel(staged.kind)} → ${staged.targetAgentName}",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = if (isDestructive) KevinColors.StatusError else ChatVisualPalette.AmberInk,
                            )
                            if (staged.payload.isNotBlank()) {
                                Text(
                                    text = staged.payload,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = ChatVisualPalette.TextPrimary,
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            OutlinedButton(
                                onClick = onCancelStaged,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 56.dp),
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.5.dp, ChatVisualPalette.ApprovalSecondaryBorder),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = ChatVisualPalette.ApprovalSecondaryFill,
                                    contentColor = ChatVisualPalette.TextPrimary,
                                ),
                            ) {
                                Text(
                                    text = "CANCEL",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                )
                            }
                            Button(
                                onClick = onConfirmStaged,
                                modifier = Modifier
                                    .weight(1.3f)
                                    .heightIn(min = 56.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isDestructive) KevinColors.StatusError else ChatVisualPalette.Emerald,
                                    contentColor = if (isDestructive) Color.White else ChatVisualPalette.EmeraldOnAccent,
                                ),
                            ) {
                                Text(
                                    text = "CONFIRM",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // Pinned bottom Drive Mode control dock (Mic orb + live status + Mute button)
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(if (state.stagedAction != null) 144.dp else 184.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(if (state.stagedAction != null) 120.dp else 154.dp)
                        .scale(haloScale)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    ChatVisualPalette.Emerald.copy(alpha = if (isSpeaking || isListening) 0.38f else 0.20f),
                                    Color.Transparent,
                                ),
                            ),
                        ),
                )
                Surface(
                    onClick = onMicTap,
                    enabled = !state.isThinking,
                    shape = CircleShape,
                    color = if (isListening) ChatVisualPalette.Emerald else ChatVisualPalette.EmeraldPillFill,
                    border = BorderStroke(2.5.dp, ChatVisualPalette.Emerald),
                    modifier = Modifier.size(if (state.stagedAction != null) 104.dp else 134.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = "Tap to speak to Kev",
                            tint = if (isListening) ChatVisualPalette.EmeraldOnAccent else ChatVisualPalette.Emerald,
                            modifier = Modifier.size(if (state.stagedAction != null) 42.dp else 54.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            Text(
                text = when {
                    isListening -> "Listening…"
                    isSpeaking -> "Speaking — tap orb to interrupt"
                    state.isThinking -> "Thinking…"
                    else -> "Tap orb to speak"
                },
                style = MaterialTheme.typography.titleSmall,
                color = if (isSpeaking || isListening) ChatVisualPalette.Emerald else ChatVisualPalette.MutedInk,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )

            if (isSpeaking) {
                Spacer(Modifier.height(6.dp))
                TextButton(onClick = onStopSpeaking) {
                    Icon(
                        imageVector = Icons.Rounded.Stop,
                        contentDescription = null,
                        tint = KevinColors.StatusError,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Mute Kev",
                        color = KevinColors.StatusError,
                    )
                }
            }
        }
    }
}

@Composable
private fun KevSettingsDialog(
    config: KevEndpointConfig,
    onSave: (KevEndpointConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    var provider by remember(config) { mutableStateOf(config.provider) }
    var baseUrl by remember(config) { mutableStateOf(config.baseUrl) }
    var model by remember(config) { mutableStateOf(config.model) }
    var apiKey by remember(config) { mutableStateOf(config.apiKey) }
    var speakInDrive by remember(config) { mutableStateOf(config.speakRepliesInDriveMode) }
    var speakInChat by remember(config) { mutableStateOf(config.speakRepliesInChat) }
    var speechRate by remember(config) { mutableFloatStateOf(config.speechRate.coerceIn(0.75f, 1.5f)) }
    var showApiKey by remember { mutableStateOf(false) }

    val knownDefaultUrls = remember {
        KevProviderKind.entries.map { defaultEndpointForProvider(it).first }.toSet()
    }
    val knownDefaultModels = remember {
        KevProviderKind.entries.map { defaultEndpointForProvider(it).second }.toSet()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = ChatVisualPalette.SurfaceElevated,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, ChatVisualPalette.DividerLine),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = "Kev Coordinator Settings",
                    style = MaterialTheme.typography.titleMedium,
                    color = ChatVisualPalette.TextPrimary,
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Provider",
                        style = MaterialTheme.typography.labelMedium,
                        color = ChatVisualPalette.MutedInk,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        KevProviderKind.entries.forEach { kind ->
                            val selected = provider == kind
                            Surface(
                                onClick = {
                                    provider = kind
                                    val (defaultUrl, defaultModel) = defaultEndpointForProvider(kind)
                                    if (baseUrl.isBlank() || baseUrl in knownDefaultUrls) {
                                        baseUrl = defaultUrl
                                    }
                                    if (model.isBlank() || model in knownDefaultModels) {
                                        model = defaultModel
                                    }
                                },
                                color = if (selected) ChatVisualPalette.EmeraldPillFill else ChatVisualPalette.Canvas,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) ChatVisualPalette.EmeraldPillBorder else ChatVisualPalette.DividerLine,
                                ),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = when (kind) {
                                        KevProviderKind.OPENAI_COMPATIBLE -> "OpenAI"
                                        KevProviderKind.ANTHROPIC -> "Anthropic"
                                        KevProviderKind.GEMINI -> "Gemini"
                                    },
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    ),
                                    color = if (selected) ChatVisualPalette.Emerald else ChatVisualPalette.TextPrimary,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 9.dp),
                                )
                            }
                        }
                    }
                    Text(
                        text = providerDisplayName(provider),
                        style = MaterialTheme.typography.labelSmall,
                        color = ChatVisualPalette.DimInk,
                    )
                }

                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ChatVisualPalette.EmeraldPillBorder,
                        unfocusedBorderColor = ChatVisualPalette.ComposerPillBorder,
                        focusedTextColor = ChatVisualPalette.TextPrimary,
                        unfocusedTextColor = ChatVisualPalette.TextPrimary,
                        focusedLabelColor = ChatVisualPalette.Emerald,
                        unfocusedLabelColor = ChatVisualPalette.MutedInk,
                        cursorColor = ChatVisualPalette.Emerald,
                    ),
                )

                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text("Model") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ChatVisualPalette.EmeraldPillBorder,
                        unfocusedBorderColor = ChatVisualPalette.ComposerPillBorder,
                        focusedTextColor = ChatVisualPalette.TextPrimary,
                        unfocusedTextColor = ChatVisualPalette.TextPrimary,
                        focusedLabelColor = ChatVisualPalette.Emerald,
                        unfocusedLabelColor = ChatVisualPalette.MutedInk,
                        cursorColor = ChatVisualPalette.Emerald,
                    ),
                )

                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API Key (optional for localhost / 100.x)") },
                    singleLine = true,
                    visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showApiKey = !showApiKey }) {
                            Icon(
                                imageVector = if (showApiKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (showApiKey) "Hide API key" else "Show API key",
                                tint = ChatVisualPalette.MutedInk,
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ChatVisualPalette.EmeraldPillBorder,
                        unfocusedBorderColor = ChatVisualPalette.ComposerPillBorder,
                        focusedTextColor = ChatVisualPalette.TextPrimary,
                        unfocusedTextColor = ChatVisualPalette.TextPrimary,
                        focusedLabelColor = ChatVisualPalette.Emerald,
                        unfocusedLabelColor = ChatVisualPalette.MutedInk,
                        cursorColor = ChatVisualPalette.Emerald,
                    ),
                )

                HorizontalDivider(color = ChatVisualPalette.DividerLine)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Speak replies in Drive Mode",
                            style = MaterialTheme.typography.bodyMedium,
                            color = ChatVisualPalette.TextPrimary,
                        )
                        Text(
                            text = "Read Kev responses aloud hands-free",
                            style = MaterialTheme.typography.bodySmall,
                            color = ChatVisualPalette.MutedInk,
                        )
                    }
                    Switch(
                        checked = speakInDrive,
                        onCheckedChange = { speakInDrive = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ChatVisualPalette.EmeraldOnAccent,
                            checkedTrackColor = ChatVisualPalette.Emerald,
                        ),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Speak replies in Chat",
                            style = MaterialTheme.typography.bodyMedium,
                            color = ChatVisualPalette.TextPrimary,
                        )
                        Text(
                            text = "Auto-play TTS in standard Kev chat",
                            style = MaterialTheme.typography.bodySmall,
                            color = ChatVisualPalette.MutedInk,
                        )
                    }
                    Switch(
                        checked = speakInChat,
                        onCheckedChange = { speakInChat = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ChatVisualPalette.EmeraldOnAccent,
                            checkedTrackColor = ChatVisualPalette.Emerald,
                        ),
                    )
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Voice speed",
                            style = MaterialTheme.typography.bodyMedium,
                            color = ChatVisualPalette.TextPrimary,
                        )
                        Text(
                            text = String.format(java.util.Locale.US, "%.2fx", speechRate),
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = ChatVisualPalette.Emerald,
                        )
                    }
                    Slider(
                        value = speechRate,
                        onValueChange = { speechRate = it },
                        valueRange = 0.75f..1.5f,
                        steps = 14,
                        colors = SliderDefaults.colors(
                            thumbColor = ChatVisualPalette.Emerald,
                            activeTrackColor = ChatVisualPalette.Emerald,
                            inactiveTrackColor = ChatVisualPalette.ToolBorder,
                        ),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel", color = ChatVisualPalette.MutedInk)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            onSave(
                                config.copy(
                                    provider = provider,
                                    baseUrl = baseUrl.trim(),
                                    model = model.trim(),
                                    apiKey = apiKey.trim(),
                                    speakRepliesInDriveMode = speakInDrive,
                                    speakRepliesInChat = speakInChat,
                                    speechRate = speechRate,
                                ),
                            )
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ChatVisualPalette.Emerald,
                            contentColor = ChatVisualPalette.EmeraldOnAccent,
                        ),
                    ) {
                        Text("Save", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun KevScopedAgentChipBar(
    agentName: String,
    onOpenChat: () -> Unit,
    onClearScope: () -> Unit,
) {
    Surface(
        color = ChatVisualPalette.EmeraldPillFill,
        border = BorderStroke(1.dp, ChatVisualPalette.EmeraldPillBorder),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Focused on $agentName",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = ChatVisualPalette.Emerald,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Surface(
                onClick = onOpenChat,
                color = ChatVisualPalette.SurfaceElevated,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, ChatVisualPalette.EmeraldPillBorder),
            ) {
                Text(
                    text = "Open Chat",
                    style = MaterialTheme.typography.labelSmall,
                    color = ChatVisualPalette.TextPrimary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            IconButton(
                onClick = onClearScope,
                modifier = Modifier.size(24.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Clear agent scope",
                    tint = ChatVisualPalette.MutedInk,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun KevEmeraldOrb(
    size: Dp,
    isAnimating: Boolean,
) {
    val pulse = if (isAnimating) {
        val transition = rememberInfiniteTransition(label = "kev_orb_pulse")
        val value by transition.animateFloat(
            initialValue = 0.88f,
            targetValue = 1.06f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "kev_orb_scale",
        )
        value
    } else {
        1f
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(size),
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .scale(pulse)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            ChatVisualPalette.Emerald.copy(alpha = 0.35f),
                            ChatVisualPalette.EmeraldPillFill,
                        ),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .size(size * 0.56f)
                .clip(CircleShape)
                .background(ChatVisualPalette.Emerald),
        )
    }
}
