package eu.kanade.tachiyomi.ui.reader.setting

internal enum class HudField {
    CLOCK, BATTERY, PAGE, PERCENT, SERIES, BOOK, WIFI_BATTERY;

    val showsBattery get() = this == BATTERY || this == WIFI_BATTERY
}

internal enum class HudSlot { TOP_LEFT, TOP_CENTER, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_CENTER, BOTTOM_RIGHT }

internal data class HudItem(
    val field: HudField,
    val slot: HudSlot,
    val visible: Boolean,
    val size: Int = 12,
    val color: Int = 0x000000,
)

internal data class HudBandStyle(
    val top: Int = 3,
    val bottom: Int = 3,
    val left: Int = 8,
    val right: Int = 8,
    val background: Int? = null,
) {
    fun encode() = "$top,$left,${background?.let(::hudHex) ?: "auto"},$bottom,$right"

    companion object {
        const val MAX_PADDING = 32

        fun decode(raw: String?): HudBandStyle {
            val parts = raw?.split(',').orEmpty()
            val defaults = HudBandStyle()
            fun padding(index: Int, fallback: Int) = parts.getOrNull(index)?.toIntOrNull()?.coerceIn(0, MAX_PADDING) ?: fallback
            return if (parts.size >= 5) {
                HudBandStyle(
                    padding(0, defaults.top),
                    padding(3, defaults.bottom),
                    padding(1, defaults.left),
                    padding(4, defaults.right),
                    parts[2].let(::parseHudColor),
                )
            } else {
                val vertical = padding(0, defaults.top)
                val horizontal = padding(1, defaults.left)
                HudBandStyle(vertical, vertical, horizontal, horizontal, parts.getOrNull(2)?.let(::parseHudColor))
            }
        }
    }
}

internal val HUD_FONT_SIZES = 8..36

/** Match the integer luminance weights used by the comic bitmap dithering path. */
internal fun grayTone(rgb: Int): Int =
    (77 * ((rgb ushr 16) and 255) + 150 * ((rgb ushr 8) and 255) + 29 * (rgb and 255)) ushr 8

internal fun grayRgb(tone: Int): Int = tone.coerceIn(0, 255) * 0x010101

internal fun grayFilter(argb: Int) = (argb and 0xFF000000.toInt()) or grayRgb(grayTone(argb))

internal fun hudHex(rgb: Int): String = (rgb and 0xFFFFFF).toString(16).uppercase().padStart(6, '0')

internal fun parseHudColor(text: String): Int? {
    val hex = text.trim().removePrefix("#")
    return hex.takeIf { it.length == 6 && it.all { c -> c in "0123456789abcdefABCDEF" } }?.toInt(16)
}

