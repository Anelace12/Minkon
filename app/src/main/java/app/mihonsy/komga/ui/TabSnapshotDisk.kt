package app.mihonsy.komga.ui

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Rebuildable private catalogue snapshots. Each account/query has its own atomic file. */
@OptIn(ExperimentalSerializationApi::class)
internal class TabSnapshotDisk(private val directory: File) {
    constructor(context: Context) : this(File(context.cacheDir, "komga-tab-snapshots-v1"))

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun <T> read(scope: String, key: String, serializer: KSerializer<T>): T? = withContext(Dispatchers.IO) {
        val file = fileFor(scope, key)
        try {
            if (file.length() !in 1..MAX_FILE) return@withContext null
            file.inputStream().buffered().use { json.decodeFromStream(serializer, it) }.also {
                file.setLastModified(System.currentTimeMillis())
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    suspend fun <T> write(scope: String, key: String, serializer: KSerializer<T>, value: T) = withContext(Dispatchers.IO) {
        val target = fileFor(scope, key)
        var temporary: File? = null
        try {
            directory.mkdirs()
            val part = File.createTempFile("snapshot-", ".part", directory)
            temporary = part
            part.outputStream().use { raw ->
                val bounded = object : OutputStream() {
                    var written = 0L
                    override fun write(b: Int) {
                        if (++written > MAX_FILE) throw IOException("Snapshot too large")
                        raw.write(b)
                    }
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        written += len
                        if (written > MAX_FILE) throw IOException("Snapshot too large")
                        raw.write(b, off, len)
                    }
                }
                bounded.buffered().use { json.encodeToStream(serializer, value, it) }
            }
            val context = currentCoroutineContext()
            synchronized(fileLock) {
                context.ensureActive()
                Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                val files = directory.listFiles { file -> file.extension == "json" }.orEmpty()
                var bytes = files.sumOf { it.length() }
                for (file in files.sortedBy { it.lastModified() }) {
                    if (bytes <= MAX_TOTAL) break
                    val size = file.length()
                    if (file.delete()) bytes -= size
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Snapshot storage is best effort; the successful live response remains usable.
        } finally {
            temporary?.delete()
        }
        Unit
    }

    private fun fileFor(scope: String, key: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest("$scope\u0000$key".toByteArray())
        return File(directory, hash.joinToString("") { "%02x".format(it) } + ".json")
    }

    private companion object {
        val fileLock = Any()
        const val MAX_FILE = 4L * 1024 * 1024
        const val MAX_TOTAL = 16L * 1024 * 1024
    }
}
