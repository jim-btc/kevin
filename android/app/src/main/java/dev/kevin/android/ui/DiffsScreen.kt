package dev.kevin.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Difference
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.kevin.android.model.AgentItem
import dev.kevin.android.ssh.GitChangedFile
import dev.kevin.android.ssh.GitRepoDiffState
import dev.kevin.android.ui.theme.KevinColors
import dev.kevin.android.viewmodel.DetailSurface

private val DIFF_ADD_BG = Color(0xFF142E1F)
private val DIFF_DEL_BG = Color(0xFF33181D)
private val DIFF_HUNK_BG = Color(0xFF182232)

@Composable
fun DiffsScreen(
    agent: AgentItem?,
    state: GitRepoDiffState,
    queueCount: Int,
    onBack: () -> Unit,
    onSwitchSurface: (DetailSurface) -> Unit,
    onJumpNext: () -> Unit,
    onRefresh: () -> Unit,
    onRefreshFile: () -> Unit,
    onSelectFile: (GitChangedFile) -> Unit,
    onClearSelectedFile: () -> Unit,
    onToggleFullFile: (Boolean) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(KevinColors.Background),
    ) {
        AgentDetailTopBar(
            agent = agent,
            surface = DetailSurface.DIFFS,
            queueCount = queueCount,
            onBack = onBack,
            onSwitchSurface = onSwitchSurface,
            onJumpNext = onJumpNext,
        )

        if (state.selectedFilePath != null) {
            FileDiffViewer(
                state = state,
                onBackToList = onClearSelectedFile,
                onRefresh = onRefreshFile,
                onToggleFullFile = onToggleFullFile,
            )
            return
        }

        // Repo summary bar
        Surface(
            color = KevinColors.Surface,
            border = BorderStroke(1.dp, KevinColors.Border),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (state.branch.isNotBlank()) "branch: ${state.branch}" else "Git Changes",
                        style = MaterialTheme.typography.titleSmall,
                        color = KevinColors.TextPrimary,
                    )
                    Text(
                        text = "${state.files.size} changed · +${state.totalAdditions} / -${state.totalDeletions}",
                        style = MaterialTheme.typography.labelSmall,
                        color = KevinColors.TextSecondary,
                    )
                }
                RefreshHeaderButton(
                    isRefreshing = state.isLoading,
                    onClick = onRefresh,
                    contentDescription = "Refresh diffs",
                    buttonSize = 32.dp,
                    iconSize = 18.dp,
                )
            }
        }

        KevinPullToRefreshBox(
            isRefreshing = state.isLoading,
            onRefresh = onRefresh,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            when {
                state.isLoading && state.files.isEmpty() -> {
                    CircularProgressIndicator(
                        color = KevinColors.Accent,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }

                !state.error.isNullOrBlank() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = state.error,
                            style = MaterialTheme.typography.bodyMedium,
                            color = KevinColors.TextSecondary,
                            modifier = Modifier.padding(24.dp),
                        )
                    }
                }

                state.files.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Working tree clean — no uncommitted changes.\nPull down to refresh.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = KevinColors.TextSecondary,
                            modifier = Modifier.padding(24.dp),
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(state.files, key = { it.path }) { file ->
                            ChangedFileRow(file = file, onClick = { onSelectFile(file) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChangedFileRow(file: GitChangedFile, onClick: () -> Unit) {
    val badgeColor = when (file.statusCode) {
        "A", "??" -> KevinColors.DiffAdd
        "D" -> KevinColors.DiffRemove
        else -> KevinColors.StatusReview
    }
    Surface(
        color = KevinColors.Surface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, KevinColors.Border),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                color = badgeColor.copy(alpha = 0.18f),
                shape = RoundedCornerShape(5.dp),
            ) {
                Text(
                    text = file.statusCode,
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeColor,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            Text(
                text = file.path,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = KevinColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (file.additions > 0 || file.deletions > 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (file.additions > 0) {
                        Text("+${file.additions}", style = MaterialTheme.typography.labelSmall, color = KevinColors.DiffAdd)
                    }
                    if (file.deletions > 0) {
                        Text("-${file.deletions}", style = MaterialTheme.typography.labelSmall, color = KevinColors.DiffRemove)
                    }
                }
            }
        }
    }
}

@Composable
private fun FileDiffViewer(
    state: GitRepoDiffState,
    onBackToList: () -> Unit,
    onRefresh: () -> Unit,
    onToggleFullFile: (Boolean) -> Unit,
) {
    val filePath = state.selectedFilePath.orEmpty()
    val lang = remember(filePath) { SyntaxHighlighter.detectLanguageFromPath(filePath) }

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(
            color = KevinColors.SurfaceElevated,
            border = BorderStroke(1.dp, KevinColors.Border),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBackToList, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to files", tint = KevinColors.TextPrimary)
                }
                Text(
                    text = filePath.substringAfterLast('/'),
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                    color = KevinColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                val copyPayload = remember(state.viewingFullFile, state.selectedFileContent, state.selectedDiffLines) {
                    if (state.viewingFullFile) {
                        state.selectedFileContent.orEmpty()
                    } else {
                        state.selectedDiffLines.joinToString("\n")
                    }
                }
                if (copyPayload.isNotBlank()) {
                    CompactCopyChip(textToCopy = copyPayload)
                }
                RefreshHeaderButton(
                    isRefreshing = state.isLoadingDetail,
                    onClick = onRefresh,
                    contentDescription = "Refresh file",
                    buttonSize = 32.dp,
                    iconSize = 16.dp,
                )
                TextButton(onClick = { onToggleFullFile(!state.viewingFullFile) }) {
                    Icon(
                        imageVector = if (state.viewingFullFile) Icons.Default.Difference else Icons.Default.Code,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(if (state.viewingFullFile) "Diff" else "Full File", style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        val hasContent = if (state.viewingFullFile) state.selectedFileContent != null else state.selectedDiffLines.isNotEmpty()
        KevinPullToRefreshBox(
            isRefreshing = state.isLoadingDetail,
            onRefresh = onRefresh,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(KevinColors.CodeBackground),
        ) {
            if (state.isLoadingDetail && !hasContent) {
                CircularProgressIndicator(
                    color = KevinColors.Accent,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else if (state.viewingFullFile) {
                val lines = remember(state.selectedFileContent) {
                    (state.selectedFileContent ?: "").lines()
                }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 8.dp),
                ) {
                    itemsIndexed(lines) { idx, line ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 1.dp),
                        ) {
                            Text(
                                text = "%4d  ".format(idx + 1),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = KevinColors.TextMuted,
                            )
                            SelectionContainer(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = remember(line, lang) { SyntaxHighlighter.highlight(line, lang) },
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                    color = KevinColors.TextPrimary,
                                    softWrap = true,
                                )
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 8.dp),
                ) {
                    items(state.selectedDiffLines) { line ->
                        val rowBg = when {
                            line.startsWith("+") && !line.startsWith("+++") -> DIFF_ADD_BG
                            line.startsWith("-") && !line.startsWith("---") -> DIFF_DEL_BG
                            line.startsWith("@@") -> DIFF_HUNK_BG
                            else -> Color.Transparent
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(rowBg)
                                .padding(horizontal = 8.dp, vertical = 1.dp),
                        ) {
                            SelectionContainer {
                                Text(
                                    text = remember(line, lang) { SyntaxHighlighter.highlightDiffLine(line, lang) },
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                    color = KevinColors.TextPrimary,
                                    softWrap = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
