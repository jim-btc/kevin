package dev.kevin.android.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class InteractiveQuestionOption(
    val index: Int, // 1-based
    val label: String,
    val description: String? = null,
)

data class InteractiveQuestion(
    val prompt: String,
    val header: String? = null,
    val multiSelect: Boolean = false,
    val options: List<InteractiveQuestionOption> = emptyList(),
)

data class InlineEditDiff(
    val filePath: String?,
    val oldText: String,
    val newText: String,
)

data class ChatImageRef(
    val blobId: String? = null,
    val localPath: String? = null,
    val alt: String? = null,
    val blobOffset: Long? = null,
    val blobLength: Int? = null,
) {
    fun cacheKey(): String =
        blobId?.takeIf { it.isNotBlank() }?.let { "blob:$it" }
            ?: localPath?.takeIf { it.isNotBlank() }?.let { "path:$it" }
            ?: ""
}

data class ToolActivityEntry(
    val name: String,
    val summary: String,
    val detail: String? = null,
    val isResult: Boolean = false,
    val editDiff: InlineEditDiff? = null,
    val images: List<ChatImageRef> = emptyList(),
)

sealed interface ChatTimelineItem {
    val stableKey: String
    val lastSeq: Int

    data class UserMessage(
        val seq: Int,
        val text: String,
        val images: List<ChatImageRef> = emptyList(),
        override val stableKey: String = "user-$seq",
    ) : ChatTimelineItem {
        override val lastSeq: Int = seq
    }

    data class AssistantMessage(
        val seq: Int,
        val text: String,
        val questions: List<String> = emptyList(),
        val interactiveQuestions: List<InteractiveQuestion> = emptyList(),
        val images: List<ChatImageRef> = emptyList(),
        override val stableKey: String = "assistant-$seq",
    ) : ChatTimelineItem {
        override val lastSeq: Int = seq
    }

    data class ErrorMessage(
        val seq: Int,
        val text: String,
        override val stableKey: String = "error-$seq",
    ) : ChatTimelineItem {
        override val lastSeq: Int = seq
    }

