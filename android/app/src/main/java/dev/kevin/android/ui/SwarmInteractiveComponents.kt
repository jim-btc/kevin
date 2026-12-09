package dev.kevin.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.kevin.android.model.SwarmBoardPost
import dev.kevin.android.model.SwarmMember
import dev.kevin.android.ui.theme.KevinColors
import java.time.Instant
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

object HiveLayoutGeometry {
    private const val SQRT3 = 1.7320508f
    private const val HEX_SPACING_MULTIPLIER = 1.12f

    private val AXIAL_RING_DIRS = listOf(
        1 to 0,
        0 to 1,
        -1 to 1,
        -1 to 0,
        0 to -1,
        1 to -1,
    )

    fun computeHexCenters(
        count: Int,
        centerX: Float,
        centerY: Float,
        hexRadius: Float,
    ): List<Pair<Float, Float>> {
        if (count <= 0) return emptyList()

        val axialCoords = ArrayList<Pair<Int, Int>>(count)
        axialCoords.add(0 to 0)

        var ring = 1
        while (axialCoords.size < count) {
            var q = 0
            var r = -ring
            for ((dq, dr) in AXIAL_RING_DIRS) {
                for (step in 0 until ring) {
                    if (axialCoords.size >= count) break
                    axialCoords.add(q to r)
                    q += dq
                    r += dr
                }
                if (axialCoords.size >= count) break
            }
            ring++
        }

        val effRadius = hexRadius * HEX_SPACING_MULTIPLIER
        return axialCoords.map { (q, r) ->
            val x = centerX + effRadius * SQRT3 * (q + r * 0.5f)
            val y = centerY + effRadius * 1.5f * r
            x to y
        }
    }

    fun hitTestHex(
        tapX: Float,
        tapY: Float,
        centers: List<Pair<Float, Float>>,
        hexRadius: Float,
    ): Int? {
        if (centers.isEmpty() || hexRadius <= 0f) return null

        var bestIndex: Int? = null
        var bestDist = Float.MAX_VALUE
        val maxHalfWidth = hexRadius * (SQRT3 / 2f)

        centers.forEachIndexed { index, (cx, cy) ->
            val dx = abs(tapX - cx)
            val dy = abs(tapY - cy)
            val insidePointyHex = dx <= maxHalfWidth &&
                dy <= hexRadius &&
                (dx / SQRT3 + dy) <= hexRadius
            if (insidePointyHex) {
                val dist = hypot(dx, dy)
                if (dist < bestDist) {
                    bestDist = dist
                    bestIndex = index
                }
            }
        }
        return bestIndex
    }

    fun abbreviateLabel(name: String, maxChars: Int = 9): String {
        val clean = name.trim()
        if (maxChars <= 0) return ""
        if (clean.length <= maxChars) return clean
        if (maxChars == 1) return clean.take(1)
        return clean.take(maxChars - 1) + "…"
    }
}

private enum class HiveMemberVisualState(val label: String, val color: Color) {
    WORKING("Working", KevinColors.StatusWorking),
    BLOCKED("Blocked", KevinColors.StatusNeedsYou),
    WAITING("Waiting", KevinColors.StatusIdle),
    DONE("Done", KevinColors.StatusReview),
    FAILED("Failed", KevinColors.StatusError),
}

private fun SwarmMember.visualState(): HiveMemberVisualState {
    val normalized = status.trim().lowercase()
    return when {
        normalized == "error" || normalized == "failed" || failure != null -> HiveMemberVisualState.FAILED
        isStuck || normalized == "blocked" -> HiveMemberVisualState.BLOCKED
        isKilled || normalized == "done" || normalized == "completed" || verified -> HiveMemberVisualState.DONE
        normalized == "working" -> HiveMemberVisualState.WORKING
        else -> HiveMemberVisualState.WAITING
    }
}

