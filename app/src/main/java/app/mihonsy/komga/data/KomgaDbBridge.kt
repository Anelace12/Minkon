package app.mihonsy.komga.data

import app.mihonsy.komga.source.KomgaSource
import android.app.Application
import app.mihonsy.komga.data.sync.ProgressJournal
import app.mihonsy.komga.data.sync.Position
import app.mihonsy.komga.data.model.BookDto
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tachiyomi.domain.chapter.model.ChapterUpdate
import app.mihonsy.komga.data.model.SeriesDto
import app.mihonsy.komga.data.model.SeriesMetadataDto
import app.mihonsy.komga.data.model.combinedTags
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import kotlinx.serialization.json.JsonObject
import mihon.core.common.extensions.EMPTY
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.repository.MangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Komiho V2 (R-1): writes Komga data into Mihon's local DB so the native
 * MihonSY reader can consume it (reader resolves manga/chapter by DB ids).
 *
 * The DB is only a cache/adaptation layer — Komga remains the source of truth.
 */
object KomgaDbBridge {

    internal const val LEGACY_CHAPTER = "komgaLegacyChapter"
    private val mangaLock = Mutex()
    private val chapterLock = Mutex()

    private val mangaRepository: MangaRepository by lazy { Injekt.get() }
    private val chapterRepository: ChapterRepository by lazy { Injekt.get() }

    /** Only the cached chapters of this specific account can have a stale local journal. */
    internal suspend fun cachedSeriesMarks(
        client: KomgaApiClient,
        seriesId: String,
        completed: Boolean,
    ): Map<String, Position> {
        val manga = mangaRepository.getMangaByUrlAndSourceId(client.seriesUrl(seriesId), KomgaSource.ID)
            ?: return emptyMap()
        val prefix = client.bookUrl("")
        return chapterRepository.getChapterByMangaId(manga.id)
            .filter { it.url.startsWith(prefix) }
            .associate { chapter ->
                chapter.url to if (completed) Position(KomgaNameCache.pageCount(chapter.memo), true) else Position()
            }
    }

    /**
     * Returns the DB manga for a Komga series, inserting it on first visit.
     *
     * [metadata] 是 Komga series metadata，用来一次带出两样东西：
     *  - 阅读方向 → 顺带落库（见 [applyReadingMode]）。**必须在同步期写**：已下载的书走离线优先的
     *    打开路径（不联网、拿不到 metadata），只能靠这里写过的值，否则会退回「按图片比例自动判定」。
     *  - `genres + tags` → 落进 ogGenre。`Manga.mangaType()` 靠标签里的 webtoon / long strip 判条漫，
     *    而这条判断在**打开阅读器之前**就生效（优先于按比例探测）。
     */
    suspend fun ensureManga(client: KomgaApiClient, series: SeriesDto): Manga =
        ensureManga(client, series.id, series.name, series.metadata, series.url)

