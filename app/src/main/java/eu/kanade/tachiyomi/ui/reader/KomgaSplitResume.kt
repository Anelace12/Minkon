package eu.kanade.tachiyomi.ui.reader

import android.content.Context
import androidx.core.content.edit
import app.mihonsy.komga.data.download.KomgaDownloadEntry
import app.mihonsy.komga.data.sync.BookProgress
import eu.kanade.tachiyomi.ui.reader.loader.ArchivePageLoader
import eu.kanade.tachiyomi.ui.reader.loader.KomgaPageLoader
import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import okio.Buffer
import okio.ByteString.Companion.encodeUtf8
import tachiyomi.core.common.util.system.ImageUtil

/** Komga has one progress entry per physical page. Only this device knows which half was visible. */
internal class KomgaSplitResume(private val save: (Long, String?) -> Unit) {
    private var lastChapter: Long? = null
    private var lastHalf: String? = null

    // Called on a confirmed draw, including a turn between halves of the same page.
    // Keep only a scalar marker; do not retain a page or write a file on every turn.
    fun displayed(chapter: Long, secondHalf: String?) {
        if (chapter != lastChapter) flush()
        lastChapter = chapter
        lastHalf = secondHalf
    }

    fun flush() {
        val id = lastChapter ?: return
        save(id, lastHalf)
        lastChapter = null
        lastHalf = null
    }

    companion object {
        const val EXTRA = "app.minkon.reader.SPLIT_RESUME"
        const val SAVED_HALF = "rendered_split_half"
        private const val FILE = "komga_split_resume_v1"

        fun read(context: Context, chapter: Long): String? =
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(chapter.toString(), null)

        fun write(context: Context, chapter: Long, value: String?) {
            val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            val key = chapter.toString()
            if (prefs.getString(key, null) != value) prefs.edit { putString(key, value) }
        }

        fun canResume(entry: BookProgress?, fromStart: Boolean): Boolean {
            val position = entry?.localPosition ?: return false
            return !fromStart && !position.completed && position.page > 0 && entry.conflict == null
        }

        fun opening(initial: String?, hasDisplayedFrame: Boolean, latest: String?): String? =
            if (hasDisplayedFrame) latest else initial

        fun downloadEdition(scope: String, book: String, copy: KomgaDownloadEntry): String? {
            if (copy.status != "completed" || copy.recheckPages || copy.pageCount <= 0 ||
                copy.total <= 0 || copy.completedAt <= 0 || copy.path.isBlank()
            ) return null
            return "download/$scope/$book/${copy.completedAt}/${copy.total}/${copy.pageCount}/${copy.path}"
                .encodeUtf8().sha256().hex()
        }

        private fun edition(page: ReaderPage) = when (val loader = page.chapter.pageLoader) {
            is KomgaPageLoader -> loader.splitEdition
            is ArchivePageLoader -> loader.komgaSplitEdition
            else -> null
        }

        // Capture the identity before reading. A replacement may reuse the same physical page.
        // A regular single page never needs a fingerprint. For split pages the insert supplies
        // it, except that a resume must decide before the insert is selected.
        fun imageToIdentify(page: ReaderPage, opening: ReaderPage?): ReaderPage.RenderIdentity? {
            if (page !is InsertPage && page !== opening) return null
            val parent = (page as? InsertPage)?.parent ?: page
            val identity = parent.renderIdentity
            if (identity.splitDigest != null || parent.stream !== page.stream || edition(parent) == null) return null
            return identity
        }

        // The IO worker has already read the full compressed image. No copies, reads or
        // extra bitmap decodes. The two slots share one identity even after an LRU eviction.
        fun identify(image: ReaderPage.RenderIdentity?, source: Buffer) {
            if (image != null && image.splitDigest == null) image.splitDigest = source.sha256().hex()
        }

        fun token(page: InsertPage, side: ImageUtil.Side): String? {
            if (page.chapter !== page.parent.chapter || page.stream !== page.parent.stream) return null
            return physicalToken(page.parent, side)
        }

        // A whole-page layout or a cancelled jump can reuse an actual draw. A decoded
        // neighbour, an intent or a reversed reading order cannot establish a new half.
        fun confirmedHalf(
            page: ReaderPage,
            secondSide: ImageUtil.Side,
            saved: String?,
            frame: LongArray?,
        ): String? {
            if (saved == null || frame == null || frame.size < 2 || frame[0] != page.chapter.chapter.id ||
                frame[1] != page.index.toLong()
            ) return null
            val current = if (page is InsertPage) token(page, secondSide) else physicalToken(page, secondSide)
            return saved.takeIf { it == current }
        }

        private fun physicalToken(page: ReaderPage, side: ImageUtil.Side): String? {
            if (page.chapter.pages?.getOrNull(page.index) !== page) return null
            val digest = page.renderIdentity.splitDigest ?: return null
            return token(edition(page), page.index, side, digest)
        }

        // No URLs, book IDs or filenames in preferences or intents. A different
        // account, edition, physical page or reading order invalidates the marker.
        internal fun token(edition: String?, index: Int, side: ImageUtil.Side, digest: String): String? =
            edition?.let { "$it/$index/${side.name}/$digest".encodeUtf8().sha256().hex() }
    }
}
