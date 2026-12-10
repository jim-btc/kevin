package dev.kevin.android

import dev.kevin.android.model.ActionQueueEngine
import dev.kevin.android.model.ActionQueueKind
import dev.kevin.android.model.AgentItem
import dev.kevin.android.model.AgentStatus
import dev.kevin.android.model.AgentSummary
import dev.kevin.android.model.ChoiceStyle
import dev.kevin.android.model.DismissedBlockedEntry
import dev.kevin.android.model.PromptChoice
import dev.kevin.android.model.PromptSnapshot
import dev.kevin.android.ssh.CmuxClient
import dev.kevin.android.viewmodel.CachedTranscriptPath
import dev.kevin.android.viewmodel.KevinViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V041PerfAndSyncTest {

    @Test
    fun hasEquivalentInventoryRowsIgnoresWorkingTimestampJitterAndDetectsRealChanges() {
        val base = listOf(
            sampleAgent(
                surfaceId = "surf-working",
                status = AgentStatus.WORKING,
                title = "claude",
                summary = AgentSummary("said", "Running tests", 1_000L),
                foregroundPid = 4201,
                foregroundStart = "Thu Dec 10 07:00:00 2026",
                waitingSinceMs = 1_000L,
                lastActivityMs = 1_000L,
            ),
            sampleAgent(
                surfaceId = "surf-idle",
                status = AgentStatus.IDLE,
                title = "zsh",
                summary = null,
                foregroundPid = 4202,
                foregroundStart = "Thu Dec 10 07:01:00 2026",
                waitingSinceMs = 2_000L,
                lastActivityMs = 2_000L,
            ),
        )

        // Sub-second / 1s output_at_ms tick on WORKING agent should be considered equivalent
        val workingTickOnly = listOf(
            base[0].copy(waitingSinceMs = 2_500L, lastActivityMs = 2_500L),
            base[1],
        )
        assertTrue(CmuxClient.hasEquivalentInventoryRows(base, workingTickOnly))

        // Real changes must be detected
        assertFalse(
            CmuxClient.hasEquivalentInventoryRows(
                base,
                listOf(base[0].copy(status = AgentStatus.BLOCKED), base[1]),
            ),
        )
        assertFalse(
            CmuxClient.hasEquivalentInventoryRows(
                base,
                listOf(base[0].copy(title = "claude - editing"), base[1]),
            ),
        )
        assertFalse(
            CmuxClient.hasEquivalentInventoryRows(
                base,
                listOf(base[0].copy(summary = AgentSummary("said", "Editing Main.kt", 3_000L)), base[1]),
            ),
        )
        assertFalse(
            CmuxClient.hasEquivalentInventoryRows(
                base,
                listOf(base[0].copy(foregroundPid = 9999), base[1]),
            ),
        )
        assertFalse(
            CmuxClient.hasEquivalentInventoryRows(
                base,
                listOf(base[0].copy(foregroundStart = "Thu Dec 10 07:05:00 2026"), base[1]),
            ),
        )
        assertFalse(
            CmuxClient.hasEquivalentInventoryRows(
                base,
                listOf(base[0].copy(isUnread = true), base[1]),
            ),
        )
        assertFalse(
            CmuxClient.hasEquivalentInventoryRows(
                base,
                listOf(base[0].copy(isPinned = true), base[1]),
            ),
        )
        // Non-WORKING timestamp change is preserved
        assertFalse(
            CmuxClient.hasEquivalentInventoryRows(
                base,
                listOf(base[0], base[1].copy(lastActivityMs = 9_999L)),
            ),
        )
        // Reordered rows are not equivalent
        assertFalse(CmuxClient.hasEquivalentInventoryRows(base, base.reversed()))
    }

    @Test
    fun smartBlockedPromptDismissHidesSameFingerprintAndAutoResurfaces() {
        val blockedAgent = sampleAgent(
            surfaceId = "surf-1",
            status = AgentStatus.BLOCKED,
            summary = AgentSummary("ask", "Run gradle test?", 5_000L),
        )
        val unreadDoneAgent = sampleAgent(
            surfaceId = "surf-2",
            status = AgentStatus.DONE,
            isUnread = true,
            lastActivityMs = 6_000L,
        )
        val promptA = samplePrompt("fp-A", "Run gradle test?")
        val promptB = samplePrompt("fp-B", "Push branch to remote?")
        val dismissed = mapOf(
            "surf-1" to DismissedBlockedEntry(fingerprint = "fp-A", dismissedAtMs = 5_500L),
        )

        // 1. Same fingerprint is hidden from ActionQueue while agent remains BLOCKED
        assertTrue(
            ActionQueueEngine.isBlockedDismissed(
                surfaceId = "surf-1",
                status = AgentStatus.BLOCKED,
                prompt = promptA,
                dismissedBlocked = dismissed,
            ),
        )
        val hiddenQueue = ActionQueueEngine.buildQueue(
            agents = listOf(blockedAgent, unreadDoneAgent),
            promptsBySurface = mapOf("surf-1" to promptA),
            dismissedBlocked = dismissed,
        )
        assertEquals(listOf("surf-2"), hiddenQueue.map { it.agent.surfaceId })
        assertEquals(AgentStatus.BLOCKED, blockedAgent.status)

        // 2. If prompt hasn't arrived yet (null), dismissed entry still stays hidden
        val hiddenBeforeEnrich = ActionQueueEngine.buildQueue(
            agents = listOf(blockedAgent),
            promptsBySurface = emptyMap(),
            dismissedBlocked = dismissed,
        )
        assertTrue(hiddenBeforeEnrich.isEmpty())

        // 3. New prompt fingerprint auto-resurfaces immediately even while still BLOCKED
        assertFalse(
            ActionQueueEngine.isBlockedDismissed(
                surfaceId = "surf-1",
                status = AgentStatus.BLOCKED,
                prompt = promptB,
                dismissedBlocked = dismissed,
            ),
        )
        val resurfacedOnNewPrompt = ActionQueueEngine.buildQueue(
            agents = listOf(blockedAgent, unreadDoneAgent),
            promptsBySurface = mapOf("surf-1" to promptB),
            dismissedBlocked = dismissed,
        )
        assertEquals(listOf("surf-1", "surf-2"), resurfacedOnNewPrompt.map { it.agent.surfaceId })
        assertEquals(ActionQueueKind.BLOCKED, resurfacedOnNewPrompt[0].kind)

        // 4. Leaving BLOCKED clears dismissal so the next time it blocks, it surfaces
        val workingAgent = blockedAgent.copy(status = AgentStatus.WORKING)
        val prunedAfterWorking = ActionQueueEngine.pruneDismissedBlocked(dismissed, listOf(workingAgent))
        assertTrue(prunedAfterWorking.isEmpty())

        val reblockedQueue = ActionQueueEngine.buildQueue(
            agents = listOf(blockedAgent),
            promptsBySurface = mapOf("surf-1" to promptA),
            dismissedBlocked = prunedAfterWorking,
        )
        assertEquals(listOf("surf-1"), reblockedQueue.map { it.agent.surfaceId })
    }

    @Test
    fun transcriptCacheKeyInvalidatesWhenForegroundPidOrStartChanges() {
        val agent = sampleAgent(
            surfaceId = "surf-chat",
            status = AgentStatus.IDLE,
            foregroundPid = 12345,
            foregroundStart = "Thu Dec 10 07:10:00 2026",
        )
        val key = KevinViewModel.transcriptCacheKey(agent)
        val cache = mapOf(
            "surf-chat" to CachedTranscriptPath(
                key = key,
                path = "/tmp/sessions/session-1.jsonl",
            ),
        )

        // Same surfaceId, pid, and foregroundStart -> cache hit
        assertEquals(
            "/tmp/sessions/session-1.jsonl",
            KevinViewModel.resolveCachedTranscriptPath(cache, agent),
        )

        // PID changed (restarted inside same pane) -> invalidated
        val restartedPid = agent.copy(foregroundPid = 22345)
        assertNotEquals(key, KevinViewModel.transcriptCacheKey(restartedPid))
        assertNull(KevinViewModel.resolveCachedTranscriptPath(cache, restartedPid))

        // Same PID reused with new start time -> invalidated
        val reusedPidNewStart = agent.copy(foregroundStart = "Thu Dec 10 08:15:00 2026")
        assertNotEquals(key, KevinViewModel.transcriptCacheKey(reusedPidNewStart))
        assertNull(KevinViewModel.resolveCachedTranscriptPath(cache, reusedPidNewStart))
    }

    private fun samplePrompt(fingerprint: String, detail: String) = PromptSnapshot(
        title = "Command Approval",
        detailText = detail,
        isMonospacedDetail = true,
        choices = listOf(
            PromptChoice("opt-1", "Yes", "1", ChoiceStyle.APPROVE),
            PromptChoice("opt-2", "No", "2", ChoiceStyle.DECLINE),
        ),
        fingerprint = fingerprint,
    )

    private fun sampleAgent(
        surfaceId: String,
        status: AgentStatus,
        title: String = "claude",
        summary: AgentSummary? = null,
        isUnread: Boolean = false,
        foregroundPid: Int? = 1001,
        foregroundStart: String? = "Thu Dec 10 07:00:00 2026",
        waitingSinceMs: Long = 1_000L,
        lastActivityMs: Long = 1_000L,
    ): AgentItem = AgentItem(
        hostId = "host-1",
        hostName = "dev-mac.local",
        workspaceId = "ws-1",
        workspaceTitle = "Workspace",
        surfaceId = surfaceId,
        title = title,
        cwd = "/Users/dev/git/kevin",
        repoName = "kevin",
        agentSource = "claude",
        status = status,
        summary = summary,
        isUnread = isUnread,
        waitingSinceMs = waitingSinceMs,
        lastActivityMs = lastActivityMs,
        foregroundPid = foregroundPid,
        foregroundStart = foregroundStart,
    )
}
