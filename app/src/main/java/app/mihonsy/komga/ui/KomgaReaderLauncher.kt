package app.mihonsy.komga.ui

import android.app.AlertDialog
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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.repository.MangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.coroutines.resume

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
    )

    internal suspend fun open(
        context: Context,
        client: KomgaApiClient,
        bookId: String,
        summary: BookDto? = null,
        knownSeries: SeriesDto? = null,
        localSummary: Boolean = false,
        recent: RecentOpen? = null,
    ) {
        val openedAt = SystemClock.uptimeMillis()
        recordOpeningStage(openedAt, "open-click")
        val key = client.bookUrl(bookId)
        val chapters = Injekt.get<ChapterRepository>()
        val journal = ProgressJournal(context)
        val downloads = KomgaDownloadStore(context, client.readerScope)
        val offline = downloads.getStatus(bookId)?.takeIf { downloads.isDownloaded(bookId) }
        val matchingSummary = summary?.takeIf { it.id == bookId }
        val local = chapters.getChapterByUrl(key).firstOrNull() ?: recent
            ?.takeIf { matchingSummary == null }
            ?.let { chapters.getChapterById(it.chapterId) }
            ?.takeIf {
                it.url == KomgaSource.BOOK_URL_PREFIX + bookId &&
                    KomgaPreferences(context).connections().singleOrNull()?.readerScope() == client.readerScope
            }
        val cachedRecent = recent != null && matchingSummary == null && local != null
        val book = when {
            offline != null -> BookDto(id = bookId, name = offline.bookName.ifBlank { bookId }, number = offline.number,
                seriesId = offline.seriesId, seriesTitle = offline.seriesName)
            matchingSummary != null -> matchingSummary
            cachedRecent -> BookDto(id = bookId, name = requireNotNull(local).name)
            else -> client.getBook(bookId)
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
        val catalogAvailable = offline == null && !localSummary && !cachedRecent
        val chapter = if (catalogAvailable || local == null) {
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
        val progress = if (catalogAvailable) journal.observed(key, Position.from(book)) else journal.read(key)
        val conflict = progress.conflict
        if (conflict != null && progress.pending != null) {
            val localChoice = choosePosition(context, progress.pending, conflict) ?: return
            journal.resolve(key, conflict, localChoice)
        }
        val saved = journal.read(key)
        val position = saved.pending ?: saved.baseline
        // A cold shelf may be the only local record of a server-side resume position.
        // Use that page for this launch without treating a stale snapshot as a sync baseline.
        val cachedPage = if ((localSummary || recent != null && !catalogAvailable) && local?.read != true) {
            recent?.page ?: local?.lastPageRead?.takeIf { it > 0 }?.toInt()
                ?: matchingSummary?.readProgress?.takeUnless { it.completed }?.let { (it.page - 1).coerceAtLeast(0) }
        } else null
        val page = komgaOpeningPage(position, recent?.fromStart == true, cachedPage)
        if (position != null) {
            chapters.update(ChapterUpdate(chapter.id, read = position.completed, lastPageRead = (position.page - 1).coerceAtLeast(0).toLong()))
        }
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

    private suspend fun choosePosition(context: Context, local: Position, remote: Position): Boolean? =
        withContext(Dispatchers.Main.immediate) {
            fun label(position: Position) = when {
                position.completed -> "已读完（第 ${position.page} 页）"
                position.page == 0 -> "未读"
                else -> "第 ${position.page} 页"
            }
            suspendCancellableCoroutine { continuation ->
                val dialog = AlertDialog.Builder(context)
                    .setTitle("选择阅读进度")
                    .setMessage("离线期间两端都修改了这本书的进度。")
                    .setPositiveButton("本机 · ${label(local)}") { _, _ -> continuation.resume(true) }
                    .setNegativeButton("服务器 · ${label(remote)}") { _, _ -> continuation.resume(false) }
                    .setOnCancelListener { continuation.resume(null) }
                    .show()
                continuation.invokeOnCancellation { dialog.window?.decorView?.post { dialog.dismiss() } }
            }
        }
}

internal fun komgaOpeningPage(position: Position?, fromStart: Boolean, cachedPage: Int?): Int? = when {
    fromStart -> 0
    position == null -> cachedPage
    position.completed -> null
    else -> (position.page - 1).coerceAtLeast(0)
}
