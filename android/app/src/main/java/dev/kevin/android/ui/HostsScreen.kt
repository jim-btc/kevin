package dev.kevin.android.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kevin.android.data.HostStore
import dev.kevin.android.model.AuthType
import dev.kevin.android.model.ConnectionState
import dev.kevin.android.model.HostProfile
import dev.kevin.android.ssh.SshSessionManager
import dev.kevin.android.ui.theme.KevinColors
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString

@Composable
fun HostsScreen(
    hosts: List<HostProfile>,
    activeHost: HostProfile?,
    connectionState: ConnectionState,
    backgroundAlertsEnabled: Boolean,
    onToggleBackgroundAlerts: (Boolean) -> Unit,
    onNotificationPermissionDenied: () -> Unit,
    onConnect: (HostProfile) -> Unit,
    onDisconnect: () -> Unit,
    onSaveHost: (HostProfile) -> Unit,
    onDeleteHost: (String) -> Unit,
    hostKeyFingerprints: Map<String, String> = emptyMap(),
    onResetHostKey: (String) -> Unit = {},
    migratingHostId: String? = null,
    onMigrateToSshKey: (HostProfile) -> Unit = {},
    usingFastEdge: Boolean = false,
    remoteLogsEnabled: Boolean = false,
    onToggleRemoteLogs: (Boolean) -> Unit = {},
    onFlushRemoteLogs: () -> Unit = {},
    onOpenReportBug: () -> Unit = {},
    showSwimlanes: Boolean = true,
    onToggleShowSwimlanes: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    var editingHost by remember { mutableStateOf<HostProfile?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            onToggleBackgroundAlerts(true)
        } else {
            onToggleBackgroundAlerts(false)
            onNotificationPermissionDenied()
        }
    }

    Scaffold(
        containerColor = KevinColors.Background,
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editingHost = null
                    showEditor = true
                },
                containerColor = KevinColors.Accent,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add Mac Host")
            }
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Mac Hosts",
                        style = MaterialTheme.typography.titleLarge,
                        color = KevinColors.TextPrimary,
                    )
                    Text(
                        text = "Connect directly over SSH (Tailscale or LAN) — zero relay servers.",
                        style = MaterialTheme.typography.bodySmall,
                        color = KevinColors.TextSecondary,
                    )
                }
            }

            item {
                ConnectionBanner(
                    connectionState = connectionState,
                    usingFastEdge = usingFastEdge,
                    onDisconnect = onDisconnect,
                )
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = KevinColors.Surface),
                    border = BorderStroke(1.dp, KevinColors.Border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            Icons.Default.NotificationsActive,
                            contentDescription = null,
                            tint = if (backgroundAlertsEnabled) KevinColors.StatusNeedsYou else KevinColors.TextSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Background Alerts",
                                style = MaterialTheme.typography.titleSmall,
                                color = KevinColors.TextPrimary,
                            )
                            Text(
                                text = "Keep SSH alive & notify on Needs You or Errors",
                                style = MaterialTheme.typography.bodySmall,
                                color = KevinColors.TextSecondary,
                            )
                        }
                        Switch(
                            checked = backgroundAlertsEnabled,
                            onCheckedChange = { wantOn ->
                                if (wantOn && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    val alreadyGranted = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.POST_NOTIFICATIONS,
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (alreadyGranted) {
                                        onToggleBackgroundAlerts(true)
                                    } else {
                                        notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                } else {
                                    onToggleBackgroundAlerts(wantOn)
                                }
                            },
                        )
                    }
                }
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = KevinColors.Surface),
                    border = BorderStroke(1.dp, KevinColors.Border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                Icons.Default.Computer,
                                contentDescription = null,
                                tint = if (remoteLogsEnabled) KevinColors.StatusWorking else KevinColors.TextSecondary,
                                modifier = Modifier.size(20.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Stream Diagnostic Logs to Mac",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = KevinColors.TextPrimary,
                                )
                                Text(
                                    text = "Writes redacted NDJSON to ~/.kevin/logs/android-*.jsonl",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = KevinColors.TextSecondary,
                                )
                            }
                            Switch(
                                checked = remoteLogsEnabled,
                                onCheckedChange = onToggleRemoteLogs,
                            )
                        }
                        if (connectionState is ConnectionState.Connected) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (remoteLogsEnabled) {
                                    TextButton(
                                        onClick = onFlushRemoteLogs,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                    ) {
                                        Text(
                                            text = "Flush logs now",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = KevinColors.StatusWorking,
                                        )
                                    }
                                }
                                OutlinedButton(
                                    onClick = onOpenReportBug,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    border = BorderStroke(1.dp, KevinColors.Accent.copy(alpha = 0.55f)),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.BugReport,
                                        contentDescription = null,
                                        tint = KevinColors.Accent,
                                        modifier = Modifier.size(15.dp),
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = "Report Bug to Mac",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = KevinColors.Accent,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = KevinColors.Surface),
                    border = BorderStroke(1.dp, KevinColors.Border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            Icons.Default.Hub,
                            contentDescription = null,
                            tint = if (showSwimlanes) KevinColors.Accent else KevinColors.TextSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Show Subagent Swimlanes",
                                style = MaterialTheme.typography.titleSmall,
                                color = KevinColors.TextPrimary,
                            )
                            Text(
                                text = "Display collapsible swarm & subagent lanes in Agents list",
                                style = MaterialTheme.typography.bodySmall,
                                color = KevinColors.TextSecondary,
                            )
                        }
                        Switch(
                            checked = showSwimlanes,
                            onCheckedChange = onToggleShowSwimlanes,
                        )
                    }
                }
            }

            if (hosts.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = KevinColors.Surface),
                        border = BorderStroke(1.dp, KevinColors.Border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "No Mac hosts configured yet",
                                style = MaterialTheme.typography.titleMedium,
                                color = KevinColors.TextPrimary,
                            )
                            Text(
                                text = "Tap + to add your Mac's Tailscale IP or local hostname, SSH username, and private key or password. Make sure Remote Login (SSH) is enabled on your Mac.",
                                style = MaterialTheme.typography.bodySmall,
                                color = KevinColors.TextSecondary,
                            )
                        }
                    }
                }
            } else {
                items(hosts, key = { it.id }) { host ->
                    val isActive = activeHost?.id == host.id &&
                        (connectionState is ConnectionState.Connected || connectionState is ConnectionState.Connecting)
                    val hostKeyId = HostStore.hostKeyId(host.host, host.port)
                    val pinnedFingerprint = hostKeyFingerprints[hostKeyId]
                    HostProfileCard(
                        profile = host,
                        isActive = isActive,
                        isConnecting = isActive && connectionState is ConnectionState.Connecting,
                        isMigratingToKey = migratingHostId == host.id,
                        pinnedFingerprint = pinnedFingerprint,
                        onResetHostKey = { onResetHostKey(hostKeyId) },
                        onMigrateToSshKey = { onMigrateToSshKey(host) },
                        onConnect = { onConnect(host) },
                        onDisconnect = onDisconnect,
                        onEdit = {
                            editingHost = host
                            showEditor = true
                        },
                        onDelete = { onDeleteHost(host.id) },
                    )
                }
            }

            item {
                Spacer(Modifier.height(72.dp))
            }
        }
    }

    if (showEditor) {
        HostEditorDialog(
            initial = editingHost,
            onDismiss = { showEditor = false },
            onSave = { saved ->
                onSaveHost(saved)
                showEditor = false
            },
        )
    }
}

