package app.mihonsy.komga.data.webdav

import android.content.Context
import app.mihonsy.komga.data.remote.CacheLimits
import eu.kanade.tachiyomi.R
import mihon.core.common.archive.WebDavRandomAccessSource
import java.io.File
import java.io.IOException

/** 历史记录或恢复后的章节可能携带旧 ID。以实际匹配的连接为准，不为无归属的章节读写缓存。 */
internal fun requireWebDavConnection(context: Context, chapterUrl: String): WebDavConnection =
    WebDavConnectionStore.match(chapterUrl) ?: throw IOException(context.getString(R.string.source_webdav_missing))

/** 凭据、证书设置和缓存归属都取自同一份连接快照。 */
internal fun WebDavConnection.archiveSource(
    context: Context,
    fullUrl: String,
    directory: File = File(context.cacheDir, "webdav_fallback"),
    onProgress: ((Float) -> Unit)? = null,
): WebDavRandomAccessSource {
    if (!WebDavPaths.contains(baseUrl, fullUrl)) throw IOException(context.getString(R.string.webdav_outside_root))
    return WebDavRandomAccessSource(
        url = fullUrl,
        connectionId = id,
        username = user.ifBlank { null },
        password = WebDavCredentialCrypto.decryptStored(passEnc).ifBlank { null },
        insecureTls = insecureTls,
        fallbackCacheDir = directory,
        cacheMaxBytes = CacheLimits.maxBytes(context),
        onProgress = onProgress,
    )
}
