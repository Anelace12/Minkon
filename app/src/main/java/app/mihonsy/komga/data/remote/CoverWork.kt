package app.mihonsy.komga.data.remote

import mihon.core.common.archive.RandomAccessSource
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.CancellationException

/** A single cover decode owns its source copy, fallback files and extracted images. */
internal class CoverWork private constructor(val directory: File, pdf: Boolean) : Closeable {
    val source = directory.resolve(if (pdf) "source.pdf" else "source.mobi")
    val pages = directory.resolve("pages")

    /** Some SAF providers return an unknown length. Still require a nonempty stream. */
    fun copyFrom(input: InputStream, expected: Long) {
        val copied = Files.newOutputStream(source.toPath(), StandardOpenOption.CREATE_NEW).use { output ->
            input.copyTo(output, 64 * 1024)
        }
        if (copied == 0L || (expected > 0 && copied != expected)) throw EOFException("Incomplete cover source")
    }

    fun copyFrom(input: RandomAccessSource) {
        val size = input.size
        if (size <= 0) throw EOFException("Missing cover source")
        Files.newOutputStream(source.toPath(), StandardOpenOption.CREATE_NEW).use { output ->
            var offset = 0L
            while (offset < size) {
                val count = minOf(1L shl 20, size - offset).toInt()
                val chunk = input.read(offset, count)
                if (chunk.size !in 1..count) throw EOFException("Incomplete cover source")
                output.write(chunk)
                offset += chunk.size
            }
        }
    }

    override fun close() {
        // walkFileTree does not follow symbolic links. Only remove this request's subtree.
        Files.walkFileTree(directory.toPath(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.deleteIfExists(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                if (exc != null) throw exc
                Files.deleteIfExists(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }

    companion object {
        /** Cover generation is optional. A bad book cannot stop the shelf from loading. */
        fun <T> decode(cacheDir: File, pdf: Boolean, block: (CoverWork) -> T?): T? = try {
            val root = Files.createDirectories(cacheDir.resolve("cover_work").toPath())
            if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) throw IOException("Invalid cover directory")
            CoverWork(Files.createTempDirectory(root, "work-").toFile(), pdf).use(block)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            // Optional native document decoder unavailable on this device.
            null
        }
    }
}