    data class ContextCompacted(
        val seq: Int,
        val detail: String? = null,
        override val stableKey: String = "compact-$seq",
    ) : ChatTimelineItem {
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
        override val stableKey: String = "tools-$firstSeq",
    ) : ChatTimelineItem {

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
    private val MARKDOWN_IMAGE_REGEX = Regex("""!\[([^\]]*)\]\(([^)\s]+)\)""")
    private val PLAIN_IMAGE_PATH_REGEX = Regex(
        """(?:^|[\s"'`(=:])(/(?!/)[^\s"'`<>()\[\]{}]+\.(?:png|jpe?g|webp|gif))(?=$|[\s"'`),;:\]])""",
        RegexOption.IGNORE_CASE,
    )
    private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif")
    private val EDIT_TOOL_NAMES = setOf(
        "edit",
        "edit_file",
        "replace_file_content",
        "multi_replace_file_content",
        "multiedit",
    )
    private val WRITE_TOOL_NAMES = setOf("write", "write_file", "write_to_file")
    private const val WRITE_PREVIEW_MAX_LINES = 40

    private val SYSTEM_MESSAGE_TAG_REGEX = Regex("""</?SYSTEM_MESSAGE>""", RegexOption.IGNORE_CASE)
    private val MESSAGE_ENVELOPE_REGEX = Regex(
        """^\s*\[Message]\s+timestamp=\S+\s+sender=\S+\s+priority=\S+\s+content=([\s\S]*)$""",
        RegexOption.IGNORE_CASE,
    )
    private val TASK_FINISHED_REGEX = Regex(
        """^Task id "[^"]+" (finished|was canceled) with result:""",
        RegexOption.IGNORE_CASE,
    )
    private val TASK_RUNNING_REGEX = Regex(
        """^Background command is still running after ([^:\n]+):""",
        RegexOption.IGNORE_CASE,
    )
    private val TASK_DURATION_REGEX = Regex("""^Duration:\s*([^\n]+)""", RegexOption.MULTILINE)
    private val TASK_EXIT_REGEX = Regex("""^Command exited with code\s+(-?\d+)\.?""", RegexOption.MULTILINE)

    private fun unwrapSystemEnvelope(text: String): String {
        val noTags = SYSTEM_MESSAGE_TAG_REGEX.replace(text, "").trim()
        val m = MESSAGE_ENVELOPE_REGEX.matchEntire(noTags) ?: return noTags
        return m.groupValues[1].trim()
    }

    internal fun isInternalSystemNoise(text: String): Boolean {
        val unwrapped = unwrapSystemEnvelope(text)
        if (unwrapped.isBlank()) return false
        return unwrapped.startsWith("[quota] model ", ignoreCase = true) ||
            unwrapped.startsWith("[board] the latest message is #", ignoreCase = true) ||
            unwrapped.startsWith("[swarm] new board message #", ignoreCase = true) ||
            unwrapped.startsWith("The following is a <SYSTEM_MESSAGE> not actually sent by the user", ignoreCase = true)
    }

    /**
     * Recognizes Antigravity / agent CLI background-task completion & heartbeat notifications
     * (e.g. `Task id "..." finished with result: ...`) so they fold cleanly into collapsed
     * tool groups instead of flooding the main chat conversation with raw stdout/log paths.
     */
    internal fun parseBackgroundTaskNotification(text: String): ToolActivityEntry? {
        val unwrapped = unwrapSystemEnvelope(text)
        if (unwrapped.isBlank()) return null

        val finishMatch = TASK_FINISHED_REGEX.find(unwrapped)
        if (finishMatch != null) {
            val action = finishMatch.groupValues[1].lowercase()
            val exitCode = TASK_EXIT_REGEX.find(unwrapped)?.groupValues?.get(1)
            val duration = TASK_DURATION_REGEX.find(unwrapped)?.groupValues?.get(1)?.trim()
            val parts = buildList {
                if (action.contains("cancel")) {
                    add("canceled")
                } else if (exitCode != null) {
                    add("exit $exitCode")
                } else {
                    add("finished")
                }
                if (!duration.isNullOrBlank()) add(duration)
            }
            return ToolActivityEntry(
                name = "Background task",
                summary = parts.joinToString(" · "),
                detail = unwrapped,
                isResult = true,
            )
        }

        val runningMatch = TASK_RUNNING_REGEX.find(unwrapped)
        if (runningMatch != null) {
            val elapsed = runningMatch.groupValues[1].trim()
            return ToolActivityEntry(
                name = "Background task",
                summary = "Still running ($elapsed)",
                detail = unwrapped,
                isResult = true,
            )
        }

        return null
    }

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
        if (isCompactionRow(row)) return true

        val cleanText = stripInternalScaffolding(row.text)
        val hasTools = row.tools.isNotEmpty()
        val hasImages = row.images.isNotEmpty()
        if (!hasTools && !hasImages && isInternalSystemNoise(cleanText)) return false
        val hasText = cleanText.isNotBlank()
        if (!hasText && !hasTools && !hasImages) return false

        if (row.role.equals("system", ignoreCase = true) && !isErrorRow(row)) {
            if (typeLower != "system_message" && typeLower != "system") return false
        }

        return true
    }

    private const val CLAUDE_COMPACTION_PREAMBLE =
        "This session is being continued from a previous conversation that ran out of context. The summary below covers the earlier portion of the conversation."

