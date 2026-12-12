package app.mihonsy.komga.ui

import android.content.Context
import app.mihonsy.komga.data.KomgaNameCache
import app.mihonsy.komga.data.model.ReadProgressDto
import app.mihonsy.komga.data.sync.ProgressJournal
import app.mihonsy.komga.source.KomgaSource
import kotlinx.coroutines.flow.first
import tachiyomi.domain.history.repository.HistoryRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.SeriesDto
import eu.kanade.tachiyomi.R

internal data class HomeSectionContent(
    val books: List<BookDto> = emptyList(),
    val series: List<SeriesDto> = emptyList(),
    val localIds: Set<String> = emptySet(),
    val positions: Map<String, RecentPosition> = emptyMap(),
    val revision: Int? = null,
    val requestedAt: Long = 0L,
) {
    val isEmpty get() = books.isEmpty() && series.isEmpty()
}

/** Local positions can be shown before the server responds, including in airplane mode. */
internal suspend fun recentLocalBooks(context: Context, client: KomgaApiClient, limit: Int): HomeSectionContent {
    val history = Injekt.get<HistoryRepository>().getHistoryBySourceDetailed(KomgaSource.ID).first()
    val prefix = client.bookUrl("")
    val journal = ProgressJournal(context)
    val positions = mutableMapOf<String, RecentPosition>()
    val books = history.asSequence().filter { it.chapterUrl.startsWith(prefix) }.mapNotNull { row ->
        val progress = journal.read(row.chapterUrl)
        val position = progress.openingPosition
            ?: app.mihonsy.komga.data.sync.Position(row.lastPageRead.toInt() + 1, row.completed)
        val id = row.chapterUrl.removePrefix(prefix)
        positions[id] = RecentPosition(position, progress.pending != null, row.readAt?.time ?: 0L)
        if (position.completed || position.page <= 0) return@mapNotNull null
        val cached = KomgaNameCache.localBook(row)
        cached.copy(
            seriesTitle = KomgaTitles.series(KomgaNameCache.localSeries(row)),
            readProgress = ReadProgressDto(page = position.page),
        )
    }.take(limit).toList()
    return HomeSectionContent(books = books, localIds = books.mapTo(mutableSetOf()) { it.id }, positions = positions)
}

internal suspend fun HomeSection.load(client: KomgaApiClient, limit: Int): HomeSectionContent = when (this) {
    HomeSection.ContinueReading -> HomeSectionContent(books = client.getBooks(
        readStatus = "IN_PROGRESS", sort = "readProgress.readDate,desc", size = limit,
    ).content)
    HomeSection.OnDeck -> HomeSectionContent(books = client.getBooksOnDeck(size = limit))
    HomeSection.RecentlyAddedBooks -> HomeSectionContent(books = client.getBooks(sort = "createdDate,desc", size = limit).content)
    HomeSection.RecentlyAddedSeries -> HomeSectionContent(series = client.getSeries(sort = "createdDate,desc", size = limit).content)
    HomeSection.RecentlyUpdatedSeries -> HomeSectionContent(series = client.getUpdatedSeries(size = limit))
    HomeSection.RecentlyReadBooks -> HomeSectionContent(books = client.getBooks(
        readStatus = "READ", sort = "readProgress.readDate,desc", size = limit,
    ).content)
}
/**
 * Home tab sections. Also used by KomgaSectionListActivity ("全部" full lists).
 * The display type tells the list activity whether to show series or books.
 */
enum class HomeSection(@StringRes val labelRes: Int, val isSeries: Boolean) {
    ContinueReading(R.string.home_section_continue, false),
    OnDeck(R.string.home_section_on_deck, false),
    RecentlyAddedBooks(R.string.home_section_added_books, false),
    RecentlyAddedSeries(R.string.home_section_added_series, true),
    RecentlyUpdatedSeries(R.string.home_section_updated_series, true),
    RecentlyReadBooks(R.string.home_section_read_books, false),
    ;

    @Composable
    fun labelText(): String = stringResource(labelRes)
}
