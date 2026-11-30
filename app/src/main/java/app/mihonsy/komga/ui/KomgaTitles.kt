package app.mihonsy.komga.ui

import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import java.net.URLDecoder
import app.mihonsy.komga.data.KomgaNameCache
import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.SeriesDto

/** A book label shown next to its already displayed series name. Never changes raw filename mode. */
internal fun bookLabelInSeries(title: String, seriesName: String?, useMetadata: Boolean): String {
    if (!useMetadata) return title
    val series = seriesName?.trim()?.takeIf(String::isNotEmpty) ?: return title
    if (!title.startsWith(series, ignoreCase = true) || title.length == series.length) return title
    // Colons often introduce a true subtitle, so they are intentionally excluded.
    val suffix = title.substring(series.length).trimStart { it.isWhitespace() || it in "·•-_–—" }
    return if (volumeAtStart.matches(suffix)) suffix else title
}

/** BookDto adapter for Home/section/shelf renderers that present the series separately. */
internal fun bookLabelInSeries(
    book: BookDto,
    seriesName: String? = book.seriesTitle,
    useMetadata: Boolean = KomgaTitles.current(),
): String {
    val title = if (useMetadata) {
        KomgaTitles.catalogBookTitle(book, seriesName.orEmpty())
    } else {
        KomgaTitles.originalBookName(book)
    }
    return bookLabelInSeries(title, seriesName, useMetadata)
}

private val volumeAtStart = Regex(
    """(?i)^(?:v(?:ol(?:ume)?)?\.?\s*\d+(?:\.\d+)?|第\s*\d+(?:\.\d+)?\s*[卷巻册冊集话話])(?:$|[^\p{L}\p{N}].*|[卷巻册冊集话話].*)""",
)

/**
 * Komiho (2026-11-04): 系列 / 书籍「显示标题」的统一取值口。
 *
 * 设置-Komga 里有一个开关「显示系列标题 / 书籍标题」（默认开）：
 * - 开：显示 Komga 的标题（`metadata.title`，取不到回退 `name`），也就是现在的行为；
 * - 关：显示**原始文件夹名 / 原始文件名**，便于对照磁盘上的实际目录。
 *
 * 实现上刻意做成「进程内缓存 + 非 composable 函数」：
 * 标题在列表/卡片/点击回调里到处用，做成 composable 会逼着每个调用点都插一个 `val`，
 * 改动面反而更大；这里由 App.onCreate 初始化、开关切换时同步刷新，读到的是内存值。
 *
 * 只影响显示，不改 DB 里的漫画名与阅读记录（`KomgaDbBridge` 仍用原始 DTO 的 name）。
 */
object KomgaTitles {

    @Volatile
    private var showTitles: Boolean = true

    /** App 启动时调用一次，把磁盘上的偏好读进内存。 */
    fun init(context: Context) {
        showTitles = runCatching {
            KomgaPreferences(context.applicationContext).showTitles
        }.getOrDefault(true)
    }

    /** 设置页切换开关时调用：写偏好 + 立即刷新内存值。 */
    fun update(context: Context, value: Boolean) {
        showTitles = value
        runCatching { KomgaPreferences(context.applicationContext).showTitles = value }
    }

    fun current(): Boolean = showTitles

    /** 系列显示名：开=标题，关=原始文件夹名（`url` 末段，URL 解码）。 */
    fun series(series: SeriesDto, useMetadata: Boolean = showTitles): String {
        if (useMetadata) {
            return series.metadata.title?.takeIf { it.isNotBlank() } ?: series.name
        }
        return originalSeriesName(series)
    }

    internal fun originalSeriesName(series: SeriesDto): String = lastPathSegment(series.url) ?: series.name

    internal fun originalBookName(book: BookDto): String =
        KomgaNameCache.localReaderFile(book.url, book.name).orEmpty()

