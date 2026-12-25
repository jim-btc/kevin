package dev.kevin.android.model

import dev.kevin.android.ssh.CmuxClient
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

@Serializable
enum class AuthType {
    PRIVATE_KEY,
    PASSWORD,
}

@Serializable
data class HostProfile(
    val id: String,
    val name: String,
    val host: String,
    val port: Int = 22,
    val username: String,
    val authType: AuthType = AuthType.PRIVATE_KEY,
    val password: String = "",
    val privateKey: String = "",
    val passphrase: String = "",
    val helperSocketPath: String = "",
)

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data class Connecting(val stage: String = "Connecting over SSH…") : ConnectionState
    data class Connected(
        val hostName: String,
        val cmuxConnected: Boolean,
        val kevindConnected: Boolean,
        val cmuxWarning: String? = null,
    ) : ConnectionState
    data class Error(val message: String) : ConnectionState
}

enum class AgentStatus(val label: String) {
    BLOCKED("Needs You"),
    ERROR("Error"),
    WORKING("Working"),
    DONE("Done"),
    IDLE("Idle"),
    UNKNOWN("Shell");

    companion object {
        private val WORKING_PREFIXES = listOf(
            "running", "waiting", "reading", "editing", "writing",
            "searching", "search", "grep", "fetching", "web", "working",
        )

        fun resolve(
            agentState: String?,
            helperStatus: String? = null,
            summaryKind: String? = null,
            hasAgentSource: Boolean = false,
        ): AgentStatus {
            // Helper statuses.json ("blocked" / "error") take precedence
            when (helperStatus?.lowercase()) {
                "blocked" -> return BLOCKED
                "error" -> return ERROR
            }
            // summaries.json k=="ask" promotes non-error status to blocked
            if (summaryKind?.lowercase() == "ask") {
                return BLOCKED
            }
            val raw = agentState?.trim()?.lowercase().orEmpty()
            if (raw.isNotEmpty()) {
                when {
                    raw == "blocked" ||
                        raw.contains("awaiting approval") ||
                        raw.contains("waiting for input") ||
                        raw.contains("needs input") -> return BLOCKED

                    raw == "error" ||
                        raw == "failed" ||
                        raw.contains(" error") ||
                        raw.contains("rate limit") ||
                        raw.contains("auth error") ||
                        raw.contains("network error") -> return ERROR

                    raw == "done" || raw == "completed" -> return DONE

                    WORKING_PREFIXES.any { raw == it || raw.startsWith("$it ") } -> return WORKING

                    raw == "idle" -> return IDLE
                }
            }
            return when (helperStatus?.lowercase()) {
                "working" -> WORKING
                "idle" -> IDLE
                else -> if (hasAgentSource) IDLE else UNKNOWN
            }
        }
    }
}

data class AgentSummary(
    val kind: String, // "ask" | "said" | "prompt" | "error"
    val text: String,
    val atMs: Long,
)

data class CmuxWorkspaceGroup(
    val id: String,
    val name: String,
    val isCollapsed: Boolean = false,
    val isPinned: Boolean = false,
)

