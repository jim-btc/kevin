package dev.kevin.android

import dev.kevin.android.model.ChoiceStyle
import dev.kevin.android.ssh.PromptParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V071ClaudeDialogAndWatcherTest {

    @Test
    fun parsesClaudeNetworkOutsideSandboxDialog() {
        val lines = listOf(
            "────────────────────────────────────────",
            "Network request outside of sandbox",
            "Host: api.example.com",
            "URL: https://api.example.com/v1/health",
            "Do you want to allow this request?",
            "❯ 1. Yes",
            "  2. Yes, and don't ask again for api.example.com",
            "  3. No",
        )
        val snap = PromptParser.parseLines(lines)
        assertEquals("Network Approval", snap.title)
        assertTrue(snap.isMonospacedDetail)
        assertTrue(snap.detailText.contains("Host: api.example.com"))
        assertEquals(3, snap.choices.size)
        assertEquals(ChoiceStyle.APPROVE, snap.choices[0].style)
        assertEquals(ChoiceStyle.APPROVE_PERSISTENT, snap.choices[1].style)
        assertEquals(ChoiceStyle.DECLINE, snap.choices[2].style)
        assertFalse(snap.isIdleTerminal)
    }

    @Test
    fun parsesClaudeAskTopicDialogAndStripsQuoteBars() {
        val lines = listOf(
            "────────────────────────────────────────",
            "Ask · Architecture",
            "│ Which transport should be the default for local hosts?",
            "│ Keep SSH as automatic fallback.",
            "❯ 1. Fast Edge (Noise_IK)",
            "  2. Direct SSH tunnel",
        )
        val snap = PromptParser.parseLines(lines)
        assertEquals("Ask · Architecture", snap.title)
        assertFalse(snap.detailText.contains("│"))
        assertTrue(snap.detailText.contains("Which transport should be the default"))
        assertEquals(2, snap.choices.size)
        assertFalse(snap.isIdleTerminal)
    }

    @Test
    fun suppressesBogusBlockedAlertWhenClaudeLiveComposerIsOpen() {
        val claudeLiveComposer = listOf(
            "All tests passed.",
            "────────────────────────────────────────",
            "❯ Try \"explain how Fast Edge works\"",
            "────────────────────────────────────────",
            "  Opus 4.5 · shift+tab to cycle · ? for shortcuts",
        )
        val snap = PromptParser.parseLines(claudeLiveComposer)
        assertTrue(snap.isIdleTerminal)
        assertEquals("Idle", snap.title)
        assertTrue(snap.choices.isEmpty())
    }

    @Test
    fun suppressesBogusBlockedAlertWhenAgy160ComposerHasEmbeddedCtxRule() {
        val agyLiveComposer = listOf(
            "Finished syncing upstream.",
            "╭────────────────────────────────────────╮",
            "│ >                                      │",
            "╰───────────────────────── ctx 62% ──────╯",
        )
        val snap = PromptParser.parseLines(agyLiveComposer)
        assertTrue(snap.isIdleTerminal)
        assertEquals("Idle", snap.title)
    }
}
