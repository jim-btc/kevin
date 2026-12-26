package dev.kevin.android

import dev.kevin.android.model.AgentItem
import dev.kevin.android.model.AgentStatus
import dev.kevin.android.model.ChoiceStyle
import dev.kevin.android.model.PromptChoice
import dev.kevin.android.model.SwarmBoardPost
import dev.kevin.android.model.SwarmMember
import dev.kevin.android.model.SwarmMemberFailure
import dev.kevin.android.model.SwarmRoomSnapshot
import dev.kevin.android.ssh.AgyProjectWrapperInstaller
import dev.kevin.android.ssh.CmuxClient
import dev.kevin.android.ui.SwimlaneFilter
import dev.kevin.android.ui.computeSnappedSwimlaneAxis
import dev.kevin.android.ui.computeSwimlaneTimeline
import dev.kevin.android.ui.filterSwimlaneMembers
import dev.kevin.android.ui.formatCompactDuration
import dev.kevin.android.viewmodel.KevinViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for v0.7.5 upstream sync upgrades:
 * - Sliver viewport guard (`< 10x2`) in CmuxClient (cc6b4b7)
 * - Bounded host-side lsof filtering past >1,024 open FDs (19d60cc)
 * - Snapped Swimlane time axis intervals, filters, and worker bar extraction (91b8fff)
 * - First-time `agy-project-flag` wrapper inspection & atomic installer (4d71116)
 */
class V075UpstreamSyncTest {

    private fun makeAgent(
        id: String = "s1",
        agentSource: String? = "agy",
        title: String = "agy",
        pid: Int? = 4242,
    ): AgentItem = AgentItem(
        hostId = "host-1",
        hostName = "Mac",
        workspaceId = "ws-1",
        workspaceTitle = "Workspace",
        surfaceId = id,
        title = title,
        cwd = "/tmp/project",
        repoName = "project",
        agentSource = agentSource,
        status = AgentStatus.WORKING,
        summary = null,
        isUnread = false,
        waitingSinceMs = 1_000L,
        lastActivityMs = 1_000L,
        foregroundPid = pid,
    )

    // --- 1. CmuxClient sliver viewport guard ---

    @Test
    fun sliverViewportGuardRejectsTinyOrSingleRowDimensions() {
        assertTrue(CmuxClient.isSliverViewport(81, 1))
        assertTrue(CmuxClient.isSliverViewport(9, 24))
        assertTrue(CmuxClient.isSliverViewport(0, 0))
        assertFalse(CmuxClient.isSliverViewport(10, 2))
        assertFalse(CmuxClient.isSliverViewport(80, 24))
    }

    // --- 2. Host-side filtered lsof past >1,024 open FDs ---

    @Test
    fun discoverTranscriptScriptUsesFilteredBoundedLsof() {
        val script = KevinViewModel.buildDiscoverTranscriptScript(makeAgent(pid = 9999))
        assertTrue(script.contains("lsof -nP -Fn -p"))
        assertTrue(script.contains("presence|conversations"))
        assertTrue(script.contains("brains < 16"))
    }

    // --- 3. Swimlane snapped time axis, duration formatting, and status filters ---

    @Test
    fun snappedSwimlaneAxisChoosesHumanReadableIntervals() {
        val shortAxis = computeSnappedSwimlaneAxis(42L)
        assertEquals(15L, shortAxis.tickStepSeconds)
        assertEquals(listOf("0s", "15s", "30s", "45s"), shortAxis.formattedTicks)

        val medAxis = computeSnappedSwimlaneAxis(720L)
        assertEquals(300L, medAxis.tickStepSeconds)
        assertEquals(listOf("0s", "5m", "10m", "15m"), medAxis.formattedTicks)

        val longAxis = computeSnappedSwimlaneAxis(5_400L)
        assertEquals(1800L, longAxis.tickStepSeconds)
        assertEquals(listOf("0s", "30m", "1h", "1h 30m"), longAxis.formattedTicks)
    }

    @Test
    fun formatCompactDurationFormatsSecondsMinutesHours() {
        assertEquals("0s", formatCompactDuration(0L))
        assertEquals("45s", formatCompactDuration(45L))
        assertEquals("2m", formatCompactDuration(120L))
        assertEquals("2m 15s", formatCompactDuration(135L))
        assertEquals("1h", formatCompactDuration(3600L))
        assertEquals("1h 15m", formatCompactDuration(4500L))
    }

