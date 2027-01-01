package dev.kevin.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kevin.android.model.ActionQueueItem
import dev.kevin.android.model.ActionQueueKind
import dev.kevin.android.model.ChoiceStyle
import dev.kevin.android.model.PromptChoice
import dev.kevin.android.ssh.AgyProjectPermissionRule
import dev.kevin.android.ui.theme.ChatVisualPalette
import dev.kevin.android.ui.theme.KevinColors
import dev.kevin.android.viewmodel.DetailSurface

@Composable
fun QueueScreen(
    queue: List<ActionQueueItem>,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onEnrichPrompt: (String) -> Unit,
    onSubmitChoice: (String, PromptChoice) -> Unit,
    onOpenAgent: (String, DetailSurface) -> Unit,
    onDismissItem: (ActionQueueItem) -> Unit,
    onMarkAllRead: () -> Unit,
    onSendReply: (surfaceId: String, message: String) -> Unit = { _, _ -> },
    onPersistAgyRule: (surfaceId: String, cwd: String, rulesText: String, approveAfterSave: Boolean) -> Unit = { _, _, _, _ -> },
    onAmendCommandPrompt: (surfaceId: String, note: String) -> Unit = { _, _ -> },
) {
    var showTriageSheet by remember { mutableStateOf(false) }

    KevinPullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier
            .fillMaxSize()
            .background(KevinColors.Background),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Action Queue",
                                style = MaterialTheme.typography.titleLarge,
                                color = KevinColors.TextPrimary,
                            )
                            Text(
                                text = "Blocked prompts first, then unread errors & finished turns",
                                style = MaterialTheme.typography.bodySmall,
                                color = KevinColors.TextSecondary,
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (queue.any { it.kind != ActionQueueKind.BLOCKED }) {
                                TextButton(onClick = onMarkAllRead) {
                                    Icon(Icons.Default.DoneAll, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Read All")
                                }
                            }
                            RefreshHeaderButton(
                                isRefreshing = isRefreshing,
                                onClick = onRefresh,
                                contentDescription = "Refresh queue",
                            )
                        }
                    }

                    if (queue.isNotEmpty()) {
                        Surface(
                            onClick = { showTriageSheet = true },
                            color = KevinColors.Accent,
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text(
                                text = "Triage (${queue.size})",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
            }

        if (queue.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = KevinColors.Surface),
                    border = BorderStroke(1.dp, KevinColors.Border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = KevinColors.StatusWorking,
                            modifier = Modifier.size(36.dp),
                        )
                        Text(
                            text = "All caught up",
                            style = MaterialTheme.typography.titleMedium,
                            color = KevinColors.TextPrimary,
                        )
                        Text(
                            text = "No agents are blocked or waiting for review.",
                            style = MaterialTheme.typography.bodySmall,
                            color = KevinColors.TextSecondary,
                        )
                    }
                }
            }
        } else {
            items(queue, key = { it.agent.surfaceId }) { item ->
                if (item.kind == ActionQueueKind.BLOCKED) {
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
                        onRefreshPrompt = { onEnrichPrompt(item.agent.surfaceId) },
                        onDismiss = { onDismissItem(item) },
                        onPersistAgyRule = { rulesText, approve ->
                            onPersistAgyRule(item.agent.surfaceId, item.agent.cwd, rulesText, approve)
                        },
                        onAmendCommandPrompt = { note ->
                            onAmendCommandPrompt(item.agent.surfaceId, note)
                        },
                    )
                } else {
                    ReviewQueueCard(
                        item = item,
                        onOpenChat = { onOpenAgent(item.agent.surfaceId, DetailSurface.CHAT) },
                        onOpenTerminal = { onOpenAgent(item.agent.surfaceId, DetailSurface.TERMINAL) },
                        onDismiss = { onDismissItem(item) },
                    )
                }
            }
        }
    }
    }

    if (showTriageSheet) {
        ActionQueueTriageSheet(
            queue = queue,
            onEnrichPrompt = onEnrichPrompt,
            onSubmitChoice = onSubmitChoice,
            onSendReply = onSendReply,
            onOpenAgent = { sid, surface ->
                showTriageSheet = false
                onOpenAgent(sid, surface)
            },
            onDismissItem = onDismissItem,
            onClose = { showTriageSheet = false },
        )
    }
}