internal data class ReaderHudLayout(
    val reserve: Boolean,
    val items: List<HudItem>,
    val header: HudBandStyle = HudBandStyle(),
    val footer: HudBandStyle = HudBandStyle(),
) {
    fun encode(): String = buildString {
        append(if (reserve) "reserve" else "overlay")
        append(";${header.encode()};${footer.encode()};v2")
        for (item in items) append("|${item.field},${item.slot},${item.visible},${item.size},${hudHex(item.color)}")
    }

    fun monochrome() = copy(
        items = items.map { it.copy(color = grayRgb(grayTone(it.color))) },
        header = header.copy(background = header.background?.let { grayRgb(grayTone(it)) }),
        footer = footer.copy(background = footer.background?.let { grayRgb(grayTone(it)) }),
    )

    fun update(item: HudItem) = copy(items = items.map { if (it.field == item.field && it.slot == item.slot) item else it })

    fun item(slot: HudSlot, field: HudField): HudItem? = items.firstOrNull { it.slot == slot && it.field == field }

    fun add(field: HudField, slot: HudSlot): ReaderHudLayout =
        item(slot, field)?.let { update(it.copy(visible = true)) } ?: copy(items = items + HudItem(field, slot, true))

    /** The battery variants share one place in the reading order, including custom type and ink. */
    fun showField(field: HudField, slot: HudSlot): ReaderHudLayout {
        if (!field.showsBattery) return add(field, slot)
        val prior = items.firstOrNull { it.slot == slot && it.visible && it.field.showsBattery }
            ?: return add(field, slot)
        return copy(
            items = items.filterNot { it.slot == slot && it.field.showsBattery && it != prior }
                .map { if (it == prior) it.copy(field = field) else it },
        )
    }

    fun remove(field: HudField, slot: HudSlot): ReaderHudLayout =
        copy(items = items.filterNot { it.field == field && it.slot == slot })

    /** Hide every item in one position while preserving its appearance for later re-adding. */
    fun clear(slot: HudSlot): ReaderHudLayout =
        copy(items = items.map { if (it.slot == slot) it.copy(visible = false) else it })

    fun band(row: Int) = if (row == 0) header else footer

    fun withBand(row: Int, style: HudBandStyle) =
        if (row == 0) copy(header = style) else copy(footer = style)

    fun move(item: HudItem, offset: Int): ReaderHudLayout {
        val siblings = items.filter { it.visible && it.slot == item.slot }
        val neighbor = siblings.getOrNull(siblings.indexOf(item) + offset) ?: return this
        val next = items.toMutableList()
        java.util.Collections.swap(next, items.indexOf(item), items.indexOf(neighbor))
        return copy(items = next)
    }

    fun canMoveTo(item: HudItem, target: HudSlot): Boolean =
        item.visible && item.slot != target && item in items && items.none {
            it.visible && it.slot == target && (it.field == item.field || it.field.showsBattery && item.field.showsBattery)
        }

    /** Move one copy. Swap with a hidden copy to keep both styles and the original reading order. */
    fun moveTo(item: HudItem, target: HudSlot): ReaderHudLayout {
        if (!canMoveTo(item, target)) return this
        val hidden = this.item(target, item.field)
        val moved = item.copy(slot = target)
        return copy(
            items = items.map {
                when (it) {
                    item -> hidden?.copy(slot = item.slot) ?: moved
                    hidden -> moved
                    else -> it
                }
            },
        )
    }

    companion object {
        fun defaults(eink: Boolean, showPage: Boolean = true, pageSlot: HudSlot = HudSlot.BOTTOM_CENTER) =
            ReaderHudLayout(
                eink,
                listOf(
                    HudItem(HudField.CLOCK, HudSlot.BOTTOM_LEFT, true),
                    HudItem(HudField.PAGE, pageSlot, showPage),
                    HudItem(HudField.BATTERY, HudSlot.BOTTOM_RIGHT, true),
                    HudItem(HudField.PERCENT, HudSlot.BOTTOM_CENTER, false),
                    HudItem(HudField.SERIES, HudSlot.TOP_LEFT, false),
                    HudItem(HudField.BOOK, HudSlot.TOP_RIGHT, false),
                ),
            )

        fun decode(value: String, fallback: ReaderHudLayout): ReaderHudLayout {
            val parts = value.split('|')
            val options = parts.first().split(';')
            val reserve = when (options.first()) {
                "reserve" -> true
                "overlay" -> false
                else -> return fallback
            }
            val items = parts.drop(1).mapNotNull { entry ->
                val values = entry.split(',')
                if (values.size < 4) return@mapNotNull null
                val field = HudField.entries.find { it.name == values[0] } ?: return@mapNotNull null
                val slot = HudSlot.entries.find { it.name == values[1] } ?: return@mapNotNull null
                val visible = values[2].toBooleanStrictOrNull() ?: return@mapNotNull null
                val size = values[3].toIntOrNull()?.coerceIn(HUD_FONT_SIZES) ?: return@mapNotNull null
                HudItem(field, slot, visible, size, values.getOrNull(4)?.let(::parseHudColor) ?: 0x000000)
            }.distinctBy { it.slot to it.field }
            return ReaderHudLayout(
                reserve,
                if (options.getOrNull(3) == "v2") items else items + fallback.items.filter { item -> items.none { it.field == item.field } },
                HudBandStyle.decode(options.getOrNull(1)),
                HudBandStyle.decode(options.getOrNull(2)),
            )
        }
    }
}
