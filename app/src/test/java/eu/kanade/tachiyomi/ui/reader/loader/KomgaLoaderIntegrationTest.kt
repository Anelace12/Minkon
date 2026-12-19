package eu.kanade.tachiyomi.ui.reader.loader

import android.content.Context
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaConnection
import app.mihonsy.komga.data.KomgaDbBridge
import app.mihonsy.komga.data.KomgaFileVersion
import app.mihonsy.komga.data.KomgaNameCache
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.MediaDto
import app.mihonsy.komga.source.KomgaSource
import eu.kanade.tachiyomi.data.cache.CachedPageList
import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.data.database.models.toDomainChapter
import eu.kanade.tachiyomi.data.database.models.Chapter
import eu.kanade.tachiyomi.data.database.models.ChapterImpl
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.RenderedPageProgress
import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.viewer.pager.resumeScanNeighbours
import eu.kanade.tachiyomi.ui.reader.viewer.webtoon.resumeWebtoonPage
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicIntegerArray

@OptIn(ExperimentalCoroutinesApi::class)
class KomgaLoaderIntegrationTest {
    @TempDir lateinit var directory: File

    @Test
    fun migratedCacheMustMatchTheOriginalAccountAndBook() {
        val previous = "komga://book/42"
        val current = "komga://book/alice/42"
        assertEquals("alice/$previous", legacyChapterCacheKey(current, previous, "alice", "alice"))
        assertEquals(null, legacyChapterCacheKey(current, previous, "alice", null))
        assertEquals(null, legacyChapterCacheKey(current, previous, "bob", "bob"))
        assertEquals(null, legacyChapterCacheKey(current, previous, "alice", "bob"))
        assertEquals(null, legacyChapterCacheKey(current, "komga://book/24", "alice", "alice"))
    }

    @Test
    fun newerCatalogueReplacesOnlyMismatchedCachedPageLists() = runTest {
        for (count in listOf(0, 4, 16)) {
            val chapter = cachedBook(count)
            val cache = mockk<ChapterCache>(relaxed = true)
            every { cache.getPageSnapshot(any()) } returns CachedPageList(pages(4))
            val source = testSource()
            coEvery { source.getPageList(chapter.chapter) } returns pages(16)
            val loader = KomgaPageLoader(chapter, source, cache)
            try {
                val updated = count == 16
                assertEquals(if (updated) 16 else 4, loader.getPages().size)
                coVerify(exactly = if (updated) 1 else 0) { source.getPageList(any()) }
                verify(exactly = if (updated) 1 else 0) { cache.putPageSnapshot(any(), any()) }
            } finally {
                loader.recycle()
            }
        }
    }

    @Test
    fun slowFailedOrInconsistentRefreshKeepsTheExistingCacheAndPropagatesCancellation() = runTest {
        val chapter = cachedBook(16)
        val cache = mockk<ChapterCache>(relaxed = true)
        every { cache.getPageSnapshot(any()) } returns CachedPageList(pages(4))
        val source = testSource()
        var attempt = 0
        coEvery { source.getPageList(any()) } coAnswers {
            when (++attempt) {
                1 -> awaitCancellation()
                2 -> throw IOException("offline")
                3 -> pages(2)
                else -> throw CancellationException("closed")
            }
        }
        repeat(4) { index ->
            val loader = KomgaPageLoader(chapter, source, cache)
            try {
                val result = runCatching { loader.getPages() }
                if (index == 3) {
                    assertTrue(result.exceptionOrNull() is CancellationException)
                } else {
                    assertEquals(4, result.getOrThrow().size)
                }
            } finally {
                loader.recycle()
            }
        }
        assertEquals(4, attempt)
        verify(exactly = 0) { cache.putPageSnapshot(any(), any()) }
    }

