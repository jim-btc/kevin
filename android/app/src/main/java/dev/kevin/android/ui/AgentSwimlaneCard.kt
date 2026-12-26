package dev.kevin.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.kevin.android.model.SwarmMember
import dev.kevin.android.model.SwarmRoomSnapshot
import dev.kevin.android.ui.theme.ChatVisualPalette
import dev.kevin.android.ui.theme.KevinColors
import java.time.Instant
import kotlin.math.ceil

enum class SwimlaneFilter(val label: String) {
    ALL("All"),
    ACTIVE("Active"),
    DONE("Done"),
    FAILED("Failed"),
}

data class SwimlaneTimeAxis(
    val totalSeconds: Long,
    val tickStepSeconds: Long,
    val ticks: List<Long>,
    val formattedTicks: List<String>,
)

data class SwimlaneSummary(
    val activeLanes: List<SwarmMember>,
    val workingCount: Int,
    val blockedOrErrorCount: Int,
    val handoffCount: Int,
    val handoffLabel: String,
)

data class SwimlaneMemberBar(
    val member: SwarmMember,
    val displayName: String,
    val startFraction: Float,
    val widthFraction: Float,
    val durationSeconds: Long,
    val latestPostText: String?,
)

private val SNAPPED_TICK_STEPS_SECONDS: LongArray = longArrayOf(
    5L, 10L, 15L, 30L,
    60L, 120L, 300L, 600L, 900L, 1800L,
    3600L, 7200L, 21600L, 43200L, 86400L,
)

/**
 * Snaps an arbitrary timeline span to human-readable intervals (`10s`, `15s`, `1m`, `5m`, `1h`, ...)
 * with 3–5 evenly spaced gridline ticks (ported from upstream `STRML/kevin` commit `91b8fff`).
 */
fun computeSnappedSwimlaneAxis(spanSeconds: Long): SwimlaneTimeAxis {
    val safeSpan = spanSeconds.coerceAtLeast(10L)
    val chosenStep = SNAPPED_TICK_STEPS_SECONDS.firstOrNull { step ->
        ceil(safeSpan.toDouble() / step.toDouble()).toInt() <= 4
    } ?: SNAPPED_TICK_STEPS_SECONDS.last()
    val tickCount = ceil(safeSpan.toDouble() / chosenStep.toDouble()).toInt().coerceIn(2, 5)
    val total = tickCount * chosenStep
    val ticks = (0..tickCount).map { it * chosenStep }
    return SwimlaneTimeAxis(
        totalSeconds = total,
        tickStepSeconds = chosenStep,
        ticks = ticks,
        formattedTicks = ticks.map { formatCompactDuration(it) },
    )
}

fun formatCompactDuration(seconds: Long): String {
    val s = seconds.coerceAtLeast(0L)
    return when {
        s < 60L -> "${s}s"
        s < 3600L -> {
            val mins = s / 60L
            val rem = s % 60L
            if (rem == 0L) "${mins}m" else "${mins}m ${rem}s"
        }
        else -> {
            val hrs = s / 3600L
            val mins = (s % 3600L) / 60L
            if (mins == 0L) "${hrs}h" else "${hrs}h ${mins}m"
        }
    }
}

fun isSwimlaneMemberFailed(member: SwarmMember): Boolean =
    member.isStuck || member.status.equals("error", ignoreCase = true) || member.failure != null

fun isSwimlaneMemberActive(member: SwarmMember): Boolean =
    !isSwimlaneMemberFailed(member) && member.status.equals("working", ignoreCase = true)

fun filterSwimlaneMembers(members: List<SwarmMember>, filter: SwimlaneFilter): List<SwarmMember> =
    when (filter) {
        SwimlaneFilter.ALL -> members
        SwimlaneFilter.ACTIVE -> members.filter { isSwimlaneMemberActive(it) }
        SwimlaneFilter.DONE -> members.filter { !isSwimlaneMemberActive(it) && !isSwimlaneMemberFailed(it) }
        SwimlaneFilter.FAILED -> members.filter { isSwimlaneMemberFailed(it) }
    }