    @Test
    fun swimlaneFilterPartitionsActiveDoneAndFailedWorkers() {
        val active = SwarmMember(name = "builder", status = "working")
        val done = SwarmMember(name = "reviewer", status = "waiting", verified = true)
        val failed = SwarmMember(
            name = "tester",
            status = "error",
            failure = SwarmMemberFailure(kind = "error", detail = "Exit 1"),
        )
        val stuck = SwarmMember(name = "stuck-worker", status = "working", isStuck = true)
        val all = listOf(active, done, failed, stuck)

        assertEquals(4, filterSwimlaneMembers(all, SwimlaneFilter.ALL).size)
        assertEquals(listOf("builder"), filterSwimlaneMembers(all, SwimlaneFilter.ACTIVE).map { it.name })
        assertEquals(listOf("reviewer"), filterSwimlaneMembers(all, SwimlaneFilter.DONE).map { it.name })
        assertEquals(listOf("tester", "stuck-worker"), filterSwimlaneMembers(all, SwimlaneFilter.FAILED).map { it.name })
    }

    @Test
    fun computeSwimlaneTimelinePreservesRealWorkerNamesAndLatestPosts() {
        val room = SwarmRoomSnapshot(
            brain = "brain-1",
            title = "Release Swarm",
            members = listOf(
                SwarmMember(name = "hydrogen-1", role = "worker", status = "working", steps = 5),
                SwarmMember(name = "auditor", role = "worker", status = "waiting", steps = 3),
            ),
            posts = listOf(
                SwarmBoardPost(seq = 1, agent = "hydrogen-1", text = "Building APK", time = "2026-12-26T10:00:00Z"),
                SwarmBoardPost(seq = 2, agent = "auditor", text = "Diff clean", time = "2026-12-26T10:02:00Z"),
            ),
        )
        val (axis, bars) = computeSwimlaneTimeline(room, room.members, nowMs = 1_798_279_440_000L)
        assertTrue(axis.ticks.size >= 3)
        assertEquals(listOf("hydrogen-1", "auditor"), bars.map { it.displayName })
        assertEquals("Building APK", bars[0].latestPostText)
        assertEquals("Diff clean", bars[1].latestPostText)
    }

    // --- 4. AgyProjectWrapperInstaller ---

    @Test
    fun wrapperInstallerParsesStatusAndPreservesCustomDefinitions() {
        val output = """
            SCRIPT=0
            SHIM=0
            ACTION=zsh|INSTALL|~/.zshrc
            ACTION=bash|SKIPPED_CUSTOM|~/.bashrc
        """.trimIndent()
        val status = AgyProjectWrapperInstaller.parseInspectOutput(output)

        assertFalse(status.isInstalled)
        assertTrue(status.canInstallAnything)
        assertEquals(listOf("~/.local/bin/agy-project-flag", "~/.zshrc"), status.plannedDisplayPaths)
        assertEquals(listOf("~/.bashrc"), status.skippedCustomDisplayPaths)

        val installScript = AgyProjectWrapperInstaller.buildInstallWrapperScript(status)
        assertTrue(installScript.contains("chmod 0755"))
        assertTrue(installScript.contains("mv -f"))
        assertTrue(installScript.contains("\$HOME/.zshrc"))
        assertFalse(installScript.contains("\$HOME/.bashrc"))
    }

    @Test
    fun wrapperInstallerDetectsAgyPersistentProjectChoiceOnly() {
        val agyAgent = makeAgent(agentSource = "agy")
        val claudeAgent = makeAgent(agentSource = "claude", title = "claude")
        val persistProject = PromptChoice(
            id = "2",
            label = "Always allow for kevin (Persist to kevin)",
            key = "2",
            style = ChoiceStyle.APPROVE_PERSISTENT,
        )
        val persistGlobal = PromptChoice(
            id = "3",
            label = "Always allow (Persist to settings.json)",
            key = "3",
            style = ChoiceStyle.APPROVE_PERSISTENT,
        )
        val once = PromptChoice(
            id = "1",
            label = "Allow once",
            key = "1",
            style = ChoiceStyle.APPROVE,
        )

        assertTrue(AgyProjectWrapperInstaller.isAgyPersistentProjectChoice(agyAgent, persistProject))
        assertFalse(AgyProjectWrapperInstaller.isAgyPersistentProjectChoice(agyAgent, persistGlobal))
        assertFalse(AgyProjectWrapperInstaller.isAgyPersistentProjectChoice(agyAgent, once))
        assertFalse(AgyProjectWrapperInstaller.isAgyPersistentProjectChoice(claudeAgent, persistProject))
    }
}
