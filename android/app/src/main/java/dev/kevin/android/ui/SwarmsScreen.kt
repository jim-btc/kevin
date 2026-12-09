package dev.kevin.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kevin.android.model.ConnectionState
import dev.kevin.android.model.SwarmBoardPost
import dev.kevin.android.model.SwarmMember
import dev.kevin.android.model.SwarmRoomSnapshot
import dev.kevin.android.model.SwarmSource
import dev.kevin.android.ui.theme.KevinColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private enum class SwarmViewMode(val label: String) {
    HIVE("Hive"),
    CARDS("Cards"),
    BOARD("Board"),
}

@Composable
fun SwarmsScreen(
    connectionState: ConnectionState,
    swarms: List<SwarmRoomSnapshot>,
    selectedSwarm: SwarmRoomSnapshot?,
    isLoading: Boolean,
    isRefreshingDetail: Boolean,
    onRefresh: () -> Unit,
    onRefreshSelected: () -> Unit,
    onSelectSwarm: (String) -> Unit,
    onClearSelection: () -> Unit,
) {
    if (selectedSwarm != null) {
        SwarmDetailView(
            swarm = selectedSwarm,
            isRefreshing = isRefreshingDetail,
            onBack = onClearSelection,
            onRefresh = onRefreshSelected,
        )
        return
    }

    KevinPullToRefreshBox(
        isRefreshing = isLoading,
        onRefresh = onRefresh,
        enabled = connectionState is ConnectionState.Connected,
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("Swarms", style = MaterialTheme.typography.titleLarge, color = KevinColors.TextPrimary)
                        Text(
                            text = "Antigravity native swarms & swarm CLI rooms",
                            style = MaterialTheme.typography.bodySmall,
                            color = KevinColors.TextSecondary,
                        )
                    }
                    if (connectionState is ConnectionState.Connected) {
                        RefreshHeaderButton(
                            isRefreshing = isLoading,
                            onClick = onRefresh,
                            contentDescription = "Refresh swarms",
                        )
                    }
                }
            }

            if (isLoading && swarms.isEmpty()) {
                item {
                    Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = KevinColors.Accent)
                    }
                }
            } else if (swarms.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = KevinColors.Surface),
                        border = BorderStroke(1.dp, KevinColors.Border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Default.Hub, contentDescription = null, tint = KevinColors.TextMuted, modifier = Modifier.size(34.dp))
                            Text("No active swarms found", style = MaterialTheme.typography.titleMedium, color = KevinColors.TextPrimary)
                            Text(
                                text = "Start a /swarm session in Antigravity on your Mac and pull down to refresh.",
                                style = MaterialTheme.typography.bodySmall,
                                color = KevinColors.TextSecondary,
                            )
                        }
                    }
                }
            } else {
                items(swarms, key = { it.brain }) { room ->
                    SwarmRoomCard(room = room, onClick = { onSelectSwarm(room.brain) })
                }
            }
        }
    }
}

@Composable
private fun SwarmRoomCard(room: SwarmRoomSnapshot, onClick: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = KevinColors.Surface),
        border = BorderStroke(
            1.dp,
            if (room.stuckOrErrorCount > 0) KevinColors.StatusNeedsYou.copy(alpha = 0.6f) else KevinColors.Border,
        ),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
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
                Icon(Icons.Default.Hub, contentDescription = null, tint = KevinColors.Accent, modifier = Modifier.size(18.dp))
                Text(
                    text = room.displayTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = KevinColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${room.memberCount} online",
                    style = MaterialTheme.typography.labelSmall,
                    color = KevinColors.TextSecondary,
                )
                if (room.lastActivityMs > 0L) {
                    Text(
                        text = formatRelativeTime(room.lastActivityMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = KevinColors.TextMuted,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SwarmPill(
                    text = if (room.source == SwarmSource.SWARM_CLI) {
                        room.keyPrefix?.takeIf { it.isNotBlank() } ?: "swarm"
                    } else {
                        "agy"
                    },
                    color = KevinColors.TextSecondary,
                )
                SwarmPill("${room.workingCount} working", KevinColors.StatusWorking)
                if (room.stuckOrErrorCount > 0) {
                    SwarmPill("${room.stuckOrErrorCount} alert", KevinColors.StatusNeedsYou)
                }
                SwarmPill("${room.postCount} posts", KevinColors.StatusReview)
            }
        }
    }
}

