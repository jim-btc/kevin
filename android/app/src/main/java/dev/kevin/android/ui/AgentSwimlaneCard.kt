package dev.kevin.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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

data class SwimlaneSummary(
    val activeLanes: List<SwarmMember>,
    val workingCount: Int,
    val blockedOrErrorCount: Int,
    val handoffCount: Int,
    val handoffLabel: String,
)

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
        lanes.count { it.isStuck || it.status.equals("error", ignoreCase = true) || it.failure != null },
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
 * (ported from upstream `STRML/kevin` commits `953e451`, `1011eeb`, `2d161ed`, `3b6b203`).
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
                                summary.activeLanes.take(5).forEach { member ->
                                    SwimlaneMemberRow(member = member)
                                }
                                if (summary.activeLanes.size > 5) {
                                    Text(
                                        text = "+${summary.activeLanes.size - 5} more lanes…",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ChatVisualPalette.Emerald,
                                    )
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
        member.isStuck || member.status.equals("error", ignoreCase = true) || member.failure != null ->
            ChatVisualPalette.AmberInk
        member.status.equals("working", ignoreCase = true) -> ChatVisualPalette.Emerald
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
            color = if (member.status.equals("working", ignoreCase = true)) {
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
 * Explicit swimlane detail dialog opened from the Agents tab (upstream `3b6b203`).
 */
@Composable
fun AgentSwimlaneSheetDialog(
    room: SwarmRoomSnapshot,
    onOpenFullSwarm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val summary = remember(room) { computeSwimlaneSummary(room) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
            color = ChatVisualPalette.SurfaceElevated,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, ChatVisualPalette.EmeraldPillBorder),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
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
                            text = "${summary.activeLanes.size} lanes · ${summary.workingCount} working · ${summary.handoffLabel}",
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

                HorizontalDivider(color = ChatVisualPalette.DividerLine)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    summary.activeLanes.forEach { member ->
                        Surface(
                            color = ChatVisualPalette.Canvas,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, ChatVisualPalette.ToolBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                SwimlaneMemberRow(member = member)
                                val meta = listOfNotNull(
                                    member.model?.takeIf { it.isNotBlank() },
                                    if (member.steps > 0) "${member.steps} steps" else null,
                                    if (member.posts > 0) "${member.posts} posts" else null,
                                ).joinToString(" · ")
                                if (meta.isNotEmpty()) {
                                    Text(
                                        text = meta,
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        color = ChatVisualPalette.DimInk,
                                    )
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
