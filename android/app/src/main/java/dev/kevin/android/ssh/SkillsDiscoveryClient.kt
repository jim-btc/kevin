package dev.kevin.android.ssh

data class SlashCommandItem(
    val command: String,
    val description: String,
    val source: String,
)

object SkillsDiscoveryClient {
    private val BASE_BUILT_IN_COMMANDS = listOf(
        SlashCommandItem("/compact", "Compact conversation context", "built-in"),
        SlashCommandItem("/clear", "Clear conversation history", "built-in"),
        SlashCommandItem("/help", "Show available commands and help", "built-in"),
        SlashCommandItem("/model", "Inspect or switch active model", "built-in"),
        SlashCommandItem("/status", "Show session status and details", "built-in"),
        SlashCommandItem("/rename", "Rename current session", "built-in"),
        SlashCommandItem("/review", "Review current code changes", "built-in"),
        SlashCommandItem("/plan", "Enter or outline a step-by-step plan", "built-in"),
        SlashCommandItem("/usage", "Show token and quota usage", "built-in"),
        SlashCommandItem("/exit", "Exit this session", "built-in"),
    )

    private val SWITCH_COMMAND = SlashCommandItem("/switch", "Switch to another session or agent", "built-in")

    private val AGY_EXTRA_COMMANDS = listOf(
        SWITCH_COMMAND,
        SlashCommandItem("/goal", "Run thorough goal-driven workflow", "built-in"),
        SlashCommandItem("/grill-me", "Align on design decisions interactively", "built-in"),
        SlashCommandItem("/learn", "Persist setup or workflow preference", "built-in"),
        SlashCommandItem("/schedule", "Schedule a recurring or timed task", "built-in"),
    )

    fun builtInCommands(agentSource: String?): List<SlashCommandItem> {
        val src = agentSource?.trim()?.lowercase().orEmpty()
        return when {
            src == "agy" || src == "antigravity" || src.startsWith("antigravity") ->
                BASE_BUILT_IN_COMMANDS + AGY_EXTRA_COMMANDS
            src == "omp" || src == "pi" ->
                BASE_BUILT_IN_COMMANDS + SWITCH_COMMAND
            else ->
                BASE_BUILT_IN_COMMANDS
        }
    }

    suspend fun discoverRemoteSkills(
        ssh: SshSessionManager,
        cwd: String? = null,
    ): List<SlashCommandItem> {
        if (!ssh.isConnected) return emptyList()
        val cmd = buildDiscoveryCommand(cwd)
        val res = runCatching { ssh.execOneShot(cmd, timeoutMs = 8_000) }.getOrNull() ?: return emptyList()
        if (res.stdout.isBlank()) return emptyList()
        return parseSkillOutput(res.stdout)
    }

    fun buildDiscoveryCommand(cwd: String?): String {
        val cleanCwd = cwd?.trim()?.takeIf { it.isNotEmpty() }
        val cwdScan = if (cleanCwd != null) {
            val resolvedExpr = if (cleanCwd == "~") {
                "\"${'$'}HOME\""
            } else if (cleanCwd.startsWith("~/")) {
                "\"${'$'}HOME/\"${SshSessionManager.shellQuote(cleanCwd.removePrefix("~/"))}"
            } else {
                SshSessionManager.shellQuote(cleanCwd)
            }
            """
                CWD_DIR=$resolvedExpr
                for f in "${'$'}CWD_DIR/.claude/commands/"*.md; do emit_skill command "${'$'}f"; done
            """.trimIndent()
        } else {
            ""
        }

        return buildString {
            appendLine("emit_skill() {")
            appendLine("  kind=\"${'$'}1\"")
            appendLine("  file=\"${'$'}2\"")
            appendLine("  [ -f \"${'$'}file\" ] || return 0")
            appendLine("  printf '===SKILL===\\nPATH:%s\\nKIND:%s\\n' \"${'$'}file\" \"${'$'}kind\"")
            appendLine("  head -n 40 \"${'$'}file\" 2>/dev/null")
            appendLine("  printf '\\n===END===\\n'")
            appendLine("}")
            appendLine("for f in \"${'$'}HOME/.agents/skills/\"*/SKILL.md; do emit_skill skill \"${'$'}f\"; done")
            appendLine("for f in \"${'$'}HOME/.claude/commands/\"*.md; do emit_skill command \"${'$'}f\"; done")
            if (cwdScan.isNotEmpty()) {
                appendLine(cwdScan)
            }
        }.trimEnd()
    }

