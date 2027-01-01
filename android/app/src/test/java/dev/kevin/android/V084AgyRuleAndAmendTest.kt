package dev.kevin.android

import dev.kevin.android.model.AgentItem
import dev.kevin.android.model.AgentStatus
import dev.kevin.android.model.ChoiceStyle
import dev.kevin.android.model.PromptChoice
import dev.kevin.android.model.PromptSnapshot
import dev.kevin.android.ssh.AgyProjectPermissionRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V084AgyRuleAndAmendTest {

    private val agyAgent = AgentItem(
        hostId = "host-1",
        hostName = "mac",
        surfaceId = "surface:1",
        workspaceId = "workspace:1",
        workspaceTitle = "kevin",
        title = "agy",
        cwd = "/var/empty/kevin",
        repoName = "kevin",
        status = AgentStatus.BLOCKED,
        summary = null,
        isUnread = false,
        waitingSinceMs = 0L,
        lastActivityMs = 0L,
        agentSource = "antigravity",
    )

    private val claudeAgent = agyAgent.copy(title = "claude", agentSource = "claude")

    private val sampleCmdPrompt = PromptSnapshot(
        title = "Command Approval",
        detailText = "Run command\n   ./gradlew :app:testDebugUnitTest\nRun this command?",
        isMonospacedDetail = true,
        choices = listOf(
            PromptChoice("1", "Yes", "1", ChoiceStyle.APPROVE),
            PromptChoice("2", "Yes, always allow", "2", ChoiceStyle.APPROVE_PERSISTENT),
            PromptChoice("3", "No", "3", ChoiceStyle.DECLINE),
        ),
        fingerprint = "fp-123",
    )

    @Test
    fun eligibilityMatchesAgyCommandApprovalsOnly() {
        assertTrue(AgyProjectPermissionRule.isEligibleCommandApproval(agyAgent, sampleCmdPrompt))
        assertFalse(AgyProjectPermissionRule.isEligibleCommandApproval(claudeAgent, sampleCmdPrompt))
        assertFalse(AgyProjectPermissionRule.isEligibleCommandApproval(agyAgent, sampleCmdPrompt.copy(choices = emptyList())))
        assertFalse(
            AgyProjectPermissionRule.isEligibleCommandApproval(
                agyAgent,
                sampleCmdPrompt.copy(
                    title = "Pick a color?",
                    detailText = "Which color do you prefer?",
                    choices = listOf(PromptChoice("1", "Blue", "1", ChoiceStyle.OPTION)),
                ),
            ),
        )
    }

    @Test
    fun inferCommandRulesProducesSafePrefixesAndBlocksTruncatedOrDestructiveBroadening() {
        val gradle = AgyProjectPermissionRule.inferCommandRules("JAVA_HOME=/opt/jdk ./gradlew :app:testDebugUnitTest")
        assertNotNull(gradle)
        assertEquals(listOf("command(./gradlew :app:testDebugUnitTest)"), gradle!!.primary.rules)
        assertTrue(gradle.alternatives.any { it.rules == listOf("command(./gradlew)") })

        val gitCmd = AgyProjectPermissionRule.inferCommandRules("git -C /var/empty/repo status --short")
        assertNotNull(gitCmd)
        assertEquals(listOf("command(git status)"), gitCmd!!.primary.rules)
        assertTrue(gitCmd.alternatives.any { it.rules == listOf("command(git -C /var/empty/repo status --short)") })

        val npmRun = AgyProjectPermissionRule.inferCommandRules("npm run build -- --watch")
        assertNotNull(npmRun)
        assertEquals(listOf("command(npm run build)"), npmRun!!.primary.rules)

        // Destructive commands only offer exact fallback (never broad `command(rm)`)
        val rmExact = AgyProjectPermissionRule.inferCommandRules("rm -rf build/tmp")
        assertNotNull(rmExact)
        assertTrue(rmExact!!.primary.isExactFallback)
        assertEquals(listOf("command(rm -rf build/tmp)"), rmExact.primary.rules)
        assertTrue(rmExact.alternatives.isEmpty())

        // Truncated inline script or destructive command is rejected safely
        assertNull(AgyProjectPermissionRule.inferCommandRules("python3 -c 'print(1)…'"))
        assertNull(AgyProjectPermissionRule.inferCommandRules("python3 -c 'import sys'\n⋯ (4 lines hidden)"))
    }

    @Test
    fun normalizeEditedRulesWrapsBareCommandsAndRejectsTruncationMarks() {
        val normalized = AgyProjectPermissionRule.normalizeEditedRules(
            """
            make test
            command(make test)
            write_file(android/**)
            git log --oneline…
            ⋯ (4 lines hidden)
            cargo clippy
            """.trimIndent(),
        )
        assertEquals(
            listOf("command(make test)", "write_file(android/**)", "command(cargo clippy)"),
            normalized,
        )
    }

    @Test
    fun saveScriptBuildsSafelyAndParsesOkResult() {
        val script = AgyProjectPermissionRule.buildSaveProjectRulesScript(
            cwd = "/var/empty/my project",
            rules = listOf("command(make test)", "command(git status)"),
        )
        assertNotNull(script)
        assertTrue(script!!.startsWith("python3 -c "))
        assertTrue(script.contains("permissionGrants"))

        assertNull(AgyProjectPermissionRule.buildSaveProjectRulesScript("", listOf("command(make test)")))
        assertNull(AgyProjectPermissionRule.buildSaveProjectRulesScript("/var/empty", listOf("command(foo…)")))

        assertEquals("kevin" to 2, AgyProjectPermissionRule.parseSaveResult("OK|kevin|2"))
        assertEquals("my-app" to 0, AgyProjectPermissionRule.parseSaveResult("noise\nOK|my-app|0\n"))
        assertNull(AgyProjectPermissionRule.parseSaveResult("ERR|nope"))
    }
}
