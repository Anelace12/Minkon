package app.mihonsy.komga.data

import kotlinx.serialization.Serializable
import java.net.URI

/**
 * Komga 服务器连接配置。
 * 认证方式：
 *  - API_KEY: X-API-Key header（推荐，独立认证无需用户名密码）
 *  - BASIC: Authorization: Basic base64(user:pass)
 *  - SESSION: 登录后通过 X-Auth-Token / cookie 复用会话（登录接口返回）
 */
@Serializable
enum class KomgaAuthType { API_KEY, BASIC }

/**
 * 单条 Komga 服务器连接。Komiho V2 支持多个服务器，列表存于
 * [KomgaPreferences]（JSON），[id] 为稳定唯一标识，[name] 为用户可见标签
 * （缺省时用服务器 host）。[KomgaPreferences.connection] 返回当前激活的一条。
 */
@Serializable
data class KomgaConnection(
    val id: String = "",
    val name: String = "",
    val baseUrl: String,
    val authType: KomgaAuthType = KomgaAuthType.API_KEY,
    val apiKey: String = "",
    val username: String = "",
    val password: String = "",
)

/**
 * 来源 / 卡片显示名：用户自定义名称，为空回落服务器 host。
 * 与 WebDAV / SMB 连接的 displayName 口径一致——每家连接在「来源管理」里都是
 * 一条独立来源，名称即用户的标签。
 */
fun KomgaConnection.displayName(): String = komgaDisplayName(name, baseUrl)

/** Old connection lists without UUIDs used the endpoint as their shelf key. */
val KomgaConnection.selectionId: String get() = id.ifBlank { baseUrl }

fun komgaDisplayName(name: String, baseUrl: String): String {
    val label = name.trim()
    // Older forms used the entire host field as a default, even if it included
    // a URL with user information, a private path or a query string.
    val address = baseUrl.trim()
    val legacyLabel = label == address ||
        (label.any { it in "@/?#" } && address.substringAfter("://").startsWith(label))
    if (label.isNotBlank() && !legacyLabel) return label
    val endpoint = runCatching { URI(address) }.getOrNull()
    return endpoint?.host?.let { host -> if (endpoint.port < 0) host else "$host:${endpoint.port}" } ?: "Komga"
}

/**
 * 认证状态：成功后持有会话 token（X-Auth-Token），后续请求复用。
 */
data class KomgaSession(
    val connection: KomgaConnection,
    val authToken: String? = null,
    val cookies: List<String> = emptyList(),
)

/** Opaque cache partition. API keys may identify different Komga users at the same URL. */
fun KomgaConnection.readerScope(): String {
    val principal = if (authType == KomgaAuthType.BASIC) username else apiKey
    val identity = listOf(id, baseUrl.trimEnd('/'), authType.name, principal).joinToString("\u0000")
    return java.security.MessageDigest.getInstance("SHA-256").digest(identity.toByteArray())
        .joinToString("") { "%02x".format(it) }
}
