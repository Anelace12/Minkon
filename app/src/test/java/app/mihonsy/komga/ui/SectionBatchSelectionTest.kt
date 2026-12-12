package app.mihonsy.komga.ui

import android.content.Context
import eu.kanade.tachiyomi.R
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class SectionBatchSelectionTest {
    @Test
    fun lostReplyForLastVolumeLeavesANoticeUntilDismissed() = runBlocking {
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        every { context.getSharedPreferences("komga_progress_v1", Context.MODE_PRIVATE) } returns mockk()
        every { context.getString(R.string.batch_accepted, 0, 1) } returns "0/1"
        every { context.getString(R.string.batch_unconfirmed_item, "Volume 3") } returns "Check Volume 3"
        var books = setOf("4-3")
        lateinit var section: BatchSelection
        coroutineScope {
            section = BatchSelection(this, context)
            section.select(books)
            section.mark(books, onDataChanged = { books = emptySet() }, titleFor = { "Volume 3" }) { _, _ ->
                throw IOException("Reply lost after the server removed the last in-progress volume")
            }
        }
        assertTrue(books.isEmpty())
        assertTrue(section.ids.isEmpty())
        val notice = requireNotNull(section.notice)
        assertTrue("0/1" in notice && "Volume 3" in notice)
        section.close()
        assertNull(section.notice)
        assertFalse(section.active)
    }
}