@Composable
private fun SwarmPill(text: String, color: Color) {
    Surface(
        color = color.copy(alpha = 0.14f),
        shape = RoundedCornerShape(999.dp),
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
private fun SwarmDetailView(
    swarm: SwarmRoomSnapshot,
    isRefreshing: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
) {
    var mode by remember { mutableStateOf(SwarmViewMode.HIVE) }
    var inspectedMember by remember(swarm.brain) { mutableStateOf<SwarmMember?>(swarm.members.firstOrNull()) }

    LaunchedEffect(swarm.brain, swarm.members) {
        val currentName = inspectedMember?.name
        inspectedMember = swarm.members.firstOrNull { it.name == currentName } ?: swarm.members.firstOrNull()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(KevinColors.Background),
    ) {
        Surface(
            color = KevinColors.Surface,
            border = BorderStroke(1.dp, KevinColors.Border),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = KevinColors.TextPrimary)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = swarm.displayTitle,
                        style = MaterialTheme.typography.titleSmall,
                        color = KevinColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${swarm.workingCount}/${swarm.memberCount} working · ${swarm.postCount} posts",
                        style = MaterialTheme.typography.labelSmall,
                        color = KevinColors.TextSecondary,
                    )
                }
                RefreshHeaderButton(
                    isRefreshing = isRefreshing,
                    onClick = onRefresh,
                    contentDescription = "Refresh swarm",
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SwarmViewMode.entries.forEach { m ->
                FilterChip(
                    selected = mode == m,
                    onClick = { mode = m },
                    label = { Text(m.label) },
                )
            }
        }

        KevinPullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            when (mode) {
                SwarmViewMode.HIVE -> {
                    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        val minH = maxHeight
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(minH)
                                    .padding(horizontal = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                HexagonHiveCanvas(
                                    members = swarm.members,
                                    selectedName = inspectedMember?.name,
                                    onSelectMember = { inspectedMember = it },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f),
                                )
                                inspectedMember?.let { m ->
                                    SwarmMemberCard(member = m)
                                }
                                Spacer(Modifier.height(8.dp))
                            }
                        }
                    }
                }

                SwarmViewMode.CARDS -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(swarm.members, key = { it.name }) { member ->
                            SwarmMemberCard(member = member)
                        }
                    }
                }

                SwarmViewMode.BOARD -> {
                    val visiblePosts = swarm.visiblePosts
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (visiblePosts.isEmpty()) {
                            item {
                                Text(
                                    text = "No board posts yet.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = KevinColors.TextSecondary,
                                    modifier = Modifier.padding(16.dp),
                                )
                            }
                        } else {
                            items(visiblePosts.reversed(), key = { it.stableKey }) { post ->
                                SwarmPostCard(post = post)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun memberStatusColor(member: SwarmMember): Color = when {
    member.isKilled -> KevinColors.TextMuted
    member.status == "error" -> KevinColors.StatusError
    member.isStuck -> KevinColors.StatusNeedsYou
    member.status == "working" -> KevinColors.StatusWorking
    else -> KevinColors.StatusReview
}

private data class HexLayoutNode(val member: SwarmMember, val center: Offset, val radius: Float)

@Composable
private fun HexagonHiveCanvas(
    members: List<SwarmMember>,
    selectedName: String?,
    onSelectMember: (SwarmMember) -> Unit,
    modifier: Modifier = Modifier,
) {
    var nodes by remember { mutableStateOf<List<HexLayoutNode>>(emptyList()) }

    Surface(
        color = KevinColors.CodeBackground,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, KevinColors.Border),
        modifier = modifier,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(members) {
                        detectTapGestures { tap ->
                            val hit = nodes.minByOrNull { hypot(it.center.x - tap.x, it.center.y - tap.y) }
                            if (hit != null && hypot(hit.center.x - tap.x, hit.center.y - tap.y) <= hit.radius * 1.15f) {
                                onSelectMember(hit.member)
                            }
                        }
                    },
            ) {
                if (members.isEmpty()) return@Canvas
                val cx = size.width / 2f
                val cy = size.height / 2f
                val hexRadius = (minOf(size.width, size.height) / (if (members.size <= 7) 6.2f else 8.2f)).coerceIn(30f, 72f)
                val spacing = hexRadius * 1.92f

                // Axial hex ring coordinates (center first, then ring 1, then ring 2)
                val axialCoords = buildList {
                    add(0 to 0)
                    val dirs = listOf(1 to 0, 1 to -1, 0 to -1, -1 to 0, -1 to 1, 0 to 1)
                    for (ring in 1..3) {
                        var q = -ring
                        var r = ring
                        for ((dq, dr) in dirs) {
                            repeat(ring) {
                                add(q to r)
                                q += dq
                                r += dr
                            }
                        }
                    }
                }

                val computed = mutableListOf<HexLayoutNode>()
                val sqrt3 = 1.7320508f
                members.forEachIndexed { idx, member ->
                    val (q, r) = axialCoords.getOrElse(idx) { idx to 0 }
                    val x = cx + spacing * (sqrt3 / 2f * q + sqrt3 / 2f * 0f + (q + r * 0.5f) * 1.0f) * 0.62f
                    val y = cy + spacing * (r * 0.88f)
                    computed.add(HexLayoutNode(member, Offset(x, y), hexRadius))
                }
                nodes = computed

                for (node in computed) {
                    val color = memberStatusColor(node.member)
                    val isSelected = node.member.name == selectedName
                    val path = Path().apply {
                        for (i in 0 until 6) {
                            val angle = (PI / 3.0 * i - PI / 6.0)
                            val px = node.center.x + node.radius * cos(angle).toFloat()
                            val py = node.center.y + node.radius * sin(angle).toFloat()
                            if (i == 0) moveTo(px, py) else lineTo(px, py)
                        }
                        close()
                    }
                    drawPath(path, color = color.copy(alpha = if (isSelected) 0.32f else 0.16f))
                    drawPath(
                        path,
                        color = if (isSelected) KevinColors.TextPrimary else color,
                        style = Stroke(width = if (isSelected) 4f else 2.2f),
                    )
                    // Status core dot
                    drawCircle(
                        color = color,
                        radius = node.radius * 0.16f,
                        center = node.center,
                    )
                }
            }

            // Legend overlay
            Row(
                modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                LegendDot("Working", KevinColors.StatusWorking)
                LegendDot("Waiting", KevinColors.StatusReview)
                LegendDot("Stuck", KevinColors.StatusNeedsYou)
                LegendDot("Error", KevinColors.StatusError)
            }

            if (members.isEmpty()) {
                Text(
                    text = "No active members yet — switch to Board or pull down to refresh.",
                    style = MaterialTheme.typography.bodySmall,
                    color = KevinColors.TextSecondary,
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                )
            }
        }
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(color))
        Text(label, style = MaterialTheme.typography.labelSmall, color = KevinColors.TextSecondary)
    }
}

