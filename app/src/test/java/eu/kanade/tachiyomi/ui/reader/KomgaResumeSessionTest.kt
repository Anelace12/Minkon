package eu.kanade.tachiyomi.ui.reader

import app.mihonsy.komga.data.KomgaException
import app.mihonsy.komga.data.sync.Position
import java.io.IOException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class KomgaResumeSessionTest {
    @Test
    fun deferredBooksSurviveNewCollectorsAndCanBeReopenedIndependently() {
        val session = KomgaResumeSession()
        session.defer("book-a")
        session.defer("book-b")
        session.reopen("book-a")
        assertEquals(setOf("book-b"), session.deferred.value)
        assertTrue(KomgaResumeSession().deferred.value.isEmpty())
    }

    @Test
    fun onlyOneDecisionIsAcceptedAndAnOutOfRangePageCannotBeChosen() = runTest {
        val session = KomgaResumeSession()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            session.choosePosition(Position(6), Position(25), totalPages = 16)
        }
        val request = requireNotNull(session.comparison.value)
        assertFalse(request.choose(ResumeChoice.Server))
        assertTrue(request.choose(ResumeChoice.Later))
        assertFalse(request.choose(ResumeChoice.Local))
        assertEquals(ResumeChoice.Later, result.await())
        assertEquals(null, session.comparison.value)
    }

    @Test
    fun aDismissedActivityCannotResolveAComparisonInTheNextActivity() = runTest {
        val session = KomgaResumeSession()
        fun begin() = async(start = CoroutineStart.UNDISPATCHED) {
            session.choosePosition(Position(6), Position(18), totalPages = 64)
        }
        val first = begin()
        val stale = requireNotNull(session.comparison.value)
        first.cancelAndJoin()
        assertEquals(null, session.comparison.value)
        val second = begin()
        assertFalse(stale.choose(ResumeChoice.Local))
        assertFalse(second.isCompleted)
        assertTrue(requireNotNull(session.comparison.value).choose(ResumeChoice.Server))
        assertEquals(ResumeChoice.Server, second.await())
        assertTrue(session.deferred.value.isEmpty())
    }

    @Test
    fun busySenderOrStaleSnapshotKeepsTheManualActionWithoutSpinning() = runTest {
        var calls = 0
        assertFalse(retryResumeCheck { calls++; false })
        assertEquals(1, calls)
    }

    @Test
    fun lateServerIsRetriedButPermanentErrorsAndCancellationStopTheBudget() = runTest {
        var calls = 0
        assertTrue(retryResumeCheck {
            if (++calls < 3) throw IOException("offline")
            true
        })
        assertEquals(3, calls)
        calls = 0
        assertFalse(retryResumeCheck { calls++; throw KomgaException("denied", 403) })
        assertEquals(1, calls)
        calls = 0
        assertFalse(retryResumeCheck { calls++; throw KomgaException("unavailable", 503) })
        assertEquals(4, calls)
        calls = 0
        val check = launch { retryResumeCheck { calls++; throw IOException("offline") } }
        delay(500)
        check.cancel()
        delay(10_000)
        assertEquals(1, calls)
    }
}
