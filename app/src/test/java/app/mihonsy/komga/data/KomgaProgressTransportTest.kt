package app.mihonsy.komga.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.TimeUnit

class KomgaProgressTransportTest {
    private val book = """{"id":"b","name":"fixture"}"""
    private val ok = "HTTP/1.1 200 OK\r\nContent-Length: ${book.length}\r\n\r\n$book"
    private val retry = "HTTP/1.1 503 Busy\r\nRetry-After: 0\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"

    private fun jsonReply(payload: String) =
        "HTTP/1.1 200 OK\r\nContent-Length: ${payload.toByteArray().size}\r\n\r\n$payload"

    @Test
    fun pageNumbersDetermineReadingOrderAndDuplicatesOrGapsFailBeforeImagesLoad() = runBlocking {
        val tables = listOf(
            "[{\"number\":1},{\"number\":3},{\"number\":2},{\"number\":4}]",
            "[{\"number\":1},{\"number\":2},{\"number\":3},{\"number\":3}]",
            "[{\"number\":2},{\"number\":3}]",
            "[{}, {\"number\":2}]",
            "[{\"number\":1},{\"number\":2147483647}]",
            "[]",
        )
        val requests = exercise(reply = { _, count -> jsonReply(tables[count - 1]) }) { api ->
            assertEquals(listOf(1, 2, 3, 4), api.getBookPages("b", true, 4).map { it.number })
            repeat(4) {
                val error = runCatching { api.getBookPages("b") }.exceptionOrNull()
                assertTrue(error is KomgaPageListException)
            }
            // Text EPUBs use a separate message in KomgaSource.
            assertTrue(api.getBookPages("b", true, 4).isEmpty())
        }
        assertEquals(List(tables.size) { "GET /api/v1/books/b/pages" }, requests)
    }

    @Test
    fun shorterPageListRequiresAnIndependentMatchingBookBeforeItCanReplaceTheCatalogue() = runBlocking {
        val requests = exercise(reply = { request, count ->
            jsonReply(
                when {
                    request.endsWith("/pages") -> """[{"number":1},{"number":2}]"""
                    count == 1 -> """{"id":"b","name":"x","media":{"pagesCount":4}}"""
                    count == 2 -> """{"id":"a","name":"x","media":{"pagesCount":2}}"""
                    else -> """{"id":"b","name":"x","media":{"pagesCount":2}}"""
                },
            )
        }) { api ->
            repeat(2) {
                val error = runCatching { api.getBookPages("b", true, 4) }.exceptionOrNull()
                assertTrue(error is KomgaPageListException)
            }
            assertEquals(2, api.getBookPages("b", true, 4).size)
            assertEquals(2, api.getBookPages("b", true, 2).size)
        }
        assertEquals(3, requests.count { it == "GET /api/v1/books/b" })
        assertEquals(4, requests.count { it == "GET /api/v1/books/b/pages" })
    }

    @Test
    fun listIndexesFinishEveryAdvertisedPageBeforeOfferingCreation() = runBlocking {
        val first = """{"id":"1","name":"First"}"""
        val second = """{"id":"2","name":"Second"}"""
        val last = """{"id":"3","name":"Already created"}"""
        val requests = exercise(reply = { request, _ ->
            jsonReply(
                when (request) {
                    "GET /api/v1/readlists?unpaged=true" ->
                        """{"content":[$first,$second],"number":0,"size":2,"totalElements":3,"totalPages":2}"""
                    "GET /api/v1/readlists?page=1&size=2" ->
                        """{"content":[$last],"number":1,"size":2,"totalElements":3,"totalPages":2}"""
                    "GET /api/v1/collections?unpaged=true" -> """{"content":[$first],"last":false}"""
                    "GET /api/v1/collections?page=1&size=1" -> """{"content":[$last],"last":true}"""
                    else -> error("Unexpected index request")
                },
            )
        }) { api ->
            assertEquals(listOf("First", "Second", "Already created"), api.getReadlists().map { it.name })
            assertEquals(listOf("First", "Already created"), api.getCollections().map { it.name })
        }
        assertEquals(4, requests.size)
    }

