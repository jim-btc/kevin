package dev.kevin.android

import dev.kevin.android.model.AgentFilterMode
import dev.kevin.android.model.AgentItem
import dev.kevin.android.model.AgentSearchFilter
import dev.kevin.android.model.AgentStatus
import dev.kevin.android.model.AgentSummary
import dev.kevin.android.ssh.CmuxClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for v0.7.7 upstream sync (`4f89152`):
 * - 6s Chat send reconnect wait budget
 * - Agents search matches across all agents regardless of active filter pill
 */
class V077UpstreamSyncTest {

    private fun makeAgent(
        id: String,
        title: String,
        status: AgentStatus,
        unread: Boolean = false,
        summary: String? = null,
    ): AgentItem = AgentItem(
        hostId = "host-1",
        hostName = "Mac",
        workspaceId = "ws-1",
        workspaceTitle = title,
        surfaceId = id,
        title = title,
        cwd = "/tmp/$id",
        repoName = id,
        agentSource = "agy",
        status = status,
        summary = summary?.let { AgentSummary(text = it, kind = "summary", atMs = 1_000L) },
        isUnread = unread,
        waitingSinceMs = 1_000L,
        lastActivityMs = 1_000L,
    )

    @Test
    fun chatSendReconnectWaitBudgetIsSixSeconds() {
        assertEquals(6_000L, CmuxClient.CHAT_SEND_RECONNECT_WAIT_MS)
    }

    @Test
    fun searchQueryFindsMatchingAgentsAcrossAllFilterModes() {
        val agents = listOf(
            makeAgent("s1", "Backend Worker", AgentStatus.WORKING, unread = false),
            makeAgent("s2", "Billing Audit", AgentStatus.IDLE, unread = false, summary = "Invoice check"),
            makeAgent("s3", "Blocked Runner", AgentStatus.BLOCKED, unread = true),
        )

        // With empty query, filter mode applies strictly.
        assertEquals(listOf("s1"), AgentSearchFilter.filter(agents, "", AgentFilterMode.WORKING).map { it.surfaceId })
        assertEquals(listOf("s3"), AgentSearchFilter.filter(agents, "", AgentFilterMode.NEEDS_YOU).map { it.surfaceId })
        assertEquals(listOf("s3"), AgentSearchFilter.filter(agents, "", AgentFilterMode.UNREAD).map { it.surfaceId })

        // With non-empty query, matches across all agents even if WORKING / NEEDS_YOU / UNREAD is selected.
        assertEquals(listOf("s2"), AgentSearchFilter.filter(agents, "billing", AgentFilterMode.WORKING).map { it.surfaceId })
        assertEquals(listOf("s2"), AgentSearchFilter.filter(agents, "invoice", AgentFilterMode.NEEDS_YOU).map { it.surfaceId })
        assertEquals(listOf("s1"), AgentSearchFilter.filter(agents, "backend", AgentFilterMode.UNREAD).map { it.surfaceId })
        assertTrue(AgentSearchFilter.filter(agents, "nonexistent", AgentFilterMode.WORKING).isEmpty())
    }
}
