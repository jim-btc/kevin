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
    private val NUMBERED_OPTION = Regex("""^\s*[❯>›●•*\-]?\s*(\d)\.\s+(.+)$""")
    private val YES_NO_INLINE = Regex("""\[(Y/n|y/N|yes/no)]""", RegexOption.IGNORE_CASE)
    private val BASH_HEADER = Regex("""(?i)(bash|run command|execute|shell|terminal command)""")
    private val FILE_HEADER = Regex("""(?i)(edit file|write file|create file|patch|update file)""")
    private val IDLE_INPUT_LINE = Regex("""^\s*[❯>›]\s*$""")
    private val HORIZONTAL_RULE = Regex("""^[\s─━═\-_]{8,}$""")
    private val IDLE_STATUS_FOOTER = Regex("""(?i)(shift\+tab to cycle|auto mode|bypass permissions|plan mode|ctx\s+[─━█░▓▒\d]|/restart to apply|\?\s+for shortcuts)""")

    fun parse(grid: CmuxGrid): PromptSnapshot {
        return parseLines(grid.extractScreenLines())
    }

    fun parseLines(rawLines: List<String>): PromptSnapshot {
        val nonEmpty = rawLines.map { it.trimEnd() }.dropLastWhile { it.isBlank() }
        val tail = nonEmpty.takeLast(36)
        val fingerprint = fingerprintOf(tail)

        // Extract numbered choices (e.g. "❯ 1. Yes", "2. Yes, allow all ...", "3. No")
        val choices = mutableListOf<PromptChoice>()
        var firstChoiceIdx = -1

        for ((idx, line) in tail.withIndex()) {
            val match = NUMBERED_OPTION.matchEntire(line) ?: continue
            val digit = match.groupValues[1]
            val label = match.groupValues[2].trim()
            if (label.isEmpty() || digit == "0") continue
            // Avoid matching unrelated numbered prose far above the bottom of the screen
            if (tail.size - idx > 14 && choices.isEmpty()) continue
            // If a new "1." menu starts below an earlier numbered block, keep only the bottom-most menu
            if (digit == "1" && choices.isNotEmpty()) {
                choices.clear()
                firstChoiceIdx = idx
            }
            if (choices.any { it.key == digit }) continue
            if (firstChoiceIdx == -1) firstChoiceIdx = idx

            val lower = label.lowercase()
            val style = when {
                lower.startsWith("no") || lower.contains("deny") || lower.contains("reject") ||
                    lower.contains("cancel") || lower.contains("decline") -> ChoiceStyle.DECLINE

                lower.contains("always") || lower.contains("session") || lower.contains("don't ask again") ||
                    lower.contains("allow all") || lower.contains("trust") -> ChoiceStyle.APPROVE_PERSISTENT

                lower.startsWith("yes") || lower.startsWith("allow") || lower.startsWith("approve") ||
                    lower.startsWith("proceed") || lower.startsWith("continue") -> ChoiceStyle.APPROVE

                else -> ChoiceStyle.OPTION
            }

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
            val contextLines = tail.subList(0, firstChoiceIdx).dropLastWhile { it.isBlank() }
            val detailSlice = contextLines.takeLast(12)
            val title = detectTitle(detailSlice)
            val detailText = detailSlice.joinToString("\n").trim()
            val isMono = detailSlice.any { BASH_HEADER.containsMatchIn(it) || it.trimStart().startsWith("$") || it.trimStart().startsWith("+") || it.trimStart().startsWith("-") }

            // Check if this looks like a multi-select prompt (checkboxes [ ] / [x])
            val isMultiSelect = choices.any { it.label.startsWith("[ ]") || it.label.startsWith("[x]") || it.label.startsWith("☐") }

            return PromptSnapshot(
                title = title,
                detailText = detailText.ifBlank { "Waiting for selection" },
                isMonospacedDetail = isMono,
                choices = choices,
                fingerprint = fingerprint,
                requiresTerminalReason = if (isMultiSelect) "Multi-select prompt — open Terminal to toggle choices." else null,
            )
        }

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

        // Detect idle agent input prompt (e.g. Claude/Agy bare ">" or "❯" between horizontal rules with status bar)
        val recentTail = tail.takeLast(10)
        val hasIdleInputLine = recentTail.any { IDLE_INPUT_LINE.matches(it) }
        val hasStatusOrRule = recentTail.any { IDLE_STATUS_FOOTER.containsMatchIn(it) } ||
            recentTail.count { HORIZONTAL_RULE.matches(it) } >= 2
        val isIdle = hasIdleInputLine && hasStatusOrRule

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

    private fun detectTitle(lines: List<String>): String {
        val joined = lines.joinToString("\n")
        return when {
            BASH_HEADER.containsMatchIn(joined) -> "Command Approval"
            FILE_HEADER.containsMatchIn(joined) -> "File Edit Approval"
            joined.contains("?", ignoreCase = false) -> {
                lines.lastOrNull { it.contains("?") }?.trim()?.take(80) ?: "Agent Question"
            }
            else -> lines.firstOrNull { it.isNotBlank() }?.trim()?.take(72) ?: "Permission Request"
        }
    }

    fun fingerprintOf(lines: List<String>): String {
        val normalized = lines.joinToString("\n") { it.trim() }
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }
}
