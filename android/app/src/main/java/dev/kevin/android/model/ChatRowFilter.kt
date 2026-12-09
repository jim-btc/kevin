package dev.kevin.android.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class ToolActivityEntry(
    val name: String,
    val summary: String,
    val detail: String? = null,
    val isResult: Boolean = false,
)

sealed interface ChatTimelineItem {
    val stableKey: String
    val lastSeq: Int

    data class UserMessage(
        val seq: Int,
        val text: String,
    ) : ChatTimelineItem {
        override val stableKey: String = "user-$seq"
        override val lastSeq: Int = seq
    }

    data class AssistantMessage(
        val seq: Int,
        val text: String,
        val questions: List<String> = emptyList(),
    ) : ChatTimelineItem {
        override val stableKey: String = "assistant-$seq"
        override val lastSeq: Int = seq
    }

    data class ErrorMessage(
        val seq: Int,
        val text: String,
    ) : ChatTimelineItem {
        override val stableKey: String = "error-$seq"
        override val lastSeq: Int = seq
    }

    /**
     * Collapsed cluster of consecutive tool invocations and tool results between
     * conversational turns so the chat reads like clean CLI input/output.
     */
    data class ToolGroup(
        val firstSeq: Int,
        override val lastSeq: Int,
        val entries: List<ToolActivityEntry>,
    ) : ChatTimelineItem {
        override val stableKey: String = "tools-$firstSeq"

        val callEntries: List<ToolActivityEntry> get() = entries.filterNot { it.isResult }
        val resultCount: Int get() = entries.count { it.isResult }

        val collapsedLabel: String
            get() {
                val calls = callEntries
                if (calls.isEmpty()) {
                    return if (resultCount == 1) "1 tool output" else "$resultCount tool outputs"
                }
                val distinctNames = calls.map { it.name }.distinct().take(3)
                val suffix = if (distinctNames.isNotEmpty()) " · ${distinctNames.joinToString(", ")}" else ""
                val countLabel = if (calls.size == 1) "Used 1 tool" else "Used ${calls.size} tools"
                return countLabel + suffix
            }
    }
}

/**
 * Filters internal CLI metadata and XML scaffolding out of projected transcripts,
 * formats structured tool summaries (like AskUserQuestion), and collapses consecutive
 * tool calls + outputs into clean expandable timeline groups.
 */
object ChatRowFilter {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val IGNORED_METADATA_TYPES = setOf(
        "last-prompt",
        "custom-title",
        "ai-title",
        "tag",
        "relocated",
        "agent-name",
        "agent-color",
        "agent-setting",
        "mode",
        "permission-mode",
        "isolation-latch",
        "dev-mods",
        "memory-mode",
        "atis-latch",
        "worktree-state",
        "pr-link",
        "frame-link",
        "file-history-snapshot",
        "file-history-delta",
        "continued-in",
        "content-replacement",
        "api-request-shape",
        "api-request-blob",
        "fork-context-ref",
        "ended-by-model",
        "history-suppression",
        "attribution-snapshot",
        "cost-state",
        "queue-operation",
        "observer-ref",
        "session-owner",
        "tools-used",
        "data-flow-records",
        "progress",
        "summary",
        "session_meta",
        "turn_context",
    )

    private val STRIPPED_XML_BLOCKS = listOf(
        Regex("""<system-reminder>[\s\S]*?</system-reminder>""", RegexOption.IGNORE_CASE),
        Regex("""<command-name>[\s\S]*?</command-name>""", RegexOption.IGNORE_CASE),
        Regex("""<command-message>[\s\S]*?</command-message>""", RegexOption.IGNORE_CASE),
        Regex("""<command-args>[\s\S]*?</command-args>""", RegexOption.IGNORE_CASE),
        Regex("""<local-command-stdout>[\s\S]*?</local-command-stdout>""", RegexOption.IGNORE_CASE),
        Regex("""<local-command-stderr>[\s\S]*?</local-command-stderr>""", RegexOption.IGNORE_CASE),
        Regex("""<local-command-caveat>[\s\S]*?</local-command-caveat>""", RegexOption.IGNORE_CASE),
        Regex("""<task-notification>[\s\S]*?</task-notification>""", RegexOption.IGNORE_CASE),
        Regex("""<available-deferred-tools>[\s\S]*?</available-deferred-tools>""", RegexOption.IGNORE_CASE),
    )

    private val QUESTION_REGEX = Regex(""""question"\s*:\s*"((?:\\.|[^"\\])*)""")

    fun stripInternalScaffolding(text: String): String {
        if (text.isBlank()) return ""
        var cleaned = text
        for (re in STRIPPED_XML_BLOCKS) {
            cleaned = re.replace(cleaned, "")
        }
        return cleaned.trim()
    }

    fun filterDisplayable(rows: List<ProjectedTranscriptRow>): List<ProjectedTranscriptRow> =
        rows.filter { isDisplayable(it) }

    fun isDisplayable(row: ProjectedTranscriptRow): Boolean {
        val typeLower = row.type.trim().lowercase()
        if (typeLower in IGNORED_METADATA_TYPES) return false

        val cleanText = stripInternalScaffolding(row.text)
        val hasText = cleanText.isNotBlank()
        val hasTools = row.tools.isNotEmpty()
        val hasImages = row.images.isNotEmpty()
        if (!hasText && !hasTools && !hasImages) return false

        if (row.role.equals("system", ignoreCase = true) && !isErrorRow(row)) {
            if (typeLower != "system_message" && typeLower != "system") return false
        }

        return true
    }