    /**
     * Strips Claude Code's fixed compaction preamble, any leading `<system-reminder>...</system-reminder>`
     * blocks (handling CRLF and inline trailing text), the `Summary:` label, and the first section
     * heading so the preview opens directly on what the conversation was about
     * (ported from upstream `STRML/kevin` commits `7f091e3` & `03142ab`).
     */
    internal fun extractClaudeCompactionPreview(summary: String): String {
        val raw = summary.trimStart()
        if (!raw.startsWith(CLAUDE_COMPACTION_PREAMBLE)) return raw
        var body = raw.removePrefix(CLAUDE_COMPACTION_PREAMBLE)
        while (true) {
            val trimmed = body.trimStart()
            if (!trimmed.startsWith("<system-reminder>", ignoreCase = true)) break
            val closeIdx = trimmed.indexOf("</system-reminder>", startIndex = "<system-reminder>".length, ignoreCase = true)
            if (closeIdx < 0) break
            body = trimmed.substring(closeIdx + "</system-reminder>".length)
        }
        val lines = body.replace("\r\n", "\n").split("\n").toMutableList()
        fun dropLeading(predicate: (String) -> Boolean) {
            while (lines.isNotEmpty() && predicate(lines.first().trim())) {
                lines.removeAt(0)
            }
        }
        dropLeading { it.isEmpty() }
        dropLeading { it.equals("Summary:", ignoreCase = true) }
        dropLeading { it.isEmpty() }
        // Drop optional first numbered/markdown heading (e.g. "1. Primary Request and Intent:")
        if (lines.isNotEmpty()) {
            val first = lines.first().trim()
            val isHeading = first.startsWith("#") ||
                Regex("""^\d+\.\s+[A-Z][^:]{2,60}:?$""").matches(first)
            if (isHeading && lines.size > 1) {
                lines.removeAt(0)
                dropLeading { it.isEmpty() }
            }
        }
        return lines.joinToString("\n").trim().ifBlank { raw }
    }

