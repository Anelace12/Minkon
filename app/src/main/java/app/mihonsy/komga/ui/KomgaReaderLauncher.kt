package app.mihonsy.komga.ui

import android.content.Context
import android.os.SystemClock
import android.util.Log
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaDbBridge
import app.mihonsy.komga.data.KomgaNameCache
import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.download.KomgaDownloadStore
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.SeriesDto
import app.mihonsy.komga.data.readerScope
import app.mihonsy.komga.data.sync.Position
import app.mihonsy.komga.data.sync.ProgressJournal
import app.mihonsy.komga.source.KomgaSource
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.history.repository.ResumeChapter
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.repository.MangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

object KomgaReaderLauncher {
    const val OPENED_AT = "app.minkon.reader.KOMGA_OPEN_UPTIME"
    const val OPENING_TITLE = "app.minkon.reader.KOMGA_OPEN_TITLE"

    internal fun recordOpeningStage(openedAt: Long, stage: String, details: String = "") {
        Log.d("MinkonFrame", "$stage elapsedMs=${SystemClock.uptimeMillis() - openedAt} trace=$openedAt$details")
    }

    internal data class RecentOpen(
        val chapterId: Long,
        val page: Int,
        val title: String,
        val fromStart: Boolean,
        val chapterUrl: String? = null,
    )

