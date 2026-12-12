package eu.kanade.presentation.reader

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import eu.kanade.tachiyomi.R
import eu.kanade.presentation.components.AdaptiveSheet
import eu.kanade.presentation.manga.components.MangaChapterListItem
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadManagerHandle
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.ui.reader.chapter.ReaderChapterItem
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingsScreenModel
import eu.kanade.tachiyomi.util.lang.toRelativeString
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.presentation.core.util.collectAsState
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.source.local.isLocal
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import app.mihonsy.komga.data.download.KomgaDownloadEntry
import app.mihonsy.komga.source.KomgaSource
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@Composable
fun ChapterListDialog(
    onDismissRequest: () -> Unit,
    screenModel: ReaderSettingsScreenModel,
    chapters: List<ReaderChapterItem>,
    onClickChapter: (Chapter) -> Unit,
    onBookmark: (Chapter) -> Unit,
    onDownloadClick: (Chapter, KomgaDownloadEntry?) -> Unit,
    dateRelativeTime: Boolean,
) {
    val metadata by screenModel.preferences.readerTitleUseMetadata.collectAsState()
    val context = LocalContext.current
    val state = rememberLazyListState(chapters.indexOfFirst { it.isCurrent }.coerceAtLeast(0))
    val needsUpstream = remember(chapters) { needsUpstreamDownloadManager(chapters) }
    val downloadManager: DownloadManager? = remember(needsUpstream) {
        if (needsUpstream) Injekt.get<DownloadManagerHandle>().value else null
    }
    val downloadQueueState = if (downloadManager != null) {
        downloadManager.queueState.collectAsState().value
    } else {
        emptyList()
    }
    val komgaSource = remember(context) { KomgaSource(context) }

    AdaptiveSheet(
        onDismissRequest = onDismissRequest,
    ) {
        LazyColumn(
            state = state,
            modifier = Modifier.heightIn(min = 200.dp, max = 500.dp).padding(top = 8.dp),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            items(
                items = chapters,
                key = { "chapter-${it.chapter.id}" },
            ) { chapterItem ->
                val activeDownload = downloadQueueState.find { it.chapter.id == chapterItem.chapter.id }
                val progress = if (activeDownload != null && downloadManager != null) {
                    val chapterId = chapterItem.chapter.id
                    remember(downloadManager, chapterId) {
                        downloadManager.progressFlow()
                            .filter { it.chapter.id == chapterId }
                            .map { it.progress }
                    }.collectAsState(0).value
                } else {
                    0
                }
                // Komga 源的下载状态走本地 KomgaDownloadStore（与 Mihon DownloadManager 无关）。
                val isKomga = chapterItem.manga.source == KomgaSource.ID
                val partition = remember(isKomga, chapterItem.chapter.url) {
                    if (isKomga) komgaSource.forUrlOrNull(chapterItem.chapter.url)?.readerPartition else null
                }
                val downloaded = if (chapterItem.manga.isLocal()) {
                    true
                } else {
                    downloadManager?.isChapterDownloaded(
                        chapterItem.chapter.name,
                        chapterItem.chapter.scanlator,
                        chapterItem.chapter.url,
                        chapterItem.manga.ogTitle,
                        chapterItem.manga.source,
                    ) == true
                }
                val downloadState = when {
                    activeDownload != null -> activeDownload.status
                    downloaded -> Download.State.DOWNLOADED
                    else -> Download.State.NOT_DOWNLOADED
                }
                val pageLabel = chapterItem.visiblePage?.let { page ->
                    if (chapterItem.pageCount > 0) stringResource(R.string.reader_chapter_page_count, page, chapterItem.pageCount)
                    else stringResource(R.string.reader_chapter_page_only, page)
                }
                val progressLabel = listOfNotNull(
                    if (chapterItem.isCurrent) stringResource(R.string.reader_chapter_current) else null,
                    pageLabel ?: if (chapterItem.chapter.read) stringResource(R.string.reader_chapter_finished) else null,
                ).joinToString(" · ").ifEmpty { null }
                val title = rememberReaderTitles(
                    chapterItem.manga, chapterItem.chapter.name, chapterItem.chapter.url, chapterItem.chapter.memo, metadata,
                ).book.orEmpty()
                MangaChapterListItem(
                    title = title,
                    date = chapterItem.chapter.dateUpload
                        .takeIf { it > 0L }
                        ?.let {
                            LocalDate.ofInstant(
                                Instant.ofEpochMilli(it),
                                ZoneId.systemDefault(),
                            ).toRelativeString(context, dateRelativeTime, chapterItem.dateFormat)
                        },
                    readProgress = progressLabel,
                    scanlator = chapterItem.chapter.scanlator,
                    sourceName = null,
                    read = chapterItem.chapter.read,
                    showUnreadIndicator = !chapterItem.chapter.read &&
                        (!isKomga || (!chapterItem.isCurrent && chapterItem.visiblePage == null)),
                    bookmark = chapterItem.chapter.bookmark,
                    selected = chapterItem.isCurrent,
                    downloadIndicatorEnabled = false,
                    downloadAction = if (partition == null) null else {
                        {
                            ChapterOfflineAction(partition, chapterItem.chapter.url.substringAfterLast('/'), title) {
                                onDownloadClick(chapterItem.chapter, it)
                            }
                        }
                    },
                    downloadStateProvider = { downloadState },
                    downloadProgressProvider = { progress },
                    chapterSwipeStartAction = LibraryPreferences.ChapterSwipeAction.ToggleBookmark,
                    chapterSwipeEndAction = LibraryPreferences.ChapterSwipeAction.ToggleBookmark,
                    onLongClick = null,
                    onClick = { onClickChapter(chapterItem.chapter) },
                    onDownloadClick = null,
                    onChapterSwipe = {
                        onBookmark(chapterItem.chapter)
                    },
                )
            }
        }
    }
}

internal fun needsUpstreamDownloadManager(chapters: List<ReaderChapterItem>): Boolean =
    chapters.any { !it.manga.isLocal() && it.manga.source != KomgaSource.ID }