    fun isCompactionRow(row: ProjectedTranscriptRow): Boolean {
        val typeLower = row.type.trim().lowercase()
        if (typeLower == "compacted" || typeLower == "context_compacted" || typeLower == "compact_boundary") {
            return true
        }
        if (typeLower == "system" || typeLower == "system_message") {
            val clean = stripInternalScaffolding(row.text).trim()
            if (clean.equals("Conversation compacted", ignoreCase = true) ||
                clean.equals("Context compacted", ignoreCase = true)
            ) {
                return true
            }
        }
        return false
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

            // 1b. Context compaction marker
            if (isCompactionRow(row)) {
                flushTools()
                val detail = cleanText.takeIf {
                    it.isNotBlank() &&
                        !it.equals("Conversation compacted", ignoreCase = true) &&
                        !it.equals("Context compacted", ignoreCase = true)
                }
                timeline.add(ChatTimelineItem.ContextCompacted(row.seq, detail))
                continue
            }

            // 2. Tool result row (deduplicated: don't repeat text + tool.summary twice!)
            if (isToolResultRow(row)) {
                val firstToolSummary = row.tools.firstOrNull()?.summary?.trim().orEmpty()
                val detailText = cleanText.ifBlank { firstToolSummary }
                val oneLine = (firstToolSummary.ifBlank { detailText })
                    .replace(Regex("\\s+"), " ")
                    .take(120)
                val resultImages = extractRowImages(row, detailText)
                if (oneLine.isNotBlank() || detailText.isNotBlank() || resultImages.isNotEmpty()) {
                    addToolEntry(
                        row.seq,
                        ToolActivityEntry(
                            name = "output",
                            summary = oneLine,
                            detail = detailText.takeIf { it.length > oneLine.length || it.contains('\n') },
                            isResult = true,
                            images = resultImages,
                        ),
                    )
                }
                continue
            }

            // 2b. Antigravity / agent background-task completion & heartbeat notifications
            // Fold cleanly into adjacent ToolGroup instead of dumping raw stdout/log paths in chat prose.
            if (row.tools.isEmpty()) {
                val bgTaskEntry = parseBackgroundTaskNotification(cleanText)
                if (bgTaskEntry != null) {
                    addToolEntry(row.seq, bgTaskEntry)
                    continue
                }
            }

            // 3. Human user turn (detect Claude Code indexed compaction summaries — upstream 7f091e3 / 03142ab)
            val isUser = row.role.equals("user", ignoreCase = true) || row.type.equals("USER_INPUT", ignoreCase = true)
            if (isUser) {
                val rawTrimmed = row.text.trimStart()
                if (rawTrimmed.startsWith(CLAUDE_COMPACTION_PREAMBLE)) {
                    val lastItem = timeline.lastOrNull()
                    val reachedBoundaryOrStart = lastItem is ChatTimelineItem.ContextCompacted ||
                        timeline.none { it is ChatTimelineItem.UserMessage || it is ChatTimelineItem.AssistantMessage }
                    if (reachedBoundaryOrStart) {
                        flushTools()
                        val preview = extractClaudeCompactionPreview(rawTrimmed)
                        val latestAfterFlush = timeline.lastOrNull()
                        if (latestAfterFlush is ChatTimelineItem.ContextCompacted) {
                            timeline[timeline.lastIndex] = latestAfterFlush.copy(detail = preview)
                        } else {
                            timeline.add(ChatTimelineItem.ContextCompacted(row.seq, preview))
                        }
                        continue
                    }
                }
                flushTools()
                val userImages = extractRowImages(row, cleanText)
                if (cleanText.isNotBlank() || userImages.isNotEmpty()) {
                    timeline.add(
                        ChatTimelineItem.UserMessage(
                            seq = row.seq,
                            text = cleanText,
                            images = userImages,
                        ),
                    )
                }
                continue
            }

            // 4. Non-error system message (only if meaningful prose remains after XML stripping)
            if (row.role.equals("system", ignoreCase = true) || row.type.equals("SYSTEM_MESSAGE", ignoreCase = true)) {
                val sysImages = extractRowImages(row, cleanText)
                if (cleanText.isNotBlank() || sysImages.isNotEmpty()) {
                    flushTools()
                    timeline.add(
                        ChatTimelineItem.AssistantMessage(
                            seq = row.seq,
                            text = cleanText,
                            images = sysImages,
                        ),
                    )
                }
                continue
            }

            // 5. Assistant turn: separate AskUserQuestion from regular tools
            val questionTools = row.tools.filter { isQuestionToolName(it.name) }
            val questions = questionTools
                .map { formatToolSummary(it) }
                .filter { it.isNotBlank() }
            val interactiveQuestions = questionTools
                .flatMap { extractInteractiveQuestions(it.summary) }

            val regularTools = row.tools.filterNot { isQuestionToolName(it.name) }
            for (tool in regularTools) {
                addToolEntry(
                    row.seq,
                    ToolActivityEntry(
                        name = tool.name.ifBlank { "tool" },
                        summary = formatToolSummary(tool),
                        isResult = false,
                        editDiff = extractInlineEditDiff(tool.name, tool.summary),
                        images = extractToolImages(tool),
                    ),
                )
            }

            val assistantImages = extractRowImages(row, cleanText)
            if (cleanText.isNotBlank() || questions.isNotEmpty() || interactiveQuestions.isNotEmpty() || assistantImages.isNotEmpty()) {
                flushTools()
                timeline.add(
                    ChatTimelineItem.AssistantMessage(
                        seq = row.seq,
                        text = cleanText,
                        questions = questions,
                        interactiveQuestions = interactiveQuestions,
                        images = assistantImages,
                    ),
                )
            }
        }