    @Test
    fun anOlderIndexMayOmitPaginationButMustStillProvideItsContent() = runBlocking {
        val requests = exercise(reply = { _, count ->
            jsonReply(
                when (count) {
                    1 -> """{"content":[{"id":"1","name":"First"}]}"""
                    2 -> """{"content":[]}"""
                    3 -> """{"content":[],"totalPages":0,"totalElements":0,"size":0}"""
                    4 -> """{}"""
                    else -> """{"content":null}"""
                },
            )
        }) { api ->
            assertEquals("1", api.getReadlists().single().id)
            assertEquals("1", api.getCollections().single().id)
            repeat(2) {
                assertTrue(api.getReadlists().isEmpty())
                assertTrue(api.getCollections().isEmpty())
            }
            repeat(2) {
                assertTrue(runCatching { api.getReadlists() }.isFailure)
                assertTrue(runCatching { api.getCollections() }.isFailure)
            }
        }
        assertEquals(10, requests.size)
    }

    @Test
    fun aTruncatedChangingOrRepeatedIndexCannotMasqueradeAsACompleteList() = runBlocking {
        val first = """{"id":"1","name":"First"}"""
        val second = """{"id":"2","name":"Second"}"""
        val requests = exercise(reply = { request, count ->
            jsonReply(
                when {
                    "collections" in request -> when (count) {
                        1 -> """{"content":[$first],"number":1}"""
                        2 -> """{"content":[$first],"size":2,"totalPages":2}"""
                        3 -> """{"content":[$first],"totalElements":2,"last":true}"""
                        4 -> """{"content":[],"totalPages":2}"""
                        else -> """{"content":[$first],"numberOfElements":2}"""
                    }
                    request.endsWith("unpaged=true") -> """{"content":[$first],"totalElements":2}"""
                    else -> when (count) {
                        1 -> """{"content":[$first]}"""
                        2 -> """{"content":[]}"""
                        3 -> """{"content":[$second],"totalElements":3}"""
                        4 -> """{"content":[$second],"number":0}"""
                        else -> """{"content":[$second],"last":false}"""
                    }
                },
            )
        }) { api ->
            repeat(5) {
                assertTrue(runCatching { api.getCollections() }.isFailure)
                assertTrue(runCatching { api.getReadlists() }.isFailure)
            }
        }
        assertEquals(15, requests.size)
        assertTrue(requests.all { it.startsWith("GET ") })
    }

    @Test
    fun incompleteOrChangedMembershipIsNeverWrittenBack() = runBlocking {
        val requests = exercise(reply = { request, count ->
            val field = if ("readlists" in request) "bookIds" else "seriesIds"
            val data = when (count) {
                1 -> """{"id":"1","name":"missing"}"""
                2 -> """{"id":"1","name":"limited","filtered":true,"$field":["a"]}"""
                3 -> """{"id":"2","name":"other","$field":["a"]}"""
                4 -> """{"id":"1","name":"invalid","$field":[""]}"""
                else -> """{"id":"1","name":"duplicate","$field":["a","a"]}"""
            }
            jsonReply(data)
        }) { api ->
            repeat(5) { attempt ->
                val reading = runCatching {
                    if (attempt == 0) api.addBooksToReadlist("1", listOf("x"), "ok")
                    else api.removeBooksFromReadlist("1", listOf("a"), listOf("a"), "ok")
                }.exceptionOrNull()
                val collection = runCatching {
                    if (attempt == 0) api.addSeriesToCollection("1", listOf("x"), "ok")
                    else api.removeSeriesFromCollection("1", "a", listOf("a"), "ok")
                }.exceptionOrNull()
                assertTrue(reading is KomgaListChangedException)
                assertTrue(collection is KomgaListChangedException)
            }
        }
        assertEquals(10, requests.size)
        assertTrue(requests.all { it.startsWith("GET ") })
    }

