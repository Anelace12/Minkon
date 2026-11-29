package eu.kanade.tachiyomi.data.coil

import coil3.getOrDefault
import coil3.key.Keyer
import coil3.request.Options
import eu.kanade.domain.manga.model.hasCustomCover
import eu.kanade.tachiyomi.data.cache.CoverCache
import tachiyomi.domain.manga.model.MangaCover
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import tachiyomi.domain.manga.model.Manga as DomainManga

class MangaKeyer : Keyer<DomainManga> {
    override fun key(data: DomainManga, options: Options): String {
        return if (data.hasCustomCover()) {
            "${data.id};${data.coverLastModified}"
        } else if (data.source == app.mihonsy.komga.source.KomgaSource.ID) {
            "komga:${data.id}:${data.thumbnailUrl};${data.coverLastModified}"
        } else {
            "${data.thumbnailUrl};${data.coverLastModified}"
        }
    }
}

class MangaCoverKeyer(
    private val coverCache: CoverCache = Injekt.get(),
) : Keyer<MangaCover> {
    override fun key(data: MangaCover, options: Options): String {
        val sourceUrl = options.extras.getOrDefault(MangaCoverFetcher.KOMGA_SOURCE_URL)
        if (sourceUrl.isNotEmpty()) return "komga:$sourceUrl:${data.url}"
        return if (coverCache.getCustomCoverFile(data.mangaId).exists()) {
            "${data.mangaId};${data.lastModified}"
        } else if (data.sourceId == app.mihonsy.komga.source.KomgaSource.ID) {
            "komga:${data.mangaId}:${data.url};${data.lastModified}"
        } else {
            "${data.url};${data.lastModified}"
        }
    }
}