    @Test
    fun laterSingleBookCheckReplacesAPreloadedChapterBeforeSelection() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val chapter = cachedBook(4)
        val cache = mockk<ChapterCache>(relaxed = true)
        every { cache.getPageSnapshot(any()) } returns CachedPageList(pages(4))
        val source = testSource()
        coEvery { source.getPageList(chapter.chapter) } returns pages(16)
        val loader = KomgaPageLoader(chapter, source, cache)
        chapter.pageLoader = loader
        try {
            chapter.state = ReaderChapter.State.Loaded(loader.getPages().onEach { it.chapter = chapter })
            loader.reconcilePageCount(16, preloaded = true)
            assertEquals(16, chapter.pages?.size)
            assertTrue(chapter.pages!!.all { it.chapter === chapter })
            assertTrue(loader.isRecycled)
            assertFalse(chapter.pageLoader!!.isRecycled)
            coVerify(exactly = 1) { source.getPageList(any()) }
        } finally {
            chapter.pageLoader?.recycle()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun verifiedFileChangeInvalidatesPreloadedImagesEvenAtTheSameCount() = runTest {
        verifyPreloadedReplacement(fromDirectory = false)
    }

    @Test
    fun changedDirectoryMemoInvalidatesLoadedImagesWhenHistorySkipsTheSingleBookCheck() = runTest {
        verifyPreloadedReplacement(fromDirectory = true)
    }

    private suspend fun kotlinx.coroutines.test.TestScope.verifyPreloadedReplacement(fromDirectory: Boolean) {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val chapter = cachedBook(4, "edition-a")
        val cache = mockk<ChapterCache>(relaxed = true)
        every { cache.getPageSnapshot(any()) } returns CachedPageList(pages(4), "old", KomgaFileVersion("edition-a"))
        val source = testSource()
        coEvery { source.getPageList(any()) } returns pages(4)
        val loader = KomgaPageLoader(chapter, source, cache)
        chapter.pageLoader = loader
        try {
            chapter.state = ReaderChapter.State.Loaded(loader.getPages().onEach { it.chapter = chapter })
            if (fromDirectory) chapter.chapter.memo = cachedBook(4, "edition-b").chapter.memo
            val verified = if (fromDirectory) null else KomgaFileVersion("edition-b")
            loader.reconcilePageCount(4, preloaded = true, version = verified)
            assertTrue(loader.isRecycled)
            assertEquals(4, chapter.pages?.size)
            assertEquals(4, (chapter.pageLoader as KomgaPageLoader).fetchedPageCount)
            coVerify(exactly = 1) { source.getPageList(any()) }
            // Exiting before selection preserves the older, still-readable copy.
            verify(exactly = 0) { cache.putPageSnapshot(any(), any()) }
        } finally {
            chapter.pageLoader?.recycle()
            Dispatchers.resetMain()
        }
    }

    private fun cachedBook(count: Int, hash: String? = null) = ReaderChapter(ChapterImpl().apply {
        id = 1L
        manga_id = 2L
        url = "komga://book/test/7"
        name = "Book"
        memo = KomgaNameCache.book(memo, BookDto("7", name, media = MediaDto(pagesCount = count), fileHash = hash))
    })

    private val api = KomgaApiClient(KomgaConnection(baseUrl = "https://fixture.invalid/komga/"))

    private fun testSource() = mockk<KomgaSource> {
        every { readerPartition } returns "test"
        every { apiClient() } returns api
    }

    private fun pages(count: Int) = List(count) { index ->
        val url = api.pageImageUrl("7", index + 1)
        Page(index, url, url)
    }

    @Test
    fun badLegacyPageTablesAreNeverPairedWithExistingImageKeys() = runTest {
        val wrongBook = api.pageImageUrl("8", 4)
        val previous = api.pageImageUrl("7", 3)
        val last = api.pageImageUrl("7", 4)
        for (bad in listOf(
            Page(3, previous, previous),
            Page(3, last, wrongBook),
            Page(3, wrongBook, last),
            Page(2, last, last),
            Page(3, last, "https://other.invalid/komga/api/v1/books/7/pages/4"),
        )) {
            val chapter = cachedBook(4)
            val cache = mockk<ChapterCache>(relaxed = true)
            every { cache.getPageSnapshot(any()) } returns CachedPageList(pages(3) + bad)
            val source = testSource()
            coEvery { source.getPageList(any()) } returns pages(4)
            val loader = KomgaPageLoader(chapter, source, cache)
            try {
                assertEquals(last, loader.getPages().last().imageUrl)
                coVerify(exactly = 1) { source.getPageList(any()) }
                verify(exactly = 1) { cache.putPageSnapshot(any(), match { it.imageGeneration != null }) }
            } finally {
                loader.recycle()
            }
        }
    }

    @Test
    fun aDuplicateInBothCacheAndResponseCannotBeRenderedOrAddedBack() = runTest {
        val chapter = cachedBook(4)
        val cache = mockk<ChapterCache>(relaxed = true)
        val previous = api.pageImageUrl("7", 3)
        every { cache.getPageSnapshot(any()) } returns CachedPageList(pages(3) + Page(3, previous, previous))
        val source = testSource()
        coEvery { source.getPageList(any()) } throws app.mihonsy.komga.data.KomgaPageListException()
        val loader = KomgaPageLoader(chapter, source, cache)
        try {
            val failure = runCatching { loader.getPages() }.exceptionOrNull()
            assertTrue(failure is app.mihonsy.komga.data.KomgaPageListException)
            assertEquals(0, loader.fetchedPageCount)
            verify(exactly = 0) { cache.putPageSnapshot(any(), any()) }
        } finally {
            loader.recycle()
        }
    }

    @Test
    fun replacementCannotReuseAnEarlierEditionAtTheSameUrlAndIndex() = runBlocking {
        Dispatchers.setMain(StandardTestDispatcher())
        try {
            val context = mockk<Context> { every { cacheDir } returns directory }
            val preferences = mockk<ReaderPreferences>()
            every { preferences.cacheSize } returns mockk {
                every { get() } returns "8"
                every { changes() } returns emptyFlow()
            }
            val cache = ChapterCache(context, Json, preferences)
            val base = "test/komga://book/test/7"
            val chapter = requireNotNull(cachedBook(4).chapter.toDomainChapter()).copy(url = base)
            // An existing unversioned list and its image must still work on upgrade.
            cache.putPageListToCache(chapter, pages(4))
            cache.putReaderImageToCache("$base/2", "original".toResponseBody(), { it }) {}
            val source = testSource()
            var edition = 4
            var hash: String? = null
            var offline = false
            var failImage = false
            var wrongType: String? = null
            coEvery { source.getPageList(any()) } coAnswers {
                if (offline) throw IOException("unavailable")
                pages(edition)
            }
            val calls = AtomicIntegerArray(16)
            coEvery { source.transferReaderImage(any(), any(), any()) } coAnswers {
                val index = firstArg<Page>().index
                if (failImage || offline) throw IOException("unavailable")
                wrongType?.let { type ->
                    val response = Response.Builder().request(Request.Builder().url("https://fixture.invalid/").build())
                        .protocol(Protocol.HTTP_1_1).code(200).message("OK").header("Content-Type", type)
                        .body("log in again".toResponseBody()).build()
                    return@coAnswers response.use { thirdArg<(Response, () -> Unit) -> Unit>()(it) {} }
                }
                val attempt = calls.incrementAndGet(index)
                val response = Response.Builder().request(Request.Builder().url("https://fixture.invalid/").build())
                    .protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("edition-$edition-$attempt".toResponseBody()).build()
                response.use { thirdArg<(Response, () -> Unit) -> Unit>()(it) {} }
            }
            suspend fun readThirdPage(): String? {
                val current = cachedBook(edition, hash)
                val loader = KomgaPageLoader(current, source, cache)
                try {
                    val pages = loader.getPages().onEach { it.chapter = current }
                    assertEquals(edition, pages.size)
                    current.state = ReaderChapter.State.Loaded(pages)
                    loader.setPrefetchPaused(true)
                    loader.select(2)
                    val status = withTimeout(5_000) {
                        pages[2].statusFlow.first { it == Page.State.Ready || it is Page.State.Error }
                    }
                    if (status is Page.State.Error) return null
                    return pages[2].stream!!.invoke().bufferedReader().use { it.readText() }
                } finally {
                    loader.recycle()
                }
            }
            assertEquals("original", readThirdPage())
            edition = 16
            assertEquals("edition-16-1", readThirdPage())
            assertEquals("edition-16-1", readThirdPage())
            edition = 4
            assertEquals("edition-4-2", readThirdPage())
            assertEquals("edition-4-2", readThirdPage())
            assertEquals(2, calls.get(2))
            coVerify(exactly = 2) { source.getPageList(any()) }
            // Upgrade with a previously unversioned cache. A good table but a failed
            // first transfer must not orphan the only offline copy of this page.
            hash = "a"
            failImage = true
            assertEquals(null, readThirdPage())
            failImage = false
            for (type in listOf("text/HTML; charset=utf-8", "application/json", "application/problem+json")) {
                wrongType = type
                assertEquals(null, readThirdPage())
            }
            wrongType = null
            offline = true
            assertEquals("edition-4-2", readThirdPage())
            offline = false
            assertEquals("edition-4-3", readThirdPage())
            assertEquals("edition-4-3", readThirdPage())
            hash = "b"
            assertEquals("edition-4-4", readThirdPage())
            assertEquals("edition-4-4", readThirdPage())
            hash = null
            assertEquals("edition-4-4", readThirdPage())
            hash = "a"
            assertEquals("edition-4-5", readThirdPage())
            offline = true
            assertEquals("edition-4-5", readThirdPage())
            assertEquals(5, calls.get(2))
            coVerify(exactly = 10) { source.getPageList(any()) }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun failedReplacementTableKeepsOldImagesReadOnlyUntilRetryValidatesTheNewTable() = runBlocking {
        Dispatchers.setMain(StandardTestDispatcher())
        val current = cachedBook(4, "b")
        val context = mockk<Context> { every { cacheDir } returns directory }
        val preferences = mockk<ReaderPreferences>()
        every { preferences.cacheSize } returns mockk {
            every { get() } returns "8"
            every { changes() } returns emptyFlow()
        }
        val cache = ChapterCache(context, Json, preferences)
        val base = "test/komga://book/test/7"
        val db = requireNotNull(current.chapter.toDomainChapter()).copy(url = base)
        cache.putPageSnapshot(db, CachedPageList(pages(4), "old", KomgaFileVersion("a")))
        cache.putReaderImageToCache("$base/pages/old/0", "old-0".toResponseBody(), { it }) {}
        val source = testSource()
        var broken = true
        coEvery { source.getPageList(any()) } coAnswers {
            if (broken) throw app.mihonsy.komga.data.KomgaPageListException()
            pages(4)
        }
        coEvery { source.transferReaderImage(any(), any(), any()) } coAnswers {
            val index = firstArg<Page>().index
            val response = Response.Builder().request(Request.Builder().url("https://fixture.invalid/").build())
                .protocol(Protocol.HTTP_1_1).code(200).message("OK").body("new-$index".toResponseBody()).build()
            response.use { thirdArg<(Response, () -> Unit) -> Unit>()(it) {} }
        }
        val loader = KomgaPageLoader(current, source, cache)
        try {
            withTimeout(5_000) {
                val pages = loader.getPages().onEach { it.chapter = current }
                current.state = ReaderChapter.State.Loaded(pages)
                loader.select(0)
                pages[0].statusFlow.first { it == Page.State.Ready }
                assertEquals("old-0", pages[0].stream!!.invoke().bufferedReader().use { it.readText() })
                pages[1].statusFlow.first { it is Page.State.Error }
                loader.setPrefetchPaused(true)
                loader.select(1)
                loader.retryPage(pages[1])
                pages[1].statusFlow.first { it is Page.State.Error }
                coVerify(exactly = 0) { source.transferReaderImage(any(), any(), any()) }
                assertEquals("old", cache.getPageSnapshot(db).imageGeneration)
                broken = false
                loader.retryPage(pages[1])
                pages[1].statusFlow.first { it == Page.State.Ready }
                assertEquals("new-1", pages[1].stream!!.invoke().bufferedReader().use { it.readText() })
                assertEquals(KomgaFileVersion("b"), cache.getPageSnapshot(db).fileVersion)
                assertFalse(cache.isImageInCache("$base/pages/old/1"))
                loader.select(0)
                pages[0].statusFlow.first { it == Page.State.Ready }
                assertEquals("new-0", pages[0].stream!!.invoke().bufferedReader().use { it.readText() })
                assertEquals("old-0", cache.getImageFile("$base/pages/old/0").readText())
            }
        } finally {
            loader.recycle()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun retryRedrawsTheVisiblePageAndItsNeighbourEvenIfTheUiMissedEveryLoadingState() = runTest {
        val chapter = cachedBook(4, "b")
        val source = imageSource(mutableListOf())
        var broken = true
        coEvery { source.getPageList(any()) } coAnswers {
            if (broken) throw app.mihonsy.komga.data.KomgaPageListException()
            pages(4)
        }
        // Let transfers finish without dispatching a single UI callback.
        val io = StandardTestDispatcher(TestCoroutineScheduler())
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val cache = testImageCache()
        val loader = KomgaPageLoader(chapter, source, cache, dispatcher = io)
        chapter.pageLoader = loader
        try {
            val base = "test/komga://book/test/7"
            val db = requireNotNull(chapter.chapter.toDomainChapter()).copy(url = base)
            cache.putPageSnapshot(db, CachedPageList(pages(4), "old", KomgaFileVersion("a")))
            for (index in 0..1) {
                cache.putReaderImageToCache("$base/pages/old/$index", "old-$index".toResponseBody(), { it }) {}
            }
            val slots = loader.getPages().onEach { it.chapter = chapter }
            chapter.state = ReaderChapter.State.Loaded(slots)
            loader.select(1)
            io.scheduler.runCurrent()
            assertTrue(slots[2].status is Page.State.Error)

            val progress = RenderedPageProgress()
            progress.select(slots[1], null)
            val draws = List(2) { mutableListOf<String>() }
            for (page in slots.take(2)) {
                backgroundScope.launch {
                    page.displayStatus(loader).collectLatest { state ->
                        if (state == Page.State.Ready) {
                            draws[page.index] += page.stream!!.invoke().bufferedReader().use { it.readText() }
                            progress.render(page, null)
                        }
                    }
                }
            }
            testScheduler.runCurrent()
            assertEquals(2, progress.visiblePosition(slots[1])?.page)
            assertEquals(listOf(listOf("old-0"), listOf("old-1")), draws)

            broken = false
            loader.retryPage(slots[2])
            io.scheduler.runCurrent()
            assertTrue(slots.take(3).all { it.status == Page.State.Ready })
            assertNull(progress.visiblePosition(slots[1]))
            assertNull(progress.select(slots[0], null))
            assertNull(progress.select(slots[1], null))

            testScheduler.runCurrent()
            assertEquals(listOf(listOf("old-0", "new-0"), listOf("old-1", "new-1")), draws)
            assertEquals(2, progress.visiblePosition(slots[1])?.page)
            assertEquals(1, progress.select(slots[0], null)?.page)
        } finally {
            loader.recycle()
            io.scheduler.runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun ordinaryPagesKeepTheirOriginalDisplayFlow() {
        val page = ReaderPage(0)
        assertSame(page.statusFlow, page.displayStatus(mockk<PageLoader>()))
    }

    private fun testImageCache(): ChapterCache {
        val context = mockk<Context> { every { cacheDir } returns directory }
        val preferences = mockk<ReaderPreferences>()
        every { preferences.cacheSize } returns mockk {
            every { get() } returns "8"
            every { changes() } returns emptyFlow()
        }
        return ChapterCache(context, Json, preferences)
    }

    private fun imageSource(
        requests: MutableList<Int>,
        beforeResponse: suspend (Int) -> Unit = {},
    ) = testSource().also { source ->
        coEvery { source.transferReaderImage(any(), any(), any()) } coAnswers {
            val index = firstArg<Page>().index
            requests.add(index)
            beforeResponse(index)
            val response = Response.Builder().request(Request.Builder().url("https://fixture.invalid/").build())
                .protocol(Protocol.HTTP_1_1).code(200).message("OK").body("new-$index".toResponseBody()).build()
            response.use { thirdArg<(Response, () -> Unit) -> Unit>()(it) {} }
        }
    }

    @Test
    fun slowImagesStayReadyBeforeSixteenRapidSinglePageTurns() =
        checkTurns(1..16, expectedPeak = 4)

    @Test
    fun oneLateImageDoesNotDelayTheFollowingRapidTurns() =
        checkTurns(1..16, expectedPeak = 4, lateIndex = 5)

    @Test
    fun fasterImagesKeepTwoTransfersDuringRapidTurns() =
        checkTurns(1..16, expectedPeak = 2, latencyMs = 500)

    @Test
    fun slowerTurnsKeepTwoTransfersEvenWithSlowImages() =
        checkTurns(1..16, expectedPeak = 2, intervalMs = 650)

    @Test
    fun rapidTurnsRequireSinglePageOptInToExceedTwoTransfers() =
        checkTurns(1..4, expectedPeak = 2, singlePage = false)

    @Test
    fun manualRetryInTheForwardWindowWaitsForAnOrdinarySlot() =
        checkTurns(1..3, expectedPeak = 2, retryIndex = 7)

    @Test
    fun repeatedSelectionDoesNotRestartTheFifthImage() =
        checkTurns(1..3, expectedPeak = 4, reselect = true)

    @Test
    fun reversingChecksOnlyNewlyEnteredFilesAndRefillsWithoutInvalidatingASharedHalf() = runTest {
        withReadyWindow(trace = true) { loader, slots, cache, requests ->
            val page = slots[4]
            val half = InsertPage(page)
            val stream = requireNotNull(page.stream)
            val identity = page.renderIdentity
            val changes = mutableListOf<Page.State>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                page.displayStatus(loader).collect { changes += it }
            }
            val key = "$windowBase/pages/test/4"
            assertTrue(cache.getImageFile(key).delete())
            loader.select(7)
            // select() must not open files on the calling thread.
            verify(exactly = 1) { cache.isImageInCache(key) }
            testScheduler.runCurrent()
            assertEquals("new-4", stream().bufferedReader().use { it.readText() })
            loader.select(7)
            loader.loadPage(page)
            loader.select(6)
            testScheduler.runCurrent()
            assertEquals((0..12).toList() + 4, requests)
            verify(exactly = 2) { cache.isImageInCache(key) }
            verify(exactly = 2) { cache.isImageInCache("$windowBase/pages/test/5") }
            verify(exactly = requests.size) { cache.touchPageSnapshot(match { it.url == windowBase }) }
            assertSame(stream, page.stream)
            assertSame(stream, half.stream)
            assertSame(identity, page.renderIdentity)
            assertEquals(listOf(Page.State.Ready), changes)
        }
    }

    @Test
    fun aForegroundMissJoinsTheRunningRefillAndReceivesItsReadyState() = runTest {
        val release = CompletableDeferred<Unit>()
        withReadyWindow(refill = { if (it == 4) release.await() }) { loader, slots, cache, requests ->
            val page = slots[4]
            val stream = requireNotNull(page.stream)
            assertTrue(cache.getImageFile("$windowBase/pages/test/4").delete())
            loader.select(7)
            testScheduler.runCurrent()
            assertEquals(2, requests.count { it == 4 })
            assertEquals(Page.State.Ready, page.status)
            loader.select(4)
            assertThrows(CancellationException::class.java) { stream() }
            assertEquals(Page.State.Queue, page.status)
            release.complete(Unit)
            testScheduler.advanceUntilIdle()
            assertEquals(Page.State.Ready, page.status)
            assertEquals("new-4", stream().bufferedReader().use { it.readText() })
            assertEquals(2, requests.count { it == 4 })
        }
    }

    @Test
    fun pausedRechecksResumeOnceAndAnOfflineRefillCannotReplaceADecodedPageWithAnError() = runTest {
        var attempts = 0
        withReadyWindow(refill = {
            if (it == 4) when (++attempts) {
                1 -> awaitCancellation()
                2 -> throw IOException("offline")
                else -> Unit
            }
        }) { loader, slots, cache, _ ->
            val page = slots[4]
            val stream = requireNotNull(page.stream)
            assertTrue(cache.getImageFile("$windowBase/pages/test/4").delete())
            loader.select(7)
            testScheduler.runCurrent()
            assertEquals(1, attempts)
            loader.setPrefetchPaused(true)
            loader.select(6)
            testScheduler.runCurrent()
            assertEquals(1, attempts)
            loader.setPrefetchPaused(false)
            testScheduler.runCurrent()
            assertEquals(2, attempts)
            assertEquals(Page.State.Ready, page.status)
            assertSame(stream, page.stream)
            loader.select(4)
            assertThrows(CancellationException::class.java) { stream() }
            testScheduler.advanceUntilIdle()
            assertEquals(3, attempts)
            assertEquals(Page.State.Ready, page.status)
        }
    }

    @Test
    fun aRejectedEditionRefreshLeavesPreviouslyReadyFilesReadOnly() = runTest {
        withReadyWindow { loader, slots, cache, requests ->
            loader.reconcilePageCount(20, preloaded = true, version = KomgaFileVersion("replacement"))
            assertNull(loader.splitEdition)
            val file = cache.getImageFile("$windowBase/pages/test/4")
            assertTrue(file.delete())
            loader.select(7)
            testScheduler.advanceUntilIdle()
            assertEquals((0..12).toList(), requests)
            assertFalse(file.exists())
            assertEquals(Page.State.Ready, slots[4].status)
        }
    }

    @Test
    fun recheckingAMigratedImageKeepsItsSharedStreamButWritesOnlyTheScopedFile() = runTest {
        withReadyWindow(trace = true, legacy = true) { loader, slots, cache, requests ->
            val page = slots[4]
            val half = InsertPage(page)
            val stream = requireNotNull(half.stream)
            assertEquals("legacy", stream().bufferedReader().use { it.readText() })
            val old = cache.getImageFile("test/$oldBook/pages/test/4")
            assertTrue(old.delete())
            loader.select(7)
            testScheduler.advanceUntilIdle()
            assertEquals(1, requests.count { it == 4 })
            assertSame(stream, page.stream)
            assertEquals("new-4", stream().bufferedReader().use { it.readText() })
            assertFalse(old.exists())
            assertTrue(cache.getImageFile("$windowBase/pages/test/4").exists())
            verify(exactly = requests.size) { cache.touchPageSnapshot(match { it.url == "test/$oldBook" }) }
            verify(exactly = 0) { cache.touchPageSnapshot(match { it.url == windowBase }) }
        }
    }

    private val windowBase = "test/komga://book/test/7"
    private val oldBook = "komga://book/7"

    private suspend fun TestScope.withReadyWindow(
        trace: Boolean = false,
        legacy: Boolean = false,
        refill: suspend (Int) -> Unit = {},
        check: suspend (KomgaPageLoader, List<ReaderPage>, ChapterCache, List<Int>) -> Unit,
    ) {
        val io = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(io)
        val chapter = cachedBook(20)
        val cache = if (trace) spyk(testImageCache()) else testImageCache()
        val base = if (legacy) "test/$oldBook" else windowBase
        val db = requireNotNull(chapter.chapter.toDomainChapter()).copy(url = base)
        cache.putPageSnapshot(db, CachedPageList(pages(20), "test"))
        val requests = mutableListOf<Int>()
        var warm = false
        val source = imageSource(requests) { if (warm) refill(it) }
        coEvery { source.getPageList(any()) } throws app.mihonsy.komga.data.KomgaPageListException()
        if (legacy) {
            val book = chapter.chapter
            book.memo = JsonObject(book.memo + (KomgaDbBridge.LEGACY_CHAPTER to JsonPrimitive(oldBook)))
            every { source.forUrlOrNull(oldBook) } returns source
            cache.putReaderImageToCache("$base/pages/test/4", "legacy".toResponseBody(), { it }) {}
        }
        val loader = KomgaPageLoader(chapter, source, cache, dispatcher = io)
        chapter.pageLoader = loader
        try {
            val slots = loader.getPages().onEach { it.chapter = chapter }
            chapter.state = ReaderChapter.State.Loaded(slots)
            for (index in 0..8) {
                loader.select(index)
                testScheduler.runCurrent()
            }
            assertEquals((0..12).filterNot { legacy && it == 4 }, requests)
            warm = true
            check(loader, slots, cache, requests)
        } finally {
            loader.recycle()
            testScheduler.runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun reloadingAnEvictedVisibleFileDoesNotRequeueTheDisplacedFifthImage() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(io)
        val chapter = cachedBook(16)
        val pages = List(16) { ReaderPage(it).also { page -> page.chapter = chapter } }
        chapter.state = ReaderChapter.State.Loaded(pages)
        val requests = mutableListOf<Int>()
        val source = imageSource(requests) { if (it > 4) delay(950) }
        val cache = testImageCache()
        val loader = KomgaPageLoader(chapter, source, cache, dispatcher = io, nowMs = { testScheduler.currentTime })
        chapter.pageLoader = loader
        try {
            for (index in 0..3) {
                loader.select(index, singlePage = true)
                testScheduler.runCurrent()
                if (index < 3) testScheduler.advanceTimeBy(300)
            }
            assertEquals((0..8).toList(), requests)
            assertTrue(cache.getImageFile("test/komga://book/test/7/3").delete())
            assertThrows(CancellationException::class.java) { pages[3].stream!!.invoke() }
            testScheduler.advanceUntilIdle()
            assertEquals((0..8).toList() + 3, requests)
            assertEquals(Page.State.Ready, pages[3].status)
            assertEquals(Page.State.Queue, pages[8].status)
        } finally {
            loader.recycle()
            testScheduler.runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun repeatedJumpsKeepTheShorterWindowAndPrioritizeTheSelectedPage() =
        checkTurns(2..6 step 2, expectedPeak = 2)

    @Test
    fun pausingDuringSlowTransfersCancelsBothAndPreventsFurtherPrefetch() =
        checkTurns(1..2, expectedPeak = 2, pauseOn = 2)

    @Test
    fun pausingWithFourTransfersKeepsOnlyTheNewlySelectedImage() =
        checkTurns(1..4, expectedPeak = 4, pauseOn = 5)

    private fun checkTurns(
        turns: IntProgression,
        expectedPeak: Int,
        latencyMs: Long = 950,
        intervalMs: Long = 300,
        singlePage: Boolean = true,
        pauseOn: Int? = null,
        lateIndex: Int? = null,
        retryIndex: Int? = null,
        reselect: Boolean = false,
    ) = runTest {
        val io = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(io)
        val chapter = cachedBook(32)
        val pages = List(32) { ReaderPage(it).also { page -> page.chapter = chapter } }
        chapter.state = ReaderChapter.State.Loaded(pages)
        val requests = mutableListOf<Int>()
        var active = 0
        var peak = 0
        val source = imageSource(requests) { index ->
            // The opening window is warm before the network slows down.
            if (index > 4) {
                active++
                peak = maxOf(peak, active)
                try {
                    delay(if (index == lateIndex) 1300 else latencyMs)
                } finally {
                    active--
                }
            }
        }
        val loader = KomgaPageLoader(
            chapter, source, testImageCache(), dispatcher = io, nowMs = { testScheduler.currentTime },
        )
        chapter.pageLoader = loader
        try {
            fun select(index: Int) {
                if (singlePage) loader.select(index, singlePage = true) else loader.select(index)
                testScheduler.runCurrent()
            }
            select(0)
            assertEquals((0..4).toList(), requests)
            if (retryIndex != null) pages[retryIndex].publishKomgaStatus(Page.State.Error(IOException("offline")))
            for (index in turns) {
                testScheduler.advanceTimeBy(intervalMs)
                testScheduler.runCurrent()
                if (turns.step == 1) {
                    val expected = if (index == lateIndex) Page.State.DownloadImage else Page.State.Ready
                    assertEquals(
                        expected, pages[index].status, "Before selecting $index at ${testScheduler.currentTime} ms",
                    )
                }
                select(index)
                if (reselect) select(index)
            }
            val last = turns.last + when {
                turns.step != 1 -> 2
                expectedPeak == 4 && pauseOn == null -> 5
                else -> 4
            }
            if (retryIndex != null) {
                loader.retryPage(pages[retryIndex])
                testScheduler.runCurrent()
                assertEquals(Page.State.Queue, pages[retryIndex].status)
                assertEquals((0 until retryIndex).toList(), requests)
            }
            if (pauseOn != null) {
                // Select an in-flight image without advancing the clock, then stop the reader.
                if (pauseOn != turns.last) select(pauseOn)
                assertEquals(expectedPeak, active)
                loader.setPrefetchPaused(true)
                testScheduler.runCurrent()
                assertEquals(if (pauseOn > 4) 1 else 0, active)
                for (index in 5..last) {
                    if (index != pauseOn) assertEquals(Page.State.Queue, pages[index].status)
                }
            }
            testScheduler.advanceUntilIdle()
            assertEquals(expectedPeak, peak)
            assertEquals((0..last).toList(), requests.sorted())
            if (pauseOn == null) {
                assertTrue(pages.take(last + 1).all { it.status == Page.State.Ready })
                assertEquals("new-$last", pages[last].stream!!.invoke().bufferedReader().use { it.readText() })
            } else {
                assertEquals(Page.State.Ready, pages[pauseOn].status)
            }
        } finally {
            loader.recycle()
            testScheduler.runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun webtoonResumeRestoresTheBoundEndOfAPreloadedVolumeWithoutMovingItsWindow() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(io)
        val paused = MutableStateFlow(false)
        val chapter = cachedBook(20)
        val pages = List(20) { ReaderPage(it).also { page -> page.chapter = chapter } }
        chapter.state = ReaderChapter.State.Loaded(pages)
        val requests = mutableListOf<Int>()
        val source = imageSource(requests) { index ->
            if (index == 19 && requests.count { it == 19 } == 1) awaitCancellation()
        }
        val loader = KomgaPageLoader(chapter, source, testImageCache(), readerPaused = paused, dispatcher = io)
        chapter.pageLoader = loader
        try {
            loader.select(0, preloading = true)
            testScheduler.runCurrent()
            // The first strip of the current volume is selected. The previous volume's
            // last strip is also attached, far outside that loader's opening window.
            loader.loadPage(pages.last())
            testScheduler.runCurrent()
            assertEquals(Page.State.DownloadImage, pages.last().status)
            paused.value = true
            testScheduler.runCurrent()
            assertEquals(Page.State.Queue, pages.last().status)
            paused.value = false
            resumeWebtoonPage(pages.last()) { true }
            resumeWebtoonPage(pages.last()) { true }
            testScheduler.runCurrent()
            assertEquals(Page.State.Ready, pages.last().status)
            assertEquals(listOf(0, 1, 2, 3, 4, 19, 19), requests)
            assertEquals(Page.State.Queue, pages[18].status)
        } finally {
            loader.recycle()
            testScheduler.runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun webtoonResumeIgnoresRecycledDetachedSupersededAndSettledStrips() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(io)
        val chapter = cachedBook(20)
        val pages = List(20) { ReaderPage(it).also { page -> page.chapter = chapter } }
        chapter.state = ReaderChapter.State.Loaded(pages)
        val requests = mutableListOf<Int>()
        val loader = KomgaPageLoader(chapter, imageSource(requests), testImageCache(), dispatcher = io)
        chapter.pageLoader = loader
        try {
            loader.select(0, preloading = true)
            testScheduler.runCurrent()
            val initial = requests.toList()
            val destroyed = CoroutineScope(io)
            destroyed.resumeWebtoonPage(pages[19]) { true }
            destroyed.cancel()
            resumeWebtoonPage(pages[18]) { false }
            resumeWebtoonPage(pages[17]) { true }
            pages[17].resetForReplacement()
            resumeWebtoonPage(ReaderPage(16).also { it.chapter = chapter }) { true }
            resumeWebtoonPage(pages[15]) { true }
            val failure = Page.State.Error(IOException("offline"))
            pages[15].status = failure
            resumeWebtoonPage(pages[15]) { error("No automatic retry") }
            resumeWebtoonPage(pages.first()) { error("Already ready") }
            testScheduler.runCurrent()
            assertEquals(initial, requests)
            assertEquals(failure, pages[15].status)
            assertEquals(Page.State.Queue, pages[19].status)
            // A cached holder can reattach without another bind.
            resumeWebtoonPage(pages[18]) { true }
            testScheduler.runCurrent()
            assertEquals(initial + 18, requests)
        } finally {
            loader.recycle()
            testScheduler.runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun resumeRestartsOnlyTheMissingOuterScanThatIsStillBound() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(io)
        val paused = MutableStateFlow(false)
        val chapter = cachedBook(12)
        val pages = List(12) { ReaderPage(it).also { page -> page.chapter = chapter } }
        chapter.state = ReaderChapter.State.Loaded(pages)
        val requests = mutableListOf<Int>()
        val source = imageSource(requests) { index ->
            if (index == 3 && requests.count { it == 3 } == 1) awaitCancellation()
        }
        val loader = KomgaPageLoader(chapter, source, testImageCache(), readerPaused = paused, dispatcher = io)
        chapter.pageLoader = loader
        try {
            loader.select(5)
            testScheduler.runCurrent()
            val normal = listOf(5, 6, 7, 4, 8, 9)
            assertEquals(normal, requests)
            loader.loadPage(pages[3])
            testScheduler.runCurrent()
            paused.value = true
            testScheduler.runCurrent()
            assertEquals(Page.State.Queue, pages[3].status)
            paused.value = false
            testScheduler.runCurrent()
            pages[5].resumeScanNeighbours { false }
            ReaderPage(5).also { it.chapter = chapter }.resumeScanNeighbours { true }
            testScheduler.runCurrent()
            assertEquals(normal + 3, requests)

            pages[5].resumeScanNeighbours { true }
            pages[5].resumeScanNeighbours { true }
            testScheduler.runCurrent()
            assertEquals(normal + 3 + 3, requests)
            assertEquals(Page.State.Ready, pages[3].status)
            assertEquals(Page.State.Ready, pages[7].status)
        } finally {
            loader.recycle()
            testScheduler.runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun selectingAnotherPageBeforeAStoppedPreloadStartsDoesNotStrandReadAhead() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(io)
        val paused = MutableStateFlow(true)
        val chapter = cachedBook(16)
        val requests = mutableListOf<Int>()
        val loader = KomgaPageLoader(
            chapter, imageSource(requests), testImageCache(), readerPaused = paused, dispatcher = io,
        )
        try {
            val pages = List(16) { ReaderPage(it).also { page -> page.chapter = chapter } }
            chapter.state = ReaderChapter.State.Loaded(pages)
            loader.select(1, preloading = true)
            loader.select(9)
            testScheduler.runCurrent()
            assertEquals(listOf(9), requests)
            paused.value = false
            testScheduler.runCurrent()
            assertEquals(listOf(9, 10, 11, 8, 12, 13), requests)
        } finally {
            loader.recycle()
            testScheduler.runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun aReplacementInheritsTheStoppedReaderAndUnsubscribesTheOldLoader() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(io)
        val paused = MutableStateFlow(false)
        val chapter = cachedBook(6, "edition-a")
        val requests = mutableListOf<Int>()
        val source = imageSource(requests)
        coEvery { source.getPageList(any()) } returns pages(6)
        val loader = KomgaPageLoader(chapter, source, testImageCache(), readerPaused = paused, dispatcher = io)
        chapter.pageLoader = loader
        try {
            chapter.state = ReaderChapter.State.Loaded(loader.getPages().onEach { it.chapter = chapter })
            paused.value = true
            loader.reconcilePageCount(6, preloaded = true, version = KomgaFileVersion("edition-b"))
            assertTrue(loader.isRecycled)
            val replacement = chapter.pageLoader as KomgaPageLoader
            replacement.select(2)
            testScheduler.runCurrent()
            assertEquals(1, paused.subscriptionCount.value)
            assertEquals(listOf(2), requests)
            assertEquals("new-2", chapter.pages!![2].stream!!.invoke().bufferedReader().use { it.readText() })
            paused.value = false
            testScheduler.runCurrent()
            assertEquals(listOf(2, 3, 4, 1, 5), requests)
        } finally {
            chapter.pageLoader?.recycle()
            testScheduler.runCurrent()
            Dispatchers.resetMain()
        }
        assertEquals(0, paused.subscriptionCount.value)
    }

    @Test
    fun stoppedReaderPausesLatePreloadsButKeepsSelectedPagesAndResumesTheFullWindow() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val cache = testImageCache()
        val chapter = cachedBook(12)
        val pages = List(12) { ReaderPage(it).also { page -> page.chapter = chapter } }
        chapter.state = ReaderChapter.State.Loaded(pages)
        val requests = mutableListOf<Int>()
        val source = imageSource(requests) { index ->
            if (requests.size == 1 || index == 3 && requests.count { it == 3 } == 1) awaitCancellation()
        }
        val paused = MutableStateFlow(true)
        val loader = KomgaPageLoader(chapter, source, cache, readerPaused = paused, dispatcher = io)
        try {
            // A neighboring chapter finished loading its page list after Home.
            loader.loadPage(pages[1])
            loader.select(2, preloading = true)
            testScheduler.runCurrent()
            assertTrue(requests.isEmpty())
            paused.value = false
            testScheduler.runCurrent()
            assertEquals(listOf(2), requests)

            // Resume before the old opening request's cancellation has completed.
            paused.value = true
            paused.value = false
            testScheduler.runCurrent()
            assertEquals(listOf(2, 2, 3), requests)
            paused.value = true
            testScheduler.runCurrent()
            assertEquals(Page.State.Queue, pages[3].status)

            // The actual selection can still load a spread, including a cache hit.
            loader.select(2, 3)
            loader.select(9, preloading = true)
            loader.loadPage(pages[4])
            testScheduler.runCurrent()
            assertEquals(listOf(2, 2, 3, 3), requests)
            assertEquals(Page.State.Ready, pages[2].status)
            assertEquals(Page.State.Ready, pages[3].status)
            paused.value = false
            testScheduler.runCurrent()
            assertEquals(setOf(1, 2, 3, 4, 5), requests.toSet())
            loader.select(4, 5)
            testScheduler.runCurrent()
            assertEquals((1..9).toSet(), requests.toSet())
        } finally {
            loader.recycle()
            testScheduler.runCurrent()
            Dispatchers.resetMain()
        }
        assertEquals(0, paused.subscriptionCount.value)
    }

    @Test
    fun visibleTransferPassesSlowPrefetchAndEvictedPageRecoversAfterReconnect() = runBlocking {
        Dispatchers.setMain(StandardTestDispatcher())
        val context = mockk<Context> { every { cacheDir } returns directory }
        val preferences = mockk<ReaderPreferences>()
        every { preferences.cacheSize } returns mockk {
            every { get() } returns "8"
            every { changes() } returns emptyFlow()
        }
        val cache = ChapterCache(context, Json, preferences)
        val chapter = ReaderChapter(mockk<Chapter> { every { url } returns "book" })
        val pages = List(3) { ReaderPage(it).also { page -> page.chapter = chapter } }
        chapter.state = ReaderChapter.State.Loaded(pages)
        val slowStarted = CompletableDeferred<Unit>()
        val releaseSlow = CompletableDeferred<Unit>()
        val attempts = AtomicIntegerArray(3)
        val source = testSource()
        coEvery { source.transferReaderImage(any(), any(), any()) } coAnswers {
            val index = firstArg<Page>().index
            val attempt = attempts.incrementAndGet(index)
            if (index == 1) {
                slowStarted.complete(Unit)
                releaseSlow.await()
            }
            if (index == 2 && attempt == 2) throw secondArg<(IOException) -> IOException>()(IOException("offline"))
            val response = Response.Builder().request(Request.Builder().url("https://fixture.invalid/").build())
                .protocol(Protocol.HTTP_1_1).code(200).message("OK").body("page-$index-$attempt".toResponseBody()).build()
            response.use { thirdArg<(Response, () -> Unit) -> Unit>()(it) {} }
        }
        val loader = KomgaPageLoader(chapter, source, cache)
        try {
            withTimeout(10_000) {
                loader.select(0)
                slowStarted.await()
                loader.select(2)
                pages[2].statusFlow.first { it == Page.State.Ready }
                assertFalse(releaseSlow.isCompleted)
                assertEquals("page-2-1", pages[2].stream!!.invoke().bufferedReader().use { it.readText() })
                assertTrue(cache.getImageFile("test/book/2").delete())
                assertThrows(CancellationException::class.java) { pages[2].stream!!.invoke() }
                pages[2].statusFlow.first { it is Page.State.Error }
                assertFalse(cache.isImageInCache("test/book/2"))
                assertTrue(loader.retryPageAutomatically(pages[2]))
                pages[2].statusFlow.first { it == Page.State.Ready }
                assertEquals("page-2-3", pages[2].stream!!.invoke().bufferedReader().use { it.readText() })
                assertEquals(3, attempts.get(2))
                assertEquals(1, attempts.get(1))
            }
        } finally {
            loader.recycle()
            releaseSlow.complete(Unit)
            Dispatchers.resetMain()
        }
    }
}
