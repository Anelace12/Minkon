package eu.kanade.tachiyomi.ui.reader.setting

enum class ReaderSettingScope { BOOK, SERIES, GLOBAL }

/** Zero inherits. Reading direction and screen orientation occupy disjoint bits. */
internal fun replaceReaderFlag(flags: Int, mask: Int, value: Int): Int =
    (flags and mask.inv()) or (value and mask)

internal fun effectiveReaderFlag(flags: Int, mask: Int, series: Int): Int =
    (flags and mask).takeUnless { it == 0 } ?: series
