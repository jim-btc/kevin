package dev.kevin.android.ui

/**
 * Resolves single-line and multi-line wrapped HTTP(S) URLs across terminal viewport/scrollback
 * rows, including Oh My Pi padded layouts, zero-indent right-margined wraps, and box-bordered
 * TUIs (`│ `, `┃ `, `║ `, `▏`, `▎`, `▍`, `▌`, `|`, `>`).
 *
 * Ported directly from upstream `STRML/kevin` commit `9f5bf95` (`TerminalLinkPolicy`).
 */
object TerminalLinkResolver {

    data class RowSpanRange(
        val row: Int,
        val startCol: Int,
        val endCol: Int,
    )

    data class ResolvedTerminalLink(
        val url: String,
        val segments: List<RowSpanRange>,
    )

    private val URL_REGEX = Regex("""https?://[^\s<>"•◦▪●○\u2500-\u257F]+""")
    private val GUTTER_CHARS = setOf('│', '┃', '║', '▏', '▎', '▍', '▌', '|', '>')
    private val RIGHT_BORDER_CHARS = setOf('│', '┃', '║', '|')
    private val BULLET_MARKER_CHARS = setOf('•', '◦', '▪', '●', '○', '▸', '▹', '⁃', '–', '—', '-', '*', '+')
    private val TRAILING_PUNCTUATION = setOf('.', ',', ';', ':', '!', '?', '\'', '"', '>')

    private data class LogicalLineGroup(
        val startRow: Int,
        val endRow: Int,
        val combined: String,
        val rowStartOffsets: IntArray,
        val rowStripCounts: IntArray,
        val rowContentCounts: IntArray,
    )

    private fun trimTrailingHorizontalWhitespace(line: String): String {
        var end = line.length
        while (end > 0 && (line[end - 1] == ' ' || line[end - 1] == '\t')) {
            end--
        }
        return line.substring(0, end)
    }

    private fun stripOptionalRightBorder(trimmed: String, hasLeftGutter: Boolean): String {
        if (!hasLeftGutter || trimmed.isEmpty()) return trimmed
        if (trimmed.last() in RIGHT_BORDER_CHARS) {
            return trimTrailingHorizontalWhitespace(trimmed.dropLast(1))
        }
        return trimmed
    }

    private fun leadingMarginPrefix(line: String): String {
        var idx = 0
        var leadingSpaces = 0
        while (idx < line.length && line[idx] == ' ' && leadingSpaces < 8) {
            idx++
            leadingSpaces++
        }
        if (idx < line.length && leadingSpaces <= 4 && line[idx] in GUTTER_CHARS) {
            idx++
            var trailingSpaces = 0
            while (idx < line.length && line[idx] == ' ' && trailingSpaces < 4) {
                idx++
                trailingSpaces++
            }
            return line.substring(0, idx)
        }
        return line.substring(0, leadingSpaces)
    }

    private fun startsIndependentUrlOrPath(content: String): Boolean {
        val lowered = content.lowercase()
        return lowered.startsWith("http://") ||
            lowered.startsWith("https://") ||
            lowered.startsWith("file://") ||
            content.startsWith("~/")
    }

    private fun startsNewBulletItem(content: String): Boolean {
        if (content.length < 2) return false
        return content[0] in BULLET_MARKER_CHARS && content[1].isWhitespace()
    }

    private fun marginsMatchForWrap(upperMargin: String, lowerMargin: String): Boolean {
        if (upperMargin == lowerMargin) return true
        // Allow slightly different leading space counts inside the same box gutter character
        val upperGutter = upperMargin.firstOrNull { it in GUTTER_CHARS }
        val lowerGutter = lowerMargin.firstOrNull { it in GUTTER_CHARS }
        if (upperGutter != null && upperGutter == lowerGutter) return true
        return false
    }

    private fun trailingToken(content: String): String? {
        val trimmed = trimTrailingHorizontalWhitespace(content)
        if (trimmed.isEmpty()) return null
        val lastSpace = trimmed.indexOfLast { it.isWhitespace() }
        return if (lastSpace < 0) trimmed else trimmed.substring(lastSpace + 1)
    }

