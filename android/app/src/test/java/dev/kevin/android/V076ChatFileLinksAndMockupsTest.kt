package dev.kevin.android

import androidx.compose.ui.text.LinkAnnotation
import dev.kevin.android.ui.extractFileImagesFromMarkdown
import dev.kevin.android.ui.parseFileUrl
import dev.kevin.android.ui.parseInlineMarkdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for v0.7.6 Chat file:// link parsing, inline mockup image extraction,
 * and clickable Markdown file/artifact rendering.
 */
class V076ChatFileLinksAndMockupsTest {

    @Test
    fun parseFileUrlHandlesImagesMarkdownAnchorsAndEncodedSpaces() {
        val img = parseFileUrl("file:///tmp/brain/abc/icon_grid_123.jpg")
        assertNotNull(img)
        assertEquals("/tmp/brain/abc/icon_grid_123.jpg", img!!.path)
        assertEquals("icon_grid_123.jpg", img.label)
        assertTrue(img.isImage)
        assertNull(img.lineStart)

        val md = parseFileUrl("file:///tmp/My%20Docs/showcase.md#L10-L42")
        assertNotNull(md)
        assertEquals("/tmp/My Docs/showcase.md", md!!.path)
        assertEquals("showcase.md", md.label)
        assertFalse(md.isImage)
        assertEquals(10, md.lineStart)
        assertEquals(42, md.lineEnd)

        assertNull(parseFileUrl("https://example.com/foo.png"))
    }

    @Test
    fun extractFileImagesFromMarkdownFindsAllMockupsAndIgnoresCodeBlocks() {
        val sample = """
            Full gallery:
            - **[visual_showcase.md](file:///tmp/brain/1/visual_showcase.md)**
            1. [concept_a.jpg](file:///tmp/brain/1/concept_a.jpg)
            2. [concept_b.png](file:///tmp/brain/1/concept_b.png)
            3. ![Hero Banner](/tmp/brain/1/hero_banner.webp)
            4. [concept_a.jpg](file:///tmp/brain/1/concept_a.jpg)
            ```markdown
            [ignored.png](file:///tmp/brain/1/ignored.png)
            ```
        """.trimIndent()

        val images = extractFileImagesFromMarkdown(sample)
        assertEquals(3, images.size)
        assertEquals(
            listOf(
                "/tmp/brain/1/concept_a.jpg",
                "/tmp/brain/1/concept_b.png",
                "/tmp/brain/1/hero_banner.webp",
            ),
            images.map { it.localPath },
        )
        assertEquals("Hero Banner", images[2].alt)
    }

    @Test
    fun parseInlineMarkdownRendersCleanClickableFileLinks() {
        val line = "• **[visual_showcase.md](file:///tmp/brain/1/visual_showcase.md)** and [mockup.jpg](file:///tmp/brain/1/mockup.jpg)"
        val parsed = parseInlineMarkdown(line)

        // Raw file:/// path noise must be hidden behind the clean clickable label
        assertFalse(parsed.text.contains("file:///"))
        assertTrue(parsed.text.contains("visual_showcase.md"))
        assertTrue(parsed.text.contains("mockup.jpg"))

        val links = parsed.getLinkAnnotations(0, parsed.length)
            .mapNotNull { (it.item as? LinkAnnotation.Url)?.url }
        assertEquals(
            listOf(
                "file:///tmp/brain/1/visual_showcase.md",
                "file:///tmp/brain/1/mockup.jpg",
            ),
            links,
        )
    }

    @Test
    fun parseInlineMarkdownHandlesMarkdownImageEmbedWithBarePath() {
        val line = "![Tablet Mockup](/tmp/brain/1/tablet_mockup.png)"
        val parsed = parseInlineMarkdown(line)

        assertTrue(parsed.text.contains("Tablet Mockup"))
        assertFalse(parsed.text.contains("/tmp/brain/1/"))
        val links = parsed.getLinkAnnotations(0, parsed.length)
            .mapNotNull { (it.item as? LinkAnnotation.Url)?.url }
        assertEquals(listOf("file:///tmp/brain/1/tablet_mockup.png"), links)
    }
}
