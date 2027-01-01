package dev.kevin.android.ssh

import dev.kevin.android.model.ChoiceStyle
import dev.kevin.android.model.CmuxGrid
import dev.kevin.android.model.PromptChoice
import dev.kevin.android.model.PromptSnapshot
import java.security.MessageDigest

/**
 * Parses live terminal screen lines from Claude Code, Codex, Antigravity (agy), OpenCode,
 * and generic coding-agent confirmation prompts into structured inline triage cards
 * with a deterministic screen fingerprint so keystrokes are never sent blind.
 */
object PromptParser {
    private val NUMBERED_OPTION = Regex("""^\s*[❯>›●•*\-]?\s*(\d{1,2})\.\s+(.+)$""")
    private val POINTER_OPTION = Regex("""^(\s*)[❯›>\uF054]\s+(.+)$""")
    private val SCROLL_MORE_INDICATOR = Regex("""^\s*([↑↓])\s*(\d+)\s+more\b\s*$""")
    private val TRAILING_SCROLL_MORE = Regex("""\s+[↑↓]\s*\d+\s+more\b.*$""")
    private val AGY_ATTACHED_MEDIA = Regex("""^[▸▾]\s*(?:📎\s*)?(\d+)\s+media attached\b""")
    private val AGY_HIDDEN_LINES = Regex("""^⋯\s*\(\d+\s+lines?\s+hidden\)$""")
    private val AGY_OVERLAY_HINT_ITEMS = setOf(
        "↑/↓ navigate",
        "enter select",
        "enter submit",
        "esc close",
        "esc go back",
    )
    private val AGY_WORKING_HINTS = setOf(
        "esc to cancel",
        "Press up to edit queued messages",
        "press ↑ to edit queued messages",
    )
    private val YES_NO_INLINE = Regex("""\[(Y/n|y/N|yes/no)]""", RegexOption.IGNORE_CASE)
    private val BASH_HEADER = Regex("""(?i)(bash|run command|run this command\?|execute|shell|terminal command)""")
    private val FILE_HEADER = Regex("""(?i)(edit file|write file|create file|patch|update file)""")
    private val NETWORK_SANDBOX_HEADER = Regex("""(?i)(^network request outside of sandbox\b|^fetch\b)""")
    private val ASK_HEADER = Regex("""^Ask\s*[·•:\-]\s*(.+)$""")
    private val FILE_ACCESS_HEADER = Regex("""(?i)(^file access\b|allow access to this file\?|^read file\b)""")
    private val FILE_ACCESS_ACTION = Regex(
        """(?i)^(read|view|write|edit|create|delete|remove|list|search|glob|grep|access|file|path)\s*:\s*(.+)$""",
    )
    private val IDLE_INPUT_LINE = Regex("""^\s*(?:[│┃|]\s*)?[❯>›](?:\s*|\s+Try\s+".*")(?:\s*[│┃|])?\s*$""")
    private val HORIZONTAL_RULE = Regex("""^\s*[╭╮╰╯├┤┌┐└┘─━═\-_]{6,}\s*$""")
    private val EMBEDDED_BOTTOM_RULE = Regex("""^\s*[╭╰├┌└]?[─━═]{4,}\s+[^─━═]+\s+[─━═]{1,}[╮╯┤┐┘]?\s*$""")
    private val OMP_PANEL_TITLE = Regex("""^╭─\s+(.+?)(?:\s+─+╮|\s*╮)$""")
    private val OMP_PANEL_COUNTDOWN = Regex("""\s*\(\d+s\)$""")
    private val CHECKBOX_PREFIX = Regex("""^(?:\[\s*[xX ]?\s*\]|[☐☑\uF096\uF14A])(?:\s+|$)""")
    private val IDLE_STATUS_FOOTER = Regex("""(?i)(shift\+tab to cycle|auto mode|bypass permissions|plan mode|ctx\s+[─━█░▓▒\d]|/restart to apply|\?\s+for shortcuts|esc to interrupt)""")

