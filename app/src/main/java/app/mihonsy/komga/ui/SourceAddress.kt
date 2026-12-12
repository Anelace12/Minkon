package app.mihonsy.komga.ui

/** 把 base URL 拆成 表单字段（scheme / host / port / path）；空 URL 给 HTTPS 默认值。 */
internal data class ParsedUrl(val scheme: String, val host: String, val port: String, val path: String)

internal fun parseHttpUrl(url: String): ParsedUrl {
    if (url.isBlank()) return ParsedUrl(scheme = "https", host = "", port = "", path = "")
    val scheme = if (url.startsWith("http://")) "http" else "https"
    val rest = url.substringAfter("://")
    val authority = rest.substringBefore('/')
    // SY: 剥 host 末尾的 DNS 根标记「.」（FQDN 绝对名，如 `host.`）——HTTP 不需要该尾点，
    // 且带尾点 host 会被 OkHttp 拒收（→「非法 WebDAV URL」）。旧连接可能存了带尾点的
    // baseUrl，这里回填时洗净，避免编辑页把它原样带回去。
    val host = authority.substringBefore(':').removeSuffix(".")
    val port = authority.substringAfter(':', "")
    val rawPath = rest.substringAfter('/', missingDelimiterValue = "")
    val path = if (rawPath.isBlank()) "" else "/$rawPath"
    return ParsedUrl(scheme, host, port, path)
}

internal fun komgaBaseUrl(scheme: String, host: String, port: String, path: String): String {
    require(validSourcePort(port))
    val portPart = if (port.isBlank()) "" else ":${port.trim()}"
    val basePath = path.trim().trim('/')
    return "$scheme://${host.trim()}$portPart" + if (basePath.isEmpty()) "" else "/$basePath"
}

/** Empty means the protocol default. Reject pasted text rather than silently stripping digits. */
internal fun validSourcePort(input: String): Boolean {
    val port = input.trim()
    return port.isEmpty() || (port.all { it in '0'..'9' } && (port.toIntOrNull() ?: 0) in 1..65535)
}
