package dev.kevin.android.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.kevin.android.model.ChatTimelineItem
import dev.kevin.android.ui.theme.ChatVisualPalette

/**
 * Pure turn-navigation helper for jumping between user prompt turns in a LazyColumn chat timeline.
 */
object ChatTurnNavigator {

    /**
     * Returns the index of the nearest user turn strictly before [firstVisibleIndex], or `null`
     * if no earlier turn exists.
     */
    fun findPreviousTurnIndex(turnIndices: List<Int>, firstVisibleIndex: Int): Int? {
        if (turnIndices.isEmpty()) return null
        return turnIndices.asSequence()
            .filter { it < firstVisibleIndex }
            .maxOrNull()
    }

    /**
     * Returns the index of the nearest user turn strictly after [firstVisibleIndex], or `null`
     * if no later turn exists.
     */
    fun findNextTurnIndex(turnIndices: List<Int>, firstVisibleIndex: Int): Int? {
        if (turnIndices.isEmpty()) return null
        return turnIndices.asSequence()
            .filter { it > firstVisibleIndex }
            .minOrNull()
    }

    /**
     * Collects LazyColumn item indices for every [ChatTimelineItem.UserMessage] row, shifted by
     * [indexOffset] (e.g. `1` when a leading "load earlier" header row is present).
     */
    fun collectUserTurnIndices(
        items: List<ChatTimelineItem>,
        indexOffset: Int = 0,
    ): List<Int> {
        if (items.isEmpty()) return emptyList()
        val result = ArrayList<Int>()
        items.forEachIndexed { index, item ->
            if (item is ChatTimelineItem.UserMessage) {
                result.add(index + indexOffset)
            }
        }
        return result
    }
}

/**
 * Restrained Emerald OLED × Warm Obsidian shimmer skeleton for cold empty transcript loads
 * when the local disk cache has no rows yet.
 */