    private fun isRuleLine(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return false
        if (HORIZONTAL_RULE.matches(trimmed)) return true
        if (!EMBEDDED_BOTTOM_RULE.matches(trimmed)) return false
        val stripped = trimmed.trimStart('╭', '╰', '├', '┌', '└').trimEnd('╮', '╯', '┤', '┐', '┘')
        val leading = stripped.takeWhile { it == '─' || it == '━' || it == '═' }.length
        val trailing = stripped.takeLastWhile { it == '─' || it == '━' || it == '═' }.length
        return leading >= 4 && trailing >= 1 && leading > trailing
    }

    private fun stripQuoteAndBoxBars(line: String): String {
        return line.trim()
            .trimStart('│', '┃', '║', '▎', '▏')
            .trimEnd('│', '┃', '║')
            .trim()
    }

    fun parse(grid: CmuxGrid): PromptSnapshot {
        return parseLines(grid.extractScreenLines())
    }

    fun parseLines(rawLines: List<String>): PromptSnapshot {
        val nonEmpty = rawLines.map { it.trimEnd() }.dropLastWhile { it.isBlank() }
        val tail = nonEmpty.takeLast(36)
        val fingerprint = fingerprintOf(tail)

        // Extract numbered choices (e.g. "❯ 1. Yes", "2. Yes, allow all ...", "3. No")
        // Also supports scrolled Antigravity CLI question lists framed by "↑ N more" / "↓ N more"
        // (ported from upstream `STRML/kevin` commit `2f0bdea`).
        val choices = mutableListOf<PromptChoice>()
        var firstChoiceIdx = -1
        var hiddenAboveCount = 0
        var hiddenBelowCount = 0

        for ((idx, line) in tail.withIndex()) {
            val scrollMatch = SCROLL_MORE_INDICATOR.matchEntire(stripQuoteAndBoxBars(line))
            if (scrollMatch != null) {
                val arrow = scrollMatch.groupValues[1]
                val count = scrollMatch.groupValues[2].toIntOrNull() ?: 0
                if (count > 0) {
                    if (arrow == "↑" && choices.isEmpty()) {
                        hiddenAboveCount = count
                    } else if (arrow == "↓" && choices.isNotEmpty() && hiddenBelowCount == 0) {
                        hiddenBelowCount = count
                    }
                }
                continue
            }
            val match = NUMBERED_OPTION.matchEntire(line) ?: continue
            val digit = match.groupValues[1]
            val num = digit.toIntOrNull() ?: continue
            val label = match.groupValues[2].replace(TRAILING_SCROLL_MORE, "").trim()
            if (label.isEmpty() || num !in 1..25) continue
            // Avoid matching unrelated numbered prose far above the bottom of the screen
            if (tail.size - idx > 14 && choices.isEmpty()) continue
            // If a new "1." menu starts below an earlier numbered block, keep only the bottom-most menu
            if (digit == "1" && choices.isNotEmpty()) {
                choices.clear()
                firstChoiceIdx = idx
                hiddenAboveCount = 0
                hiddenBelowCount = 0
            }
            if (hiddenBelowCount > 0) continue
            if (choices.any { it.key == digit }) continue
            if (firstChoiceIdx == -1) firstChoiceIdx = idx

            val style = classifyChoiceStyle(label)
            val badge = if (style == ChoiceStyle.APPROVE_PERSISTENT) "Persists" else null
            choices.add(
                PromptChoice(
                    id = "opt-$digit",
                    label = label,
                    key = digit,
                    style = style,
                    badge = badge,
                )
            )
        }

        if (choices.isNotEmpty()) {
            val contextLines = tail.subList(0, firstChoiceIdx)
                .dropLastWhile { it.isBlank() || SCROLL_MORE_INDICATOR.matches(stripQuoteAndBoxBars(it)) }
            val hasCommandApprovalContext = contextLines.takeLast(18).any {
                val cleaned = stripQuoteAndBoxBars(it)
                cleaned.equals("Run this command?", ignoreCase = true) ||
                    isAgyHiddenLinesNotice(cleaned)
            }
            val contextLimit = if (hasCommandApprovalContext) 18 else 12
            val detailSlice = contextLines.takeLast(contextLimit)
                .filterNot {
                    val cleaned = stripQuoteAndBoxBars(it)
                    SCROLL_MORE_INDICATOR.matches(cleaned) || isAgyOverlayHint(cleaned)
                }
            val isFileAccess = detailSlice.any { FILE_ACCESS_HEADER.containsMatchIn(stripQuoteAndBoxBars(it)) }
            val isAskDialog = detailSlice.any { ASK_HEADER.matches(stripQuoteAndBoxBars(it)) }
            val title = detectTitle(detailSlice)
            val detailText = when {
                isFileAccess -> formatFileAccessDetail(detailSlice)
                isAskDialog -> detailSlice
                    .map(::stripQuoteAndBoxBars)
                    .filter { it.isNotEmpty() && !isRuleLine(it) && !ASK_HEADER.matches(it) }
                    .joinToString("\n")
                    .trim()
                else -> detailSlice
                    .map { line -> if (isRuleLine(line)) "" else stripQuoteAndBoxBars(line) }
                    .filter { it.isNotEmpty() }
                    .joinToString("\n")
                    .trim()
            }
            val isMono = isFileAccess || detailSlice.any {
                val cleaned = stripQuoteAndBoxBars(it)
                BASH_HEADER.containsMatchIn(cleaned) ||
                    NETWORK_SANDBOX_HEADER.containsMatchIn(cleaned) ||
                    isAgyHiddenLinesNotice(cleaned) ||
                    cleaned.equals("This command will run outside the sandbox.", ignoreCase = true) ||
                    cleaned.startsWith("Host:", ignoreCase = true) ||
                    cleaned.startsWith("URL:", ignoreCase = true) ||
                    cleaned.startsWith("$") ||
                    cleaned.startsWith("+") ||
                    cleaned.startsWith("-")
            }

            // Check if this looks like a multi-select prompt (checkboxes [ ] / [x])
            val isMultiSelect = choices.any { it.label.startsWith("[ ]") || it.label.startsWith("[x]") || it.label.startsWith("☐") }
            val scrolledTotal = if (hiddenAboveCount > 0 || hiddenBelowCount > 0) {
                hiddenAboveCount + choices.size + hiddenBelowCount
            } else {
                0
            }
            val effectiveFingerprint = if (scrolledTotal > 0) {
                fingerprintOf(
                    detailSlice + listOf("scrolled-options:$scrolledTotal") + choices.map { "${it.key}:${it.label}" },
                )
            } else {
                fingerprint
            }

            return PromptSnapshot(
                title = title,
                detailText = detailText.ifBlank { "Waiting for selection" },
                isMonospacedDetail = isMono,
                choices = choices,
                fingerprint = effectiveFingerprint,
                requiresTerminalReason = if (isMultiSelect) "Multi-select prompt — open Terminal to toggle choices." else null,
            )
        }

        // Check for OMP pointer-selected confirm/select/approval menus (e.g. "› Yes" / "  No")
        parseOmpPointerMenu(tail, fingerprint)?.let { return it }

        // Check for [Y/n] or [y/N] confirmation prompt
        val lastNonBlank = tail.lastOrNull { it.isNotBlank() }.orEmpty()
        if (YES_NO_INLINE.containsMatchIn(lastNonBlank)) {
            val contextText = tail.takeLast(8).joinToString("\n").trim()
            return PromptSnapshot(
                title = "Confirm Action",
                detailText = contextText,
                isMonospacedDetail = true,
                choices = listOf(
                    PromptChoice("yes", "Yes", "y", ChoiceStyle.APPROVE),
                    PromptChoice("no", "No", "n", ChoiceStyle.DECLINE),
                ),
                fingerprint = fingerprint,
            )
        }

        // Detect live idle agent composer (e.g. Claude/Agy bare ">" or "❯" or placeholder hint
        // between horizontal rules / embedded ctx rule / status bar) to suppress bogus blocked alerts
        // (ported from upstream `STRML/kevin` commit `3c6df03`).
        val recentTail = tail.takeLast(10)
        val hasIdleInputLine = recentTail.any { IDLE_INPUT_LINE.matches(it) }
        val hasStatusOrRule = recentTail.any { IDLE_STATUS_FOOTER.containsMatchIn(it) } ||
            recentTail.count { isRuleLine(it) } >= 2
        val hasOverlayOrWorkingHint = recentTail.any {
            val cleaned = stripQuoteAndBoxBars(it)
            isAgyOverlayHint(cleaned) || isAgyWorkingHint(cleaned)
        }
        val isIdle = hasIdleInputLine && hasStatusOrRule && !hasOverlayOrWorkingHint

        // Fallback excerpt
        val excerpt = tail.takeLast(10).joinToString("\n").trim()
        return PromptSnapshot(
            title = if (isIdle) "Idle" else "Waiting for Input",
            detailText = excerpt.ifBlank { "Agent is waiting for input." },
            isMonospacedDetail = true,
            choices = emptyList(),
            fingerprint = fingerprint,
            requiresTerminalReason = if (isIdle) null else "Open Chat or Terminal to respond.",
            isIdleTerminal = isIdle,
        )
    }