    internal fun wrapJoinLowerPrefixCount(
        upper: String,
        lower: String,
        gridColumns: Int,
    ): Int? {
        if (gridColumns <= 0 || upper.isEmpty() || lower.isEmpty()) return null

        // 1. Standard full-width terminal soft wrap with no left margin.
        if (upper.length >= gridColumns &&
            !upper.last().isWhitespace() &&
            !lower.first().isWhitespace()
        ) {
            return 0
        }

        val upperMarginRaw = leadingMarginPrefix(trimTrailingHorizontalWhitespace(upper))
        val upperHasGutter = upperMarginRaw.any { it in GUTTER_CHARS }
        val upperTrimmed = stripOptionalRightBorder(trimTrailingHorizontalWhitespace(upper), upperHasGutter)
        if (upperTrimmed.isEmpty() || upperTrimmed.last().isWhitespace()) return null
        val upperLast = upperTrimmed.last()

        val upperMargin = leadingMarginPrefix(upperTrimmed)
        val lowerMargin = leadingMarginPrefix(lower)
        val lowerContent = lower.substring(lowerMargin.length)
        if (lowerContent.isEmpty() || lowerContent.first().isWhitespace()) return null

        // Never glue two separate URLs stacked on adjacent rows unless upper explicitly ended with delimiter
        if (startsIndependentUrlOrPath(lowerContent) &&
            upperLast != '=' && upperLast != ',' && upperLast != ';'
        ) {
            return null
        }

        // Never glue a new list bullet item (e.g. "• repo #39...") or a parenthetical/bracketed
        // prose clause (e.g. "(feat/branch → main)") onto the end of a URL line (upstream f3e3bf6 + 33eea00).
        val lowerFirst = lowerContent.first()
        if (startsNewBulletItem(lowerContent) || lowerFirst == '(' || lowerFirst == '[' || lowerFirst == '{') {
            return null
        }

        // 2. Padded, indented, quoted, or box-bordered TUI wrap (e.g. OMP, Claude Code).
        if (lowerMargin.isNotEmpty() && marginsMatchForWrap(upperMargin, lowerMargin)) {
            val upperContent = upperTrimmed.substring(minOf(upperTrimmed.length, upperMargin.length))
            if (upperContent.isEmpty()) return null
            val rightAllowance = maxOf(6, lowerMargin.length * 2 + 2)
            val reachesRightEdge = upper.length >= gridColumns ||
                upperTrimmed.length >= maxOf(24, gridColumns - rightAllowance)
            val isLongUnbrokenRow = !upperContent.any { it.isWhitespace() } && upperContent.length >= 60
            val endsWithLongUrlPrefix = trailingToken(upperContent)?.let { token ->
                val lowered = token.lowercase()
                (lowered.startsWith("http://") || lowered.startsWith("https://")) && token.length >= 40
            } ?: false

            if (reachesRightEdge || isLongUnbrokenRow || endsWithLongUrlPrefix) {
                return lowerMargin.length
            }
            return null
        }

        // 3. Zero-indent right-margined pure-token wrap (e.g. a bare URL padded only on the right).
        if (lowerMargin.isEmpty() && upperMargin.isEmpty() && !upperTrimmed.any { it.isWhitespace() }) {
            val reachesRightEdge = upper.length >= gridColumns ||
                upperTrimmed.length >= maxOf(40, gridColumns - 6)
            if (reachesRightEdge || upperTrimmed.length >= 60) {
                return 0
            }
        }

        return null
    }

