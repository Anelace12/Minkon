package eu.kanade.tachiyomi.ui.reader.viewer

import androidx.annotation.StringRes
import androidx.core.view.isVisible
import app.mihonsy.komga.data.KomgaPageListException
import eu.kanade.presentation.util.formattedMessage
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.databinding.ReaderErrorBinding
import eu.kanade.tachiyomi.ui.reader.loader.HttpPageLoader
import eu.kanade.tachiyomi.ui.reader.loader.KomgaTransportException
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.webview.WebViewActivity
import eu.kanade.tachiyomi.ui.webview.webViewUrl
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR

internal fun ReaderPage.webViewImageUrl(sourceId: Long?): String? {
    val loader = chapter.pageLoader
    if (sourceId == null || loader !is HttpPageLoader || loader.isRecycled) return null
    if (chapter.chapter.url.startsWith("komga://", ignoreCase = true)) return null
    return webViewUrl(sourceId, imageUrl)
}

private fun ReaderErrorBinding.bindImageWebView(page: ReaderPage?, sourceId: Long?) {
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

@StringRes
internal fun komgaPageErrorMessage(error: Throwable?, hasPage: Boolean, connected: Boolean): Int? = when (error) {
    is KomgaPageListException ->
        if (hasPage) R.string.komga_reader_page_list_changed else R.string.komga_inconsistent_pages
    is KomgaTransportException -> when {
        !hasPage -> R.string.load_failed_short
        connected -> R.string.komga_reader_failed_page
        else -> R.string.komga_reader_waiting_page
    }
    else -> null
}

/** Both viewers must clear stale actions and keep API error details out of the reading surface. */
internal fun ReaderErrorBinding.bindPageError(
    error: Throwable?,
    page: ReaderPage?,
    sourceId: Long?,
    connected: Boolean,
) {
    val context = root.context
    val message = komgaPageErrorMessage(error, page != null, connected)
    if (message != null) {
        bindImageWebView(null, null)
        errorMessage.text = if (page == null) context.getString(message) else context.getString(message, page.number)
    } else {
        bindImageWebView(page, sourceId)
        errorMessage.text = with(context) { error?.formattedMessage }
            ?: context.stringResource(MR.strings.decode_image_error)
    }
}
