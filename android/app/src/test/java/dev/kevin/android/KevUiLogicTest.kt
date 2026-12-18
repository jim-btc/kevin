package dev.kevin.android

import dev.kevin.android.coordinator.KevAgentSummaryRow
import dev.kevin.android.coordinator.KevEndpointConfig
import dev.kevin.android.coordinator.KevProviderKind
import dev.kevin.android.coordinator.KevSpeechSanitizer
import dev.kevin.android.coordinator.KevStagedActionKind
import dev.kevin.android.coordinator.KevWorldSnapshot
import dev.kevin.android.ui.defaultEndpointForProvider
import dev.kevin.android.ui.providerDisplayName
import dev.kevin.android.ui.stagedActionLabel
import dev.kevin.android.ui.summarizeFleetCounts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KevUiLogicTest {

    @Test
    fun sanitizeForSpeechReplacesFencedCodeBlocksWithCodeSnippet() {
        val input = """
            Here is the fix:
            ```kotlin
            fun hello() {
                println("world")
            }
            ```
            And another block:
            ~~~bash
            ls -la
            ~~~
            Done.
        """.trimIndent()

        val result = KevSpeechSanitizer.sanitizeForSpeech(input)
        assertEquals("Here is the fix: code snippet And another block: code snippet Done.", result)
        assertFalse(result.contains("println"))
        assertFalse(result.contains("```"))
    }

    @Test
    fun sanitizeForSpeechHandlesUnclosedFencedCodeBlock() {
        val input = "Starting snippet:\n```python\nprint('incomplete')"
        val result = KevSpeechSanitizer.sanitizeForSpeech(input)
        assertEquals("Starting snippet: code snippet", result)
    }

    @Test
    fun sanitizeForSpeechStripsLinksInlineBackticksAndFormatting() {
        val input = """
            ## Status Update
            - **Worker-1** finished [PR #42](https://example.com/pr/42) using `my_surface_id`.
            - *Warning*: _please check_ ~~old path~~ and ***critical*** alert!
        """.trimIndent()

        val result = KevSpeechSanitizer.sanitizeForSpeech(input)
        assertEquals(
            "Status Update Worker-1 finished PR #42 using my_surface_id. Warning: please check old path and critical alert!",
            result,
        )
    }

    @Test
    fun sanitizeForSpeechStripsKevActionTags() {
        val input = """
            I can send that message to Worker-1.
            <kev_action>
            {"kind":"SEND_MESSAGE","surfaceId":"surf-1","payload":"run tests","reason":"user requested"}
            </kev_action>
            Please confirm below. </kev_action>
        """.trimIndent()

        val result = KevSpeechSanitizer.sanitizeForSpeech(input)
        assertEquals("I can send that message to Worker-1. Please confirm below.", result)
        assertFalse(result.contains("kev_action"))
        assertFalse(result.contains("SEND_MESSAGE"))
    }

    @Test
    fun sanitizeForSpeechCollapsesWhitespaceAndHandlesBlank() {
        assertEquals("", KevSpeechSanitizer.sanitizeForSpeech("   \n\t  "))
        assertEquals("One two three", KevSpeechSanitizer.sanitizeForSpeech("  One\n\n   two\t\tthree  "))
    }

    @Test
    fun sanitizeForSpeechCapsLengthCleanlyAtWordBoundary() {
        val longText = (1..120).joinToString(" ") { "agent$it" }
        val result = KevSpeechSanitizer.sanitizeForSpeech(longText)
        assertTrue("Expected length <= ${KevSpeechSanitizer.MAX_SPEECH_LENGTH}, got ${result.length}", result.length <= KevSpeechSanitizer.MAX_SPEECH_LENGTH)
        assertTrue(result.endsWith("..."))

        val custom = KevSpeechSanitizer.sanitizeForSpeech("alpha bravo charlie delta echo", maxLength = 20)
        assertTrue(custom.length <= 20)
        assertEquals("alpha bravo...", custom)
    }

    @Test
    fun endpointConfigIsConfiguredHandlesKeysAndLocalOrTailscaleUrls() {
        // Default OpenAI config has empty API key -> not configured
        assertFalse(KevEndpointConfig().isConfigured)

        // Remote URL with API key -> configured
        assertTrue(
            KevEndpointConfig(
                provider = KevProviderKind.ANTHROPIC,
                baseUrl = "https://api.anthropic.com",
                model = "claude-sonnet-4-20250514",
                apiKey = "sk-ant-test",
            ).isConfigured,
        )

        // Localhost, loopback, and Tailscale 100.x do not require an API key
        assertTrue(
            KevEndpointConfig(
                baseUrl = "http://localhost:11434/v1",
                model = "llama3.2",
                apiKey = "",
            ).isConfigured,
        )
        assertTrue(
            KevEndpointConfig(
                baseUrl = "http://127.0.0.1:1234/v1",
                model = "qwen2.5",
                apiKey = "",
            ).isConfigured,
        )
        assertTrue(
            KevEndpointConfig(
                baseUrl = "http://100.88.12.4:11434/v1",
                model = "llama3.2",
                apiKey = "",
            ).isConfigured,
        )

        // Missing baseUrl or model -> not configured even with key or localhost
        assertFalse(KevEndpointConfig(baseUrl = "   ", model = "gpt-4o-mini", apiKey = "sk-test").isConfigured)
        assertFalse(KevEndpointConfig(baseUrl = "http://localhost:11434/v1", model = "", apiKey = "").isConfigured)
    }

    @Test
    fun fleetCountAndUiHelpersMatchModels() {
        val snapshot = KevWorldSnapshot(
            hostName = "mac-mini",
            connected = true,
            usingFastEdge = true,
            agents = listOf(
                KevAgentSummaryRow(surfaceId = "s1", displayName = "Worker 1", status = "WORKING"),
                KevAgentSummaryRow(surfaceId = "s2", displayName = "Worker 2", status = "running"),
                KevAgentSummaryRow(surfaceId = "s3", displayName = "Worker 3", status = "BLOCKED"),
                KevAgentSummaryRow(
                    surfaceId = "s4",
                    displayName = "Worker 4",
                    status = "IDLE",
                    blockedPromptTitle = "Approve tool call?",
                ),
                KevAgentSummaryRow(surfaceId = "s5", displayName = "Worker 5", status = "DONE"),
            ),
        )

        val counts = summarizeFleetCounts(snapshot)
        assertEquals(2, counts.workingCount)
        assertEquals(2, counts.blockedCount)
        assertEquals(5, counts.totalCount)

        assertEquals("Send Message", stagedActionLabel(KevStagedActionKind.SEND_MESSAGE))
        assertEquals("Stop Agent", stagedActionLabel(KevStagedActionKind.STOP_AGENT))
        assertEquals("Answer Prompt", stagedActionLabel(KevStagedActionKind.SUBMIT_PROMPT_CHOICE))

        for (provider in KevProviderKind.entries) {
            assertTrue(providerDisplayName(provider).isNotBlank())
            val (url, model) = defaultEndpointForProvider(provider)
            assertTrue(url.startsWith("https://"))
            assertTrue(model.isNotBlank())
        }
    }
}
