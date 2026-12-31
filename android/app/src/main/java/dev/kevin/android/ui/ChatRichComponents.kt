package dev.kevin.android.ui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Base64
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.kevin.android.model.ChatImageRef
import dev.kevin.android.model.InlineEditDiff
import dev.kevin.android.model.InteractiveQuestion
import dev.kevin.android.model.InteractiveQuestionOption
import dev.kevin.android.model.QuestionWizardState
import dev.kevin.android.ui.theme.ChatVisualPalette
import dev.kevin.android.ui.theme.KevinColors

private const val DIFF_COLLAPSED_LINE_LIMIT = 24
private const val IMAGE_MAX_ZOOM = 8f
private const val IMAGE_DOUBLE_TAP_ZOOM = 3f

/**
 * Creates a private cached JPEG target and FileProvider URI for Android's TakePicture camera flow
 * (no runtime CAMERA permission required).
 */
internal fun createTempCameraPhoto(context: Context): Pair<File, Uri> {
    val dir = File(context.cacheDir, "camera").apply { mkdirs() }
    val photoFile = File(dir, "photo_${System.currentTimeMillis()}.jpg")
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", photoFile)
    return photoFile to uri
}

/**
 * Interactive multi-choice card for `AskUserQuestion` and `ask_question` tool invocations.
 *
 * - Single-question prompts keep the instant 1-tap option card flow.
 * - Multi-question prompts (2+ questions) render a 1-by-1 wizard stepper (`1 / N`, Back/Next,
 *   step progress pills, and a Review & Submit summary card) so long questionnaires stay compact
 *   on mobile, while still supporting the full-screen expandable drawer.
 */
