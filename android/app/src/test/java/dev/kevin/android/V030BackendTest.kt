package dev.kevin.android

import dev.kevin.android.data.HostStore
import dev.kevin.android.model.SwarmRoomSnapshot
import dev.kevin.android.ssh.CmuxClient
import dev.kevin.android.ssh.HostKeyChallenge
import dev.kevin.android.ssh.SkillsDiscoveryClient
import dev.kevin.android.ssh.SshSessionManager
import dev.kevin.android.ssh.SwarmCliClient
import dev.kevin.android.ssh.TofuDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Base64

class V030BackendTest {

    @Test
    fun sshFingerprintFormatsSha256WithoutPaddingAndParsesKeyType() {
        val keyType = "ssh-ed25519"
        val keyTypeBytes = keyType.toByteArray(Charsets.US_ASCII)
        val rawPub = ByteArray(32) { idx -> (idx * 7 + 3).toByte() }
        val wire = ByteArrayOutputStream().apply {
            write(0); write(0); write(0); write(keyTypeBytes.size)
            write(keyTypeBytes)
            write(0); write(0); write(0); write(rawPub.size)
            write(rawPub)
        }.toByteArray()

        val expectedDigest = MessageDigest.getInstance("SHA-256").digest(wire)
        val expected = "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(expectedDigest)

        val actual = SshSessionManager.formatSha256Fingerprint(wire)
        assertEquals(expected, actual)
        assertTrue(actual.startsWith("SHA256:"))
        assertFalse(actual.endsWith("="))
        assertEquals("ssh-ed25519", SshSessionManager.parseSshKeyType(wire))
        assertEquals("unknown", SshSessionManager.parseSshKeyType(byteArrayOf(1, 2)))
    }

    @Test
    fun tofuAcceptsMatchingKeySilentlyWithoutPrompt() {
        var challenged = false
        val fp = "SHA256:abcdef1234567890"
        val decision = SshSessionManager.evaluateTofuHostKey(
            host = "dev-mac.local",
            port = 22,
            keyType = "ssh-ed25519",
            fingerprint = fp,
            knownFingerprint = fp,
            onChallenge = {
                challenged = true
                false
            },
        )
        assertFalse(challenged)
        assertEquals(TofuDecision.Accept(fp), decision)
    }

    @Test
    fun tofuPromptsOnFirstConnectAndRespectsDecision() {
        val fp = "SHA256:firstKeyHash"
        var seenChallenge: HostKeyChallenge? = null

        val accepted = SshSessionManager.evaluateTofuHostKey(
            host = "dev-mac.local",
            port = 2222,
            keyType = "ssh-ed25519",
            fingerprint = fp,
            knownFingerprint = null,
            onChallenge = { ch ->
                seenChallenge = ch
                true
            },
        )
        assertEquals(TofuDecision.Accept(fp), accepted)
        assertNull(seenChallenge?.previousFingerprint)
        assertEquals(2222, seenChallenge?.port)

        val rejected = SshSessionManager.evaluateTofuHostKey(
            host = "dev-mac.local",
            port = 2222,
            keyType = "ssh-ed25519",
            fingerprint = fp,
            knownFingerprint = null,
            onChallenge = { false },
        )
        assertTrue(rejected is TofuDecision.Reject)
    }

    @Test
    fun tofuDetectsChangedKeyAndRejectsLegacyMismatch() {
        val oldFp = "SHA256:oldFingerprint"
        val newFp = "SHA256:newFingerprint"

        val legacyReject = SshSessionManager.evaluateTofuHostKey(
            host = "dev-mac.local",
            port = 22,
            keyType = "ssh-ed25519",
            fingerprint = newFp,
            knownFingerprint = oldFp,
            onChallenge = null,
        )
        assertTrue(legacyReject is TofuDecision.Reject)
        assertEquals(oldFp, (legacyReject as TofuDecision.Reject).challenge.previousFingerprint)

        val legacyFirstConnect = SshSessionManager.evaluateTofuHostKey(
            host = "dev-mac.local",
            port = 22,
            keyType = "ssh-ed25519",
            fingerprint = newFp,
            knownFingerprint = null,
            onChallenge = null,
        )
        assertEquals(TofuDecision.Accept(newFp), legacyFirstConnect)

        var challengeSeen: HostKeyChallenge? = null
        val userAcceptedChange = SshSessionManager.evaluateTofuHostKey(
            host = "dev-mac.local",
            port = 22,
            keyType = "ssh-ed25519",
            fingerprint = newFp,
            knownFingerprint = oldFp,
            onChallenge = { ch ->
                challengeSeen = ch
                true
            },
        )
        assertEquals(oldFp, challengeSeen?.previousFingerprint)
        assertEquals(newFp, challengeSeen?.sha256Fingerprint)
        assertEquals(TofuDecision.Accept(newFp), userAcceptedChange)
    }