    @Test
    fun existingMembershipIsANoOpAndLostListResponsesAreNotReplayed() = runBlocking {
        val requests = exercise(reply = { request, _ ->
            when {
                request.endsWith("/books?unpaged=true") -> jsonReply("""{"content":[{"id":"a","name":"first"}]}""")
                request.startsWith("GET ") -> jsonReply(
                    """{"id":"1","name":"ok","ordered":true,"seriesIds":["a"],"bookIds":["a"]}""",
                )
                request.startsWith("DELETE ") -> retry
                else -> null
            }
        }) { api ->
            api.addBooksToReadlist("1", listOf("a"), "ok")
            api.addSeriesToCollection("1", listOf("a"), "ok")
            assertTrue(runCatching { api.removeSeriesFromCollection("1", "a", listOf("a"), "ok") }.isFailure)
            assertTrue(runCatching { api.removeBooksFromReadlist("1", listOf("a"), listOf("a"), "ok") }.isFailure)
            assertTrue(runCatching { api.deleteReadlist("1", listOf("a"), "ok") }.isFailure)
            assertTrue(runCatching { api.deleteCollection("1", listOf("a"), "ok") }.isFailure)
        }
        assertEquals(9, requests.count { it.startsWith("GET ") })
        assertEquals(
            listOf("PATCH /api/v1/collections/1", "PATCH /api/v1/readlists/1", "DELETE /api/v1/readlists/1", "DELETE /api/v1/collections/1"),
            requests.filterNot { it.startsWith("GET ") },
        )
    }

    @Test
    fun staleConfirmationAndIncompleteBookPagesDoNotAllowAnyWrite() = runBlocking {
        val requests = exercise(reply = { request, count ->
            when {
                request.endsWith("/books?unpaged=true") -> jsonReply(
                    when (count) {
                        1 -> """{"content":[{"id":"a","name":"one"},{"id":"b","name":"two"}]}"""
                        2 -> """{"content":[{"id":"a","name":"one"}],"totalElements":2}"""
                        3 -> """{"content":[{"id":"a","name":"one"}],"totalPages":2}"""
                        4 -> """{"content":[{"id":"a","name":"one","deleted":true}]}"""
                        5 -> """{"content":[{"id":"a","name":"one"}],"last":false}"""
                        6 -> """{"content":[{"id":"a","name":"one"}],"first":false}"""
                        7 -> """{"content":[{"id":"a","name":"one"}],"numberOfElements":0}"""
                        else -> """{"content":[{"id":"a","name":"one"}]}"""
                    },
                )
                request.startsWith("GET ") -> jsonReply(
                    """{"id":"1","name":"current","bookIds":["a"],"seriesIds":["a"],"ordered":true}""",
                )
                else -> error("No edits should reach the server")
            }
        }) { api ->
            val current = listOf("a")
            val stale = listOf("a", "b")
            repeat(7) {
                val failure = runCatching { api.addBooksToReadlist("1", listOf("c"), "current") }.exceptionOrNull()
                assertTrue(failure is KomgaListChangedException)
            }
            val changes = listOf<suspend () -> Unit>(
                { api.removeBooksFromReadlist("1", current, stale, "current") },
                { api.deleteReadlist("1", current, "old") },
                { api.removeBooksFromReadlist("1", current, current, "old") },
                { api.removeSeriesFromCollection("1", "a", current, "old") },
                { api.addBooksToReadlist("1", listOf("b"), "old") },
                { api.addSeriesToCollection("1", listOf("b"), "old") },
                { api.deleteCollection("1", stale, "current") },
                { api.removeSeriesFromCollection("1", "a", stale, "current") },
            )
            for (change in changes) assertTrue(runCatching { change() }.exceptionOrNull() is KomgaListChangedException)
        }
        assertEquals(26, requests.size)
        assertTrue(requests.all { it.startsWith("GET ") })
    }

