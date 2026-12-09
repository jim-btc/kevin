package dev.kevin.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.kevin.android.ui.theme.KevinColors

enum class AgentLaunchPreset(
    val label: String,
    val subtitle: String,
    val argv: List<String>,
) {
    ANTIGRAVITY("Antigravity (agy)", "Start agy session", listOf("agy")),
    CLAUDE("Claude Code", "Start claude session", listOf("claude")),
    CODEX("Codex", "Start codex session", listOf("codex")),
    TERMINAL("Terminal Shell", "Clean login shell", emptyList()),
}

private fun AgentLaunchPreset.chipLabel(): String = when (this) {
    AgentLaunchPreset.ANTIGRAVITY -> "Antigravity"
    AgentLaunchPreset.CLAUDE -> "Claude Code"
    AgentLaunchPreset.CODEX -> "Codex"
    AgentLaunchPreset.TERMINAL -> "Terminal"
}

private fun cwdBasename(path: String): String {
    val trimmed = path.trim().trimEnd('/')
    if (trimmed.isEmpty()) return "/"
    return trimmed.substringAfterLast('/').ifBlank { trimmed }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NewAgentSheetDialog(
    recentCwds: List<String>,
    existingWorkspaces: List<Pair<String, String>>,
    isSubmitting: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onCreate: (preset: AgentLaunchPreset, cwd: String, title: String?, workspaceId: String?) -> Unit,
) {
    val uniqueCwds = remember(recentCwds) {
        recentCwds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }
    var selectedPreset by remember { mutableStateOf(AgentLaunchPreset.CLAUDE) }
    var cwd by remember(uniqueCwds) { mutableStateOf(uniqueCwds.firstOrNull().orEmpty()) }
    var createNewWorkspace by remember { mutableStateOf(true) }
    var workspaceTitle by remember { mutableStateOf("") }
    var selectedWorkspaceId by remember(existingWorkspaces) {
        mutableStateOf(existingWorkspaces.firstOrNull()?.first)
    }

    val canLaunch = !isSubmitting && (createNewWorkspace || selectedWorkspaceId != null)

    Dialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = KevinColors.Surface,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, KevinColors.Border),
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 680.dp)
                .imePadding(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.RocketLaunch,
                            contentDescription = null,
                            tint = KevinColors.Accent,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = "New Agent or Terminal",
                            style = MaterialTheme.typography.titleMedium,
                            color = KevinColors.TextPrimary,
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        enabled = !isSubmitting,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = KevinColors.TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "PRESET",
                        style = MaterialTheme.typography.labelMedium,
                        color = KevinColors.TextMuted,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AgentLaunchPreset.entries.forEach { preset ->
                            val isSelected = selectedPreset == preset
                            FilterChip(
                                selected = isSelected,
                                onClick = { if (!isSubmitting) selectedPreset = preset },
                                label = { Text(preset.chipLabel()) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = KevinColors.AccentSoft,
                                    selectedLabelColor = KevinColors.Accent,
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = !isSubmitting,
                                    selected = isSelected,
                                    selectedBorderColor = KevinColors.Accent,
                                    borderColor = KevinColors.Border,
                                ),
                            )
                        }
                    }
                    Text(
                        text = "${selectedPreset.label} · ${selectedPreset.subtitle}",
                        style = MaterialTheme.typography.bodySmall,
                        color = KevinColors.TextSecondary,
                    )

                    HorizontalDivider(color = KevinColors.Border.copy(alpha = 0.6f))

                    Text(
                        text = "WORKING DIRECTORY",
                        style = MaterialTheme.typography.labelMedium,
                        color = KevinColors.TextMuted,
                    )
                    OutlinedTextField(
                        value = cwd,
                        onValueChange = { cwd = it },
                        enabled = !isSubmitting,
                        label = { Text("Directory path") },
                        placeholder = { Text("~/projects/workspace") },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.FolderOpen,
                                contentDescription = null,
                                tint = KevinColors.TextMuted,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (uniqueCwds.isNotEmpty()) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(uniqueCwds, key = { it }) { recentPath ->
                                val active = cwd.trim() == recentPath
                                Surface(
                                    color = if (active) KevinColors.AccentSoft else KevinColors.SurfaceElevated,
                                    shape = RoundedCornerShape(999.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        if (active) KevinColors.Accent else KevinColors.Border,
                                    ),
                                    modifier = Modifier.clickable(enabled = !isSubmitting) {
                                        cwd = recentPath
                                    },
                                ) {
                                    Text(
                                        text = cwdBasename(recentPath),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (active) KevinColors.Accent else KevinColors.TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = KevinColors.Border.copy(alpha = 0.6f))

                    Text(
                        text = "TARGET",
                        style = MaterialTheme.typography.labelMedium,
                        color = KevinColors.TextMuted,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = createNewWorkspace,
                            onClick = { if (!isSubmitting) createNewWorkspace = true },
                            label = { Text("New Workspace") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = KevinColors.AccentSoft,
                                selectedLabelColor = KevinColors.Accent,
                            ),
                        )
                        FilterChip(
                            selected = !createNewWorkspace,
                            enabled = existingWorkspaces.isNotEmpty() && !isSubmitting,
                            onClick = {
                                if (existingWorkspaces.isNotEmpty()) {
                                    createNewWorkspace = false
                                    if (selectedWorkspaceId == null) {
                                        selectedWorkspaceId = existingWorkspaces.firstOrNull()?.first
                                    }
                                }
                            },
                            label = { Text("Add Tab to Workspace") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = KevinColors.AccentSoft,
                                selectedLabelColor = KevinColors.Accent,
                            ),
                        )
                    }

                    if (createNewWorkspace) {
                        OutlinedTextField(
                            value = workspaceTitle,
                            onValueChange = { workspaceTitle = it },
                            enabled = !isSubmitting,
                            label = { Text("Workspace Title (optional)") },
                            placeholder = { Text("Defaults to folder name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else if (existingWorkspaces.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            existingWorkspaces.forEach { (wsId, wsTitle) ->
                                val isPicked = selectedWorkspaceId == wsId
                                Surface(
                                    color = if (isPicked) KevinColors.AccentSoft else KevinColors.SurfaceElevated,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        if (isPicked) KevinColors.Accent else KevinColors.Border,
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = !isSubmitting) {
                                            selectedWorkspaceId = wsId
                                        },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Terminal,
                                            contentDescription = null,
                                            tint = if (isPicked) KevinColors.Accent else KevinColors.TextMuted,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(
                                            text = wsTitle.ifBlank { wsId.take(10) },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (isPicked) KevinColors.TextPrimary else KevinColors.TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (!errorMessage.isNullOrBlank()) {
                        Surface(
                            color = KevinColors.StatusError.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, KevinColors.StatusError.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = KevinColors.StatusError,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = onDismiss,
                        enabled = !isSubmitting,
                    ) {
                        Text("Cancel", color = KevinColors.TextSecondary)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        enabled = canLaunch,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = KevinColors.Accent,
                            contentColor = Color.White,
                        ),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                        onClick = {
                            val targetWs = if (createNewWorkspace) null else selectedWorkspaceId
                            val cleanTitle = if (createNewWorkspace) {
                                workspaceTitle.trim().takeIf { it.isNotEmpty() }
                            } else {
                                null
                            }
                            onCreate(selectedPreset, cwd.trim(), cleanTitle, targetWs)
                        },
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Color.White,
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(if (isSubmitting) "Launching…" else "Launch")
                    }
                }
            }
        }
    }
}

@Composable
fun RenameAgentDialog(
    currentTitle: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    onResetDefault: (() -> Unit)? = null,
) {
    var title by remember(currentTitle) { mutableStateOf(currentTitle) }
    val trimmed = title.trim()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = KevinColors.Surface,
        title = {
            Text(
                text = "Rename Agent",
                color = KevinColors.TextPrimary,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Display Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (onResetDefault != null) {
                    TextButton(
                        onClick = onResetDefault,
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                    ) {
                        Text("Reset", color = KevinColors.StatusReview)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = trimmed.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = KevinColors.Accent,
                    contentColor = Color.White,
                ),
                onClick = { onSave(trimmed) },
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = KevinColors.TextSecondary)
            }
        },
    )
}

@Composable
fun CloseAgentConfirmDialog(
    agentTitle: String,
    isWorking: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (force: Boolean) -> Unit,
) {
    var forceClose by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = KevinColors.Surface,
        title = {
            Text(
                text = "Close \"$agentTitle\"?",
                color = KevinColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "This will close the terminal pane and terminate its running process.",
                    style = MaterialTheme.typography.bodySmall,
                    color = KevinColors.TextSecondary,
                )
                if (isWorking) {
                    Surface(
                        color = KevinColors.StatusNeedsYou.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, KevinColors.StatusNeedsYou.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = KevinColors.StatusNeedsYou,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "This agent is currently working. Closing now may interrupt an active task.",
                                style = MaterialTheme.typography.bodySmall,
                                color = KevinColors.StatusNeedsYou,
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { forceClose = !forceClose },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = forceClose,
                        onCheckedChange = { forceClose = it },
                        colors = CheckboxDefaults.colors(
                            checkedColor = KevinColors.Accent,
                            uncheckedColor = KevinColors.TextSecondary,
                        ),
                    )
                    Text(
                        text = "Force close",
                        style = MaterialTheme.typography.bodySmall,
                        color = KevinColors.TextPrimary,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                colors = ButtonDefaults.buttonColors(
                    containerColor = KevinColors.StatusError,
                    contentColor = Color.White,
                ),
                onClick = { onConfirm(forceClose) },
            ) {
                Text("Close")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = KevinColors.TextSecondary)
            }
        },
    )
}