data class AgentItem(
    val hostId: String,
    val hostName: String,
    val workspaceId: String,
    val workspaceTitle: String,
    val groupId: String? = null,
    val groupName: String? = null,
    val groupOrder: Int = Int.MAX_VALUE,
    val groupCollapsedByDefault: Boolean = false,
    val isPinned: Boolean = false,
    val surfaceId: String,
    val title: String,
    val cwd: String,
    val repoName: String?,
    val agentSource: String?, // claude, codex, agy, omp, opencode, etc.
    val status: AgentStatus,
    val summary: AgentSummary?,
    val isUnread: Boolean,
    val waitingSinceMs: Long,
    val lastActivityMs: Long,
    val sessionId: String? = null,
    val transcriptPath: String? = null,
    val tty: String? = null,
    val foregroundPid: Int? = null,
    val foregroundStart: String? = null,
    val rawAgentState: String? = null,
    val customTitle: String? = null,
) {
    /** Wire agentId format used by kevind unread sync: "<hostUUID-lowercase>:<paneID>" */
    val wireAgentId: String
        get() = "${hostId.lowercase()}:$surfaceId"

    val displayName: String
        get() {
            val custom = customTitle?.trim()?.takeIf { it.isNotEmpty() }
            if (custom != null) return custom
            val cleanTitle = stripLeadingStatusGlyphs(title)
            val cleanWs = stripLeadingStatusGlyphs(workspaceTitle)
            val titleIsGeneric = cleanTitle.isBlank() || isGenericProgramTitle(cleanTitle, agentSource)
            val wsIsGeneric = cleanWs.isBlank() || isGenericProgramTitle(cleanWs, agentSource)
            return when {
                !titleIsGeneric -> cleanTitle
                !wsIsGeneric -> cleanWs
                !repoName.isNullOrBlank() -> repoName
                cleanWs.isNotBlank() -> cleanWs
                cleanTitle.isNotBlank() -> cleanTitle
                else -> surfaceId.take(8)
            }
        }

    val shortCwd: String
        get() {
            if (cwd.isBlank()) return ""
            val homeRegex = Regex("^/(Users|home)/[^/]+")
            return cwd.replaceFirst(homeRegex, "~")
        }

    companion object {
        private val GENERIC_TITLES = setOf(
            "agy", "antigravity", "antigravity-cli",
            "claude", "claude code", "claude_code", "claude-code",
            "codex", "omp", "pi", "opencode", "droid", "gemini",
            "zsh", "bash", "fish", "sh", "tcsh", "dash", "login",
            "tmux", "screen", "node", "python", "python3", "vim", "nvim", "terminal",
        )

        fun stripLeadingStatusGlyphs(raw: String): String =
            CmuxClient.stripSpinnerGlyphs(raw)

        fun isGenericProgramTitle(cleanedTitle: String, agentSource: String?): Boolean {
            val lower = cleanedTitle.trim().lowercase()
            if (lower.isEmpty()) return true
            if (lower in GENERIC_TITLES) return true
            val src = agentSource?.trim()?.lowercase()
            if (!src.isNullOrBlank() && lower == src) return true
            return false
        }
    }
}

enum class ActionQueueKind(val tier: Int, val label: String) {
    BLOCKED(0, "Waiting for Input"),
    ERROR(1, "Error"),
    DONE(2, "Ready to Review"),
}

enum class ChoiceStyle {
    APPROVE,
    APPROVE_PERSISTENT,
    DECLINE,
    OPTION,
}

data class PromptChoice(
    val id: String,
    val label: String,
    val key: String, // e.g., "1", "2", "3", "enter", "escape"
    val style: ChoiceStyle,
    val badge: String? = null,
)

data class PromptSnapshot(
    val title: String,
    val detailText: String,
    val isMonospacedDetail: Boolean,
    val choices: List<PromptChoice>,
    val fingerprint: String,
    val requiresTerminalReason: String? = null,
    val isIdleTerminal: Boolean = false,
)

data class ActionQueueItem(
    val agent: AgentItem,
    val kind: ActionQueueKind,
    val waitingSinceMs: Long,
    val sortTimestampMs: Long,
    val prompt: PromptSnapshot? = null,
    val isEnriching: Boolean = false,
)

data class DismissedBlockedEntry(
    val fingerprint: String? = null,
    val fallbackSummary: String? = null,
    val dismissedAtMs: Long = 0L,
    val dismissEpoch: Long = 0L,
)

data class PromptReconcileResult(
    val prompts: Map<String, PromptSnapshot>,
    val dismissed: Map<String, DismissedBlockedEntry>,
    val accepted: Boolean,
)

/**
 * Exact Kevin Action Queue eligibility and priority sorting:
 * - Tier 0: BLOCKED (always included even if read, unless dismissed for the current prompt), oldest waitingSince first
 * - Tier 1: ERROR + unread, newest activity first
 * - Tier 2: DONE or IDLE + unread, newest activity first
 * - Tie-breakers: hostName ASC, hostId ASC, surfaceId ASC
 */
