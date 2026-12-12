package eu.kanade.tachiyomi.ui.reader

import app.mihonsy.komga.data.KomgaException
import java.io.IOException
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