    suspend fun ensureManga(
        client: KomgaApiClient,
        seriesId: String,
        seriesName: String,
        metadata: SeriesMetadataDto? = null,
        seriesUrl: String? = null,
    ): Manga = mangaLock.withLock {
        val url = client.seriesUrl(seriesId)
        // Komga 系列缩略图 URL：聚合页 Komga 卡片封面、历史行的封面都依赖它
        // （history 查询 join mangas.thumbnail_url = ogThumbnailUrl）。
        val thumb = client.seriesThumbnailUrl(seriesId)
        val genres = metadata?.combinedTags().orEmpty()
        val existing = mangaRepository.getMangaByUrlAndSourceId(url, KomgaSource.ID)
        val manga = if (existing != null) {
            // 补全：早期插入的记录既没有封面也没有标签（ogThumbnailUrl / ogGenre 为 null）。
            // 标签必须补 —— 缺了就只能退回按图片比例探测（晚一两页才切模式）。
            val needThumb = existing.thumbnailUrl.isNullOrBlank()
            val needGenre = genres.isNotEmpty() && existing.ogGenre.isNullOrEmpty()
            val names = KomgaNameCache.series(existing.memo, metadata, seriesUrl)
            val renamed = metadata != null && seriesName.isNotBlank() && existing.ogTitle != seriesName
            if (needThumb || needGenre || names != existing.memo || renamed) {
                mangaRepository.update(
                    MangaUpdate(
                        id = existing.id,
                        title = seriesName.takeIf { renamed },
                        memo = names.takeIf { it != existing.memo },
                        thumbnailUrl = thumb.takeIf { needThumb },
                        genre = genres.takeIf { needGenre },
                    ),
                )
                mangaRepository.getMangaByUrlAndSourceId(url, KomgaSource.ID) ?: existing
            } else {
                existing
            }
        } else {
            mangaRepository.insertNetworkManga(
                listOf(
                    Manga(
                        id = 0,
                        source = KomgaSource.ID,
                        favorite = false,
                        lastUpdate = 0,
                        nextUpdate = 0,
                        fetchInterval = -1,
                        dateAdded = System.currentTimeMillis(),
                        viewerFlags = 0,
                        chapterFlags = 0,
                        coverLastModified = 0,
                        url = url,
                        ogTitle = seriesName,
                        ogArtist = null,
                        ogAuthor = null,
                        ogThumbnailUrl = thumb,
                        ogDescription = null,
                        ogGenre = genres.ifEmpty { null },
                        ogStatus = 0,
                        updateStrategy = eu.kanade.tachiyomi.source.model.UpdateStrategy.ALWAYS_UPDATE,
                        initialized = true,
                        lastModifiedAt = 0,
                        favoriteModifiedAt = null,
                        version = 1,
                        notes = "",
                        memo = KomgaNameCache.series(JsonObject.EMPTY, metadata, seriesUrl),
                    ),
                ),
            ).first()
        }
        metadata?.readingDirection?.let { applyReadingMode(manga, it) }
        manga
    }

    /**
     * Inserts all books of a series as chapters of [mangaId] (incremental —
     * already-present books are skipped). Returns the full chapter list.
     */
    suspend fun ensureChapters(
        client: KomgaApiClient,
        seriesId: String,
        mangaId: Long,
    ): List<Chapter> {
        var page = 0
        do {
            val response = client.getSeriesBooks(seriesId, page = page, size = 200)
            addBooks(client, mangaId, response.content)
            page++
        } while (page < response.totalPages)
        return chapterRepository.getChapterByMangaId(mangaId)
    }

    /** Keep the identity referenced by history and bookmarks. If a scoped row already
     * exists, leave both rows untouched rather than merging unrelated history. */
    internal suspend fun scopeLegacyChapter(client: KomgaApiClient, bookId: String, legacy: Chapter): Chapter =
        chapterLock.withLock {
            val key = client.bookUrl(bookId)
            val chapter = requireNotNull(chapterRepository.getChapterById(legacy.id))
            if (chapter.url == key) return@withLock chapter
            check(chapter.url == KomgaSource.BOOK_URL_PREFIX + bookId && bookId.isNotBlank() && '/' !in bookId)
            val owner = KomgaPreferences(Injekt.get<Application>()).connections().singleOrNull()
            check(owner?.readerScope() == client.readerScope)
            if (chapterRepository.getChapterByUrl(key).isNotEmpty() ||
                chapterRepository.getChapterByUrl(chapter.url).singleOrNull()?.id != legacy.id
            ) return@withLock chapter
            val memo = JsonObject(chapter.memo + (LEGACY_CHAPTER to kotlinx.serialization.json.JsonPrimitive(chapter.url)))
            chapterRepository.update(ChapterUpdate(chapter.id, url = key, memo = memo))
            requireNotNull(chapterRepository.getChapterById(chapter.id))
        }

    suspend fun ensureBook(client: KomgaApiClient, mangaId: Long, book: BookDto, catalogAvailable: Boolean = true): Chapter = chapterLock.withLock {
        val url = client.bookUrl(book.id)
        val existing = chapterRepository.getChapterByUrlAndMangaId(url, mangaId)
        saveBooks(client, mangaId, listOf(book), if (existing != null) mapOf(url to existing) else emptyMap(), catalogAvailable)
        requireNotNull(chapterRepository.getChapterByUrlAndMangaId(url, mangaId))
    }

