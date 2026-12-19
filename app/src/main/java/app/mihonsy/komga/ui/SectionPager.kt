package app.mihonsy.komga.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.mihonsy.komga.data.model.BookDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Only pages actually requested by the reader are refreshed. Publish the whole
 * prefix together so a slow second page cannot temporarily remove selected rows. */
internal class SectionPager {
    private var loadedPages = 0
    private var remote = HomeSectionContent()
    private var appending = false
    var content by mutableStateOf(HomeSectionContent())
        private set
    var revision by mutableIntStateOf(0)
        private set
    var loading by mutableStateOf(true)
        private set
    var error by mutableStateOf<Int?>(null)
        private set
    var hasMore by mutableStateOf(false)
        private set
    var total by mutableLongStateOf(0L)
        private set
    var loadedCount by mutableIntStateOf(0)
        private set
    val appendFailed get() = error != null && appending
    val canEdit get() = !loading && (error == null || appending)
    val canSelectAll get() = canEdit && !hasMore

    fun refresh() = request(more = false)

    fun more() {
        if (hasMore && !loading && error == null) request(more = true)
    }

    fun retry() {
        if (error != null && !loading) request(more = appending)
    }

    private fun request(more: Boolean) {
        appending = more
        loading = true
        error = null
        revision++
    }

    suspend fun load(
        fetch: suspend (Int) -> SectionPage,
        project: suspend (List<BookDto>) -> List<BookDto>,
    ) {
        val request = revision
        val append = appending
        val start = if (append) loadedPages else 0
        val limit = if (append) start + 1 else loadedPages.coerceAtLeast(1)
        val books = if (append) remote.books.toMutableList() else mutableListOf()
        val series = if (append) remote.series.toMutableList() else mutableListOf()
        val ids = books.mapTo(hashSetOf()) { it.id }
        series.mapTo(ids) { it.id }
        try {
            // The reader may have turned pages offline. Reapply the journal
            // before any network call, preserving the raw server rows separately.
            if (!append && remote.books.isNotEmpty()) {
                val local = project(remote.books)
                if (revision != request) return
                content = remote.copy(books = local)
            }
            var count = start
            var expectedTotal = if (append) total else 0L
            var more: Boolean
            var page: SectionPage
            do {
                currentCoroutineContext().ensureActive()
                page = fetch(count)
                if (revision != request) return
                val rows = page.content
                // A shifted page must not feed duplicate lazy keys or silently
                // change the scope of a batch edit. Retry from the first page.
                if (page.number != count || page.totalElements < 0 || page.totalPages < 0 ||
                    (!rows.isEmpty && page.totalElements == 0L && page.totalPages == 0) ||
                    (expectedTotal > 0 && page.totalElements != expectedTotal) ||
                    rows.books.any { it.id.isBlank() || !ids.add(it.id) } ||
                    rows.series.any { it.id.isBlank() || !ids.add(it.id) }
                ) throw ChangedSection()
                expectedTotal = page.totalElements
                books.addAll(rows.books)
                series.addAll(rows.series)
                count++
                more = if (page.totalPages > 0) count < page.totalPages else ids.size < page.totalElements
                if ((rows.isEmpty && (more || count > 1)) ||
                    (expectedTotal > 0 && (ids.size > expectedTotal || more != (ids.size < expectedTotal)))
                ) throw ChangedSection()
            } while (more && count < limit)
            val updated = HomeSectionContent(books = books, series = series)
            val projected = if (books.isEmpty()) updated else updated.copy(books = project(books))
            currentCoroutineContext().ensureActive()
            if (revision != request) return
            remote = updated
            content = projected
            loadedPages = count
            loadedCount = ids.size
            hasMore = more
            total = page.totalElements
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (revision != request) return
            if (failure is ChangedSection) appending = false
            error = listFailureMessage(failure)
        } finally {
            if (revision == request) loading = false
        }
    }

    private class ChangedSection : Exception()
}
