package app.mihonsy.komga.ui

import app.mihonsy.komga.data.KomgaConnection
import app.mihonsy.komga.data.cloud115.Cloud115Connection
import app.mihonsy.komga.data.cloud115.Cloud115ConnectionStore
import app.mihonsy.komga.data.readerScope
import app.mihonsy.komga.data.smb.SmbConnection
import app.mihonsy.komga.data.smb.SmbConnectionStore
import app.mihonsy.komga.data.webdav.WebDavConnection
import app.mihonsy.komga.data.webdav.WebDavConnectionStore

/** One sequential history scan. Resolve each store on first use and discard it on refresh. */
internal class DashboardHistorySources(
    komga: List<KomgaConnection>,
    loadWebDav: () -> List<WebDavConnection>,
    loadSmb: () -> List<SmbConnection>,
    loadCloud115: () -> List<Cloud115Connection>,
) {
    private val webDav by lazy(LazyThreadSafetyMode.NONE, loadWebDav)
    private val smb by lazy(LazyThreadSafetyMode.NONE, loadSmb)
    private val cloud115 by lazy(LazyThreadSafetyMode.NONE, loadCloud115)
    private val legacyScope by lazy(LazyThreadSafetyMode.NONE) { komga.singleOrNull()?.readerScope() }

    fun komgaScope(bookKey: String): String? =
        if ('/' in bookKey) bookKey.substringBefore('/') else legacyScope

    fun smbOwner(url: String): SmbConnection? =
        if (url.startsWith(SmbConnectionStore.CONN_URL_PREFIX)) SmbConnectionStore.matchIn(smb, url) else null

    // A restored connection can have a new ID. Match the current owner before grouping rows.
    fun fileSource(url: String): String? = when {
        url.startsWith(SmbConnectionStore.CONN_URL_PREFIX) ->
            smbOwner(url)?.let { SOURCE_ID_SMB_PREFIX + it.id }
        url.startsWith("webdav:") ->
            WebDavConnectionStore.matchIn(webDav, url)?.let { SOURCE_ID_WEBDAV_PREFIX + it.id }
        url.startsWith(Cloud115ConnectionStore.CONN_URL_PREFIX) ->
            Cloud115ConnectionStore.matchIn(cloud115, url)?.let { SOURCE_ID_CLOUD115_PREFIX + it.id }
        else -> SOURCE_ID_LOCAL
    }
}