    private fun classifyChoiceStyle(label: String): ChoiceStyle {
        val lower = label.lowercase()
        return when {
            lower.startsWith("no") || lower.contains("deny") || lower.contains("reject") ||
                lower.contains("cancel") || lower.contains("decline") -> ChoiceStyle.DECLINE

            lower.contains("always") || lower.contains("session") || lower.contains("don't ask again") ||
                lower.contains("allow all") || lower.contains("trust") ||
                lower.contains("persist to ") -> ChoiceStyle.APPROVE_PERSISTENT

            lower.startsWith("yes") || lower.startsWith("allow") || lower.startsWith("approve") ||
                lower.startsWith("proceed") || lower.startsWith("continue") -> ChoiceStyle.APPROVE

            else -> ChoiceStyle.OPTION
        }
    }

    private data class OmpContentLine(
        val indent: Int,
        val trimmed: String,
    )

    private fun parseOmpPointerMenu(tail: List<String>, fingerprint: String): PromptSnapshot? {
        // Trim below an OMP panel bottom border (`╰───╯`), ignoring the composer/status band below it.
        val bottomBorderIdx = tail.indexOfLast {
            val t = it.trim()
            t.startsWith("╰") && t.endsWith("╯") && t.length >= 4
        }
        val panelSlice = if (bottomBorderIdx > 0) tail.subList(0, bottomBorderIdx) else tail

        // Extract optional `╭─ Title ─╮` top border if visible on screen.
        var panelTitle: String? = null
        val topBorderIdx = panelSlice.indexOfLast {
            val t = it.trim()
            t.startsWith("╭") && t.endsWith("╮") && t.length >= 4
        }
        val bodySlice = if (topBorderIdx >= 0) {
            val topText = panelSlice[topBorderIdx].trim()
            OMP_PANEL_TITLE.matchEntire(topText)?.let { m ->
                val rawTitle = m.groupValues[1].trim().replace(OMP_PANEL_COUNTDOWN, "").trim()
                if (rawTitle.isNotEmpty() && !rawTitle.startsWith("─")) {
                    panelTitle = rawTitle
                }
            }
            panelSlice.subList(topBorderIdx + 1, panelSlice.size)
        } else {
            panelSlice
        }

        val contentLines = mutableListOf<OmpContentLine>()
        for (raw in bodySlice) {
            val t = raw.trim()
            if (t.isEmpty()) continue
            if ((t.startsWith("├") && t.endsWith("┤")) || HORIZONTAL_RULE.matches(t)) continue
            val inner = if (t.startsWith("│") && t.endsWith("│") && t.length >= 2) {
                t.substring(1, t.length - 1).trimEnd()
            } else {
                raw.trimEnd()
            }
            val trimmed = inner.trim()
            if (trimmed.isEmpty()) continue
            val indent = inner.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
            contentLines.add(OmpContentLine(indent = indent, trimmed = trimmed))
        }
        if (contentLines.size < 2) return null

        // Look for an OMP navigation or approval footer near the bottom of the panel.
        val footerSearchStart = (contentLines.size - 4).coerceAtLeast(1)
        var footerIndex = -1
        var footerLower = ""
        for (i in contentLines.lastIndex downTo footerSearchStart) {
            val lower = contentLines[i].trimmed.lowercase()
            val isNavSelectFooter = lower.contains("navigate") &&
                lower.contains("select") &&
                !lower.contains("toggle") &&
                !lower.contains("←/→")
            val isSelectCancelFooter = lower.contains("select") &&
                lower.contains("cancel") &&
                !lower.contains("toggle")
            val isApprovalFooter = lower.contains("approve") && lower.contains("deny")
            if (isNavSelectFooter || isSelectCancelFooter || isApprovalFooter) {
                footerIndex = i
                footerLower = lower
                break
            }
        }

        val hasAllowToolTitle = panelTitle?.startsWith("Allow tool:", ignoreCase = true) == true ||
            contentLines.any { it.trimmed.startsWith("Allow tool:", ignoreCase = true) }
        if (footerIndex == -1 && !hasAllowToolTitle) return null

        val candidates = if (footerIndex >= 0) contentLines.subList(0, footerIndex) else contentLines
        if (candidates.size < 2) return null

        // Locate the focused pointer line (`› Yes`, `❯ Approve`, etc.) near the end of candidates.
        val focusedIndex = candidates.indexOfLast { line ->
            val m = POINTER_OPTION.matchEntire(line.trimmed) ?: return@indexOfLast false
            val rest = m.groupValues[2].trim()
            rest.isNotEmpty() && !CHECKBOX_PREFIX.containsMatchIn(rest) && !NUMBERED_OPTION.matches(line.trimmed)
        }
        if (focusedIndex < 0) return null

        val focusedLine = candidates[focusedIndex]
        val focusedMatch = POINTER_OPTION.matchEntire(focusedLine.trimmed) ?: return null
        val focusedLabel = focusedMatch.groupValues[2].trim()

        // Every row below `focusedIndex` must be an unfocused option aligned to `focused.indent + 1..3`.
        var expectedUnfocusedIndent: Int? = null
        for (idx in (focusedIndex + 1) until candidates.size) {
            val line = candidates[idx]
            if (POINTER_OPTION.matches(line.trimmed)) return null
            if (CHECKBOX_PREFIX.containsMatchIn(line.trimmed)) return null
            val delta = line.indent - focusedLine.indent
            if (delta !in 1..3) return null
            if (expectedUnfocusedIndent != null && expectedUnfocusedIndent != line.indent) return null
            expectedUnfocusedIndent = line.indent
        }

        // Scan upward from `focusedIndex - 1` collecting sibling unfocused options at `targetIndent`.
        val targetIndent = expectedUnfocusedIndent ?: (focusedLine.indent + 2)
        var optionStart = focusedIndex
        var scan = focusedIndex - 1
        while (scan >= 0) {
            val line = candidates[scan]
            if (line.indent != targetIndent ||
                POINTER_OPTION.matches(line.trimmed) ||
                CHECKBOX_PREFIX.containsMatchIn(line.trimmed) ||
                line.trimmed.endsWith("?") ||
                line.trimmed.startsWith("Command:", ignoreCase = true) ||
                line.trimmed.startsWith("Reason:", ignoreCase = true) ||
                line.trimmed.startsWith("File:", ignoreCase = true) ||
                line.trimmed.startsWith("Allow tool:", ignoreCase = true)
            ) {
                break
            }
            optionStart = scan
            scan--
        }

        val optionCount = candidates.size - optionStart
        if (optionCount < 2) return null

        val focusedOffset = focusedIndex - optionStart
        val optionLabels = (optionStart until candidates.size).map { idx ->
            if (idx == focusedIndex) focusedLabel else candidates[idx].trimmed
        }

        val choices = optionLabels.mapIndexed { idx, label ->
            val style = classifyChoiceStyle(label)
            val key = when {
                idx == focusedOffset -> "enter"
                idx > focusedOffset -> (List(idx - focusedOffset) { "down" } + "enter").joinToString("+")
                else -> (List(focusedOffset - idx) { "up" } + "enter").joinToString("+")
            }
            val badge = when {
                style == ChoiceStyle.APPROVE_PERSISTENT -> "Persists"
                idx == focusedOffset -> "Enter"
                style == ChoiceStyle.DECLINE && (footerLower.contains("esc") || footerLower.contains("⎋")) -> "Esc"
                else -> null
            }
            PromptChoice(
                id = "omp-opt-${idx + 1}",
                label = label,
                key = key,
                style = style,
                badge = badge,
            )
        }

        val bodyLines = candidates.subList(0, optionStart).map { it.trimmed }
        val questionLine = bodyLines.lastOrNull { it.endsWith("?") }
        val title = panelTitle?.take(80)
            ?: questionLine?.take(80)
            ?: detectTitle(bodyLines.takeLast(12))
        val detailSlice = bodyLines.takeLast(12)
        val detailText = detailSlice.joinToString("\n").trim()
        val isMono = detailSlice.any {
            BASH_HEADER.containsMatchIn(it) ||
                it.startsWith("Command:", ignoreCase = true) ||
                it.startsWith("$") ||
                it.startsWith("+") ||
                it.startsWith("-")
        }

        return PromptSnapshot(
            title = title,
            detailText = detailText.ifBlank { "Waiting for selection" },
            isMonospacedDetail = isMono,
            choices = choices,
            fingerprint = fingerprint,
        )
    }

