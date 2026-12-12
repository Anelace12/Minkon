package app.mihonsy.komga.data.remote

import android.content.Context
import app.mihonsy.komga.data.KomgaPreferences
import logcat.LogPriority
import logcat.logcat
import tachiyomi.domain.storage.service.StoragePreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** At startup, reduce the remote cache to 90% of its limit, oldest entries first. */
object CacheAutoTrim {
    fun trimIfNeeded(context: Context, limitMb: Int): Long {
        if (limitMb <= 0) return 0L
        val limit = limitMb.toLong() * 1024L * 1024L
        val target = limit / 10L * 9L

        val freed = CacheInventory.trim(CacheInventory.remoteRoots(context.cacheDir), limit, target)
        if (freed == 0L) return 0L
        logcat(LogPriority.INFO) { "[CacheAutoTrim] limitMiB=$limitMb freedBytes=$freed" }
        return freed
    }
}

/**
 * Komiho (2026-11-04): 缓存预算的**单一来源**。
 *
 * 「设置-存储」里那条 200MB~4GB 的滑条已撤掉（UI 无入口），`StoragePreferences.webdavCacheMaxBytes`
 * 只剩默认值 1GB 在写入时使用 —— 于是会出现「用户设了 300MB 总上限，单个目录却能涨到 1GB」的错位。
 * 这里收敛成一处判断：
 * - 用户填了「缓存上限（MB）」（> 0）→ 写入预算 = 该上限（各目录独立执行），启动时再做总量兜底；
 * - 没填（0 = 不限制）→ 写入预算回落到历史默认 1GB，启动时不做清理。
 */
object CacheLimits {
    fun maxBytes(context: Context): Long {
        val limitMb = runCatching { KomgaPreferences(context.applicationContext).cacheLimitMb }.getOrDefault(0)
        return if (limitMb > 0) {
            limitMb.toLong() * 1024L * 1024L
        } else {
            Injekt.get<StoragePreferences>().webdavCacheMaxBytes.get()
        }
    }
}
