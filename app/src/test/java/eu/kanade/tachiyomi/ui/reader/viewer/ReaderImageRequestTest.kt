package eu.kanade.tachiyomi.ui.reader.viewer

import coil3.request.Disposable
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderImageRequestTest {
    @Test
    fun replacingAnImageCancelsItAndRejectsLateSuccessAndFailure() {
        val request = ReaderImageRequest()
        val old = request.token
        val prior = mockk<Disposable>(relaxed = true)
        request.track(old, prior)
        request.cancel()
        val current = request.token
        val next = mockk<Disposable>(relaxed = true)
        request.track(current, next)
        val delivered = mutableListOf<String>()
        fun callback(owner: Long, result: String) {
            if (request.complete(owner)) delivered.add(result)
        }
        callback(old, "old success")
        callback(old, "old error")
        callback(current, "current success")
        callback(current, "current error")
        assertEquals(listOf("current success"), delivered)
        request.cancel()
        verify(exactly = 1) { prior.dispose() }
        verify(exactly = 0) { next.dispose() }
    }

    @Test
    fun recycleInvalidatesTheCallbackBeforeDisposingAndIsIdempotent() {
        val request = ReaderImageRequest()
        val token = request.token
        val pending = mockk<Disposable>()
        every { pending.dispose() } answers {
            assertFalse(request.complete(token))
        }
        request.track(token, pending)
        request.cancel()
        request.cancel()
        verify(exactly = 1) { pending.dispose() }
        assertFalse(request.complete(token))
    }

    @Test
    fun lateEnqueueHandleCannotReplaceTheNewOwner() {
        val request = ReaderImageRequest()
        val old = request.token
        assertTrue(request.complete(old))
        val current = mockk<Disposable>(relaxed = true)
        request.track(request.token, current)
        val late = mockk<Disposable>(relaxed = true)
        request.track(old, late)
        verify(exactly = 1) { late.dispose() }
        request.cancel()
        verify(exactly = 1) { current.dispose() }
    }
}