    @Test
    fun malformedEditFlagsAreNotCoercedIntoPermissionToReplaceMembers() = runBlocking {
        val requests = exercise(reply = { request, count ->
            check(request.startsWith("GET "))
            val flags = when (count) {
                1 -> """"ordered":true,"filtered":null"""
                2 -> """"ordered":true,"filtered":"false""""
                3 -> """"ordered":null"""
                else -> """"filtered":false"""
            }
            jsonReply("""{"id":"1","name":"ok","seriesIds":["a"],"bookIds":["a"],$flags}""")
        }) { api ->
            repeat(4) {
                val error = runCatching { api.addSeriesToCollection("1", listOf("x"), "ok") }.exceptionOrNull()
                assertTrue(error is KomgaListChangedException)
            }
            repeat(2) {
                val error = runCatching { api.addBooksToReadlist("1", listOf("x"), "ok") }.exceptionOrNull()
                assertTrue(error is KomgaListChangedException)
            }
        }
        assertEquals(6, requests.size)
    }

    @Test
    fun creatingListsIsOneShotAndChecksTheReturnedMembership() = runBlocking {
        val requests = exercise(reply = { request, count ->
            val kind = if (request.endsWith("readlists")) "bookIds" else "seriesIds"
            when (count) {
                1 -> retry
                2 -> jsonReply("""{"id":"new","name":"name"}""")
                3 -> jsonReply("""{"id":"new","name":"name","$kind":["a","other"]}""")
                4 -> jsonReply("""{"id":"new","name":"name","$kind":["a","b"]}""")
                else -> error("Unexpected POST replay")
            }
        }) { api ->
            val members = listOf("a", "b")
            repeat(3) {
                assertTrue(runCatching { api.createReadlist("name", members) }.isFailure)
                assertTrue(runCatching { api.createCollection("name", members) }.isFailure)
            }
            assertEquals("new", api.createReadlist("name", members).id)
            assertEquals("new", api.createCollection("name", members).id)
        }
        assertEquals(4, requests.count { it == "POST /api/v1/readlists" })
        assertEquals(4, requests.count { it == "POST /api/v1/collections" })
    }

    @Test
    fun listEditsUseServerVersionAndNeverReapplyARejectedOrIncompleteResponse() = runBlocking {
        val sent = mutableListOf<Pair<String?, String>>()
        val requests = exercise(
            inspect = { request, headers, body ->
                if (request.startsWith("PATCH ")) sent.add(headers["if-match"] to body)
            },
            reply = { request, count ->
                if (request.startsWith("GET ")) {
                    jsonReply("""{"id":"1","name":"ok","ordered":true,"seriesIds":["a"]}""")
                        .replace("200 OK", "200 OK\r\nETag: \"r1\"")
                } else when (count) {
                    1 -> "HTTP/1.1 412 Changed\r\nContent-Length: 0\r\n\r\n"
                    2 -> jsonReply("""{"id":"1","name":"ok"}""")
                    else -> jsonReply("""{"id":"1","name":"ok","ordered":true,"seriesIds":["a","x"]}""")
                }
            },
        ) { api ->
            suspend fun add() = api.addSeriesToCollection("1", listOf("x", "x"), "ok")
            assertTrue(runCatching { add() }.exceptionOrNull() is KomgaListChangedException)
            assertTrue(runCatching { add() }.exceptionOrNull() is KomgaException)
            add()
        }
        assertEquals(6, requests.size)
        assertEquals(List(3) { "\"r1\"" to """{"name":"ok","ordered":true,"seriesIds":["a","x"]}""" }, sent)
    }

