package app.mihonsy.komga.data

import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.CollectionDto
import app.mihonsy.komga.data.model.LibraryDto
import app.mihonsy.komga.data.model.PageDto
import app.mihonsy.komga.data.model.PageableDto
import app.mihonsy.komga.data.model.ReadProgressUpdateDto
import app.mihonsy.komga.data.model.ReadingListDto
import app.mihonsy.komga.data.model.SeriesDto
import app.mihonsy.komga.data.model.AuthorDto
import app.mihonsy.komga.data.model.GenreDto
import java.io.BufferedInputStream
import java.io.IOException
import java.util.WeakHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromStream
import logcat.LogPriority
import okhttp3.ConnectionPool
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat

/**
 * Komga REST API 客户端（重写，非插件机制）。
 * 以 Komga 为唯一真源，所有方法直接对应当前服务器的实时状态。
 */
class KomgaApiClient(
    private val connection: KomgaConnection,
    private val client: OkHttpClient = defaultOkHttp(),
) {

    val readerScope = connection.readerScope()
    fun bookUrl(id: String) = "komga://book/$readerScope/$id"
    fun seriesUrl(id: String) = "komga://series/$readerScope/$id"

    private val json get() = sharedJson
    private val normalizedBaseUrl = normalizeBaseUrl(connection.baseUrl)

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private var authToken: String? = null
    private var cookies: List<String> = emptyList()

    init {
        require(connection.baseUrl.isNotBlank()) { "服务器地址不能为空" }
    }

    // ---------- 认证 ----------

    /** 登录 / 验证凭据，成功返回当前用户（非 null 表示可用）。 */
    suspend fun login(): String? {
        return withIOContext {
            val request = Request.Builder()
                .url(apiUrl("/api/v1/login"))
                .apply { authHeaders() }
                .get()
                .build()
            client.newCall(request).execute().use { resp ->
                noteConnection(resp)
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) null else body
            }
        }
    }

    /** 测试连接：尝试获取库列表，成功即连接有效。 */
    suspend fun testConnection(): Result<Unit> {
        return runCatching { getLibraries() }.map { }
    }

    // ---------- 库 ----------

    suspend fun getLibraries(): List<LibraryDto> {
        return get("/api/v1/libraries", ListSerializer())
    }

    // ---------- 系列 ----------

    suspend fun getSeries(
        libraryId: String? = null,
        search: String? = null,
        readStatus: String? = null,
        genre: List<String>? = null,
        tag: List<String>? = null,
        author: List<String>? = null,
        page: Int = 0,
        size: Int = 60,
        sort: String? = null,
    ): PageableDto<SeriesDto> {
        val params = buildMap<String, Any> {
            libraryId?.let { put("library_id", it) }
            search?.let { put("search", it) }
            readStatus?.let { put("read_status", it) }
            genre?.let { put("genre", it) }
            tag?.let { put("tag", it) }
            // Komga GET /api/v1/series author filter param is "author" (singular),
            // value format "name,role". Using the plural "authors" is silently
            // ignored by Komga → returns all series (filter appears to do nothing).
            author?.let { put("author", it) }
            put("page", page.toString())
            put("size", size.toString())
            sort?.let { put("sort", it) }
        }
        return get("/api/v1/series", PageableSerializer(), params)
    }

    /** Aggregate tag names across all libraries — backs the Komelia-style filter panel. */
    suspend fun getSeriesTags(libraryId: String? = null): List<String> {
        val params = buildMap { libraryId?.let { put("library_id", it) } }
        return get("/api/v1/tags/series", ListSerializer(), params)
    }

    /** Aggregate genre names across all libraries. */
    suspend fun getSeriesGenres(libraryId: String? = null): List<String> {
        val params = buildMap { libraryId?.let { put("library_id", it) } }
        return get("/api/v1/genres", ListSerializer<GenreDto>(), params).map { it.name }
    }

    /** Aggregate authors (name+role) across all libraries. */
    suspend fun getSeriesAuthors(libraryId: String? = null): List<AuthorDto> {
        val params = buildMap { libraryId?.let { put("library_id", it) } }
        return get("/api/v1/authors", ListSerializer<AuthorDto>(), params)
    }

    /** Recently updated series — GET /api/v1/series/updated (official endpoint, mirrors the web UI). */
    suspend fun getUpdatedSeries(size: Int = 200, page: Int = 0): PageableDto<SeriesDto> {
        val params = mapOf("size" to size.toString(), "page" to page.toString())
        return get("/api/v1/series/updated", PageableSerializer(), params)
    }

    suspend fun getSeriesDetail(seriesId: String): SeriesDto {
        return get("/api/v1/series/$seriesId", ObjectSerializer(), cancelThroughBody = true)
    }

    suspend fun getSeriesBooks(
        seriesId: String,
        page: Int = 0,
        size: Int = 100,
        // SY: 书籍列表的排序/阅读状态筛选走服务端（与 /api/v1/series 同口径）。
        // sort 形如 "metadata.numberSort,asc"；read_status 取 UNREAD / READ / IN_PROGRESS。
        readStatus: String? = null,
        sort: String? = null,
    ): PageableDto<BookDto> {
        val params = buildMap<String, Any> {
            put("page", page.toString())
            put("size", size.toString())
            readStatus?.let { put("read_status", it) }
            sort?.let { put("sort", it) }
        }
        return get("/api/v1/series/$seriesId/books", PageableSerializer(), params, cancelThroughBody = true)
    }

    // ---------- 书 ----------

    suspend fun getBook(bookId: String, cancelThroughBody: Boolean = false): BookDto {
        return get("/api/v1/books/$bookId", ObjectSerializer(), cancelThroughBody = cancelThroughBody)
    }

    /** Next book in the series — GET /api/v1/books/{id}/next. null = no next. */
    suspend fun getBookNext(bookId: String): BookDto? {
        return runCatching { get<BookDto>("/api/v1/books/$bookId/next", ObjectSerializer()) }.getOrNull()
    }

    /** Previous book in the series — GET /api/v1/books/{id}/previous. null = none. */
    suspend fun getBookPrevious(bookId: String): BookDto? {
        return runCatching { get<BookDto>("/api/v1/books/$bookId/previous", ObjectSerializer()) }.getOrNull()
    }

    /** Global books list (Home "recently added books" / "recently read books"). */
    suspend fun getBooks(
        sort: String? = null,
        size: Int = 20,
        page: Int = 0,
        readStatus: String? = null,
    ): PageableDto<BookDto> {
        val params = buildMap {
            put("page", page.toString())
            put("size", size.toString())
            sort?.let { put("sort", it) }
            readStatus?.let { put("read_status", it) }
        }
        return get("/api/v1/books", PageableSerializer(), params)
    }

    /**
     * Continue-reading books — GET /api/v1/books/ondeck. This is the data
     * source behind the Komga web UI's "Continue Reading" row (books with
     * a read progress, next up to read), NOT series?read_status=IN_PROGRESS.
     */
    suspend fun getBooksOnDeck(size: Int = 20, page: Int = 0): PageableDto<BookDto> {
        val params = mapOf("size" to size.toString(), "page" to page.toString())
        return get("/api/v1/books/ondeck", PageableSerializer(), params)
    }

    suspend fun getBookPages(
        bookId: String,
        cancelThroughBody: Boolean = false,
        knownPageCount: Int = 0,
    ): List<PageDto> {
        val pages: List<PageDto> = get("/api/v1/books/$bookId/pages", ListSerializer(), cancelThroughBody = cancelThroughBody)
        // A text EPUB has no image list. Let the caller explain this separately.
        if (pages.isEmpty()) return pages
        // Progress uses the one-based image number. Array position alone could count
        // a duplicate final image as a completed volume.
        val ordered = if (pages.indices.all { pages[it].number == it + 1 }) pages else {
            pages.sortedBy { it.number }.also { sorted ->
                if (sorted.indices.any { sorted[it].number != it + 1 }) throw KomgaPageListException()
            }
        }
        // A complete-looking prefix can still be a truncated response. The catalogue
        // itself may predate a replacement, so check the book only when counts differ.
        if (knownPageCount > 0 && ordered.size != knownPageCount) {
            val book = getBook(bookId, cancelThroughBody)
            if (book.id != bookId || book.media.pagesCount != ordered.size) throw KomgaPageListException()
        }
        return ordered
    }

    /** 页图片 URL（阅读器加载用，需认证） */
    fun pageImageUrl(bookId: String, pageNumber: Int, raw: Boolean = false): String {
        val suffix = if (raw) "/raw" else ""
        return apiUrl("/api/v1/books/$bookId/pages/$pageNumber$suffix")
    }

    /**
     * 单页缩图 URL（阅读器进度气泡用）。服务端预生成，最大边固定缩到 300px，
     * 走与页图片相同的认证，本地零解码成本。需 PAGE_STREAMING 角色。
     */
    fun pageThumbnailUrl(bookId: String, pageNumber: Int): String {
        return apiUrl("/api/v1/books/$bookId/pages/$pageNumber/thumbnail")
    }

    /**
     * Cover thumbnail URLs. NOTE: Komga's thumbnail endpoints accept NO size
     * query parameters (openapi confirmed — /series/{id}/thumbnail and
     * /books/{id}/thumbnail have only the id path param). A ?height= hint is
     * silently ignored, so the URL must stay identical to what the Komga web
     * UI uses. Thumbnail resolution is fixed by what the server generated;
     * to get sharper covers the server must regenerate them
     * (PUT /api/v1/books/thumbnails?for_bigger_result_only=true, ADMIN).
     */
    fun seriesThumbnailUrl(seriesId: String): String {
        return apiUrl("/api/v1/series/$seriesId/thumbnail")
    }

    fun bookThumbnailUrl(bookId: String): String {
        return apiUrl("/api/v1/books/$bookId/thumbnail")
    }

    // ---------- 进度 ----------
    // A lost reply can follow an applied edit. Only the caller can reconcile it against
    // newer reading on another device. Never follow a redirect to an unrelated GET 200.
    private val mutationClient by lazy {
        client.newBuilder().retryOnConnectionFailure(false).followRedirects(false).build()
    }

    // An HTTP/1.0 socket can look idle until its FIN arrives. Remember a closing
    // server across the screens that share its pool. Do not retry a one-shot call.
    private fun HttpUrl.origin() = Triple(scheme, host, port)
    private fun avoidIdleSockets(request: Request) = synchronized(closingServers) {
        closingServers[client.connectionPool]?.contains(request.url.origin()) == true
    }

    private fun OkHttpClient.withoutIdleSockets(): OkHttpClient =
        newBuilder().connectionPool(ConnectionPool(0, 1, TimeUnit.MINUTES)).build()

    private val freshMutationClient by lazy { mutationClient.withoutIdleSockets() }
    private val freshDownloadClient by lazy { downloadClient.withoutIdleSockets() }

    private fun noteConnection(response: Response) {
        if (response.protocol != Protocol.HTTP_1_0) return
        val tokens = response.headers("Connection").flatMap { it.split(',') }.map { it.trim().lowercase() }
        if ("keep-alive" in tokens && "close" !in tokens) return
        synchronized(closingServers) {
            closingServers.getOrPut(client.connectionPool) { mutableSetOf() }.add(response.request.url.origin())
        }
    }

    private suspend fun sendMutation(method: String, path: String, payload: String? = null, etag: String? = null) {
        mutate<Unit>(method, path, payload, etag) { response ->
            // These endpoints return no representation. A gateway can answer 200 with a login
            // page, or 202 before the write commits. Keep the journal pending in either case.
            if (response.code == 204) return@mutate
            val body = response.body
            if (response.code != 200 || body.contentType()?.subtype == "html" ||
                body.contentLength() > 0 || !body.source().exhausted()
            ) throw IOException("未能核对写入结果")
        }
    }

    private suspend fun <T> mutate(
        method: String,
        path: String,
        payload: String?,
        etag: String? = null,
        consume: (Response) -> T,
    ): T {
        // Retry-After: 0 on a 503 can trigger a follow-up even with connection retries
        // disabled. Mark empty POST and DELETE bodies one-shot too.
        val bytes = payload?.toByteArray() ?: ByteArray(0)
        val body = object : RequestBody() {
            override fun contentType() = jsonMedia.takeIf { payload != null }
            override fun contentLength() = bytes.size.toLong()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) {
                sink.write(bytes)
            }
        }
        val request = Request.Builder()
            .url(apiUrl(path))
            .apply { authHeaders() }
            .apply { if (etag != null) header("If-Match", etag) }
            .method(method, body)
            .build()
        val transport = if (avoidIdleSockets(request)) freshMutationClient else mutationClient
        return transport.newCall(request).consumeKomgaResponse { response, checkActive ->
            if (etag != null && response.code == 412) throw KomgaListChangedException()
            checkSuccessfulAndSaveSession(response)
            checkActive()
            consume(response)
        }
    }

    suspend fun updateReadProgress(bookId: String, page: Int, completed: Boolean = false) {
        sendMutation(
            "PATCH",
            "/api/v1/books/$bookId/read-progress",
            json.encodeToString(ReadProgressUpdateDto.serializer(), ReadProgressUpdateDto(page, completed)),
        )
    }

    /** Removes the read progress of a book (Komga's "mark as unread"). */
    suspend fun deleteReadProgress(bookId: String) {
        sendMutation("DELETE", "/api/v1/books/$bookId/read-progress")
    }

    // ---------- 阅读列表与收藏 ----------

    // Older servers may omit pagination metadata, but a missing content field is never
    // proof of an empty index. A partial index could offer to create an existing name.
    @Serializable
    private data class ListIndexPage<T>(
        val content: List<T>,
        val number: Int? = null,
        val size: Int? = null,
        val totalPages: Int? = null,
        val totalElements: Long? = null,
        val numberOfElements: Int? = null,
        val first: Boolean? = null,
        val last: Boolean? = null,
    )

    private suspend fun <T> listIndex(path: String, serializer: KSerializer<T>, id: (T) -> String): List<T> = withIOContext {
        val pageSerializer = ListIndexPage.serializer(serializer)
        val items = mutableListOf<T>()
        val seen = hashSetOf<String>()
        var totalPages: Int? = null
        var totalElements: Long? = null
        var index = 0
        var pageSize = 0
        var more: Boolean
        do {
            currentCoroutineContext().ensureActive()
            // Some servers ignore unpaged. Continue at the offset of the first full page.
            val params = if (index == 0) mapOf("unpaged" to true) else mapOf("page" to index, "size" to pageSize)
            val page = get(path, pageSerializer, params, cancelThroughBody = true)
            if (index == 0) pageSize = page.size ?: page.content.size
            check(page.number == null || page.number == index)
            check(page.first == null || page.first == (index == 0))
            check(page.size == null || page.size == pageSize)
            check(page.numberOfElements == null || page.numberOfElements == page.content.size)
            check(page.content.size <= pageSize && (index == 0 || page.content.isNotEmpty()))
            check(totalPages == null || page.totalPages == null || totalPages == page.totalPages)
            check(totalElements == null || page.totalElements == null || totalElements == page.totalElements)
            totalPages = totalPages ?: page.totalPages
            totalElements = totalElements ?: page.totalElements
            for (item in page.content) {
                check(seen.add(id(item)))
                items.add(item)
            }
            val continuation = listOfNotNull(
                totalPages?.let {
                    check(index < it || (it == 0 && items.isEmpty()))
                    index + 1 < it
                },
                totalElements?.let {
                    check(items.size <= it)
                    items.size < it
                },
                page.last?.not(),
            ).distinct()
            check(continuation.size == 1 || (index == 0 && continuation.isEmpty()))
            more = continuation.singleOrNull() == true
            if (more) check(pageSize > 0 && page.content.size == pageSize)
            index++
        } while (more)
        items
    }

    suspend fun getReadlists(): List<ReadingListDto> =
        listIndex("/api/v1/readlists", ReadingListDto.serializer()) { it.id }

    suspend fun getReadlist(id: String): ReadingListDto {
        requireListId(id)
        return get("/api/v1/readlists/$id", ObjectSerializer(), cancelThroughBody = true)
    }

    suspend fun getReadlistBooks(readlistId: String): List<BookDto> {
        requireListId(readlistId)
        return listIndex("/api/v1/readlists/$readlistId/books", BookDto.serializer()) { it.id }
    }

    suspend fun getCollections(): List<CollectionDto> =
        listIndex("/api/v1/collections", CollectionDto.serializer()) { it.id }

    suspend fun getCollection(collectionId: String): CollectionDto {
        requireListId(collectionId)
        return get("/api/v1/collections/$collectionId", ObjectSerializer(), cancelThroughBody = true)
    }

    // Replacing all members from a partial or filtered response loses unseen books.
    // Check the original JSON before a default value can turn an omitted list into [].
    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun <T> editableList(path: String, parse: (JsonObject) -> T): ListVersion<T> {
        val request = Request.Builder().url(apiUrl(path)).apply { authHeaders() }.build()
        return client.newCall(request).consumeKomgaResponse { response, _ ->
            val data = handleResponseStream(response) { json.decodeFromStream(JsonObject.serializer(), it) }
                ?: throw KomgaListChangedException()
            val etag = response.header("ETag")?.takeIf { it.length >= 2 && it.first() == '"' && it.last() == '"' }
            ListVersion(parse(data), etag)
        }
    }

    private suspend fun readlistVersion(id: String): ListVersion<ReadingListDto> {
        requireListId(id)
        val path = "/api/v1/readlists/$id"
        val version = editableList(path) { data ->
            val list = json.decodeFromJsonElement(ReadingListDto.serializer(), data)
            requireMembership(data, "bookIds", id, list.id, list.filtered, list.bookIds)
            list
        }
        val data = get("$path/books?unpaged=true", JsonObject.serializer(), cancelThroughBody = true)
        if (data["content"] !is JsonArray) throw KomgaListChangedException()
        val page = json.decodeFromJsonElement(ListIndexPage.serializer(BookDto.serializer()), data)
        val ids = version.value.bookIds
        if ((page.number != null && page.number != 0) || page.first == false || page.last == false ||
            (page.totalPages != null && page.totalPages != 1 && !(ids.isEmpty() && page.totalPages == 0)) ||
            (page.numberOfElements != null && page.numberOfElements != ids.size) ||
            (page.size != null && page.size < ids.size) ||
            (page.totalElements != null && page.totalElements != ids.size.toLong()) ||
            page.content.size != ids.size || page.content.any { it.deleted } ||
            page.content.map { it.id }.toSet() != ids.toSet()
        ) throw KomgaListChangedException()
        return version
    }

    private suspend fun collectionVersion(id: String): ListVersion<CollectionDto> {
        requireListId(id)
        return editableList("/api/v1/collections/$id") { data ->
            val list = json.decodeFromJsonElement(CollectionDto.serializer(), data)
            requireMembership(data, "seriesIds", id, list.id, list.filtered, list.seriesIds)
            // PATCH resends ordered. Never turn a missing value into an instruction to reorder.
            if (data["ordered"] != JsonPrimitive(list.ordered)) throw KomgaListChangedException()
            list
        }
    }

    suspend fun getEditableReadlist(id: String): ReadingListDto = readlistVersion(id).value
    suspend fun getEditableCollection(id: String): CollectionDto = collectionVersion(id).value

    // An empty 204 acknowledges the replacement. When the server returns a list,
    // require its identity and members to agree before optimistically updating the UI.
    private suspend fun patchList(path: String, requested: JsonObject, etag: String?) {
        mutate("PATCH", path, requested.toString(), etag) { response ->
            if (response.code == 204) return@mutate
            val data = json.decodeFromString(JsonObject.serializer(), response.body.string())
            val matches = if (path.startsWith("/api/v1/readlists/")) {
                data["bookIds"] == requested["bookIds"]
            } else {
                val result = data["seriesIds"] as? JsonArray
                val ids = requested.getValue("seriesIds") as JsonArray
                if (requested["ordered"] == JsonPrimitive(true)) result == ids
                else result != null && result.size == ids.size && result.toSet() == ids.toSet()
            }
            if (!matches || data["id"] != JsonPrimitive(path.substringAfterLast('/')) ||
                !data.isUnfiltered()
            ) throw KomgaException("未能核对修改结果")
        }
    }

    // The list ID may be in use on more than one screen. Hold the reservation from the
    // final membership check through the response, even when one screen is cancelled.
    private suspend fun <T> editList(
        path: String,
        fetch: suspend () -> ListVersion<T>,
        update: suspend (T, String?) -> Unit,
    ) = withListEdit(apiUrl(path)) {
        val version = try {
            fetch()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (changed: KomgaListChangedException) {
            throw changed
        } catch (error: Exception) {
            throw KomgaListPreflightException(error)
        }
        currentCoroutineContext().ensureActive()
        update(version.value, version.etag)
    }

    suspend fun deleteReadlist(readlistId: String, expectedMembers: List<String>, expectedName: String) {
        val path = "/api/v1/readlists/$readlistId"
        editList(path, { readlistVersion(readlistId) }) { list, etag ->
            if (list.bookIds != expectedMembers || list.name != expectedName) throw KomgaListChangedException()
            sendMutation("DELETE", path, etag = etag)
        }
    }

    suspend fun deleteCollection(collectionId: String, expectedMembers: List<String>, expectedName: String) {
        val path = "/api/v1/collections/$collectionId"
        editList(path, { collectionVersion(collectionId) }) { list, etag ->
            if (list.seriesIds != expectedMembers || list.name != expectedName) throw KomgaListChangedException()
            sendMutation("DELETE", path, etag = etag)
        }
    }

    suspend fun addBooksToReadlist(readlistId: String, bookIds: List<String>, expectedName: String) {
        val path = "/api/v1/readlists/$readlistId"
        editList(path, { readlistVersion(readlistId) }) { list, etag ->
            if (list.name != expectedName) throw KomgaListChangedException()
            val merged = mergeMembers(list.bookIds, bookIds)
            if (merged != list.bookIds) patchList(path, bookListBody(merged), etag)
        }
    }

    suspend fun removeBooksFromReadlist(
        readlistId: String,
        bookIds: List<String>,
        expectedMembers: List<String>,
        expectedName: String,
    ) {
        val path = "/api/v1/readlists/$readlistId"
        editList(path, { readlistVersion(readlistId) }) { list, etag ->
            if (list.name != expectedName || list.bookIds != expectedMembers ||
                bookIds.isEmpty() || !list.bookIds.containsAll(bookIds)
            ) {
                throw KomgaListChangedException()
            }
            patchList(path, bookListBody(list.bookIds.filterNot(bookIds.toSet()::contains)), etag)
        }
    }

    suspend fun addSeriesToCollection(collectionId: String, seriesIds: List<String>, expectedName: String) {
        val path = "/api/v1/collections/$collectionId"
        editList(path, { collectionVersion(collectionId) }) { list, etag ->
            if (list.name != expectedName) throw KomgaListChangedException()
            val merged = mergeMembers(list.seriesIds, seriesIds)
            if (merged != list.seriesIds) patchList(path, collectionBody(list.name, list.ordered, merged), etag)
        }
    }

    suspend fun removeSeriesFromCollection(
        collectionId: String,
        seriesId: String,
        expectedMembers: List<String>,
        expectedName: String,
    ) {
        val path = "/api/v1/collections/$collectionId"
        editList(path, { collectionVersion(collectionId) }) { list, etag ->
            if (list.name != expectedName || list.seriesIds != expectedMembers || seriesId !in list.seriesIds) {
                throw KomgaListChangedException()
            }
            patchList(path, collectionBody(list.name, list.ordered, list.seriesIds - seriesId), etag)
        }
    }

    suspend fun createReadlist(name: String, bookIds: List<String>): ReadingListDto {
        val members = mergeMembers(emptyList(), bookIds)
        val path = "/api/v1/readlists"
        return withListEdit(apiUrl(path) + "/" + name.trim()) {
            mutate("POST", path, bookListBody(members, name).toString()) { response ->
                val result = json.decodeFromString(ReadingListDto.serializer(), response.body.string())
                verifyCreatedList(result.id, name, result.name, result.filtered, result.bookIds == members)
                result
            }
        }
    }

    suspend fun createCollection(name: String, seriesIds: List<String>): CollectionDto {
        val members = mergeMembers(emptyList(), seriesIds)
        val path = "/api/v1/collections"
        return withListEdit(apiUrl(path) + "/" + name.trim()) {
            mutate("POST", path, collectionBody(name, false, members).toString()) { response ->
                val result = json.decodeFromString(CollectionDto.serializer(), response.body.string())
                verifyCreatedList(
                    result.id, name, result.name, result.filtered,
                    result.seriesIds.size == members.size && result.seriesIds.toSet() == members.toSet(),
                )
                result
            }
        }
    }

    // ---------- 系列级批量操作（书架多选） ----------

    suspend fun markSeriesRead(seriesId: String) {
        sendMutation("POST", "/api/v1/series/$seriesId/read-progress")
    }

    suspend fun markSeriesUnread(seriesId: String) {
        sendMutation("DELETE", "/api/v1/series/$seriesId/read-progress")
    }

    // ---------- 底层 ----------

    private val downloadClient by lazy {
        client.newBuilder()
            .retryOnConnectionFailure(false)
            .addNetworkInterceptor { chain ->
                val response = chain.proceed(chain.request())
                // OkHttp can replay a GET on a 503 with Retry-After: 0 even when
                // connection retries are disabled. Leave retries to the user.
                if (response.code == 503) response.newBuilder().removeHeader("Retry-After").build() else response
            }
            .build()
    }

    /** Keep cancellation attached through the last body read, including while the
     * suspending consumer reports progress. The owner of the read closes the response. */
    private suspend fun <T> download(url: String, consume: suspend (Response) -> T): T = withIOContext {
        val request = Request.Builder().url(apiUrl(url)).apply { authHeaders() }.get().build()
        val transport = if (avoidIdleSockets(request)) freshDownloadClient else downloadClient
        val call = transport.newCall(request)
        suspendCancellableCoroutine<T> { transfer ->
            transfer.invokeOnCancellation { call.cancel() }
            launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    ensureActive()
                    val result = call.execute().use { response ->
                        ensureActive()
                        noteConnection(response)
                        if (!response.isSuccessful) throw KomgaException("下载失败（${response.code}）", response.code)
                        consume(response)
                    }
                    transfer.resume(result)
                } catch (failure: Exception) {
                    transfer.resumeWithException(failure)
                }
            }
        }
    }

    /**
     * 下载带认证的二进制（封面/页图片）。
     * 由调用方决定用什么解码（BitmapFactory / Coil）。
     */
    suspend fun downloadBytes(url: String): ByteArray = download(url) { it.body.bytes() }

    /**
     * 下载整本书文件（原始 CBZ 流）。
     * GET /api/v1/books/{bookId}/file（需 FILE_DOWNLOAD 角色 + 认证）。
     * 复用 downloadBytes 的认证模式，但返回原始 [okhttp3.Response] 让调用方
     * 流式读取 body（整本 CBZ 可能很大，不能 bytes() 整体读）。
     * 在 [onResponse] 作用域内 body 可读，离开即关闭。
     */
    suspend fun getBookFile(bookId: String, onResponse: suspend (Response) -> Unit) =
        download("/api/v1/books/$bookId/file", onResponse)

    /**
     * 【Komga 专用系列下载接口 · 记录用，当前未接通 UI】
     *
     * `GET /api/v1/series/{seriesId}/file` —— Komga WebUI「下载系列」按钮背后的接口。
     * 返回**整个系列的 zip 压缩包**（store 方式、不二次压缩，直接打包所有书的原始文件）。
     *
     * 实测要点（gotson/komga · SeriesController.downloadSeriesAsZip）：
     * 1. 返回 `application/zip`，`Content-Disposition: attachment; filename="<系列标题>.zip"`。
     * 2. zip 内部每个条目 = 书的**原始文件名**，**不带序号前缀**，顺序也不保证按 number。
     *    → 解包后不能靠文件名排序，必须另用 [getSeriesBooks] 拿 number/name 元数据来对应。
     * 3. 无分页 / 大小限制（setUseZip64(Always)），任意大小系列均可一次拉取。
     * 4. 需 FILE_DOWNLOAD 角色 + 认证（同 [getBookFile]）。
     *
     * 注意：本方法目前仅作接口记录保留，系列下载功能未实现（下载 tab 仍按单本聚合）。
     * 若日后要接「整系列打包下载」，调用方需自行：请求此接口 → 落盘 zip →
     * 用 getSeriesBooks 的 number 元数据把每本映射到正确顺序。
     */
    suspend fun getSeriesFile(seriesId: String, onResponse: suspend (Response) -> Unit) =
        download("/api/v1/series/$seriesId/file", onResponse)

    private fun apiUrl(path: String): String {
        return if (path.startsWith("http", ignoreCase = true)) path else "$normalizedBaseUrl$path"
    }

    private fun HttpUrl.Builder.addParams(params: Map<String, *>): HttpUrl.Builder {
        params.forEach { (k, v) ->
            when (v) {
                is List<*> -> v.forEach { addQueryParameter(k, it.toString()) }
                null -> {}
                else -> addQueryParameter(k, v.toString())
            }
        }
        return this
    }

    private fun Request.Builder.authHeaders(): Request.Builder {
        when (connection.authType) {
            KomgaAuthType.API_KEY -> {
                if (connection.apiKey.isNotBlank()) {
                    addHeader("X-API-Key", connection.apiKey)
                }
            }
            KomgaAuthType.BASIC -> {
                addHeader("Authorization", Credentials.basic(connection.username, connection.password))
            }
        }
        authToken?.let { addHeader("X-Auth-Token", it) }
        if (cookies.isNotEmpty()) {
            addHeader("Cookie", cookies.joinToString("; "))
        }
        return this
    }

    /** Auth headers as a map, for Coil ImageRequests (covers/pages). */
    fun authHeadersMap(): Map<String, String> {
        val map = mutableMapOf<String, String>()
        when (connection.authType) {
            KomgaAuthType.API_KEY -> {
                if (connection.apiKey.isNotBlank()) {
                    map["X-API-Key"] = connection.apiKey
                }
            }
            KomgaAuthType.BASIC -> {
                map["Authorization"] = Credentials.basic(connection.username, connection.password)
            }
        }
        authToken?.let { map["X-Auth-Token"] = it }
        if (cookies.isNotEmpty()) {
            map["Cookie"] = cookies.joinToString("; ")
        }
        return map
    }

    private suspend fun <T> get(
        path: String,
        serializer: kotlinx.serialization.KSerializer<T>,
        params: Map<String, *> = emptyMap<String, Any>(),
        cancelThroughBody: Boolean = false,
    ): T {
        return withIOContext {
            val urlBuilder = apiUrl(path).toHttpUrl().newBuilder().apply { addParams(params) }
            val request = Request.Builder()
                .url(urlBuilder.build())
                .apply { authHeaders() }
                .get()
                .build()
            val call = client.newCall(request)
            fun parseResponse(resp: Response): T {
                return handleResponseStream(resp) { stream ->
                    json.decodeFromStream(serializer, stream)
                } ?: throw KomgaException("响应为空")
            }
            if (cancelThroughBody) {
                return@withIOContext call.consumeKomgaResponse { response, _ -> parseResponse(response) }
            }
            call.execute().use {
                parseResponse(it)
            }
        }
    }

    private fun checkSuccessfulAndSaveSession(resp: Response) {
        noteConnection(resp)
        if (!resp.isSuccessful) {
            logcat(LogPriority.ERROR, tag = "KomgaApi") { "HTTP ${resp.code} ${resp.message}" }
            if (resp.code == 401) {
                throw KomgaAuthException("认证失败（401），请检查 API Key 或账号密码")
            }
            if (resp.code >= 500) {
                throw KomgaException("服务器错误（${resp.code}）", resp.code)
            }
            throw KomgaException("请求失败（${resp.code}）", resp.code)
        }
        // 保存会话 token（如返回）
        resp.header("X-Auth-Token")?.let { authToken = it }
        resp.headers("Set-Cookie").let { if (it.isNotEmpty()) cookies = it }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun <T> handleResponseStream(resp: Response, parse: (java.io.InputStream) -> T?): T? {
        checkSuccessfulAndSaveSession(resp)
        val body = resp.body
        if (body.contentLength() == 0L) return null
        val buffered = BufferedInputStream(body.byteStream())
        buffered.mark(1)
        val first = buffered.read()
        if (first == -1) return null
        buffered.reset()
        return parse(buffered)
    }

    companion object {
        private val closingServers = WeakHashMap<ConnectionPool, MutableSet<Triple<String, String, Int>>>()

        private val sharedJson = Json {
            ignoreUnknownKeys = true
            isLenient = true
            // Komga 在不同版本 / 媒体类型下会把一些字段返回成 null（实测：PDF 书的
            // /pages 里 "sizeBytes": null）。开启后 null 落到非空属性时回落到默认值，
            // 而不是让整个响应反序列化失败（那会让整本书打不开）。
            coerceInputValues = true
        }

        private fun normalizeBaseUrl(rawUrl: String): String {
            val trimmed = rawUrl.trimEnd('/')
            return when {
                trimmed.startsWith("https:", ignoreCase = true) -> "https:" + trimmed.substring(6)
                trimmed.startsWith("http:", ignoreCase = true) -> "http:" + trimmed.substring(5)
                else -> trimmed
            }
        }

        private val sharedClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .addNetworkInterceptor(KomgaRedirectHeaders)
                .build()
        }

        fun defaultOkHttp(): OkHttpClient = sharedClient
    }

    // serializer helpers（用 reified 类型参数）
    private inline fun <reified T> ListSerializer(): kotlinx.serialization.KSerializer<List<T>> =
        kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer())

    private inline fun <reified T> PageableSerializer(): kotlinx.serialization.KSerializer<PageableDto<T>> =
        PageableDto.serializer(kotlinx.serialization.serializer())

    private inline fun <reified T> ObjectSerializer(): kotlinx.serialization.KSerializer<T> =
        kotlinx.serialization.serializer()
}