    /** Update only cached naming fields from already-fetched DTOs; never re-fetch or alter progress. */
    suspend fun refreshLegacyNames(mangaId: Long, chapterId: Long, series: SeriesDto?, book: BookDto?) {
        if (series != null) mangaLock.withLock {
            val stored = mangaRepository.getMangaById(mangaId)
            val names = KomgaNameCache.series(stored.memo, series.metadata, series.url)
            if (names != stored.memo) mangaRepository.update(MangaUpdate(id = mangaId, memo = names))
        }
        if (book != null) chapterLock.withLock {
            val stored = chapterRepository.getChapterById(chapterId) ?: return
            val names = KomgaNameCache.book(stored.memo, book)
            if (names != stored.memo) chapterRepository.update(ChapterUpdate(id = chapterId, memo = names))
        }
    }

    private suspend fun addBooks(client: KomgaApiClient, mangaId: Long, books: List<BookDto>) = chapterLock.withLock {
        saveBooks(client, mangaId, books, chapterRepository.getChapterByMangaId(mangaId).associateBy { it.url })
    }

    private suspend fun saveBooks(client: KomgaApiClient, mangaId: Long, books: List<BookDto>, existing: Map<String, Chapter>, catalogAvailable: Boolean = true) {
        val inserts = mutableListOf<Chapter>()
        val updates = mutableListOf<ChapterUpdate>()
        books.sortedBy { it.number ?: Int.MAX_VALUE }.forEachIndexed { index, book ->
            val url = client.bookUrl(book.id)
            val old = existing[url]
            val oldMemo = old?.memo ?: JsonObject.EMPTY
            val names = KomgaNameCache.book(oldMemo, book, catalogAvailable)
            if (old == null) {
                inserts += Chapter.create().copy(
                    mangaId = mangaId,
                    url = url,
                    name = book.name,
                    chapterNumber = (book.number ?: index + 1).toDouble(),
                    dateFetch = System.currentTimeMillis(),
                    memo = names,
                )
            } else if (catalogAvailable && (names != old.memo || book.name != old.name)) {
                updates += ChapterUpdate(id = old.id, name = book.name, memo = names)
            }
        }
        if (inserts.isNotEmpty()) chapterRepository.addAll(inserts)
        if (updates.isNotEmpty()) chapterRepository.updateAll(updates)
        if (!catalogAvailable) return
        val journal = ProgressJournal(Injekt.get<Application>())
        journal.seedAll(books.associate { client.bookUrl(it.id) to Position.from(it) })
    }

    /**
     * Applies the Komga series reading direction to the manga's per-manga
     * reading mode, so the native reader opens with the matching mode —
     * no aspect-ratio auto-detection needed (that path only kicks in as a
     * fallback and switches mode a page or two late).
     *
     * Komga ReadingDirection values: LEFT_TO_RIGHT / RIGHT_TO_LEFT / VERTICAL / WEBTOON.
     * Only applies when the user hasn't set a custom per-manga mode yet
     * (viewerFlags ReadingMode bits == 0).
     */
    suspend fun applyReadingMode(manga: Manga, readingDirection: String?) {
        val mode = when (readingDirection) {
            "LEFT_TO_RIGHT" -> ReadingMode.LEFT_TO_RIGHT
            "RIGHT_TO_LEFT" -> ReadingMode.RIGHT_TO_LEFT
            "VERTICAL", "WEBTOON" -> ReadingMode.WEBTOON // Komga vertical/webtoon = continuous scroll
            else -> return
        }
        val currentMode = manga.viewerFlags and ReadingMode.MASK.toLong()
        if (currentMode == 0L && !Injekt.get<eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences>().seriesFollowsDefault(manga.id).get()) {
            mangaRepository.update(MangaUpdate(id = manga.id, viewerFlags = manga.viewerFlags or mode.flagValue.toLong()))
        }
    }
}
