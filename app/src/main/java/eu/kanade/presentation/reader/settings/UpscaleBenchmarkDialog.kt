package eu.kanade.presentation.reader.settings

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.util.benchmark.CpuAlgorithm
import eu.kanade.tachiyomi.util.benchmark.CpuBenchmarkReport
import eu.kanade.tachiyomi.util.benchmark.CpuUpscaleBenchmark
import eu.kanade.tachiyomi.util.benchmark.CpuBenchmarkException
import eu.kanade.tachiyomi.util.benchmark.CpuBenchmarkFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun UpscaleBenchmarkEntry(preferences: ReaderPreferences, viewport: (suspend () -> Bitmap)? = null) {
    var open by remember { mutableStateOf(false) }
    TextPreferenceWidget(
        title = stringResource(R.string.bench_title),
        subtitle = stringResource(if (viewport == null) R.string.bench_sample else R.string.bench_viewport),
        onPreferenceClick = { open = true },
    )
    if (open) UpscaleBenchmarkDialog(preferences, viewport) { open = false }
}

@Composable
private fun UpscaleBenchmarkDialog(preferences: ReaderPreferences, viewport: (suspend () -> Bitmap)?, dismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var scale by remember { mutableStateOf(preferences.lanczosScale.get().takeIf { it in listOf(150, 200, 250, 300) } ?: 200) }
    var report by remember { mutableStateOf<CpuBenchmarkReport?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf("") }
    val context = LocalContext.current
    val genericError = stringResource(R.string.bench_failed)
    fun start() {
        if (job != null) return
        error = null
        report = null
        progress = ""
        val task = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val input = viewport?.invoke() ?: withContext(Dispatchers.Default) { CpuUpscaleBenchmark.sample() }
                try {
                    report = CpuUpscaleBenchmark.run(input, scale / 100f) { done, total -> progress = "$done / $total" }
                } finally {
                    input.recycle()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: CpuBenchmarkException) {
                error = context.getString(when (failure.reason) {
                    CpuBenchmarkFailure.MEMORY_LIMIT -> R.string.bench_memory_limit
                    CpuBenchmarkFailure.ENGINE_UNAVAILABLE -> R.string.bench_no_engine
                    else -> R.string.bench_failed
                })
            } catch (failure: Exception) {
                error = failure.localizedMessage ?: genericError
            } catch (_: OutOfMemoryError) {
                error = genericError
            } finally {
                job = null
            }
        }
        job = task
        task.start()
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.bench_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(if (viewport == null) R.string.bench_sample else R.string.bench_viewport))
                Text(stringResource(R.string.bench_method), style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (percent in listOf(150, 200, 250, 300)) {
                        FilterChip(
                            selected = scale == percent, enabled = job == null,
                            onClick = { if (scale != percent) { scale = percent; report = null; error = null } },
                            label = { Text("${percent / 100f}×") },
                        )
                    }
                }
                if (job != null) Text(stringResource(R.string.bench_running, progress))
                error?.let { Text(it) }
                report?.let { result ->
                    if (result.originalWidth != result.inputWidth || result.originalHeight != result.inputHeight) {
                        Text(stringResource(R.string.bench_sampled, result.originalWidth, result.originalHeight), style = MaterialTheme.typography.bodySmall)
                    }
                    Text("${result.inputWidth} × ${result.inputHeight} → ${result.outputWidth} × ${result.outputHeight}")
                    Text(stringResource(R.string.bench_memory, result.estimatedPeakBytes / 1048576.0), style = MaterialTheme.typography.bodySmall)
                    for (row in result.results) {
                        HorizontalDivider()
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            val name = if (row.algorithm == CpuAlgorithm.LANCZOS3) "Lanczos3" else "Catmull–Rom"
                            Column(Modifier.weight(1f)) {
                                Text(name, style = MaterialTheme.typography.titleSmall)
                                Text(stringResource(R.string.bench_milliseconds, row.medianMillis))
                            }
                            TextButton(onClick = {
                                preferences.lanczosScale.set(scale)
                                setEnhancementMode(preferences, if (row.algorithm == CpuAlgorithm.LANCZOS3) 2 else 3)
                                dismiss()
                            }) { Text(stringResource(R.string.bench_use)) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = ::start, enabled = job == null) { Text(stringResource(R.string.bench_start)) } },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(if (job == null) R.string.reader_hud_done else R.string.reader_hud_cancel)) } },
    )
}
