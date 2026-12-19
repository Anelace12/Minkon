package eu.kanade.presentation.reader

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import eu.kanade.tachiyomi.ui.reader.setting.HudField
import eu.kanade.tachiyomi.ui.reader.setting.HudItem
import eu.kanade.tachiyomi.ui.reader.setting.ReaderHudLayout
import kotlinx.coroutines.awaitCancellation
import tachiyomi.core.common.preference.Preference
import java.util.Date

/** Parsing a custom layout on every page selection would repeat work unrelated to the page. */
@Composable
internal fun Preference<ReaderHudLayout>.collectHudLayout(): State<ReaderHudLayout> = key(this) {
    val initial = remember { get() }
    remember { changes() }.collectAsState(initial)
}

internal data class HudPreviewStatus(
    val time: String,
    val battery: String,
    val wifi: HudWifiState,
    val usesSamples: Boolean,
) {
    companion object {
        val Sample = HudPreviewStatus("12:34", "86%", HudWifiState.CONNECTED, usesSamples = true)
    }
}

/** Shared by the reader and its editors for the lifetime of the overlay, never persisted. */
@Stable
internal class HudState {
    // Null means the reader isn't sampling this field. A measured -1 is an unknown
    // battery and must produce the same dash (and width) in the preview.
    var time by mutableStateOf<String?>(null)
    var chargePct by mutableStateOf<Int?>(null)
    var wifi by mutableStateOf(HudWifiState.UNKNOWN)
    var series by mutableStateOf("")
    var book by mutableStateOf("")
    var pageText by mutableStateOf("—")
    var percentText by mutableStateOf("—")

    fun valueOf(field: HudField): String = when (field) {
        HudField.CLOCK -> time.orEmpty()
        HudField.BATTERY, HudField.WIFI_BATTERY -> hudBatteryLabel(chargePct ?: -1)
        HudField.SERIES -> series
        HudField.BOOK -> book
        HudField.PAGE -> pageText
        HudField.PERCENT -> percentText
    }

    fun clearUnused(clock: Boolean, battery: Boolean, network: Boolean) {
        if (!clock) time = null
        if (!battery) chargePct = null
        if (!network) wifi = HudWifiState.UNKNOWN
    }