@Composable
fun AskUserQuestionCard(
    questions: List<InteractiveQuestion>,
    isLatest: Boolean,
    answeredLabels: Set<String>,
    onSelectOption: (question: InteractiveQuestion, option: InteractiveQuestionOption) -> Unit,
    onSubmitWizard: (questions: List<InteractiveQuestion>, selections: Map<Int, Set<Int>>) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    if (questions.isEmpty()) return
    val haptic = LocalHapticFeedback.current
    var expandedQuestion by remember { mutableStateOf<InteractiveQuestion?>(null) }

    if (QuestionWizardState.isWizardMode(questions)) {
        var wizardState by remember(questions) { mutableStateOf(QuestionWizardState()) }
        val total = questions.size
        val answeredCount = wizardState.answeredQuestionCount(total)
        val hasAnyRemoteAnswer = answeredLabels.isNotEmpty()
        val safeStep = wizardState.currentStep.coerceIn(0, total - 1)
        val activeQuestion = questions[safeStep]

        Surface(
            color = ChatVisualPalette.ApprovalCardBackground,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(
                1.dp,
                if (isLatest) ChatVisualPalette.EmeraldPillBorder else ChatVisualPalette.ApprovalCardBorder,
            ),
            modifier = modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Wizard progress header: step pill + clickable dots + expand button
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
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(14.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(if (isLatest) ChatVisualPalette.Emerald else ChatVisualPalette.AmberInk),
                        )
                        Surface(
                            color = ChatVisualPalette.EmeraldPillFill,
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, ChatVisualPalette.EmeraldPillBorder),
                        ) {
                            Text(
                                text = if (wizardState.showReview) "REVIEW · $answeredCount/$total" else "${safeStep + 1} / $total",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = ChatVisualPalette.EmeraldPillInk,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                        if (!wizardState.showReview) {
                            Text(
                                text = (activeQuestion.header ?: "QUESTION").uppercase(),
                                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.6.sp),
                                color = if (isLatest) ChatVisualPalette.EmeraldPillInk else ChatVisualPalette.AmberInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (!wizardState.showReview) {
                        IconButton(
                            onClick = { expandedQuestion = activeQuestion },
                            modifier = Modifier.size(26.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.OpenInFull,
                                contentDescription = "Expand question full screen",
                                tint = ChatVisualPalette.MutedInk,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }

                // Step progress dots (tap any dot to jump directly to that question)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    questions.forEachIndexed { idx, _ ->
                        val isCurrent = !wizardState.showReview && idx == safeStep
                        val isDone = wizardState.selectedOptionsFor(idx).isNotEmpty()
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(4.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    when {
                                        isCurrent -> ChatVisualPalette.Emerald
                                        isDone -> ChatVisualPalette.Emerald.copy(alpha = 0.55f)
                                        else -> ChatVisualPalette.ApprovalSecondaryBorder
                                    },
                                )
                                .clickable {
                                    wizardState = QuestionWizardState.jumpToStep(wizardState, idx, total)
                                },
                        )
                    }
                }

                if (wizardState.showReview) {
                    Text(
                        text = "Review answers before submitting",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = ChatVisualPalette.TextPrimary,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        questions.forEachIndexed { idx, q ->
                            val chosenSet = wizardState.selectedOptionsFor(idx)
                            val chosenText = q.options
                                .filter { it.index in chosenSet }
                                .joinToString(", ") { it.label }
                                .ifBlank { "Skipped" }
                            Surface(
                                color = ChatVisualPalette.ApprovalOptionSurface,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (chosenSet.isNotEmpty()) ChatVisualPalette.EmeraldPillBorder else ChatVisualPalette.ApprovalSecondaryBorder,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        wizardState = QuestionWizardState.jumpToStep(wizardState, idx, total)
                                    },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = "${idx + 1}.",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                        color = ChatVisualPalette.EmeraldPillInk,
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = q.header ?: q.prompt,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ChatVisualPalette.MutedInk,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = chosenText,
                                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                            color = if (chosenSet.isNotEmpty()) ChatVisualPalette.TextPrimary else ChatVisualPalette.DimInk,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Text(
                                        text = "Edit",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ChatVisualPalette.Emerald,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Text(
                        text = activeQuestion.prompt,
                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                        color = ChatVisualPalette.TextPrimary,
                        softWrap = true,
                    )
                    if (activeQuestion.multiSelect) {
                        Text(
                            text = "Select one or more, then tap Next",
                            style = MaterialTheme.typography.labelSmall,
                            color = ChatVisualPalette.DimInk,
                        )
                    }
                    val stepSelections = wizardState.selectedOptionsFor(safeStep)
                    if (activeQuestion.options.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            activeQuestion.options.forEach { option ->
                                val isSelected = option.index in stepSelections ||
                                    option.label in answeredLabels ||
                                    "${option.index}. ${option.label}" in answeredLabels
                                Surface(
                                    color = if (isSelected) ChatVisualPalette.EmeraldPillFill else ChatVisualPalette.ApprovalOptionSurface,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        if (isSelected) ChatVisualPalette.Emerald else ChatVisualPalette.ApprovalSecondaryBorder,
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(enabled = isLatest) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            wizardState = QuestionWizardState.selectOption(
                                                state = wizardState,
                                                questions = questions,
                                                questionIndex = safeStep,
                                                optionIndex = option.index,
                                            )
                                        },
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.Top,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = "${option.index}.",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.SemiBold,
                                            ),
                                            color = if (isSelected) ChatVisualPalette.Emerald else ChatVisualPalette.EmeraldPillInk,
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Text(
                                                text = option.label,
                                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                                color = if (isLatest || isSelected) ChatVisualPalette.TextPrimary else ChatVisualPalette.MutedInk,
                                            )
                                            if (!option.description.isNullOrBlank()) {
                                                Text(
                                                    text = option.description,
                                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                                                    color = ChatVisualPalette.DimInk,
                                                )
                                            }
                                        }
                                        if (isSelected) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = "Selected",
                                                tint = ChatVisualPalette.Emerald,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Footer navigation + submit
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        enabled = wizardState.showReview || safeStep > 0,
                        onClick = { wizardState = QuestionWizardState.goBack(wizardState) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Text("Back", style = MaterialTheme.typography.labelMedium)
                    }

                    if (wizardState.showReview) {
                        Button(
                            enabled = isLatest && answeredCount > 0,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSubmitWizard(questions, wizardState.selections)
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ChatVisualPalette.Emerald,
                                contentColor = ChatVisualPalette.EmeraldOnAccent,
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = if (hasAnyRemoteAnswer) "Resend ($answeredCount/$total)" else "Submit ($answeredCount/$total)",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                        }
                    } else {
                        TextButton(
                            onClick = { wizardState = QuestionWizardState.goNext(wizardState, total) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = if (safeStep + 1 < total) "Next" else "Review",
                                style = MaterialTheme.typography.labelMedium,
                                color = ChatVisualPalette.Emerald,
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                tint = ChatVisualPalette.Emerald,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }

        expandedQuestion?.let { question ->
            val qIdx = questions.indexOf(question).coerceAtLeast(0)
            FullScreenQuestionDrawerDialog(
                question = question,
                isLatest = isLatest,
                answeredLabels = answeredLabels + question.options
                    .filter { it.index in wizardState.selectedOptionsFor(qIdx) }
                    .map { it.label },
                onSelectOption = { opt ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    wizardState = QuestionWizardState.selectOption(
                        state = wizardState,
                        questions = questions,
                        questionIndex = qIdx,
                        optionIndex = opt.index,
                    )
                    if (!question.multiSelect) {
                        expandedQuestion = null
                    }
                },
                onDismiss = { expandedQuestion = null },
            )
        }
        return
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        questions.forEach { question ->
            Surface(
                color = ChatVisualPalette.ApprovalCardBackground,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(
                    1.dp,
                    if (isLatest) ChatVisualPalette.EmeraldPillBorder else ChatVisualPalette.ApprovalCardBorder,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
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
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(14.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(if (isLatest) ChatVisualPalette.Emerald else ChatVisualPalette.AmberInk),
                            )
                            Text(
                                text = (question.header ?: "QUESTION").uppercase(),
                                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.6.sp),
                                color = if (isLatest) ChatVisualPalette.EmeraldPillInk else ChatVisualPalette.AmberInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (question.multiSelect) {
                                Surface(
                                    color = ChatVisualPalette.ApprovalSecondaryFill,
                                    shape = RoundedCornerShape(4.dp),
                                    border = BorderStroke(1.dp, ChatVisualPalette.ApprovalSecondaryBorder),
                                ) {
                                    Text(
                                        text = "MULTI",
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        color = ChatVisualPalette.MutedInk,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                    )
                                }
                            }
                        }
                        IconButton(
                            onClick = { expandedQuestion = question },
                            modifier = Modifier.size(26.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.OpenInFull,
                                contentDescription = "Expand question full screen",
                                tint = ChatVisualPalette.MutedInk,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }

                    Text(
                        text = question.prompt,
                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                        color = ChatVisualPalette.TextPrimary,
                        softWrap = true,
                    )

                    if (question.options.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            question.options.forEach { option ->
                                val isAnswered = option.label in answeredLabels ||
                                    "${option.index}. ${option.label}" in answeredLabels
                                val isPrimaryAffirmative = isLatest && !isAnswered && answeredLabels.isEmpty() &&
                                    option.index == 1 && option.label.trim().lowercase().let {
                                        it == "yes" || it.startsWith("yes ") || it.startsWith("(recommended) yes")
                                    }
                                val pillBg = when {
                                    isAnswered -> ChatVisualPalette.EmeraldPillFill
                                    isPrimaryAffirmative -> ChatVisualPalette.Emerald
                                    isLatest -> ChatVisualPalette.ApprovalOptionSurface
                                    else -> ChatVisualPalette.ApprovalSecondaryFill.copy(alpha = 0.7f)
                                }
                                val pillBorder = when {
                                    isAnswered -> ChatVisualPalette.Emerald
                                    isPrimaryAffirmative -> ChatVisualPalette.Emerald
                                    isLatest -> ChatVisualPalette.ApprovalSecondaryBorder
                                    else -> ChatVisualPalette.ApprovalSecondaryBorder.copy(alpha = 0.55f)
                                }

                                Surface(
                                    color = pillBg,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, pillBorder),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(enabled = isLatest) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onSelectOption(question, option)
                                        },
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.Top,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = "${option.index}.",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.SemiBold,
                                            ),
                                            color = when {
                                                isPrimaryAffirmative -> ChatVisualPalette.EmeraldOnAccent
                                                isAnswered -> ChatVisualPalette.Emerald
                                                else -> ChatVisualPalette.EmeraldPillInk
                                            },
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Text(
                                                text = option.label,
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontWeight = if (isPrimaryAffirmative) FontWeight.SemiBold else FontWeight.Medium,
                                                ),
                                                color = when {
                                                    isPrimaryAffirmative -> ChatVisualPalette.EmeraldOnAccent
                                                    isLatest || isAnswered -> ChatVisualPalette.TextPrimary
                                                    else -> ChatVisualPalette.MutedInk
                                                },
                                            )
                                            if (!option.description.isNullOrBlank()) {
                                                Text(
                                                    text = option.description,
                                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                                                    color = if (isPrimaryAffirmative) {
                                                        ChatVisualPalette.EmeraldOnAccent.copy(alpha = 0.8f)
                                                    } else {
                                                        ChatVisualPalette.DimInk
                                                    },
                                                )
                                            }
                                        }
                                        if (isAnswered) {
                                            Surface(
                                                color = ChatVisualPalette.EmeraldPillFill,
                                                shape = RoundedCornerShape(999.dp),
                                                border = BorderStroke(1.dp, ChatVisualPalette.EmeraldPillBorder),
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Check,
                                                        contentDescription = "Sent",
                                                        tint = ChatVisualPalette.EmeraldPillInk,
                                                        modifier = Modifier.size(11.dp),
                                                    )
                                                    Text(
                                                        text = "Sent",
                                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                                        color = ChatVisualPalette.EmeraldPillInk,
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
        }
    }

    expandedQuestion?.let { question ->
        FullScreenQuestionDrawerDialog(
            question = question,
            isLatest = isLatest,
            answeredLabels = answeredLabels,
            onSelectOption = { opt ->
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onSelectOption(question, opt)
                if (!question.multiSelect) {
                    expandedQuestion = null
                }
            },
            onDismiss = { expandedQuestion = null },
        )
    }
}

@Composable
private fun FullScreenQuestionDrawerDialog(
    question: InteractiveQuestion,
    isLatest: Boolean,
    answeredLabels: Set<String>,
    onSelectOption: (InteractiveQuestionOption) -> Unit,
    onDismiss: () -> Unit,
) {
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
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(16.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(ChatVisualPalette.Emerald),
                        )
                        Text(
                            text = (question.header ?: "QUESTION").uppercase(),
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.6.sp,
                            ),
                            color = ChatVisualPalette.EmeraldPillInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = ChatVisualPalette.MutedInk,
                        )
                    }
                }
                HorizontalDivider(color = ChatVisualPalette.DividerLine)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SelectionContainer {
                        Text(
                            text = question.prompt,
                            style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
                            color = ChatVisualPalette.TextPrimary,
                        )
                    }

                    question.options.forEach { option ->
                        val isAnswered = option.label in answeredLabels ||
                            "${option.index}. ${option.label}" in answeredLabels
                        Surface(
                            color = if (isAnswered) ChatVisualPalette.EmeraldPillFill else ChatVisualPalette.Canvas,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(
                                1.dp,
                                if (isAnswered) ChatVisualPalette.Emerald else ChatVisualPalette.ApprovalSecondaryBorder,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = isLatest) { onSelectOption(option) },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = "${option.index}.",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                    ),
                                    color = ChatVisualPalette.Emerald,
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = option.label,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = ChatVisualPalette.TextPrimary,
                                    )
                                    if (!option.description.isNullOrBlank()) {
                                        Text(
                                            text = option.description,
                                            style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                                            color = ChatVisualPalette.MutedInk,
                                        )
                                    }
                                }
                                if (isAnswered) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "Selected",
                                        tint = ChatVisualPalette.Emerald,
                                        modifier = Modifier.size(18.dp),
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

private data class DiffPreviewLine(val isAdded: Boolean, val text: String)

/**
 * Compact colored unified-style preview of an edit or write tool call inside expanded tool rows.
 */
@Composable
fun InlineEditDiffCard(
    diff: InlineEditDiff,
    modifier: Modifier = Modifier,
) {
    var expanded by remember(diff) { mutableStateOf(false) }

    val allLines = remember(diff) {
        buildList {
            if (diff.oldText.isNotEmpty()) {
                diff.oldText.lines().forEach { add(DiffPreviewLine(isAdded = false, text = it)) }
            }
            if (diff.newText.isNotEmpty()) {
                diff.newText.lines().forEach { add(DiffPreviewLine(isAdded = true, text = it)) }
            }
        }
    }
    if (allLines.isEmpty()) return

    val removedCount = remember(allLines) { allLines.count { !it.isAdded } }
    val addedCount = remember(allLines) { allLines.count { it.isAdded } }
    val visibleLines = if (expanded || allLines.size <= DIFF_COLLAPSED_LINE_LIMIT) {
        allLines
    } else {
        allLines.take(DIFF_COLLAPSED_LINE_LIMIT)
    }
    val hiddenCount = (allLines.size - visibleLines.size).coerceAtLeast(0)
    val fileName = diff.filePath
        ?.substringAfterLast('/')
        ?.takeIf { it.isNotBlank() }
        ?: diff.filePath
        ?: "edit"

    Surface(
        color = ChatVisualPalette.DiffCardBackground,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, ChatVisualPalette.DiffBorder),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ChatVisualPalette.DiffHeaderBackground)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = fileName,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = ChatVisualPalette.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (addedCount > 0) {
                    Text(
                        text = "+$addedCount",
                        style = MaterialTheme.typography.labelSmall,
                        color = ChatVisualPalette.DiffAddedInk,
                    )
                }
                if (removedCount > 0) {
                    Text(
                        text = "-$removedCount",
                        style = MaterialTheme.typography.labelSmall,
                        color = ChatVisualPalette.DiffRemovedInk,
                    )
                }
                Surface(
                    color = ChatVisualPalette.EmeraldPillFill,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, ChatVisualPalette.EmeraldPillBorder),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Done",
                            tint = ChatVisualPalette.EmeraldPillInk,
                            modifier = Modifier.size(10.dp),
                        )
                        Text(
                            text = "Done",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = ChatVisualPalette.EmeraldPillInk,
                        )
                    }
                }
            }
            HorizontalDivider(color = ChatVisualPalette.DiffBorder)

            SelectionContainer {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                ) {
                    visibleLines.forEach { line ->
                        val bg = if (line.isAdded) ChatVisualPalette.DiffAddedLineBg else ChatVisualPalette.DiffRemovedLineBg
                        val prefix = if (line.isAdded) "+ " else "- "
                        val accentColor = if (line.isAdded) ChatVisualPalette.DiffAddedInk else ChatVisualPalette.DiffRemovedInk
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min)
                                .background(bg),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(2.dp)
                                    .fillMaxHeight()
                                    .background(accentColor),
                            )
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 7.dp, vertical = 1.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Text(
                                    text = prefix,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        lineHeight = 16.sp,
                                    ),
                                    color = accentColor,
                                )
                                Text(
                                    text = line.text,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        lineHeight = 16.sp,
                                    ),
                                    color = ChatVisualPalette.TextPrimary,
                                    softWrap = true,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }

            if (allLines.size > DIFF_COLLAPSED_LINE_LIMIT) {
                HorizontalDivider(color = ChatVisualPalette.DiffBorder.copy(alpha = 0.7f))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expanded = !expanded }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = if (expanded) "Show less" else "+ $hiddenCount more lines",
                        style = MaterialTheme.typography.labelSmall,
                        color = ChatVisualPalette.EmeraldPillInk,
                    )
                }
            }
        }
    }
}

