package eu.kanade.tachiyomi.ui.reader.loader

import eu.kanade.tachiyomi.R
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PdfCacheBudgetTest {
    @Test
    fun changingTheSettingOnlyHelpsWhenEnoughSpaceIsAvailable() {
        val budget = PdfCacheBudget(limit = 100, free = 200)
        assertNull(budget.failure(100))
        assertEquals(R.string.pdf_cache_limit_error, budget.failure(101))
        assertEquals(R.string.pdf_cache_space_error, budget.failure(201))
        assertEquals(R.string.pdf_cache_space_error, PdfCacheBudget(limit = 200, free = 100).failure(101))
    }
}
