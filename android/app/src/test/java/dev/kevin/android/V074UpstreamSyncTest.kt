package dev.kevin.android

import dev.kevin.android.model.ActionQueueEngine
import dev.kevin.android.model.AgentItem
import dev.kevin.android.model.AgentOrderFreezer
import dev.kevin.android.model.AgentStatus
import dev.kevin.android.model.ChoiceStyle
import dev.kevin.android.model.DismissedBlockedEntry
import dev.kevin.android.model.FrozenAgentOrderState
import dev.kevin.android.model.PromptChoice
import dev.kevin.android.model.PromptSnapshot
import dev.kevin.android.terminal.TerminalBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for v0.7.4 upstream sync fixes:
 * - ActionQueueEngine live-read vs dismissal ordering (85b842b / 3622381 / ce00a38)
 * - AgentOrderFreezer mid-list stability & synchronous pin/filter updates (5e2642e / 0d33d3f / 2cecc25 / 7a4fa3e)
 * - TerminalBuffer vertical shrink/grow scrollback retention (a0c9fd6 / e91e9dc / e595a95)
 */
class V074UpstreamSyncTest {

    private fun makeAgent(
        id: String,
        status: AgentStatus = AgentStatus.WORKING,
        lastActivityMs: Long = 1_000L,
    ): AgentItem = AgentItem(
        hostId = "host-1",
        hostName = "Mac",
        workspaceId = "ws-1",
        workspaceTitle = "Workspace",
        surfaceId = id,
        title = id,
        cwd = "/tmp/project",
        repoName = "project",
        agentSource = "claude",
        status = status,
        summary = null,
        isUnread = false,
        waitingSinceMs = lastActivityMs,
        lastActivityMs = lastActivityMs,
    )

    private fun makePrompt(fp: String, title: String = "Allow command?", isIdle: Boolean = false): PromptSnapshot =
        PromptSnapshot(
            title = title,
            detailText = "Run tests?",
            isMonospacedDetail = false,
            choices = listOf(PromptChoice(id = "yes", label = "Yes", key = "y", style = ChoiceStyle.APPROVE)),
            fingerprint = fp,
            isIdleTerminal = isIdle,
        )

    // --- 1. Action Queue dismissal & live-read ordering ---

    @Test
    fun staleLiveReadStartedBeforeDismissalIsDiscarded() {
        val dismissed = mapOf(
            "s1" to DismissedBlockedEntry(
                fingerprint = "fp-1",
                dismissedAtMs = 100L,
                dismissEpoch = 5L,
            ),
        )
        // A read that started at epoch 4 (before dismissal at epoch 5) returns a different fingerprint.
        val result = ActionQueueEngine.reconcileLivePromptRead(
            surfaceId = "s1",
            snap = makePrompt("fp-2"),
            readEpoch = 4L,
            prompts = emptyMap(),
            dismissedBlocked = dismissed,
        )

        assertFalse(result.accepted)
        assertTrue("s1" in result.dismissed)
        assertTrue(result.prompts.isEmpty())
    }

    @Test
    fun freshLiveReadAfterDismissalWithNewFingerprintUnDismisses() {
        val dismissed = mapOf(
            "s1" to DismissedBlockedEntry(
                fingerprint = "fp-1",
                dismissedAtMs = 100L,
                dismissEpoch = 5L,
            ),
        )
        // A live read that started at epoch 6 (after dismissal) sees a brand new prompt.
        val result = ActionQueueEngine.reconcileLivePromptRead(
            surfaceId = "s1",
            snap = makePrompt("fp-2", title = "Allow deploy?"),
            readEpoch = 6L,
            prompts = emptyMap(),
            dismissedBlocked = dismissed,
        )

        assertTrue(result.accepted)
        assertFalse("s1" in result.dismissed)
        assertEquals("fp-2", result.prompts["s1"]?.fingerprint)
    }

    @Test
    fun dismissalBeforePromptLoadedAnchorsFingerprintWhenSameSummaryArrives() {
        val dismissed = mapOf(
            "s1" to DismissedBlockedEntry(
                fingerprint = null,
                fallbackSummary = "Waiting for permission",
                dismissedAtMs = 100L,
                dismissEpoch = 5L,
            ),
        )
        val result = ActionQueueEngine.reconcileLivePromptRead(
            surfaceId = "s1",
            snap = makePrompt("fp-anchored"),
            readEpoch = 6L,
            prompts = emptyMap(),
            dismissedBlocked = dismissed,
            agentSummary = "Waiting for permission",
        )

        assertTrue(result.accepted)
        assertEquals("fp-anchored", result.dismissed["s1"]?.fingerprint)
        assertTrue(
            ActionQueueEngine.isBlockedDismissed(
                surfaceId = "s1",
                status = AgentStatus.BLOCKED,
                prompt = result.prompts["s1"],
                dismissedBlocked = result.dismissed,
                agentSummary = "Waiting for permission",
            ),
        )
    }

    @Test
    fun dismissalBeforePromptLoadedUnDismissesWhenSummaryMovedOn() {
        val dismissed = mapOf(
            "s1" to DismissedBlockedEntry(
                fingerprint = null,
                fallbackSummary = "Approve bash command",
                dismissedAtMs = 100L,
                dismissEpoch = 5L,
            ),
        )
        val result = ActionQueueEngine.reconcileLivePromptRead(
            surfaceId = "s1",
            snap = makePrompt("fp-next"),
            readEpoch = 6L,
            prompts = emptyMap(),
            dismissedBlocked = dismissed,
            agentSummary = "Approve git push",
        )

        assertTrue(result.accepted)
        assertFalse("s1" in result.dismissed)
        assertEquals("fp-next", result.prompts["s1"]?.fingerprint)
    }

