package dev.kevin.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.kevin.android.ui.theme.KevinColors

/**
 * Shared dark-themed pull-to-refresh container with:
 * - Material 3 pull-down indicator tinted in Kevin's accent palette
 * - Subtle haptic tick when a pull-to-refresh triggers
 * - Crisp top indeterminate progress bar whenever [isRefreshing] is true
 *   (so refreshes triggered via header icons or programmatic reloads are equally visible)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KevinPullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    if (!enabled) {
        Box(modifier = modifier, content = content)
        return
    }

    val state = rememberPullToRefreshState()
    val haptic = LocalHapticFeedback.current

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onRefresh()
        },
        state = state,
        modifier = modifier,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = state,
                isRefreshing = isRefreshing,
                containerColor = KevinColors.SurfaceElevated,
                color = KevinColors.Accent,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        },
    ) {
        content()

        AnimatedVisibility(
            visible = isRefreshing,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth(),
        ) {
            LinearProgressIndicator(
                color = KevinColors.Accent,
                trackColor = Color.Transparent,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
            )
        }
    }
}

/**
 * Compact header refresh button that swaps to an accent spinner while [isRefreshing] is active.
 */
@Composable
fun RefreshHeaderButton(
    isRefreshing: Boolean,
    onClick: () -> Unit,
    contentDescription: String,
    buttonSize: Dp = 36.dp,
    iconSize: Dp = 20.dp,
) {
    IconButton(
        onClick = onClick,
        enabled = !isRefreshing,
        modifier = Modifier.size(buttonSize),
    ) {
        if (isRefreshing) {
            CircularProgressIndicator(
                color = KevinColors.Accent,
                strokeWidth = 2.dp,
                modifier = Modifier.size(iconSize - 2.dp),
            )
        } else {
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = contentDescription,
                tint = KevinColors.TextSecondary,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}