    private fun formatFileAccessDetail(lines: List<String>): String {
        val cleaned = lines.map { it.trim().trim('│', '┃', '║').trim() }
            .filter { it.isNotEmpty() && !HORIZONTAL_RULE.matches(it) }
        val questionIdx = cleaned.indexOfLast { it.equals("Allow access to this file?", ignoreCase = true) }
        val headerIdx = cleaned.indexOfLast {
            val idx = cleaned.indexOf(it)
            (questionIdx < 0 || idx < questionIdx) &&
                (it.startsWith("File access", ignoreCase = true) || it.equals("Read file", ignoreCase = true))
        }
        val bodySlice = when {
            headerIdx >= 0 && questionIdx > headerIdx -> cleaned.subList(headerIdx + 1, questionIdx)
            questionIdx > 0 -> cleaned.subList(0, questionIdx)
            headerIdx >= 0 && headerIdx + 1 < cleaned.size -> cleaned.subList(headerIdx + 1, cleaned.size)
            else -> cleaned
        }
        if (bodySlice.isEmpty()) return cleaned.joinToString("\n")
        val sb = StringBuilder()
        var inWrappedPath = false
        for (line in bodySlice) {
            val startsAction = FILE_ACCESS_ACTION.matches(line)
            if (sb.isEmpty()) {
                sb.append(line)
                inWrappedPath = startsAction || line.startsWith("/") || line.startsWith("~/")
            } else if (inWrappedPath && !startsAction) {
                val cur = sb.toString()
                val direct = cur.endsWith("/") || cur.endsWith("\\") || cur.endsWith("-") ||
                    line.startsWith("/") || line.startsWith("\\") ||
                    (!line.contains(' ') && (cur.contains('/') || cur.contains('\\')))
                if (direct) sb.append(line) else sb.append('\n').append(line)
                if (line.contains(' ')) inWrappedPath = false
            } else {
                sb.append('\n').append(line)
                inWrappedPath = startsAction
            }
        }
        return sb.toString().trim()
    }

