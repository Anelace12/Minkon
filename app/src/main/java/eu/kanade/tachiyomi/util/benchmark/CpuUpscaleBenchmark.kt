package eu.kanade.tachiyomi.util.benchmark

import android.app.ActivityManager
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import eu.kanade.tachiyomi.util.MihonSyEnhancer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

enum class CpuAlgorithm { LANCZOS3, CATMULL_ROM }

data class CpuBenchmarkResult(
    val algorithm: CpuAlgorithm,
    val medianMillis: Double,
    val samplesMillis: List<Double>,
)

data class CpuBenchmarkReport(
    val originalWidth: Int,
    val originalHeight: Int,
    val inputWidth: Int,
    val inputHeight: Int,
    val outputWidth: Int,
    val outputHeight: Int,
    val scale: Float,
    val estimatedPeakBytes: Long,
    val memoryBudgetBytes: Long,
    val results: List<CpuBenchmarkResult>,
)

enum class CpuBenchmarkFailure { INVALID_INPUT, MEMORY_LIMIT, ENGINE_UNAVAILABLE, RESAMPLE_FAILED }

class CpuBenchmarkException(
    val reason: CpuBenchmarkFailure,
    val requiredBytes: Long? = null,
    val allowedBytes: Long? = null,
    val algorithm: CpuAlgorithm? = null,
    cause: Throwable? = null,
) : Exception(reason.name, cause)

object CpuUpscaleBenchmark {
    private val runLock = Mutex()

    /** A new, caller-owned 600 × 800 opaque ARGB_8888 sample, independent of the user's library. */
    fun sample(): Bitmap = drawBenchmarkSample()

    /**
     * One untimed warm-up and four timed traversals per kernel. Input is borrowed until this call
     * finishes; it is never modified or recycled. Progress is delivered on the caller's context.
     * Cancellation releases all owned bitmaps after any currently executing synchronous JNI call returns.
     */
    suspend fun run(
        input: Bitmap,
        scale: Float,
        onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> },
    ): CpuBenchmarkReport = runLock.withLock {
        val progressContext = currentCoroutineContext().minusKey(Job)
        withContext(Dispatchers.Default) {
            if (input.isRecycled) throw CpuBenchmarkException(CpuBenchmarkFailure.INVALID_INPUT)
            val budget = memoryBudget()
            val plan = BenchmarkPlan.create(
                input.width, input.height, scale, input.allocationByteCount.toLong(), budget,
                hardwareInput = input.config == Bitmap.Config.HARDWARE,
            )
            var snapshot: Bitmap? = null
            val timings = CpuAlgorithm.entries.associateWith { mutableListOf<Double>() }
            var step = 0
            val total = BenchmarkPlan.order.size
            try {
                // Prepare one independent ARGB input before timing either kernel. Never resample per algorithm.
                val source = if (plan.inputWidth == input.width && plan.inputHeight == input.height) {
                    input.copy(Bitmap.Config.ARGB_8888, false)
                        ?: throw CpuBenchmarkException(CpuBenchmarkFailure.MEMORY_LIMIT, plan.peakBytes, budget)
                } else {
                    Bitmap.createBitmap(plan.inputWidth, plan.inputHeight, Bitmap.Config.ARGB_8888).also { target ->
                        snapshot = target
                        val readable = if (input.config == Bitmap.Config.HARDWARE) {
                            input.copy(Bitmap.Config.ARGB_8888, false)
                                ?: throw CpuBenchmarkException(CpuBenchmarkFailure.MEMORY_LIMIT, plan.peakBytes, budget)
                        } else input
                        try {
                            target.setHasAlpha(input.hasAlpha())
                            Canvas(target).drawBitmap(
                                readable, null, Rect(0, 0, target.width, target.height), Paint(Paint.FILTER_BITMAP_FLAG),
                            )
                        } finally {
                            if (readable !== input) readable.recycle()
                        }
                    }
                }
                snapshot = source
                withContext(progressContext) { onProgress(0, total) }
                for (iteration in BenchmarkPlan.order) {
                    currentCoroutineContext().ensureActive()
                    val start = SystemClock.elapsedRealtimeNanos()
                    val output = MihonSyEnhancer.benchmarkResample(source, scale, iteration.algorithm == CpuAlgorithm.CATMULL_ROM)
                    val elapsed = SystemClock.elapsedRealtimeNanos() - start
                    try {
                        // The reader JNI returns its input by reference when it cannot produce an output.
                        if (output === source || output.width != plan.width || output.height != plan.height) {
                            throw CpuBenchmarkException(CpuBenchmarkFailure.RESAMPLE_FAILED, algorithm = iteration.algorithm)
                        }
                        currentCoroutineContext().ensureActive()
                        if (iteration.timed) timings.getValue(iteration.algorithm).add(elapsed / 1_000_000.0)
                    } finally {
                        if (output !== source && output !== input) output.recycle()
                    }
                    step++
                    withContext(progressContext) { onProgress(step, total) }
                }
                CpuBenchmarkReport(
                    input.width, input.height, plan.inputWidth, plan.inputHeight, plan.width, plan.height,
                    scale, plan.peakBytes, budget,
                    CpuAlgorithm.entries.map { algorithm ->
                        val samples = timings.getValue(algorithm).toList()
                        CpuBenchmarkResult(algorithm, BenchmarkPlan.median(samples), samples)
                    },
                )
            } catch (oom: OutOfMemoryError) {
                throw CpuBenchmarkException(CpuBenchmarkFailure.MEMORY_LIMIT, plan.peakBytes, budget, cause = oom)
            } catch (linkage: LinkageError) {
                throw CpuBenchmarkException(CpuBenchmarkFailure.ENGINE_UNAVAILABLE, cause = linkage)
            } finally {
                if (snapshot !== input) snapshot?.recycle()
            }
        }
    }

    private fun memoryBudget(): Long {
        val runtime = Runtime.getRuntime()
        val heapRoom = (runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())).coerceAtLeast(0L)
        val memory = ActivityManager.MemoryInfo()
        val manager = Injekt.get<Application>().getSystemService(ActivityManager::class.java) ?: return 0L
        manager.getMemoryInfo(memory)
        if (memory.lowMemory) return 0L
        val deviceRoom = (memory.availMem - memory.threshold).coerceAtLeast(0L)
        return minOf(160L * 1024 * 1024, runtime.maxMemory() / 2, heapRoom * 3 / 4, deviceRoom / 4)
    }
}

