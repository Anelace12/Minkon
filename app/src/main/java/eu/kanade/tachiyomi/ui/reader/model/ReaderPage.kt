package eu.kanade.tachiyomi.ui.reader.model

import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.loader.KomgaPageLoader
import eu.kanade.tachiyomi.ui.reader.loader.PageLoader
import java.io.InputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.mapNotNull

open class ReaderPage(
    index: Int,
    url: String = "",
    imageUrl: String? = null,
    // SY -->
    /** Value to check if this page is used to as if it was too wide */
    var shiftedPage: Boolean = false,
    /** Value to check if a page is can be doubled up, but can't because the next page is too wide */
    var isolatedPage: Boolean = false,
    // SY <--
    // SY --> Komiho (issue #17): 直接取整页字节（不经流）。
    // SMB / WebDAV / 归档这些来源本来就要先攒出一个 ByteArray，再包成 stream 给我们；
    // 缩略图若从 stream 读，等于在内存里**再复制一份等长的副本**（读取峰值 1 倍 → 2 倍）。
    // 给了它就直通那份字节，省掉整页大小的复制。
    // 注意：必须留在 [stream] 之前——`DownloadPageLoader` 用尾随 lambda 构造 stream。
    var rawBytes: (() -> ByteArray)? = null,
    // SY <--
    // SY --> Komiho (issue #17): 该页原始字节大小（-1 = 未知）。
    // 供缩略图在**分配内存前**做准入判断（堆余量够不够），也让读取按精确长度一次分配、
    // 避免分块收集的 2 倍峰值。来源：SMB/WebDAV 目录列举里已有的大小。
    var sourceSize: Long = -1L,
    // SY <--
    var stream: (() -> InputStream)? = null,

) : Page(index, url, imageUrl, null), ReaderItem {

    open lateinit var chapter: ReaderChapter

    // A recovered edition can reuse a slot. Keep the identity independent of
    // the page so cached bytes cannot pin an entire chapter.
    internal class RenderIdentity {
        // Bound to these image bytes, not a page number. Never retain the source or the holder.
        @Volatile var splitDigest: String? = null
    }
    @Volatile internal var renderIdentity = RenderIdentity()
        private set

    @Volatile internal var hasSplitPage = false

    // A slow collector can miss Ready -> Queue -> Ready entirely when retrying
    // an edition in place. Include the image identity in StateFlow's equality
    // check. Only bound Komga pages need this view of the loading state.
    // Identity equality matters even within one edition. The file can be evicted and refilled
    // while a collector is still unwinding its cancelled read of the previous Ready stream.
    private class DisplayStatus(val image: Any, val state: State)
    private var display: MutableStateFlow<DisplayStatus>? = null

    @Synchronized
    internal fun displayStatus(loader: PageLoader): Flow<State> {
        if (loader !is KomgaPageLoader) return statusFlow
        val updates = display ?: MutableStateFlow(DisplayStatus(renderIdentity, status)).also { display = it }
        return updates.mapNotNull { if (it.image === renderIdentity) it.state else null }
    }

    // Publish under the same lock as the first subscription so it cannot miss
    // the transition from an unbound prefetch to a visible, ready page.
    @Synchronized
    internal fun publishKomgaStatus(next: State) {
        status = next
        display?.let {
            if (it.value.image !== renderIdentity || it.value.state != next) {
                it.value = DisplayStatus(renderIdentity, next)
            }
        }
    }

    @Synchronized
    internal fun resetForReplacement() {
        renderIdentity = RenderIdentity()
        fullPage = false
        shiftedPage = false
        isolatedPage = false
        hasSplitPage = false
        stream = null
        publishKomgaStatus(State.Queue)
    }

    /** Value to check if a page is too wide to be doubled up */
    var fullPage: Boolean = false
        set(value) {
            field = value
            if (value) shiftedPage = false
        }

    // Komiho: 标记该页由系统渲染兜底产出位图（如 PDF 渲染页），无需再做图像增强（避免无谓 2x 放大）。
    var skipEnhance: Boolean = false

    /**
     * Komiho (2026-11-04): 已渲染好的位图提供者 —— PDF 渲染兜底页用。
     *
     * 非空时 holder / 预热直接拿这张位图显示，**跳过「栅格化 → 编码成 WebP/JPEG → 再解码」的往返**
     * （实测编码 250–470ms/页 + 解码 ~40ms/页）。返回 null（渲染失败）时调用方回落原字节路径。
     */
    var preRenderedBitmap: (() -> android.graphics.Bitmap?)? = null
}
