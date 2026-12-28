package dev.kevin.android

import dev.kevin.android.data.HostStore
import dev.kevin.android.model.AgentFilterMode
import dev.kevin.android.model.AgentItem
import dev.kevin.android.model.AgentSearchFilter
import dev.kevin.android.model.AgentStatus
import dev.kevin.android.model.AgentSummary
import dev.kevin.android.ssh.GitDiffClient
import dev.kevin.android.ssh.RepoDiffstat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V040PolishLogicTest {

    @Test
    fun parseBatchDiffstatsParsesMultipleReposIgnoresBinaryAndExcludesClean() {
        val stdout = """
            ===CWD:/Users/dev/repos/kevin===
            FILES:3
            12	4	android/app/Main.kt
            -	-	android/app/src/main/res/drawable/logo.png
            8	1	README.md
            ===CWD:/Users/dev/repos/clean-repo===
            FILES:0
            ===CWD:/Users/dev/repos/untracked-only===
            FILES:2
            ===CWD:/Users/dev/repos/binary-only===
            FILES:1
            -	-	assets/demo.mp4
        """.trimIndent()

        val parsed = GitDiffClient.parseBatchDiffstats(stdout)

        assertEquals(3, parsed.size)

        val kevin = parsed["/Users/dev/repos/kevin"]!!
        assertEquals(RepoDiffstat("/Users/dev/repos/kevin", additions = 20, deletions = 5, changedFiles = 3), kevin)
        assertTrue(kevin.hasChanges)

        assertNull(parsed["/Users/dev/repos/clean-repo"])

        val untracked = parsed["/Users/dev/repos/untracked-only"]!!
        assertEquals(RepoDiffstat("/Users/dev/repos/untracked-only", additions = 0, deletions = 0, changedFiles = 2), untracked)
        assertTrue(untracked.hasChanges)

        val binaryOnly = parsed["/Users/dev/repos/binary-only"]!!
        assertEquals(RepoDiffstat("/Users/dev/repos/binary-only", additions = 0, deletions = 0, changedFiles = 1), binaryOnly)
        assertTrue(binaryOnly.hasChanges)

        assertFalse(RepoDiffstat("/Users/dev/repos/clean-repo", 0, 0, 0).hasChanges)
        assertTrue(GitDiffClient.parseBatchDiffstats("").isEmpty())
    }

    @Test
    fun agentSearchFilterSupportsModesMultiTokenCustomTitlesAndCounts() {
        val agents = listOf(
            sampleAgent(
                surfaceId = "surf-1",
                title = "claude",
                workspaceTitle = "Backend API",
                groupName = "Work",
                repoName = "kevin",
                cwd = "/Users/dev/git/kevin",
                agentSource = "claude",
                status = AgentStatus.BLOCKED,
                summary = AgentSummary(kind = "ask", text = "Approve gradle build?", atMs = 1000L),
                isUnread = true,
            ),
            sampleAgent(
                surfaceId = "surf-2",
                title = "codex",
                workspaceTitle = "UI Polish",
                groupName = "Design",
                repoName = "notes-app",
                cwd = "/Users/dev/git/notes-app",
                agentSource = "codex",
                status = AgentStatus.ERROR,
                summary = AgentSummary(kind = "error", text = "Rate limit reached", atMs = 2000L),
                isUnread = false,
            ),
            sampleAgent(
                surfaceId = "surf-3",
                title = "Refactor parser",
                workspaceTitle = "Compiler",
                groupName = "Work",
                repoName = "parser-core",
                cwd = "/Users/dev/git/parser-core",
                agentSource = "agy",
                status = AgentStatus.WORKING,
                summary = AgentSummary(kind = "said", text = "Running unit tests", atMs = 3000L),
                isUnread = true,
            ),
            sampleAgent(
                surfaceId = "surf-4",
                title = "zsh",
                workspaceTitle = "Shell",
                groupName = null,
                repoName = null,
                cwd = "/Users/dev/tmp",
                agentSource = null,
                status = AgentStatus.IDLE,
                summary = null,
                isUnread = false,
            ),
        )

        val counts = AgentSearchFilter.countByMode(agents)
        assertEquals(4, counts[AgentFilterMode.ALL])
        assertEquals(2, counts[AgentFilterMode.NEEDS_YOU])
        assertEquals(1, counts[AgentFilterMode.WORKING])
        assertEquals(2, counts[AgentFilterMode.UNREAD])

        assertEquals(
            listOf("surf-1", "surf-2", "surf-3", "surf-4"),
            AgentSearchFilter.filter(agents, "   ", AgentFilterMode.ALL).map { it.surfaceId },
        )
        assertEquals(
            listOf("surf-1", "surf-2"),
            AgentSearchFilter.filter(agents, "", AgentFilterMode.NEEDS_YOU).map { it.surfaceId },
        )
        assertEquals(
            listOf("surf-3"),
            AgentSearchFilter.filter(agents, "", AgentFilterMode.WORKING).map { it.surfaceId },
        )
        assertEquals(
            listOf("surf-1", "surf-3"),
            AgentSearchFilter.filter(agents, "", AgentFilterMode.UNREAD).map { it.surfaceId },
        )

        // Multi-token search across agentSource + summary + groupName
        assertEquals(
            listOf("surf-1"),
            AgentSearchFilter.filter(agents, "CLAUDE gradle work", AgentFilterMode.ALL).map { it.surfaceId },
        )
        // Custom title override match
        val customTitles = mapOf("surf-4" to "Release Deploy Box")
        assertEquals(
            listOf("surf-4"),
            AgentSearchFilter.filter(agents, "deploy tmp", AgentFilterMode.ALL, customTitles).map { it.surfaceId },
        )
        // Search query searches across all agents regardless of active filter pill (upstream 4f89152)
        assertEquals(
            listOf("surf-2"),
            AgentSearchFilter.filter(agents, "rate", AgentFilterMode.WORKING).map { it.surfaceId },
        )
    }

    @Test
    fun defaultSnippetsAreNonEmptyAndHaveUniqueIds() {
        val defaults = HostStore.DEFAULT_SNIPPETS
        assertTrue(defaults.isNotEmpty())
        assertEquals(5, defaults.size)
        val ids = defaults.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        defaults.forEach { snippet ->
            assertTrue(snippet.id.isNotBlank())
            assertTrue(snippet.title.isNotBlank())
            assertTrue(snippet.body.isNotBlank())
            assertTrue(snippet.category.isNotBlank())
        }
    }

    private fun sampleAgent(
        surfaceId: String,
        title: String,
        workspaceTitle: String,
        groupName: String?,
        repoName: String?,
        cwd: String,
        agentSource: String?,
        status: AgentStatus,
        summary: AgentSummary?,
        isUnread: Boolean,
    ): AgentItem = AgentItem(
        hostId = "host-1",
        hostName = "dev-mac.local",
        workspaceId = "ws-$surfaceId",
        workspaceTitle = workspaceTitle,
        groupName = groupName,
        surfaceId = surfaceId,
        title = title,
        cwd = cwd,
        repoName = repoName,
        agentSource = agentSource,
        status = status,
        summary = summary,
        isUnread = isUnread,
        waitingSinceMs = 0L,
        lastActivityMs = 1000L,
    )
}