@Composable
fun ChatLoadingShimmerSkeleton(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "chat-loading-shimmer")
    val shimmerProgress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmer-sweep",
    )
    val breathAlpha by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.90f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "breath-alpha",
    )

    val shimmerBrush = rememberChatSkeletonBrush(
        progress = shimmerProgress,
        breathAlpha = breathAlpha,
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ChatVisualPalette.Canvas)
            .padding(top = 20.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Right-aligned user bubble skeleton
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 76.dp, end = 12.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Surface(
                color = ChatVisualPalette.UserBubbleFill,
                shape = RoundedCornerShape(
                    topStart = 18.dp,
                    topEnd = 18.dp,
                    bottomStart = 18.dp,
                    bottomEnd = 5.dp,
                ),
                border = BorderStroke(1.dp, ChatVisualPalette.UserBubbleBorder),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 8.dp, height = 12.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(ChatVisualPalette.Emerald.copy(alpha = breathAlpha * 0.45f)),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        SkeletonBar(
                            brush = shimmerBrush,
                            modifier = Modifier
                                .fillMaxWidth(0.86f)
                                .height(11.dp),
                        )
                        SkeletonBar(
                            brush = shimmerBrush,
                            modifier = Modifier
                                .fillMaxWidth(0.54f)
                                .height(11.dp),
                        )
                    }
                }
            }
        }

        // First assistant paragraph bars
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            SkeletonBar(brush = shimmerBrush, modifier = Modifier.fillMaxWidth(0.92f).height(11.dp))
            SkeletonBar(brush = shimmerBrush, modifier = Modifier.fillMaxWidth(0.78f).height(11.dp))
            SkeletonBar(brush = shimmerBrush, modifier = Modifier.fillMaxWidth(0.58f).height(11.dp))
        }

        // Collapsed tool group pill skeleton
        Surface(
            color = ChatVisualPalette.ToolSurface,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, ChatVisualPalette.ToolBorder),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(RoundedCornerShape(4.5.dp))
                        .background(ChatVisualPalette.VioletBadgeFill.copy(alpha = breathAlpha * 0.55f)),
                )
                SkeletonBar(
                    brush = shimmerBrush,
                    modifier = Modifier
                        .weight(1f)
                        .height(10.dp),
                )
                Spacer(Modifier.width(24.dp))
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(ChatVisualPalette.MutedInk.copy(alpha = 0.22f)),
                )
            }
        }

        // Second assistant paragraph bars
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            SkeletonBar(brush = shimmerBrush, modifier = Modifier.fillMaxWidth(0.84f).height(11.dp))
            SkeletonBar(brush = shimmerBrush, modifier = Modifier.fillMaxWidth(0.66f).height(11.dp))
        }

        HorizontalDivider(
            color = ChatVisualPalette.DividerLine.copy(alpha = 0.45f),
            modifier = Modifier.padding(horizontal = 16.dp),
        )

        // Shorter trailing user prompt skeleton
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 120.dp, end = 12.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Surface(
                color = ChatVisualPalette.UserBubbleFill.copy(alpha = 0.8f),
                shape = RoundedCornerShape(
                    topStart = 18.dp,
                    topEnd = 18.dp,
                    bottomStart = 18.dp,
                    bottomEnd = 5.dp,
                ),
                border = BorderStroke(1.dp, ChatVisualPalette.UserBubbleBorder.copy(alpha = 0.7f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 8.dp, height = 12.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(ChatVisualPalette.Emerald.copy(alpha = breathAlpha * 0.40f)),
                    )
                    SkeletonBar(
                        brush = shimmerBrush,
                        modifier = Modifier
                            .fillMaxWidth(0.75f)
                            .height(11.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun rememberChatSkeletonBrush(
    progress: Float,
    breathAlpha: Float,
): Brush {
    val base = ChatVisualPalette.ToolSurface.copy(alpha = breathAlpha)
    val highlight = ChatVisualPalette.UserBubbleBorder.copy(alpha = (breathAlpha + 0.12f).coerceAtMost(1f))
    val shift = progress * 900f
    return Brush.linearGradient(
        colors = listOf(base, highlight, base),
        start = Offset(x = shift - 350f, y = 0f),
        end = Offset(x = shift, y = 120f),
    )
}

@Composable
private fun SkeletonBar(
    brush: Brush,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(brush),
    )
}

/**
 * Compact floating translucent Obsidian pill (`↑` / `↓`) with Emerald border for stepping
 * between user prompt turns in long Chat threads. Tapping `↑`/`↓` steps to the previous or next
 * user turn; long-pressing `↓` jumps directly to the bottom via [onJumpBottom].
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatTurnJumpControl(
    canJumpUp: Boolean,
    canJumpDown: Boolean,
    onJumpUp: () -> Unit,
    onJumpDown: () -> Unit,
    onJumpBottom: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val hasActiveDirection = canJumpUp || canJumpDown
    val borderColor = if (hasActiveDirection) {
        ChatVisualPalette.EmeraldPillBorder
    } else {
        ChatVisualPalette.DividerLine
    }

    Surface(
        color = ChatVisualPalette.SurfaceElevated.copy(alpha = 0.90f),
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = 6.dp,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.width(40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .clip(RoundedCornerShape(topStart = 999.dp, topEnd = 999.dp))
                    .clickable(
                        enabled = canJumpUp,
                        role = Role.Button,
                        onClick = onJumpUp,
                    )
                    .semantics {
                        contentDescription = "Jump to previous user turn"
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowUp,
                    contentDescription = null,
                    tint = if (canJumpUp) ChatVisualPalette.Emerald else ChatVisualPalette.DimInk,
                    modifier = Modifier.size(20.dp),
                )
            }

            HorizontalDivider(
                color = ChatVisualPalette.DividerLine.copy(alpha = 0.75f),
                modifier = Modifier.padding(horizontal = 8.dp),
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .clip(RoundedCornerShape(bottomStart = 999.dp, bottomEnd = 999.dp))
                    .combinedClickable(
                        enabled = canJumpDown,
                        role = Role.Button,
                        onClick = onJumpDown,
                        onLongClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onJumpBottom()
                        },
                    )
                    .semantics {
                        contentDescription = "Jump to next user turn, hold to jump to bottom"
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = if (canJumpDown) ChatVisualPalette.Emerald else ChatVisualPalette.DimInk,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
