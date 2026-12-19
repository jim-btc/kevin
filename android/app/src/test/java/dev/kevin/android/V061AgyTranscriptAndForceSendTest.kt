package dev.kevin.android

import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import dev.kevin.android.model.AgentItem
import dev.kevin.android.model.AgentStatus
import dev.kevin.android.model.CmuxGrid
import dev.kevin.android.model.CmuxSpan
import dev.kevin.android.ui.linkifyAnnotatedString
import dev.kevin.android.ui.linkifyPlainText
import dev.kevin.android.ui.parseInlineMarkdown
import dev.kevin.android.viewmodel.KevinViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class V061AgyTranscriptAndForceSendTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun makeAgyAgent(
        sessionId: String? = null,
        transcriptPath: String? = null,
    ): AgentItem = AgentItem(
        hostId = "host-1",
        hostName = "mac-dev",
        workspaceId = "ws-1",
        workspaceTitle = "Project agy",
        surfaceId = "surf-agy-1",
        title = "Project agy",
        cwd = "/Users/dev/project",
        repoName = "project",
        agentSource = "antigravity",
        status = AgentStatus.IDLE,
        summary = null,
        isUnread = false,
        waitingSinceMs = 1_000L,
        lastActivityMs = 2_000L,
        sessionId = sessionId,
        transcriptPath = transcriptPath,
    )

    private fun createAgyBrain(
        fakeHome: File,
        uuid: String,
        subagentIds: List<String> = emptyList(),
        mtimeMs: Long = System.currentTimeMillis(),
    ): File {
        val brainDir = File(fakeHome, ".gemini/antigravity-cli/brain/$uuid")
        val logsDir = File(brainDir, ".system_generated/logs").apply { mkdirs() }
        val transcript = File(logsDir, "transcript_full.jsonl").apply {
            writeText("{\"step_index\":0,\"type\":\"USER_INPUT\",\"content\":\"hello\"}\n")
            setLastModified(mtimeMs)
        }
        if (subagentIds.isNotEmpty()) {
            val subDir = File(brainDir, ".system_generated/subagents").apply { mkdirs() }
            for (subId in subagentIds) {
                File(subDir, "$subId.json").writeText("{\"conversationId\":\"$subId\"}")
            }
        }
        return transcript
    }

    private fun runDiscoverScript(fakeHome: File, agent: AgentItem): String? {
        val script = KevinViewModel.buildDiscoverTranscriptScript(agent)
        val pb = ProcessBuilder("/bin/sh", "-c", script)
        pb.environment()["HOME"] = fakeHome.absolutePath
        pb.redirectErrorStream(true)
        val proc = pb.start()
        val output = proc.inputStream.bufferedReader().readText()
        proc.waitFor()
        return output.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("/") }
    }

    @Test
    fun unwrapsAgySubagentSessionIdToParentTranscript() {
        val fakeHome = tempFolder.newFolder("home-subagent")
        val parentId = "11111111-1111-1111-1111-111111111111"
        val subId = "22222222-2222-2222-2222-222222222222"
        val parentTranscript = createAgyBrain(fakeHome, parentId, subagentIds = listOf(subId), mtimeMs = 1_700_000_000_000L)
        createAgyBrain(fakeHome, subId, mtimeMs = 1_700_000_050_000L)

        val resolved = runDiscoverScript(fakeHome, makeAgyAgent(sessionId = subId))
        assertEquals(parentTranscript.absolutePath, resolved)
    }

    @Test
    fun unwrapsNestedGrandchildSubagentToRootParentTranscript() {
        val fakeHome = tempFolder.newFolder("home-grandchild")
        val rootId = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
        val childId = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"
        val grandId = "cccccccc-cccc-cccc-cccc-cccccccccccc"
        val rootTranscript = createAgyBrain(fakeHome, rootId, subagentIds = listOf(childId), mtimeMs = 1_700_000_000_000L)
        createAgyBrain(fakeHome, childId, subagentIds = listOf(grandId), mtimeMs = 1_700_000_010_000L)
        createAgyBrain(fakeHome, grandId, mtimeMs = 1_700_000_020_000L)

        val resolved = runDiscoverScript(fakeHome, makeAgyAgent(sessionId = grandId))
        assertEquals(rootTranscript.absolutePath, resolved)
    }

    @Test
    fun unwrapsSubagentTranscriptPathEvenWhenSessionIdMissing() {
        val fakeHome = tempFolder.newFolder("home-path-only")
        val parentId = "12121212-1212-1212-1212-121212121212"
        val subId = "34343434-3434-3434-3434-343434343434"
        val parentTranscript = createAgyBrain(fakeHome, parentId, subagentIds = listOf(subId))
        val subTranscript = createAgyBrain(fakeHome, subId)

        assertEquals(subId, KevinViewModel.extractAgySessionIdFromPath(subTranscript.absolutePath))
        assertNull(KevinViewModel.extractAgySessionIdFromPath("/Users/dev/.claude/projects/foo/bar.jsonl"))

        val resolved = runDiscoverScript(fakeHome, makeAgyAgent(sessionId = null, transcriptPath = subTranscript.absolutePath))
        assertEquals(parentTranscript.absolutePath, resolved)
    }

    @Test
    fun fallbackNewestTranscriptUnwrapsSubagentToParent() {
        val fakeHome = tempFolder.newFolder("home-fallback")
        val parentId = "55555555-5555-5555-5555-555555555555"
        val subId = "66666666-6666-6666-6666-666666666666"
        val parentTranscript = createAgyBrain(fakeHome, parentId, subagentIds = listOf(subId), mtimeMs = 1_700_000_000_000L)
        // Subagent has a newer mtime than parent
        createAgyBrain(fakeHome, subId, mtimeMs = 1_700_000_999_000L)

        val resolved = runDiscoverScript(fakeHome, makeAgyAgent(sessionId = null, transcriptPath = null))
        assertEquals(parentTranscript.absolutePath, resolved)
    }

    @Test
    fun extractsBoxedAgyPromptDraftAndMatchesPendingEcho() {
        val lines = listOf(
            "Assistant finished previous turn.",
            "╭──────────────────────────────────────────╮",
            "│ > I love the 5 episode thing but they    │",
            "│   really do need to follow an arc        │",
            "╰──────────────────────────────────────────╯",
            "  alt+m force send · esc to interrupt",
        )
        val spans = lines.mapIndexed { row, text ->
            CmuxSpan(row = row, column = 0, text = text)
        }
        val grid = CmuxGrid(
            rows = lines.size,
            rowSpans = spans,
        )

        val draft = KevinViewModel.extractPromptDraftText(grid)
        assertEquals("I love the 5 episode thing but they really do need to follow an arc", draft)
        assertTrue(
            KevinViewModel.isEchoAlreadyInPrompt(
                grid,
                "I love the 5 episode thing but they really do need to follow an arc",
            ),
        )
    }

    @Test
    fun chatMarkdownAndPlainTextLinkifyBackticksBoldItalicAndCodeBlocks() {
        val opened = mutableListOf<String>()
        val md = parseInlineMarkdown(
            text = "Open `https://backtick.example/a`, **[Bold Link](https://bold.example/b)**, *https://italic.example/c*, and [Angle](<https://angle.example/d>).",
            onOpenUrl = { opened.add(it) },
        )
        val links = md.getLinkAnnotations(0, md.length).mapNotNull { it.item as? LinkAnnotation.Url }
        assertEquals(
            listOf(
                "https://backtick.example/a",
                "https://bold.example/b",
                "https://italic.example/c",
                "https://angle.example/d",
            ),
            links.map { it.url },
        )
        links.forEach { link -> link.linkInteractionListener?.onClick(link) }
        assertEquals(links.map { it.url }, opened)

        val plain = linkifyPlainText("Check http://localhost:3000/app and https://docs.example.com/guide).")
        val plainUrls = plain.getLinkAnnotations(0, plain.length)
            .mapNotNull { (it.item as? LinkAnnotation.Url)?.url }
        assertEquals(listOf("http://localhost:3000/app", "https://docs.example.com/guide"), plainUrls)

        val codeBlock = linkifyAnnotatedString(buildAnnotatedString { append("curl -s https://api.example.com/v1/status") })
        val codeUrls = codeBlock.getLinkAnnotations(0, codeBlock.length)
            .mapNotNull { (it.item as? LinkAnnotation.Url)?.url }
        assertEquals(listOf("https://api.example.com/v1/status"), codeUrls)
    }
}
