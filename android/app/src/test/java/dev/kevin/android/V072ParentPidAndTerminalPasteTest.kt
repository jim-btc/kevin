package dev.kevin.android

import dev.kevin.android.model.AgentItem
import dev.kevin.android.model.AgentStatus
import dev.kevin.android.viewmodel.KevinViewModel
import org.junit.Assert.assertTrue
import org.junit.Test

class V072ParentPidAndTerminalPasteTest {

    @Test
    fun discoverTranscriptScriptWalksParentPidsForMcpAndToolChildren() {
        val agent = AgentItem(
            hostId = "host-1",
            hostName = "mac-dev",
            workspaceId = "ws-1",
            workspaceTitle = "Project",
            surfaceId = "surf-claude-1",
            title = "claude",
            cwd = "/Users/dev/project",
            repoName = "project",
            agentSource = "claude",
            status = AgentStatus.WORKING,
            summary = null,
            isUnread = false,
            waitingSinceMs = 1_000L,
            lastActivityMs = 2_000L,
            foregroundPid = 42420,
        )

        val script = KevinViewModel.buildDiscoverTranscriptScript(agent)
        assertTrue(script.contains("cur_pid=42420"))
        assertTrue(script.contains("ps -p \"\$cur_pid\" -o ppid="))
        assertTrue(script.contains("resolve_agy_pid \"\$cur_pid\""))
        assertTrue(script.contains("while [ \"\$hop\" -lt 6 ]"))
    }
}
