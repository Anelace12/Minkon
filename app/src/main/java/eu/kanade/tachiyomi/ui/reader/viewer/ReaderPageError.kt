package eu.kanade.tachiyomi.ui.reader.viewer

import androidx.core.view.isVisible
import app.mihonsy.komga.data.KomgaPageListException
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.databinding.ReaderErrorBinding
import eu.kanade.tachiyomi.ui.reader.loader.HttpPageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.webview.WebViewActivity
import eu.kanade.tachiyomi.ui.webview.webViewUrl

internal fun ReaderPage.webViewImageUrl(sourceId: Long?): String? {
    val loader = chapter.pageLoader
    if (sourceId == null || loader !is HttpPageLoader || loader.isRecycled) return null
    if (chapter.chapter.url.startsWith("komga://", ignoreCase = true)) return null
    return webViewUrl(sourceId, imageUrl)
}

internal fun ReaderErrorBinding.bindImageWebView(page: ReaderPage?, sourceId: Long?) {
    val url = page?.webViewImageUrl(sourceId)
    actionOpenInWebView.apply {
        isVisible = url != null
        if (page == null || url == null) {
            setOnClickListener(null)
        } else {
            setOnClickListener {
                if (page.webViewImageUrl(sourceId) == url) {
                    context.startActivity(WebViewActivity.newIntent(context, url, sourceId))
                }
            }
        }
    }
}

internal fun ReaderErrorBinding.clearErrorActions() {
    actionRetry.setOnClickListener(null)
    actionOpenInWebView.setOnClickListener(null)
}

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