internal fun parseIsoTimestampMs(raw: String?): Long? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return runCatching { Instant.parse(trimmed).toEpochMilli() }.getOrNull()
        ?: trimmed.toLongOrNull()?.let { if (it < 10_000_000_000L) it * 1000L else it }
}

internal fun computeSwimlaneTimeline(
    room: SwarmRoomSnapshot,
    lanes: List<SwarmMember>,
    nowMs: Long = System.currentTimeMillis(),
): Pair<SwimlaneTimeAxis, List<SwimlaneMemberBar>> {
    val postsByAuthor = HashMap<String, MutableList<Pair<Long?, String>>>()
    var earliestPostMs: Long? = null
    var latestPostMs: Long? = null

    for (post in room.visiblePosts) {
        val authorKey = post.displayAuthor.trim().lowercase()
        val ts = parseIsoTimestampMs(post.displayTime)
        if (ts != null) {
            if (earliestPostMs == null || ts < earliestPostMs) earliestPostMs = ts
            if (latestPostMs == null || ts > latestPostMs) latestPostMs = ts
        }
        if (authorKey.isNotEmpty()) {
            postsByAuthor.getOrPut(authorKey) { mutableListOf() }.add(ts to post.displayBody)
        }
    }

    val memberUpdated = lanes.mapNotNull { parseIsoTimestampMs(it.updatedAt) }
    val minStartMs = listOfNotNull(earliestPostMs, memberUpdated.minOrNull()).minOrNull()
        ?: (nowMs - 60_000L)
    val maxEndMs = listOfNotNull(
        latestPostMs,
        memberUpdated.maxOrNull(),
        if (lanes.any { isSwimlaneMemberActive(it) }) nowMs else null,
    ).maxOrNull()?.coerceAtLeast(minStartMs + 10_000L)
        ?: nowMs

    val spanSec = ((maxEndMs - minStartMs) / 1000L).coerceAtLeast(10L)
    val axis = computeSnappedSwimlaneAxis(spanSec)
    val axisSpanMs = (axis.totalSeconds * 1000L).coerceAtLeast(10_000L)

    val bars = lanes.mapIndexed { idx, member ->
        val name = member.name.trim().ifBlank { member.role.trim().ifBlank { "lane-${idx + 1}" } }
        val key = name.lowercase()
        val memberPosts = postsByAuthor[key].orEmpty()
        val postTimes = memberPosts.mapNotNull { it.first }
        val updatedTs = parseIsoTimestampMs(member.updatedAt)

        val startMs = postTimes.minOrNull() ?: updatedTs ?: minStartMs
        val endMs = when {
            isSwimlaneMemberActive(member) -> maxEndMs
            postTimes.isNotEmpty() -> maxOf(postTimes.max(), updatedTs ?: postTimes.max())
            updatedTs != null -> updatedTs
            else -> minStartMs + ((axisSpanMs / (lanes.size + 1).coerceAtLeast(1)) * (idx + 1))
        }.coerceAtLeast(startMs)

        val startFrac = ((startMs - minStartMs).toFloat() / axisSpanMs.toFloat()).coerceIn(0f, 0.90f)
        val rawWidth = ((endMs - startMs).toFloat() / axisSpanMs.toFloat()).coerceAtLeast(0.10f)
        val widthFrac = rawWidth.coerceAtMost(1f - startFrac)
        val durSec = ((endMs - startMs) / 1000L).coerceAtLeast(
            if (member.steps > 0) (member.steps * 4L) else 0L,
        )
        val latestPost = memberPosts.lastOrNull { it.second.isNotBlank() }?.second?.trim()

        SwimlaneMemberBar(
            member = member,
            displayName = name,
            startFraction = startFrac,
            widthFraction = widthFrac,
            durationSeconds = durSec,
            latestPostText = latestPost,
        )
    }
    return axis to bars
}

