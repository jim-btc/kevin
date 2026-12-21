package dev.kevin.android

import dev.kevin.android.coordinator.KevCoordinatorEngine
import dev.kevin.android.coordinator.KevSpeechSanitizer
import dev.kevin.android.coordinator.KevSpokenGateIntent
import dev.kevin.android.coordinator.KevWorldSnapshot
import dev.kevin.android.model.CmuxGrid
import dev.kevin.android.model.CmuxSpan
import dev.kevin.android.ui.TerminalLinkResolver
import dev.kevin.android.viewmodel.KevinViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V070SyncAndKevWave2Test {

    @Test
    fun terminalLinkResolverDoesNotJoinFollowingBulletsOrParentheticalLines() {
        val lines = listOf(
            "  https://github.com/example/repo/pull/1234567890123456789012345678901234567890",
            "  • next bullet item",
            "  https://github.com/example/repo/pull/9876543210987654321098765432109876543210",
            "  (feat/branch -> main)",
            "  [draft]",
            "  {meta}",
        )
        val links = TerminalLinkResolver.findLinks(lines, gridColumns = 84)
        assertEquals(
            listOf(
                "https://github.com/example/repo/pull/1234567890123456789012345678901234567890",
                "https://github.com/example/repo/pull/9876543210987654321098765432109876543210",
            ),
            links.map { it.url },
        )
    }

    @Test
    fun recognizesAgy160ComposerBottomRuleWithEmbeddedContextIndicator() {
        assertTrue(KevinViewModel.isComposerBottomRule("──────────────────────── ctx 87% ──"))
        assertTrue(KevinViewModel.isComposerBottomRule("╰─────────────────────── ctx 42% ──╯"))
        assertTrue(KevinViewModel.isComposerBottomRule("──────────────────────────────────"))
        // Centered divider like /compact must NOT be treated as a right-aligned composer bottom rule
        assertFalse(KevinViewModel.isComposerBottomRule("── Conversation compacted ──"))

        val grid = CmuxGrid(
            rows = 6,
            rowSpans = listOf(
                CmuxSpan(row = 0, column = 0, text = "────────────────────────────────────"),
                CmuxSpan(row = 1, column = 0, text = "> ship the release build"),
                CmuxSpan(row = 2, column = 0, text = "──────────────────────── ctx 64% ──"),
                CmuxSpan(row = 3, column = 0, text = "  gemini-4 · shift+tab"),
            ),
        )
        assertEquals("ship the release build", KevinViewModel.extractPromptDraftText(grid))
    }

    @Test
    fun kevSpeechSanitizerDropsTablesAndUnifiedDiffsAndRewritesTechPhonetics() {
        val raw = """
            Updated cmux and kevind for agy over SSH.
            | Metric | Before | After |
            | --- | --- | --- |
            | Latency | 800ms | 120ms |
            diff --git a/foo.kt b/foo.kt
            --- a/foo.kt
            +++ b/foo.kt
            @@ -1,2 +1,2 @@
            All tests pass on CI.
        """.trimIndent()

        val spoken = KevSpeechSanitizer.sanitizeForSpeech(raw)
        assertTrue(spoken.contains("see-mux"))
        assertTrue(spoken.contains("kevin-dee"))
        assertTrue(spoken.contains("aggy"))
        assertTrue(spoken.contains("S S H"))
        assertTrue(spoken.contains("C I"))
        assertFalse(spoken.contains("| Metric"))
        assertFalse(spoken.contains("diff --git"))
        assertFalse(spoken.contains("@@ -1,2"))
    }

    @Test
    fun kevClassifiesSpokenConfirmAndCancelGateCommands() {
        assertEquals(KevSpokenGateIntent.CONFIRM, KevCoordinatorEngine.classifySpokenGateCommand("confirm"))
        assertEquals(KevSpokenGateIntent.CONFIRM, KevCoordinatorEngine.classifySpokenGateCommand("Confirm OK!"))
        assertEquals(KevSpokenGateIntent.CONFIRM, KevCoordinatorEngine.classifySpokenGateCommand("go ahead"))
        assertEquals(KevSpokenGateIntent.CANCEL, KevCoordinatorEngine.classifySpokenGateCommand("cancel"))
        assertEquals(KevSpokenGateIntent.CANCEL, KevCoordinatorEngine.classifySpokenGateCommand("Never mind."))
        assertEquals(KevSpokenGateIntent.NONE, KevCoordinatorEngine.classifySpokenGateCommand("ask worker 2 what failed"))
    }

    @Test
    fun kevSystemPromptIncludesScopedAgentAndNoTablesInstruction() {
        val snap = KevWorldSnapshot(hostName = "mac-dev", connected = true, usingFastEdge = true)
        val prompt = KevCoordinatorEngine.buildSystemPrompt(
            snapshot = snap,
            driveMode = true,
            scopedSurfaceId = "surf-42",
            scopedAgentName = "Backend Worker",
        )
        assertTrue(prompt.contains("ACTIVE AGENT SCOPE"))
        assertTrue(prompt.contains("Backend Worker"))
        assertTrue(prompt.contains("surf-42"))
        assertTrue(prompt.contains("NEVER output markdown tables, unified diffs"))
    }
}