    /** 书籍显示名：开=标题（回退文件名），关=原始文件名。 */
    fun book(book: BookDto): String {
        if (showTitles) {
            return book.metadata.title?.takeIf { it.isNotBlank() } ?: book.name
        }
        // 关掉标题时用原始文件名；若服务端给的是带路径的名字，只保留最后一段。
        return originalBookName(book)
    }

    /** A progress card describes a book within a series. Prefer catalog identity over a raw filename. */
    fun recent(series: SeriesDto, book: BookDto, useMetadata: Boolean = showTitles): String {
        val seriesName = if (useMetadata) {
            series.metadata.title.clean() ?: book.seriesTitle.clean() ?: series.name.trim()
        } else {
            lastPathSegment(series.url) ?: series.name.trim()
        }
        return seriesVolumeLabel(seriesName, book, useMetadata)
    }

    /** Shared by live shelves, persisted snapshots and reader labels. No server lookup. */
    internal fun seriesVolumeLabel(seriesName: String, book: BookDto, useMetadata: Boolean, showSeries: Boolean = true): String {
        val number = book.displayNumber?.trim()?.let(::displayVolumeNumber)
        val bookName = if (useMetadata) {
            book.metadata.title.clean()?.let { withoutScanLabels(it, seriesName, number, book.name) }
                ?: if (seriesName.isNotEmpty() && number != null) "" else book.name.trim()
        } else {
            originalBookName(book)
        }
        val literalPrefix = bookName.startsWith(seriesName, ignoreCase = true)
        val prefix = bookName.take(seriesName.length)
        val variantPrefix = !literalPrefix && useMetadata && prefix.length == seriesName.length &&
            seriesName.isNotEmpty() && prefix.any { Character.isIdeographic(it.code) } &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && HanNames.equivalent(prefix, seriesName)
        val matchesSeries = seriesName.isNotEmpty() && (literalPrefix || variantPrefix)
        val same = matchesSeries && bookName.length == seriesName.length
        val containsSeries = matchesSeries && bookName.length > seriesName.length && (
            !bookName[seriesName.length].isLetter() || Character.isIdeographic(seriesName.last().code)
        )
        val volumeTitle = if (containsSeries) bookName.drop(seriesName.length).trimStart { !it.isLetterOrDigit() } else bookName
        if (!showSeries) {
            return when {
                same -> number ?: bookName
                containsSeries && bookName[seriesName.length] != ':' && bookName[seriesName.length] != '：' &&
                    volumeAtStart.matches(volumeTitle) -> volumeTitle
                else -> bookName.ifBlank { number.orEmpty() }
            }
        }
        val addNumber = useMetadata && number != null && !containsVolume(volumeTitle, number)
        if (containsSeries && !addNumber && literalPrefix) return bookName
        return listOfNotNull(
            seriesName.takeIf(String::isNotBlank),
            number.takeIf { addNumber },
            volumeTitle.takeIf { !same && it.isNotBlank() },
        ).distinct().joinToString(" · ")
    }

    internal fun catalogBookTitle(book: BookDto, seriesName: String): String {
        val title = book.metadata.title.clean() ?: book.name.trim()
        val number = book.displayNumber?.trim()?.let(::displayVolumeNumber)
        return withoutScanLabels(title, seriesName, number, book.name)
    }

    private val archiveExtension = Regex("""\.(?:cbz|cbr|cb7|cbt|zip|rar|7z|pdf|epub)$""", RegexOption.IGNORE_CASE)
    private val tag = Regex("""\[([^\[\]\r\n]+)\]""")
    private val leadingTags = Regex("""^(?:\[[^\[\]\r\n]+\]\s*){2,}""")
    private val fileId = Regex("""(?:scan|img|page)[ _-]*\d+""", RegexOption.IGNORE_CASE)