/**
 * Decodes and displays a base64 image thumbnail inside chat rows, opening a pinch-to-zoom dialog on tap.
 */
@Composable
fun InlineChatImageThumbnail(
    imageRef: ChatImageRef,
    base64Data: String?,
    isLoading: Boolean,
    onRequestLoad: () -> Unit,
    onOpenFullscreen: (ByteArray) -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(imageRef) {
        if (base64Data == null && !isLoading) {
            onRequestLoad()
        }
    }

    val decodedBytes = remember(base64Data) {
        base64Data?.let { raw ->
            val clean = raw.substringAfter("base64,", raw).trim()
            runCatching { Base64.decode(clean, Base64.DEFAULT) }.getOrNull()
        }
    }
    val imageBitmap = remember(decodedBytes) {
        decodedBytes?.let { bytes ->
            runCatching {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        }
    }

    val displayName = imageRef.alt?.takeIf { it.isNotBlank() }
        ?: imageRef.localPath?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: "image"

    when {
        imageBitmap != null && decodedBytes != null -> {
            Surface(
                color = KevinColors.SurfaceElevated,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, KevinColors.Border),
                modifier = modifier
                    .widthIn(min = 120.dp, max = 260.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onOpenFullscreen(decodedBytes) },
            ) {
                Column {
                    Image(
                        bitmap = imageBitmap,
                        contentDescription = displayName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 100.dp, max = 200.dp),
                    )
                    if (!imageRef.alt.isNullOrBlank()) {
                        Text(
                            text = imageRef.alt,
                            style = MaterialTheme.typography.labelSmall,
                            color = KevinColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }

        isLoading -> {
            val shimmerTransition = rememberInfiniteTransition(label = "image-shimmer")
            val shimmerAlpha by shimmerTransition.animateFloat(
                initialValue = 0.28f,
                targetValue = 0.65f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 850),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "shimmer-alpha",
            )
            Surface(
                color = KevinColors.SurfaceElevated.copy(alpha = shimmerAlpha),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, KevinColors.Border),
                modifier = modifier
                    .width(200.dp)
                    .height(110.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator(
                        color = KevinColors.Accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.labelSmall,
                        color = KevinColors.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
            }
        }

        else -> {
            Surface(
                color = KevinColors.Surface,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, KevinColors.Border),
                modifier = modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onRequestLoad() },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Image,
                        contentDescription = "Load image",
                        tint = KevinColors.Accent,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.labelSmall,
                        color = KevinColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Full-screen pinch-to-zoom image viewer dialog.
 */
@Composable
fun FullScreenImageDialog(
    imageBytes: ByteArray,
    title: String? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val bitmap = remember(imageBytes) {
        runCatching {
            BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)?.asImageBitmap()
        }.getOrNull()
    }
    var scale by remember(imageBytes) { mutableFloatStateOf(1f) }
    var offset by remember(imageBytes) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    fun clampImagePan(candidate: Offset, targetScale: Float): Offset {
        if (targetScale <= 1.01f || containerSize.width <= 0 || containerSize.height <= 0) {
            return Offset.Zero
        }
        val maxX = ((targetScale - 1f) * containerSize.width) / 2f
        val maxY = ((targetScale - 1f) * containerSize.height) / 2f
        return Offset(
            x = candidate.x.coerceIn(-maxX, maxX),
            y = candidate.y.coerceIn(-maxY, maxY),
        )
    }

    fun saveImageToMediaStore(shareAfter: Boolean) {
        runCatching {
            val safeName = (title?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "kevin-image-${System.currentTimeMillis()}.png")
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val mimeType = when {
                safeName.endsWith(".jpg", true) || safeName.endsWith(".jpeg", true) -> "image/jpeg"
                safeName.endsWith(".webp", true) -> "image/webp"
                safeName.endsWith(".gif", true) -> "image/gif"
                else -> "image/png"
            }
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, safeName)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Kevin")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Could not allocate MediaStore entry")
            resolver.openOutputStream(uri)?.use { it.write(imageBytes) }
                ?: error("Could not write image stream")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            if (shareAfter) {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = mimeType
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(shareIntent, "Share image"))
            } else {
                Toast.makeText(context, "Saved to Pictures/Kevin", Toast.LENGTH_SHORT).show()
            }
        }.onFailure { err ->
            Toast.makeText(context, "Image action failed: ${err.message ?: "unknown error"}", Toast.LENGTH_SHORT).show()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f))
                .onSizeChanged {
                    containerSize = it
                    offset = clampImagePan(offset, scale)
                },
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = title ?: "Full-screen image",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(imageBytes) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val nextScale = (scale * zoom).coerceIn(1f, IMAGE_MAX_ZOOM)
                                scale = nextScale
                                offset = if (nextScale <= 1.01f) {
                                    Offset.Zero
                                } else {
                                    clampImagePan(offset + pan, nextScale)
                                }
                            }
                        }
                        .pointerInput(imageBytes) {
                            detectTapGestures(
                                onDoubleTap = {
                                    if (scale > 1.05f) {
                                        scale = 1f
                                        offset = Offset.Zero
                                    } else {
                                        scale = IMAGE_DOUBLE_TAP_ZOOM
                                        offset = Offset.Zero
                                    }
                                },
                            )
                        }
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offset.x,
                            translationY = offset.y,
                        ),
                )
            } else {
                Text(
                    text = "Unable to decode image",
                    style = MaterialTheme.typography.bodyMedium,
                    color = KevinColors.TextSecondary,
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = title.orEmpty(),
                    style = MaterialTheme.typography.labelMedium,
                    color = KevinColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { saveImageToMediaStore(shareAfter = false) }) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = "Save image",
                            tint = KevinColors.TextPrimary,
                        )
                    }
                    IconButton(onClick = { saveImageToMediaStore(shareAfter = true) }) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = "Share image",
                            tint = KevinColors.TextPrimary,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = KevinColors.TextPrimary,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Swipeable multi-image fullscreen gallery with pinch-to-zoom lock, thumbnail strip,
 * MediaStore save/share, and eager neighbor image prefetching (upstream a3374cb, 8c10b91, e9fc0ff).
 */