@Composable
private fun ConnectionBanner(
    connectionState: ConnectionState,
    usingFastEdge: Boolean = false,
    onDisconnect: () -> Unit,
) {
    when (connectionState) {
        is ConnectionState.Disconnected -> Unit
        is ConnectionState.Connecting -> {
            Surface(
                color = KevinColors.SurfaceElevated,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, KevinColors.Border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = KevinColors.Accent,
                    )
                    Text(
                        text = connectionState.stage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = KevinColors.TextPrimary,
                    )
                }
            }
        }

        is ConnectionState.Connected -> {
            Surface(
                color = KevinColors.SurfaceElevated,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, KevinColors.StatusWorking.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Connected to ${connectionState.hostName}",
                            style = MaterialTheme.typography.titleSmall,
                            color = KevinColors.StatusWorking,
                        )
                        TextButton(onClick = onDisconnect) {
                            Icon(Icons.Default.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Disconnect")
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BridgePill("cmux", connectionState.cmuxConnected)
                        BridgePill("kevind", connectionState.kevindConnected)
                        if (usingFastEdge) {
                            BridgePill("Fast-Edge", true)
                        }
                    }
                    if (!connectionState.cmuxWarning.isNullOrBlank()) {
                        Text(
                            text = connectionState.cmuxWarning,
                            style = MaterialTheme.typography.bodySmall,
                            color = KevinColors.StatusNeedsYou,
                        )
                    }
                }
            }
        }

        is ConnectionState.Error -> {
            Surface(
                color = KevinColors.StatusError.copy(alpha = 0.14f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, KevinColors.StatusError.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = connectionState.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = KevinColors.StatusError,
                    modifier = Modifier.padding(14.dp),
                )
            }
        }
    }
}

