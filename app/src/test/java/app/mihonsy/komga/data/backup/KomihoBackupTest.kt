package app.mihonsy.komga.data.backup

import app.mihonsy.komga.data.KomgaConnection
import java.io.ByteArrayOutputStream
import javax.crypto.AEADBadTagException
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class KomihoBackupTest {
    @Test
    fun passwordlessBackupKeepsTheSourceAndOmitsItsLogin() {
        val source = KomgaConnection(id = "a", baseUrl = "https://library.invalid", apiKey = "example", username = "reader", password = "example")
        val entry = KomihoBackup.PrefEntry("connections", 0, Json.encodeToString(listOf(source)))
        val exported = KomihoBackup.exportKomgaConnections(listOf(entry), includeCredentials = false)
        val bytes = ByteArrayOutputStream().apply { KomihoBackup.writeEnvelope(exported.single().v, null, this) }.toByteArray()
        assertFalse(KomihoBackup.isEncrypted(bytes))
        val restored = Json.decodeFromString<List<KomgaConnection>>(KomihoBackup.readBackupBytes(bytes, null))
        assertEquals(listOf(source.copy(apiKey = "", username = "", password = "")), restored)
    }

    @Test
    fun encryptedContainerRequiresTheMatchingPassword() {
        val data = "reader settings"
        val bytes = ByteArrayOutputStream().apply { KomihoBackup.writeEnvelope(data, "test-password", this) }.toByteArray()
        assertTrue(KomihoBackup.isEncrypted(bytes))
        assertEquals(data, KomihoBackup.readBackupBytes(bytes, "test-password"))
        assertThrows(AEADBadTagException::class.java) { KomihoBackup.readBackupBytes(bytes, "wrong-password") }
    }
}
