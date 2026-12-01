package app.mihonsy.komga.data.webdav

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class WebDavConnectionStoreTest {

    private data class Conn(val id: String, val baseUrl: String)

    @Test
    fun pickConnMatchesByIdThenLongestBoundarySafeBaseUrlWithoutWrongHostFallback() {
        val conns = listOf(
            Conn("c1", "https://nas.example/manga"),
            Conn("c2", "https://nas.example/manga/special/"),
            Conn("c3", "https://other.example/dav"),
        )

        assertEquals(
            "c1",
            WebDavConnectionStore.pickConn(
                conns,
                { it.id },
                { it.baseUrl },
                "webdav://c1/https://other.example/arbitrary.cbz",
            )?.id,
        )

        assertEquals(
            "c2",
            WebDavConnectionStore.pickConn(
                conns,
                { it.id },
                { it.baseUrl },
                "webdav://stale-id/https://nas.example/manga/special/vol1.cbz",
            )?.id,
        )

        // Must respect '/' boundary and NOT fall back to c1 for '/manga2/...'.
        assertNull(
            WebDavConnectionStore.pickConn(
                conns,
                { it.id },
                { it.baseUrl },
                "webdav://stale-id/https://nas.example/manga2/vol1.cbz",
            ),
        )

        assertNull(
            WebDavConnectionStore.pickConn(
                emptyList<Conn>(),
                { it.id },
                { it.baseUrl },
                "webdav://c1/https://nas.example/manga/vol1.cbz",
            ),
        )
    }
}
