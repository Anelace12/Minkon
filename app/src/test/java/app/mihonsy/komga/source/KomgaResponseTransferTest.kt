package app.mihonsy.komga.source

import app.mihonsy.komga.data.consumeKomgaResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit

class KomgaResponseTransferTest {
    @Test
    fun cancellationInterruptsBodyReadAndWaitsForReaderCleanup() = runBlocking {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5_000
            val peer = async(Dispatchers.IO) {
                server.accept().use { socket ->
                    socket.soTimeout = 10_000
                    val input = socket.getInputStream().bufferedReader()
                    while (!input.readLine().isNullOrEmpty()) {
                        // Consume the request headers.
                    }
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\na".toByteArray())
                        flush()
                    }
                    input.read()
                }
            }
            val client = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()
            val request = Request.Builder().url("http://127.0.0.1:${server.localPort}/image").build()
            val started = CompletableDeferred<Unit>()
            val readerCleaned = CompletableDeferred<Unit>()
            val worker = launch {
                client.newCall(request).consumeKomgaResponse { response, _ ->
                    val body = response.body.source()
                    assertEquals('a'.code, body.readByte().toInt())
                    started.complete(Unit)
                    try {
                        body.readByte()
                    } finally {
                        readerCleaned.complete(Unit)
                    }
                }
            }

            withTimeout(5_000) {
                started.await()
                worker.cancelAndJoin()
                assertTrue(worker.isCancelled)
                assertTrue(readerCleaned.isCompleted)
                assertEquals(-1, peer.await())
            }
        }
    }
}
