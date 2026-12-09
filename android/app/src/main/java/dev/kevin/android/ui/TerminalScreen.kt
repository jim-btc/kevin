package dev.kevin.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.kevin.android.model.AgentItem
import dev.kevin.android.model.CmuxGrid
import dev.kevin.android.model.CmuxSpan
import dev.kevin.android.model.CmuxStyle
import dev.kevin.android.model.ConnectionState
import dev.kevin.android.terminal.CellStyle
import dev.kevin.android.terminal.TerminalLine
import dev.kevin.android.terminal.TerminalSnapshot
import dev.kevin.android.ui.theme.KevinColors
import dev.kevin.android.viewmodel.DetailSurface

private data class QuickKey(val label: String, val cmuxKey: String, val rawBytes: ByteArray)

private val QUICK_KEYS = listOf(
    QuickKey("Esc", "escape", byteArrayOf(0x1B)),
    QuickKey("Tab", "tab", byteArrayOf('\t'.code.toByte())),
    QuickKey("⇧Tab", "shift-tab", "\u001B[Z".toByteArray()),
    QuickKey("^C", "ctrl-c", byteArrayOf(0x03)),
    QuickKey("^D", "ctrl-d", byteArrayOf(0x04)),
    QuickKey("^Z", "ctrl-z", byteArrayOf(0x1A)),
    QuickKey("↑", "up", "\u001B[A".toByteArray()),
    QuickKey("↓", "down", "\u001B[B".toByteArray()),
    QuickKey("←", "left", "\u001B[D".toByteArray()),
    QuickKey("→", "right", "\u001B[C".toByteArray()),
    QuickKey("Enter", "enter", byteArrayOf('\r'.code.toByte())),
    QuickKey("PgUp", "page-up", "\u001B[5~".toByteArray()),
    QuickKey("PgDn", "page-down", "\u001B[6~".toByteArray()),
)

