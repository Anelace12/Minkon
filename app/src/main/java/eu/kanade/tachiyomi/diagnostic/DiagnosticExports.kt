package eu.kanade.tachiyomi.diagnostic

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Serialize the entire snapshot/write with explicit clearing, including when the
 * settings screen is recreated. Neither operation holds the logger lock during export.
 */
internal object DiagnosticExports {
    private const val HEADER = "Minkon diagnostic log\nExported at: "
    private const val LEGACY_HEADER = "Komiho diagnostic log\nExported at: "
    private val fileName = Regex("""minkon_debug_[0-9]{8}_[0-9]{6}_[0-9]{3}\.txt""")
    // The old exporter used the device locale, including localized digits.
    private val legacyName = Regex("""komiho_debug_\p{Nd}{8}_\p{Nd}{6}\.txt""")

    @Synchronized
    fun write(cacheDir: File, snapshot: () -> Pair<String, String>): File {
        val (header, logs) = snapshot()
        val now = Date()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(now)
        val file = File(cacheDir, "minkon_debug_$stamp.txt")
        val writer = Files.newBufferedWriter(file.toPath(), Charsets.UTF_8, StandardOpenOption.CREATE_NEW)
        try {
            writer.use {
                it.append(HEADER).append(now.toString()).append('\n')
                it.append(header).append(logs)
            }
        } catch (failure: Throwable) {
            file.delete()
            throw failure
        }
        return file
    }

    @Synchronized
    fun clear(cacheDir: File, externalCacheDir: File?): Boolean {
        val buffer = runCatching { DiagnosticLogBuffer.clear() }.getOrDefault(false)
        val current = removeCopies(cacheDir, fileName, HEADER)
        val legacy = externalCacheDir == null || removeCopies(externalCacheDir, legacyName, LEGACY_HEADER)
        return buffer && current && legacy
    }

    // Inspect only direct regular files, never follow symlinks or recurse into caches.
    private fun removeCopies(directory: File, name: Regex, header: String): Boolean {
        if (Files.isSymbolicLink(directory.toPath())) return false
        val files = directory.listFiles() ?: return !directory.exists()
        val expected = header.toByteArray()
        var success = true
        for (file in files) {
            if (!name.matches(file.name)) continue
            val path = file.toPath()
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) continue
            val removed = runCatching {
                val matches = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).buffered().use { input ->
                    expected.all { input.read() == it.toInt() }
                }
                !matches || Files.deleteIfExists(path)
            }.getOrDefault(false)
            if (!removed) success = false
        }
        return success
    }
}
