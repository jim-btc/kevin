package dev.kevin.android.terminal

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import kotlin.math.max
import kotlin.math.min

/**
 * Packed cell style for fast terminal rendering without excessive allocations.
 */
data class CellStyle(
    val fgArgb: Int = DEFAULT_FG,
    val bgArgb: Int = DEFAULT_BG,
    val bold: Boolean = false,
    val dim: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val inverse: Boolean = false,
) {
    companion object {
        const val DEFAULT_FG: Int = 0xFFF0F6FC.toInt()
        const val DEFAULT_BG: Int = 0x00000000
        val Default = CellStyle()
    }
}

data class TerminalCell(
    val ch: Char = ' ',
    val style: CellStyle = CellStyle.Default,
)

data class TerminalLine(
    val cells: List<TerminalCell>,
) {
    fun plainText(): String = buildString(cells.size) {
        for (c in cells) append(c.ch)
    }.trimEnd()
}

data class TerminalSnapshot(
    val cols: Int,
    val rows: Int,
    val cursorRow: Int,
    val cursorCol: Int,
    val showCursor: Boolean,
    val isAltScreen: Boolean,
    val title: String,
    val scrollback: List<TerminalLine>,
    val screen: List<TerminalLine>,
)

/**
 * Pure-Kotlin VT100/xterm ANSI terminal buffer.
 * Supports SGR 16/256/24-bit color, cursor addressing, erase operations, scroll regions,
 * alternate screen buffer, OSC sequences, and live resize.
 */
