package app.mihonsy.komga.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TabRefreshPolicyTest {
    @Test
    fun shortSwitchesDoNotPollOrPostponeExpiry() {
        val policy = TabRefreshPolicy<String>(createdAt = 100)
        assertEquals(600_000L, policy.remaining("library", 100))
        assertEquals(598_000L, policy.remaining("library", 2100))
        assertEquals(0L, policy.remaining("library", 700_100))
        policy.attempted("library", 700_100)
        assertEquals(600_000L, policy.remaining("library", 700_100))
        assertEquals(0L, policy.remaining("recent", 700_100))
    }
}
