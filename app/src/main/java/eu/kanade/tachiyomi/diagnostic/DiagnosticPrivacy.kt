package eu.kanade.tachiyomi.diagnostic

/**
 * Files written by older releases can still contain reader paths and server
 * responses. Replace the whole message, as a file name can contain spaces,
 * delimiters, or a second URL. Keep the timestamp, tag and severity.
 */
internal object DiagnosticPrivacy {
    private val privateField = Regex(
        """(?i)(?:^|[^a-z0-9_])(?:url|uri|mangaUrl|chapterUrl|raw|fileName|name|path|relPath|entry|zip|""" +
            """pick|pickCode|cid|conn|host|user|chapter|title|msg|password|access_token|refresh_token|""" +
            """authorization|cookie)["']?\s*[:=]""",
    )
    private val legacyText = Regex(
        """^(?:Loading (?!pages$|chapter$|adjacent chapter$)|Preloading (?!chapter$)|Setting .+ as active|""" +
            """Recycling chapter |Error setting manga details from local metadata for |Error updating cover for |""" +
            """Image is in journal but file is missing:|跳过已删除的本地章节 |MihonSY auto-webtoon: chapter |图片条目缺失\(第 [0-9]+ 页\):|""" +
            """打开第 [0-9]+ 页图片:|PDF open failed:|按文件身份复用章节 id=|身份 size=|""" +
            """\[Smb\] (?:列目录 |建连完成 |TreeConnect 完成 |预热完成 |预热失败 |回收空闲会话 |""" +
            """会话已断开，重建:|关闭会话耗时 [0-9]+ms:|共享枚举失败|文件信息查询失败)|""" +
            """\[WebDav\] (?:PROPFIND .* ->|已迁移 .*\()|\[Cloud115\] 直链失效，重新取链（|""" +
            """\[(?:Smb|WebDav|Cloud115)\] (?:命中整本缓存，跳过下载:|整本缓存完成:|磁盘缓存超限，淘汰:|.*扫描失败|定位点开图片失败)|""" +
            """\[(?:RemotePageCache|SmbCover|WebDavCover|Cloud115Cover)\]|""" +
            """\[Archive\] 索引不可用.*libarchive:|RemoteZipReader 解析失败，回落 libarchive 路径:)""",
    )

    fun forExport(message: String): String {
        if ("://" in message || "/storage/" in message || "/data/" in message ||
            "Exception:" in message || "Exception at " in message || "Bearer " in message ||
            (" at " in message && ".kt:" in message) ||
            privateField.containsMatchIn(message) || legacyText.containsMatchIn(message)
        ) {
            return "[redacted]"
        }
        return message
    }
}
