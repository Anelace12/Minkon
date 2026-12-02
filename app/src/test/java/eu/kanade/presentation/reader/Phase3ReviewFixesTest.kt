package eu.kanade.presentation.reader

import app.mihonsy.komga.source.KomgaSource
import eu.kanade.presentation.manga.components.chapterReadProgressAlpha
import eu.kanade.presentation.reader.settings.ViewerSettingsShortcut
import eu.kanade.presentation.reader.settings.defaultViewerSettingsShortcut
import eu.kanade.presentation.reader.settings.toggleViewerSettingsShortcut
import eu.kanade.tachiyomi.ui.reader.chapter.ReaderChapterItem
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA
import tachiyomi.presentation.core.components.material.SECONDARY_ALPHA
import tachiyomi.source.local.LocalSource
import java.time.format.DateTimeFormatter

class Phase3ReviewFixesTest {
    @Test
    fun chapterReadProgressUsesHigherContrastOnMonochromeEink() {
        assertEquals(0.85f, chapterReadProgressAlpha(monochromeEink = true, read = false))
        assertEquals(SECONDARY_ALPHA, chapterReadProgressAlpha(monochromeEink = true, read = true))
        assertEquals(DISABLED_ALPHA, chapterReadProgressAlpha(monochromeEink = false, read = false))
        assertEquals(DISABLED_ALPHA, chapterReadProgressAlpha(monochromeEink = false, read = true))
    }

    @Test
    fun readingModeShortcutDefaultsAndTogglesCleanly() {
        assertNull(defaultViewerSettingsShortcut(ReaderSettingScope.BOOK, isWebtoon = false))
        assertNull(defaultViewerSettingsShortcut(ReaderSettingScope.SERIES, isWebtoon = true))
        assertEquals(
            ViewerSettingsShortcut.PAGER,
            defaultViewerSettingsShortcut(ReaderSettingScope.GLOBAL, isWebtoon = false),
        )
        assertEquals(
            ViewerSettingsShortcut.WEBTOON,
            defaultViewerSettingsShortcut(ReaderSettingScope.GLOBAL, isWebtoon = true),
        )

        assertNull(toggleViewerSettingsShortcut(ViewerSettingsShortcut.PAGER, ViewerSettingsShortcut.PAGER))
        assertEquals(
            ViewerSettingsShortcut.WEBTOON,
            toggleViewerSettingsShortcut(ViewerSettingsShortcut.PAGER, ViewerSettingsShortcut.WEBTOON),
        )
        assertEquals(
            ViewerSettingsShortcut.PAGER,
            toggleViewerSettingsShortcut(null, ViewerSettingsShortcut.PAGER),
        )
    }

    @Test
    fun chapterListOnlyNeedsUpstreamDownloadManagerForUpstreamSources() {
        assertFalse(needsUpstreamDownloadManager(emptyList()))
        assertFalse(needsUpstreamDownloadManager(listOf(chapterItemForSource(LocalSource.ID))))
        assertFalse(needsUpstreamDownloadManager(listOf(chapterItemForSource(KomgaSource.ID))))
        assertTrue(
            needsUpstreamDownloadManager(
                listOf(chapterItemForSource(KomgaSource.ID), chapterItemForSource(123456L)),
            ),
        )
    }

    private fun chapterItemForSource(sourceId: Long): ReaderChapterItem {
        return ReaderChapterItem(
            chapter = Chapter.create().copy(id = 1L),
            manga = Manga.create().copy(id = 1L, source = sourceId),
            isCurrent = true,
            visiblePage = 1,
            pageCount = 10,
            dateFormat = DateTimeFormatter.ISO_LOCAL_DATE,
        )
    }
}