object ActionQueueEngine {
    fun isBlockedDismissed(
        surfaceId: String,
        status: AgentStatus,
        prompt: PromptSnapshot?,
        dismissedBlocked: Map<String, DismissedBlockedEntry>,
        agentSummary: String? = null,
    ): Boolean {
        if (status != AgentStatus.BLOCKED) return false
        val entry = dismissedBlocked[surfaceId] ?: return false
        if (prompt == null) return true
        if (entry.fingerprint == null) {
            val savedSummary = entry.fallbackSummary?.trim().orEmpty()
            val liveSummary = agentSummary?.trim().orEmpty()
            return savedSummary.isEmpty() || liveSummary.isEmpty() || savedSummary == liveSummary
        }
        return prompt.fingerprint == entry.fingerprint
    }

    /**
     * Reconciles a live terminal prompt read against active dismissals and per-surface read epochs
     * (ported from upstream ActionQueueStore 85b842b / 3622381 / ce00a38).
     *
     * Rules:
     * - A live read that started before a dismissal (`readEpoch < existing.dismissEpoch`) is stale
     *   and discarded so it can never resurrect a dismissed prompt.
     * - Idle terminal reads automatically dismiss the stale blocked badge.
     * - If the user dismissed before a prompt finished enriching (`existing.fingerprint == null`),
     *   a post-dismissal read anchors that fingerprint unless the agent summary already moved on.
     * - Only a post-dismissal read with a distinct prompt fingerprint clears the dismissal.
     */
    fun reconcileLivePromptRead(
        surfaceId: String,
        snap: PromptSnapshot,
        readEpoch: Long,
        prompts: Map<String, PromptSnapshot>,
        dismissedBlocked: Map<String, DismissedBlockedEntry>,
        agentSummary: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): PromptReconcileResult {
        val existing = dismissedBlocked[surfaceId]
        if (existing != null && readEpoch < existing.dismissEpoch) {
            return PromptReconcileResult(prompts, dismissedBlocked, accepted = false)
        }
        if (snap.isIdleTerminal) {
            val nextDismissed = dismissedBlocked + (
                surfaceId to DismissedBlockedEntry(
                    fingerprint = snap.fingerprint,
                    fallbackSummary = agentSummary,
                    dismissedAtMs = nowMs,
                    dismissEpoch = maxOf(readEpoch, existing?.dismissEpoch ?: 0L),
                )
            )
            return PromptReconcileResult(
                prompts = prompts - surfaceId,
                dismissed = nextDismissed,
                accepted = true,
            )
        }

        if (existing != null) {
            if (existing.fingerprint == null) {
                val savedSummary = existing.fallbackSummary?.trim().orEmpty()
                val liveSummary = agentSummary?.trim().orEmpty()
                val summaryChanged = savedSummary.isNotEmpty() && liveSummary.isNotEmpty() && savedSummary != liveSummary
                if (readEpoch > existing.dismissEpoch && summaryChanged) {
                    return PromptReconcileResult(
                        prompts = prompts + (surfaceId to snap),
                        dismissed = dismissedBlocked - surfaceId,
                        accepted = true,
                    )
                }
                // Anchor the dismissed prompt's fingerprint so subsequent syncs stay dismissed.
                val anchored = existing.copy(fingerprint = snap.fingerprint)
                return PromptReconcileResult(
                    prompts = prompts + (surfaceId to snap),
                    dismissed = dismissedBlocked + (surfaceId to anchored),
                    accepted = true,
                )
            }
            if (snap.fingerprint == existing.fingerprint) {
                return PromptReconcileResult(
                    prompts = prompts + (surfaceId to snap),
                    dismissed = dismissedBlocked,
                    accepted = true,
                )
            }
            // Different fingerprint: only replace & un-dismiss if this read began after dismissal.
            return if (readEpoch > existing.dismissEpoch) {
                PromptReconcileResult(
                    prompts = prompts + (surfaceId to snap),
                    dismissed = dismissedBlocked - surfaceId,
                    accepted = true,
                )
            } else {
                PromptReconcileResult(prompts, dismissedBlocked, accepted = false)
            }
        }

        return PromptReconcileResult(
            prompts = prompts + (surfaceId to snap),
            dismissed = dismissedBlocked,
            accepted = true,
        )
    }