@Composable
fun FullScreenImageGalleryDialog(
    images: List<ChatImageRef>,
    initialIndex: Int,
    chatImageBase64: Map<String, String>,
    loadingChatImages: Set<String>,
    onRequestLoadImage: (ChatImageRef) -> Unit,
    onDismiss: () -> Unit,
) {
    if (images.isEmpty()) {
        onDismiss()
        return
    }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val safeInitial = initialIndex.coerceIn(0, images.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeInitial, pageCount = { images.size })
    var isCurrentPageZoomed by remember { mutableStateOf(false) }

    // Eagerly prefetch current, previous, and next gallery images (upstream e9fc0ff).
    LaunchedEffect(pagerState.currentPage, images) {
        isCurrentPageZoomed = false
        val page = pagerState.currentPage
        listOf(page, page - 1, page + 1)
            .filter { it in images.indices }
            .forEach { idx ->
                val ref = images[idx]
                val key = ref.cacheKey()
                if (chatImageBase64[key].isNullOrBlank() && key !in loadingChatImages) {
                    onRequestLoadImage(ref)
                }
            }
    }

    val activeRef = images[pagerState.currentPage.coerceIn(0, images.lastIndex)]
    val activeKey = activeRef.cacheKey()
    val activeRawB64 = chatImageBase64[activeKey]
    val activeBytes = remember(activeRawB64) {
        activeRawB64?.let { raw ->
            val clean = raw.substringAfter("base64,", raw).trim()
            runCatching { Base64.decode(clean, Base64.DEFAULT) }.getOrNull()
        }
    }
    val activeTitle = activeRef.alt?.takeIf { it.isNotBlank() }
        ?: activeRef.localPath?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: "Image ${pagerState.currentPage + 1}"

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.95f)),
        ) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = !isCurrentPageZoomed,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val ref = images[page]
                val key = ref.cacheKey()
                val rawB64 = chatImageBase64[key]
                val pageBytes = remember(rawB64) {
                    rawB64?.let { raw ->
                        val clean = raw.substringAfter("base64,", raw).trim()
                        runCatching { Base64.decode(clean, Base64.DEFAULT) }.getOrNull()
                    }
                }
                val bitmap = remember(pageBytes) {
                    pageBytes?.let { bytes ->
                        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
                    }
                }
                var scale by remember(page) { mutableFloatStateOf(1f) }
                var offset by remember(page) { mutableStateOf(Offset.Zero) }
                var containerSize by remember { mutableStateOf(IntSize.Zero) }

                LaunchedEffect(pagerState.currentPage) {
                    if (pagerState.currentPage != page && scale > 1f) {
                        scale = 1f
                        offset = Offset.Zero
                    }
                }

                fun clampPan(candidate: Offset, targetScale: Float): Offset {
                    if (targetScale <= 1.01f || containerSize.width <= 0 || containerSize.height <= 0) {
                        return Offset.Zero
                    }
                    val maxX = ((targetScale - 1f) * containerSize.width) / 2f
                    val maxY = ((targetScale - 1f) * containerSize.height) / 2f
                    return Offset(
                        x = candidate.x.coerceIn(-maxX, maxX),
                        y = candidate.y.coerceIn(-maxY, maxY),
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged {
                            containerSize = it
                            offset = clampPan(offset, scale)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        bitmap != null -> {
                            Image(
                                bitmap = bitmap,
                                contentDescription = ref.alt ?: "Image ${page + 1}",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(page) {
                                        detectTransformGestures { _, pan, zoom, _ ->
                                            val nextScale = (scale * zoom).coerceIn(1f, IMAGE_MAX_ZOOM)
                                            scale = nextScale
                                            val zoomed = nextScale > 1.05f
                                            if (pagerState.currentPage == page) {
                                                isCurrentPageZoomed = zoomed
                                            }
                                            offset = if (!zoomed) Offset.Zero else clampPan(offset + pan, nextScale)
                                        }
                                    }
                                    .pointerInput(page) {
                                        detectTapGestures(
                                            onDoubleTap = {
                                                if (scale > 1.05f) {
                                                    scale = 1f
                                                    offset = Offset.Zero
                                                    if (pagerState.currentPage == page) isCurrentPageZoomed = false
                                                } else {
                                                    scale = IMAGE_DOUBLE_TAP_ZOOM
                                                    offset = Offset.Zero
                                                    if (pagerState.currentPage == page) isCurrentPageZoomed = true
                                                }
                                            },
                                        )
                                    }
                                    .graphicsLayer(
                                        scaleX = scale,
                                        scaleY = scale,
                                        translationX = offset.x,
                                        translationY = offset.y,
                                    ),
                            )
                        }

                        key in loadingChatImages -> {
                            CircularProgressIndicator(
                                color = KevinColors.Accent,
                                modifier = Modifier.size(32.dp),
                                strokeWidth = 2.5.dp,
                            )
                        }

                        else -> {
                            Surface(
                                onClick = { onRequestLoadImage(ref) },
                                color = KevinColors.SurfaceElevated,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, KevinColors.Border),
                            ) {
                                Text(
                                    text = "Tap to load image",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = KevinColors.TextPrimary,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Top overlay header with counter, title, Save, Share, Close
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(Color.Black.copy(alpha = 0.62f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (images.size > 1) {
                    Surface(
                        color = KevinColors.SurfaceElevated.copy(alpha = 0.85f),
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, KevinColors.Border),
                    ) {
                        Text(
                            text = "${pagerState.currentPage + 1} / ${images.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = KevinColors.TextPrimary,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                        )
                    }
                }
                Text(
                    text = activeTitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = KevinColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (activeBytes != null) {
                    IconButton(onClick = { saveOrShareImageBytes(context, activeBytes, activeTitle, shareAfter = false) }) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = "Save image",
                            tint = KevinColors.TextPrimary,
                        )
                    }
                    IconButton(onClick = { saveOrShareImageBytes(context, activeBytes, activeTitle, shareAfter = true) }) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = "Share image",
                            tint = KevinColors.TextPrimary,
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close",
                        tint = KevinColors.TextPrimary,
                    )
                }
            }

            // Bottom thumbnail strip for multi-image messages
            if (images.size > 1) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(Color.Black.copy(alpha = 0.65f))
                        .navigationBarsPadding()
                        .padding(vertical = 10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    itemsIndexed(images, key = { idx, ref -> "${idx}-${ref.cacheKey()}" }) { idx, ref ->
                        val selected = idx == pagerState.currentPage
                        val rawB64 = chatImageBase64[ref.cacheKey()]
                        val thumbBitmap = remember(rawB64) {
                            rawB64?.let { raw ->
                                runCatching {
                                    val clean = raw.substringAfter("base64,", raw).trim()
                                    val bytes = Base64.decode(clean, Base64.DEFAULT)
                                    val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
                                }.getOrNull()
                            }
                        }
                        Surface(
                            onClick = {
                                coroutineScope.launch { pagerState.animateScrollToPage(idx) }
                            },
                            color = KevinColors.SurfaceElevated,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) ChatVisualPalette.Emerald else KevinColors.Border,
                            ),
                            modifier = Modifier.size(52.dp),
                        ) {
                            if (thumbBitmap != null) {
                                Image(
                                    bitmap = thumbBitmap,
                                    contentDescription = "Thumbnail ${idx + 1}",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                    Text(
                                        text = "${idx + 1}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = KevinColors.TextSecondary,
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

private fun saveOrShareImageBytes(
    context: Context,
    imageBytes: ByteArray,
    title: String?,
    shareAfter: Boolean,
) {
    runCatching {
        val safeName = (title?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "kevin-image-${System.currentTimeMillis()}.png")
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val mimeType = when {
            safeName.endsWith(".jpg", true) || safeName.endsWith(".jpeg", true) -> "image/jpeg"
            safeName.endsWith(".webp", true) -> "image/webp"
            safeName.endsWith(".gif", true) -> "image/gif"
            else -> "image/png"
        }
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, safeName)
            put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Kevin")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Could not allocate MediaStore entry")
        resolver.openOutputStream(uri)?.use { it.write(imageBytes) }
            ?: error("Could not write image stream")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        if (shareAfter) {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(shareIntent, "Share image"))
        } else {
            Toast.makeText(context, "Saved to Pictures/Kevin", Toast.LENGTH_SHORT).show()
        }
    }.onFailure { err ->
        Toast.makeText(context, "Image action failed: ${err.message ?: "unknown error"}", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Compact live swarm status banner shown at the top of Chat when an active swarm is attached.
 */
@Composable
fun ChatSwarmLiveBar(
    swarmTitle: String,
    activeCount: Int,
    blockedCount: Int,
    totalCount: Int,
    onOpenSwarm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dotColor = when {
        blockedCount > 0 -> ChatVisualPalette.AmberInk
        activeCount > 0 -> ChatVisualPalette.Emerald
        else -> ChatVisualPalette.MutedInk
    }
    val pulseTransition = rememberInfiniteTransition(label = "swarm-pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = if (activeCount > 0) 0.4f else 1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 800),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "swarm-dot-alpha",
    )

    Surface(
        color = ChatVisualPalette.SurfaceElevated,
        border = BorderStroke(1.dp, ChatVisualPalette.DividerLine),
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenSwarm),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor.copy(alpha = pulseAlpha)),
            )
            Text(
                text = swarmTitle.ifBlank { "Swarm" },
                style = MaterialTheme.typography.labelMedium,
                color = ChatVisualPalette.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Surface(
                color = ChatVisualPalette.ToolSurface,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, ChatVisualPalette.ToolBorder),
            ) {
                Text(
                    text = "$activeCount/$totalCount",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (activeCount > 0) ChatVisualPalette.EmeraldPillInk else ChatVisualPalette.MutedInk,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            if (blockedCount > 0) {
                Surface(
                    color = ChatVisualPalette.AmberPillFill,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, ChatVisualPalette.AmberPillBorder),
                ) {
                    Text(
                        text = "$blockedCount blocked",
                        style = MaterialTheme.typography.labelSmall,
                        color = ChatVisualPalette.AmberInk,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
            Text(
                text = "Open Swarm →",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = ChatVisualPalette.EmeraldPillInk,
            )
        }
    }
}

data class SlashCommandDisplayItem(
    val command: String,
    val description: String,
    val source: String,
)

/**
 * Filters slash commands when the composer draft starts with `/` and has no whitespace yet.
 */
fun filterSlashCommands(
    query: String,
    commands: List<SlashCommandDisplayItem>,
): List<SlashCommandDisplayItem> {
    if (!query.startsWith("/") || query.contains(' ') || query.contains('\n') || query.contains('\t')) {
        return emptyList()
    }
    val normalized = query.trim().lowercase()
    val term = normalized.removePrefix("/")
    if (term.isEmpty()) return commands

    val prefixMatches = mutableListOf<SlashCommandDisplayItem>()
    val substringMatches = mutableListOf<SlashCommandDisplayItem>()
    for (item in commands) {
        val cmdLower = item.command.lowercase()
        when {
            cmdLower.startsWith(normalized) -> prefixMatches.add(item)
            cmdLower.contains(term) || item.description.lowercase().contains(term) -> substringMatches.add(item)
        }
    }
    return prefixMatches + substringMatches
}

/**
 * Floating dark suggestion card rendered above the composer for `/command` autocomplete.
 */
@Composable
fun SlashCommandSuggestionPopup(
    query: String,
    commands: List<SlashCommandDisplayItem>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val matches = remember(query, commands) { filterSlashCommands(query, commands) }
    if (matches.isEmpty()) return

    Surface(
        color = ChatVisualPalette.SurfaceElevated,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, ChatVisualPalette.ComposerPillBorder),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 264.dp),
        ) {
            items(matches, key = { "${it.source}:${it.command}" }) { item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(item.command) }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = item.command,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = ChatVisualPalette.CyanInk,
                    )
                    Text(
                        text = item.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = ChatVisualPalette.MutedInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (item.source.isNotBlank()) {
                        val isSkill = item.source.equals("skill", ignoreCase = true)
                        Surface(
                            color = if (isSkill) {
                                ChatVisualPalette.VioletSoftFill
                            } else {
                                ChatVisualPalette.ToolSurface
                            },
                            shape = RoundedCornerShape(4.dp),
                        ) {
                            Text(
                                text = item.source,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = if (isSkill) ChatVisualPalette.VioletBadgeInk else ChatVisualPalette.DimInk,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                HorizontalDivider(color = ChatVisualPalette.DividerLine.copy(alpha = 0.5f))
            }
        }
    }
}

/**
 * Staged image attachment pill displayed above the composer while uploading or ready to send.
 */
@Composable
fun PendingAttachmentChip(
    fileName: String,
    isUploading: Boolean,
    error: String?,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val borderColor = if (!error.isNullOrBlank()) ChatVisualPalette.DiffRemovedInk else ChatVisualPalette.ComposerPillBorder

    Surface(
        color = ChatVisualPalette.SurfaceElevated,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when {
                isUploading -> CircularProgressIndicator(
                    color = ChatVisualPalette.Emerald,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(14.dp),
                )
                !error.isNullOrBlank() -> Icon(
                    imageVector = Icons.Default.ErrorOutline,
                    contentDescription = "Upload error",
                    tint = ChatVisualPalette.DiffRemovedInk,
                    modifier = Modifier.size(15.dp),
                )
                else -> Icon(
                    imageVector = Icons.Default.Image,
                    contentDescription = "Attached image",
                    tint = ChatVisualPalette.EmeraldPillInk,
                    modifier = Modifier.size(15.dp),
                )
            }

            Column(modifier = Modifier.widthIn(max = 220.dp)) {
                Text(
                    text = fileName,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = ChatVisualPalette.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isUploading) {
                    Text(
                        text = "Uploading…",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = ChatVisualPalette.MutedInk,
                    )
                } else if (!error.isNullOrBlank()) {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = ChatVisualPalette.DiffRemovedInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            IconButton(
                onClick = onRemove,
                modifier = Modifier.size(22.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Remove attachment",
                    tint = ChatVisualPalette.MutedInk,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}
