package app.mihonsy.komga.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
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

    @Test
    fun aQuickReturnDoesNotExtendTheLifetimeOfTheDetailSnapshot() {
        val policy = ShelfResumePolicy(createdAt = 100)
        assertFalse(policy.shouldRefresh(3100))
        assertFalse(policy.shouldRefresh(30_099))
        assertTrue(policy.shouldRefresh(30_100))
        assertFalse(policy.shouldRefresh(33_100))
    }

    @Test
    fun childNavigationAndErrorsBypassTheQuietPeriodOnlyOnce() {
        val policy = ShelfResumePolicy(createdAt = 100)
        policy.childOpened()
        assertTrue(policy.shouldRefresh(101))
        assertFalse(policy.shouldRefresh(102))
        assertTrue(policy.shouldRefresh(103, force = true))
        assertFalse(policy.shouldRefresh(104))
        policy.childOpened()
        assertTrue(policy.shouldRefresh(40_000, force = true))
        assertFalse(policy.shouldRefresh(40_001))
    }
}