    // --- 2. Agents mid-list order freeze ---

    @Test
    fun orderFreezerHoldsSlotsMidListAndAppendsNewAgents() {
        val a1 = makeAgent("a1")
        val a2 = makeAgent("a2")
        val a3 = makeAgent("a3")

        // At top of list: capture initial order [a1, a2, a3].
        val (initial, s1) = AgentOrderFreezer.stabilize(
            agents = listOf(a1, a2, a3),
            isFrozen = false,
            pinnedSurfaceIds = emptySet(),
            filterSignature = "ALL|",
            previousState = FrozenAgentOrderState(),
        )
        assertEquals(listOf("a1", "a2", "a3"), initial.map { it.surfaceId })

        // User scrolls mid-list. Background activity reorders live list to [a3, a1, a4, a2].
        val a4 = makeAgent("a4")
        val (frozen, s2) = AgentOrderFreezer.stabilize(
            agents = listOf(a3, a1, a4, a2),
            isFrozen = true,
            pinnedSurfaceIds = emptySet(),
            filterSignature = "ALL|",
            previousState = s1,
        )
        // Existing rows keep [a1, a2, a3] slots, newly joined a4 appends cleanly at end!
        assertEquals(listOf("a1", "a2", "a3", "a4"), frozen.map { it.surfaceId })

        // Unrelated pin prune (e.g. a gone agent "ghost" removed from pinned set) must NOT break freeze.
        val (stillFrozen, _) = AgentOrderFreezer.stabilize(
            agents = listOf(a2, a3, a1, a4),
            isFrozen = true,
            pinnedSurfaceIds = emptySet(),
            filterSignature = "ALL|",
            previousState = s2.copy(pinnedVisibleIds = setOf("ghost")),
        )
        assertEquals(listOf("a1", "a2", "a3", "a4"), stillFrozen.map { it.surfaceId })
    }

    @Test
    fun orderFreezerPublishesExplicitPinToggleAndFilterChangeImmediately() {
        val a1 = makeAgent("a1")
        val a2 = makeAgent("a2")
        val a3 = makeAgent("a3")

        val (_, s1) = AgentOrderFreezer.stabilize(
            agents = listOf(a1, a2, a3),
            isFrozen = false,
            pinnedSurfaceIds = emptySet(),
            filterSignature = "ALL|",
            previousState = FrozenAgentOrderState(),
        )

        // While scrolled mid-list, user explicitly pins a3 -> live order [a3, a1, a2] publishes immediately.
        val (pinnedOrder, s2) = AgentOrderFreezer.stabilize(
            agents = listOf(a3, a1, a2),
            isFrozen = true,
            pinnedSurfaceIds = setOf("a3"),
            filterSignature = "ALL|",
            previousState = s1,
        )
        assertEquals(listOf("a3", "a1", "a2"), pinnedOrder.map { it.surfaceId })

        // Search filter change also refreshes order immediately.
        val (filteredOrder, _) = AgentOrderFreezer.stabilize(
            agents = listOf(a2, a1),
            isFrozen = true,
            pinnedSurfaceIds = setOf("a3"),
            filterSignature = "ALL|foo",
            previousState = s2,
        )
        assertEquals(listOf("a2", "a1"), filteredOrder.map { it.surfaceId })
    }

    // --- 3. TerminalBuffer vertical shrink/grow scrollback retention ---

    @Test
    fun terminalBufferPreservesLinesAcrossBriefOneRowShrinkAndGrow() {
        val buf = TerminalBuffer(initialCols = 40, initialRows = 6)
        buf.feed("line-0\r\nline-1\r\nline-2\r\nline-3\r\nline-4\r\nline-5")

        // Shrink by 1 row (like a 1-row server nudge or keyboard animation step).
        buf.resize(40, 5)
        val shrunk = buf.snapshot()
        assertEquals(1, shrunk.scrollback.size)
        assertEquals("line-0", shrunk.scrollback.first().plainText())
        assertEquals("line-1", shrunk.screen[0].plainText())
        assertEquals("line-5", shrunk.screen[4].plainText())

        // Grow back to 6 rows -> line-0 is pulled back cleanly from scrollback (lossless!).
        buf.resize(40, 6)
        val restored = buf.snapshot()
        assertTrue(restored.scrollback.isEmpty())
        assertEquals("line-0", restored.screen[0].plainText())
        assertEquals("line-5", restored.screen[5].plainText())
    }

    @Test
    fun terminalBufferShrinkPreservesBottomContentWhenCursorIsAboveBottom() {
        val buf = TerminalBuffer(initialCols = 40, initialRows = 6)
        buf.feed("row-0\r\nrow-1\r\nrow-2\r\nrow-3\r\nrow-4\r\nstatus-bar")
        // Move cursor up to row 2 (1-based CSI 2;1H -> 0-based row 1) while status-bar stays at row 5.
        buf.feed("\u001B[2;1H")

        buf.resize(40, 5)
        val snap = buf.snapshot()
        assertEquals(1, snap.scrollback.size)
        assertEquals("row-0", snap.scrollback.first().plainText())
        assertEquals("status-bar", snap.screen[4].plainText())
    }
}