class KomgaPageListException(message: String? = null) : Exception(message)
class KomgaException(message: String, val statusCode: Int? = null) : Exception(message)
class KomgaAuthException(message: String) : Exception(message)

/** OkHttp strips Basic authentication across origins; scope Komga's custom headers likewise. */
object KomgaRedirectHeaders : okhttp3.Interceptor {
    override fun intercept(chain: okhttp3.Interceptor.Chain): Response {
        val original = chain.call().request().url
        val next = chain.request()
        val request = if (original.scheme == next.url.scheme && original.host == next.url.host && original.port == next.url.port) {
            next
        } else {
            next.newBuilder()
                .removeHeader("X-API-Key")
                .removeHeader("X-Auth-Token")
                .removeHeader("Authorization")
                .removeHeader("Cookie")
                .build()
        }
        if (!BuildConfig.DEBUG || !android.util.Log.isLoggable("ReaderMem", android.util.Log.DEBUG)) {
            return chain.proceed(request)
        }
        // An idle pooled connection can fail before sending anything. Keep such attempts
        // separate from received HTTP responses. Never log the URL, identifier or headers.
        val path = request.url.pathSegments
        val kind = when {
            path.lastOrNull() == "read-progress" -> "progress"
            request.method != "GET" -> "mutation"
            path.lastOrNull() == "thumbnail" -> "thumbnail"
            path.lastOrNull() == "pages" -> "directory"
            path.getOrNull(path.size - 2) == "pages" -> "image"
            else -> "metadata"
        }
        return try {
            chain.proceed(request).also { android.util.Log.d("ReaderMem", "fetch=$kind status=${it.code}") }
        } catch (error: IOException) {
            android.util.Log.d("ReaderMem", "transportFailure=$kind")
            throw error
        }
    }
}
