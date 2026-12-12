package app.mihonsy.komga.source

import android.content.Context
import app.mihonsy.komga.data.KomgaNameCache
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaAuthType
import app.mihonsy.komga.data.KomgaConnection
import app.mihonsy.komga.data.KomgaPageListException
import app.mihonsy.komga.data.readerScope
import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.consumeKomgaResponse
import app.mihonsy.komga.data.model.combinedTags
import app.mihonsy.komga.data.withAppLanguage
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.network.newCachelessCallWithProgress
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.Credentials
import okhttp3.Headers
import okhttp3.Response
import rx.Observable
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Komiho V2 (R-1): app-internal Komga data source.
 *
 * Bridges the native MihonSY reader to Komga:
 * - series -> manga (url = komga://series/{id})
 * - books -> chapters (url = komga://book/{id})
 * - book pages -> reader pages (imageUrl = Komga page endpoint)
 *
 * Not a plugin: registered directly in AndroidSourceManager alongside the
 * built-in SY sources, so the whole extension machinery stays untouched.
 */
class KomgaSource(private val context: Context, private val pinned: KomgaConnection? = null) : HttpSource() {

    companion object {
        const val ID = 1_000_001L
        const val SERIES_URL_PREFIX = "komga://series/"
        const val BOOK_URL_PREFIX = "komga://book/"
    }

    private val prefs: KomgaPreferences by lazy {
        KomgaPreferences(context.applicationContext)
    }

    private val scopedSources = ConcurrentHashMap<KomgaConnection, KomgaSource>()

    fun forUrl(url: String): KomgaSource = requireNotNull(forUrlOrNull(url)) { "Komga connection unavailable" }

    internal fun forUrlOrNull(url: String): KomgaSource? {
        val connections = prefs.connections()
        val partition = url.substringAfter("://").substringAfter('/').substringBefore('/', "")
        val connection = if (partition.isEmpty()) {
            connections.singleOrNull()
        } else {
            connections.firstOrNull { it.readerScope() == partition }
        } ?: return null
        if (pinned == connection) return this
        if (scopedSources.size > 16) scopedSources.clear()
        return scopedSources.getOrPut(connection) { KomgaSource(context.applicationContext, connection) }
    }

    val readerPartition get() = connection().readerScope()
    private fun connection() = pinned ?: prefs.connection()

    override val client: okhttp3.OkHttpClient by lazy {
        network.client.newBuilder().addNetworkInterceptor(app.mihonsy.komga.data.KomgaRedirectHeaders).build()
    }

    internal val noRedirectClient: okhttp3.OkHttpClient by lazy {
        client.newBuilder().followRedirects(false).followSslRedirects(false).build()
    }

    override val id: Long = ID
    override val name: String = "Komga"
    override val lang: String = "all"
    override val supportsLatest: Boolean = false
    override val baseUrl: String
        get() = connection().baseUrl

    // Komga API key / basic auth must ride along on every image request the
    // reader makes through HttpPageLoader.
    override fun headersBuilder(): Headers.Builder = super.headersBuilder().apply {
        val conn = connection()
        when (conn.authType) {
            KomgaAuthType.API_KEY -> add("X-API-Key", conn.apiKey)
            KomgaAuthType.BASIC -> add("Authorization", Credentials.basic(conn.username, conn.password))
        }
    }

    /**
     * 基类 [eu.kanade.tachiyomi.source.online.HttpSource.headers] 是 `by lazy`——一旦被首次
     * 访问就永久缓存。若在「添加 Komga 连接之前」被访问过（例如启动期的任何遍历），
     * 缓存下来的就是**不含鉴权**的 headers，之后即使添加了连接，图片请求仍然 401
     * （表现：首次添加源后封面全空）。这里改为每次都从最新 connection 构建，
     * 保证新添加 / 改过密钥后立即生效。
     */
    override val headers: Headers get() = headersBuilder().build()

    internal fun apiClient(): KomgaApiClient = KomgaApiClient(connection())

    override fun fetchMangaDetails(manga: SManga): Observable<SManga> = Observable.fromCallable {
        val seriesId = manga.url.substringAfterLast('/')
        val series = runBlocking { forUrl(manga.url).apiClient().getSeriesDetail(seriesId) }
        SManga(
            url = manga.url,
            title = series.metadata.title ?: series.name,
            artist = series.metadata.authors.firstOrNull { it.role == "ARTIST" }?.name,
            author = series.metadata.authors.firstOrNull { it.role == "WRITER" }?.name,
            description = series.metadata.summary,
            // Komiho: genres 与 tags 一起给 —— Manga.mangaType() 靠标签里的 webtoon / long strip
            // 判定条漫。分隔符必须是 ", "（SManga.getGenres() 就是按这个切的，原先用 "," 会把
            // 整串当成一个标签）。
            genre = series.metadata.combinedTags().joinToString(", "),
            initialized = true,
        ).also { it.memo = KomgaNameCache.series(manga.memo, series.metadata, series.url) }
    }

    override fun fetchChapterList(manga: SManga): Observable<List<SChapter>> = Observable.fromCallable {
        val seriesId = manga.url.substringAfterLast('/')
        val client = forUrl(manga.url).apiClient()
        val books = runBlocking { client.getSeriesBooks(seriesId) }.content
        books.sortedBy { it.number ?: Int.MAX_VALUE }.mapIndexed { i, book ->
            SChapter(
                name = book.name,
                url = client.bookUrl(book.id),
                chapter_number = (book.number ?: i + 1).toFloat(),
            ).also { it.memo = KomgaNameCache.book(it.memo, book) }
        }
    }

    override fun fetchPageList(chapter: SChapter): Observable<List<Page>> = Observable.fromCallable {
        runBlocking { getPageList(chapter) }
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val bookId = chapter.url.substringAfterLast('/')
        val client = apiClient()
        val pageDtos = try {
            client.getBookPages(bookId, cancelThroughBody = true, knownPageCount = KomgaNameCache.pageCount(chapter.memo))
        } catch (_: KomgaPageListException) {
            throw KomgaPageListException(
                context.withAppLanguage().getString(eu.kanade.tachiyomi.R.string.komga_inconsistent_pages),
            )
        }

        // Komiho: Komga 对 mediaProfile = EPUB 的书（含文字的 EPUB 电子书）**不提供图片页**。
        // 实测：GET /books/{id}/pages 返回空数组、GET /books/{id}/pages/{n}
        // 直接 500（"Epub profile does not support getting page content"）。只有「纯图片型」
        // 的 EPUB 才会被 Komga 判为 DIVINA 并暴露图片页。
        // 这里在页列表为空时补一次书本信息查询，给出明确原因，避免阅读器只报通用的
        // 「没有图片」或者一直卡在加载态。
        if (pageDtos.isEmpty()) {
            val profile = try {
                client.getBook(bookId, cancelThroughBody = true).media.mediaProfile
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (profile.equals("EPUB", ignoreCase = true)) {
                // 语言要跟随「应用语言」——本类的 context 是 AndroidSourceManager 传进来的
                // application context，未套用 KomgaBaseActivity 的语言包装，直接取会落到
                // 系统语言（表现：应用内切成中文，这条提示仍是英文）。
                throw Exception(
                    context.withAppLanguage().stringResource(MR.strings.komga_book_profile_epub_unsupported),
                )
            }
        }

        return pageDtos.mapIndexed { index, p ->
            val imageUrl = client.pageImageUrl(bookId, p.number)
            Page(index, url = imageUrl, imageUrl = imageUrl)
        }
    }

    // Page.imageUrl is already the final Komga image URL — never resolve via network.
    override fun fetchImageUrl(page: Page): Observable<String> =
        Observable.just(page.imageUrl ?: page.url)

    internal suspend fun transferReaderImage(
        page: Page,
        onRequestFailure: (IOException) -> IOException,
        consume: (Response, () -> Unit) -> Unit,
    ) {
        client.newCachelessCallWithProgress(imageRequest(page), page).consumeKomgaResponse(onRequestFailure) { response, checkActive ->
            if (!response.isSuccessful) throw HttpException(response.code)
            consume(response, checkActive)
        }
    }

    // Komga 的 manga/chapter url 使用内部 scheme `komga://series|book/{id}`，并非真实
    // 网页 URL。Mihon 的默认 getChapterUrl()/getMangaUrl() 会做 `baseUrl + url`，拼出
    // `http://host:portkomga://...` 这种非法 URL，在 HttpUrl 解析端口时抛
    // IllegalArgumentException（Invalid URL port: "10007komga:"）。
    // 这两个方法仅用于「在浏览器打开」类的辅助功能，对 Komga 无意义，直接返回
    // 原始 scheme url（或 null 让调用方安全降级），避免崩溃。
    override fun getChapterUrl(chapter: SChapter): String = chapter.url
    override fun getMangaUrl(manga: SManga): String = manga.url
}