    private fun detectTitle(lines: List<String>): String {
        val cleanedLines = lines.map(::stripQuoteAndBoxBars).filter { it.isNotEmpty() && !isRuleLine(it) }
        val joined = cleanedLines.joinToString("\n")
        val askMatch = cleanedLines.firstNotNullOfOrNull { ASK_HEADER.matchEntire(it) }
        return when {
            askMatch != null -> "Ask · ${askMatch.groupValues[1].trim().take(60)}"
            cleanedLines.any { NETWORK_SANDBOX_HEADER.containsMatchIn(it) } -> "Network Approval"
            cleanedLines.any { FILE_ACCESS_HEADER.containsMatchIn(it) } -> "File Access Approval"
            BASH_HEADER.containsMatchIn(joined) -> "Command Approval"
            FILE_HEADER.containsMatchIn(joined) -> "File Edit Approval"
            joined.contains("?", ignoreCase = false) -> {
                cleanedLines.lastOrNull { it.contains("?") }?.trim()?.take(80) ?: "Agent Question"
            }
            else -> cleanedLines.firstOrNull { it.isNotBlank() }?.trim()?.take(72) ?: "Permission Request"
        }
    }

    /**
     * Rejects horizontal (`…`) and midline (`⋯`, used by agy 1.6.7's `⋯ (N lines hidden)`)
     * truncation marks (ported from upstream `STRML/kevin` commit `25c2674`).
     */
    fun containsTruncationMark(text: String): Boolean =
        text.contains('…') || text.contains('⋯')