@Composable
fun CmuxTerminalScreen(
    agent: AgentItem?,
    grid: CmuxGrid?,
    queueCount: Int,
    onBack: () -> Unit,
    onSwitchSurface: (DetailSurface) -> Unit,
    onJumpNext: () -> Unit,
    onResize: (cols: Int, rows: Int) -> Unit,
    onSubmitLine: (String) -> Unit,
    onSendKey: (String) -> Unit,
) {
    var fontSizeSp by remember { mutableFloatStateOf(11.5f) }
    var inputLine by remember { mutableStateOf("") }
    var lastRequestedSize by remember(agent?.surfaceId) { mutableStateOf(0 to 0) }
    val listState = rememberLazyListState()

    val renderedLines = remember(grid) {
        if (grid == null) emptyList() else renderCmuxGridLines(grid)
    }

    LaunchedEffect(renderedLines.size) {
        if (renderedLines.isNotEmpty()) {
            listState.scrollToItem(renderedLines.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(KevinColors.CodeBackground)
            .imePadding(),
    ) {
        AgentDetailTopBar(
            agent = agent,
            surface = DetailSurface.TERMINAL,
            queueCount = queueCount,
            onBack = onBack,
            onSwitchSurface = onSwitchSurface,
            onJumpNext = onJumpNext,
        )

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(parseHexColor(grid?.terminalTheme?.background) ?: KevinColors.CodeBackground),
        ) {
            val fontScale = LocalDensity.current.fontScale
            val charWidthDp = fontSizeSp * fontScale * 0.62f
            val lineHeightDp = fontSizeSp * fontScale * 1.38f
            val cols = ((maxWidth.value - 12f) / charWidthDp).toInt().coerceIn(32, 180)
            val rows = ((maxHeight.value - 12f) / lineHeightDp).toInt().coerceIn(12, 80)

            LaunchedEffect(agent?.surfaceId, cols, rows) {
                if (lastRequestedSize != (cols to rows)) {
                    lastRequestedSize = cols to rows
                    onResize(cols, rows)
                }
            }

            if (grid == null) {
                Text(
                    text = "Attaching live cmux terminal…",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = KevinColors.TextSecondary,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                ) {
                    itemsIndexed(renderedLines) { _, line ->
                        SelectionContainer {
                            Text(
                                text = line,
                                fontFamily = FontFamily.Monospace,
                                fontSize = fontSizeSp.sp,
                                lineHeight = (fontSizeSp * 1.35f).sp,
                                softWrap = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            // Floating font size & copy controls in top-right corner
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Surface(
                    color = KevinColors.Surface.copy(alpha = 0.85f),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (grid != null) {
                            val screenText = remember(grid) {
                                grid.extractScreenLines().dropLastWhile { it.isBlank() }.joinToString("\n")
                            }
                            CompactCopyChip(textToCopy = screenText)
                        }
                        IconButton(
                            onClick = { fontSizeSp = (fontSizeSp - 1f).coerceAtLeast(8.5f) },
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(Icons.Default.ZoomOut, contentDescription = "Smaller text", tint = KevinColors.TextSecondary, modifier = Modifier.size(16.dp))
                        }
                        IconButton(
                            onClick = { fontSizeSp = (fontSizeSp + 1f).coerceAtMost(18f) },
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(Icons.Default.ZoomIn, contentDescription = "Larger text", tint = KevinColors.TextSecondary, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        // Quick-key bar
        QuickKeyStrip(onKey = { onSendKey(it.cmuxKey) })

        // Command input bar
        TerminalInputBar(
            value = inputLine,
            onValueChange = { inputLine = it },
            placeholder = "Type input or command…",
            onSubmit = {
                val line = inputLine
                inputLine = ""
                onSubmitLine(line)
            },
        )
    }
}

@Composable
fun FallbackShellScreen(
    connectionState: ConnectionState,
    snapshot: TerminalSnapshot,
    isShellConnected: Boolean,
    onOpenShell: (cols: Int, rows: Int) -> Unit,
    onResize: (cols: Int, rows: Int) -> Unit,
    onSendBytes: (ByteArray) -> Unit,
    onGoToHosts: () -> Unit,
) {
    var fontSizeSp by remember { mutableFloatStateOf(11.5f) }
    var inputLine by remember { mutableStateOf("") }
    var lastSize by remember { mutableStateOf(0 to 0) }
    val listState = rememberLazyListState()

    val allLines = remember(snapshot) {
        renderTerminalSnapshot(snapshot)
    }

    LaunchedEffect(allLines.size, snapshot.cursorRow) {
        if (allLines.isNotEmpty()) {
            listState.scrollToItem(allLines.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(KevinColors.CodeBackground)
            .imePadding(),
    ) {
        Surface(
            color = KevinColors.Surface,
            border = BorderStroke(1.dp, KevinColors.Border),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text("Direct SSH Shell", style = MaterialTheme.typography.titleMedium, color = KevinColors.TextPrimary)
                    Text(
                        text = if (isShellConnected) "Interactive PTY (${snapshot.cols}×${snapshot.rows})" else "Works with tmux, agy, claude, or bash/zsh",
                        style = MaterialTheme.typography.bodySmall,
                        color = KevinColors.TextSecondary,
                    )
                }
                if (connectionState is ConnectionState.Connected) {
                    Button(
                        onClick = { onOpenShell(lastSize.first.coerceAtLeast(32), lastSize.second.coerceAtLeast(12)) },
                        colors = ButtonDefaults.buttonColors(containerColor = KevinColors.Accent),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (isShellConnected) "Restart" else "Open Shell")
                    }
                }
            }
        }

        if (connectionState !is ConnectionState.Connected) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Connect to a Mac host first", color = KevinColors.TextSecondary)
                    Button(
                        onClick = onGoToHosts,
                        colors = ButtonDefaults.buttonColors(containerColor = KevinColors.Accent),
                    ) {
                        Text("Open Hosts")
                    }
                }
            }
            return
        }

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(KevinColors.CodeBackground),
        ) {
            val fontScale = LocalDensity.current.fontScale
            val charWidthDp = fontSizeSp * fontScale * 0.62f
            val lineHeightDp = fontSizeSp * fontScale * 1.38f
            val cols = ((maxWidth.value - 12f) / charWidthDp).toInt().coerceIn(32, 180)
            val rows = ((maxHeight.value - 12f) / lineHeightDp).toInt().coerceIn(12, 80)

            LaunchedEffect(cols, rows, isShellConnected) {
                if (lastSize != (cols to rows)) {
                    lastSize = cols to rows
                    if (isShellConnected) onResize(cols, rows)
                }
            }

            val hasOutput = remember(allLines) { allLines.any { it.text.isNotBlank() } }

            if (!isShellConnected && !hasOutput) {
                Text(
                    text = "Tap \"Open Shell\" to launch an interactive SSH PTY on your Mac.",
                    style = MaterialTheme.typography.bodySmall,
                    color = KevinColors.TextSecondary,
                    modifier = Modifier.align(Alignment.Center).padding(20.dp),
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(6.dp),
                ) {
                    items(allLines) { line ->
                        SelectionContainer {
                            Text(
                                text = line,
                                fontFamily = FontFamily.Monospace,
                                fontSize = fontSizeSp.sp,
                                lineHeight = (fontSizeSp * 1.35f).sp,
                                softWrap = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            // Floating font size & copy controls in top-right corner
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Surface(
                    color = KevinColors.Surface.copy(alpha = 0.85f),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (hasOutput) {
                            val shellText = remember(snapshot) {
                                (snapshot.scrollback.takeLast(80) + snapshot.screen)
                                    .map { it.plainText() }
                                    .dropLastWhile { it.isBlank() }
                                    .joinToString("\n")
                            }
                            CompactCopyChip(textToCopy = shellText)
                        }
                        IconButton(
                            onClick = { fontSizeSp = (fontSizeSp - 1f).coerceAtLeast(8.5f) },
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(Icons.Default.ZoomOut, contentDescription = "Smaller text", tint = KevinColors.TextSecondary, modifier = Modifier.size(16.dp))
                        }
                        IconButton(
                            onClick = { fontSizeSp = (fontSizeSp + 1f).coerceAtMost(18f) },
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(Icons.Default.ZoomIn, contentDescription = "Larger text", tint = KevinColors.TextSecondary, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        QuickKeyStrip(onKey = { onSendBytes(it.rawBytes) })

        TerminalInputBar(
            value = inputLine,
            onValueChange = { inputLine = it },
            placeholder = "Run command (e.g. tmux attach, agy)…",
            onSubmit = {
                onSendBytes((inputLine + "\r").toByteArray(Charsets.UTF_8))
                inputLine = ""
            },
        )
    }
}

@Composable
private fun QuickKeyStrip(onKey: (QuickKey) -> Unit) {
    Surface(
        color = KevinColors.Surface,
        border = BorderStroke(1.dp, KevinColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(QUICK_KEYS) { key ->
                Surface(
                    onClick = { onKey(key) },
                    color = KevinColors.SurfaceElevated,
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, KevinColors.Border),
                ) {
                    Text(
                        text = key.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = KevinColors.TextPrimary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TerminalInputBar(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    onSubmit: () -> Unit,
) {
    Surface(
        color = KevinColors.Surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                placeholder = { Text(placeholder, style = MaterialTheme.typography.bodySmall, color = KevinColors.TextMuted) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSubmit() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = KevinColors.Accent,
                    unfocusedBorderColor = KevinColors.Border,
                    focusedContainerColor = KevinColors.CodeBackground,
                    unfocusedContainerColor = KevinColors.CodeBackground,
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onSubmit) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send", tint = KevinColors.Accent)
            }
        }
    }
}

private fun parseHexColor(hex: String?): Color? {
    if (hex.isNullOrBlank()) return null
    val cleaned = hex.removePrefix("#")
    val value = cleaned.toLongOrNull(16) ?: return null
    return when (cleaned.length) {
        6 -> Color((0xFF000000L or value).toInt())
        8 -> Color(value.toInt())
        else -> null
    }
}

private fun renderCmuxGridLines(grid: CmuxGrid): List<AnnotatedString> {
    val styleById = grid.styles.associateBy { it.id }
    val defaultFg = parseHexColor(grid.terminalTheme?.foreground) ?: KevinColors.TextPrimary
    val defaultBg = parseHexColor(grid.terminalTheme?.background) ?: Color.Transparent
    val cursorColor = parseHexColor(grid.terminalTheme?.cursor) ?: KevinColors.Accent

    val output = mutableListOf<AnnotatedString>()

    // Optional recent scrollback
    if (grid.scrollbackSpans.isNotEmpty()) {
        val sbByRow = grid.scrollbackSpans.groupBy { it.row }
        val maxSbRow = sbByRow.keys.maxOrNull() ?: -1
        val startRow = (maxSbRow - 120).coerceAtLeast(0)
        for (r in startRow..maxSbRow) {
            val spans = sbByRow[r]?.sortedBy { it.column }.orEmpty()
            output.add(buildCmuxRow(spans, styleById, defaultFg, defaultBg, cursorCol = -1, cursorColor = cursorColor))
        }
    }

    // Active screen rows
    val byRow = grid.rowSpans.groupBy { it.row }
    for (r in 0 until grid.rows) {
        val spans = byRow[r]?.sortedBy { it.column }.orEmpty()
        val cur = grid.cursor
        val cursorCol = if (cur != null && cur.visible && cur.row == r) cur.column else -1
        output.add(buildCmuxRow(spans, styleById, defaultFg, defaultBg, cursorCol, cursorColor))
    }
    return output
}

private fun buildCmuxRow(
    spans: List<CmuxSpan>,
    styleById: Map<Int, CmuxStyle>,
    defaultFg: Color,
    defaultBg: Color,
    cursorCol: Int,
    cursorColor: Color,
): AnnotatedString = buildAnnotatedString {
    var col = 0
    for (span in spans) {
        if (span.column > col) {
            val gap = (span.column - col).coerceAtMost(300)
            append(" ".repeat(gap))
            col += gap
        }
        val st = styleById[span.styleId]
        val fg = parseHexColor(st?.foreground) ?: defaultFg
        val bg = parseHexColor(st?.background) ?: defaultBg
        val finalFg = if (st?.inverse == true) (if (bg == Color.Transparent) KevinColors.CodeBackground else bg) else fg
        val finalBg = if (st?.inverse == true) fg else bg

        val start = length
        append(span.text)
        addStyle(
            SpanStyle(
                color = if (st?.faint == true) finalFg.copy(alpha = 0.6f) else finalFg,
                background = finalBg,
                fontWeight = if (st?.bold == true) FontWeight.Bold else FontWeight.Normal,
                fontStyle = if (st?.italic == true) FontStyle.Italic else FontStyle.Normal,
                textDecoration = when {
                    st?.underline == true -> TextDecoration.Underline
                    st?.strikethrough == true -> TextDecoration.LineThrough
                    else -> TextDecoration.None
                },
            ),
            start,
            length,
        )
        col += maxOf(span.cellWidth, span.text.length)
    }
    if (cursorCol >= 0) {
        val safeCursor = cursorCol.coerceAtMost(300)
        if (safeCursor >= length) {
            append(" ".repeat(safeCursor - length + 1))
        }
        addStyle(
            SpanStyle(background = cursorColor, color = KevinColors.CodeBackground),
            safeCursor,
            (safeCursor + 1).coerceAtMost(length),
        )
    }
    if (length == 0) append(" ")
}

private fun renderTerminalSnapshot(snapshot: TerminalSnapshot): List<AnnotatedString> {
    val lines = mutableListOf<AnnotatedString>()
    val recentSb = snapshot.scrollback.takeLast(200)
    for (line in recentSb) {
        lines.add(renderTerminalLine(line, cursorCol = -1))
    }
    for (r in snapshot.screen.indices) {
        val cCol = if (snapshot.showCursor && snapshot.cursorRow == r) snapshot.cursorCol else -1
        lines.add(renderTerminalLine(snapshot.screen[r], cursorCol = cCol))
    }
    return lines
}

private fun renderTerminalLine(line: TerminalLine, cursorCol: Int): AnnotatedString = buildAnnotatedString {
    val cells = line.cells
    var lastNonBlank = cells.indexOfLast { it.ch != ' ' || it.style.bgArgb != CellStyle.DEFAULT_BG }
    if (cursorCol > lastNonBlank) lastNonBlank = cursorCol.coerceAtMost(cells.lastIndex)
    if (lastNonBlank < 0) {
        append(" ")
        return@buildAnnotatedString
    }

    for (c in 0..lastNonBlank) {
        val cell = cells[c]
        val isCursor = c == cursorCol
        val baseFg = Color(cell.style.fgArgb)
        val baseBg = if (cell.style.bgArgb == CellStyle.DEFAULT_BG) Color.Transparent else Color(cell.style.bgArgb)
        val fg = when {
            isCursor -> KevinColors.CodeBackground
            cell.style.inverse -> if (baseBg == Color.Transparent) KevinColors.CodeBackground else baseBg
            cell.style.dim -> baseFg.copy(alpha = 0.6f)
            else -> baseFg
        }
        val bg = when {
            isCursor -> KevinColors.Accent
            cell.style.inverse -> baseFg
            else -> baseBg
        }
        val start = length
        append(cell.ch)
        addStyle(
            SpanStyle(
                color = fg,
                background = bg,
                fontWeight = if (cell.style.bold) FontWeight.Bold else FontWeight.Normal,
                fontStyle = if (cell.style.italic) FontStyle.Italic else FontStyle.Normal,
                textDecoration = if (cell.style.underline) TextDecoration.Underline else TextDecoration.None,
            ),
            start,
            length,
        )
    }
}
