package eu.kanade.tachiyomi.diagnostic

import java.io.File
import java.nio.file.Files
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class DiagnosticExportsTest {
    @Test
    fun oldReaderAndServerMessagesAreRedactedWithoutLosingOrderingAndTimings() {
        val privateMessages = listOf(
            "打开文件 relPath=私人 目录/卷一.cbz uri=content://test",
            "打开文件失败 raw=https://private.invalid/dav/book?token=secret",
            "打开文件 name=Private Title pick=private mangaUrl=abc chapterUrl=xyz",
            "按文件身份复用章节 id=5 from=Private Title key=123",
            "切换相邻章节失败 chapter=private",
            "Loading adjacent private",
            "Recycling chapter Private Title",
            "Error updating cover for Private Title",
            "Image is in journal but file is missing: private",
            "Setting private as active",
            "页加载失败 page=8 chapter=private",
            "图片条目缺失(第 1 页): private",
            "打开第 1 页图片: private 耗时=3ms",
            "page=998B compact-read entry=private|2",
            "page=998B prealloc=998 path=private",
            "PDF open: path=private impl=test",
            "[Smb] 建连完成 nas.local:445（user=private）",
            "[Smb] TreeConnect 完成 \\nas.local\\private，耗时 6ms",
            "[Smb] 列目录 private 完成，1 项，耗时 8ms",
            "[WebDav] PROPFIND private -> 1 项",
            "[Cloud115] 直链失效，重新取链（private）",
            "刷新令牌失败 conn=private code=1 msg=private state=error raw=private",
            "[RemoteCache] 大文件缓存确认 name=private size=100",
            """{"refresh_token": "private"}""",
            "Authorization: Basic private",
            "java.io.FileNotFoundException: Private Title",
        )
        val disk = privateMessages.joinToString("\n") { "2000|I|Reader|$it" } +
            "\n3000|W|Server|[Smb] 列目录完成，1 项，耗时 8ms"
        val native = "1000|D|Timing|page=3 pure=29ms\n4000|E|Loader|页加载失败 page=8 error=IOException"
        val lines = DiagnosticLogBuffer.formatSnapshot(disk, native).lines()
        assertTrue(lines.first().endsWith("D/Timing: page=3 pure=29ms"))
        privateMessages.forEachIndexed { index, message ->
            assertTrue(lines[index + 1].endsWith("I/Reader: [redacted]"), message)
        }
        assertTrue(lines[lines.lastIndex - 1].endsWith("W/Server: [Smb] 列目录完成，1 项，耗时 8ms"))
        assertTrue(lines.last().endsWith("E/Loader: 页加载失败 page=8 error=IOException"))
    }

    @Test
    fun clearRecognizesOnlyGeneratedCopiesInTheirOwnCacheRoots(@TempDir root: File) {
        val cache = root.resolve("internal").apply { mkdir() }
        val external = root.resolve("external").apply { mkdir() }
        val exported = DiagnosticExports.write(cache) { "App version: dev\n" to "sample" }
        val current = exported.readText()
        assertTrue(exported.name.startsWith("minkon_debug_"))
        assertTrue(current.startsWith("Minkon diagnostic log\nExported at: "))
        assertTrue(current.endsWith("App version: dev\nsample"))
        val name = "komiho_debug_20260623_123459.txt"
        val legacy = "Komiho diagnostic log\nExported at: date\nold"
        external.resolve(name).writeText(legacy)
        val survivors = mapOf(
            root.resolve(name) to legacy,
            cache.resolve(name) to legacy,
            external.resolve(exported.name) to current,
            external.resolve("backup_$name") to legacy,
            external.resolve("$name.bak") to legacy,
            external.resolve("komiho_debug_1234.txt") to legacy,
            external.resolve("komiho_debug_20260623_123458.txt") to "unrelated",
            external.resolve("subdir").apply { mkdir() }.resolve(name) to legacy,
        )
        survivors.forEach { (file, text) -> file.writeText(text) }
        val link = external.resolve("komiho_debug_20260623_123457.txt").toPath()
        Files.createSymbolicLink(link, root.resolve(name).toPath())
        assertTrue(DiagnosticExports.clear(cache, external))
        assertFalse(exported.exists())
        assertFalse(external.resolve(name).exists())
        assertTrue(Files.isSymbolicLink(link))
        survivors.forEach { (file, text) -> assertEquals(text, file.readText()) }
        assertTrue(DiagnosticExports.clear(cache, external))
    }

    @Test
    fun missingExternalStorageDoesNotBlockInternalCleanup(@TempDir cache: File) {
        val file = DiagnosticExports.write(cache) { "" to "" }
        assertTrue(DiagnosticExports.clear(cache, null))
        assertFalse(file.exists())
    }
}