@Composable
fun NeedsYouInlineCard(
    item: ActionQueueItem,
    onSubmitChoice: (PromptChoice) -> Unit,
    onOpenChat: () -> Unit,
    onOpenTerminal: () -> Unit,
    onRefreshPrompt: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
    showOpenChatButton: Boolean = true,
    useChatTheme: Boolean = false,
    onPersistAgyRule: ((rulesText: String, approveAfterSave: Boolean) -> Unit)? = null,
    onAmendCommandPrompt: ((note: String) -> Unit)? = null,
) {
    val prompt = item.prompt
    var showPersistDialog by remember { mutableStateOf(false) }
    var showAmendDialog by remember { mutableStateOf(false) }
    val isAgyCommandApproval = remember(item.agent, prompt) {
        AgyProjectPermissionRule.isEligibleCommandApproval(item.agent, prompt)
    }
    val inferredRules = remember(prompt, isAgyCommandApproval) {
        if (!isAgyCommandApproval || prompt == null) null
        else AgyProjectPermissionRule.extractCommandFromPrompt(prompt)
            ?.let { AgyProjectPermissionRule.inferCommandRules(it) }
    }
    val cardContainer = if (useChatTheme) ChatVisualPalette.ApprovalCardBackground else KevinColors.SurfaceElevated
    val cardBorder = if (useChatTheme) ChatVisualPalette.ApprovalCardBorder else KevinColors.StatusNeedsYou.copy(alpha = 0.65f)
    val badgeFill = if (useChatTheme) ChatVisualPalette.AmberPillFill else KevinColors.StatusNeedsYou.copy(alpha = 0.16f)
    val badgeInk = if (useChatTheme) ChatVisualPalette.AmberInk else KevinColors.StatusNeedsYou
    val detailBg = if (useChatTheme) ChatVisualPalette.TerminalBlockBackground else KevinColors.CodeBackground
    val detailBorder = if (useChatTheme) ChatVisualPalette.TerminalBlockBorder else KevinColors.Border

    Card(
        colors = CardDefaults.cardColors(containerColor = cardContainer),
        border = BorderStroke(1.dp, cardBorder),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    color = badgeFill,
                    shape = RoundedCornerShape(6.dp),
                    border = if (useChatTheme) BorderStroke(1.dp, ChatVisualPalette.AmberPillBorder) else null,
                ) {
                    Text(
                        text = "WAITING FOR INPUT",
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeInk,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                }
                Text(
                    text = item.agent.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = KevinColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (onRefreshPrompt != null) {
                    IconButton(onClick = onRefreshPrompt, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = "Refresh prompt",
                            tint = KevinColors.TextSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                if (onDismiss != null) {
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Dismiss",
                            tint = KevinColors.TextSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            if (item.isEnriching && prompt == null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = badgeInk,
                    )
                    Text(
                        text = "Reading live terminal prompt…",
                        style = MaterialTheme.typography.bodySmall,
                        color = KevinColors.TextSecondary,
                    )
                }
            } else if (prompt != null) {
                Text(
                    text = prompt.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = KevinColors.TextPrimary,
                )
                Surface(
                    color = detailBg,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, detailBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 160.dp),
                ) {
                    Text(
                        text = prompt.detailText,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = if (prompt.isMonospacedDetail) FontFamily.Monospace else FontFamily.Default,
                        ),
                        color = KevinColors.TextPrimary,
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(10.dp),
                    )
                }

                if (prompt.choices.isNotEmpty() && prompt.requiresTerminalReason == null) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        prompt.choices.take(4).forEach { choice ->
                            ChoiceButton(
                                choice = choice,
                                useChatTheme = useChatTheme,
                                onClick = { onSubmitChoice(choice) },
                            )
                        }
                    }
                    if (isAgyCommandApproval && (onPersistAgyRule != null || onAmendCommandPrompt != null)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (onPersistAgyRule != null && item.agent.cwd.isNotBlank()) {
                                OutlinedButton(
                                    onClick = { showPersistDialog = true },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        if (useChatTheme) ChatVisualPalette.EmeraldPillBorder else KevinColors.Accent.copy(alpha = 0.5f),
                                    ),
                                ) {
                                    Icon(
                                        Icons.Default.Security,
                                        contentDescription = null,
                                        tint = if (useChatTheme) ChatVisualPalette.EmeraldPillInk else KevinColors.Accent,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = "Persist to project…",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (useChatTheme) ChatVisualPalette.EmeraldPillInk else KevinColors.Accent,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (onAmendCommandPrompt != null) {
                                OutlinedButton(
                                    onClick = { showAmendDialog = true },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        if (useChatTheme) ChatVisualPalette.ApprovalSecondaryBorder else KevinColors.Border,
                                    ),
                                ) {
                                    Icon(
                                        Icons.Default.Edit,
                                        contentDescription = null,
                                        tint = KevinColors.TextPrimary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = "Amend",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = KevinColors.TextPrimary,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                } else if (!prompt.requiresTerminalReason.isNullOrBlank()) {
                    Text(
                        text = prompt.requiresTerminalReason,
                        style = MaterialTheme.typography.bodySmall,
                        color = KevinColors.TextSecondary,
                    )
                }
            } else if (!item.agent.summary?.text.isNullOrBlank()) {
                Text(
                    text = item.agent.summary!!.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = KevinColors.TextSecondary,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (showOpenChatButton) {
                    OutlinedButton(
                        onClick = onOpenChat,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 6.dp),
                    ) {
                        Text("Open Chat", style = MaterialTheme.typography.labelMedium)
                    }
                }
                OutlinedButton(
                    onClick = onOpenTerminal,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 6.dp),
                    border = if (useChatTheme) BorderStroke(1.dp, ChatVisualPalette.ApprovalSecondaryBorder) else ButtonDefaults.outlinedButtonBorder(enabled = true),
                ) {
                    Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Terminal", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }

    if (showPersistDialog && onPersistAgyRule != null) {
        AgyPersistRuleDialog(
            projectCwd = item.agent.cwd,
            inference = inferredRules,
            onSave = { rulesText, approveAfterSave ->
                showPersistDialog = false
                onPersistAgyRule(rulesText, approveAfterSave)
            },
            onDismiss = { showPersistDialog = false },
        )
    }

    if (showAmendDialog && onAmendCommandPrompt != null) {
        CommandAmendNoteDialog(
            agentName = item.agent.displayName,
            onSubmit = { note ->
                showAmendDialog = false
                onAmendCommandPrompt(note)
            },
            onDismiss = { showAmendDialog = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgyPersistRuleDialog(
    projectCwd: String,
    inference: AgyProjectPermissionRule.Inference?,
    onSave: (rulesText: String, approveAfterSave: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val suggestions = inference?.allSuggestions.orEmpty()
    var ruleText by remember(inference) {
        mutableStateOf(inference?.primary?.displayRuleText.orEmpty())
    }
    val validRules = remember(ruleText) { AgyProjectPermissionRule.normalizeEditedRules(ruleText) }
    val folderLabel = remember(projectCwd) { projectCwd.trimEnd('/').substringAfterLast('/').ifBlank { projectCwd } }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = KevinColors.SurfaceElevated,
        title = {
            Text(
                text = "Persist to $folderLabel",
                style = MaterialTheme.typography.titleMedium,
                color = KevinColors.TextPrimary,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Saves an allow rule to ~/.gemini/config/projects/ so recurring commands stop prompting.",
                    style = MaterialTheme.typography.bodySmall,
                    color = KevinColors.TextSecondary,
                )
                if (suggestions.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        suggestions.forEach { suggestion ->
                            FilterChip(
                                selected = ruleText.trim() == suggestion.displayRuleText,
                                onClick = { ruleText = suggestion.displayRuleText },
                                label = {
                                    Text(
                                        text = suggestion.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = ruleText,
                    onValueChange = { ruleText = it },
                    label = { Text("Permission rule (one per line)") },
                    placeholder = { Text("command(make test)") },
                    minLines = 2,
                    maxLines = 4,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (ruleText.isNotBlank() && validRules.isEmpty()) {
                    Text(
                        text = "Truncated rules containing … or ⋯ cannot be saved. Edit to a clean command prefix.",
                        style = MaterialTheme.typography.labelSmall,
                        color = KevinColors.StatusError,
                    )
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(
                    enabled = validRules.isNotEmpty(),
                    onClick = { onSave(ruleText, false) },
                ) {
                    Text("Save Only")
                }
                Button(
                    enabled = validRules.isNotEmpty(),
                    onClick = { onSave(ruleText, true) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ChatVisualPalette.Emerald,
                        contentColor = ChatVisualPalette.EmeraldOnAccent,
                    ),
                ) {
                    Text("Save & Approve")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CommandAmendNoteDialog(
    agentName: String,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var note by remember { mutableStateOf("") }
    val quickNotes = remember {
        listOf(
            "Run with --dry-run first",
            "Show diff before applying",
            "Skip slow tests for now",
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = KevinColors.SurfaceElevated,
        title = {
            Text(
                text = "Amend & Approve",
                style = MaterialTheme.typography.titleMedium,
                color = KevinColors.TextPrimary,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Approves this command in $agentName and attaches your instruction via Tab.",
                    style = MaterialTheme.typography.bodySmall,
                    color = KevinColors.TextSecondary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    quickNotes.forEach { preset ->
                        FilterChip(
                            selected = note == preset,
                            onClick = { note = preset },
                            label = { Text(preset, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Instruction for agent") },
                    placeholder = { Text("e.g. Run with --dry-run first") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                enabled = note.trim().isNotEmpty(),
                onClick = { onSubmit(note.trim()) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = ChatVisualPalette.Emerald,
                    contentColor = ChatVisualPalette.EmeraldOnAccent,
                ),
            ) {
                Text("Approve with Note")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun ChoiceButton(
    choice: PromptChoice,
    useChatTheme: Boolean = false,
    onClick: () -> Unit,
) {
    val container = if (useChatTheme) {
        when (choice.style) {
            ChoiceStyle.APPROVE -> ChatVisualPalette.Emerald
            ChoiceStyle.APPROVE_PERSISTENT -> ChatVisualPalette.EmeraldPillFill
            ChoiceStyle.DECLINE -> ChatVisualPalette.RosePillFill
            ChoiceStyle.OPTION -> ChatVisualPalette.ApprovalSecondaryFill
        }
    } else {
        when (choice.style) {
            ChoiceStyle.APPROVE -> KevinColors.StatusWorking
            ChoiceStyle.APPROVE_PERSISTENT -> KevinColors.StatusReview
            ChoiceStyle.DECLINE -> KevinColors.StatusError.copy(alpha = 0.85f)
            ChoiceStyle.OPTION -> KevinColors.SurfaceHighlight
        }
    }
    val content = if (useChatTheme) {
        when (choice.style) {
            ChoiceStyle.APPROVE -> ChatVisualPalette.EmeraldOnAccent
            ChoiceStyle.APPROVE_PERSISTENT -> ChatVisualPalette.EmeraldPillInk
            ChoiceStyle.DECLINE -> ChatVisualPalette.DiffRemovedInk
            ChoiceStyle.OPTION -> ChatVisualPalette.TextPrimary
        }
    } else {
        when (choice.style) {
            ChoiceStyle.APPROVE -> KevinColors.Background
            ChoiceStyle.APPROVE_PERSISTENT -> KevinColors.Background
            ChoiceStyle.DECLINE -> KevinColors.TextPrimary
            ChoiceStyle.OPTION -> KevinColors.TextPrimary
        }
    }
    val border = if (useChatTheme) {
        when (choice.style) {
            ChoiceStyle.APPROVE -> null
            ChoiceStyle.APPROVE_PERSISTENT -> BorderStroke(1.dp, ChatVisualPalette.EmeraldPillBorder)
            ChoiceStyle.DECLINE -> BorderStroke(1.dp, ChatVisualPalette.RosePillBorder)
            ChoiceStyle.OPTION -> BorderStroke(1.dp, ChatVisualPalette.ApprovalSecondaryBorder)
        }
    } else {
        null
    }
    val displayLabel = if (choice.key.length == 1) "${choice.key}. ${choice.label}" else choice.label

    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = content),
        border = border,
        shape = RoundedCornerShape(8.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = displayLabel,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (choice.badge != null) {
                Spacer(Modifier.width(8.dp))
                Surface(
                    color = if (useChatTheme && choice.style != ChoiceStyle.APPROVE) {
                        Color.Black.copy(alpha = 0.25f)
                    } else {
                        KevinColors.Background.copy(alpha = 0.25f)
                    },
                    shape = RoundedCornerShape(4.dp),
                ) {
                    Text(
                        text = choice.badge,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ReviewQueueCard(
    item: ActionQueueItem,
    onOpenChat: () -> Unit,
    onOpenTerminal: () -> Unit,
    onDismiss: () -> Unit,
) {
    val accent = if (item.kind == ActionQueueKind.ERROR) KevinColors.StatusError else KevinColors.StatusReview
    Card(
        colors = CardDefaults.cardColors(containerColor = KevinColors.Surface),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    color = accent.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(6.dp),
                ) {
                    Text(
                        text = item.kind.label.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                }
                Text(
                    text = item.agent.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = KevinColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = formatRelativeTime(item.sortTimestampMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = KevinColors.TextMuted,
                )
            }

            item.agent.summary?.text?.takeIf { it.isNotBlank() }?.let { text ->
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    color = KevinColors.TextSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onOpenChat,
                    colors = ButtonDefaults.buttonColors(containerColor = KevinColors.SurfaceHighlight),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 6.dp),
                ) {
                    Text("Review Chat", style = MaterialTheme.typography.labelMedium, color = KevinColors.TextPrimary)
                }
                OutlinedButton(
                    onClick = onOpenTerminal,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text("Term", style = MaterialTheme.typography.labelMedium)
                }
                TextButton(onClick = onDismiss) {
                    Text("Dismiss", color = KevinColors.TextMuted)
                }
            }
        }
    }
}
