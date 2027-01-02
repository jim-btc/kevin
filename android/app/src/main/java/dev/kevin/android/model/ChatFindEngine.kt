package dev.kevin.android.model

import java.text.Normalizer

/**
 * Diacritic-insensitive in-chat search across timeline items
 * (ported from upstream `STRML/kevin` commits `1368b88` and `62fa28b`).
 */
object ChatFindEngine {

    private val COMBINING_MARKS = Regex("\\p{InCombiningDiacriticalMarks}+")

    fun normalizeForSearch(text: String): String {
        if (text.isEmpty()) return ""
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        return COMBINING_MARKS.replace(decomposed, "").lowercase()
    }

    /**
     * Returns the ordered list of indices in [items] whose visible text matches [query]
     * (case- and diacritic-insensitive).
     */
    fun findMatchingIndices(items: List<ChatTimelineItem>, query: String): List<Int> {
        val needle = normalizeForSearch(query.trim())
        if (needle.isEmpty()) return emptyList()
        return buildList {
            items.forEachIndexed { idx, item ->
                if (itemMatches(item, needle)) add(idx)
            }
        }
    }

    private fun itemMatches(item: ChatTimelineItem, normalizedNeedle: String): Boolean {
        return when (item) {
            is ChatTimelineItem.UserMessage -> normalizeForSearch(item.text).contains(normalizedNeedle)
            is ChatTimelineItem.AssistantMessage -> {
                normalizeForSearch(item.text).contains(normalizedNeedle) ||
                    item.questions.any { normalizeForSearch(it).contains(normalizedNeedle) } ||
                    item.interactiveQuestions.any { q ->
                        normalizeForSearch(q.prompt).contains(normalizedNeedle) ||
                            q.options.any { normalizeForSearch(it.label).contains(normalizedNeedle) }
                    }
            }
            is ChatTimelineItem.ToolGroup -> {
                normalizeForSearch(item.collapsedLabel).contains(normalizedNeedle) ||
                    item.entries.any { e ->
                        normalizeForSearch(e.name).contains(normalizedNeedle) ||
                            normalizeForSearch(e.summary).contains(normalizedNeedle) ||
                            (e.editDiff?.filePath?.let { normalizeForSearch(it).contains(normalizedNeedle) } == true)
                    }
            }
            is ChatTimelineItem.ErrorMessage -> normalizeForSearch(item.text).contains(normalizedNeedle)
            is ChatTimelineItem.ContextCompacted -> {
                val detail = item.detail.orEmpty()
                normalizeForSearch("context compacted $detail").contains(normalizedNeedle)
            }
        }
    }
}

enum class ComposerSuggestionKind {
    FILE,
    SNIPPET,
}

data class SnippetCandidate(
    val id: String,
    val title: String,
    val body: String,
    val category: String = "General",
)

data class ComposerSuggestion(
    val id: String,
    val kind: ComposerSuggestionKind,
    val title: String,
    val subtitle: String,
    val insertion: String,
)

/**
 * `@` file & prompt snippet autocomplete for the Chat composer
 * (ported from upstream `STRML/kevin` commit `1368b88`).
 */
object ComposerAutocompleteEngine {

    private val FILE_PATH_TOKEN = Regex("""(?:^|[\s`('"\[])((?:/|~/|[A-Za-z0-9_.\-]+/)[A-Za-z0-9_.\-/]+\.[A-Za-z0-9]{1,8})(?=$|[\s`)'"\],:;])""")

    /**
     * Detects a trailing `@query` token at the start of [draft] or immediately after whitespace.
     * Returns `(atStartIndex, queryWithoutAt)` or null if no `@` mention is being typed.
     */
    fun extractAtQuery(draft: String): Pair<Int, String>? {
        if (draft.isEmpty()) return null
        val atIdx = draft.lastIndexOf('@')
        if (atIdx < 0) return null
        if (atIdx > 0 && !draft[atIdx - 1].isWhitespace()) return null
        val after = draft.substring(atIdx + 1)
        if (after.any { it.isWhitespace() }) return null
        return atIdx to after
    }

    fun applySuggestion(draft: String, atIndex: Int, insertion: String): String {
        val prefix = draft.substring(0, atIndex.coerceIn(0, draft.length))
        val clean = insertion.trim()
        return if (clean.isEmpty()) draft else "$prefix$clean "
    }