    @Test
    fun concurrentScreensCannotOverwriteTheSameListOrKeepItBusyAfterCancellation() = runBlocking {
        lateinit var other: KomgaApiClient
        val started = CompletableDeferred<Unit>()
        val requests = exercise(
            otherClient = { other = it },
            reply = { _, count ->
                if (count == 1) {
                    started.complete(Unit)
                    ""
                } else jsonReply("""{"id":"1","name":"ok","ordered":true,"seriesIds":["a"]}""")
            },
        ) { api ->
            val add = launch { api.addSeriesToCollection("1", listOf("x"), "ok") }
            withTimeout(3_000) {
                started.await()
                val failure = runCatching { other.removeSeriesFromCollection("1", "a", listOf("a"), "ok") }.exceptionOrNull()
                assertTrue(failure is KomgaListChangedException)
                add.cancelAndJoin()
                other.addSeriesToCollection("1", listOf("a"), "ok")
            }
        }
        assertEquals(List(2) { "GET /api/v1/collections/1" }, requests)
    }

    @Test
    fun cancellationWhileDownloadConsumerIsSuspendedClosesTheResponse() = runBlocking {
        val reading = CompletableDeferred<Unit>()
        val closed = CompletableDeferred<Unit>()
        val requests = exercise(reply = { _, _ -> ok }) { api ->
            val download = launch {
                api.getBookFile("b") {
                    try {
                        reading.complete(Unit)
                        awaitCancellation()
                    } finally {
                        closed.complete(Unit)
                    }
                }
            }
            withTimeout(3_000) {
                reading.await()
                download.cancelAndJoin()
                closed.await()
            }
        }
        assertEquals(listOf("GET /api/v1/books/b/file"), requests)
    }

    @Test
    fun immediateServerRetryIsAllowedOnlyForReads() = runBlocking {
        val requests = exercise(
            reply = { request, count -> if (request.startsWith("GET ") && count == 2) ok else retry },
        ) { api ->
            val edits = listOf<suspend () -> Unit>(
                { api.updateReadProgress("b", 4, true) },
                { api.deleteReadProgress("b") },
                { api.markSeriesRead("s") },
                { api.markSeriesUnread("s") },
            )
            for (edit in edits) {
                val error = runCatching { edit() }.exceptionOrNull()
                assertEquals(503, (error as? KomgaException)?.statusCode)
            }
            assertEquals("b", api.getBook("b").id)
        }
        assertEquals(
            listOf(
                "PATCH /api/v1/books/b/read-progress", "DELETE /api/v1/books/b/read-progress",
                "POST /api/v1/series/s/read-progress", "DELETE /api/v1/series/s/read-progress",
                "GET /api/v1/books/b", "GET /api/v1/books/b",
            ),
            requests,
        )
    }

    @Test
    fun emptyProgressAcknowledgementsSupportNoContentAndOlderEmptyOkResponses() = runBlocking {
        val requests = exercise(reply = { _, count ->
            when (count) {
                1 -> "HTTP/1.1 204 No Content\r\n\r\n"
                2 -> "HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n"
                else -> "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n\r\n"
            }
        }) { api ->
            for (page in 1..3) api.updateReadProgress("b", page)
        }
        assertEquals(List(3) { "PATCH /api/v1/books/b/read-progress" }, requests)
    }

    @Test
    fun loginPagesAndAcceptedButUnfinishedWritesAreUncertainAndNeverReplayed() = runBlocking {
        val requests = exercise(reply = { request, count ->
            when {
                request.startsWith("GET ") -> jsonReply("""{"id":"1","name":"ok","ordered":true,"seriesIds":["a"]}""")
                count == 1 -> "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: 7\r\n\r\nSign in"
                count == 2 -> "HTTP/1.1 202 Accepted\r\nContent-Length: 0\r\n\r\n"
                count == 3 -> "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n2\r\n{}\r\n0\r\n\r\n"
                else -> error("Unexpected write replay")
            }
        }) { api ->
            val changes = listOf<suspend () -> Unit>(
                { api.updateReadProgress("b", 4) },
                { api.deleteReadProgress("b") },
                { api.markSeriesRead("s") },
                { api.markSeriesUnread("s") },
                { api.deleteCollection("1", listOf("a"), "ok") },
            )
            repeat(3) {
                for (change in changes) assertTrue(runCatching { change() }.exceptionOrNull() is IOException)
            }
        }
        assertEquals(15, requests.count { !it.startsWith("GET ") })
        assertEquals(3, requests.count { it.startsWith("GET ") })
    }

