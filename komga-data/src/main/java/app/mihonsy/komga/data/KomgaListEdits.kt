package app.mihonsy.komga.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.util.concurrent.ConcurrentHashMap

/** No write was submitted, or the server rejected a stale version. */
class KomgaListChangedException : Exception()
class KomgaListPreflightException(cause: Exception) : Exception(cause)

internal data class ListVersion<T>(val value: T, val etag: String?)

// No queued destructive actions. A concurrent screen must reload and confirm again.
private val editing = ConcurrentHashMap.newKeySet<String>()

internal suspend fun <T> withListEdit(resource: String, edit: suspend () -> T): T {
    if (!editing.add(resource)) throw KomgaListChangedException()
    return try {
        edit()
    } finally {
        editing.remove(resource)
    }
}

private fun validId(id: String) = id.isNotBlank() && id != "." && id != ".." &&
    id.none { it in "/\\?#%" || it.isISOControl() }

internal fun requireListId(id: String) {
    if (!validId(id)) throw KomgaListChangedException()
}

// The shared decoder accepts old server responses and coerces explicit nulls to defaults.
// A replace-all write needs unambiguous server values before that coercion.
internal fun JsonObject.isUnfiltered() = "filtered" !in this || get("filtered") == JsonPrimitive(false)

internal fun requireMembership(
    data: JsonObject,
    field: String,
    expectedId: String,
    id: String,
    filtered: Boolean,
    ids: List<String>,
) {
    if (id != expectedId || !validId(id) || filtered || !data.isUnfiltered() ||
        data[field] != JsonArray(ids.map(::JsonPrimitive)) ||
        ids.toSet().size != ids.size || !ids.all(::validId)
    ) throw KomgaListChangedException()
}

internal fun mergeMembers(existing: List<String>, additions: List<String>): List<String> {
    if (additions.isEmpty() || !additions.all(::validId)) throw KomgaListChangedException()
    return (existing + additions).distinct()
}

// The server may have created the list even when its reply cannot confirm the members.
// Report an uncertain result, never an invitation to submit another POST.
internal fun verifyCreatedList(id: String, name: String, actual: String, filtered: Boolean, matches: Boolean) {
    if (!validId(id) || name != actual || filtered || !matches) throw KomgaException("未能核对创建结果")
}

internal fun bookListBody(books: List<String>, name: String? = null) = buildJsonObject {
    if (name != null) {
        if (name.isBlank()) throw KomgaListChangedException()
        put("name", JsonPrimitive(name))
        put("summary", JsonPrimitive(""))
        put("ordered", JsonPrimitive(true))
    }
    put("bookIds", JsonArray(books.map(::JsonPrimitive)))
}

internal fun collectionBody(name: String, ordered: Boolean, series: List<String>) = buildJsonObject {
    if (name.isBlank()) throw KomgaListChangedException()
    put("name", JsonPrimitive(name))
    put("ordered", JsonPrimitive(ordered))
    put("seriesIds", JsonArray(series.map(::JsonPrimitive)))
}