    fun isErrorRow(row: ProjectedTranscriptRow): Boolean {
        val typeLower = row.type.trim().lowercase()
        return typeLower == "error_message" || typeLower == "error"
    }

    fun isToolResultRow(row: ProjectedTranscriptRow): Boolean {
        if (row.role.equals("tool", ignoreCase = true)) return true
        if (row.type.equals("GENERIC", ignoreCase = true) && row.tools.any { isResultToolName(it.name) }) {
            return true
        }
        if (row.text.isBlank() && row.tools.isNotEmpty() && row.tools.all { isResultToolName(it.name) }) {
            return true
        }
        return false
    }

    private fun isResultToolName(name: String): Boolean {
        val lower = name.trim().lowercase()
        return lower == "tool_result" || lower == "result"
    }

    private fun isQuestionToolName(name: String): Boolean =
        name.equals("AskUserQuestion", ignoreCase = true) ||
            name.equals("ask_question", ignoreCase = true)

    fun buildTimeline(rows: List<ProjectedTranscriptRow>): List<ChatTimelineItem> {
        val timeline = mutableListOf<ChatTimelineItem>()
        val pendingTools = mutableListOf<ToolActivityEntry>()
        var pendingFirstSeq = -1
        var pendingLastSeq = -1

        fun flushTools() {
            if (pendingTools.isNotEmpty()) {
                timeline.add(
                    ChatTimelineItem.ToolGroup(
                        firstSeq = pendingFirstSeq,
                        lastSeq = pendingLastSeq,
                        entries = pendingTools.toList(),
                    ),
                )
                pendingTools.clear()
                pendingFirstSeq = -1
                pendingLastSeq = -1
            }
        }

        fun addToolEntry(seq: Int, entry: ToolActivityEntry) {
            if (pendingFirstSeq < 0) pendingFirstSeq = seq
            pendingLastSeq = seq
            pendingTools.add(entry)
        }

        for (row in rows) {
            if (!isDisplayable(row)) continue
            val cleanText = stripInternalScaffolding(row.text)

            // 1. Error row
            if (isErrorRow(row)) {
                flushTools()
                if (cleanText.isNotBlank()) {
                    timeline.add(ChatTimelineItem.ErrorMessage(row.seq, cleanText))
                }
                continue
            }

            // 2. Tool result row (deduplicated: don't repeat text + tool.summary twice!)
            if (isToolResultRow(row)) {
                val firstToolSummary = row.tools.firstOrNull()?.summary?.trim().orEmpty()
                val detailText = cleanText.ifBlank { firstToolSummary }
                val oneLine = (firstToolSummary.ifBlank { detailText })
                    .replace(Regex("\\s+"), " ")
                    .take(120)
                if (oneLine.isNotBlank() || detailText.isNotBlank()) {
                    addToolEntry(
                        row.seq,
                        ToolActivityEntry(
                            name = "output",
                            summary = oneLine,
                            detail = detailText.takeIf { it.length > oneLine.length || it.contains('\n') },
                            isResult = true,
                        ),
                    )
                }
                continue
            }

            // 3. Human user turn
            val isUser = row.role.equals("user", ignoreCase = true) || row.type.equals("USER_INPUT", ignoreCase = true)
            if (isUser) {
                flushTools()
                if (cleanText.isNotBlank()) {
                    timeline.add(ChatTimelineItem.UserMessage(row.seq, cleanText))
                }
                continue
            }

            // 4. Non-error system message (only if meaningful prose remains after XML stripping)
            if (row.role.equals("system", ignoreCase = true) || row.type.equals("SYSTEM_MESSAGE", ignoreCase = true)) {
                if (cleanText.isNotBlank()) {
                    flushTools()
                    timeline.add(ChatTimelineItem.AssistantMessage(row.seq, cleanText))
                }
                continue
            }

            // 5. Assistant turn: separate AskUserQuestion from regular tools
            val questions = row.tools
                .filter { isQuestionToolName(it.name) }
                .map { formatToolSummary(it) }
                .filter { it.isNotBlank() }

            val regularTools = row.tools.filterNot { isQuestionToolName(it.name) }
            for (tool in regularTools) {
                addToolEntry(
                    row.seq,
                    ToolActivityEntry(
                        name = tool.name.ifBlank { "tool" },
                        summary = formatToolSummary(tool),
                        isResult = false,
                    ),
                )
            }

            if (cleanText.isNotBlank() || questions.isNotEmpty()) {
                flushTools()
                timeline.add(ChatTimelineItem.AssistantMessage(row.seq, cleanText, questions))
            }
        }

        flushTools()
        return timeline
    }

    fun formatToolSummary(tool: ToolSummaryWire): String {
        val raw = tool.summary.trim()
        if (raw.isEmpty()) return ""
        if (isQuestionToolName(tool.name)) {
            extractQuestionText(raw)?.let { return it }
        }
        return raw
    }

    private fun extractQuestionText(raw: String): String? {
        runCatching {
            val obj = json.parseToJsonElement(raw).jsonObject
            val questions = obj["questions"]?.jsonArray
            if (questions != null && questions.isNotEmpty()) {
                val texts = questions.mapNotNull { q ->
                    q.jsonObject["question"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                }
                if (texts.isNotEmpty()) return texts.joinToString("\n")
            }
            obj["question"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        val match = QUESTION_REGEX.find(raw) ?: return null
        val captured = match.groupValues[1]
            .replace("\\\"", "\"")
            .replace("\\n", " ")
            .replace("\\\\", "\\")
            .trim()
        return captured.takeIf { it.isNotEmpty() }
    }
}
