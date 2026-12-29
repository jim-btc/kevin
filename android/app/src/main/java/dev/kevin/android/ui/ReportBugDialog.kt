package dev.kevin.android.ui

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.TransferableContent
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.kevin.android.ui.theme.ChatVisualPalette
import dev.kevin.android.ui.theme.KevinColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

private const val MAX_CLIPBOARD_IMAGE_BYTES = 20 * 1024 * 1024

/**
 * Dark Obsidian/Emerald dialog that captures an optional note and screenshot toggle,
 * uploads a scrubbed diagnostic bundle to `~/.kevin/bug-reports/<id>/` on the Mac,
 * and shows the saved remote path on completion.
 */
@Composable
fun ReportBugDialog(
    hostName: String?,
    recentLogCount: Int,
    isSubmitting: Boolean,
    submittedPath: String?,
    error: String?,
    onSubmit: (userNote: String, includeScreenshot: Boolean, extraPhotos: List<Pair<String, ByteArray>>) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var userNote by remember { mutableStateOf("") }
    var includeScreenshot by remember { mutableStateOf(true) }
    val extraPhotos = remember { mutableStateListOf<Pair<String, ByteArray>>() }
    val multiPhotoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = 5),
    ) { uris ->
        if (uris.isNotEmpty()) {
            coroutineScope.launch {
                val loaded = withContext(Dispatchers.IO) {
                    uris.mapNotNull { uri -> readClipboardImagePayload(context, uri) }
                }
                for (pair in loaded) {
                    if (extraPhotos.size < 10) {
                        extraPhotos.add(pair)
                    }
                }
            }
        }
    }
    val isCompleted = !submittedPath.isNullOrBlank()
    val displayHost = hostName?.trim()?.takeIf { it.isNotEmpty() } ?: "Connected Mac"

    Dialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .imePadding(),
            color = ChatVisualPalette.SurfaceElevated,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(
                width = 1.dp,
                color = if (isCompleted) {
                    ChatVisualPalette.EmeraldPillBorder
                } else {
                    ChatVisualPalette.ApprovalCardBorder
                },
            ),
            tonalElevation = 8.dp,
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(ChatVisualPalette.EmeraldPillFill),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (isCompleted) {
                                    Icons.Rounded.CheckCircle
                                } else {
                                    Icons.Rounded.BugReport
                                },
                                contentDescription = null,
                                tint = ChatVisualPalette.Emerald,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = if (isCompleted) "Bug Report Saved" else "Report a Bug",
                                style = MaterialTheme.typography.titleMedium,
                                color = ChatVisualPalette.TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "$displayHost · $recentLogCount recent logs",
                                style = MaterialTheme.typography.bodySmall,
                                color = ChatVisualPalette.MutedInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        enabled = !isSubmitting,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = ChatVisualPalette.MutedInk,
                        )
                    }
                }

                if (isCompleted) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = ChatVisualPalette.EmeraldPillFill,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, ChatVisualPalette.EmeraldPillBorder),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Diagnostic bundle written to Mac:",
                                style = MaterialTheme.typography.labelMedium,
                                color = ChatVisualPalette.EmeraldPillInk,
                            )
                            SelectionContainer {
                                Text(
                                    text = submittedPath.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Medium,
                                    ),
                                    color = ChatVisualPalette.TextPrimary,
                                )
                            }
                            Text(
                                text = "Private keys, passwords, and tokens were scrubbed before upload.",
                                style = MaterialTheme.typography.bodySmall,
                                color = ChatVisualPalette.EmeraldPillInk.copy(alpha = 0.85f),
                            )
                        }
                    }

                    Button(
                        onClick = onDismiss,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ChatVisualPalette.Emerald,
                            contentColor = ChatVisualPalette.EmeraldOnAccent,
                        ),
                    ) {
                        Text(
                            text = "Done",
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                } else {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = ChatVisualPalette.Canvas,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, ChatVisualPalette.ToolBorder),
                    ) {
                        Text(
                            text = "Bundles device info, connection summary, and $recentLogCount scrubbed log lines to ~/.kevin/bug-reports/ on $displayHost.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ChatVisualPalette.ToolInk,
                            modifier = Modifier.padding(12.dp),
                        )
                    }

                    OutlinedTextField(
                        value = userNote,
                        onValueChange = { userNote = it },
                        enabled = !isSubmitting,
                        modifier = Modifier
                            .fillMaxWidth()
                            .receiveClipboardImages(context) { name, bytes ->
                                if (extraPhotos.size < 10) {
                                    extraPhotos.add(name to bytes)
                                }
                            },
                        label = {
                            Text(
                                text = "What went wrong? (optional)",
                                color = ChatVisualPalette.MutedInk,
                            )
                        },
                        placeholder = {
                            Text(
                                text = "Describe what happened or steps to reproduce...",
                                color = ChatVisualPalette.ComposerPlaceholder,
                            )
                        },
                        minLines = 3,
                        maxLines = 6,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                        ),
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = ChatVisualPalette.ComposerPillFill,
                            unfocusedContainerColor = ChatVisualPalette.ComposerPillFill,
                            disabledContainerColor = ChatVisualPalette.ComposerPillFill,
                            focusedBorderColor = ChatVisualPalette.Emerald,
                            unfocusedBorderColor = ChatVisualPalette.ComposerPillBorder,
                            disabledBorderColor = ChatVisualPalette.ToolBorder,
                            focusedTextColor = ChatVisualPalette.TextPrimary,
                            unfocusedTextColor = ChatVisualPalette.TextPrimary,
                            disabledTextColor = ChatVisualPalette.MutedInk,
                            cursorColor = ChatVisualPalette.Emerald,
                        ),
                    )

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = !isSubmitting) {
                                includeScreenshot = !includeScreenshot
                            },
                        color = ChatVisualPalette.ApprovalOptionSurface,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, ChatVisualPalette.ToolBorder),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Screenshot,
                                    contentDescription = null,
                                    tint = if (includeScreenshot) {
                                        ChatVisualPalette.Emerald
                                    } else {
                                        ChatVisualPalette.MutedInk
                                    },
                                    modifier = Modifier.size(20.dp),
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "Include current screenshot",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = ChatVisualPalette.TextPrimary,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(
                                        text = "Saves screenshot.png alongside report.json",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ChatVisualPalette.MutedInk,
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(
                                checked = includeScreenshot,
                                onCheckedChange = { if (!isSubmitting) includeScreenshot = it },
                                enabled = !isSubmitting,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = ChatVisualPalette.EmeraldOnAccent,
                                    checkedTrackColor = ChatVisualPalette.Emerald,
                                    uncheckedThumbColor = ChatVisualPalette.MutedInk,
                                    uncheckedTrackColor = ChatVisualPalette.ToolSurface,
                                    uncheckedBorderColor = ChatVisualPalette.ToolBorder,
                                ),
                            )
                        }
                    }

                    // Multi-photo attachment row (upstream ebb1f52 / 1b5b9be)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                multiPhotoPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                            enabled = !isSubmitting && extraPhotos.size < 10,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, ChatVisualPalette.ToolBorder),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AddPhotoAlternate,
                                contentDescription = null,
                                tint = ChatVisualPalette.Emerald,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (extraPhotos.isEmpty()) {
                                    "Attach additional photos (or paste into note)"
                                } else {
                                    "Add more photos (${extraPhotos.size}/10)"
                                },
                                color = ChatVisualPalette.TextPrimary,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        if (extraPhotos.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                extraPhotos.forEachIndexed { idx, (name, _) ->
                                    Surface(
                                        color = ChatVisualPalette.EmeraldPillFill,
                                        shape = RoundedCornerShape(999.dp),
                                        border = BorderStroke(1.dp, ChatVisualPalette.EmeraldPillBorder),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Text(
                                                text = name.take(18),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ChatVisualPalette.EmeraldPillInk,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            IconButton(
                                                onClick = { extraPhotos.removeAt(idx) },
                                                enabled = !isSubmitting,
                                                modifier = Modifier.size(18.dp),
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Close,
                                                    contentDescription = "Remove photo",
                                                    tint = ChatVisualPalette.EmeraldPillInk,
                                                    modifier = Modifier.size(12.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (!error.isNullOrBlank()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = ChatVisualPalette.RosePillFill,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, ChatVisualPalette.RosePillBorder),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = KevinColors.StatusError,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = error,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ChatVisualPalette.TextPrimary,
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = onDismiss,
                            enabled = !isSubmitting,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, ChatVisualPalette.ApprovalSecondaryBorder),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = ChatVisualPalette.ApprovalSecondaryFill,
                                contentColor = ChatVisualPalette.TextPrimary,
                            ),
                        ) {
                            Text("Cancel")
                        }
                        Button(
                            onClick = { onSubmit(userNote.trim(), includeScreenshot, extraPhotos.toList()) },
                            enabled = !isSubmitting,
                            modifier = Modifier.weight(1.3f),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ChatVisualPalette.Emerald,
                                contentColor = ChatVisualPalette.EmeraldOnAccent,
                                disabledContainerColor = ChatVisualPalette.EmeraldPillFill,
                                disabledContentColor = ChatVisualPalette.EmeraldPillInk,
                            ),
                        ) {
                            if (isSubmitting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = ChatVisualPalette.Emerald,
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Uploading...")
                            } else {
                                Text(
                                    text = "Send to Mac",
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Intercepts direct clipboard / Gboard image pastes via Jetpack Compose Foundation's
 * [contentReceiver], reads image bytes safely off the UI thread via [ContentResolver],
 * and delivers `(fileName, bytes)` to [onImageReceived] on the main thread.
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.receiveClipboardImages(
    context: Context,
    onImageReceived: (fileName: String, bytes: ByteArray) -> Unit,
): Modifier {
    val appContext = context.applicationContext
    val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val mainHandler = Handler(Looper.getMainLooper())
    return this.contentReceiver(
        object : ReceiveContentListener {
            override fun onReceive(transferableContent: TransferableContent): TransferableContent? {
                if (!transferableContent.hasMediaType(MediaType.Image)) {
                    return transferableContent
                }
                return transferableContent.consume { item ->
                    val uri = item.uri ?: return@consume false
                    ioScope.launch {
                        val payload = readClipboardImagePayload(appContext, uri) ?: return@launch
                        mainHandler.post {
                            onImageReceived(payload.first, payload.second)
                        }
                    }
                    true
                }
            }
        },
    )
}

private fun readClipboardImagePayload(
    context: Context,
    uri: Uri,
): Pair<String, ByteArray>? = runCatching {
    val resolver = context.contentResolver
    val mimeType = resolver.getType(uri)
    if (mimeType != null && !mimeType.startsWith("image/", ignoreCase = true)) {
        return null
    }
    var displayName: String? = null
    runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    displayName = cursor.getString(idx)
                }
            }
        }
    }
    val bytes = resolver.openInputStream(uri)?.use { stream ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16_384)
        var total = 0
        while (true) {
            val read = stream.read(buf)
            if (read <= 0) break
            total += read
            if (total > MAX_CLIPBOARD_IMAGE_BYTES) {
                return null
            }
            out.write(buf, 0, read)
        }
        out.toByteArray()
    } ?: return null
    if (bytes.isEmpty()) return null
    sanitizeClipboardFileName(displayName, mimeType) to bytes
}.getOrNull()

internal fun sanitizeClipboardFileName(displayName: String?, mimeType: String?): String {
    val ext = resolveImageExtension(mimeType)
    val raw = displayName
        ?.substringAfterLast('/')
        ?.substringAfterLast('\\')
        ?.trim()
        ?.replace(Regex("[^A-Za-z0-9._-]"), "_")
        ?.trimStart('.')
        ?.take(100)
        .orEmpty()
    if (raw.isBlank()) {
        return "pasted-image-${System.currentTimeMillis()}.$ext"
    }
    return if (raw.contains('.')) raw else "$raw.$ext"
}

internal fun resolveImageExtension(mimeType: String?): String {
    val normalized = mimeType?.trim()?.lowercase().orEmpty()
    return when {
        normalized.contains("png") -> "png"
        normalized.contains("webp") -> "webp"
        normalized.contains("gif") -> "gif"
        normalized.contains("heic") -> "heic"
        normalized.contains("heif") -> "heif"
        normalized.contains("bmp") -> "bmp"
        normalized.contains("jpeg") || normalized.contains("jpg") -> "jpg"
        else -> "png"
    }
}