    internal suspend fun open(
        context: Context,
        client: KomgaApiClient,
        bookId: String,
        summary: BookDto? = null,
        knownSeries: SeriesDto? = null,
        localSummary: Boolean = false,
        recent: RecentOpen? = null,
        openedAt: Long = SystemClock.uptimeMillis(),
        startup: ResumeChapter? = null,
    ) = withContext(Dispatchers.IO) {
        recordOpeningStage(openedAt, "open-click")
        val key = client.bookUrl(bookId)
        val chapters = Injekt.get<ChapterRepository>()
        val journal = ProgressJournal(context)
        val requested = recent?.chapterUrl?.let { url ->
            val stored = requireNotNull(chapters.getChapterById(recent.chapterId))
            check(stored.url == url || stored.url == key)
            if (stored.url != key) {
                check(canMigrateLegacyBook(
                    stored.url, bookId, client.readerScope, KomgaPreferences(context).connections().map { it.readerScope() },
                ))
            }
            stored
        }
        val local = requested ?: chapters.getChapterByUrl(key).firstOrNull()
        val legacy = local != null && local.url != key
        val saved = if (legacy) null else journal.read(key)
        val position = saved?.localPosition
        if (startup != null) {
            check(local != null && local.id == startup.chapterId && local.mangaId == startup.mangaId && !local.read)
            check(startup.resumePage(visible = true, position = saved?.openingPosition) != null)
        }
        // A local chapter needs neither a SAF download probe nor a catalogue request.
        // ChapterLoader validates the selected account's download when routing the book.
        val offline = if (local == null) {
            val downloads = KomgaDownloadStore(context, client.readerScope)
            downloads.getStatus(bookId)?.takeIf { downloads.isDownloaded(bookId) }
        } else null
        val matchingSummary = summary?.takeIf { it.id == bookId }
        val cachedChapter = local != null && (matchingSummary == null || legacy || recent != null)
        val book = when {
            offline != null -> BookDto(id = bookId, name = offline.bookName.ifBlank { bookId }, number = offline.number,
                seriesId = offline.seriesId, seriesTitle = offline.seriesName)
            matchingSummary != null -> matchingSummary
            cachedChapter -> BookDto(id = bookId, name = requireNotNull(local).name)
            else -> client.getBook(bookId, cancelThroughBody = true).also { check(it.id == bookId) }
        }
        val manga = if (local != null) {
            requireNotNull(Injekt.get<GetManga>().await(local.mangaId))
        } else {
            val seriesId = requireNotNull(book.seriesId?.takeIf { it.isNotBlank() }) { "书缺少 seriesId" }
            Injekt.get<MangaRepository>().getMangaByUrlAndSourceId(client.seriesUrl(seriesId), KomgaSource.ID)
                ?: run {
                    val series = knownSeries?.takeIf { it.id == seriesId }
                    val title = series?.name ?: book.seriesTitle?.takeIf { it.isNotBlank() }
                    if (title != null || offline != null) {
                        KomgaDbBridge.ensureManga(client, seriesId, title ?: seriesId, series?.metadata, series?.url)
                    } else {
                        client.getSeriesDetail(seriesId).let { KomgaDbBridge.ensureManga(client, it) }
                    }
                }
        }
        val catalogAvailable = offline == null && !localSummary && !cachedChapter
        val chapter = if (legacy) {
            check(manga.source == KomgaSource.ID)
            KomgaDbBridge.scopeLegacyChapter(client, bookId, requireNotNull(local))
        } else if (catalogAvailable || local == null) {
            KomgaDbBridge.ensureBook(client, manga.id, book, catalogAvailable)
        } else {
            local
        }
        // A fast/offline open can reuse existing DB rows even when the calling screen already has better names.
        val seriesNames = knownSeries?.takeIf {
            !localSummary && it.id == book.seriesId && KomgaNameCache.series(manga.memo, it.metadata, it.url) != manga.memo
        }
        val bookNames = summary?.takeIf {
            offline != null && !localSummary && it.id == bookId && KomgaNameCache.book(chapter.memo, it) != chapter.memo
        }
        if (seriesNames != null || bookNames != null) {
            KomgaDbBridge.refreshLegacyNames(manga.id, chapter.id, seriesNames, bookNames)
        }
        // An old chapter owns its own position until it has actually rendered under
        // the new scope. A stale journal from another row cannot take it over.
        val resolved = if (legacy) null else position ?: journal.read(key).openingPosition
        val cachedPage = if (local?.read != true) {
            local?.lastPageRead?.takeIf { it > 0 || legacy }?.toInt() ?: recent?.page
                ?: matchingSummary?.readProgress?.takeUnless { it.completed }?.let { (it.page - 1).coerceAtLeast(0) }
        } else null
        // A user may mark a volume read after leaving it on page 13. A manual open should
        // agree with the finished status, not silently resurrect that old chapter position.
        val totalPages = if (resolved?.completed == true) {
            matchingSummary?.media?.pagesCount?.takeIf { it > 0 }
                ?: KomgaNameCache.pageCount(chapter.memo).takeIf { it > 0 }
                ?: resolved.page
        } else 0
        val page = komgaOpeningPage(resolved, recent?.fromStart == true, cachedPage, totalPages)
        // The reader persists progress only when the requested page has actually rendered.
        val titleBook = matchingSummary ?: book
        val seriesTitle = knownSeries?.takeIf { it.id == titleBook.seriesId }?.let(KomgaTitles::series)
            ?: titleBook.seriesTitle.orEmpty()
        val openingTitle = recent?.title ?: KomgaTitles.seriesVolumeLabel(seriesTitle, titleBook, KomgaTitles.current())
            .ifBlank { KomgaTitles.book(titleBook) }
        withContext(Dispatchers.Main.immediate) {
            recordOpeningStage(openedAt, "open-launch")
            context.startActivity(
                ReaderActivity.newIntent(context, manga.id, chapter.id, page, returnToCaller = recent != null)
                    .putExtra(OPENED_AT, openedAt)
                    .putExtra(OPENING_TITLE, openingTitle)
                    .putExtra(ReaderActivity.EXTRA_KOMGA_SERIES_ID, manga.url.substringAfterLast('/')),
            )
        }
    }
}

internal fun komgaOpeningPage(position: Position?, fromStart: Boolean, cachedPage: Int?, totalPages: Int = 0): Int? = when {
    fromStart -> 0
    position == null -> cachedPage
    position.completed -> totalPages.takeIf { it > 0 }?.minus(1)
    else -> (position.page - 1).coerceAtLeast(0)
}

internal fun canMigrateLegacyBook(url: String, id: String, scope: String, accounts: List<String>): Boolean =
    id.isNotBlank() && '/' !in id && url == KomgaSource.BOOK_URL_PREFIX + id &&
        scope.isNotBlank() && accounts.singleOrNull() == scope