    /**
     * Extracts recent unique file paths referenced in the active Chat timeline
     * (tool diffs, tool summaries, and assistant/user messages), most recent first.
     */
    fun extractMentionablePaths(items: List<ChatTimelineItem>, limit: Int = 40): List<String> {
        val seen = LinkedHashSet<String>()
        for (item in items.asReversed()) {
            when (item) {
                is ChatTimelineItem.ToolGroup -> {
                    for (entry in item.entries.asReversed()) {
                        entry.editDiff?.filePath?.trim()?.takeIf { it.isNotEmpty() }?.let { seen.add(it) }
                        for (m in FILE_PATH_TOKEN.findAll(entry.summary)) {
                            seen.add(m.groupValues[1])
                        }
                    }
                }
                is ChatTimelineItem.AssistantMessage -> {
                    for (m in FILE_PATH_TOKEN.findAll(item.text)) {
                        seen.add(m.groupValues[1])
                    }
                }
                is ChatTimelineItem.UserMessage -> {
                    for (m in FILE_PATH_TOKEN.findAll(item.text)) {
                        seen.add(m.groupValues[1])
                    }
                }
                else -> Unit
            }
            if (seen.size >= limit) break
        }
        return seen.take(limit)
    }

    fun suggest(
        query: String,
        recentFilePaths: List<String>,
        snippets: List<SnippetCandidate>,
        limit: Int = 8,
    ): List<ComposerSuggestion> {
        val needle = ChatFindEngine.normalizeForSearch(query.trim())
        val results = mutableListOf<ComposerSuggestion>()

        for (path in recentFilePaths) {
            val base = path.substringAfterLast('/').ifBlank { path }
            val normPath = ChatFindEngine.normalizeForSearch(path)
            val normBase = ChatFindEngine.normalizeForSearch(base)
            if (needle.isEmpty() || normBase.contains(needle) || normPath.contains(needle)) {
                results.add(
                    ComposerSuggestion(
                        id = "file:$path",
                        kind = ComposerSuggestionKind.FILE,
                        title = base,
                        subtitle = path,
                        insertion = "@$path",
                    ),
                )
            }
            if (results.size >= limit) break
        }

        if (results.size < limit) {
            for (snip in snippets) {
                val normTitle = ChatFindEngine.normalizeForSearch(snip.title)
                val normCat = ChatFindEngine.normalizeForSearch(snip.category)
                val normBody = ChatFindEngine.normalizeForSearch(snip.body)
                if (needle.isEmpty() || normTitle.contains(needle) || normCat.contains(needle) || normBody.contains(needle)) {
                    results.add(
                        ComposerSuggestion(
                            id = "snip:${snip.id}",
                            kind = ComposerSuggestionKind.SNIPPET,
                            title = snip.title,
                            subtitle = "${snip.category} · ${snip.body.replace('\n', ' ').take(60)}",
                            insertion = snip.body,
                        ),
                    )
                }
                if (results.size >= limit) break
            }
        }
        return results
    }
}

/**
 * Expands slash-alternation filename shorthands like `Dark-SRX-0/1.jpg` ->
 * `["Dark-SRX-0.jpg", "Dark-SRX-1.jpg"]` when resolving Chat file/image paths
 * (ported from upstream `STRML/kevin` commit `7664cd2`).
 */
object ChatPathResolver {

    private val SHORTHAND_TAIL = Regex("""^(.+?[-_])([A-Za-z0-9]{1,8})/([A-Za-z0-9]{1,8}(?:/[A-Za-z0-9]{1,8})*)(\.[A-Za-z0-9]{1,8})$""")

    fun shorthandAlternations(path: String): List<String> {
        val trimmed = path.trim()
        if (trimmed.isEmpty() || !trimmed.contains('/')) return emptyList()
        val match = SHORTHAND_TAIL.matchEntire(trimmed) ?: return emptyList()
        val prefix = match.groupValues[1]
        val firstAlt = match.groupValues[2]
        val restAlts = match.groupValues[3].split('/').filter { it.isNotEmpty() }
        val ext = match.groupValues[4]
        val allAlts = listOf(firstAlt) + restAlts
        if (allAlts.size < 2 || allAlts.size > 6) return emptyList()
        return allAlts.map { alt -> "$prefix$alt$ext" }.distinct()
    }

    fun candidatePaths(path: String): List<String> {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) return emptyList()
        return (listOf(trimmed) + shorthandAlternations(trimmed)).distinct()
    }
}
