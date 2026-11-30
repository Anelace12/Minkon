package eu.kanade.tachiyomi.ui.reader.loader

import eu.kanade.tachiyomi.source.model.Page
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KomgaRecoveryTest {
    @Test
    fun lateFailureRecoversAndDuplicateNotificationsCannotRefillTheBudget() = runTest {
        val recovery = KomgaRecovery()
        val statuses = MutableStateFlow<Page.State>(Page.State.DownloadImage)
        recovery.updateNetwork(1)
        recovery.setForeground(true)
        val original = recovery.generation
        var attempts = 0
        backgroundScope.launch {
            recovery.recoverPage(statuses) {
                attempts++
                statuses.value = transportError(recovery.generation)
                true
            }
        }

        recovery.updateNetwork(null)
        recovery.updateNetwork(2)
        statuses.value = transportError(original)
        runCurrent()
        assertEquals(1, attempts)
        recovery.updateNetwork(2)
        advanceTimeBy(1_001)
        assertEquals(2, attempts)
        advanceTimeBy(10_000)
        assertEquals(2, attempts)

        recovery.updateNetwork(3)
        runCurrent()
        assertEquals(3, attempts)
    }

    @Test
    fun foregroundAndSelectionGuardRecovery() = runTest {
        val recovery = KomgaRecovery()
        val statuses = MutableStateFlow<Page.State>(transportError(recovery.generation))
        var attempts = 0
        val observer = backgroundScope.launch {
            recovery.recoverPage(statuses) {
                attempts++
                statuses.value = Page.State.DownloadImage
                true
            }
        }

        recovery.updateNetwork(1)
        runCurrent()
        assertEquals(0, attempts)
        recovery.setForeground(true)
        runCurrent()
        assertEquals(1, attempts)
        observer.cancel()
        statuses.value = transportError(recovery.generation)
        recovery.updateNetwork(2)
        advanceTimeBy(5_000)
        assertEquals(1, attempts)
    }

    @Test
    fun readinessAndPermanentErrorsStayUntouched() = runTest {
        val recovery = KomgaRecovery()
        val statuses = MutableStateFlow<Page.State>(Page.State.Error(IllegalStateException("HTTP 404")))
        var attempts = 0
        backgroundScope.launch {
            recovery.recoverPage(statuses) {
                attempts++
                true
            }
        }
        recovery.setForeground(true)
        recovery.updateNetwork(1)
        runCurrent()
        assertEquals(0, attempts)

        statuses.value = Page.State.Ready
        recovery.updateNetwork(2)
        advanceTimeBy(5_000)
        assertEquals(0, attempts)
    }

    private fun transportError(generation: Long) =
        Page.State.Error(KomgaTransportException(IOException("disconnected"), generation))
}
