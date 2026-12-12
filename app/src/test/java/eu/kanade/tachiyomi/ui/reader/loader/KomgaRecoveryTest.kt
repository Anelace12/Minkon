package eu.kanade.tachiyomi.ui.reader.loader

import eu.kanade.tachiyomi.source.model.Page
import app.mihonsy.komga.data.KomgaAuthException
import app.mihonsy.komga.data.KomgaException
import eu.kanade.tachiyomi.network.HttpException
import javax.net.ssl.SSLException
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
    fun transientGatewayErrorsShareOneBudgetRegardlessOfPageOrDirectoryTransport() = runTest {
        val recovery = KomgaRecovery()
        recovery.updateNetwork(1)
        recovery.setForeground(true)
        val generation = recovery.generation
        val statuses = MutableStateFlow<Page.State>(
            Page.State.Error(KomgaException("unavailable", 503).asKomgaReadFailure(generation)),
        )
        var attempts = 0
        backgroundScope.launch {
            recovery.recoverPage(statuses) {
                val status = if (++attempts % 2 == 0) 502 else 504
                statuses.value = Page.State.Error(HttpException(status).asKomgaReadFailure(generation))
                true
            }
        }
        advanceTimeBy(60_000)
        assertEquals(3, attempts)
    }

    @Test
    fun permanentErrorsNeverBecomeAutomaticRetries() {
        val errors = listOf(
            KomgaAuthException("denied"), KomgaException("missing", 404),
            HttpException(403), HttpException(501), SSLException("TLS"), IOException(SSLException("TLS")),
        )
        for (error in errors) assertEquals(error, error.asKomgaReadFailure(1L))
    }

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
        advanceTimeBy(30_000)
        assertEquals(4, attempts)

        recovery.updateNetwork(3)
        runCurrent()
        assertEquals(5, attempts)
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

    @Test
    fun sameWifiServerMayWakeLateAndNoRetriesRunAfterSuccess() = runTest {
        val recovery = KomgaRecovery()
        recovery.updateNetwork(1)
        recovery.setForeground(true)
        val statuses = MutableStateFlow<Page.State>(transportError(recovery.generation))
        var attempts = 0
        backgroundScope.launch {
            recovery.recoverPage(statuses) {
                attempts++
                statuses.value = if (attempts == 3) Page.State.Ready else transportError(recovery.generation)
                true
            }
        }
        advanceTimeBy(999)
        assertEquals(0, attempts)
        advanceTimeBy(9_000)
        assertEquals(2, attempts)
        advanceTimeBy(60_000)
        assertEquals(3, attempts)
    }

    @Test
    fun routeChangeInterruptsBackoffAndManualSuccessCancelsTheBudget() = runTest {
        val recovery = KomgaRecovery()
        recovery.updateNetwork(1)
        recovery.setForeground(true)
        val statuses = MutableStateFlow<Page.State>(transportError(recovery.generation))
        var attempts = 0
        backgroundScope.launch {
            recovery.recoverPage(statuses) {
                attempts++
                statuses.value = transportError(recovery.generation)
                true
            }
        }
        advanceTimeBy(1_001)
        recovery.updateNetwork(2)
        runCurrent()
        assertEquals(2, attempts)
        statuses.value = Page.State.Ready
        advanceTimeBy(30_000)
        assertEquals(2, attempts)
    }

    private fun transportError(generation: Long) =
        Page.State.Error(KomgaTransportException(IOException("disconnected"), generation))
}