@Composable
fun BridgePill(label: String, online: Boolean) {
    val color = if (online) KevinColors.StatusWorking else KevinColors.TextMuted
    Surface(
        color = color.copy(alpha = 0.14f),
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, color.copy(alpha = 0.4f)),
    ) {
        Text(
            text = if (online) "● $label live" else "○ $label offline",
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun HostProfileCard(
    profile: HostProfile,
    isActive: Boolean,
    isConnecting: Boolean,
    isMigratingToKey: Boolean = false,
    pinnedFingerprint: String?,
    onResetHostKey: () -> Unit,
    onMigrateToSshKey: () -> Unit = {},
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = KevinColors.Surface),
        border = BorderStroke(
            width = 1.dp,
            color = if (isActive) KevinColors.Accent else KevinColors.Border,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.Computer,
                    contentDescription = null,
                    tint = if (isActive) KevinColors.StatusWorking else KevinColors.TextSecondary,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = profile.name.ifBlank { profile.host },
                        style = MaterialTheme.typography.titleMedium,
                        color = KevinColors.TextPrimary,
                    )
                    Text(
                        text = "${profile.username}@${profile.host}:${profile.port}",
                        style = MaterialTheme.typography.labelSmall,
                        color = KevinColors.TextSecondary,
                    )
                }
                IconButton(onClick = onEdit) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit host", tint = KevinColors.TextSecondary)
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete host", tint = KevinColors.TextSecondary)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = if (profile.authType == AuthType.PRIVATE_KEY) Icons.Default.Key else Icons.Default.Lock,
                        contentDescription = null,
                        tint = KevinColors.TextMuted,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = if (profile.authType == AuthType.PRIVATE_KEY) "SSH Key" else "Password",
                        style = MaterialTheme.typography.bodySmall,
                        color = KevinColors.TextMuted,
                    )
                }

                if (isActive) {
                    OutlinedButton(onClick = onDisconnect, enabled = !isConnecting) {
                        Text(if (isConnecting) "Connecting…" else "Disconnect")
                    }
                } else {
                    Button(
                        onClick = onConnect,
                        colors = ButtonDefaults.buttonColors(containerColor = KevinColors.Accent),
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Connect")
                    }
                }
            }

            if (isActive && !isConnecting && profile.authType == AuthType.PASSWORD) {
                Surface(
                    color = KevinColors.StatusWorking.copy(alpha = 0.10f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, KevinColors.StatusWorking.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isMigratingToKey) "Switching to SSH Key…" else "Upgrade to SSH Key",
                                style = MaterialTheme.typography.labelMedium,
                                color = KevinColors.TextPrimary,
                            )
                            Text(
                                text = "Generates key on-device, installs on Mac & wipes password",
                                style = MaterialTheme.typography.labelSmall,
                                color = KevinColors.TextSecondary,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        if (isMigratingToKey) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = KevinColors.StatusWorking,
                            )
                        } else {
                            Button(
                                onClick = onMigrateToSshKey,
                                colors = ButtonDefaults.buttonColors(containerColor = KevinColors.StatusWorking),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            ) {
                                Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Switch", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }

            if (!pinnedFingerprint.isNullOrBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        color = KevinColors.SurfaceElevated,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, KevinColors.Border),
                        modifier = Modifier.weight(1f, fill = false),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.VerifiedUser,
                                contentDescription = null,
                                tint = KevinColors.StatusWorking,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = truncateFingerprint(pinnedFingerprint),
                                style = MaterialTheme.typography.labelSmall,
                                color = KevinColors.TextSecondary,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        onClick = onResetHostKey,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = "Reset key",
                            style = MaterialTheme.typography.labelSmall,
                            color = KevinColors.TextSecondary,
                        )
                    }
                }
            }
        }
    }
}