@Composable
fun TofuHostKeyDialog(
    host: String,
    port: Int,
    keyType: String,
    fingerprint: String,
    previousFingerprint: String?,
    onDecision: (trusted: Boolean) -> Unit,
) {
    val isKeyChanged = previousFingerprint != null

    Dialog(
        onDismissRequest = { onDecision(false) },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = KevinColors.Surface,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(
                1.dp,
                if (isKeyChanged) KevinColors.StatusError else KevinColors.Border,
            ),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .heightIn(max = 640.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (isKeyChanged) {
                    Surface(
                        color = KevinColors.StatusError.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, KevinColors.StatusError),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.GppBad,
                                contentDescription = null,
                                tint = KevinColors.StatusError,
                                modifier = Modifier.size(22.dp),
                            )
                            Text(
                                text = "WARNING: Host Key Changed!",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = KevinColors.StatusError,
                            )
                        }
                    }
                    Text(
                        text = "The SSH host key for $host:$port does not match the previously trusted fingerprint. This could indicate a man-in-the-middle attack or a reinstalled server.",
                        style = MaterialTheme.typography.bodySmall,
                        color = KevinColors.TextSecondary,
                    )
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = null,
                            tint = KevinColors.StatusReview,
                            modifier = Modifier.size(24.dp),
                        )
                        Text(
                            text = "Verify SSH Host Key",
                            style = MaterialTheme.typography.titleMedium,
                            color = KevinColors.TextPrimary,
                        )
                    }
                    Text(
                        text = "First connection to this host. Confirm the server fingerprint below before trusting it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = KevinColors.TextSecondary,
                    )
                }

                Surface(
                    color = KevinColors.SurfaceElevated,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, KevinColors.Border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "Host: $host:$port",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = KevinColors.TextPrimary,
                        )
                        Text(
                            text = "Key Type: $keyType",
                            style = MaterialTheme.typography.labelSmall,
                            color = KevinColors.TextSecondary,
                        )
                    }
                }

                if (previousFingerprint != null) {
                    FingerprintCard(
                        label = "Previous Fingerprint",
                        fingerprint = previousFingerprint,
                        borderColor = KevinColors.Border,
                        textColor = KevinColors.TextSecondary,
                    )
                    FingerprintCard(
                        label = "New Fingerprint",
                        fingerprint = fingerprint,
                        borderColor = KevinColors.StatusError.copy(alpha = 0.7f),
                        textColor = KevinColors.StatusError,
                    )
                } else {
                    FingerprintCard(
                        label = "SHA-256 Fingerprint",
                        fingerprint = fingerprint,
                        borderColor = KevinColors.Border,
                        textColor = KevinColors.TextPrimary,
                    )
                }

                if (isKeyChanged) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { onDecision(false) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = KevinColors.StatusError,
                                contentColor = Color.White,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Reject (Recommended)")
                        }
                        OutlinedButton(
                            onClick = { onDecision(true) },
                            border = BorderStroke(1.dp, KevinColors.Border),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Accept New Key", color = KevinColors.TextSecondary)
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { onDecision(false) }) {
                            Text("Cancel", color = KevinColors.TextSecondary)
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = { onDecision(true) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = KevinColors.Accent,
                                contentColor = Color.White,
                            ),
                        ) {
                            Text("Trust & Connect")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FingerprintCard(
    label: String,
    fingerprint: String,
    borderColor: Color,
    textColor: Color,
) {
    Surface(
        color = KevinColors.CodeBackground,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = KevinColors.TextMuted,
                )
                CompactCopyChip(textToCopy = fingerprint)
            }
            SelectionContainer {
                Text(
                    text = fingerprint,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = textColor,
                )
            }
        }
    }
}
