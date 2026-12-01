package app.mihonsy.komga.data

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class KomgaConnectionSnapshotTest {
    @Test
    fun readsSelectedSourceAndRotatedCredentialsThroughTheSamePreferencesInstance() {
        val first = KomgaConnection("first", baseUrl = "https://one.invalid", apiKey = "old")
        val second = KomgaConnection("second", baseUrl = "https://two.invalid", apiKey = "other")
        var active = first.id
        var raw = Json.encodeToString(listOf(first, second))
        val storage = mockk<SharedPreferences> {
            every { contains(KomgaPreferences.KEY_CONNECTIONS) } returns true
            every { getString(KomgaPreferences.KEY_CONNECTIONS, null) } answers { raw }
            every { getString(KomgaPreferences.KEY_ACTIVE_CONNECTION_ID, "") } answers { active }
        }
        val context = mockk<Context> {
            every { applicationContext } returns this
            every { getSharedPreferences("komga_connection", Context.MODE_PRIVATE) } returns storage
        }
        val preferences = KomgaPreferences(context)
        assertEquals(first, preferences.connection())
        active = second.id
        assertEquals(second, preferences.connection())
        val rotated = first.copy(apiKey = "new")
        raw = Json.encodeToString(listOf(rotated, second))
        active = rotated.id
        assertEquals(rotated, preferences.connection())
        assertEquals(second, preferences.getConnection(second.id))
    }
}