@Composable
private fun SwarmMemberCard(member: SwarmMember) {
    val color = memberStatusColor(member)
    Surface(
        color = KevinColors.Surface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, color.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(color))
                Text(
                    text = member.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = KevinColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                SwarmPill(member.role, KevinColors.TextSecondary)
                SwarmPill(
                    text = if (member.isStuck) "stuck" else member.status,
                    color = color,
                )
            }
            val meta = listOfNotNull(
                member.model?.takeIf { it.isNotBlank() },
                member.harness?.takeIf { it.isNotBlank() },
                member.track?.takeIf { it.isNotBlank() },
                if (member.steps > 0) "${member.steps} steps" else null,
                "${member.posts} posts",
                if (member.unread > 0) "${member.unread} unread" else null,
            ).joinToString(" · ")
            Text(meta, style = MaterialTheme.typography.labelSmall, color = KevinColors.TextMuted)
            member.activity?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = KevinColors.TextPrimary, maxLines = 2)
            }
            member.failure?.detail?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = KevinColors.StatusError, maxLines = 2)
            }
        }
    }
}

@Composable
private fun SwarmPostCard(post: SwarmBoardPost) {
    Surface(
        color = KevinColors.Surface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, KevinColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val heading = buildString {
                    append(post.displayAuthor)
                    if (post.to.isNotBlank()) append(" → ${post.to}")
                    append("  #${post.displayChannel}")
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
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Default),
                    color = KevinColors.TextPrimary,
                    softWrap = true,
                )
            }
        }
    }
}
