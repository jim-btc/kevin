package dev.kevin.android

import dev.kevin.android.model.ProjectedTranscriptRow
import dev.kevin.android.viewmodel.KevinViewModel
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Unit tests for v0.7.9 chat resume live-sync & row merge fixes.
 */
class V079ChatResumeLiveSyncTest {

    @Test
    fun mergeChatTranscriptRowsUpsertsUpdatedExistingSeqAndAppendsNewRows() {
        val existing = listOf(
            ProjectedTranscriptRow(seq = 1, role = "user", text = "Hello"),
            ProjectedTranscriptRow(seq = 2, role = "assistant", text = "Working..."),
        )
        val incoming = listOf(
            ProjectedTranscriptRow(seq = 2, role = "assistant", text = "Done! Full final reply."),
            ProjectedTranscriptRow(seq = 3, role = "assistant", text = "Follow-up summary."),
        )

        val merged = KevinViewModel.mergeChatTranscriptRows(existing, incoming, reset = false)
        assertEquals(3, merged.size)
        assertEquals(listOf(1, 2, 3), merged.map { it.seq })
        assertEquals("Done! Full final reply.", merged[1].text)
        assertEquals("Follow-up summary.", merged[2].text)
    }

    @Test
    fun mergeChatTranscriptRowsReplacesEntireListOnReset() {
        val existing = listOf(
            ProjectedTranscriptRow(seq = 10, role = "user", text = "Old"),
        )
        val incoming = listOf(
            ProjectedTranscriptRow(seq = 1, role = "assistant", text = "Fresh"),
        )
        val merged = KevinViewModel.mergeChatTranscriptRows(existing, incoming, reset = true)
        assertEquals(1, merged.size)
        assertEquals(1, merged[0].seq)
        assertEquals("Fresh", merged[0].text)
    }
}
