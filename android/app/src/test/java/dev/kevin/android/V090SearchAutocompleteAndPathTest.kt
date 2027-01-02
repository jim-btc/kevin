package dev.kevin.android

import dev.kevin.android.model.ChatFindEngine
import dev.kevin.android.model.ChatPathResolver
import dev.kevin.android.model.ChatTimelineItem
import dev.kevin.android.model.ComposerAutocompleteEngine
import dev.kevin.android.model.ComposerSuggestionKind
import dev.kevin.android.model.InlineEditDiff
import dev.kevin.android.model.SnippetCandidate
import dev.kevin.android.model.ToolActivityEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V090SearchAutocompleteAndPathTest {

    @Test
    fun chatFindMatchesDiacriticInsensitivelyAcrossRowKinds() {
        val items = listOf(
            ChatTimelineItem.UserMessage(seq = 1, text = "Check the café résumé endpoint"),
            ChatTimelineItem.AssistantMessage(seq = 2, text = "Updated controller in ChatScreen.kt"),
            ChatTimelineItem.ToolGroup(
                firstSeq = 3,
                lastSeq = 4,
                entries = listOf(
                    ToolActivityEntry(
                        name = "edit_file",
                        summary = "Edited /var/empty/src/ChatFindEngine.kt",
                        editDiff = InlineEditDiff("/var/empty/src/ChatFindEngine.kt", "a", "b"),
                    ),
                ),
            ),
            ChatTimelineItem.ContextCompacted(seq = 5, detail = "Summarized earlier resume work"),
        )

        assertEquals(listOf(0, 3), ChatFindEngine.findMatchingIndices(items, "resume"))
        assertEquals(listOf(0), ChatFindEngine.findMatchingIndices(items, "CAFE"))
        assertEquals(listOf(2), ChatFindEngine.findMatchingIndices(items, "ChatFindEngine"))
        assertTrue(ChatFindEngine.findMatchingIndices(items, "   ").isEmpty())
    }

    @Test
    fun composerAtAutocompleteExtractsQuerySuggestsFilesAndSnippetsAndAppliesCleanly() {
        assertEquals(0 to "", ComposerAutocompleteEngine.extractAtQuery("@"))
        assertEquals(6 to "chat", ComposerAutocompleteEngine.extractAtQuery("check @chat"))
        assertNull(ComposerAutocompleteEngine.extractAtQuery("email user@example.com"))
        assertNull(ComposerAutocompleteEngine.extractAtQuery("check @file done"))

        val timeline = listOf(
            ChatTimelineItem.ToolGroup(
                firstSeq = 1,
                lastSeq = 1,
                entries = listOf(
                    ToolActivityEntry(
                        name = "edit_file",
                        summary = "Edited android/app/ChatScreen.kt",
                        editDiff = InlineEditDiff("android/app/ChatScreen.kt", "old", "new"),
                    ),
                ),
            ),
            ChatTimelineItem.AssistantMessage(seq = 2, text = "See also /var/empty/README.md for details."),
        )
        val paths = ComposerAutocompleteEngine.extractMentionablePaths(timeline)
        assertTrue("/var/empty/README.md" in paths)
        assertTrue("android/app/ChatScreen.kt" in paths)

        val snippets = listOf(
            SnippetCandidate("s1", "Run tests", "Run the unit tests and fix failures.", "Testing"),
        )
        val fileSuggestions = ComposerAutocompleteEngine.suggest("chat", paths, snippets)
        assertEquals(1, fileSuggestions.size)
        assertEquals(ComposerSuggestionKind.FILE, fileSuggestions.first().kind)
        assertEquals("@android/app/ChatScreen.kt", fileSuggestions.first().insertion)

        val snipSuggestions = ComposerAutocompleteEngine.suggest("test", paths, snippets)
        assertEquals(1, snipSuggestions.size)
        assertEquals(ComposerSuggestionKind.SNIPPET, snipSuggestions.first().kind)

        assertEquals(
            "please review @android/app/ChatScreen.kt ",
            ComposerAutocompleteEngine.applySuggestion("please review @chat", 14, "@android/app/ChatScreen.kt"),
        )
    }

    @Test
    fun chatPathResolverExpandsSlashAlternationShorthands() {
        assertEquals(
            listOf("/var/empty/Dark-SRX-0.jpg", "/var/empty/Dark-SRX-1.jpg"),
            ChatPathResolver.shorthandAlternations("/var/empty/Dark-SRX-0/1.jpg"),
        )
        assertEquals(
            listOf("screen_a.png", "screen_b.png", "screen_c.png"),
            ChatPathResolver.shorthandAlternations("screen_a/b/c.png"),
        )
        assertEquals(
            listOf("/var/empty/Dark-SRX-0/1.jpg", "/var/empty/Dark-SRX-0.jpg", "/var/empty/Dark-SRX-1.jpg"),
            ChatPathResolver.candidatePaths("/var/empty/Dark-SRX-0/1.jpg"),
        )
        assertTrue(ChatPathResolver.shorthandAlternations("/var/empty/normal/file.png").isEmpty())
    }
}