    // A different profile may show fields that the reader does not collect.
    // Never start monitoring them merely to populate a preview.
    fun preview(layout: ReaderHudLayout): HudPreviewStatus {
        val clock = layout.items.any { it.visible && it.field == HudField.CLOCK }
        val battery = layout.items.any { it.visible && it.field.showsBattery }
        val network = layout.items.any { it.visible && it.field == HudField.WIFI_BATTERY }
        val label = if (clock) time else null
        val charge = if (battery) chargePct else null
        return HudPreviewStatus(
            time = label ?: HudPreviewStatus.Sample.time,
            battery = charge?.let(::hudBatteryLabel) ?: HudPreviewStatus.Sample.battery,
            wifi = if (network) wifi else HudWifiState.UNKNOWN,
            usesSamples = (clock && label == null) || (battery && charge == null),
        )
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

/** The editor and reading view use the same rendered page and title rules, even during a retry. */
internal class HudReading(
    val series: String,
    private val book: String,
    val pages: ReaderPageDisplay,
    private val komgaMetadata: Boolean,
    val state: HudState = HudState(),
) {
    fun bookLabel(layout: ReaderHudLayout): String =
        if (komgaMetadata && layout.items.any { it.visible && it.field == HudField.SERIES }) {
            app.mihonsy.komga.ui.bookLabelInSeries(book, series, useMetadata = true)
        } else book
}

@Composable
internal fun ReaderHud(
    layout: ReaderHudLayout,
    reading: HudReading,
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
    val safe = when {
        !fullscreen -> WindowInsets.systemBars.union(WindowInsets.displayCutout)
        !drawUnderCutout -> WindowInsets.displayCutout
        else -> WindowInsets(0)
    }
    val bands = fitHudBands(layout, safe)
    val top = hudBandHeight(bands, 0)
    val bottom = hudBandHeight(bands, 1)
    val topPx = with(density) { top.roundToPx() }
    val bottomPx = with(density) { bottom.roundToPx() }
    SideEffect { onBandsChanged(if (layout.reserve) topPx else 0, if (layout.reserve) bottomPx else 0) }

    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val clock = visible.any { it.field == HudField.CLOCK }
    val battery = visible.any { it.field.showsBattery }
    val network = visible.any { it.field == HudField.WIFI_BATTERY }
    val liveUpdates = !eink || liveUpdatesOnEink
    val hudState = reading.state
    hudState.series = reading.series
    hudState.book = reading.bookLabel(layout)
    val pages = reading.pages
    val page = pages.first
    hudState.pageText = pages.counter
    hudState.percentText = pages.percent

    LaunchedEffect(hudState, lifecycle, context, clock, battery, liveUpdates) {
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

    LaunchedEffect(hudState, context, clock, battery, liveUpdates, page, refreshTrigger, show) {
        if (liveUpdates || (!clock && !battery)) return@LaunchedEffect
        if (clock) hudState.time = DateFormat.getTimeFormat(context).format(Date())
        if (battery) {
            val pct = readBatteryPercent(context)
            if (pct != hudState.chargePct) hudState.chargePct = pct
        }
    }

    val wifi = if (show && network) {
        rememberHudWifi(liveUpdates, page, refreshTrigger)
    } else {
        HudWifiState.UNKNOWN
    }
    SideEffect {
        hudState.clearUnused(clock, battery, network)
        // Keep the last displayed transport while a menu hides the HUD. The editor
        // must not hold a network callback open, even for a newly added Wi-Fi icon.
        if (show && network) hudState.wifi = wifi
    }
    if (!show || visible.isEmpty()) return

    Box(Modifier.fillMaxSize().windowInsetsPadding(safe)) {
        if (top > 0.dp) HudBand(bands, 0, hudState::valueOf, Modifier.align(Alignment.TopCenter).height(top), wifi)
        if (bottom > 0.dp) HudBand(bands, 1, hudState::valueOf, Modifier.align(Alignment.BottomCenter).height(bottom), wifi)
    }
}

/** A short landscape window can otherwise be entirely filled by two large padded bands.
 * Keep the requested font sizes and reduce only the vertical whitespace for this window. */
internal fun ReaderHudLayout.fitVerticalPadding(height: Float, headerLine: Float, footerLine: Float): ReaderHudLayout {
    val padding = (if (headerLine > 0f) header.top + header.bottom else 0) +
        (if (footerLine > 0f) footer.top + footer.bottom else 0)
    val space = (if (reserve) height * 2 / 3 else height) - headerLine - footerLine
    if (padding == 0 || space >= padding) return this
    val ratio = space.coerceAtLeast(0f) / padding
    fun scaled(value: Int) = (value * ratio).toInt()
    return copy(
        header = if (headerLine == 0f) header else header.copy(top = scaled(header.top), bottom = scaled(header.bottom)),
        footer = if (footerLine == 0f) footer else footer.copy(top = scaled(footer.top), bottom = scaled(footer.bottom)),
    )
}

@Composable
internal fun fitHudBands(layout: ReaderHudLayout, safe: WindowInsets = WindowInsets(0)): ReaderHudLayout {
    val height = LocalWindowInfo.current.containerSize.height
    val density = LocalDensity.current
    val usable = with(density) { (height - safe.getTop(this) - safe.getBottom(this)).toDp() }
    return remember(layout, usable, density) {
        fun line(row: Int): Float {
            val size = layout.items.maxOfOrNull { if (it.visible && it.slot.ordinal / 3 == row) it.size else 0 } ?: 0
            return if (size == 0) 0f else with(density) { hudLineHeight(size).value }
        }
        layout.fitVerticalPadding(usable.value, line(0), line(1))
    }
}

private fun androidx.compose.ui.unit.Density.hudLineHeight(size: Int): Dp =
    maxOf((size + 5).sp.toDp(), size.sp.toDp() * 1.34f)

@Composable
internal fun hudBandHeight(layout: ReaderHudLayout, row: Int): Dp {
    val maxSize = layout.items.maxOfOrNull { if (it.visible && it.slot.ordinal / 3 == row) it.size else 0 } ?: 0
    if (maxSize == 0) return 0.dp
    val band = layout.band(row)
    return with(LocalDensity.current) { hudLineHeight(maxSize) } + (band.top + band.bottom).dp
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
        val columns = remember(layout, row) {
            List(3) { col -> layout.items.filter { it.visible && it.slot.ordinal == row * 3 + col } }
        }
        val items = remember(columns) { columns.flatten() }
        val pageAtMinimum = remember(items) { items.indexOfFirst { it.field == HudField.PAGE && it.size == 8 } }
        val pageMeasurer = if (items.any { it.field == HudField.PAGE && it.size > 8 }) {
            rememberTextMeasurer(cacheSize = 3)
        } else null
        val textStyle = LocalTextStyle.current
        Layout(
            content = { for (item in items) HudCell(item, values(item.field), wifi, background) },
            modifier = modifier.background(background).fillMaxWidth().padding(
                start = style.left.dp,
                top = style.top.dp,
                end = style.right.dp,
                bottom = style.bottom.dp,
            ),
        ) { children, constraints ->
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            val gap = 4.dp.roundToPx()
            fun pageWidth(size: Int) = requireNotNull(pageMeasurer).measure(
                values(HudField.PAGE),
                style = textStyle.copy(fontSize = size.sp, letterSpacing = 0.sp, lineHeight = (size + 3).sp),
                maxLines = 1,
            ).size.width
            // Auto-sized text can report its last fitted size as intrinsic after a resize.
            // Start each allocation at the configured size, including after rotation.
            val wanted = IntArray(children.size) { i ->
                val item = items[i]
                if (item.field == HudField.PAGE && item.size > 8) pageWidth(item.size)
                else children[i].maxIntrinsicWidth(height)
            }
            val starts = intArrayOf(0, columns[0].size, columns[0].size + columns[1].size)
            val preferred = IntArray(3) { col -> hudItemsWidth(wanted, gap, starts[col], columns[col].size) }
            val counter = IntArray(3) { col ->
                val index = columns[col].indexOfFirst { it.field == HudField.PAGE }
                if (index < 0) 0 else wanted[starts[col] + index]
            }
            fun allocate(minimum: Int) = hudBandWidths(
                width, gap, preferred[0], preferred[1], preferred[2],
                centerHasPage = counter[1] > 0, leftPage = counter[0], rightPage = counter[2],
                minimumPage = minimum,
            )
            var widths = allocate(0)
            // All copies have the same 8sp text. Only measure it if a column or its status
            // labels could squeeze the counter. Scaling the preferred width misses font
            // hinting and Android's non-linear text scaling.
            val minimum = when {
                pageAtMinimum >= 0 -> wanted[pageAtMinimum]
                pageMeasurer != null && columns.indices.any { col ->
                    val room = widths[col]
                    preferred[col] > room && counter[col] > room - room / 3
                } -> pageWidth(8)
                else -> 0
            }
            if (minimum > 0 && columns.indices.any { minOf(counter[it], minimum) > widths[it] }) {
                widths = allocate(minimum)
            }
            for (col in columns.indices) {
                fitHudItems(columns[col], widths[col], gap, wanted, starts[col], minimum)
            }
            val cells = children.mapIndexed { i, child ->
                child.measure(constraints.copy(minWidth = 0, minHeight = 0, maxWidth = wanted[i]))
            }
            // Auto-sized text can be narrower than its allowance. Align what is actually drawn.
            val positions = IntArray(cells.size) { cells[it].width }
            for (col in columns.indices) {
                positionHudItems(positions, col, width, gap, starts[col], columns[col].size, widths)
            }
            layout(width, height) {
                cells.forEachIndexed { i, cell ->
                    if (cell.width > 0) cell.place(positions[i], (height - cell.height) / 2)
                }
            }
        }
    }
}

internal fun hudColor(rgb: Int) = Color(rgb or 0xFF000000.toInt())

internal data class HudBandWidths(val left: Int, val center: Int, val right: Int) {
    operator fun get(col: Int) = when (col) {
        0 -> left
        1 -> center
        else -> right
    }

    // A counter beside a second copy may force the middle off its anchor. Move it
    // only far enough to clear the edge, reducing the gap before clipping digits.
    fun centerStart(free: Int, gap: Int): Int {
        val space = free - left - right
        val gutter = minOf(gap, if (left > 0 && right > 0) space / 2 else space)
        val start = if (left > 0) left + gutter else 0
        val end = if (right > 0) free - right - gutter else free
        return (free / 2).coerceIn(start, end)
    }
}

/** Keep the center anchored even when a long title is opposite a small battery indicator. */
internal fun hudBandWidths(
    width: Int,
    gap: Int,
    left: Int,
    center: Int,
    right: Int,
    centerHasPage: Boolean,
    leftPage: Int = 0,
    rightPage: Int = 0,
    minimumPage: Int = 0,
): HudBandWidths {
    val minLeft = minOf(leftPage, minimumPage)
    val minRight = minOf(rightPage, minimumPage)
    val minCenter = if (centerHasPage) minOf(center, minimumPage) else 0
    val edges = minLeft + minRight
    val widest = maxOf(minLeft, minRight)
    val maxCenter = if (widest == 0) width else width - 2 * (widest + gap)
    if (minCenter > 0 && maxCenter < minCenter) {
        if (edges + minCenter <= width) return HudBandWidths(minLeft, minCenter, minRight)
        // If even gapless copies won't fit, keep both edges if possible, otherwise
        // prefer one complete centered counter to two or three truncated copies.
        if (minLeft == 0 || minRight == 0 || edges > width) {
            return HudBandWidths(0, minOf(center, width), 0)
        }
    }
    if (edges > width) {
        return if (minLeft > 0 && (minLeft <= width || minRight == 0)) {
            HudBandWidths(minOf(left, width), 0, 0)
        } else HudBandWidths(0, 0, minOf(right, width))
    }
    val centerTooSmall = widest > 0 && minCenter == 0 && maxCenter < minOf(center, 3 * gap)
    if (center == 0 || maxCenter < minCenter || centerTooSmall) {
        val room = if (left == 0 || right == 0) width else maxOf(edges, width - gap)
        // A counter can borrow space from a long title opposite it, in either reading direction.
        val split = when {
            rightPage == 0 -> maxOf(room / 2, minOf(leftPage, room * 2 / 3))
            leftPage == 0 -> minOf(room / 2, room - minOf(rightPage, room * 2 / 3))
            else -> room / 2
        }
        val l = minOf(left, maxOf(split, room - right)).coerceIn(minLeft, room - minRight)
        return HudBandWidths(l, 0, minOf(right, room - l))
    }
    // Give a double-page counter up to half the band even with long titles on both sides.
    val sides = maxOf(left, right)
    val reserve = when {
        sides == 0 -> 0
        centerHasPage -> minOf(sides + gap, width / 4)
        else -> minOf(sides + gap, maxOf(width / 3, minOf(maxOf(leftPage, rightPage) + gap, width * 3 / 8)))
    }
    val middle = minOf(center, (width - 2 * reserve).coerceIn(minCenter, maxCenter))
    val edge = ((width - middle) / 2 - gap).coerceAtLeast(0)
    return HudBandWidths(minOf(left, edge), middle, minOf(right, edge))
}

private val HudField.isTitle get() = this == HudField.SERIES || this == HudField.BOOK

private fun hudItemsWidth(widths: IntArray, gap: Int, start: Int, count: Int): Int {
    var used = 0
    for (i in start until start + count) {
        if (widths[i] > 0) used += widths[i] + if (used == 0) 0 else gap
    }
    return used
}

/** Replace measured widths in one column with their physical x positions. */
internal fun positionHudItems(
    positions: IntArray,
    col: Int,
    width: Int,
    gap: Int,
    start: Int,
    count: Int,
    band: HudBandWidths? = null,
) {
    val free = width - hudItemsWidth(positions, gap, start, count)
    var cursor = when (col) {
        0 -> 0
        1 -> band?.centerStart(free, gap) ?: (free / 2)
        else -> free
    }
    for (i in start until start + count) {
        val size = positions[i]
        if (size == 0) continue
        positions[i] = cursor
        cursor += size + gap
    }
}

/** Fit the counter, then status and titles, without changing their drawing order. */
internal fun fitHudItems(
    items: List<HudItem>,
    width: Int,
    gap: Int,
    widths: IntArray,
    start: Int = 0,
    minimumPage: Int = 0,
) {
    if (items.isEmpty()) return
    if (items.size == 1) {
        widths[start] = minOf(widths[start], width)
        return
    }
    if (hudItemsWidth(widths, gap, start, items.size) <= width) return
    val page = items.indexOfFirst { it.field == HudField.PAGE }
    val order = items.indices.filter { it != page && widths[start + it] > 0 }.sortedWith(compareBy(
        { items[it].field.isTitle },
        { widths[start + it] },
    ))
    var titles = order.count { items[it].field.isTitle }
    var status = order.size - titles
    val idealPage = if (page < 0) 0 else widths[start + page]
    var room = width
    if (idealPage > 0) {
        // A large counter may shrink to leave up to one third of the slot for a clock
        // or battery. Never force it below the width needed at its smallest text size.
        val reserve = minOf(width / 3, (0 until status).sumOf { widths[start + order[it]] + gap })
        val allotted = minOf(idealPage, width, maxOf(minimumPage, width - reserve))
        widths[start + page] = allotted
        room -= allotted
    }
    for (i in order) {
        val shares = if (items[i].field.isTitle) titles-- else status--
        val before = if (room < width) gap else 0
        val available = (room - before - gap * (shares - 1)).coerceAtLeast(0)
        val desired = widths[start + i]
        val allocation = minOf(desired, available / shares)
        // Avoid spending space on a sliver of an icon or an invisible ellipsis.
        if (allocation < minOf(desired, maxOf(1, 3 * gap))) {
            widths[start + i] = 0
            continue
        }
        widths[start + i] = allocation
        room -= before + allocation
    }
    if (room > 0 && idealPage > 0) widths[start + page] = minOf(idealPage, widths[start + page] + room)
}

@Composable
private fun HudCell(
    item: HudItem,
    text: String,
    wifi: HudWifiState,
    background: Color,
) {
    val title = item.field.isTitle
    val ink = hudColor(item.color)
    val luminance = ink.luminance()
    val edge = if (luminance > 0.179f) Color.Black else Color.White
    // Retain the selected ink if the solid background would otherwise hide it.
    val bg = background.luminance()
    val outline = background == Color.Transparent ||
        (maxOf(luminance, bg) + 0.05f) / (minOf(luminance, bg) + 0.05f) < 3f
    if (item.field.showsBattery) {
        HudBattery(
            label = text,
            fontSize = item.size.sp,
            ink = ink,
            outline = edge.takeIf { outline },
            wifi = wifi.takeIf { item.field == HudField.WIFI_BATTERY },
        )
        return
    }
    val style = LocalTextStyle.current.copy(
        color = ink,
        fontSize = item.size.sp,
        lineHeight = (item.size + 3).sp,
        letterSpacing = if (title) LocalTextStyle.current.letterSpacing else 0.sp,
        textAlign = TextAlign.Center,
    )
    val autoSize = if (item.field == HudField.PAGE && item.size > 8) {
        remember(item.size) { TextAutoSize.StepBased(8.sp, item.size.sp, 1.sp) }
    } else null
    val stroke = with(LocalDensity.current) { (item.size.sp.toPx() * .16f).coerceAtLeast(1f) }
    Box(Modifier.clipToBounds(), contentAlignment = Alignment.Center) {
        if (outline) {
            BasicText(
                text,
                modifier = Modifier.clearAndSetSemantics {},
                style = style.copy(color = edge, drawStyle = Stroke(width = stroke)),
                autoSize = autoSize,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        BasicText(text, style = style, autoSize = autoSize, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
