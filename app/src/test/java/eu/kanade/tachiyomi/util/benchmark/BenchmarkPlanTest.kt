package eu.kanade.tachiyomi.util.benchmark

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class BenchmarkPlanTest {
    private val mib = 1024L * 1024

    @Test
    fun alternatesOrderAndExcludesWarmups() {
        val order = BenchmarkPlan.order
        assertEquals(2, order.count { !it.timed })
        val rounds = order.filter { it.timed }.chunked(2)
        assertTrue(rounds.all { it.map { it.algorithm }.toSet() == CpuAlgorithm.entries.toSet() })
        assertEquals(2, rounds.count { it.first().algorithm == CpuAlgorithm.LANCZOS3 })
        assertEquals(4, rounds.size)
        assertEquals(4.5, BenchmarkPlan.median(listOf(9.0, 2.0, 3.0, 6.0)))
    }

    @Test
    fun fullSizeFollowsNativeTruncation() {
        val plan = BenchmarkPlan.create(601, 799, 1.5f, 601L * 799 * 4, 128 * mib)
        assertEquals(601, plan.inputWidth)
        assertEquals(799, plan.inputHeight)
        assertEquals(901, plan.width)
        assertEquals(1198, plan.height)
    }

    @Test
    fun air3ViewportUsesSameAspectAndRequestedScaleWithinBudget() {
        val plan = BenchmarkPlan.create(1440, 1800, 2f, 1440L * 1800 * 4, 64 * mib)
        assertTrue(plan.inputWidth < 1440)
        assertTrue(abs(plan.inputWidth - 0.8 * plan.inputHeight) < 1.0)
        assertEquals(2 * plan.inputWidth, plan.width)
        assertEquals(2 * plan.inputHeight, plan.height)
        assertTrue(plan.peakBytes <= 64 * mib)
    }

    @Test
    fun refusesInsufficientMemoryAndUnsupportedScaleBeforeAllocation() {
        val memory = assertThrows(CpuBenchmarkException::class.java) {
            BenchmarkPlan.create(1440, 1800, 3f, 1440L * 1800 * 4, 8 * mib)
        }
        assertEquals(CpuBenchmarkFailure.MEMORY_LIMIT, memory.reason)
        assertTrue(requireNotNull(memory.requiredBytes) > requireNotNull(memory.allowedBytes))
        for (scale in listOf(1f, 0f, 4f, Float.NaN)) {
            val error = assertThrows(CpuBenchmarkException::class.java) {
                BenchmarkPlan.create(600, 800, scale, 600L * 800 * 4, 64 * mib)
            }
            assertEquals(CpuBenchmarkFailure.INVALID_INPUT, error.reason)
        }
    }
}
