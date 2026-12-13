package eu.kanade.tachiyomi.ui.reader.viewer

import androidx.core.view.isVisible
import app.mihonsy.komga.data.KomgaPageListException
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.databinding.ReaderErrorBinding
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage

/** An image URL from the previous edition cannot repair the server page list. */
internal fun ReaderErrorBinding.showPageListError(error: Throwable?, page: ReaderPage?): Boolean {
    if (error !is KomgaPageListException) return false
    actionOpenInWebView.isVisible = false
    actionOpenInWebView.setOnClickListener(null)
    errorMessage.text = if (page == null) {
        root.context.getString(R.string.komga_inconsistent_pages)
    } else {
        root.context.getString(R.string.komga_reader_page_list_changed, page.number)
    }
    return true
}