    fun pruneDismissedBlocked(
        dismissedBlocked: Map<String, DismissedBlockedEntry>,
        agents: List<AgentItem>,
    ): Map<String, DismissedBlockedEntry> {
        if (dismissedBlocked.isEmpty()) return dismissedBlocked
        val statusBySurface = agents.associate { it.surfaceId to it.status }
        return dismissedBlocked.filterKeys { sid -> statusBySurface[sid] == AgentStatus.BLOCKED }
    }

    fun buildQueue(
        agents: List<AgentItem>,
        promptsBySurface: Map<String, PromptSnapshot> = emptyMap(),
        enrichingSurfaces: Set<String> = emptySet(),
        dismissedBlocked: Map<String, DismissedBlockedEntry> = emptyMap(),
    ): List<ActionQueueItem> {
        val items = agents.mapNotNull { agent ->
            val prompt = promptsBySurface[agent.surfaceId]
            val kind = when {
                agent.status == AgentStatus.BLOCKED -> {
                    if (isBlockedDismissed(agent.surfaceId, agent.status, prompt, dismissedBlocked, agent.summary?.text)) {
                        null
                    } else {
                        ActionQueueKind.BLOCKED
                    }
                }
                agent.status == AgentStatus.ERROR && agent.isUnread -> ActionQueueKind.ERROR
                (agent.status == AgentStatus.DONE || agent.status == AgentStatus.IDLE) && agent.isUnread -> ActionQueueKind.DONE
                else -> null
            } ?: return@mapNotNull null

            val sortTs = maxOf(agent.lastActivityMs, agent.waitingSinceMs)
            ActionQueueItem(
                agent = agent,
                kind = kind,
                waitingSinceMs = agent.waitingSinceMs,
                sortTimestampMs = sortTs,
                prompt = prompt,
                isEnriching = agent.surfaceId in enrichingSurfaces,
            )
        }

        return items.sortedWith(
            Comparator { a, b ->
                if (a.kind.tier != b.kind.tier) {
                    return@Comparator a.kind.tier.compareTo(b.kind.tier)
                }
                val timeCmp = if (a.kind == ActionQueueKind.BLOCKED) {
                    a.waitingSinceMs.compareTo(b.waitingSinceMs) // oldest blocked first
                } else {
                    b.sortTimestampMs.compareTo(a.sortTimestampMs) // newest error/done first
                }
                if (timeCmp != 0) return@Comparator timeCmp
                val hostNameCmp = a.agent.hostName.compareTo(b.agent.hostName, ignoreCase = true)
                if (hostNameCmp != 0) return@Comparator hostNameCmp
                val hostIdCmp = a.agent.hostId.compareTo(b.agent.hostId)
                if (hostIdCmp != 0) return@Comparator hostIdCmp
                a.agent.surfaceId.compareTo(b.agent.surfaceId)
            }
        )
    }
}

// --- kevind Transcript & Unread Wire Models ---

@Serializable
data class BlobRef(
    val offset: Long = 0,
    val length: Int = 0,
    val bytes: Int = 0,
)

@Serializable
data class ToolSummaryWire(
    val name: String = "",
    val summary: String = "",
    val blob: BlobRef? = null,
)

@Serializable
data class ImageRefWire(
    val blob: BlobRef? = null,
)

@Serializable
data class ProjectedTranscriptRow(
    val seq: Int = 0,
    val byteOff: Long = 0,
    val byteLen: Int = 0,
    val type: String = "",
    val role: String = "assistant",
    val ts: String? = null,
    val text: String = "",
    val tools: List<ToolSummaryWire> = emptyList(),
    val images: List<ImageRefWire> = emptyList(),
)

@Serializable
data class ProjectedTailResponse(
    val path: String = "",
    val fileSize: Long = 0,
    val totalRows: Int = 0,
    val nextSeq: Int = 0,
    val rows: List<ProjectedTranscriptRow> = emptyList(),
)

@Serializable
data class ProjectedPageResponse(
    val path: String = "",
    val fileSize: Long = 0,
    val totalRows: Int = 0,
    val before: Int = 0,
    val hasMore: Boolean = false,
    val rows: List<ProjectedTranscriptRow> = emptyList(),
)