    @Test
    fun hostKeyIdAndUploadSanitizationAreNormalized() {
        assertEquals("dev-mac.local:22", HostStore.hostKeyId(" DEV-MAC.Local ", 22))
        assertEquals("screenshot_1_.png", SshSessionManager.sanitizeUploadFileName("../../screenshot(1).png"))
        assertEquals("upload.bin", SshSessionManager.sanitizeUploadFileName("..."))
        assertEquals(
            "mkdir -p /tmp/kevin-uploads && base64 -d > '/tmp/kevin-uploads/photo.jpg'",
            SshSessionManager.buildUploadFileCommand("/tmp/kevin-uploads/photo.jpg"),
        )
    }

    @Test
    fun skillsDiscoveryParsesFrontmatterMultilineAndBodyFallback() {
        val stdout = """
            ===SKILL===
            PATH:/Users/dev/.agents/skills/stop-slop/SKILL.md
            KIND:skill
            ---
            name: stop-slop
            description: >
              Remove AI writing patterns from prose
              cleanly.
            ---
            # Stop Slop
            ===END===
            ===SKILL===
            PATH:/Users/dev/.claude/commands/ship-it.md
            KIND:command
            # Ship It Now
            Run tests and tag release.
            ===END===
            ===SKILL===
            PATH:/Users/dev/project/.claude/commands/review-pr.md
            KIND:command
            ---
            description: "Review open pull request diff"
            ---
            Body text ignored when description exists.
            ===END===
        """.trimIndent()

        val items = SkillsDiscoveryClient.parseSkillOutput(stdout)
        assertEquals(3, items.size)

        assertEquals("/review-pr", items[0].command)
        assertEquals("Review open pull request diff", items[0].description)
        assertEquals("skill", items[0].source)

        assertEquals("/ship-it", items[1].command)
        assertEquals("Ship It Now", items[1].description)

        assertEquals("/stop-slop", items[2].command)
        assertEquals("Remove AI writing patterns from prose cleanly.", items[2].description)
    }

    @Test
    fun builtInCommandsContainCoreSlashCommandsAndAgyExtras() {
        val defaultCmds = SkillsDiscoveryClient.builtInCommands("claude").map { it.command }.toSet()
        listOf("/compact", "/clear", "/help", "/model", "/status", "/rename", "/review", "/plan", "/usage")
            .forEach { expected ->
                assertTrue("Missing $expected", expected in defaultCmds)
            }

        val agyCmds = SkillsDiscoveryClient.builtInCommands("agy").map { it.command }.toSet()
        assertTrue("/goal" in agyCmds)
        assertTrue("/grill-me" in agyCmds)

        val discoverCmd = SkillsDiscoveryClient.buildDiscoveryCommand("/Users/dev/repo")
        assertTrue(discoverCmd.contains("\"\$HOME/.agents/skills/\""))
        assertTrue(discoverCmd.contains("\"\$HOME/.claude/commands/\""))
        assertTrue(discoverCmd.contains("CWD_DIR='/Users/dev/repo'"))
    }

    @Test
    fun swarmCliSendAndLogsFormatCommandsSafely() {
        val room = SwarmRoomSnapshot(
            sourceKind = "swarm_cli",
            redisUrl = "redis://127.0.0.1:6381/0",
            keyPrefix = "alpha",
            roomId = "sprint-1",
        )

        val broadcastCmd = SwarmCliClient.buildSendMessageCommand(
            room = room,
            targetAgent = null,
            fromName = "phone",
        )!!
        assertTrue(broadcastCmd.contains("SWARM_REDIS_URL='redis://127.0.0.1:6381/0'"))
        assertTrue(broadcastCmd.contains("SWARM_KEY_PREFIX='alpha'"))
        assertTrue(broadcastCmd.contains("--room='sprint-1' send --from='phone' -"))
        assertFalse(broadcastCmd.contains("--to="))

        val targetedCmd = SwarmCliClient.buildSendMessageCommand(
            room = room,
            targetAgent = "@backend-worker",
            fromName = "phone",
        )!!
        assertTrue(targetedCmd.contains("--from='phone' --to='@backend-worker' -"))

        val logsCmd = SwarmCliClient.buildFetchWorkerLogsCommand(
            room = room,
            agentName = "@backend-worker",
            lines = 50,
        )!!
        assertTrue(logsCmd.contains("--room='sprint-1' logs -n 50 'backend-worker' 2>&1"))
    }

    @Test
    fun stopAgentSelectsProgramAwareInterruptKeys() {
        assertEquals(listOf("escape", "escape"), CmuxClient.stopKeysForAgent("claude"))
        assertEquals(listOf("escape", "escape"), CmuxClient.stopKeysForAgent("Claude Code"))
        assertEquals(listOf("escape", "escape"), CmuxClient.stopKeysForAgent("agy"))
        assertEquals(listOf("escape", "escape"), CmuxClient.stopKeysForAgent("antigravity"))
        assertEquals(listOf("ctrl-c"), CmuxClient.stopKeysForAgent("codex"))
        assertEquals(listOf("ctrl-c"), CmuxClient.stopKeysForAgent("zsh"))
        assertEquals(listOf("ctrl-c"), CmuxClient.stopKeysForAgent(null))
    }
}
