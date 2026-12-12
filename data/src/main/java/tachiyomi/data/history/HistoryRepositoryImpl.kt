package tachiyomi.data.history

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import kotlinx.coroutines.flow.Flow
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.data.Database
import tachiyomi.data.subscribeToList
import tachiyomi.domain.history.model.History
import tachiyomi.domain.history.model.HistoryUpdate
import tachiyomi.domain.history.model.HistoryWithRelations
import tachiyomi.domain.history.model.LocalHistoryItem
import tachiyomi.domain.history.repository.HistoryRepository
import tachiyomi.domain.history.repository.ResumeChapter

class HistoryRepositoryImpl(
    private val database: Database,
) : HistoryRepository {

    override suspend fun latestResumeChapter(sourceA: Long, sourceB: Long): ResumeChapter? =
        database.historyViewQueries.latestResumeChapter(sourceA, sourceB, ::ResumeChapter).awaitAsOneOrNull()

    override fun getHistory(query: String): Flow<List<HistoryWithRelations>> {
        return database.historyViewQueries
            .history(query, HistoryMapper::mapHistoryWithRelations)
            .subscribeToList()
    }

    // SY --> Komiho: 本地模式历史 tab —— 按来源过滤最近阅读。
    override fun getHistoryBySource(sourceId: Long): Flow<List<HistoryWithRelations>> {
        return database.historyViewQueries
            .historyBySource(sourceId, HistoryMapper::mapHistoryWithRelations)
            .subscribeToList()
    }

    override fun getHistoryBySourceDetailed(sourceId: Long): Flow<List<LocalHistoryItem>> {
        return database.historyViewQueries
            .historyBySourceDetailed(sourceId) { id, mangaId, chapterId, mangaTitle, thumbnailUrl, chapterName, chapterNumber, lastPageRead, chapterUrl, dateUpload, readAt, readDuration, mangaMemo, chapterMemo, totalPages, completed ->
                LocalHistoryItem(
                    id = id,
                    mangaId = mangaId,
                    chapterId = chapterId,
                    mangaTitle = mangaTitle,
                    thumbnailUrl = thumbnailUrl,
                    chapterName = chapterName,
                    chapterNumber = chapterNumber,
                    lastPageRead = lastPageRead,
                    chapterUrl = chapterUrl,
                    dateUpload = dateUpload,
                    readAt = readAt,
                    readDuration = readDuration,
                    mangaMemo = mangaMemo,
                    chapterMemo = chapterMemo,
                    totalPages = totalPages.toInt(),
                    completed = completed,
                )
            }
            .subscribeToList()
    }
    // SY <--

    override suspend fun getLastHistory(): HistoryWithRelations? {
        return database.historyViewQueries
            .getLatestHistory(HistoryMapper::mapHistoryWithRelations)
            .awaitAsOneOrNull()
    }

    override suspend fun getTotalReadDuration(): Long {
        return database.historyQueries
            .getReadDuration()
            .awaitAsOne()
    }

    override suspend fun getHistoryByMangaId(mangaId: Long): List<History> {
        return database.historyQueries
            .getHistoryByMangaId(mangaId, HistoryMapper::mapHistory)
            .awaitAsList()
    }

    override suspend fun readTimesForChapters(sourceId: Long, chapterUrls: List<String>): Map<String, Long> {
        val dates = mutableMapOf<String, Long>()
        // Bound the SQLite parameter count, even after a very long offline session.
        for (batch in chapterUrls.chunked(500)) {
            val rows = database.historyQueries.readTimesForChapters(sourceId, batch).awaitAsList()
            for (row in rows) {
                val time = row.last_read?.time ?: continue
                if (time > (dates[row.url] ?: 0L)) dates[row.url] = time
            }
        }
        return dates
    }

    override suspend fun resetHistory(historyId: Long) {
        try {
            database.historyQueries.resetHistoryById(historyId)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, throwable = e)
        }
    }

    override suspend fun resetSourceHistory(sourceId: Long, entries: List<LocalHistoryItem>) {
        database.transaction {
            for (entry in entries) {
                database.historyQueries.resetSourceHistoryEntry(
                    historyId = entry.id,
                    chapterId = entry.chapterId,
                    expectedLastRead = entry.readAt ?: continue,
                    sourceId = sourceId,
                )
            }
        }
    }

    override suspend fun resetHistoryByMangaId(mangaId: Long) {
        try {
            database.historyQueries.resetHistoryByMangaId(mangaId)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, throwable = e)
        }
    }

    override suspend fun deleteAllHistory(): Boolean {
        return try {
            database.historyQueries.removeAllHistory()
            true
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, throwable = e)
            false
        }
    }

    override suspend fun upsertHistory(historyUpdate: HistoryUpdate) {
        // SY -->
        partialUpdate(historyUpdate)
        // SY <--
    }

    // SY -->
    override suspend fun upsertAllHistory(historyUpdate: List<HistoryUpdate>) {
        partialUpdate(*historyUpdate.toTypedArray())
    }

    private suspend fun partialUpdate(vararg historyUpdates: HistoryUpdate) {
        try {
            database.transaction {
                historyUpdates.forEach { historyUpdate ->
                    database.historyQueries.upsert(
                        chapterId = historyUpdate.chapterId,
                        readAt = historyUpdate.readAt,
                        time_read = historyUpdate.sessionReadDuration,
                    )
                }
            }
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, throwable = e)
        }
    }
    // SY <--
}
