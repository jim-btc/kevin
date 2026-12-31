package dev.kevin.android

import dev.kevin.android.data.HostStore
import dev.kevin.android.ssh.CmuxClient
import dev.kevin.android.ssh.PromptParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class V081UpstreamSyncTest {

    @Test
    fun parseScrolledAgyQuestionOptionsPreservesOrdinalsAndStripsScrollIndicators() {
        val lines = listOf(
            "Which deployment target should we configure?",
            "  ↑ 2 more",
            "❯ 3. Staging cluster",
            "  4. Production EU",
            "  5. Production US",
            "  ↓ 3 more",
            "↑/↓ navigate · Enter select · Esc cancel",
        )

        val snapshot = PromptParser.parseLines(lines)
        assertEquals("Which deployment target should we configure?", snapshot.title)
        assertEquals(listOf("3", "4", "5"), snapshot.choices.map { it.key })
        assertEquals(
            listOf("Staging cluster", "Production EU", "Production US"),
            snapshot.choices.map { it.label },
        )
        assertFalse(snapshot.detailText.contains("↑ 2 more"))
        assertFalse(snapshot.choices.last().label.contains("more"))
    }

    @Test
    fun parseScrolledAgyQuestionHandlesTwoDigitOrdinalsAndInlineScrollNoise() {
        val lines = listOf(
            "Pick an icon preset?",
            "  ↑ 8 more",
            "  9. Minimal outline",
            "❯ 10. Solid badge ↓ 2 more",
            "  11. Duotone",
            "  ↓ 1 more",
        )

        val snapshot = PromptParser.parseLines(lines)
        assertEquals(listOf("9", "10", "11"), snapshot.choices.map { it.key })
        assertEquals("Solid badge", snapshot.choices[1].label)
        assertEquals("Duotone", snapshot.choices[2].label)
    }

    @Test
    fun parseAgyAttachedMediaCountReadsChipDirectlyAboveComposerRule() {
        val singleAttached = listOf(
            "Assistant response text",
            "",
            "▸ 📎 1 media attached",
            "────────────────────────────────────────",
            "> ",
            "────────────────────────────────────────",
            "shift+tab to cycle · ? for shortcuts",
        )
        assertEquals(1, PromptParser.parseAgyAttachedMediaCount(singleAttached))

        val expandedMultiple = listOf(
            "▾ 3 media attached",
            "  photo-1.png",
            "────────────────────────────────────────",
            "> ",
            "────────────────────────────────────────",
        )
        assertEquals(3, PromptParser.parseAgyAttachedMediaCount(expandedMultiple))

        val separatedByBlankLine = listOf(
            "▸ 📎 2 media attached",
            "",
            "────────────────────────────────────────",
            "> ",
            "────────────────────────────────────────",
        )
        assertEquals(0, PromptParser.parseAgyAttachedMediaCount(separatedByBlankLine))

        val noAttachment = listOf(
            "Ready for next prompt.",
            "────────────────────────────────────────",
            "> ",
            "────────────────────────────────────────",
        )
        assertEquals(0, PromptParser.parseAgyAttachedMediaCount(noAttachment))
    }

    @Test
    fun isStandaloneImagePathDetectsImageOnlySends() {
        assertTrue(CmuxClient.isStandaloneImagePath("/tmp/kevin-uploads/90123.png"))
        assertTrue(CmuxClient.isStandaloneImagePath("file:///var/empty/screenshot.JPG"))
        assertTrue(CmuxClient.isStandaloneImagePath("~/Desktop/mockup.webp"))

        assertFalse(CmuxClient.isStandaloneImagePath("[Attached image: /tmp/kevin-uploads/90123.png]\nLook at this"))
        assertFalse(CmuxClient.isStandaloneImagePath("Check /tmp/kevin-uploads/90123.png please"))
        assertFalse(CmuxClient.isStandaloneImagePath("/tmp/kevin-uploads/notes.md"))
        assertFalse(CmuxClient.isStandaloneImagePath("hello world"))
        assertFalse(CmuxClient.isStandaloneImagePath(""))
    }

    @Test
    fun hostErrorAcknowledgmentPolicyHidesUntilCleared() {
        val empty = emptySet<String>()
        assertTrue(HostStore.shouldShowHostErrorBanner("host-1", empty))
        assertTrue(HostStore.shouldShowHostErrorBanner(null, setOf("host-1")))

        val acked = HostStore.applyAcknowledgeHostError(empty, "host-1")
        assertFalse(HostStore.shouldShowHostErrorBanner("host-1", acked))
        assertTrue(HostStore.shouldShowHostErrorBanner("host-2", acked))

        val cleared = HostStore.applyClearAcknowledgedHostError(acked, "host-1")
        assertTrue(HostStore.shouldShowHostErrorBanner("host-1", cleared))
        assertNotEquals(acked, cleared)
    }
}