/**
 * Computes lane counts and speaker handoffs for a swarm/subagent room.
 * Shows `"0 handoffs"` for a single-lane room (matching upstream `STRML/kevin` commit `2d161ed`).
 */
fun computeSwimlaneSummary(room: SwarmRoomSnapshot): SwimlaneSummary {
    val nonKilled = room.members.filterNot { it.isKilled || it.status.equals("killed", ignoreCase = true) }
    val lanes = if (nonKilled.isNotEmpty()) nonKilled else room.members
    val working = maxOf(room.workingCount, lanes.count { it.status.equals("working", ignoreCase = true) })
    val blocked = maxOf(
        room.stuckOrErrorCount,
        lanes.count { isSwimlaneMemberFailed(it) },
    )
    val handoffs = if (lanes.size <= 1) {
        0
    } else {
        var transitions = 0
        var prevSpeaker: String? = null
        for (post in room.posts) {
            val speaker = post.displayAuthor.trim().lowercase()
            if (speaker.isEmpty()) continue
            if (prevSpeaker != null && prevSpeaker != speaker) {
                transitions++
            }
            prevSpeaker = speaker
        }
        transitions
    }
    val label = if (handoffs == 1) "1 handoff" else "$handoffs handoffs"
    return SwimlaneSummary(
        activeLanes = lanes,
        workingCount = working,
        blockedOrErrorCount = blocked,
        handoffCount = handoffs,
        handoffLabel = label,
    )
}

/**
 * Collapsible subagent & swarm swimlane overview card shown in the Agents tab
 * (ported from upstream `STRML/kevin` commits `953e451`, `1011eeb`, `2d161ed`, `3b6b203`, `91b8fff`).
 */
