package eu.kanade.tachiyomi.ui.reader

import eu.kanade.tachiyomi.ui.reader.ReaderViewModel.Dialog
import eu.kanade.tachiyomi.ui.reader.ReaderViewModel.State
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ReaderLoadingDialogTest {
    @Test
    fun idleLoadingObserverKeepsSettingsOpenAfterRecreation() {
        val restored = State(dialog = Dialog.Settings)

        assertEquals(Dialog.Settings, restored.withLoadingDialogVisible(false).dialog)
    }

    @Test
    fun loadingObserverShowsAndDismissesLoadingDialog() {
        val loading = State().withLoadingDialogVisible(true)

        assertEquals(Dialog.Loading, loading.dialog)
        assertNull(loading.withLoadingDialogVisible(false).dialog)
    }
}