    @Test
    fun threeEditsSurviveDelayedHttp10CloseWithoutReplayingAnyVolume() = runBlocking {
        val requests = exercise(
            reply = { _, _ -> "HTTP/1.0 204 No Content\r\n\r\n" },
            closeDelayMillis = 80,
        ) { api ->
            for (volume in 2..4) api.updateReadProgress(volume.toString(), 64, completed = true)
        }
        assertEquals((2..4).map { "PATCH /api/v1/books/$it/read-progress" }, requests)
    }

    @Test
    fun precedingHttp10ReadAlsoProtectsTheFirstEditFromDelayedClose() = runBlocking {
        val requests = exercise(
            reply = { request, _ ->
                if (request.startsWith("GET ")) ok.replace("HTTP/1.1", "HTTP/1.0")
                else "HTTP/1.0 204 No Content\r\n\r\n"
            },
            closeDelayMillis = 80,
        ) { api ->
            assertEquals("b", api.getBook("b").id)
            api.deleteReadProgress("b")
        }
        assertEquals(listOf("GET /api/v1/books/b", "DELETE /api/v1/books/b/read-progress"), requests)
    }

    @Test
    fun downloadsDoNotBorrowClosingHttp10SocketsFromMetadataOrAnotherBook() = runBlocking {
        val requests = exercise(
            reply = { _, _ -> ok.replace("HTTP/1.1", "HTTP/1.0") },
            closeDelayMillis = 80,
        ) { api ->
            assertEquals("b", api.getBook("b").id)
            api.getBookFile("b") { response -> assertEquals(book, response.body.string()) }
            api.getBookFile("c") { response -> assertEquals(book, response.body.string()) }
        }
        assertEquals(
            listOf("GET /api/v1/books/b", "GET /api/v1/books/b/file", "GET /api/v1/books/c/file"),
            requests,
        )
    }

    @Test
    fun firstDownloadAndEditIgnoreClosingSocketsFromAnotherScreen() = runBlocking {
        lateinit var lists: KomgaApiClient
        val requests = exercise(
            reply = { request, _ ->
                if (request.startsWith("GET ")) ok.replace("HTTP/1.1", "HTTP/1.0")
                else "HTTP/1.0 204 No Content\r\n\r\n"
            },
            closeDelayMillis = 80,
            otherClient = { lists = it },
        ) { shelf ->
            assertEquals("b", shelf.getBook("b").id)
            lists.getBookFile("b") { response -> assertEquals(book, response.body.string()) }
            assertEquals("b", shelf.getBook("b").id)
            lists.updateReadProgress("b", 1)
        }
        assertEquals(
            listOf("GET /api/v1/books/b", "GET /api/v1/books/b/file", "GET /api/v1/books/b", "PATCH /api/v1/books/b/read-progress"),
            requests,
        )
    }

    @Test
    fun metadataFromAnotherScreenCanCloseAPreviouslyPersistentServerConnection() = runBlocking {
        lateinit var shelf: KomgaApiClient
        val requests = exercise(
            reply = { path, _ ->
                when (path) {
                    "GET /api/v1/books/a/file" -> ok
                    "GET /api/v1/books/b" -> ok.replace("HTTP/1.1", "HTTP/1.0")
                    else -> "HTTP/1.0 204 No Content\r\n\r\n"
                }
            },
            closeDelayMillis = 80,
            otherClient = { shelf = it },
        ) { reader ->
            reader.getBookFile("a") { assertEquals(book, it.body.string()) }
            assertEquals("b", shelf.getBook("b").id)
            reader.deleteReadProgress("b")
        }
        assertEquals(listOf("GET /api/v1/books/a/file", "GET /api/v1/books/b", "DELETE /api/v1/books/b/read-progress"), requests)
    }