    private fun buildLogicalGroup(
        plainLines: List<String>,
        startRow: Int,
        gridColumns: Int,
    ): LogicalLineGroup {
        val stripCounts = ArrayList<Int>(4)
        stripCounts.add(0)
        var endRow = startRow
        while (endRow + 1 < plainLines.size) {
            val strip = wrapJoinLowerPrefixCount(plainLines[endRow], plainLines[endRow + 1], gridColumns)
                ?: break
            stripCounts.add(strip)
            endRow++
        }

        val count = endRow - startRow + 1
        val rowStartOffsets = IntArray(count)
        val rowStripCounts = IntArray(count)
        val rowContentCounts = IntArray(count)
        val combined = StringBuilder()

        for (i in 0 until count) {
            val rowIdx = startRow + i
            val strip = stripCounts[i]
            val rawTrimmed = trimTrailingHorizontalWhitespace(plainLines[rowIdx])
            val hasGutter = leadingMarginPrefix(rawTrimmed).any { it in GUTTER_CHARS }
            val trimmed = stripOptionalRightBorder(rawTrimmed, hasGutter)
            val effectiveStrip = minOf(strip, trimmed.length)
            val slice = trimmed.substring(effectiveStrip)
            rowStartOffsets[i] = combined.length
            rowStripCounts[i] = effectiveStrip
            rowContentCounts[i] = slice.length
            combined.append(slice)
        }

        return LogicalLineGroup(
            startRow = startRow,
            endRow = endRow,
            combined = combined.toString(),
            rowStartOffsets = rowStartOffsets,
            rowStripCounts = rowStripCounts,
            rowContentCounts = rowContentCounts,
        )
    }

    private fun trimTrailingUrlPunctuation(raw: String): String {
        var text = raw
        while (text.isNotEmpty()) {
            val last = text.last()
            val shouldDrop = when (last) {
                ')' -> text.count { it == ')' } > text.count { it == '(' }
                ']' -> text.count { it == ']' } > text.count { it == '[' }
                in TRAILING_PUNCTUATION -> true
                else -> false
            }
            if (!shouldDrop) break
            text = text.dropLast(1)
        }
        return text
    }

    /**
     * Finds all HTTP/HTTPS links across [plainLines], joining multi-line wrapped URLs
     * and mapping each match back to exact `(row, startCol, endCol)` spans.
     */
    fun findLinks(plainLines: List<String>, gridColumns: Int): List<ResolvedTerminalLink> {
        if (plainLines.isEmpty()) return emptyList()
        val effectiveCols = if (gridColumns > 0) gridColumns else (plainLines.maxOfOrNull { it.length } ?: 80).coerceAtLeast(1)
        val results = mutableListOf<ResolvedTerminalLink>()
        var row = 0
        while (row < plainLines.size) {
            val group = buildLogicalGroup(plainLines, row, effectiveCols)
            row = group.endRow + 1
            if (!group.combined.contains("://")) continue

            for (match in URL_REGEX.findAll(group.combined)) {
                val cleaned = trimTrailingUrlPunctuation(match.value)
                if (cleaned.length <= "https://".length) continue
                val matchStart = match.range.first
                val matchEnd = matchStart + cleaned.length

                val segments = mutableListOf<RowSpanRange>()
                val rowCount = group.endRow - group.startRow + 1
                for (i in 0 until rowCount) {
                    val rowCombinedStart = group.rowStartOffsets[i]
                    val rowCombinedEnd = rowCombinedStart + group.rowContentCounts[i]
                    val overlapStart = maxOf(matchStart, rowCombinedStart)
                    val overlapEnd = minOf(matchEnd, rowCombinedEnd)
                    if (overlapEnd > overlapStart) {
                        val colStart = group.rowStripCounts[i] + (overlapStart - rowCombinedStart)
                        val colEnd = group.rowStripCounts[i] + (overlapEnd - rowCombinedStart)
                        segments.add(
                            RowSpanRange(
                                row = group.startRow + i,
                                startCol = colStart,
                                endCol = colEnd,
                            ),
                        )
                    }
                }
                if (segments.isNotEmpty()) {
                    results.add(ResolvedTerminalLink(url = cleaned, segments = segments))
                }
            }
        }
        return results
    }

    /** Convenience lookup matching upstream's cell hit-test semantics for unit tests and tap queries. */
    fun urlAt(plainLines: List<String>, row: Int, column: Int, gridColumns: Int): String? {
        if (row !in plainLines.indices || column < 0) return null
        val links = findLinks(plainLines, gridColumns)
        return links.firstOrNull { link ->
            link.segments.any { seg -> seg.row == row && column in seg.startCol until seg.endCol }
        }?.url
    }
}
