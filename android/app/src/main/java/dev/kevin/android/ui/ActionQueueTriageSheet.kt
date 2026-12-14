package dev.kevin.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.kevin.android.model.ActionQueueItem
import dev.kevin.android.model.ActionQueueKind
import dev.kevin.android.model.ChoiceStyle
import dev.kevin.android.model.PromptChoice
import dev.kevin.android.ui.theme.KevinColors
import dev.kevin.android.viewmodel.DetailSurface

@Composable
fun ActionQueueTriageSheet(
    queue: List<ActionQueueItem>,
    onEnrichPrompt: (String) -> Unit,
    onSubmitChoice: (String, PromptChoice) -> Unit,
    onSendReply: (String, String) -> Unit,
    onOpenAgent: (String, DetailSurface) -> Unit,
    onDismissItem: (ActionQueueItem) -> Unit,
    onClose: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    var currentIndex by remember { mutableIntStateOf(0) }

    LaunchedEffect(queue.size) {
        currentIndex = if (queue.isEmpty()) 0 else currentIndex.coerceIn(0, queue.lastIndex)
    }

    val safeIndex = if (queue.isEmpty()) 0 else currentIndex.coerceIn(0, queue.lastIndex)
    val currentItem = queue.getOrNull(safeIndex)
    var replyDraft by remember(currentItem?.agent?.surfaceId) { mutableStateOf("") }

    LaunchedEffect(
        currentItem?.agent?.surfaceId,
        currentItem?.kind,
        currentItem?.prompt,
        currentItem?.isEnriching,
    ) {
        val item = currentItem ?: return@LaunchedEffect
        if (item.kind == ActionQueueKind.BLOCKED && item.prompt == null && !item.isEnriching) {
            onEnrichPrompt(item.agent.surfaceId)
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = KevinColors.Background,
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Top bar + queue position indicator
                Surface(color = KevinColors.Surface) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = { currentIndex = (safeIndex - 1).coerceAtLeast(0) },
                                enabled = queue.isNotEmpty() && safeIndex > 0,
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                    contentDescription = "Previous item",
                                    tint = if (queue.isNotEmpty() && safeIndex > 0) {
                                        KevinColors.TextPrimary
                                    } else {
                                        KevinColors.TextMuted.copy(alpha = 0.4f)
                                    },
                                )
                            }
                            IconButton(
                                onClick = { currentIndex = (safeIndex + 1).coerceAtMost(queue.lastIndex) },
                                enabled = queue.isNotEmpty() && safeIndex < queue.lastIndex,
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = "Next item",
                                    tint = if (queue.isNotEmpty() && safeIndex < queue.lastIndex) {
                                        KevinColors.TextPrimary
                                    } else {
                                        KevinColors.TextMuted.copy(alpha = 0.4f)
                                    },
                                )
                            }

                            Text(
                                text = if (queue.isEmpty()) "Triage" else "Triage ${safeIndex + 1} of ${queue.size}",
                                style = MaterialTheme.typography.titleMedium,
                                color = KevinColors.TextPrimary,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )

                            IconButton(onClick = onClose) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Close triage",
                                    tint = KevinColors.TextSecondary,
                                )
                            }
                        }

                        if (queue.isNotEmpty()) {
                            LinearProgressIndicator(
                                progress = { (safeIndex + 1).toFloat() / queue.size.toFloat() },
                                color = KevinColors.Accent,
                                trackColor = KevinColors.SurfaceHighlight,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.dp),
                            )
                        } else {
                            HorizontalDivider(color = KevinColors.Border)
                        }
                    }
                }

                if (currentItem == null) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = KevinColors.StatusWorking,
                                modifier = Modifier.size(48.dp),
                            )
                            Text(
                                text = "All caught up!",
                                style = MaterialTheme.typography.titleLarge,
                                color = KevinColors.TextPrimary,
                            )
                            Text(
                                text = "Every pending prompt and unread agent update has been triaged.",
                                style = MaterialTheme.typography.bodySmall,
                                color = KevinColors.TextSecondary,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(4.dp))
                            Button(
                                onClick = onClose,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = KevinColors.Accent,
                                    contentColor = Color.White,
                                ),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 10.dp),
                            ) {
                                Text("Done", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                } else {
                    val prompt = currentItem.prompt
                    val statusLabel = when (currentItem.kind) {
                        ActionQueueKind.BLOCKED -> "WAITING FOR INPUT"
                        ActionQueueKind.ERROR -> "ERROR"
                        ActionQueueKind.DONE -> "DONE"
                    }
                    val statusTint = when (currentItem.kind) {
                        ActionQueueKind.BLOCKED -> KevinColors.StatusNeedsYou
                        ActionQueueKind.ERROR -> KevinColors.StatusError
                        ActionQueueKind.DONE -> KevinColors.StatusReview
                    }
                    val subtitle = buildList {
                        currentItem.agent.repoName?.takeIf { it.isNotBlank() }?.let { add(it) }
                        currentItem.agent.shortCwd.takeIf { it.isNotBlank() }?.let { add(it) }
                    }.distinct().joinToString(" · ").ifBlank { currentItem.agent.hostName }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .imePadding()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        // Agent header card
                        Card(
                            colors = CardDefaults.cardColors(containerColor = KevinColors.Surface),
                            border = BorderStroke(1.dp, statusTint.copy(alpha = 0.45f)),
                            shape = RoundedCornerShape(12.dp),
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
                                        color = statusTint.copy(alpha = 0.16f),
                                        shape = RoundedCornerShape(6.dp),
                                    ) {
                                        Text(
                                            text = statusLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = statusTint,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                        )
                                    }
                                    if (!currentItem.agent.agentSource.isNullOrBlank()) {
                                        Surface(
                                            color = KevinColors.SurfaceHighlight,
                                            shape = RoundedCornerShape(6.dp),
                                        ) {
                                            Text(
                                                text = currentItem.agent.agentSource,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = KevinColors.TextSecondary,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                            )
                                        }
                                    }
                                    Spacer(Modifier.weight(1f))
                                    Text(
                                        text = formatRelativeTime(currentItem.sortTimestampMs),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = KevinColors.TextMuted,
                                    )
                                }

                                Text(
                                    text = currentItem.agent.displayName,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = KevinColors.TextPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = KevinColors.TextSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        // Live prompt / summary box
                        val detailText = when {
                            prompt != null -> prompt.detailText.ifBlank { prompt.title }
                            else -> currentItem.agent.summary?.text.orEmpty()
                        }

                        Surface(
                            color = KevinColors.CodeBackground,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, KevinColors.Border),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        if (currentItem.isEnriching) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(14.dp),
                                                strokeWidth = 2.dp,
                                                color = statusTint,
                                            )
                                        }
                                        Text(
                                            text = when {
                                                prompt != null && prompt.title.isNotBlank() -> prompt.title
                                                currentItem.isEnriching -> "Reading live terminal prompt…"
                                                currentItem.kind == ActionQueueKind.ERROR -> "Latest Error"
                                                else -> "Latest Summary"
                                            },
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = KevinColors.TextPrimary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (detailText.isNotBlank()) {
                                        CompactCopyChip(textToCopy = detailText)
                                    }
                                }

                                if (detailText.isNotBlank()) {
                                    SelectionContainer {
                                        Text(
                                            text = detailText,
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontFamily = if (prompt?.isMonospacedDetail == true) {
                                                    FontFamily.Monospace
                                                } else {
                                                    FontFamily.Default
                                                },
                                            ),
                                            color = KevinColors.TextPrimary,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(max = 220.dp)
                                                .verticalScroll(rememberScrollState()),
                                        )
                                    }
                                } else if (!currentItem.isEnriching) {
                                    Text(
                                        text = "No prompt details captured yet. Open Chat or Terminal to inspect.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = KevinColors.TextMuted,
                                    )
                                }
                            }
                        }

                        // Interactive PromptChoice buttons
                        if (prompt != null) {
                            if (prompt.choices.isNotEmpty() && prompt.requiresTerminalReason == null) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    prompt.choices.forEach { choice ->
                                        TriageChoiceButton(
                                            choice = choice,
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onSubmitChoice(currentItem.agent.surfaceId, choice)
                                            },
                                        )
                                    }
                                }
                            } else if (!prompt.requiresTerminalReason.isNullOrBlank()) {
                                Surface(
                                    color = KevinColors.SurfaceElevated,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, KevinColors.Border),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = prompt.requiresTerminalReason,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = KevinColors.TextSecondary,
                                        modifier = Modifier.padding(10.dp),
                                    )
                                }
                            }
                        }

                        // Quick reply text field + Send button
                        val submitReply = {
                            val trimmed = replyDraft.trim()
                            if (trimmed.isNotEmpty()) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSendReply(currentItem.agent.surfaceId, trimmed)
                                replyDraft = ""
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = replyDraft,
                                onValueChange = { replyDraft = it },
                                placeholder = {
                                    Text(
                                        text = "Send quick reply to ${currentItem.agent.displayName}...",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = KevinColors.TextMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                maxLines = 4,
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.Sentences,
                                    imeAction = ImeAction.Send,
                                ),
                                keyboardActions = KeyboardActions(onSend = { submitReply() }),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = KevinColors.Accent,
                                    unfocusedBorderColor = KevinColors.Border,
                                    focusedContainerColor = KevinColors.Surface,
                                    unfocusedContainerColor = KevinColors.Surface,
                                    focusedTextColor = KevinColors.TextPrimary,
                                    unfocusedTextColor = KevinColors.TextPrimary,
                                    cursorColor = KevinColors.Accent,
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f),
                            )
                            val canSend = replyDraft.isNotBlank()
                            IconButton(
                                onClick = submitReply,
                                enabled = canSend,
                                colors = IconButtonDefaults.iconButtonColors(
                                    containerColor = if (canSend) KevinColors.Accent else KevinColors.SurfaceHighlight,
                                    contentColor = if (canSend) Color.White else KevinColors.TextMuted,
                                    disabledContainerColor = KevinColors.SurfaceHighlight,
                                    disabledContentColor = KevinColors.TextMuted,
                                ),
                                modifier = Modifier.size(44.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Send,
                                    contentDescription = "Send quick reply",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }

                        // Bottom action row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedButton(
                                onClick = {
                                    onOpenAgent(currentItem.agent.surfaceId, DetailSurface.CHAT)
                                },
                                border = BorderStroke(1.dp, KevinColors.Border),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ChatBubbleOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "Open Chat",
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    onOpenAgent(currentItem.agent.surfaceId, DetailSurface.TERMINAL)
                                },
                                border = BorderStroke(1.dp, KevinColors.Border),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Terminal,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "Terminal",
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            TextButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onDismissItem(currentItem)
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    text = if (currentItem.kind == ActionQueueKind.BLOCKED) "Dismiss" else "Mark Read",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = KevinColors.TextSecondary,
                                    maxLines = 1,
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
private fun TriageChoiceButton(
    choice: PromptChoice,
    onClick: () -> Unit,
) {
    when (choice.style) {
        ChoiceStyle.APPROVE -> {
            Button(
                onClick = onClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = KevinColors.Accent,
                    contentColor = Color.White,
                ),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                TriageChoiceContent(
                    choice = choice,
                    badgeContainer = Color.Black.copy(alpha = 0.22f),
                    badgeContent = Color.White,
                )
            }
        }

        ChoiceStyle.APPROVE_PERSISTENT -> {
            OutlinedButton(
                onClick = onClick,
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = KevinColors.StatusReview.copy(alpha = 0.14f),
                    contentColor = KevinColors.StatusReview,
                ),
                border = BorderStroke(1.dp, KevinColors.StatusReview.copy(alpha = 0.65f)),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                TriageChoiceContent(
                    choice = choice,
                    badgeContainer = KevinColors.StatusReview.copy(alpha = 0.2f),
                    badgeContent = KevinColors.StatusReview,
                )
            }
        }

        ChoiceStyle.DECLINE -> {
            OutlinedButton(
                onClick = onClick,
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = KevinColors.StatusError.copy(alpha = 0.08f),
                    contentColor = KevinColors.StatusError,
                ),
                border = BorderStroke(1.dp, KevinColors.StatusError.copy(alpha = 0.7f)),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                TriageChoiceContent(
                    choice = choice,
                    badgeContainer = KevinColors.StatusError.copy(alpha = 0.18f),
                    badgeContent = KevinColors.StatusError,
                )
            }
        }

        ChoiceStyle.OPTION -> {
            OutlinedButton(
                onClick = onClick,
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = KevinColors.SurfaceElevated,
                    contentColor = KevinColors.TextPrimary,
                ),
                border = BorderStroke(1.dp, KevinColors.Border),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                TriageChoiceContent(
                    choice = choice,
                    badgeContainer = KevinColors.SurfaceHighlight,
                    badgeContent = KevinColors.TextSecondary,
                )
            }
        }
    }
}

@Composable
private fun TriageChoiceContent(
    choice: PromptChoice,
    badgeContainer: Color,
    badgeContent: Color,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val displayLabel = if (choice.key.length == 1) "${choice.key}. ${choice.label}" else choice.label
        Text(
            text = displayLabel,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!choice.badge.isNullOrBlank()) {
            Spacer(Modifier.width(8.dp))
            Surface(
                color = badgeContainer,
                shape = RoundedCornerShape(4.dp),
            ) {
                Text(
                    text = choice.badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeContent,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}