    @Test
    fun firstDownloadAlsoDetectsNonPersistentHttp10() = runBlocking {
        val requests = exercise(
            reply = { _, _ -> ok.replace("HTTP/1.1", "HTTP/1.0") },
            closeDelayMillis = 80,
        ) { api ->
            api.getBookFile("b") { response -> assertEquals(book, response.body.string()) }
            assertEquals(book, api.downloadBytes("/api/v1/series/s/thumbnail").toString(Charsets.UTF_8))
        }
        assertEquals(listOf("GET /api/v1/books/b/file", "GET /api/v1/series/s/thumbnail"), requests)
    }

    @Test
    fun lossAfterDeleteOnAWarmConnectionDoesNotReplayTheEdit() = runBlocking {
        val requests = exercise(
            reply = { request, count ->
                when {
                    request.startsWith("GET ") -> ok
                    count == 1 -> null // Applied, then disconnected before sending any response.
                    else -> "HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n"
                }
            },
        ) { api ->
            assertEquals("b", api.getBook("b").id)
            val error = runCatching { api.deleteReadProgress("b") }.exceptionOrNull()
            assertTrue(error is IOException)
        }
        assertEquals(listOf("GET /api/v1/books/b", "DELETE /api/v1/books/b/read-progress"), requests)
    }

    @Test
    fun redirectToSuccessfulLoginPageCannotAcknowledgeAnEdit() = runBlocking {
        val requests = exercise(
            reply = { request, _ ->
                if (request == "GET /login") ok
                else "HTTP/1.1 302 Found\r\nLocation: /login\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
            },
        ) { api ->
            val error = runCatching { api.markSeriesRead("s") }.exceptionOrNull()
            assertEquals(302, (error as? KomgaException)?.statusCode)
        }
        assertEquals(listOf("POST /api/v1/series/s/read-progress"), requests)
    }

    @Test
    fun cancellingDownloadWaitingForHeadersClosesSocketWithoutReplay() = runBlocking {
        val received = CompletableDeferred<Unit>()
        val requests = exercise(reply = { _, _ ->
            received.complete(Unit)
            ""
        }) { api ->
            val download = launch { api.getBookFile("b") { error("No headers were sent") } }
            withTimeout(3_000) {
                received.await()
                download.cancelAndJoin()
                assertTrue(download.isCancelled)
            }
        }
        assertEquals(listOf("GET /api/v1/books/b/file"), requests)
    }

    @Test
    fun cancellingDownloadDuringABodyReadReleasesTheConsumerAndDoesNotReplay() = runBlocking {
        val reading = CompletableDeferred<Unit>()
        val closed = CompletableDeferred<Unit>()
        val requests = exercise(reply = { _, _ -> "HTTP/1.1 200 OK\r\nContent-Length: 200\r\n\r\nx" }) { api ->
            val download = launch {
                api.getBookFile("b") { response ->
                    try {
                        val input = response.body.byteStream()
                        assertEquals('x'.code, input.read())
                        // Progress delivery can suspend while consuming the response.
                        delay(10)
                        reading.complete(Unit)
                        input.read()
                    } finally {
                        closed.complete(Unit)
                    }
                }
            }
            withTimeout(3_000) {
                reading.await()
                download.cancelAndJoin()
                closed.await()
                assertTrue(download.isCancelled)
            }
        }
        assertEquals(listOf("GET /api/v1/books/b/file"), requests)
    }

