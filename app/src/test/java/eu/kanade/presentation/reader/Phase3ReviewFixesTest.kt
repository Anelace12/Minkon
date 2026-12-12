package eu.kanade.presentation.reader

import app.mihonsy.komga.source.KomgaSource
import eu.kanade.presentation.manga.components.chapterReadProgressAlpha
import eu.kanade.presentation.reader.settings.ViewerSettingsShortcut
import eu.kanade.presentation.reader.settings.ViewerSettingsShortcutChoice
import eu.kanade.presentation.reader.settings.toggleViewerSettingsShortcut
import eu.kanade.presentation.reader.settings.viewerSettingsForMode
import eu.kanade.tachiyomi.ui.reader.chapter.ReaderChapterItem
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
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

    @ParameterizedTest
    @EnumSource(ReadingMode::class)
    fun automaticSettingsFollowTheEffectiveModeOfTheEditedScope(mode: ReadingMode) {
        val expected = when (mode) {
            ReadingMode.LEFT_TO_RIGHT, ReadingMode.RIGHT_TO_LEFT, ReadingMode.VERTICAL -> ViewerSettingsShortcut.PAGER
            ReadingMode.WEBTOON, ReadingMode.CONTINUOUS_VERTICAL -> ViewerSettingsShortcut.WEBTOON
            ReadingMode.DEFAULT -> null
        }
        assertEquals(expected, ViewerSettingsShortcutChoice.AUTO.resolve(viewerSettingsForMode(mode)))
    }

    @Test
    fun readingModeShortcutTogglesCleanly() {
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
        assertNull(ViewerSettingsShortcutChoice.AUTO.resolve(viewerSettingsForMode(null)))
        val manual = toggleViewerSettingsShortcut(null, ViewerSettingsShortcut.PAGER)
        assertEquals(ViewerSettingsShortcut.PAGER, manual.forMode(null, ReadingMode.WEBTOON).resolve(ViewerSettingsShortcut.WEBTOON))
    }

    @ParameterizedTest
    @EnumSource(ViewerSettingsShortcutChoice::class)
    internal fun rotationPreservesManualSelectionAndCollapseUntilTheEffectiveModeChanges(choice: ViewerSettingsShortcutChoice) {
        val mode = ReadingMode.WEBTOON
        assertEquals(choice, choice.forMode(mode, null))
        assertEquals(choice, choice.forMode(mode, mode))
        val switched = choice.forMode(mode, ReadingMode.VERTICAL)
        assertEquals(ViewerSettingsShortcutChoice.AUTO, switched)
        assertEquals(ViewerSettingsShortcut.PAGER, switched.resolve(viewerSettingsForMode(ReadingMode.VERTICAL)))
    }

    @Test
    fun switchingBetweenPagedDirectionsReopensEvenAfterManualCollapse() {
        val choice = ViewerSettingsShortcutChoice.NONE
        assertNull(choice.resolve(ViewerSettingsShortcut.PAGER))
        assertEquals(ViewerSettingsShortcutChoice.AUTO, choice.forMode(ReadingMode.LEFT_TO_RIGHT, ReadingMode.RIGHT_TO_LEFT))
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
