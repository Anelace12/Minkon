package eu.kanade.tachiyomi.ui.reader.setting

import eu.kanade.tachiyomi.ui.reader.ReaderViewModel
import eu.kanade.tachiyomi.ui.reader.viewer.Viewer
import io.mockk.mockk
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class ReaderSettingsScreenModelTest {

    private fun settings(state: MutableStateFlow<ReaderViewModel.State>) = ReaderSettingsScreenModel(
        readerState = state,
        modeAt = { ReadingMode.DEFAULT },
        orientationAt = { ReaderOrientation.DEFAULT },
        inheritedModeAt = { ReadingMode.DEFAULT },
        inheritedOrientationAt = { ReaderOrientation.DEFAULT },
        setModeAt = { _, _ -> },
        setOrientationAt = { _, _ -> },
        preferences = mockk(),
    )

    @Test
    fun readerClosedBeforeSettingsWereOpenedDoesNotExposeTheInitialViewer() = runBlocking {
        val state = MutableStateFlow(ReaderViewModel.State(viewer = mockk<Viewer>()))
        val model = settings(state)
        state.value = state.value.copy(viewer = null)
        assertNull(model.readerState.first().viewer)
        assertEquals(0, state.subscriptionCount.value)
    }

    @Test
    fun dismissingAllSettingsStopsCollectionAndReopeningUsesTheCurrentViewer() = runBlocking {
        val state = MutableStateFlow(ReaderViewModel.State(viewer = mockk<Viewer>()))
        val model = settings(state)
        val dialog = launch(start = CoroutineStart.UNDISPATCHED) { model.readerState.collect() }
        assertEquals(1, state.subscriptionCount.value)
        dialog.cancelAndJoin()
        assertEquals(0, state.subscriptionCount.value)

        val replacement = mockk<Viewer>()
        state.value = state.value.copy(viewer = replacement, scopeRevision = 2)
        val reopened = model.readerState.first()
        assertSame(replacement, reopened.viewer)
        assertEquals(2, reopened.scopeRevision)
        assertEquals(0, state.subscriptionCount.value)
    }
}
