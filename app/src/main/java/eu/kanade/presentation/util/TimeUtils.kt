package eu.kanade.presentation.util

import android.content.Context
import android.icu.text.DateFormat
import android.icu.text.RelativeDateTimeFormatter
import android.icu.text.RelativeDateTimeFormatter.AbsoluteUnit
import android.icu.text.RelativeDateTimeFormatter.Direction
import android.icu.text.RelativeDateTimeFormatter.RelativeUnit
import android.os.Build
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.time.Duration

fun Duration.toDurationString(context: Context, fallback: String): String {
    return toComponents { days, hours, minutes, seconds, _ ->
        buildList(4) {
            if (days != 0L) add(context.stringResource(MR.strings.day_short, days))
            if (hours != 0) add(context.stringResource(MR.strings.hour_short, hours))
            if (minutes != 0 && (days == 0L || hours == 0)) {
                add(
                    context.stringResource(MR.strings.minute_short, minutes),
                )
            }
            if (seconds != 0 && days == 0L && hours == 0) add(context.stringResource(MR.strings.seconds_short, seconds))
        }.joinToString(" ").ifBlank { fallback }
    }
}

// Re-evaluate on a parent refresh even if the timestamp stayed the same, without an idle timer.
@Composable
@NonRestartableComposable
fun relativeTimeSpanString(epochMillis: Long): String {
    if (epochMillis <= 0L) return stringResource(MR.strings.relative_time_span_never)
    val now = System.currentTimeMillis()
    val minutes = (epochMillis - now) / DateUtils.MINUTE_IN_MILLIS
    if (minutes == 0L) return stringResource(MR.strings.updates_last_update_info_just_now)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        return DateUtils.getRelativeTimeSpanString(epochMillis, now, DateUtils.MINUTE_IN_MILLIS).toString()
    }

    // Before LocaleManager, DateUtils can use the device language instead of AppCompat's locale.
    val locale = LocalConfiguration.current.locales[0]
    return remember(epochMillis, minutes, locale) {
        localizedTimeSpan(epochMillis, now, locale)
    }
}

internal sealed interface TimeSpan {
    data class Minutes(val value: Long) : TimeSpan
    data class Hours(val value: Long) : TimeSpan
    data class Days(val value: Long) : TimeSpan
    data class CalendarDate(val includeYear: Boolean) : TimeSpan
}

internal fun timeSpan(epochMillis: Long, now: Long, zone: ZoneId): TimeSpan {
    val minutes = (epochMillis - now) / DateUtils.MINUTE_IN_MILLIS
    if (abs(minutes) < 60) return TimeSpan.Minutes(minutes)
    val hours = minutes / 60
    if (abs(hours) < 24) return TimeSpan.Hours(hours)
    // Count local calendar days across a change in UTC offset.
    val event = Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val days = ChronoUnit.DAYS.between(today, event)
    if (abs(days) < 7) return TimeSpan.Days(days)
    return TimeSpan.CalendarDate(event.year != today.year)
}

private fun localizedTimeSpan(epochMillis: Long, now: Long, locale: Locale): String {
    val span = timeSpan(epochMillis, now, ZoneId.systemDefault())
    val direction = if (epochMillis < now) Direction.LAST else Direction.NEXT
    fun relative(value: Long, unit: RelativeUnit) =
        RelativeDateTimeFormatter.getInstance(locale).format(abs(value).toDouble(), direction, unit)

    return when (span) {
        is TimeSpan.Minutes -> relative(span.value, RelativeUnit.MINUTES)
        is TimeSpan.Hours -> relative(span.value, RelativeUnit.HOURS)
        is TimeSpan.Days -> when (abs(span.value)) {
            0L -> RelativeDateTimeFormatter.getInstance(locale).format(Direction.THIS, AbsoluteUnit.DAY)
            1L -> RelativeDateTimeFormatter.getInstance(locale).format(direction, AbsoluteUnit.DAY)
            else -> relative(span.value, RelativeUnit.DAYS)
        }
        is TimeSpan.CalendarDate -> {
            val skeleton = if (span.includeYear) DateFormat.YEAR_ABBR_MONTH_DAY else DateFormat.ABBR_MONTH_DAY
            DateFormat.getInstanceForSkeleton(skeleton, locale).format(Date(epochMillis))
        }
    }
}