    /** Komga can populate metadata.title from an archive's basename. Clean only the recent card. */
    private fun withoutScanLabels(title: String, seriesName: String, number: String?, rawName: String): String {
        if (number == null || seriesName.isBlank()) return title
        val stem = title.replace(archiveExtension, "")
        val rawStem = lastPathSegment(rawName)?.replace(archiveExtension, "")
        val echoesFile = stem.equals(rawStem, ignoreCase = true)
        val brackets = stem.replace('【', '[').replace('】', ']').replace('［', '[').replace('］', ']')
        val prefix = leadingTags.find(brackets)
            ?: return if (echoesFile && fileId.matches(stem)) "" else title
        val labels = tag.findAll(prefix.value).map { it.groupValues[1].trim() }.toList()
        val containsSeriesTag = labels.any {
            it.equals(seriesName, ignoreCase = true) ||
                (it.length == seriesName.length && it.any { c -> Character.isIdeographic(c.code) } &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && HanNames.equivalent(it, seriesName))
        }
        if (!echoesFile && !containsSeriesTag) return title

        // Keep the original volume spelling and everything following it (including real subtitles).
        val tail = stem.substring(prefix.range.last + 1).trim()
        if (containsVolume(tail, number)) return tail
        val taggedVolume = labels.firstOrNull { containsVolume(it, number) } ?: return title
        return if (tail.isEmpty()) taggedVolume else "$taggedVolume · $tail"
    }

    private fun String?.clean() = this?.trim()?.takeIf(String::isNotEmpty)

    private fun displayVolumeNumber(number: String): String {
        if (!number.matches(Regex("""\d+\.\d+"""))) return number
        return number.trimEnd('0').trimEnd('.')
    }

    // Use script conversion only for comparison. Display the server's original spelling.
    @RequiresApi(Build.VERSION_CODES.Q)
    private object HanNames {
        private val simplified by lazy {
            runCatching { android.icu.text.Transliterator.getInstance("Traditional-Simplified") }.getOrNull()
        }

        @Synchronized
        fun equivalent(left: String, right: String): Boolean {
            val converter = simplified ?: return false
            return converter.transliterate(left).equals(converter.transliterate(right), ignoreCase = true)
        }
    }

    internal fun containsVolume(title: String, number: String): Boolean {
        if (title.equals(number, ignoreCase = true)) return true
        val normalized = if (number.matches(Regex("""\d+(?:\.\d+)?"""))) {
            val integer = number.substringBefore('.').trimStart('0').ifEmpty { "0" }
            val fraction = number.substringAfter('.', "")
            if (fraction.isEmpty()) "0*$integer(?:\\.0+)?" else "0*$integer\\.${fraction}0*"
        } else Regex.escape(number)
        return Regex(
            """(?:^\s*|(?:\b(?:v(?:ol(?:ume)?)?|ch(?:apter)?|no)\.?\s*|[#第卷巻冊册話话集]\s*))$normalized(?![\d.]\d)(?=$|[^\p{L}\p{N}]|[卷巻冊册話话集])""",
            RegexOption.IGNORE_CASE,
        ).containsMatchIn(title)
    }

    /**
     * 从 Komga 给的路径里取最后一段（原始文件夹 / 文件名），失败返回 null。
     *
     * Komiho (2026-11-04): **必须先解码再切分**。Komga 的 `url` 是 URL 编码过的路径，斜杠常被编成
     * `%2F`（`/data/Comics%2F%E6%9C%80...`），先前先 `substringAfterLast('/')` 就切不开，
     * 解码后整条路径原样显示出来——就是「原始文件夹名把路径也显示了」。
     * 同时兼容 Windows 风格的反斜杠（Komga 跑在 Windows 上时可能出现）。
     */
    internal fun lastPathSegment(raw: String?): String? {
        val text = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val decoded = runCatching { URLDecoder.decode(text.replace("+", "%2B"), "UTF-8") }.getOrDefault(text)
        val segment = decoded
            .trimEnd('/', '\\')
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .trim()
        return segment.takeIf { it.isNotBlank() }
    }
}