@Composable
fun AgentsSwimlaneCard(
    swarms: List<SwarmRoomSnapshot>,
    onInspectSwarm: (SwarmRoomSnapshot) -> Unit,
    onOpenFullSwarm: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (swarms.isEmpty()) return

    val activeSwarms = remember(swarms) {
        swarms.sortedByDescending { (it.workingCount * 100) + (it.stuckOrErrorCount * 50) + it.memberCount }
    }
    val totalWorking = remember(activeSwarms) { activeSwarms.sumOf { it.workingCount } }
    val totalBlocked = remember(activeSwarms) { activeSwarms.sumOf { it.stuckOrErrorCount } }
    val totalLanes = remember(activeSwarms) {
        activeSwarms.sumOf { computeSwimlaneSummary(it).activeLanes.size }
    }
    var expanded by rememberSaveable { mutableStateOf(totalWorking > 0 || totalBlocked > 0) }

    val borderColor = when {
        totalBlocked > 0 -> ChatVisualPalette.AmberPillBorder
        totalWorking > 0 -> ChatVisualPalette.EmeraldPillBorder
        else -> KevinColors.Border
    }

    Surface(
        color = ChatVisualPalette.SurfaceElevated,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(ChatVisualPalette.VioletBadgeFill),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Hub,
                        contentDescription = null,
                        tint = ChatVisualPalette.VioletBadgeInk,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Subagent Swimlanes",
                            style = MaterialTheme.typography.titleSmall,
                            color = ChatVisualPalette.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Surface(
                            color = ChatVisualPalette.VioletBadgeFill,
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text(
                                text = "$totalLanes",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = ChatVisualPalette.VioletBadgeInk,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                        }
                    }
                    val subtitle = buildString {
                        append("${activeSwarms.size} ")
                        append(if (activeSwarms.size == 1) "swarm" else "swarms")
                        if (totalWorking > 0) append(" · $totalWorking working")
                        if (totalBlocked > 0) append(" · $totalBlocked stuck")
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (totalBlocked > 0) ChatVisualPalette.AmberInk else ChatVisualPalette.MutedInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandMore else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = if (expanded) "Collapse swimlanes" else "Expand swimlanes",
                    tint = ChatVisualPalette.MutedInk,
                    modifier = Modifier.size(20.dp),
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HorizontalDivider(color = ChatVisualPalette.DividerLine)
                    activeSwarms.take(4).forEach { room ->
                        val summary = remember(room) { computeSwimlaneSummary(room) }
                        Surface(
                            onClick = { onInspectSwarm(room) },
                            color = ChatVisualPalette.Canvas,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, ChatVisualPalette.ToolBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = room.displayTitle,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = ChatVisualPalette.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = summary.handoffLabel,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                        color = ChatVisualPalette.MutedInk,
                                    )
                                }
                                summary.activeLanes.forEach { member ->
                                    SwimlaneMemberRow(member = member)
                                }
                            }
                        }
                    }
                    if (activeSwarms.size == 1) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            Surface(
                                onClick = { onOpenFullSwarm(activeSwarms.first().brain) },
                                color = ChatVisualPalette.EmeraldPillFill,
                                shape = RoundedCornerShape(999.dp),
                                border = BorderStroke(1.dp, ChatVisualPalette.EmeraldPillBorder),
                            ) {
                                Text(
                                    text = "Open Swarm Board →",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = ChatVisualPalette.Emerald,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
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
private fun SwimlaneMemberRow(member: SwarmMember) {
    val dotColor = when {
        isSwimlaneMemberFailed(member) -> ChatVisualPalette.AmberInk
        isSwimlaneMemberActive(member) -> ChatVisualPalette.Emerald
        else -> ChatVisualPalette.DimInk
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Text(
            text = member.name.ifBlank { member.role },
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
            ),
            color = ChatVisualPalette.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(0.45f),
        )
        val detail = member.activity?.takeIf { it.isNotBlank() }
            ?: member.status.replaceFirstChar { it.uppercase() }
        Text(
            text = detail,
            style = MaterialTheme.typography.labelSmall,
            color = if (isSwimlaneMemberActive(member)) {
                ChatVisualPalette.EmeraldPillInk
            } else {
                ChatVisualPalette.MutedInk
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(0.55f),
        )
    }
}

/**
 * Redesigned Swimlane detail sheet with snapped time axis intervals (`10s`, `1m`, `5m`, `1h`, ...),
 * status filter pills (`All / Active / Done / Failed`), real worker names + bar durations,
 * full visibility of every worker, and an always-populated worker inspector + expandable worker cards
 * (ported from upstream `STRML/kevin` commits `3b6b203` & `91b8fff`).
 */
@Composable
fun AgentSwimlaneSheetDialog(
    room: SwarmRoomSnapshot,
    onOpenFullSwarm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val summary = remember(room) { computeSwimlaneSummary(room) }
    var selectedFilter by rememberSaveable(room.brain) { mutableStateOf(SwimlaneFilter.ALL) }
    val filteredLanes = remember(summary.activeLanes, selectedFilter) {
        filterSwimlaneMembers(summary.activeLanes, selectedFilter)
    }
    val (axis, bars) = remember(room, filteredLanes) {
        computeSwimlaneTimeline(room, filteredLanes)
    }
    var selectedWorkerName by remember(room.brain, filteredLanes) {
        mutableStateOf(
            bars.firstOrNull { isSwimlaneMemberActive(it.member) }?.displayName
                ?: bars.firstOrNull()?.displayName,
        )
    }
    val selectedBar = remember(bars, selectedWorkerName) {
        bars.firstOrNull { it.displayName == selectedWorkerName } ?: bars.firstOrNull()
    }
    val expandedWorkers = remember(room.brain) { mutableStateMapOf<String, Boolean>() }

    val filterCounts = remember(summary.activeLanes) {
        SwimlaneFilter.entries.associateWith { filter ->
            filterSwimlaneMembers(summary.activeLanes, filter).size
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 20.dp),
            color = ChatVisualPalette.SurfaceElevated,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, ChatVisualPalette.EmeraldPillBorder),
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
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = room.displayTitle,
                            style = MaterialTheme.typography.titleMedium,
                            color = ChatVisualPalette.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${summary.activeLanes.size} workers · ${summary.workingCount} active · ${summary.handoffLabel}",
                            style = MaterialTheme.typography.bodySmall,
                            color = ChatVisualPalette.MutedInk,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = ChatVisualPalette.MutedInk,
                        )
                    }
                }

                // Status filter pills (All / Active / Done / Failed)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SwimlaneFilter.entries.forEach { filter ->
                        val count = filterCounts[filter] ?: 0
                        val active = filter == selectedFilter
                        Surface(
                            onClick = { selectedFilter = filter },
                            color = if (active) ChatVisualPalette.EmeraldPillFill else ChatVisualPalette.Canvas,
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(
                                1.dp,
                                if (active) ChatVisualPalette.EmeraldPillBorder else ChatVisualPalette.ToolBorder,
                            ),
                        ) {
                            Text(
                                text = "${filter.label} ($count)",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = if (active) ChatVisualPalette.Emerald else ChatVisualPalette.MutedInk,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }

                HorizontalDivider(color = ChatVisualPalette.DividerLine)

                // Scrollable Gantt swimlanes + inspector + expandable worker cards (NO row cutoff!)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (bars.isEmpty()) {
                        Text(
                            text = "No workers match '${selectedFilter.label}'.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ChatVisualPalette.MutedInk,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    } else {
                        // Snapped time axis header
                        Surface(
                            color = ChatVisualPalette.Canvas,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, ChatVisualPalette.ToolBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "WORKER",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                        ),
                                        color = ChatVisualPalette.DimInk,
                                        modifier = Modifier.width(88.dp),
                                    )
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        axis.formattedTicks.forEach { tick ->
                                            Text(
                                                text = tick,
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    fontSize = 9.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                ),
                                                color = ChatVisualPalette.DimInk,
                                            )
                                        }
                                    }
                                }

                                // Every worker rendered as a tappable Gantt lane bar
                                bars.forEach { bar ->
                                    val isSelected = bar.displayName == selectedBar?.displayName
                                    val barColor = when {
                                        isSwimlaneMemberFailed(bar.member) -> KevinColors.StatusError
                                        isSwimlaneMemberActive(bar.member) -> ChatVisualPalette.Emerald
                                        else -> ChatVisualPalette.VioletBadgeInk
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(
                                                if (isSelected) ChatVisualPalette.SurfaceElevated else ChatVisualPalette.Canvas,
                                            )
                                            .clickable { selectedWorkerName = bar.displayName }
                                            .padding(vertical = 4.dp, horizontal = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = bar.displayName,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                            ),
                                            color = if (isSelected) ChatVisualPalette.TextPrimary else ChatVisualPalette.MutedInk,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.width(82.dp),
                                        )
                                        Row(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(18.dp)
                                                .clip(RoundedCornerShape(5.dp))
                                                .background(ChatVisualPalette.ToolSurface),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            if (bar.startFraction > 0.01f) {
                                                Spacer(modifier = Modifier.weight(bar.startFraction))
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .weight(bar.widthFraction.coerceAtLeast(0.10f))
                                                    .height(18.dp)
                                                    .clip(RoundedCornerShape(5.dp))
                                                    .background(barColor.copy(alpha = if (isSelected) 0.92f else 0.72f))
                                                    .padding(horizontal = 5.dp),
                                                contentAlignment = Alignment.CenterStart,
                                            ) {
                                                Text(
                                                    text = if (bar.durationSeconds > 0L) {
                                                        formatCompactDuration(bar.durationSeconds)
                                                    } else {
                                                        bar.member.status
                                                    },
                                                    style = MaterialTheme.typography.labelSmall.copy(
                                                        fontSize = 9.sp,
                                                        fontFamily = FontFamily.Monospace,
                                                        fontWeight = FontWeight.SemiBold,
                                                    ),
                                                    color = ChatVisualPalette.Canvas,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Clip,
                                                )
                                            }
                                            val trailing = (1f - bar.startFraction - bar.widthFraction).coerceAtLeast(0f)
                                            if (trailing > 0.01f) {
                                                Spacer(modifier = Modifier.weight(trailing))
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Always-populated selected-worker inspector
                        selectedBar?.let { sel ->
                            Surface(
                                color = ChatVisualPalette.Canvas,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, ChatVisualPalette.EmeraldPillBorder),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = "INSPECTING · ${sel.displayName}",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = FontFamily.Monospace,
                                            ),
                                            color = ChatVisualPalette.Emerald,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = sel.member.status.uppercase(),
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                            color = if (isSwimlaneMemberFailed(sel.member)) {
                                                KevinColors.StatusError
                                            } else {
                                                ChatVisualPalette.MutedInk
                                            },
                                        )
                                    }
                                    val meta = listOfNotNull(
                                        sel.member.model?.takeIf { it.isNotBlank() },
                                        sel.member.harness?.takeIf { it.isNotBlank() },
                                        sel.member.track?.takeIf { it.isNotBlank() },
                                        if (sel.member.steps > 0) "${sel.member.steps} steps" else null,
                                        if (sel.member.posts > 0) "${sel.member.posts} posts" else null,
                                    ).joinToString(" · ")
                                    if (meta.isNotEmpty()) {
                                        Text(
                                            text = meta,
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                            color = ChatVisualPalette.DimInk,
                                        )
                                    }
                                    val liveDetail = sel.member.failure?.detail?.takeIf { it.isNotBlank() }
                                        ?: sel.member.activity?.takeIf { it.isNotBlank() }
                                        ?: sel.latestPostText
                                        ?: "No activity reported yet."
                                    Text(
                                        text = liveDetail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (sel.member.failure != null) {
                                            KevinColors.StatusError
                                        } else {
                                            ChatVisualPalette.TextPrimary
                                        },
                                        maxLines = 4,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        // Expandable per-worker activity list
                        Text(
                            text = "WORKERS (${bars.size})",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp,
                            ),
                            color = ChatVisualPalette.MutedInk,
                        )
                        bars.forEach { bar ->
                            val isExpanded = expandedWorkers[bar.displayName] == true
                            Surface(
                                color = ChatVisualPalette.Canvas,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, ChatVisualPalette.ToolBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedWorkerName = bar.displayName
                                        expandedWorkers[bar.displayName] = !isExpanded
                                    },
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    SwimlaneMemberRow(member = bar.member)
                                    val meta = listOfNotNull(
                                        bar.member.model?.takeIf { it.isNotBlank() },
                                        if (bar.durationSeconds > 0L) formatCompactDuration(bar.durationSeconds) else null,
                                        if (bar.member.steps > 0) "${bar.member.steps} steps" else null,
                                        if (bar.member.posts > 0) "${bar.member.posts} posts" else null,
                                    ).joinToString(" · ")
                                    if (meta.isNotEmpty()) {
                                        Text(
                                            text = meta,
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                            color = ChatVisualPalette.DimInk,
                                        )
                                    }
                                    if (isExpanded) {
                                        bar.latestPostText?.let { postBody ->
                                            HorizontalDivider(
                                                color = ChatVisualPalette.DividerLine,
                                                modifier = Modifier.padding(vertical = 2.dp),
                                            )
                                            Text(
                                                text = postBody,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = ChatVisualPalette.MutedInk,
                                                maxLines = 5,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        bar.member.failure?.detail?.takeIf { it.isNotBlank() }?.let { fail ->
                                            Text(
                                                text = "Error: $fail",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = KevinColors.StatusError,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(2.dp))
                Button(
                    onClick = {
                        onDismiss()
                        onOpenFullSwarm()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ChatVisualPalette.Emerald,
                        contentColor = ChatVisualPalette.EmeraldOnAccent,
                    ),
                ) {
                    Icon(Icons.Default.Hub, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Open Full Swarm Board", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