private fun computeHiveRadiusPx(
    width: Float,
    height: Float,
    memberCount: Int,
    minRadiusPx: Float,
    maxRadiusPx: Float,
): Float {
    val minDim = minOf(width, height)
    val divisor = when {
        memberCount <= 1 -> 3.6f
        memberCount <= 7 -> 6.8f
        memberCount <= 19 -> 10.6f
        else -> 14.2f
    }
    return (minDim / divisor).coerceIn(minRadiusPx, maxRadiusPx)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LabeledHexagonHiveCanvas(
    members: List<SwarmMember>,
    selectedMemberName: String?,
    onSelectMember: (SwarmMember) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val minRadiusPx = with(density) { 22.dp.toPx() }
    val maxRadiusPx = with(density) { 52.dp.toPx() }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            color = KevinColors.CodeBackground,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, KevinColors.Border),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (members.isEmpty()) {
                    Text(
                        text = "No active members yet — switch to Board or pull down to refresh.",
                        style = MaterialTheme.typography.bodySmall,
                        color = KevinColors.TextSecondary,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                    )
                } else {
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(members) {
                                detectTapGestures { tap ->
                                    val w = size.width.toFloat()
                                    val h = size.height.toFloat()
                                    val radius = computeHiveRadiusPx(w, h, members.size, minRadiusPx, maxRadiusPx)
                                    val centers = HiveLayoutGeometry.computeHexCenters(
                                        count = members.size,
                                        centerX = w / 2f,
                                        centerY = h / 2f,
                                        hexRadius = radius,
                                    )
                                    val hitIdx = HiveLayoutGeometry.hitTestHex(tap.x, tap.y, centers, radius)
                                    if (hitIdx != null && hitIdx in members.indices) {
                                        onSelectMember(members[hitIdx])
                                    }
                                }
                            },
                    ) {
                        val radius = computeHiveRadiusPx(
                            width = size.width,
                            height = size.height,
                            memberCount = members.size,
                            minRadiusPx = minRadiusPx,
                            maxRadiusPx = maxRadiusPx,
                        )
                        val centers = HiveLayoutGeometry.computeHexCenters(
                            count = members.size,
                            centerX = size.width / 2f,
                            centerY = size.height / 2f,
                            hexRadius = radius,
                        )
                        val radiusDp = radius / density.density
                        val maxChars = if (radiusDp < 30f) 7 else 9
                        val labelFontSize = (radiusDp * 0.24f).coerceIn(8.5f, 12.5f).sp
                        val maxTextWidthPx = (radius * 1.56f).toInt().coerceAtLeast(1)

                        members.forEachIndexed { idx, member ->
                            val (cx, cy) = centers[idx]
                            val visual = member.visualState()
                            val ringColor = visual.color
                            val isSelected = member.name == selectedMemberName
                            val isCoordinator = idx == 0 || member.role.equals("coordinator", ignoreCase = true)

                            val hexPath = Path().apply {
                                for (i in 0 until 6) {
                                    val angle = PI / 3.0 * i - PI / 6.0
                                    val px = cx + radius * cos(angle).toFloat()
                                    val py = cy + radius * sin(angle).toFloat()
                                    if (i == 0) moveTo(px, py) else lineTo(px, py)
                                }
                                close()
                            }

                            drawPath(
                                path = hexPath,
                                color = ringColor.copy(alpha = if (isSelected) 0.30f else 0.14f),
                            )
                            drawPath(
                                path = hexPath,
                                color = ringColor,
                                style = Stroke(width = if (isSelected) 4.5f else 2.5f),
                            )

                            if (isSelected) {
                                val highlightRadius = radius + 4.5f
                                val highlightPath = Path().apply {
                                    for (i in 0 until 6) {
                                        val angle = PI / 3.0 * i - PI / 6.0
                                        val px = cx + highlightRadius * cos(angle).toFloat()
                                        val py = cy + highlightRadius * sin(angle).toFloat()
                                        if (i == 0) moveTo(px, py) else lineTo(px, py)
                                    }
                                    close()
                                }
                                drawPath(
                                    path = highlightPath,
                                    color = KevinColors.TextPrimary,
                                    style = Stroke(width = 2.4f),
                                )
                            }

                            // Status dot near upper vertex
                            drawCircle(
                                color = ringColor,
                                radius = (radius * 0.11f).coerceAtLeast(3f),
                                center = Offset(cx, cy - radius * 0.42f),
                            )

                            val shortName = HiveLayoutGeometry.abbreviateLabel(member.name, maxChars = maxChars)
                            val measured = textMeasurer.measure(
                                text = AnnotatedString(shortName),
                                style = TextStyle(
                                    color = KevinColors.TextPrimary,
                                    fontSize = labelFontSize,
                                    fontWeight = if (isSelected || isCoordinator) FontWeight.SemiBold else FontWeight.Medium,
                                    fontFamily = FontFamily.Monospace,
                                ),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                constraints = Constraints(maxWidth = maxTextWidthPx),
                            )
                            drawText(
                                textLayoutResult = measured,
                                topLeft = Offset(
                                    x = cx - measured.size.width / 2f,
                                    y = cy - measured.size.height / 2f + radius * 0.10f,
                                ),
                            )
                        }
                    }
                }
            }
        }

        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            HiveMemberVisualState.entries.forEach { state ->
                HiveLegendItem(label = state.label, color = state.color)
            }
            Text(
                text = "Tap a node to inspect",
                style = MaterialTheme.typography.labelSmall,
                color = KevinColors.TextMuted,
            )
        }
    }
}