private fun truncateFingerprint(fingerprint: String): String {
    val trimmed = fingerprint.trim()
    if (trimmed.length <= 28) return trimmed
    return trimmed.take(20) + "…" + trimmed.takeLast(6)
}

@Composable
private fun HostEditorDialog(
    initial: HostProfile?,
    onDismiss: () -> Unit,
    onSave: (HostProfile) -> Unit,
) {
    var name by remember(initial?.id) { mutableStateOf(initial?.name ?: "My Mac") }
    var host by remember(initial?.id) { mutableStateOf(initial?.host ?: "") }
    var port by remember(initial?.id) { mutableStateOf((initial?.port ?: 22).toString()) }
    var username by remember(initial?.id) { mutableStateOf(initial?.username ?: "") }
    var authType by remember(initial?.id) { mutableStateOf(initial?.authType ?: AuthType.PRIVATE_KEY) }
    var password by remember(initial?.id) { mutableStateOf(initial?.password ?: "") }
    var privateKey by remember(initial?.id) { mutableStateOf(initial?.privateKey ?: "") }
    var passphrase by remember(initial?.id) { mutableStateOf(initial?.passphrase ?: "") }
    var socketOverride by remember(initial?.id) { mutableStateOf(initial?.helperSocketPath ?: "") }
    var generatedPublicKey by remember(initial?.id) { mutableStateOf<String?>(null) }
    var copiedPubKey by remember(initial?.id) { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current

    val canSave = host.isNotBlank() && username.isNotBlank() &&
        ((authType == AuthType.PASSWORD && password.isNotBlank()) ||
            (authType == AuthType.PRIVATE_KEY && privateKey.isNotBlank()))

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = KevinColors.Surface,
        title = {
            Text(
                text = if (initial == null) "Add Mac Host" else "Edit Mac Host",
                color = KevinColors.TextPrimary,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = host,
                        onValueChange = { host = it },
                        label = { Text("Host / Tailscale IP") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = port,
                        onValueChange = { port = it.filter(Char::isDigit) },
                        label = { Text("Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.width(84.dp),
                    )
                }
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("macOS Username") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = authType == AuthType.PRIVATE_KEY,
                        onClick = { authType = AuthType.PRIVATE_KEY },
                        label = { Text("SSH Private Key") },
                    )
                    FilterChip(
                        selected = authType == AuthType.PASSWORD,
                        onClick = { authType = AuthType.PASSWORD },
                        label = { Text("Password") },
                    )
                }

                if (authType == AuthType.PRIVATE_KEY) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = {
                                val kp = SshSessionManager.generateSshKeyPair(
                                    comment = "kevin-android-${username.trim().ifBlank { "user" }}",
                                )
                                privateKey = kp.privateKeyOpenSsh
                                passphrase = ""
                                generatedPublicKey = kp.publicKeyLine
                                copiedPubKey = false
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Generate SSH Key", style = MaterialTheme.typography.labelSmall)
                        }
                        if (!generatedPublicKey.isNullOrBlank()) {
                            TextButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(generatedPublicKey!!))
                                    copiedPubKey = true
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = if (copiedPubKey) "Copied .pub!" else "Copy .pub",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = KevinColors.StatusWorking,
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = privateKey,
                        onValueChange = { privateKey = it },
                        label = { Text("OpenSSH Private Key (Ed25519 / RSA)") },
                        placeholder = { Text("-----BEGIN OPENSSH PRIVATE KEY-----") },
                        textStyle = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        minLines = 3,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text("Key Passphrase (optional)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("SSH Password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                OutlinedTextField(
                    value = socketOverride,
                    onValueChange = { socketOverride = it },
                    label = { Text("kevind Socket Override (optional)") },
                    placeholder = { Text("Default macOS kevin host-helper path") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                enabled = canSave,
                colors = ButtonDefaults.buttonColors(containerColor = KevinColors.Accent),
                onClick = {
                    onSave(
                        HostProfile(
                            id = initial?.id.orEmpty(),
                            name = name.trim(),
                            host = host.trim(),
                            port = port.toIntOrNull()?.coerceIn(1, 65535) ?: 22,
                            username = username.trim(),
                            authType = authType,
                            password = password,
                            privateKey = privateKey.trim(),
                            passphrase = passphrase,
                            helperSocketPath = socketOverride.trim(),
                        )
                    )
                },
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
