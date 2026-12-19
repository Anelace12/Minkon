package app.mihonsy.komga.data.cloud115

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference

class Cloud115AuthorizationTest {
    private val source = Cloud115Connection("a", "Local", "11", "0", "sealed", "short")
    private val raw = """[{"id":"a","name":"Local","userId":"11","refreshTokenEnc":"sealed","accessToken":"short"}]"""
    private val pref = InMemoryPreference("cloud", raw, "[]")
    private val store = Cloud115ConnectionStore

    private fun save(
        editing: Cloud115Connection? = source,
        access: String = "updated",
        refresh: String = "pair",
        owner: String? = "11",
    ) = store.saveForm(editing, "Updated", "47", access, refresh, owner, pref) { "sealed-$it" }

    private fun values(key: String) = Json.parseToJsonElement(pref.get()).jsonArray.map {
        it.jsonObject.getValue(key).jsonPrimitive.content
    }

    @Test
    fun rejectsIncompleteAndUnverifiedGrantsBeforeChangingPreferences() {
        for (editing in listOf(source, null)) {
            assertThrows(IllegalArgumentException::class.java) { save(editing, access = "") }
            assertThrows(IllegalArgumentException::class.java) { save(editing, refresh = "") }
            assertThrows(IllegalArgumentException::class.java) { save(editing, owner = null) }
            assertThrows(IllegalArgumentException::class.java) { save(editing, owner = " ") }
        }
        assertThrows(IllegalArgumentException::class.java) { save(null, "", "", null) }
        assertEquals(raw, pref.get())
    }

    @Test
    fun newAccountUsesANewLocalIdEvenWhenTheOldOwnerIsUnknown() {
        for (owner in listOf("11", "")) {
            pref.set(raw.replace("11", owner))
            val next = save(source.copy(userId = owner), owner = "22")
            assertNotEquals("a", next)
            assertEquals(listOf("a", next), values("id"))
            val accounts = Json.decodeFromString<List<Cloud115Connection>>(pref.get())
            assertEquals(listOf(owner, "22"), accounts.map { it.userId })
            assertEquals(listOf("sealed", "sealed-pair"), values("refreshTokenEnc"))
            assertEquals(listOf("short", "updated"), values("accessToken"))
        }
    }

    @Test
    fun sameOwnerKeepsIdAndLateRefreshCannotUndoNewAuthorization() {
        assertEquals("a", save())
        assertFalse(store.updateTokens(source, "late", null, 600, pref))
        assertEquals(listOf("updated"), values("accessToken"))
        assertEquals(listOf("sealed-pair"), values("refreshTokenEnc"))
        assertEquals(listOf("47"), values("rootCid"))
    }

    @Test
    fun metadataOnlyEditKeepsTheLatestStoredGrant() {
        assertTrue(store.updateTokens(source, "rotated", null, 600, pref))
        assertEquals("a", save(source, "", "", null))
        assertEquals(listOf("rotated"), values("accessToken"))
        assertEquals(listOf("sealed"), values("refreshTokenEnc"))
        assertEquals(listOf("Updated"), values("name"))
    }

    @Test
    fun deletedOrReplacedSourceCannotBeResurrectedByALateResponse() {
        pref.set("[]")
        assertThrows(NoSuchElementException::class.java) { save() }
        assertEquals("[]", pref.get())
        pref.set(raw.replace("11", "88"))
        assertThrows(IllegalStateException::class.java) { save() }
        assertEquals(listOf("88"), values("userId"))
    }
}
