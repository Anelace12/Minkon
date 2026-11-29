package eu.kanade.tachiyomi.ui.reader.viewer.pager

import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import java.io.IOException

class SpreadErrorsTest {
    private val first = ReaderPage(0)
    private val second = ReaderPage(1)
    private val errors = SpreadErrors()
    private val retried = mutableListOf<SpreadErrors.Failure>()
    private val clickRetry = { errors.retry { retried += it } }

    @Test
    fun singlePageDecodeErrorCanBeRetriedUntilCleared() {
        errors.record(first, null)
        clickRetry()
        errors.clear(first)
        clickRetry()
        assertEquals(listOf(SpreadErrors.Failure(first, null)), retried)
        assertNull(errors.current)
    }

    @Test
    fun primaryFailureSurvivesSecondaryBecomingReady() {
        val cause = IOException("first")
        errors.record(first, cause)
        errors.clear(second)
        clickRetry()
        assertEquals(SpreadErrors.Failure(first, cause), retried.single())
    }

    @Test
    fun secondaryFailureSurvivesPrimaryBecomingReady() {
        val cause = IOException("second")
        errors.record(second, cause)
        errors.clear(first)
        clickRetry()
        assertEquals(SpreadErrors.Failure(second, cause), retried.single())
    }

    @Test
    fun existingButtonTargetsLatestErrorThenTheOtherUnresolvedPage() {
        val previous = IOException("secondary")
        val latest = IOException("primary")
        val replaced = IOException("primary again")
        errors.record(second, previous)
        errors.record(first, latest)
        clickRetry()
        assertSame(latest, retried.last().cause)
        errors.record(first, replaced)
        clickRetry()
        assertEquals(SpreadErrors.Failure(first, replaced), retried.last())
        errors.clear(first)
        clickRetry()
        assertEquals(SpreadErrors.Failure(second, previous), retried.last())
        errors.clear(second)
        assertNull(errors.current)
    }
}