        flushTools()
        return ensureUniqueStableKeys(timeline)
    }

    /**
     * Guarantees every timeline row has a distinct Compose LazyColumn key even if a transcript
     * source emits duplicate `seq` numbers (ported from upstream `STRML/kevin` commit `76e8354`).
     */
    internal fun ensureUniqueStableKeys(items: List<ChatTimelineItem>): List<ChatTimelineItem> {
        if (items.size <= 1) return items
        val counts = HashMap<String, Int>(items.size)
        var anyCollision = false
        for (item in items) {
            val next = (counts[item.stableKey] ?: 0) + 1
            counts[item.stableKey] = next
            if (next > 1) anyCollision = true
        }
        if (!anyCollision) return items

        val seen = HashMap<String, Int>(items.size)
        return items.map { item ->
            val base = item.stableKey
            val occ = seen[base] ?: 0
            seen[base] = occ + 1
            if (occ == 0) {
                item
            } else {
                val uniqueKey = "$base#$occ"
                when (item) {
                    is ChatTimelineItem.UserMessage -> item.copy(stableKey = uniqueKey)
                    is ChatTimelineItem.AssistantMessage -> item.copy(stableKey = uniqueKey)
                    is ChatTimelineItem.ErrorMessage -> item.copy(stableKey = uniqueKey)
                    is ChatTimelineItem.ContextCompacted -> item.copy(stableKey = uniqueKey)
                    is ChatTimelineItem.ToolGroup -> item.copy(stableKey = uniqueKey)
                }
            }
        }
    }

    fun formatToolSummary(tool: ToolSummaryWire): String {
        val raw = tool.summary.trim()
        if (raw.isEmpty()) return ""
        if (isQuestionToolName(tool.name)) {
            extractQuestionText(raw)?.let { return it }
        }
        return raw
    }

    fun extractInteractiveQuestions(raw: String): List<InteractiveQuestion> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        val parsed = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull()
            ?: return emptyList()

        val questionObjects = parsed["questions"]?.let { elem ->
            runCatching { elem.jsonArray.mapNotNull { runCatching { it.jsonObject }.getOrNull() } }.getOrNull()
        }

        val targets = if (!questionObjects.isNullOrEmpty()) {
            questionObjects
        } else if (parsed.containsKey("question") || parsed.containsKey("prompt")) {
            listOf(parsed)
        } else {
            emptyList()
        }

        return targets.mapNotNull { q ->
            val prompt = q.firstString("question", "prompt") ?: return@mapNotNull null
            val header = q.firstString("header")
            val multiSelect = (q["multiSelect"] ?: q["is_multi_select"] ?: q["multi_select"])
                ?.let { runCatching { it.jsonPrimitive.booleanOrNull }.getOrNull() }
                ?: false
            val optionsArray = q["options"]?.let { runCatching { it.jsonArray }.getOrNull() }
            val options = optionsArray.orEmpty().mapIndexedNotNull { idx, optElem ->
                when (optElem) {
                    is JsonPrimitive -> {
                        val label = optElem.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                            ?: return@mapIndexedNotNull null
                        InteractiveQuestionOption(index = idx + 1, label = label)
                    }
                    is JsonObject -> {
                        val label = optElem.firstString("label", "title", "name")
                            ?: return@mapIndexedNotNull null
                        val desc = optElem.firstString("description", "desc")
                        InteractiveQuestionOption(index = idx + 1, label = label, description = desc)
                    }
                    else -> null
                }
            }
            InteractiveQuestion(
                prompt = prompt,
                header = header,
                multiSelect = multiSelect,
                options = options,
            )
        }
    }

    fun extractInlineEditDiff(toolName: String, rawSummary: String): InlineEditDiff? {
        val normalized = toolName.trim().lowercase()
        if (normalized !in EDIT_TOOL_NAMES && normalized !in WRITE_TOOL_NAMES) return null
        val obj = runCatching { json.parseToJsonElement(rawSummary.trim()).jsonObject }.getOrNull()
            ?: return null

        val filePath = obj.firstString("file_path", "Path", "TargetFile", "path", "filePath")

        if (normalized in WRITE_TOOL_NAMES) {
            val content = obj.firstRawString("content", "Content", "CodeContent") ?: return null
            val lines = content.lines()
            val preview = if (lines.size > WRITE_PREVIEW_MAX_LINES) {
                lines.take(WRITE_PREVIEW_MAX_LINES).joinToString("\n")
            } else {
                content
            }
            return InlineEditDiff(filePath = filePath, oldText = "", newText = preview)
        }

        val chunkArray = (obj["edits"] ?: obj["Edits"] ?: obj["ReplacementChunks"] ?: obj["chunks"])
            ?.let { runCatching { it.jsonArray }.getOrNull() }

        if (!chunkArray.isNullOrEmpty()) {
            val oldParts = mutableListOf<String>()
            val newParts = mutableListOf<String>()
            for (item in chunkArray) {
                val chunkObj = runCatching { item.jsonObject }.getOrNull() ?: continue
                val oldChunk = chunkObj.firstRawString("old_string", "Target", "TargetContent", "oldText")
                val newChunk = chunkObj.firstRawString("new_string", "Replacement", "ReplacementContent", "newText")
                if (oldChunk != null || newChunk != null) {
                    oldParts.add(oldChunk.orEmpty())
                    newParts.add(newChunk.orEmpty())
                }
            }
            if (oldParts.isEmpty() && newParts.isEmpty()) return null
            val combinedOld = oldParts.filter { it.isNotEmpty() }.joinToString("\n")
            val combinedNew = newParts.filter { it.isNotEmpty() }.joinToString("\n")
            if (combinedOld.isEmpty() && combinedNew.isEmpty()) return null
            return InlineEditDiff(filePath = filePath, oldText = combinedOld, newText = combinedNew)
        }

        val oldText = obj.firstRawString("old_string", "Target", "TargetContent", "oldText")
        val newText = obj.firstRawString("new_string", "Replacement", "ReplacementContent", "newText")
        if (oldText == null && newText == null) return null
        val safeOld = oldText.orEmpty()
        val safeNew = newText.orEmpty()
        if (safeOld.isEmpty() && safeNew.isEmpty()) return null
        return InlineEditDiff(filePath = filePath, oldText = safeOld, newText = safeNew)
    }

    fun extractImagesFromText(text: String): List<ChatImageRef> {
        if (text.isBlank()) return emptyList()
        val results = mutableListOf<ChatImageRef>()
        val seenPaths = mutableSetOf<String>()
        val seenBlobs = mutableSetOf<String>()

        for (match in MARKDOWN_IMAGE_REGEX.findAll(text)) {
            val alt = match.groupValues[1].trim().takeIf { it.isNotEmpty() }
            val rawTarget = match.groupValues[2].trim().removeSurrounding("<", ">")
            if (rawTarget.startsWith("blob:", ignoreCase = true)) {
                val blobId = rawTarget.substring(5).trim()
                if (blobId.isNotEmpty() && seenBlobs.add(blobId)) {
                    results.add(ChatImageRef(blobId = blobId, alt = alt))
                }
            } else {
                val localPath = normalizeFileUrl(rawTarget)
                if (hasImageExtension(localPath) && seenPaths.add(localPath)) {
                    results.add(ChatImageRef(localPath = localPath, alt = alt))
                }
            }
        }

        for (match in PLAIN_IMAGE_PATH_REGEX.findAll(text)) {
            val localPath = match.groupValues[1].trim()
            if (hasImageExtension(localPath) && seenPaths.add(localPath)) {
                results.add(ChatImageRef(localPath = localPath))
            }
        }

        return results
    }

    private fun extractRowImages(row: ProjectedTranscriptRow, text: String): List<ChatImageRef> {
        val results = mutableListOf<ChatImageRef>()
        val seenBlobs = mutableSetOf<String>()
        val seenPaths = mutableSetOf<String>()

        for (wire in row.images) {
            val blob = wire.blob ?: continue
            val blobId = "${blob.offset}:${blob.length}"
            if (seenBlobs.add(blobId)) {
                results.add(
                    ChatImageRef(
                        blobId = blobId,
                        blobOffset = blob.offset,
                        blobLength = blob.length,
                    ),
                )
            }
        }

        for (ref in extractImagesFromText(text)) {
            if (ref.blobId != null && !seenBlobs.add(ref.blobId)) continue
            if (ref.localPath != null && !seenPaths.add(ref.localPath)) continue
            results.add(ref)
        }

        return results
    }

    private val ABSOLUTE_IMAGE_PATH_REGEX = Regex(
        """(?:file://)?(/(?:Users|home|tmp|private|var|opt)[^\s"'`<>)\]]+\.(?:png|jpe?g|webp|gif|bmp|heic))""",
        RegexOption.IGNORE_CASE,
    )

    internal fun extractToolImages(tool: ToolSummaryWire): List<ChatImageRef> {
        val results = mutableListOf<ChatImageRef>()
        val seenBlobs = mutableSetOf<String>()
        val seenPaths = mutableSetOf<String>()

        val trimmed = tool.summary.trim()
        val jsonObj = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull()
        if (jsonObj != null) {
            val kind = jsonObj.firstString("kind", "type")
            val isImageKind = kind.equals("image", ignoreCase = true)
            val blobId = jsonObj.firstString("blobId", "blob_id")
            // Prefer real filePath/mediaPath over placeholder projected://blob URIs (upstream ebb1f52)
            val rawUri = jsonObj.firstString("uri", "mediaUri", "media_uri")
                ?.takeUnless { it.startsWith("projected://", ignoreCase = true) }
            val filePath = jsonObj.firstString(
                "filePath", "file_path", "mediaPath", "media_path",
                "imagePath", "image_path", "Path", "TargetFile", "path",
            ) ?: rawUri
            val alt = jsonObj.firstString("alt", "description")

            val validPath = filePath?.let { normalizeFileUrl(it) }
                ?.takeIf { hasImageExtension(it) || isImageKind }
            if (blobId != null || validPath != null) {
                if (blobId != null) seenBlobs.add(blobId)
                if (validPath != null) seenPaths.add(validPath)
                results.add(ChatImageRef(blobId = blobId, localPath = validPath, alt = alt))
            }

            if (tool.blob != null && (isImageKind || validPath != null || tool.name.contains("image", ignoreCase = true))) {
                val wireBlobId = "${tool.blob.offset}:${tool.blob.length}"
                if (seenBlobs.add(wireBlobId)) {
                    results.add(
                        ChatImageRef(
                            blobId = wireBlobId,
                            localPath = validPath,
                            alt = alt,
                            blobOffset = tool.blob.offset,
                            blobLength = tool.blob.length,
                        ),
                    )
                }
            }
        } else if (tool.blob != null && tool.name.contains("image", ignoreCase = true)) {
            val wireBlobId = "${tool.blob.offset}:${tool.blob.length}"
            if (seenBlobs.add(wireBlobId)) {
                results.add(
                    ChatImageRef(
                        blobId = wireBlobId,
                        blobOffset = tool.blob.offset,
                        blobLength = tool.blob.length,
                    ),
                )
            }
        }

        // Also detect plain absolute image paths on read_file / view_file / image tool summaries (upstream ebb1f52)
        for (match in ABSOLUTE_IMAGE_PATH_REGEX.findAll(trimmed)) {
            val path = normalizeFileUrl(match.groupValues[1])
            if (path.isNotBlank() && seenPaths.add(path)) {
                results.add(ChatImageRef(localPath = path, alt = path.substringAfterLast('/')))
            }
        }

        for (ref in extractImagesFromText(trimmed)) {
            if (ref.blobId != null && !seenBlobs.add(ref.blobId)) continue
            if (ref.localPath != null && !seenPaths.add(ref.localPath)) continue
            results.add(ref)
        }

        return results
    }

    private fun normalizeFileUrl(raw: String): String =
        if (raw.startsWith("file://", ignoreCase = true)) {
            raw.substring(7)
        } else {
            raw
        }

    private fun hasImageExtension(path: String): Boolean {
        val clean = path.substringBefore('?').substringBefore('#')
        val ext = clean.substringAfterLast('.', missingDelimiterValue = "").lowercase()
        return ext in IMAGE_EXTENSIONS
    }

    private fun JsonObject.firstString(vararg keys: String): String? {
        for (key in keys) {
            val value = this[key]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            if (value != null) return value
        }
        return null
    }

    private fun JsonObject.firstRawString(vararg keys: String): String? {
        for (key in keys) {
            val value = this[key]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
            if (value != null) return value
        }
        return null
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
