package dev.kevin.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import dev.kevin.android.ui.theme.KevinColors
import kotlinx.coroutines.delay

fun copyTextToClipboard(context: Context, text: String, label: String = "Kevin") {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

/**
 * Quiet, tactile one-tap copy button that flashes a green checkmark ("Copied") for 1.5s.
 */
@Composable
fun CompactCopyChip(
    textToCopy: String,
    modifier: Modifier = Modifier,
    label: String? = null,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var copied by remember(textToCopy) { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1_500)
            copied = false
        }
    }

    val tint = if (copied) KevinColors.StatusWorking else KevinColors.TextMuted
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(enabled = textToCopy.isNotEmpty()) {
                copyTextToClipboard(context, textToCopy)
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                copied = true
            }
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
            contentDescription = if (copied) "Copied" else "Copy",
            tint = tint,
            modifier = Modifier.size(13.dp),
        )
        if (label != null || copied) {
            Text(
                text = if (copied) "Copied" else label.orEmpty(),
                style = MaterialTheme.typography.labelSmall,
                color = tint,
            )
        }
    }
}