    /**
     * Returns true for agy 1.6.7's truncated command notice `⋯ (N lines hidden)`
     * (ported from upstream `STRML/kevin` commit `f65f9b0`).
     */
    fun isAgyHiddenLinesNotice(line: String): Boolean =
        AGY_HIDDEN_LINES.matches(line.trim())

    private fun hintItems(line: String): List<String> =
        line.trim().split(" · ").map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * Matches Antigravity CLI dialog hint rows across both pre-1.6.7 Title Case (`↑/↓ Navigate`)
     * and agy 1.6.7 lowercase (`↑/↓ navigate · enter select`, `enter submit`) as whole ` · `-separated
     * items so lowercase prose is never matched falsely (ported from upstream `c5564a9` / `3e144c3`).
     */
    fun isAgyDialogHint(line: String): Boolean {
        val text = line.trim()
        if (text.isEmpty()) return false
        if (text.contains("↑/↓ Navigate") || text.startsWith("enter Submit") || text.startsWith("f full diff")) {
            return true
        }
        val items = hintItems(text)
        return "↑/↓ navigate" in items || items.firstOrNull() == "enter submit"
    }

    /**
     * Matches agy 1.6.7 overlay/dialog footer hints (`↑/↓ navigate`, `enter select`, `enter submit`,
     * `esc close`, `esc go back`) as whole ` · `-separated items (ported from upstream `25c2674`).
     */
    fun isAgyOverlayHint(line: String): Boolean {
        val text = line.trim()
        if (text.isEmpty()) return false
        if (isAgyDialogHint(text)) return true
        if (text.contains("enter Submit") || text.contains("esc Close") || text.contains("esc Go Back")) {
            return true
        }
        val firstItem = hintItems(text).firstOrNull() ?: return false
        return firstItem in AGY_OVERLAY_HINT_ITEMS
    }