    fun parseSkillOutput(stdout: String): List<SlashCommandItem> {
        if (stdout.isBlank()) return emptyList()
        val results = LinkedHashMap<String, SlashCommandItem>()
        val blocks = stdout.split("===SKILL===")
        for (rawBlock in blocks) {
            val endIdx = rawBlock.indexOf("===END===")
            val block = if (endIdx >= 0) rawBlock.substring(0, endIdx) else rawBlock
            val lines = block.lines()
            var path = ""
            var kind = "skill"
            var bodyStart = 0
            for (i in lines.indices) {
                val line = lines[i].trim()
                if (line.isEmpty() && path.isEmpty()) {
                    bodyStart = i + 1
                    continue
                }
                when {
                    line.startsWith("PATH:") -> {
                        path = line.removePrefix("PATH:").trim()
                        bodyStart = i + 1
                    }
                    line.startsWith("KIND:") -> {
                        kind = line.removePrefix("KIND:").trim().lowercase()
                        bodyStart = i + 1
                    }
                    else -> {
                        bodyStart = i
                        break
                    }
                }
            }
            if (path.isBlank()) continue

            val bodyLines = lines.drop(bodyStart)
            val parsed = parseFrontmatterAndBody(bodyLines)

            val rawName = parsed.name?.takeIf { it.isNotBlank() } ?: deriveNameFromPath(path, kind)
            val normalizedCmd = normalizeCommandName(rawName) ?: continue
            val desc = (parsed.description?.takeIf { it.isNotBlank() }
                ?: parsed.firstBodyLine?.takeIf { it.isNotBlank() }
                ?: if (kind == "command") "Custom command" else "Custom skill")
                .let { if (it.length > 140) it.take(137).trimEnd() + "…" else it }

            val key = normalizedCmd.lowercase()
            if (!results.containsKey(key)) {
                results[key] = SlashCommandItem(
                    command = normalizedCmd,
                    description = desc,
                    source = "skill",
                )
            }
        }
        return results.values.sortedBy { it.command.lowercase() }
    }

    private data class ParsedSkillMeta(
        val name: String?,
        val description: String?,
        val firstBodyLine: String?,
    )

    private fun parseFrontmatterAndBody(lines: List<String>): ParsedSkillMeta {
        var idx = 0
        while (idx < lines.size && lines[idx].isBlank()) idx++

        var name: String? = null
        var description: String? = null

        if (idx < lines.size && lines[idx].trim() == "---") {
            idx++
            val fmLines = mutableListOf<String>()
            while (idx < lines.size && lines[idx].trim() != "---") {
                fmLines.add(lines[idx])
                idx++
            }
            if (idx < lines.size && lines[idx].trim() == "---") {
                idx++
            }
            var fmIdx = 0
            while (fmIdx < fmLines.size) {
                val line = fmLines[fmIdx]
                val trimmed = line.trim()
                when {
                    trimmed.startsWith("name:") -> {
                        name = unquoteYaml(trimmed.removePrefix("name:").trim())
                        fmIdx++
                    }
                    trimmed.startsWith("description:") -> {
                        val rest = trimmed.removePrefix("description:").trim()
                        if (rest == ">" || rest == "|" || rest == ">-" || rest == "|-") {
                            val collected = mutableListOf<String>()
                            fmIdx++
                            while (fmIdx < fmLines.size) {
                                val next = fmLines[fmIdx]
                                if (next.isNotBlank() && !next.startsWith(" ") && !next.startsWith("\t")) {
                                    break
                                }
                                val nextTrimmed = next.trim()
                                if (nextTrimmed.isNotEmpty()) collected.add(nextTrimmed)
                                fmIdx++
                            }
                            description = collected.joinToString(" ").trim()
                        } else {
                            description = unquoteYaml(rest)
                            fmIdx++
                        }
                    }
                    else -> fmIdx++
                }
            }
        }

        val firstBodyLine = lines.drop(idx)
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("---") }
            ?.removePrefix("#")?.removePrefix("#")?.removePrefix("#")?.trim()
            ?.takeIf { it.isNotEmpty() }

        return ParsedSkillMeta(
            name = name,
            description = description,
            firstBodyLine = firstBodyLine,
        )
    }

    private fun deriveNameFromPath(path: String, kind: String): String {
        val normalized = path.replace('\\', '/').trimEnd('/')
        return if (kind == "skill" || normalized.endsWith("/SKILL.md", ignoreCase = true)) {
            normalized.substringBeforeLast('/', "").substringAfterLast('/')
        } else {
            normalized.substringAfterLast('/').removeSuffix(".md").removeSuffix(".MD")
        }
    }

    private fun normalizeCommandName(raw: String): String? {
        val cleaned = raw.trim()
            .removePrefix("/")
            .replace(Regex("\\s+"), "-")
            .trim()
        if (cleaned.isEmpty()) return null
        return "/$cleaned"
    }

    private fun unquoteYaml(value: String): String {
        if (value.length >= 2 &&
            ((value.startsWith('"') && value.endsWith('"')) ||
                (value.startsWith('\'') && value.endsWith('\'')))
        ) {
            return value.substring(1, value.length - 1).trim()
        }
        return value
    }
}
