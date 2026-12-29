package dev.kevin.android

import dev.kevin.android.data.BugReportBundler
import dev.kevin.android.model.ChatRowFilter
import dev.kevin.android.model.ChatTimelineItem
import dev.kevin.android.model.ProjectedTranscriptRow
import dev.kevin.android.model.ToolSummaryWire
import dev.kevin.android.ssh.ExecResult
import dev.kevin.android.ui.isHtmlFilePath
import dev.kevin.android.ui.prepareSandboxedHtmlForDarkMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for v0.7.8 upstream sync (`76e8354`):
 * - `agy` `read_file` image extraction (falling back from `projected://` to `filePath` & bare paths)
 * - Duplicate-row `stableKey` deduplication guard (`omp` / transcript duplicate `seq`)
 * - Sandboxed HTML file detection & dark-mode fallback styling
 * - Multi-photo BugReportBundler upload
 */
class V078UpstreamSyncTest {

    @Test
    fun extractToolImagesFallsBackFromProjectedUriToFilePathAndBarePaths() {
        val jsonTool = ToolSummaryWire(
            name = "read_file",
            summary = """{"uri":"projected://blob/99","filePath":"/tmp/mockups/screen.png"}""",
        )
        val jsonImages = ChatRowFilter.extractToolImages(jsonTool)
        assertEquals(listOf("/tmp/mockups/screen.png"), jsonImages.mapNotNull { it.localPath })

        val plainTool = ToolSummaryWire(
            name = "read_file",
            summary = "Reading /tmp/mockups/hero_concept.jpg",
        )
        val plainImages = ChatRowFilter.extractToolImages(plainTool)
        assertEquals(listOf("/tmp/mockups/hero_concept.jpg"), plainImages.mapNotNull { it.localPath })
    }

    @Test
    fun duplicateSeqRowsAlwaysProduceUniqueStableKeys() {
        val rows = listOf(
            ProjectedTranscriptRow(seq = 42, role = "assistant", text = "First turn"),
            ProjectedTranscriptRow(seq = 42, role = "assistant", text = "Duplicate seq turn"),
            ProjectedTranscriptRow(seq = 42, role = "assistant", text = "Third duplicate seq"),
        )
        val timeline = ChatRowFilter.buildTimeline(rows)
        assertEquals(3, timeline.size)
        val keys = timeline.map { it.stableKey }
        assertEquals(keys.size, keys.toSet().size)
        assertEquals(listOf("assistant-42", "assistant-42#1", "assistant-42#2"), keys)
    }

    @Test
    fun htmlPreviewHelpersDetectHtmlAndInjectDarkModeOnlyWhenUnstyled() {
        assertTrue(isHtmlFilePath("/tmp/preview.html"))
        assertTrue(isHtmlFilePath("/tmp/INDEX.HTM#section"))
        assertFalse(isHtmlFilePath("/tmp/readme.md"))

        val unstyled = "<html><head><title>Hi</title></head><body>Hello</body></html>"
        val darkPrepared = prepareSandboxedHtmlForDarkMode(unstyled)
        assertTrue(darkPrepared.contains("color-scheme:dark"))
        assertTrue(darkPrepared.indexOf("<style>") < darkPrepared.indexOf("</head>"))

        val alreadyStyled = "<html><head><style>body{background:#fff;color:#111;}</style></head><body>Hi</body></html>"
        assertEquals(alreadyStyled, prepareSandboxedHtmlForDarkMode(alreadyStyled))
    }

    @Test
    fun bugReportBundlerUploadsExtraPhotosAlongsideScreenshot() = runBlocking {
        val commands = mutableListOf<String>()
        val savedDir = BugReportBundler.uploadWithExec(
            reportId = "20261229-100000-test01",
            reportJson = """{"reportId":"20261229-100000-test01"}""",
            screenshotPng = byteArrayOf(1, 2, 3),
            extraPhotos = listOf(
                "clip.png" to byteArrayOf(4, 5),
                "camera.jpg" to byteArrayOf(6, 7),
            ),
        ) { cmd, _ ->
            commands.add(cmd)
            ExecResult(stdout = "", stderr = "", exitCode = 0)
        }

        assertEquals("~/.kevin/bug-reports/20261229-100000-test01", savedDir)
        assertEquals(4, commands.size)
        assertTrue(commands[0].contains("report.json"))
        assertTrue(commands[1].contains("screenshot.png"))
        assertTrue(commands[2].contains("photo-1.png"))
        assertTrue(commands[3].contains("photo-2.jpg"))
    }
}
