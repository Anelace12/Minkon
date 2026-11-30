package app.mihonsy.komga.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

suspend fun <T> Call.consumeKomgaResponse(
    onRequestFailure: (IOException) -> IOException = { it },
    consume: (Response, () -> Unit) -> T,
): T {
    return withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { transfer ->
            // Interrupt the socket read. The worker closes the response after it finishes using the body.
            transfer.invokeOnCancellation { cancel() }
            val checkActive = { transfer.context.ensureActive() }
            try {
                checkActive()
                val response = try {
                    execute()
                } catch (e: IOException) {
                    throw onRequestFailure(e)
                }
                transfer.resume(response.use { consume(it, checkActive) })
            } catch (e: Exception) {
                transfer.resumeWithException(e)
            }
        }
    }
}