    @Test
    fun cancellingSeriesMetadataDuringJsonParsingAlsoClosesTheSocket() = runBlocking {
        val reading = CompletableDeferred<Unit>()
        val requests = exercise(
            reply = { _, _ -> "HTTP/1.1 200 OK\r\nContent-Length: 200\r\n\r\n{\"id\":\"" },
            bodyStarted = { reading.complete(Unit) },
        ) { api ->
            val download = launch { api.getSeriesDetail("s") }
            withTimeout(3_000) {
                reading.await()
                download.cancelAndJoin()
                assertTrue(download.isCancelled)
            }
        }
        assertEquals(listOf("GET /api/v1/series/s"), requests)
    }

    @Test
    fun retryAfterZeroRequiresAManualDownloadRetry() = runBlocking {
        val requests = exercise(reply = { _, _ -> retry }) { api ->
            val failure = runCatching { api.getBookFile("b") { error("Unexpected success") } }.exceptionOrNull()
            assertEquals(503, (failure as? KomgaException)?.statusCode)
        }
        assertEquals(listOf("GET /api/v1/books/b/file"), requests)
    }

    @Test
    fun cancellingOutstandingPatchClosesTheSocketWithoutResending() = runBlocking {
        val received = CompletableDeferred<Unit>()
        val requests = exercise(
            reply = { _, _ ->
                received.complete(Unit)
                "" // Leave the response pending until the client closes the socket.
            },
        ) { api ->
            val write = launch { api.updateReadProgress("b", 8) }
            withTimeout(3_000) {
                received.await()
                write.cancelAndJoin()
                assertTrue(write.isCancelled)
            }
        }
        assertEquals(listOf("PATCH /api/v1/books/b/read-progress"), requests)
    }

    // A normal application interceptor short-circuits OkHttp's retry layer. Inspect actual
    // wire requests instead, including a second request on an existing connection.
    private suspend fun exercise(
        reply: (String, Int) -> String?,
        closeDelayMillis: Long = 0,
        bodyStarted: () -> Unit = {},
        otherClient: ((KomgaApiClient) -> Unit)? = null,
        inspect: (String, Map<String, String>, String) -> Unit = { _, _, _ -> },
        run: suspend (KomgaApiClient) -> Unit,
    ): List<String> = coroutineScope {
        val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        server.soTimeout = 5_000
        val peer = async(Dispatchers.IO) {
            val requests = mutableListOf<String>()
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (e: SocketException) {
                    if (server.isClosed) break else throw e
                }
                socket.use {
                    socket.soTimeout = 5_000
                    val input = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                    while (true) {
                        val request = input.readLine()?.substringBefore(" HTTP/") ?: break
                        val headers = mutableMapOf<String, String>()
                        while (true) {
                            val line = input.readLine() ?: error("Incomplete headers")
                            if (line.isEmpty()) break
                            headers[line.substringBefore(':').lowercase()] = line.substringAfter(':').trim()
                        }
                        val body = buildString {
                            repeat(headers["content-length"]?.toInt() ?: 0) {
                                val code = input.read()
                                check(code >= 0)
                                append(code.toChar())
                            }
                        }
                        inspect(request, headers, body)
                        requests.add(request)
                        val response = reply(request, requests.count { it == request }) ?: break
                        socket.getOutputStream().apply {
                            write(response.toByteArray())
                            flush()
                        }
                        if (closeDelayMillis > 0) {
                            delay(closeDelayMillis)
                            break
                        }
                        if ("Connection: close" in response) break
                    }
                }
            }
            requests
        }
        val http = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).callTimeout(5, TimeUnit.SECONDS)
            .eventListener(object : EventListener() {
                override fun responseBodyStart(call: Call) = bodyStarted()
            })
            .build()
        try {
            val connection = KomgaConnection(baseUrl = "http://127.0.0.1:${server.localPort}")
            otherClient?.invoke(KomgaApiClient(connection, http))
            run(KomgaApiClient(connection, http))
        } finally {
            http.connectionPool.evictAll()
            server.close()
        }
        peer.await()
    }
}
