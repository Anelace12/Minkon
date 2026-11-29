package eu.kanade.presentation.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import app.mihonsy.komga.data.KomgaNameCache
import app.mihonsy.komga.source.KomgaSource
import kotlinx.serialization.json.JsonObject
import tachiyomi.domain.manga.model.Manga

@Composable
internal fun rememberReaderTitles(manga: Manga?, book: String?, url: String?, memo: JsonObject?, useMetadata: Boolean): KomgaNameCache.ReaderTitles {
    return remember(manga, book, url, memo, useMetadata) {
        when (manga?.source) {
            KomgaSource.ID -> KomgaNameCache.readerTitles(
                manga.ogTitle, book, manga.memo, memo, useMetadata,
            )
            tachiyomi.source.local.LocalSource.ID -> if (useMetadata) {
                KomgaNameCache.ReaderTitles(manga.title, book)
            } else {
                KomgaNameCache.ReaderTitles(
                    KomgaNameCache.localReaderFile(manga.url, manga.ogTitle),
                    KomgaNameCache.localReaderFile(url, book),
                )
            }
            else -> KomgaNameCache.ReaderTitles(manga?.title, book)
        }
    }
}
