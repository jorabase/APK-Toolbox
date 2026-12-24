package io.github.bl3xand.apkcloner.data

import android.app.usage.UsageStatsManager
import android.content.Context
import java.io.File
import java.util.Locale

/** Summary numbers computed across installed apps and clones. */
data class AppLibrarySummary(
    val totalApps: Int,
    val totalClones: Int,
    val outdatedClones: Int,
    val pinnedApps: Int,
    val totalApkBytes: Long,
    val cloneApkBytes: Long,
)

/**
 * Pure storage-size and timestamp helpers for Installed, Clones, and detail screens,
 * plus an optional single-query UsageStatsManager lookup when Usage Access is granted.
 */
object AppStats {

    private const val KILOBYTE = 1024L
    private const val MEGABYTE = 1024L * 1024L
    private const val GIGABYTE = 1024L * 1024L * 1024L
    private const val USAGE_LOOKBACK_MS = 365L * 24L * 60L * 60L * 1000L

    /** Sum of readable existing APK file sizes across base + splits. */
    fun apkBytes(paths: Collection<String>): Long = paths.sumOf { path ->
        runCatching {
            val file = File(path)
            if (file.isFile) file.length().coerceAtLeast(0L) else 0L
        }.getOrDefault(0L)
    }

    /** Human-readable binary byte size (e.g. "0 B", "512 KB", "12.4 MB", "1.2 GB"). */
    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe < KILOBYTE -> "$safe B"
            safe < MEGABYTE -> String.format(Locale.US, "%.0f KB", safe.toDouble() / KILOBYTE)
            safe < GIGABYTE -> String.format(Locale.US, "%.1f MB", safe.toDouble() / MEGABYTE)
            else -> String.format(Locale.US, "%.2f GB", safe.toDouble() / GIGABYTE)
        }
    }

    /** Best available timestamp: real last-used time, else last update, else first install. */
    fun bestTimestamp(lastUsedMs: Long, lastUpdateTimeMs: Long, firstInstallTimeMs: Long = 0L): Long =
        when {
            lastUsedMs > 0L -> lastUsedMs
            lastUpdateTimeMs > 0L -> lastUpdateTimeMs
            firstInstallTimeMs > 0L -> firstInstallTimeMs
            else -> 0L
        }

    /** True when the timestamp comes from UsageStatsManager rather than package metadata. */
    fun isLastUsed(lastUsedMs: Long): Boolean = lastUsedMs > 0L

    /** Aggregates library counts and APK storage footprint without touching Android APIs. */
    fun summarize(apps: List<ApkSource>, clones: List<CloneInfo>): AppLibrarySummary =
        AppLibrarySummary(
            totalApps = apps.size,
            totalClones = clones.size,
            outdatedClones = clones.count { it.updateAvailable },
            pinnedApps = apps.count { it.isPinned },
            totalApkBytes = apps.sumOf { it.apkSizeBytes.coerceAtLeast(0L) },
            cloneApkBytes = clones.sumOf { it.app.apkSizeBytes.coerceAtLeast(0L) },
        )

    /**
     * Single batched UsageStatsManager query across the past year.
     * Returns an empty map silently when the user has not granted Usage Access.
     */
    fun usageStatsLastUsed(context: Context): Map<String, Long> = runCatching {
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return emptyMap()
        val now = System.currentTimeMillis()
        val stats = manager.queryUsageStats(UsageStatsManager.INTERVAL_YEARLY, now - USAGE_LOOKBACK_MS, now)
            .orEmpty()
        val result = HashMap<String, Long>(stats.size)
        for (entry in stats) {
            val pkg = entry.packageName ?: continue
            val last = entry.lastTimeUsed
            if (last <= 0L) continue
            val prev = result[pkg] ?: 0L
            if (last > prev) result[pkg] = last
        }
        result
    }.getOrDefault(emptyMap())
}
