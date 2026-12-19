package app.mihonsy.komga.data.webdav

import mihon.core.common.archive.WebDavRandomAccessSource
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Compare the URL OkHttp will actually use. A connection owns a directory tree,
 * not other accounts on the same host, similarly named siblings or external links. */
internal object WebDavPaths {
    fun parse(raw: String): HttpUrl? {
        val url = WebDavRandomAccessSource.stripRootDot(raw.trim()).toHttpUrlOrNull() ?: return null
        if (url.encodedUsername.isNotEmpty() || url.encodedPassword.isNotEmpty()) return null
        if (url.pathSegments.any { '/' in it || '\\' in it || '\u0000' in it }) return null
        return url
    }

    private val HttpUrl.segments: List<String>
        get() = pathSegments.let { if (it.last().isEmpty()) it.dropLast(1) else it }

    fun depth(base: HttpUrl, target: HttpUrl): Int? {
        if (base.scheme != target.scheme || base.host != target.host || base.port != target.port) return null
        val root = base.segments
        val path = target.segments
        if (root.size > path.size || root.indices.any { root[it] != path[it] }) return null
        return root.size
    }

    fun contains(baseUrl: String, targetUrl: String): Boolean {
        val base = parse(baseUrl) ?: return false
        val target = parse(targetUrl) ?: return false
        return depth(base, target) != null
    }

    data class ImageSeries(val databaseUrl: String, val siblingsUrl: String?)

    /** Keep the pre-0.8 series key for existing bookmarks. Only enumerate a real
     * parent within the share. Its root can hold loose pages alongside other series. */
    fun imageSeries(baseUrl: String, directory: String): ImageSeries {
        val dir = directory.trimEnd('/')
        val parent = dir.substringBeforeLast('/', "")
            .takeIf { it.startsWith("http") && it.substringAfter("://", "").contains('/') }
        return ImageSeries(parent ?: dir, parent?.takeIf { contains(baseUrl, it) })
    }

    /** Depth-1 PROPFIND includes the collection itself. Only return direct children. */
    fun child(directory: HttpUrl, href: String): HttpUrl? {
        val resolved = directory.resolve(href.trim()) ?: return null
        val child = parse(resolved.toString()) ?: return null
        val parentDepth = depth(directory, child) ?: return null
        return child.takeIf { it.segments.size == parentDepth + 1 && it.segments.last().isNotBlank() }
    }

    /** Preserve encoded path segments when rebuilding breadcrumbs from old history. */
    fun trail(baseUrl: String, targetUrl: String): List<String>? {
        val base = parse(baseUrl) ?: return null
        val target = parse(targetUrl) ?: return null
        val start = depth(base, target) ?: return null
        val parts = target.encodedPathSegments
        var current = base.toString().trimEnd('/')
        return (start until target.segments.size).map { index ->
            current += "/" + parts[index]
            current
        }
    }
}