@Serializable
data class ProjectedSinceResponse(
    val path: String = "",
    val fileSize: Long = 0,
    val totalRows: Int = 0,
    val nextSeq: Int = 0,
    val reset: Boolean = false,
    val rows: List<ProjectedTranscriptRow> = emptyList(),
)

@Serializable
data class WatermarkRow(
    val agentId: String = "",
    val unread: Boolean = false,
    val status: String? = null,
    val readAt: Long = 0,
    val updatedAt: Long = 0,
    val seq: Int = 0,
)

@Serializable
data class HelperSummaryPane(
    val session: String? = null,
    val pid: Int? = null,
    val k: String = "",
    val text: String = "",
    val at: Long = 0,
)

@Serializable
data class HelperStatusPane(
    val status: String = "",
    val pid: Int? = null,
    val session: String? = null,
)

@Serializable
data class HelperSummariesFile(
    val v: Int = 1,
    val boot: String? = null,
    val wrote: Long = 0,
    val panes: Map<String, HelperSummaryPane> = emptyMap(),
)

@Serializable
data class HelperStatusesFile(
    val v: Int = 1,
    val boot: String? = null,
    val wrote: Long = 0,
    val panes: Map<String, HelperStatusPane> = emptyMap(),
)

// --- cmux Render Grid Models (cmux.render-grid.v1) ---

@Serializable
data class CmuxCursor(
    val row: Int = 0,
    val column: Int = 0,
    val visible: Boolean = true,
    val style: String = "block",
    val blinking: Boolean = false,
)

@Serializable
data class CmuxMode(
    val code: Int = 0,
    val ansi: Boolean = false,
    val on: Boolean = false,
)

@Serializable
data class CmuxStyle(
    val id: Int = 0,
    val foreground: String? = null,
    @SerialName("foreground_source") val foregroundSource: String? = null,
    @SerialName("foreground_palette_index") val foregroundPaletteIndex: Int? = null,
    val background: String? = null,
    @SerialName("background_source") val backgroundSource: String? = null,
    @SerialName("background_palette_index") val backgroundPaletteIndex: Int? = null,
    val bold: Boolean = false,
    val faint: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val inverse: Boolean = false,
    val strikethrough: Boolean = false,
)

@Serializable
data class CmuxSpan(
    val row: Int = 0,
    val column: Int = 0,
    val text: String = "",
    @SerialName("style_id") val styleId: Int = 0,
    @SerialName("cell_width") val cellWidth: Int = 0,
    @Transient val resolvedStyle: CmuxStyle? = null,
)

@Serializable
data class CmuxTerminalTheme(
    val foreground: String? = null,
    val background: String? = null,
    val cursor: String? = null,
    val palette: List<String> = emptyList(),
)

