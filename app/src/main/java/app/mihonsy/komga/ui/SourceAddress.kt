package app.mihonsy.komga.ui

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URI
import java.net.URISyntaxException

/** 把 base URL 拆成 表单字段（scheme / host / port / path）；空 URL 给 HTTPS 默认值。 */
internal data class ParsedUrl(val scheme: String, val host: String, val port: String, val path: String)

internal fun parseHttpUrl(url: String): ParsedUrl {
    if (url.isBlank()) return ParsedUrl(scheme = "https", host = "", port = "", path = "")
    val scheme = if (url.startsWith("http://", ignoreCase = true)) "http" else "https"
    val rest = url.substringAfter("://")
    val authority = rest.substringBefore('/')
    // SY: 剥 host 末尾的 DNS 根标记「.」（FQDN 绝对名，如 `host.`）——HTTP 不需要该尾点，
    // 且带尾点 host 会被 OkHttp 拒收（→「非法 WebDAV URL」）。旧连接可能存了带尾点的
    // baseUrl，这里回填时洗净，避免编辑页把它原样带回去。
    // Only a colon after the closing bracket can be the port of an IPv6 address.
    val portAt = when {
        authority.startsWith('[') -> authority.indexOf("]:").let { if (it < 0) -1 else it + 1 }
        authority.count { it == ':' } == 1 -> authority.indexOf(':')
        else -> -1
    }
    val host = (if (portAt < 0) authority else authority.take(portAt)).removeSuffix(".")
    val port = if (portAt < 0) "" else authority.substring(portAt + 1)
    // WebDAV distinguishes a collection's explicit trailing slash, including the root.
    val path = rest.substring(authority.length)
    return ParsedUrl(scheme, host, port, path)
}

internal fun sourceUrlHost(input: String): String {
    val host = input.trim().removeSuffix(".")
    return if (':' in host && !host.startsWith('[')) "[$host]" else host
}

/** A host field cannot add credentials, a second port, a path or a query to the request. */
internal fun validSourceHost(input: String): Boolean {
    val host = sourceUrlHost(input)
    if (host.isEmpty() || host.any { it.isWhitespace() || it.isISOControl() || it in "/\\@?#%" }) return false
    if (host.startsWith('[') && (!host.endsWith(']') || ':' !in host)) return false
    return "https://$host/".toHttpUrlOrNull() != null
}

private val invalidPathEscape = Regex("%(?![a-fA-F0-9]{2})|%(?:[01][0-9a-f]|7f|5c)", RegexOption.IGNORE_CASE)

/** Match proxy and DAV directories without decoding or re-encoding stored file names. */
internal fun validSourcePath(input: String): Boolean {
    if (input.any { it.isISOControl() || it in "\\?#" } || invalidPathEscape.containsMatchIn(input)) return false
    // Check dot segments even when a server decodes an encoded separator before walking the path.
    val path = input.trim().replace("%2f", "/", ignoreCase = true).replace("%2e", ".", ignoreCase = true)
    return !path.startsWith("//") && "://" !in path && path.split('/').none { it == "." || it == ".." }
}

/** Only split complete absolute URLs. Keep explicit default ports and the original encoded path. */
internal fun pastedSourceUrl(input: String): ParsedUrl? {
    val url = input.trim()
    if (!url.startsWith("https://", true) && !url.startsWith("http://", true)) return null
    // URI rejects common unescaped DAV directory names containing spaces or square brackets.
    // Validate only the authority here and apply the same path rules as the separate field.
    val endpoint = url.substringAfter("://").substringBefore('/')
    val uri = try {
        URI("https://$endpoint")
    } catch (_: URISyntaxException) {
        return null
    }
    val authority = uri.rawAuthority ?: return null
    if ('@' in authority || authority.endsWith(':') || uri.rawQuery != null || uri.rawFragment != null) return null
    val parsed = parseHttpUrl(url)
    if (!validSourceHost(parsed.host) || !validSourcePort(parsed.port) || !validSourcePath(parsed.path)) return null
    // Reject non-bracketed IPv6 here. Only the standalone host field is unambiguous.
    if (':' in parsed.host && !parsed.host.startsWith('[')) return null
    return parsed
}

internal fun komgaBaseUrl(scheme: String, host: String, port: String, path: String): String {
    require(validSourceHost(host) && validSourcePort(port) && validSourcePath(path))
    val portPart = if (port.isBlank()) "" else ":${port.trim()}"
    val basePath = path.trim().trim('/')
    return "$scheme://${sourceUrlHost(host)}$portPart" + if (basePath.isEmpty()) "" else "/$basePath"
}

/** Empty means the protocol default. Reject pasted text rather than silently stripping digits. */
internal fun validSourcePort(input: String): Boolean {
    val port = input.trim()
    return port.isEmpty() || (port.all { it in '0'..'9' } && (port.toIntOrNull() ?: 0) in 1..65535)
}
