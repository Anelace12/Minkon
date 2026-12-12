package eu.kanade.presentation.reader

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import eu.kanade.tachiyomi.ui.reader.setting.HudItem
import eu.kanade.tachiyomi.ui.reader.setting.HudField
import eu.kanade.tachiyomi.ui.reader.setting.ReaderHudLayout
import java.util.Date
import kotlinx.coroutines.awaitCancellation

@Stable
private class HudState {
    var time by mutableStateOf("")
    var chargePct by mutableIntStateOf(-1)
    var series by mutableStateOf("")
    var book by mutableStateOf("")
    var pageText by mutableStateOf("—")
    var percentText by mutableStateOf("—")

    fun valueOf(field: HudField): String = when (field) {
        HudField.CLOCK -> time
        HudField.BATTERY, HudField.WIFI_BATTERY -> hudBatteryLabel(chargePct)
        HudField.SERIES -> series
        HudField.BOOK -> book
        HudField.PAGE -> pageText
        HudField.PERCENT -> percentText
    }
}

private fun readBatteryPercent(context: Context, intent: Intent? = null): Int {
    if (intent != null) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 0)
        if (level >= 0 && scale > 0) return (level * 100 / scale).coerceIn(0, 100)
    }
    val bm = context.getSystemService(BatteryManager::class.java)
    val prop = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
    if (prop in 0..100) return prop
    val sticky = ContextCompat.registerReceiver(
        context,
        null,
        IntentFilter(Intent.ACTION_BATTERY_CHANGED),
        ContextCompat.RECEIVER_NOT_EXPORTED,
    )
    val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 0) ?: 0
    return if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else -1
}

@Composable
internal fun ReaderHud(
    layout: ReaderHudLayout,
    series: String,
    book: String,
    page: Int,
    total: Int,
    fullscreen: Boolean,
    drawUnderCutout: Boolean,
    show: Boolean,
    eink: Boolean = false,
    liveUpdatesOnEink: Boolean = false,
    refreshTrigger: Int = 0,
    onBandsChanged: (Int, Int) -> Unit,
) {
    val visible = remember(layout) { layout.items.filter { it.visible } }
    val density = LocalDensity.current
    val top = hudBandHeight(layout, 0)
    val bottom = hudBandHeight(layout, 1)
    val topPx = with(density) { top.roundToPx() }
    val bottomPx = with(density) { bottom.roundToPx() }
    SideEffect { onBandsChanged(if (layout.reserve) topPx else 0, if (layout.reserve) bottomPx else 0) }

    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val clock = visible.any { it.field == HudField.CLOCK }
    val battery = visible.any { it.field.showsBattery }
    val liveUpdates = !eink || liveUpdatesOnEink
    val hudState = remember { HudState() }
    hudState.series = series
    hudState.book = book
    hudState.pageText = if (page > 0 && total > 0) "$page / $total" else "—"
    hudState.percentText = if (page > 0 && total > 0) "${(page.toLong() * 100 / total).coerceIn(0L, 100L)}%" else "—"

    LaunchedEffect(lifecycle, context, clock, battery, liveUpdates) {
        if (!liveUpdates || (!clock && !battery)) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            fun updateClock() {
                hudState.time = DateFormat.getTimeFormat(context).format(Date())
            }
            fun updateBattery(intent: Intent?) {
                val pct = readBatteryPercent(context, intent)
                if (pct != hudState.chargePct) hudState.chargePct = pct
            }
            val filter = IntentFilter().apply {
                if (clock) {
                    addAction(Intent.ACTION_TIME_TICK)
                    addAction(Intent.ACTION_TIME_CHANGED)
                    addAction(Intent.ACTION_TIMEZONE_CHANGED)
                }
                if (battery) addAction(Intent.ACTION_BATTERY_CHANGED)
            }
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (intent.action == Intent.ACTION_BATTERY_CHANGED) updateBattery(intent) else updateClock()
                }
            }
            val sticky = ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            try {
                if (clock) updateClock()
                if (battery) updateBattery(sticky)
                awaitCancellation()
            } finally {
                context.unregisterReceiver(receiver)
            }
        }
    }

    LaunchedEffect(context, clock, battery, liveUpdates, page, refreshTrigger, show) {
        if (liveUpdates || (!clock && !battery)) return@LaunchedEffect
        if (clock) hudState.time = DateFormat.getTimeFormat(context).format(Date())
        if (battery) {
            val pct = readBatteryPercent(context)
            if (pct != hudState.chargePct) hudState.chargePct = pct
        }
    }

    if (!show || visible.isEmpty()) return

    val wifi = if (visible.any { it.field == HudField.WIFI_BATTERY }) {
        rememberHudWifi(liveUpdates, page, refreshTrigger)
    } else {
        HudWifiState.UNKNOWN
    }
    val safe = when {
        !fullscreen -> WindowInsets.systemBars.union(WindowInsets.displayCutout)
        !drawUnderCutout -> WindowInsets.displayCutout
        else -> WindowInsets(0)
    }
    Box(Modifier.fillMaxSize().windowInsetsPadding(safe)) {
        if (top > 0.dp) HudBand(layout, 0, hudState::valueOf, Modifier.align(Alignment.TopCenter).height(top), wifi)
        if (bottom > 0.dp) HudBand(layout, 1, hudState::valueOf, Modifier.align(Alignment.BottomCenter).height(bottom), wifi)
    }
}