    /**
     * Matches Antigravity CLI working/queued footer hints (`esc to cancel`, `Press up to edit queued messages`,
     * and agy 1.6.7's lowercase `press ↑ to edit queued messages`) as whole ` · `-separated items
     * (ported from upstream `3e144c3`).
     */
    fun isAgyWorkingHint(line: String): Boolean {
        val text = line.trim()
        if (text.isEmpty()) return false
        val items = hintItems(text)
        return items.any { it in AGY_WORKING_HINTS }
    }

    /**
     * Parses Antigravity CLI's attached-media chip (`▸ 📎 N media attached` / `▾ N media attached`)
     * rendered directly above the composer's top rule while the input box `>` stays empty
     * (ported from upstream `STRML/kevin` commit `a838cbb`).
     */
    fun parseAgyAttachedMediaCount(rawLines: List<String>): Int {
        val nonEmpty = rawLines.map { it.trimEnd() }.dropLastWhile { it.isBlank() }
        if (nonEmpty.isEmpty()) return 0
        val tail = nonEmpty.takeLast(24)

        // Locate the composer top rule near the bottom (the rule immediately preceding the composer
        // input line, or the second-to-last rule when a bottom rule is present).
        val ruleIndices = tail.indices.filter { isRuleLine(tail[it]) }
        val topRuleIdx = when {
            ruleIndices.size >= 2 -> ruleIndices[ruleIndices.size - 2]
            ruleIndices.size == 1 -> ruleIndices.last()
            else -> -1
        }
        if (topRuleIdx <= 0) return 0

        val lowerBound = (topRuleIdx - 8).coerceAtLeast(0)
        var idx = topRuleIdx - 1
        while (idx >= lowerBound) {
            val trimmed = tail[idx].trim()
            if (trimmed.isEmpty()) break
            if (isRuleLine(trimmed)) break
            val match = AGY_ATTACHED_MEDIA.find(trimmed)
            if (match != null) {
                return match.groupValues[1].toIntOrNull() ?: 0
            }
            idx--
        }
        return 0
    }

    fun fingerprintOf(lines: List<String>): String {
        val normalized = lines.joinToString("\n") { it.trim() }
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }
}