class TerminalBuffer(
    initialCols: Int = 80,
    initialRows: Int = 24,
    private val maxScrollback: Int = 2000,
) {
    private var cols = initialCols.coerceIn(10, 400)
    private var rows = initialRows.coerceIn(4, 200)

    private var mainGrid: Array<Array<TerminalCell>> = createGrid(rows, cols)
    private var altGrid: Array<Array<TerminalCell>> = createGrid(rows, cols)
    private val scrollback = ArrayDeque<TerminalLine>()

    private var usingAltScreen = false
    private var cursorRow = 0
    private var cursorCol = 0
    private var savedRow = 0
    private var savedCol = 0
    private var savedStyle = CellStyle.Default
    private var showCursor = true
    private var pendingWrap = false

    private var scrollTop = 0
    private var scrollBottom = rows - 1
    private var currentStyle = CellStyle.Default
    private var title = ""

    private enum class ParseState {
        NORMAL,
        ESC,
        CSI,
        OSC,
        OSC_ESC,
        CHARSET,
    }

    private var state = ParseState.NORMAL
    private val paramBuf = StringBuilder()
    private val oscBuf = StringBuilder()
    private val utf8Decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)
    private var utf8Carry = ByteArray(0)

    private val activeGrid: Array<Array<TerminalCell>>
        get() = if (usingAltScreen) altGrid else mainGrid

    @Synchronized
    fun clear() {
        mainGrid = createGrid(rows, cols)
        altGrid = createGrid(rows, cols)
        scrollback.clear()
        usingAltScreen = false
        cursorRow = 0
        cursorCol = 0
        scrollTop = 0
        scrollBottom = rows - 1
        currentStyle = CellStyle.Default
        pendingWrap = false
        state = ParseState.NORMAL
        paramBuf.clear()
        oscBuf.clear()
        utf8Decoder.reset()
        utf8Carry = ByteArray(0)
    }

    @Synchronized
    fun resize(newCols: Int, newRows: Int) {
        val targetCols = newCols.coerceIn(10, 400)
        val targetRows = newRows.coerceIn(4, 200)
        if (targetCols == cols && targetRows == rows) return

        // When shrinking vertically (e.g. keyboard rising or 1-row nudge), push top overflow rows
        // above the lowest live content row into scrollback instead of chopping off active lines.
        if (!usingAltScreen && targetRows < rows) {
            val effectiveBottom = max(cursorRow, lastNonBlankRow(mainGrid))
            if (effectiveBottom >= targetRows) {
                val overflow = effectiveBottom - (targetRows - 1)
                for (r in 0 until overflow) {
                    scrollback.addLast(TerminalLine(mainGrid[r].toList()))
                    while (scrollback.size > maxScrollback) {
                        scrollback.removeFirst()
                    }
                }
                val shifted = createGrid(targetRows, targetCols)
                for (r in 0 until targetRows) {
                    val srcRow = r + overflow
                    if (srcRow < mainGrid.size) {
                        val copyCols = min(mainGrid[srcRow].size, targetCols)
                        for (c in 0 until copyCols) {
                            shifted[r][c] = mainGrid[srcRow][c]
                        }
                    }
                }
                mainGrid = shifted
                cursorRow = (cursorRow - overflow).coerceIn(0, targetRows - 1)
            } else {
                mainGrid = copyGrid(mainGrid, targetRows, targetCols)
                cursorRow = cursorRow.coerceIn(0, targetRows - 1)
            }
        } else if (!usingAltScreen && targetRows > rows && scrollback.isNotEmpty()) {
            // When growing vertically (e.g. keyboard dismissing or recovering from a 1-row nudge),
            // pull recently pushed lines back out of scrollback so height transitions stay lossless.
            val pulled = min(targetRows - rows, scrollback.size)
            val restoredTop = ArrayList<TerminalLine>(pulled)
            repeat(pulled) {
                restoredTop.add(scrollback.removeLast())
            }
            restoredTop.reverse()
            val grown = createGrid(targetRows, targetCols)
            for (r in 0 until pulled) {
                val lineCells = restoredTop[r].cells
                val copyCols = min(lineCells.size, targetCols)
                for (c in 0 until copyCols) {
                    grown[r][c] = lineCells[c]
                }
            }
            for (r in mainGrid.indices) {
                val dstRow = r + pulled
                if (dstRow < targetRows) {
                    val copyCols = min(mainGrid[r].size, targetCols)
                    for (c in 0 until copyCols) {
                        grown[dstRow][c] = mainGrid[r][c]
                    }
                }
            }
            mainGrid = grown
            cursorRow = (cursorRow + pulled).coerceIn(0, targetRows - 1)
        } else {
            mainGrid = copyGrid(mainGrid, targetRows, targetCols)
            cursorRow = cursorRow.coerceIn(0, targetRows - 1)
        }

        altGrid = copyGrid(altGrid, targetRows, targetCols)
        cols = targetCols
        rows = targetRows
        scrollTop = 0
        scrollBottom = rows - 1
        cursorCol = cursorCol.coerceIn(0, cols - 1)
        pendingWrap = false
    }

    private fun lastNonBlankRow(grid: Array<Array<TerminalCell>>): Int {
        for (r in grid.lastIndex downTo 0) {
            if (grid[r].any { it.ch != ' ' }) return r
        }
        return -1
    }

    @Synchronized
    fun feed(text: String) {
        for (i in text.indices) {
            processChar(text[i])
        }
    }

    @Synchronized
    fun feed(bytes: ByteArray, length: Int = bytes.size) {
        if (length <= 0) return
        val combined = if (utf8Carry.isEmpty()) {
            ByteBuffer.wrap(bytes, 0, length)
        } else {
            val merged = ByteArray(utf8Carry.size + length)
            System.arraycopy(utf8Carry, 0, merged, 0, utf8Carry.size)
            System.arraycopy(bytes, 0, merged, utf8Carry.size, length)
            utf8Carry = ByteArray(0)
            ByteBuffer.wrap(merged)
        }
        val out = CharBuffer.allocate(combined.remaining() + 4)
        utf8Decoder.decode(combined, out, false)
        out.flip()
        if (combined.hasRemaining()) {
            val rem = ByteArray(combined.remaining())
            combined.get(rem)
            utf8Carry = rem
        }
        while (out.hasRemaining()) {
            processChar(out.get())
        }
    }

    @Synchronized
    fun replaceWithSnapshotText(ansiText: String) {
        clear()
        feed(ansiText)
    }

    @Synchronized
    fun snapshot(): TerminalSnapshot {
        val grid = activeGrid
        val screenLines = ArrayList<TerminalLine>(rows)
        for (r in 0 until rows) {
            screenLines.add(TerminalLine(grid[r].toList()))
        }
        val sbCopy = if (usingAltScreen) emptyList() else scrollback.toList()
        return TerminalSnapshot(
            cols = cols,
            rows = rows,
            cursorRow = cursorRow,
            cursorCol = cursorCol,
            showCursor = showCursor,
            isAltScreen = usingAltScreen,
            title = title,
            scrollback = sbCopy,
            screen = screenLines,
        )
    }

    private fun processChar(ch: Char) {
        when (state) {
            ParseState.NORMAL -> processNormal(ch)
            ParseState.ESC -> processEsc(ch)
            ParseState.CSI -> processCsi(ch)
            ParseState.OSC -> processOsc(ch)
            ParseState.OSC_ESC -> {
                if (ch == '\\') {
                    finishOsc()
                    state = ParseState.NORMAL
                } else {
                    oscBuf.append('\u001B').append(ch)
                    state = ParseState.OSC
                }
            }
            ParseState.CHARSET -> {
                state = ParseState.NORMAL
            }
        }
    }

    private fun processNormal(ch: Char) {
        when (ch) {
            '\u001B' -> {
                state = ParseState.ESC
            }
            '\r' -> {
                cursorCol = 0
                pendingWrap = false
            }
            '\n', '\u000B', '\u000C' -> {
                lineFeed()
                pendingWrap = false
            }
            '\b' -> {
                if (cursorCol > 0) cursorCol--
                pendingWrap = false
            }
            '\t' -> {
                val nextTab = ((cursorCol / 8) + 1) * 8
                cursorCol = min(nextTab, cols - 1)
                pendingWrap = false
            }
            '\u0007', '\u0000' -> {
                // Bell / NUL ignored
            }
            else -> {
                if (ch.code >= 0x20) {
                    putChar(ch)
                }
            }
        }
    }

    private fun processEsc(ch: Char) {
        when (ch) {
            '[' -> {
                paramBuf.clear()
                state = ParseState.CSI
            }
            ']' -> {
                oscBuf.clear()
                state = ParseState.OSC
            }
            '(', ')', '*', '+' -> {
                state = ParseState.CHARSET
            }
            '7' -> {
                savedRow = cursorRow
                savedCol = cursorCol
                savedStyle = currentStyle
                state = ParseState.NORMAL
            }
            '8' -> {
                cursorRow = savedRow.coerceIn(0, rows - 1)
                cursorCol = savedCol.coerceIn(0, cols - 1)
                currentStyle = savedStyle
                pendingWrap = false
                state = ParseState.NORMAL
            }
            'M' -> {
                // Reverse index
                if (cursorRow == scrollTop) {
                    scrollDown(scrollTop, scrollBottom, 1)
                } else if (cursorRow > 0) {
                    cursorRow--
                }
                pendingWrap = false
                state = ParseState.NORMAL
            }
            'D' -> {
                lineFeed()
                state = ParseState.NORMAL
            }
            'E' -> {
                cursorCol = 0
                lineFeed()
                state = ParseState.NORMAL
            }
            'c' -> {
                clear()
                state = ParseState.NORMAL
            }
            else -> {
                state = ParseState.NORMAL
            }
        }
    }

    private fun processOsc(ch: Char) {
        when (ch) {
            '\u0007' -> {
                finishOsc()
                state = ParseState.NORMAL
            }
            '\u001B' -> {
                state = ParseState.OSC_ESC
            }
            else -> {
                if (oscBuf.length < 512) oscBuf.append(ch)
            }
        }
    }

    private fun finishOsc() {
        val raw = oscBuf.toString()
        val sep = raw.indexOf(';')
        if (sep > 0) {
            val code = raw.substring(0, sep)
            if (code == "0" || code == "2") {
                title = raw.substring(sep + 1)
            }
        }
        oscBuf.clear()
    }

    private fun processCsi(ch: Char) {
        if (ch.code in 0x40..0x7E) {
            executeCsi(paramBuf.toString(), ch)
            paramBuf.clear()
            state = ParseState.NORMAL
        } else {
            if (paramBuf.length < 128) paramBuf.append(ch)
        }
    }

    private fun executeCsi(rawParams: String, cmd: Char) {
        val isPrivate = rawParams.startsWith("?")
        val clean = if (isPrivate || rawParams.startsWith(">") || rawParams.startsWith("!")) {
            rawParams.substring(1)
        } else {
            rawParams
        }
        val params = if (clean.isEmpty()) {
            emptyList()
        } else {
            clean.split(';').map { it.toIntOrNull() ?: 0 }
        }
        fun p(index: Int, default: Int): Int {
            val v = params.getOrNull(index) ?: 0
            return if (v == 0) default else v
        }

        when (cmd) {
            'A' -> {
                cursorRow = max(0, cursorRow - p(0, 1))
                pendingWrap = false
            }
            'B', 'e' -> {
                cursorRow = min(rows - 1, cursorRow + p(0, 1))
                pendingWrap = false
            }
            'C', 'a' -> {
                cursorCol = min(cols - 1, cursorCol + p(0, 1))
                pendingWrap = false
            }
            'D' -> {
                cursorCol = max(0, cursorCol - p(0, 1))
                pendingWrap = false
            }
            'E' -> {
                cursorRow = min(rows - 1, cursorRow + p(0, 1))
                cursorCol = 0
                pendingWrap = false
            }
            'F' -> {
                cursorRow = max(0, cursorRow - p(0, 1))
                cursorCol = 0
                pendingWrap = false
            }
            'G', '`' -> {
                cursorCol = (p(0, 1) - 1).coerceIn(0, cols - 1)
                pendingWrap = false
            }
            'd' -> {
                cursorRow = (p(0, 1) - 1).coerceIn(0, rows - 1)
                pendingWrap = false
            }
            'H', 'f' -> {
                val r = (p(0, 1) - 1).coerceIn(0, rows - 1)
                val c = (p(1, 1) - 1).coerceIn(0, cols - 1)
                cursorRow = r
                cursorCol = c
                pendingWrap = false
            }
            'J' -> {
                val mode = params.getOrNull(0) ?: 0
                eraseDisplay(mode)
            }
            'K' -> {
                val mode = params.getOrNull(0) ?: 0
                eraseLine(mode)
            }
            'L' -> {
                if (cursorRow in scrollTop..scrollBottom) {
                    scrollDown(cursorRow, scrollBottom, p(0, 1))
                }
            }
            'M' -> {
                if (cursorRow in scrollTop..scrollBottom) {
                    scrollUp(cursorRow, scrollBottom, p(0, 1), pushScrollback = false)
                }
            }
            'P' -> {
                val count = p(0, 1)
                val row = activeGrid[cursorRow]
                for (c in cursorCol until cols) {
                    row[c] = if (c + count < cols) row[c + count] else blankCell()
                }
            }
            '@' -> {
                val count = p(0, 1)
                val row = activeGrid[cursorRow]
                for (c in cols - 1 downTo cursorCol) {
                    row[c] = if (c - count >= cursorCol) row[c - count] else blankCell()
                }
            }
            'X' -> {
                val count = p(0, 1)
                val row = activeGrid[cursorRow]
                for (c in cursorCol until min(cols, cursorCol + count)) {
                    row[c] = blankCell()
                }
            }
            'S' -> {
                scrollUp(scrollTop, scrollBottom, p(0, 1), pushScrollback = !usingAltScreen && scrollTop == 0)
            }
            'T' -> {
                scrollDown(scrollTop, scrollBottom, p(0, 1))
            }
            'r' -> {
                val top = (p(0, 1) - 1).coerceIn(0, rows - 1)
                val bottom = (p(1, rows) - 1).coerceIn(0, rows - 1)
                if (top < bottom) {
                    scrollTop = top
                    scrollBottom = bottom
                } else {
                    scrollTop = 0
                    scrollBottom = rows - 1
                }
                cursorRow = 0
                cursorCol = 0
                pendingWrap = false
            }
            's' -> {
                savedRow = cursorRow
                savedCol = cursorCol
                savedStyle = currentStyle
            }
            'u' -> {
                cursorRow = savedRow.coerceIn(0, rows - 1)
                cursorCol = savedCol.coerceIn(0, cols - 1)
                currentStyle = savedStyle
                pendingWrap = false
            }
            'm' -> applySgr(if (params.isEmpty()) listOf(0) else params)
            'h' -> if (isPrivate) setDecPrivateMode(params, enabled = true)
            'l' -> if (isPrivate) setDecPrivateMode(params, enabled = false)
        }
    }

    private fun setDecPrivateMode(params: List<Int>, enabled: Boolean) {
        for (mode in params) {
            when (mode) {
                25 -> showCursor = enabled
                47, 1047, 1049 -> {
                    if (enabled && !usingAltScreen) {
                        if (mode == 1049) {
                            savedRow = cursorRow
                            savedCol = cursorCol
                            savedStyle = currentStyle
                        }
                        usingAltScreen = true
                        altGrid = createGrid(rows, cols)
                        cursorRow = 0
                        cursorCol = 0
                        scrollTop = 0
                        scrollBottom = rows - 1
                        pendingWrap = false
                    } else if (!enabled && usingAltScreen) {
                        usingAltScreen = false
                        if (mode == 1049) {
                            cursorRow = savedRow.coerceIn(0, rows - 1)
                            cursorCol = savedCol.coerceIn(0, cols - 1)
                            currentStyle = savedStyle
                        }
                        scrollTop = 0
                        scrollBottom = rows - 1
                        pendingWrap = false
                    }
                }
            }
        }
    }

    private fun applySgr(params: List<Int>) {
        var i = 0
        while (i < params.size) {
            when (val code = params[i]) {
                0 -> currentStyle = CellStyle.Default
                1 -> currentStyle = currentStyle.copy(bold = true)
                2 -> currentStyle = currentStyle.copy(dim = true)
                3 -> currentStyle = currentStyle.copy(italic = true)
                4 -> currentStyle = currentStyle.copy(underline = true)
                7 -> currentStyle = currentStyle.copy(inverse = true)
                22 -> currentStyle = currentStyle.copy(bold = false, dim = false)
                23 -> currentStyle = currentStyle.copy(italic = false)
                24 -> currentStyle = currentStyle.copy(underline = false)
                27 -> currentStyle = currentStyle.copy(inverse = false)
                in 30..37 -> currentStyle = currentStyle.copy(fgArgb = ANSI_16[code - 30])
                39 -> currentStyle = currentStyle.copy(fgArgb = CellStyle.DEFAULT_FG)
                in 40..47 -> currentStyle = currentStyle.copy(bgArgb = ANSI_16[code - 40])
                49 -> currentStyle = currentStyle.copy(bgArgb = CellStyle.DEFAULT_BG)
                in 90..97 -> currentStyle = currentStyle.copy(fgArgb = ANSI_16[8 + (code - 90)])
                in 100..107 -> currentStyle = currentStyle.copy(bgArgb = ANSI_16[8 + (code - 100)])
                38, 48 -> {
                    val isFg = code == 38
                    val mode = params.getOrNull(i + 1)
                    if (mode == 5 && i + 2 < params.size) {
                        val color = ansi256ToArgb(params[i + 2])
                        currentStyle = if (isFg) currentStyle.copy(fgArgb = color) else currentStyle.copy(bgArgb = color)
                        i += 2
                    } else if (mode == 2 && i + 4 < params.size) {
                        val r = params[i + 2].coerceIn(0, 255)
                        val g = params[i + 3].coerceIn(0, 255)
                        val b = params[i + 4].coerceIn(0, 255)
                        val color = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                        currentStyle = if (isFg) currentStyle.copy(fgArgb = color) else currentStyle.copy(bgArgb = color)
                        i += 4
                    }
                }
            }
            i++
        }
    }

    private fun putChar(ch: Char) {
        if (pendingWrap) {
            cursorCol = 0
            lineFeed()
            pendingWrap = false
        }
        activeGrid[cursorRow][cursorCol] = TerminalCell(ch, currentStyle)
        if (cursorCol == cols - 1) {
            pendingWrap = true
        } else {
            cursorCol++
        }
    }

    private fun lineFeed() {
        if (cursorRow == scrollBottom) {
            scrollUp(scrollTop, scrollBottom, 1, pushScrollback = !usingAltScreen && scrollTop == 0)
        } else if (cursorRow < rows - 1) {
            cursorRow++
        }
    }

    private fun eraseDisplay(mode: Int) {
        val grid = activeGrid
        when (mode) {
            0 -> {
                eraseLine(0)
                for (r in cursorRow + 1 until rows) {
                    grid[r] = blankRow(cols)
                }
            }
            1 -> {
                for (r in 0 until cursorRow) {
                    grid[r] = blankRow(cols)
                }
                eraseLine(1)
            }
            2, 3 -> {
                for (r in 0 until rows) {
                    grid[r] = blankRow(cols)
                }
                if (mode == 3 && !usingAltScreen) {
                    scrollback.clear()
                }
            }
        }
    }

    private fun eraseLine(mode: Int) {
        val row = activeGrid[cursorRow]
        when (mode) {
            0 -> for (c in cursorCol until cols) row[c] = blankCell()
            1 -> for (c in 0..cursorCol) row[c] = blankCell()
            2 -> for (c in 0 until cols) row[c] = blankCell()
        }
    }

    private fun scrollUp(top: Int, bottom: Int, count: Int, pushScrollback: Boolean) {
        if (top > bottom || top < 0 || bottom >= rows) return
        val grid = activeGrid
        val lines = count.coerceIn(1, bottom - top + 1)
        if (pushScrollback) {
            for (i in 0 until lines) {
                scrollback.addLast(TerminalLine(grid[top + i].toList()))
                while (scrollback.size > maxScrollback) {
                    scrollback.removeFirst()
                }
            }
        }
        for (r in top..bottom - lines) {
            grid[r] = grid[r + lines]
        }
        for (r in bottom - lines + 1..bottom) {
            grid[r] = blankRow(cols)
        }
    }

    private fun scrollDown(top: Int, bottom: Int, count: Int) {
        if (top > bottom || top < 0 || bottom >= rows) return
        val grid = activeGrid
        val lines = count.coerceIn(1, bottom - top + 1)
        for (r in bottom downTo top + lines) {
            grid[r] = grid[r - lines]
        }
        for (r in top until top + lines) {
            grid[r] = blankRow(cols)
        }
    }

    private fun blankCell() = TerminalCell(' ', CellStyle(bgArgb = currentStyle.bgArgb))

    private fun blankRow(width: Int) = Array(width) { TerminalCell(' ', CellStyle.Default) }

    private fun createGrid(r: Int, c: Int) = Array(r) { blankRow(c) }

    private fun copyGrid(old: Array<Array<TerminalCell>>, newRows: Int, newCols: Int): Array<Array<TerminalCell>> {
        val out = createGrid(newRows, newCols)
        val copyRows = min(old.size, newRows)
        for (r in 0 until copyRows) {
            val copyCols = min(old[r].size, newCols)
            for (c in 0 until copyCols) {
                out[r][c] = old[r][c]
            }
        }
        return out
    }

    companion object {
        private val ANSI_16 = intArrayOf(
            0xFF484F58.toInt(), // 0 black
            0xFFFF7B72.toInt(), // 1 red
            0xFF3FB950.toInt(), // 2 green
            0xFFD29922.toInt(), // 3 yellow
            0xFF58A6FF.toInt(), // 4 blue
            0xFFBC8CFF.toInt(), // 5 magenta
            0xFF39C5CF.toInt(), // 6 cyan
            0xFFB1BAC4.toInt(), // 7 white
            0xFF6E7681.toInt(), // 8 bright black
            0xFFFFA198.toInt(), // 9 bright red
            0xFF56D364.toInt(), // 10 bright green
            0xFFE3B341.toInt(), // 11 bright yellow
            0xFF79C0FF.toInt(), // 12 bright blue
            0xFFD2A8FF.toInt(), // 13 bright magenta
            0xFF56D4DD.toInt(), // 14 bright cyan
            0xFFF0F6FC.toInt(), // 15 bright white
        )

        private fun ansi256ToArgb(index: Int): Int {
            val idx = index.coerceIn(0, 255)
            if (idx < 16) return ANSI_16[idx]
            if (idx >= 232) {
                val gray = 8 + (idx - 232) * 10
                return (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray
            }
            val n = idx - 16
            val r = (n / 36) * 51
            val g = ((n / 6) % 6) * 51
            val b = (n % 6) * 51
            return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
}