@Composable
internal fun hudBandHeight(layout: ReaderHudLayout, row: Int): androidx.compose.ui.unit.Dp {
    val maxSize = layout.items.filter { it.visible && it.slot.ordinal / 3 == row }.maxOfOrNull { it.size } ?: return 0.dp
    val band = layout.band(row)
    return with(LocalDensity.current) { (maxSize + 5).sp.toDp() } + (band.top + band.bottom).dp
}

@Composable
internal fun HudBand(
    layout: ReaderHudLayout,
    row: Int,
    values: (HudField) -> String,
    modifier: Modifier = Modifier,
    wifi: HudWifiState = HudWifiState.CONNECTED,
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        val style = layout.band(row)
        val background = style.background?.let(::hudColor) ?: Color.Transparent
        Row(
            modifier.background(background).fillMaxWidth().padding(
                start = style.left.dp,
                top = style.top.dp,
                end = style.right.dp,
                bottom = style.bottom.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (column in 0..2) {
                val items = layout.items.filter { it.visible && it.slot.ordinal == row * 3 + column }
                val align = listOf(Alignment.CenterStart, Alignment.Center, Alignment.CenterEnd)[column]
                Box(Modifier.weight(1f), contentAlignment = align) {
                    HudContents(items, values, wifi, background)
                }
            }
        }
    }
}

internal fun hudColor(rgb: Int) = Color(rgb or 0xFF000000.toInt())

@Composable
private fun HudContents(
    items: List<HudItem>,
    values: (HudField) -> String,
    wifi: HudWifiState,
    background: Color,
) {
    val outline = background == Color.Transparent
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        for (item in items) {
            val title = item.field == HudField.SERIES || item.field == HudField.BOOK
            val cell = if (title && items.size > 1) Modifier.weight(1f, fill = false) else Modifier
            val ink = hudColor(item.color)
            val text = values(item.field)
            val luminance = ink.luminance()
            val edge = if (luminance > 0.179f) Color.Black else Color.White
            if (item.field.showsBattery) {
                // Keep custom ink, adding a contrasting stroke if a solid band would hide it.
                val bg = background.luminance()
                val contrast = (maxOf(luminance, bg) + 0.05f) / (minOf(luminance, bg) + 0.05f)
                HudBattery(
                    label = text,
                    fontSize = item.size.sp,
                    ink = ink,
                    outline = edge.takeIf { outline || contrast < 3f },
                    wifi = wifi.takeIf { item.field == HudField.WIFI_BATTERY },
                )
                continue
            }
            val style = LocalTextStyle.current.copy(
                color = ink,
                fontSize = item.size.sp,
                lineHeight = (item.size + 3).sp,
                textAlign = TextAlign.Center,
            )
            Box(cell, contentAlignment = Alignment.Center) {
                if (outline) {
                    Text(
                        text,
                        modifier = Modifier.clearAndSetSemantics {},
                        style = style.copy(color = edge, drawStyle = Stroke(width = 4f)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(text, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
