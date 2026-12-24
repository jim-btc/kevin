package dev.kevin.android

import dev.kevin.android.model.SwarmBoardPost
import dev.kevin.android.model.SwarmMember
import dev.kevin.android.model.SwarmRoomSnapshot
import dev.kevin.android.ssh.SkillsDiscoveryClient
import dev.kevin.android.ui.computeSwimlaneSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V073SwimlaneAndSlashCommandsTest {

    @Test
    fun builtInSlashCommandsIncludeExitForAllAndSwitchForAgyAndOmp() {
        val claudeCmds = SkillsDiscoveryClient.builtInCommands("claude").map { it.command }
        assertTrue("/clear" in claudeCmds)
        assertTrue("/model" in claudeCmds)
        assertTrue("/exit" in claudeCmds)
        assertFalse("/switch" in claudeCmds)

        val agyCmds = SkillsDiscoveryClient.builtInCommands("antigravity").map { it.command }
        assertTrue("/exit" in agyCmds)
        assertTrue("/switch" in agyCmds)

        val ompCmds = SkillsDiscoveryClient.builtInCommands("omp").map { it.command }
        assertTrue("/exit" in ompCmds)
        assertTrue("/switch" in ompCmds)
    }

    @Test
    fun singleLaneSwimlaneReportsZeroHandoffs() {
        val singleLaneRoom = SwarmRoomSnapshot(
            brain = "/Users/dev/brain/1",
            title = "Solo Worker",
            members = listOf(SwarmMember(name = "worker-1", status = "working")),
            posts = listOf(
                SwarmBoardPost(seq = 1, agent = "worker-1", text = "Started"),
                SwarmBoardPost(seq = 2, agent = "worker-1", text = "Done"),
            ),
        )
        val summary = computeSwimlaneSummary(singleLaneRoom)
        assertEquals(1, summary.activeLanes.size)
        assertEquals(0, summary.handoffCount)
        assertEquals("0 handoffs", summary.handoffLabel)
    }

    @Test
    fun multiLaneSwimlaneCountsDistinctSpeakerHandoffsAndIgnoresKilledLanes() {
        val room = SwarmRoomSnapshot(
            brain = "/Users/dev/brain/2",
            title = "Feature Swarm",
            members = listOf(
                SwarmMember(name = "coord", status = "waiting"),
                SwarmMember(name = "worker-a", status = "working"),
                SwarmMember(name = "worker-b", status = "error", isStuck = true),
                SwarmMember(name = "old-worker", status = "killed", isKilled = true),
            ),
            posts = listOf(
                SwarmBoardPost(seq = 1, agent = "coord", text = "Assigning A"),
                SwarmBoardPost(seq = 2, agent = "worker-a", text = "Building"),
                SwarmBoardPost(seq = 3, agent = "worker-a", text = "Still building"),
                SwarmBoardPost(seq = 4, agent = "worker-b", text = "Hit error"),
                SwarmBoardPost(seq = 5, agent = "coord", text = "Fixing"),
            ),
        )
        val summary = computeSwimlaneSummary(room)
        assertEquals(3, summary.activeLanes.size)
        assertEquals(1, summary.workingCount)
        assertEquals(1, summary.blockedOrErrorCount)
        assertEquals(3, summary.handoffCount)
        assertEquals("3 handoffs", summary.handoffLabel)
    }
}
