package eu.kanade.presentation.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import eu.kanade.tachiyomi.R

internal fun hudBatteryLabel(percent: Int) = if (percent in 0..100) "$percent%" else "—"

@Composable
private fun batteryDescription(label: String, wifi: HudWifiState?): String {
    val battery = if (label == "—") {
        stringResource(R.string.reader_hud_battery_unknown)
    } else {
        stringResource(R.string.reader_hud_battery_level, label)
    }
    val network = when (wifi) {
        null -> return battery
        HudWifiState.CONNECTED -> R.string.reader_hud_wifi_connected
        HudWifiState.DISCONNECTED -> R.string.reader_hud_wifi_disconnected
        HudWifiState.UNKNOWN -> R.string.reader_hud_wifi_unknown
    }
    return stringResource(R.string.reader_hud_wifi_battery_description, stringResource(network), battery)
}

@Composable
internal fun HudBattery(
    label: String,
    fontSize: TextUnit,
    ink: Color,
    outline: Color?,
    wifi: HudWifiState?,
) {
    val text = rememberTextMeasurer().measure(
        label,
        style = LocalTextStyle.current.copy(
            fontSize = fontSize,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.sp,
            lineHeight = TextUnit.Unspecified,
        ),
        maxLines = 1,
    )
    val density = LocalDensity.current
    val em = with(density) { fontSize.toPx() }
    val iconWidth = if (wifi == null) 0f else 1.72f * em
    val bodyWidth = text.size.width + 0.58f * em
    val width = iconWidth + bodyWidth + 0.42f * em
    val height = 1.34f * em
    Canvas(
        modifier = with(density) { Modifier.size(width.toDp(), height.toDp()) },
        contentDescription = batteryDescription(label, wifi),
    ) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        // Fit the whole unit in narrow slots instead of ellipsizing a charge such as 100%.
        val fit = minOf(size.width / width, size.height / height)
        val line = maxOf(1f / fit, 0.084f * em)
        val halo = 0.075f * em
        val left = center.x - width / 2 + 0.12f * em
        val bodyLeft = left + iconWidth
        val topLeft = Offset(bodyLeft, center.y - 0.54f * em)
        val body = Size(bodyWidth, 1.08f * em)
        val pole = Offset(bodyLeft + bodyWidth + 0.16f * em, center.y)
        val textOrigin = Offset(bodyLeft + 0.29f * em, center.y + 0.36f * em - text.firstBaseline)

        fun drawLayer(color: Color, extra: Float) {
            if (wifi != null) drawWifi(wifi, Offset(left + 0.7f * em, center.y), em, color, extra)
            drawRoundRect(color, topLeft, body, CornerRadius(0.2f * em), style = Stroke(line + extra))
            val halfPole = Offset(0f, 0.15f * em)
            drawLine(color, pole - halfPole, pole + halfPole, 0.13f * em + extra, StrokeCap.Round)
            if (extra > 0f) {
                drawText(text, color = color, topLeft = textOrigin, drawStyle = Stroke(extra))
            } else {
                // The same measured paragraph was just stroked for contrast. Reset its paint explicitly.
                drawText(text, color = color, topLeft = textOrigin, drawStyle = Fill)
            }
        }
        scale(fit, pivot = center) {
            if (outline != null) drawLayer(outline, halo * 2)
            drawLayer(ink, 0f)
        }
    }
}

private fun DrawScope.drawWifi(state: HudWifiState, origin: Offset, em: Float, color: Color, extra: Float) {
    val dot = origin + Offset(0f, 0.39f * em)
    val stroke = Stroke(0.125f * em + extra, cap = StrokeCap.Round)
    fun arc(radius: Float, start: Float = 222f, sweep: Float = 96f) {
        val r = radius * em
        drawArc(color, start, sweep, false, dot - Offset(r, r), Size(2 * r, 2 * r), style = stroke)
    }
    drawCircle(color, 0.09f * em + extra / 2, dot)
    when (state) {
        HudWifiState.CONNECTED -> {
            arc(0.84f)
            arc(0.56f)
            arc(0.28f)
        }
        HudWifiState.DISCONNECTED -> {
            arc(0.84f, 251f, 67f)
            arc(0.56f, 270f, 48f)
            arc(0.56f, 222f, 9f)
            arc(0.28f, 222f, 40f)
            val slash = Offset(0.51f * em, 0.46f * em)
            drawLine(color, origin - slash, origin + slash, stroke.width, StrokeCap.Round)
        }
        HudWifiState.UNKNOWN -> {
            arc(0.84f)
            // A question mark under the outer arc distinguishes missing capabilities from offline.
            val r = 0.16f * em
            val hook = origin - Offset(r, 0.27f * em)
            drawArc(color, 195f, 255f, false, hook, Size(2 * r, 2 * r), style = stroke)
            drawLine(color, origin, origin + Offset(0f, 0.13f * em), stroke.width, StrokeCap.Round)
        }
    }
}