internal data class BenchmarkPlan(
    val inputWidth: Int,
    val inputHeight: Int,
    val width: Int,
    val height: Int,
    val peakBytes: Long,
) {
    data class Iteration(val algorithm: CpuAlgorithm, val timed: Boolean)

    companion object {
        val order: List<Iteration> = buildList {
            for (algo in CpuAlgorithm.entries) add(Iteration(algo, false))
            repeat(4) { round ->
                val algorithms = if (round % 2 == 0) CpuAlgorithm.entries else CpuAlgorithm.entries.reversed()
                for (algo in algorithms) add(Iteration(algo, true))
            }
        }

        fun median(samples: List<Double>): Double {
            require(samples.isNotEmpty())
            val sorted = samples.sorted()
            val middle = sorted.size / 2
            return if (sorted.size % 2 == 0) (sorted[middle - 1] + sorted[middle]) / 2 else sorted[middle]
        }

        fun create(
            width: Int,
            height: Int,
            scale: Float,
            originalBytes: Long,
            budget: Long,
            hardwareInput: Boolean = false,
        ): BenchmarkPlan {
            if (width <= 0 || height <= 0 || !scale.isFinite() || scale <= 1f || scale > 3f ||
                originalBytes < 0 || originalBytes > Int.MAX_VALUE
            ) throw CpuBenchmarkException(CpuBenchmarkFailure.INVALID_INPUT)

            val edge = maxOf(width, height)
            fun at(longEdge: Int): BenchmarkPlan? {
                val sw = (width.toLong() * longEdge / edge).toInt().coerceAtLeast(1)
                val sh = (height.toLong() * longEdge / edge).toInt().coerceAtLeast(1)
                // JNI uses float multiplication and truncates to int.
                val dw = (sw * scale).toInt()
                val dh = (sh * scale).toInt()
                if (dw !in 1..16_384 || dh !in 1..65_536) return null
                val src = sw.toLong() * sh * 4
                val dst = dw.toLong() * dh * 4
                val rowPass = dw.toLong() * sh * 4
                // Caller input, normalized input, destination, worst-case packed rows, intermediate,
                // Lanczos plan tables (eight taps) and native stack/allocator allowance.
                val nativePeak = originalBytes + 2 * src + 2 * dst + rowPass + (dw.toLong() + dh) * 52 + 8L * 1024 * 1024
                val staging = if (hardwareInput && longEdge != edge) width.toLong() * height * 4 else 0L
                return BenchmarkPlan(sw, sh, dw, dh, maxOf(nativePeak, originalBytes + staging + src))
            }
            val full = at(edge)
            if (full != null && full.peakBytes <= budget) {
                if (full.width == width && full.height == height) throw CpuBenchmarkException(CpuBenchmarkFailure.INVALID_INPUT)
                return full
            }
            // Choose the largest proportional sample fitting the same budget for both algorithms.
            var low = minOf(128, edge)
            var high = edge - 1
            var best: BenchmarkPlan? = null
            while (low <= high) {
                val middle = low + (high - low) / 2
                val candidate = at(middle)
                if (candidate != null && candidate.peakBytes <= budget) {
                    best = candidate
                    low = middle + 1
                } else {
                    high = middle - 1
                }
            }
            val selected = best ?: throw CpuBenchmarkException(CpuBenchmarkFailure.MEMORY_LIMIT, at(minOf(128, edge))?.peakBytes, budget)
            if (selected.width == selected.inputWidth && selected.height == selected.inputHeight) {
                throw CpuBenchmarkException(CpuBenchmarkFailure.INVALID_INPUT)
            }
            return selected
        }
    }
}
