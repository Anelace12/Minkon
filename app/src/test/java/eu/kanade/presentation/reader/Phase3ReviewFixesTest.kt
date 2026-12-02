package eu.kanade.presentation.reader

import app.mihonsy.komga.source.KomgaSource
import eu.kanade.presentation.manga.components.chapterReadProgressAlpha
import eu.kanade.presentation.reader.settings.ViewerSettingsShortcut
import eu.kanade.presentation.reader.settings.ViewerSettingsShortcutChoice
import eu.kanade.presentation.reader.settings.toggleViewerSettingsShortcut
import eu.kanade.tachiyomi.ui.reader.chapter.ReaderChapterItem
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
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
        val automatic = ViewerSettingsShortcutChoice.AUTO
        assertNull(automatic.resolve(ReaderSettingScope.BOOK, ViewerSettingsShortcut.PAGER))
        assertNull(automatic.resolve(ReaderSettingScope.SERIES, ViewerSettingsShortcut.WEBTOON))
        assertEquals(
            ViewerSettingsShortcut.PAGER,
            automatic.resolve(ReaderSettingScope.GLOBAL, ViewerSettingsShortcut.PAGER),
        )
        assertEquals(
            ViewerSettingsShortcut.WEBTOON,
            automatic.resolve(ReaderSettingScope.GLOBAL, ViewerSettingsShortcut.WEBTOON),
        )

        assertEquals(
            ViewerSettingsShortcutChoice.NONE,
            toggleViewerSettingsShortcut(ViewerSettingsShortcut.PAGER, ViewerSettingsShortcut.PAGER),
        )
        assertEquals(
            ViewerSettingsShortcutChoice.WEBTOON,
            toggleViewerSettingsShortcut(ViewerSettingsShortcut.PAGER, ViewerSettingsShortcut.WEBTOON),
        )
        assertEquals(
            ViewerSettingsShortcutChoice.PAGER,
            toggleViewerSettingsShortcut(null, ViewerSettingsShortcut.PAGER),
        )
    }

    @Test
    fun automaticShortcutWaitsForViewerAndAllowsExplicitSelectionWhileWaiting() {
        val scope = ReaderSettingScope.GLOBAL
        val choice = ViewerSettingsShortcutChoice.AUTO
        val whileRestoring = choice.resolve(scope, null)

        assertNull(whileRestoring)
        assertEquals(ViewerSettingsShortcut.WEBTOON, choice.resolve(scope, ViewerSettingsShortcut.WEBTOON))

        val selectedWhileRestoring = toggleViewerSettingsShortcut(whileRestoring, ViewerSettingsShortcut.PAGER)
        assertEquals(ViewerSettingsShortcut.PAGER, selectedWhileRestoring.resolve(scope, null))
        assertEquals(ViewerSettingsShortcut.PAGER, selectedWhileRestoring.resolve(scope, ViewerSettingsShortcut.WEBTOON))
    }

    @ParameterizedTest
    @EnumSource(value = ReaderSettingScope::class, names = ["BOOK", "GLOBAL"])
    fun readingModeShortcutKeepsExplicitPagerWhenWebtoonReturnsAfterRotation(scope: ReaderSettingScope) {
        val beforeRotation = ViewerSettingsShortcutChoice.AUTO.resolve(scope, ViewerSettingsShortcut.WEBTOON)
        val restoredChoice = toggleViewerSettingsShortcut(beforeRotation, ViewerSettingsShortcut.PAGER)

        assertEquals(ViewerSettingsShortcut.PAGER, restoredChoice.resolve(scope, null))
        assertEquals(ViewerSettingsShortcut.PAGER, restoredChoice.resolve(scope, ViewerSettingsShortcut.WEBTOON))
    }

    @ParameterizedTest
    @EnumSource(value = ReaderSettingScope::class, names = ["BOOK", "GLOBAL"])
    fun readingModeShortcutStaysCollapsedWhenWebtoonReturnsAfterRotation(scope: ReaderSettingScope) {
        val automatic = ViewerSettingsShortcutChoice.AUTO.resolve(scope, ViewerSettingsShortcut.WEBTOON)
        val expanded = automatic
            ?: toggleViewerSettingsShortcut(null, ViewerSettingsShortcut.WEBTOON).resolve(scope, ViewerSettingsShortcut.WEBTOON)
        val restoredChoice = toggleViewerSettingsShortcut(expanded, ViewerSettingsShortcut.WEBTOON)

        assertEquals(ViewerSettingsShortcutChoice.NONE, restoredChoice)
        assertNull(restoredChoice.resolve(scope, null))
        assertNull(restoredChoice.resolve(scope, ViewerSettingsShortcut.WEBTOON))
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