@Composable
private fun HiveLegendItem(label: String, color: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = KevinColors.TextSecondary,
        )
    }
}

@Composable
fun SwarmMessageComposer(
    members: List<SwarmMember>,
    isSending: Boolean,
    errorMessage: String?,
    onSend: (text: String, targetAgent: String?) -> Unit,
    modifier: Modifier = Modifier,
    initialTargetAgent: String? = null,
) {
    var text by remember { mutableStateOf("") }
    var targetAgent by remember { mutableStateOf<String?>(initialTargetAgent) }

    LaunchedEffect(initialTargetAgent) {
        if (initialTargetAgent != null) {
            targetAgent = initialTargetAgent
        }
    }

    val activeMembers = remember(members) {
        members.filterNot { it.isKilled }
    }

    LaunchedEffect(activeMembers) {
        if (targetAgent != null && activeMembers.none { it.name == targetAgent }) {
            targetAgent = null
        }
    }

    Surface(
        color = KevinColors.Surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, KevinColors.Border),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                item(key = "__all__") {
                    val isAll = targetAgent == null
                    FilterChip(
                        selected = isAll,
                        onClick = { if (!isSending) targetAgent = null },
                        label = {
                            Text(
                                text = "All",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = KevinColors.AccentSoft,
                            selectedLabelColor = KevinColors.Accent,
                        ),
                    )
                }
                items(activeMembers, key = { it.name }) { member ->
                    val isTargeted = targetAgent == member.name
                    FilterChip(
                        selected = isTargeted,
                        onClick = {
                            if (!isSending) {
                                targetAgent = if (isTargeted) null else member.name
                            }
                        },
                        label = {
                            Text(
                                text = "@${member.name}",
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = KevinColors.AccentSoft,
                            selectedLabelColor = KevinColors.Accent,
                        ),
                    )
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Surface(
                    color = KevinColors.StatusError.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, KevinColors.StatusError.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = KevinColors.StatusError,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    enabled = !isSending,
                    placeholder = {
                        Text(
                            text = if (targetAgent == null) "Post to room..." else "Message @$targetAgent...",
                            style = MaterialTheme.typography.bodySmall,
                            color = KevinColors.TextMuted,
                        )
                    },
                    textStyle = MaterialTheme.typography.bodySmall,
                    maxLines = 4,
                    modifier = Modifier.weight(1f),
                )
                val canSend = !isSending && text.isNotBlank()
                Surface(
                    color = if (canSend) KevinColors.Accent else KevinColors.SurfaceHighlight,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = canSend) {
                            val trimmed = text.trim()
                            if (trimmed.isNotEmpty()) {
                                onSend(trimmed, targetAgent)
                                text = ""
                            }
                        },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isSending) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = Color.White,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Send",
                                tint = if (canSend) Color.White else KevinColors.TextMuted,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SwarmWorkerInspectorSheet(
    member: SwarmMember,
    isCliRoom: Boolean,
    workerLogs: String?,
    isLoadingLogs: Boolean,
    recentPosts: List<SwarmBoardPost>,
    onRefreshLogs: () -> Unit,
    onMentionInBoard: ((String) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val visual = member.visualState()
    val elapsedText = remember(member.updatedAt) { formatMemberElapsed(member.updatedAt) }
    val memberPosts = remember(recentPosts, member.name) {
        val mentionToken = "@${member.name}".lowercase()
        recentPosts.filter { post ->
            post.displayAuthor.equals(member.name, ignoreCase = true) ||
                post.to.equals(member.name, ignoreCase = true) ||
                post.displayBody.lowercase().contains(mentionToken)
        }.reversed()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = KevinColors.Surface,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, KevinColors.Border),
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(min = 260.dp, max = 680.dp)
                .imePadding(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(visual.color),
                    )
                    Text(
                        text = member.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = KevinColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    InspectorBadge(text = visual.label, color = visual.color)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = KevinColors.TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                // Meta line: role, model, harness, elapsed
                val metaParts = listOfNotNull(
                    member.role.takeIf { it.isNotBlank() },
                    member.model?.takeIf { it.isNotBlank() },
                    member.harness?.takeIf { it.isNotBlank() },
                    elapsedText?.takeIf { it.isNotBlank() }?.let { "updated $it" },
                    if (member.steps > 0) "${member.steps} steps" else null,
                    "${member.posts} posts",
                )
                if (metaParts.isNotEmpty()) {
                    Text(
                        text = metaParts.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = KevinColors.TextSecondary,
                    )
                }

                member.activity?.takeIf { it.isNotBlank() }?.let { activity ->
                    Text(
                        text = activity,
                        style = MaterialTheme.typography.bodySmall,
                        color = KevinColors.TextPrimary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (member.failure != null || visual == HiveMemberVisualState.FAILED) {
                    val failureDetail = member.failure?.detail?.takeIf { it.isNotBlank() }
                        ?: member.failure?.kind?.takeIf { it.isNotBlank() }
                        ?: "Worker reported an error."
                    Surface(
                        color = KevinColors.StatusError.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, KevinColors.StatusError.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = KevinColors.StatusError,
                                modifier = Modifier.size(17.dp),
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                member.failure?.kind?.takeIf { it.isNotBlank() }?.let { kind ->
                                    Text(
                                        text = kind.uppercase(),
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = KevinColors.StatusError,
                                    )
                                }
                                Text(
                                    text = failureDetail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = KevinColors.StatusError,
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = KevinColors.Border.copy(alpha = 0.6f))

                if (isCliRoom) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "WORKER LOGS",
                            style = MaterialTheme.typography.labelMedium,
                            color = KevinColors.TextMuted,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            CompactCopyChip(
                                textToCopy = workerLogs.orEmpty(),
                                label = "Copy",
                            )
                            IconButton(
                                onClick = onRefreshLogs,
                                enabled = !isLoadingLogs,
                                modifier = Modifier.size(28.dp),
                            ) {
                                if (isLoadingLogs) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(15.dp),
                                        strokeWidth = 2.dp,
                                        color = KevinColors.Accent,
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "Refresh logs",
                                        tint = KevinColors.TextSecondary,
                                        modifier = Modifier.size(17.dp),
                                    )
                                }
                            }
                        }
                    }

                    Surface(
                        color = KevinColors.CodeBackground,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, KevinColors.Border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(min = 140.dp, max = 340.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                        ) {
                            when {
                                isLoadingLogs && workerLogs.isNullOrBlank() -> {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(120.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(22.dp),
                                            strokeWidth = 2.dp,
                                            color = KevinColors.Accent,
                                        )
                                    }
                                }

                                workerLogs.isNullOrBlank() -> {
                                    Text(
                                        text = "No worker logs captured yet.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = KevinColors.TextMuted,
                                    )
                                }

                                else -> {
                                    SelectionContainer {
                                        Text(
                                            text = workerLogs,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = FontFamily.Monospace,
                                            ),
                                            color = KevinColors.TextPrimary,
                                            softWrap = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .verticalScroll(rememberScrollState()),
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Text(
                        text = "RECENT BOARD POSTS (${memberPosts.size})",
                        style = MaterialTheme.typography.labelMedium,
                        color = KevinColors.TextMuted,
                    )
                    if (memberPosts.isEmpty()) {
                        Surface(
                            color = KevinColors.CodeBackground,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, KevinColors.Border),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "No posts from or mentioning @${member.name} yet.",
                                style = MaterialTheme.typography.bodySmall,
                                color = KevinColors.TextMuted,
                                modifier = Modifier.padding(14.dp),
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .heightIn(max = 340.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(memberPosts, key = { it.stableKey }) { post ->
                                InspectorPostRow(post = post)
                            }
                        }
                    }
                }

                // Footer actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Close", color = KevinColors.TextSecondary)
                    }
                    if (isCliRoom && onMentionInBoard != null) {
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = {
                                onMentionInBoard(member.name)
                                onDismiss()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = KevinColors.Accent,
                                contentColor = Color.White,
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Text("Message @${member.name}")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InspectorBadge(text: String, color: Color) {
    Surface(
        color = color.copy(alpha = 0.15f),
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f)),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun InspectorPostRow(post: SwarmBoardPost) {
    Surface(
        color = KevinColors.SurfaceElevated,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, KevinColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val heading = buildString {
                    append(post.displayAuthor)
                    if (post.to.isNotBlank()) append(" → ${post.to}")
                }
                Text(
                    text = heading,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = KevinColors.Accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = post.displayTime ?: "#${post.seq}",
                    style = MaterialTheme.typography.labelSmall,
                    color = KevinColors.TextMuted,
                )
                CompactCopyChip(textToCopy = post.displayBody)
            }
            SelectionContainer {
                Text(
                    text = post.displayBody,
                    style = MaterialTheme.typography.bodySmall,
                    color = KevinColors.TextPrimary,
                    softWrap = true,
                )
            }
        }
    }
}

private fun formatMemberElapsed(updatedAt: String?): String? {
    val raw = updatedAt?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val epochMs = raw.toLongOrNull()?.let { numeric ->
        if (numeric in 1L..9_999_999_999L) numeric * 1000L else numeric
    } ?: runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
    return if (epochMs != null && epochMs > 0L) {
        formatRelativeTime(epochMs).ifBlank { raw }
    } else {
        raw
    }
}