@Serializable
data class CmuxGrid(
    val format: String = "cmux.render-grid.v1",
    @SerialName("surface_id") val surfaceId: String = "",
    val anchor: String = "screen",
    val columns: Int = 80,
    val rows: Int = 24,
    val full: Boolean = true,
    @SerialName("active_screen") val activeScreen: String = "primary",
    val cursor: CmuxCursor? = null,
    val modes: List<CmuxMode> = emptyList(),
    @SerialName("modes_unchanged") val modesUnchanged: Boolean = false,
    val styles: List<CmuxStyle> = emptyList(),
    @SerialName("row_spans") val rowSpans: List<CmuxSpan> = emptyList(),
    @SerialName("row_spans_delta") val rowSpansDelta: Boolean = false,
    @SerialName("dirty_rows") val dirtyRows: List<Int> = emptyList(),
    @SerialName("scrollback_rows") val scrollbackRows: Int = 0,
    @SerialName("scrollback_spans") val scrollbackSpans: List<CmuxSpan> = emptyList(),
    @SerialName("scrollback_unchanged") val scrollbackUnchanged: Boolean = false,
    @SerialName("scrollback_spans_delta") val scrollbackSpansDelta: Boolean = false,
    @SerialName("scrollback_pushed") val scrollbackPushed: Int = 0,
    @SerialName("terminal_theme") val terminalTheme: CmuxTerminalTheme? = null,
    @SerialName("theme_unchanged") val themeUnchanged: Boolean = false,
) {
    fun hasBracketedPaste(): Boolean =
        modes.any { it.code == 2004 && !it.ansi && it.on }

    private fun resolveSpans(spans: List<CmuxSpan>, styleMap: Map<Int, CmuxStyle>): List<CmuxSpan> {
        if (spans.isEmpty() || styleMap.isEmpty()) return spans
        return spans.map { span ->
            if (span.resolvedStyle != null) span
            else span.copy(resolvedStyle = styleMap[span.styleId])
        }
    }

    fun mergeWith(previous: CmuxGrid?): CmuxGrid {
        val incomingStyleMap = styles.associateBy { it.id }
        val resolvedIncomingRowSpans = resolveSpans(rowSpans, incomingStyleMap)
        val resolvedIncomingScrollback = resolveSpans(scrollbackSpans, incomingStyleMap)

        if (previous == null) {
            return copy(
                rowSpans = resolvedIncomingRowSpans,
                scrollbackSpans = resolvedIncomingScrollback,
                rowSpansDelta = false,
                dirtyRows = emptyList(),
                scrollbackSpansDelta = false,
                scrollbackPushed = 0,
            )
        }

        val prevStyleMap = previous.styles.associateBy { it.id }
        val prevRowSpans = resolveSpans(previous.rowSpans, prevStyleMap)
        val prevScrollbackSpans = resolveSpans(previous.scrollbackSpans, prevStyleMap)

        val mergedModes = if (modesUnchanged) previous.modes else modes
        val mergedTheme = if (themeUnchanged) previous.terminalTheme else terminalTheme
        val mergedScrollback: List<CmuxSpan>
        val mergedScrollbackRows: Int
        when {
            scrollbackUnchanged -> {
                mergedScrollback = prevScrollbackSpans
                mergedScrollbackRows = previous.scrollbackRows
            }
            scrollbackSpansDelta -> {
                val kept = scrollbackRows - scrollbackPushed
                if (scrollbackPushed >= 0 && kept >= 0 && kept <= previous.scrollbackRows) {
                    val offset = previous.scrollbackRows - kept
                    val shifted = prevScrollbackSpans
                        .asSequence()
                        .filter { it.row in offset until previous.scrollbackRows }
                        .map { it.copy(row = it.row - offset) }
                        .toList()
                    mergedScrollback = shifted + resolvedIncomingScrollback
                    mergedScrollbackRows = scrollbackRows
                } else {
                    mergedScrollback = resolvedIncomingScrollback
                    mergedScrollbackRows = scrollbackRows
                }
            }
            else -> {
                mergedScrollback = resolvedIncomingScrollback
                mergedScrollbackRows = scrollbackRows
            }
        }
        val mergedSpans = if (rowSpansDelta) {
            val dirtySet = dirtyRows.toSet()
            val kept = prevRowSpans.filterNot { it.row in dirtySet }
            (kept + resolvedIncomingRowSpans).sortedWith(compareBy<CmuxSpan> { it.row }.thenBy { it.column })
        } else {
            resolvedIncomingRowSpans
        }
        val mergedStyles = if (styles.isEmpty() && previous.styles.isNotEmpty()) previous.styles else styles
        return copy(
            modes = mergedModes,
            terminalTheme = mergedTheme,
            scrollbackSpans = mergedScrollback,
            scrollbackRows = mergedScrollbackRows,
            scrollbackSpansDelta = false,
            scrollbackPushed = 0,
            rowSpans = mergedSpans,
            styles = mergedStyles,
            rowSpansDelta = false,
            dirtyRows = emptyList(),
        )
    }

    /** Reconstructs plain text lines of the visible screen for prompt detection and fingerprinting. */
    fun extractScreenLines(): List<String> {
        val byRow = rowSpans.groupBy { it.row }
        return (0 until rows).map { r ->
            val spans = byRow[r]?.sortedBy { it.column } ?: return@map ""
            val sb = StringBuilder()
            var col = 0
            for (span in spans) {
                if (span.column > col) {
                    repeat(span.column - col) { sb.append(' ') }
                    col = span.column
                }
                sb.append(span.text)
                col += maxOf(span.cellWidth, span.text.length)
            }
            sb.toString().trimEnd()
        }
    }
}
