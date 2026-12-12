package app.mihonsy.komga.data.backup

import app.mihonsy.komga.data.webdav.WebDavConnection
import app.mihonsy.komga.data.webdav.WebDavCredentialCrypto
import mihon.core.common.archive.WebDavRandomAccessSource
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLDecoder
import java.util.UUID

/** All servers see the same successor name for a given predecessor, regardless of device clock. */
internal class WebDavSnapshots(conn: WebDavConnection, dirName: String, private val client: OkHttpClient) {
    private val auth = WebDavRandomAccessSource.basicAuth(conn.user, WebDavCredentialCrypto.decryptStored(conn.passEnc))
    private val base = conn.baseUrl.trimEnd('/')
    private val dir = dirName.ifBlank { "komiho" }.trim('/') + "/backup"
    private val url = "$base/$dir"
    private val pattern = Regex("""komiho-([0-9]+)(?:\.sync)?\.(?:zip|kmh)""", RegexOption.IGNORE_CASE)

    class Snapshot(val names: List<String>, val bytes: ByteArray?)
    class Changed : IOException()
    class VerificationFailed : IOException()

    private fun generation(name: String): Long? =
        pattern.matchEntire(name)?.groupValues?.get(1)?.toLongOrNull()

    private fun fileUrl(name: String) =
        WebDavRandomAccessSource.normalizeUrl(url).toHttpUrl().newBuilder().addPathSegment(name).build().toString()

    private fun listNames(): List<String> {
        val files = WebDavRandomAccessSource.propfind(url, auth, client)
            .asSequence()
            .filterNot { it.endsWith('/') }
            .mapNotNull { href ->
                val segment = href.substringAfterLast('/').replace("+", "%2B")
                runCatching { URLDecoder.decode(segment, "UTF-8") }.getOrNull()
            }
            .filter { it.endsWith(".zip", true) || it.endsWith(".kmh", true) }
            .distinct()
            .sortedWith(compareByDescending<String> { generation(it) ?: -1L }.thenByDescending { it })
            .toList()
        // Preserve support for renamed backups, but never rotate a legacy or manually named file.
        // A .zip and .kmh at one generation can be concurrent writers changing encryption.
        val generations = files.mapNotNull(::generation)
        if (generations.distinct().size != generations.size) throw Changed()
        return files
    }

    fun pull(): Snapshot {
        val names = try {
            listNames()
        } catch (e: IOException) {
            // Only the directory itself may be absent on first use. A missing GET is a failed pull.
            if (e.message?.startsWith("WebDAV PROPFIND 失败 HTTP 404:") != true) throw e
            emptyList()
        }
        val bytes = names.firstOrNull()?.let { WebDavRandomAccessSource.getFile(fileUrl(it), auth, client) }
        return Snapshot(names, bytes)
    }

    private fun request(target: String) = Request.Builder().url(target)
        .apply { auth?.let { header("Authorization", it) } }

    private fun create(target: String, bytes: ByteArray) {
        val put = request(target).header("If-None-Match", "*").put(bytes.toRequestBody()).build()
        client.newCall(put).execute().use {
            if (it.code == 412) throw Changed()
            if (!it.isSuccessful) throw IOException("WebDAV PUT HTTP ${it.code}")
        }
    }

    private fun move(part: String, target: String): Boolean {
        val move = request(part).header("Destination", target).header("Overwrite", "F").method("MOVE", null).build()
        client.newCall(move).execute().use {
            if (it.code == 405 || it.code == 501) return false
            if (it.code == 412) throw Changed()
            if (!it.isSuccessful) throw IOException("WebDAV MOVE HTTP ${it.code}")
            return true
        }
    }

    private fun verify(target: String, bytes: ByteArray) {
        if (!WebDavRandomAccessSource.getFile(target, auth, client).contentEquals(bytes)) throw VerificationFailed()
    }

    fun publish(previous: Snapshot, bytes: ByteArray, encrypted: Boolean) {
        WebDavRandomAccessSource.ensureDir(base, dir, auth, client)
        val latest = previous.names.firstOrNull()
        val last = latest?.let(::generation) ?: 0L
        if (last == Long.MAX_VALUE) throw Changed()
        // Keep 13-digit names for old clients that compare timestamp filenames lexicographically.
        val next = maxOf(1_000_000_000_000L, last + 1)
        val ext = if (encrypted) "kmh" else "zip"
        val name = "komiho-$next.sync.$ext"
        val target = fileUrl(name)
        val part = fileUrl("minkon-${UUID.randomUUID()}.part")
        create(part, bytes)
        var moved = false
        try {
            verify(part, bytes)
            if (listNames() != previous.names) throw Changed()
            moved = move(part, target)
            // Some storage providers only expose a subset of DAV. Never use unconditional PUT.
            if (!moved) create(target, bytes)
            verify(target, bytes)
            if (listNames() != listOf(name) + previous.names) throw Changed()
        } finally {
            if (!moved) runCatching { WebDavRandomAccessSource.deleteFile(part, auth, client) }
        }

        // Keep the decoded predecessor and any files from other clients. Only our own generation
        // names from the original listing qualify. Never use a post-upload listing as a delete list.
        for (old in previous.names.drop(1)) {
            if (generation(old) != null && old.contains(".sync.")) {
                runCatching { WebDavRandomAccessSource.deleteFile(fileUrl(old), auth, client) }
            }
        }
    }
}
