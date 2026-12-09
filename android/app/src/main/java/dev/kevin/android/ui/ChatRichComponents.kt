package dev.kevin.android.ui

import android.content.ContentValues
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import android.provider.MediaStore
import android.util.Base64
import android.widget.Toast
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.kevin.android.model.ChatImageRef
import dev.kevin.android.model.InlineEditDiff
import dev.kevin.android.model.InteractiveQuestion
import dev.kevin.android.model.InteractiveQuestionOption
import dev.kevin.android.ui.theme.KevinColors

private val DIFF_ADD_ROW_BG = Color(0xFF142E1F)
private val DIFF_DEL_ROW_BG = Color(0xFF33181D)
private const val DIFF_COLLAPSED_LINE_LIMIT = 24

/**
 * Interactive multi-choice card for `AskUserQuestion` and `ask_question` tool invocations.
 */
@Composable
fun AskUserQuestionCard(
    questions: List<InteractiveQuestion>,
    isLatest: Boolean,
    answeredLabels: Set<String>,
    onSelectOption: (question: InteractiveQuestion, option: InteractiveQuestionOption) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (questions.isEmpty()) return
    val haptic = LocalHapticFeedback.current

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        questions.forEach { question ->
            Surface(
                color = KevinColors.StatusNeedsYou.copy(alpha = 0.08f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(
                    1.dp,
                    if (isLatest) KevinColors.StatusNeedsYou.copy(alpha = 0.45f) else KevinColors.Border,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(14.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(KevinColors.StatusNeedsYou),
                        )
                        Text(
                            text = (question.header ?: "QUESTION").uppercase(),
                            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.6.sp),
                            color = KevinColors.StatusNeedsYou,
                        )
                        if (question.multiSelect) {
                            Surface(
                                color = KevinColors.SurfaceElevated,
                                shape = RoundedCornerShape(4.dp),
                                border = BorderStroke(1.dp, KevinColors.Border),
                            ) {
                                Text(
                                    text = "MULTI",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    color = KevinColors.TextSecondary,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }

                    Text(
                        text = question.prompt,
                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                        color = KevinColors.TextPrimary,
                        softWrap = true,
                    )

                    if (question.options.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            question.options.forEach { option ->
                                val isAnswered = option.label in answeredLabels ||
                                    "${option.index}. ${option.label}" in answeredLabels
                                val pillBg = when {
                                    isAnswered -> KevinColors.AccentSoft
                                    isLatest -> KevinColors.SurfaceElevated
                                    else -> KevinColors.Surface.copy(alpha = 0.6f)
                                }
                                val pillBorder = when {
                                    isAnswered -> KevinColors.Accent
                                    isLatest -> KevinColors.Border
                                    else -> KevinColors.Border.copy(alpha = 0.5f)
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
                                            color = if (isAnswered) KevinColors.Accent else KevinColors.StatusNeedsYou,
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Text(
                                                text = option.label,
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontWeight = FontWeight.Medium,
                                                ),
                                                color = if (isLatest || isAnswered) {
                                                    KevinColors.TextPrimary
                                                } else {
                                                    KevinColors.TextSecondary
                                                },
                                            )
                                            if (!option.description.isNullOrBlank()) {
                                                Text(
                                                    text = option.description,
                                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                                                    color = KevinColors.TextMuted,
                                                )
                                            }
                                        }
                                        if (isAnswered) {
                                            Surface(
                                                color = KevinColors.StatusWorking.copy(alpha = 0.16f),
                                                shape = RoundedCornerShape(999.dp),
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Check,
                                                        contentDescription = "Sent",
                                                        tint = KevinColors.StatusWorking,
                                                        modifier = Modifier.size(11.dp),
                                                    )
                                                    Text(
                                                        text = "Sent",
                                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                                        color = KevinColors.StatusWorking,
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
        color = KevinColors.CodeBackground,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, KevinColors.Border),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(KevinColors.SurfaceElevated)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = fileName,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = KevinColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (addedCount > 0) {
                    Text(
                        text = "+$addedCount",
                        style = MaterialTheme.typography.labelSmall,
                        color = KevinColors.DiffAdd,
                    )
                }
                if (removedCount > 0) {
                    Text(
                        text = "-$removedCount",
                        style = MaterialTheme.typography.labelSmall,
                        color = KevinColors.DiffRemove,
                    )
                }
            }
            HorizontalDivider(color = KevinColors.Border)

            SelectionContainer {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                ) {
                    visibleLines.forEach { line ->
                        val bg = if (line.isAdded) DIFF_ADD_ROW_BG else DIFF_DEL_ROW_BG
                        val prefix = if (line.isAdded) "+ " else "- "
                        val prefixColor = if (line.isAdded) KevinColors.DiffAdd else KevinColors.DiffRemove
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(bg)
                                .padding(horizontal = 8.dp, vertical = 1.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = prefix,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    lineHeight = 16.sp,
                                ),
                                color = prefixColor,
                            )
                            Text(
                                text = line.text,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    lineHeight = 16.sp,
                                ),
                                color = KevinColors.TextPrimary,
                                softWrap = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            if (allLines.size > DIFF_COLLAPSED_LINE_LIMIT) {
                HorizontalDivider(color = KevinColors.Border.copy(alpha = 0.6f))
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
                        color = KevinColors.Accent,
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
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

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
                .background(Color.Black.copy(alpha = 0.94f)),
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = title ?: "Full-screen image",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val nextScale = (scale * zoom).coerceIn(1f, 5f)
                                scale = nextScale
                                offset = if (nextScale <= 1.01f) {
                                    Offset.Zero
                                } else {
                                    offset + pan
                                }
                            }
                        }
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onDoubleTap = {
                                    if (scale > 1.05f) {
                                        scale = 1f
                                        offset = Offset.Zero
                                    } else {
                                        scale = 2.5f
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
        blockedCount > 0 -> KevinColors.StatusNeedsYou
        activeCount > 0 -> KevinColors.StatusWorking
        else -> KevinColors.StatusIdle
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
        color = KevinColors.SurfaceElevated,
        border = BorderStroke(1.dp, KevinColors.Border),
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
                color = KevinColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Surface(
                color = KevinColors.Surface,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, KevinColors.Border),
            ) {
                Text(
                    text = "$activeCount/$totalCount",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (activeCount > 0) KevinColors.StatusWorking else KevinColors.TextSecondary,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            if (blockedCount > 0) {
                Surface(
                    color = KevinColors.StatusNeedsYou.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, KevinColors.StatusNeedsYou.copy(alpha = 0.45f)),
                ) {
                    Text(
                        text = "$blockedCount blocked",
                        style = MaterialTheme.typography.labelSmall,
                        color = KevinColors.StatusNeedsYou,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
            Text(
                text = "Open Swarm →",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = KevinColors.Accent,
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
        color = KevinColors.SurfaceElevated,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, KevinColors.Border),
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
                        color = KevinColors.Accent,
                    )
                    Text(
                        text = item.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = KevinColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (item.source.isNotBlank()) {
                        val isSkill = item.source.equals("skill", ignoreCase = true)
                        Surface(
                            color = if (isSkill) {
                                KevinColors.StatusReview.copy(alpha = 0.14f)
                            } else {
                                KevinColors.SurfaceHighlight
                            },
                            shape = RoundedCornerShape(4.dp),
                        ) {
                            Text(
                                text = item.source,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = if (isSkill) KevinColors.StatusReview else KevinColors.TextMuted,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                HorizontalDivider(color = KevinColors.Border.copy(alpha = 0.35f))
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
    val borderColor = if (!error.isNullOrBlank()) KevinColors.StatusError else KevinColors.Border

    Surface(
        color = KevinColors.SurfaceElevated,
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
                    color = KevinColors.Accent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(14.dp),
                )
                !error.isNullOrBlank() -> Icon(
                    imageVector = Icons.Default.ErrorOutline,
                    contentDescription = "Upload error",
                    tint = KevinColors.StatusError,
                    modifier = Modifier.size(15.dp),
                )
                else -> Icon(
                    imageVector = Icons.Default.Image,
                    contentDescription = "Attached image",
                    tint = KevinColors.StatusWorking,
                    modifier = Modifier.size(15.dp),
                )
            }

            Column(modifier = Modifier.widthIn(max = 220.dp)) {
                Text(
                    text = fileName,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = KevinColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isUploading) {
                    Text(
                        text = "Uploading…",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = KevinColors.TextMuted,
                    )
                } else if (!error.isNullOrBlank()) {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = KevinColors.StatusError,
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
                    tint = KevinColors.TextMuted,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}
