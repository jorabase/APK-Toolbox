package io.github.bl3xand.apkcloner.data

import android.content.pm.ApplicationInfo
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppStatsTest {

    @Test
    fun formatBytesHandlesAllScalesAndNegatives() {
        assertEquals("0 B", AppStats.formatBytes(-50L))
        assertEquals("0 B", AppStats.formatBytes(0L))
        assertEquals("512 B", AppStats.formatBytes(512L))
        assertEquals("2 KB", AppStats.formatBytes(2048L))
        assertEquals("1.5 MB", AppStats.formatBytes((1.5 * 1024 * 1024).toLong()))
        assertEquals("1.25 GB", AppStats.formatBytes((1.25 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun bestTimestampPrefersLastUsedThenUpdatedThenInstalled() {
        assertEquals(300L, AppStats.bestTimestamp(lastUsedMs = 300L, lastUpdateTimeMs = 200L, firstInstallTimeMs = 100L))
        assertEquals(200L, AppStats.bestTimestamp(lastUsedMs = 0L, lastUpdateTimeMs = 200L, firstInstallTimeMs = 100L))
        assertEquals(100L, AppStats.bestTimestamp(lastUsedMs = 0L, lastUpdateTimeMs = 0L, firstInstallTimeMs = 100L))
        assertEquals(0L, AppStats.bestTimestamp(lastUsedMs = -1L, lastUpdateTimeMs = 0L, firstInstallTimeMs = 0L))
        assertTrue(AppStats.isLastUsed(1L))
        assertFalse(AppStats.isLastUsed(0L))
    }

    @Test
    fun apkBytesSumsExistingFilesAndSkipsMissingOrDirectories() {
        val dir = Files.createTempDirectory("app-stats-test").toFile()
        try {
            val base = File(dir, "base.apk").apply { writeBytes(ByteArray(120)) }
            val split = File(dir, "split.apk").apply { writeBytes(ByteArray(80)) }
            val missing = File(dir, "missing.apk")
            assertEquals(200L, AppStats.apkBytes(listOf(base.path, split.path, missing.path, dir.path)))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun summarizeAggregatesCountsAndSizes() {
        val app1 = ApkSource("a.one", "One", "1.0", 1L, emptyList(), false, ApplicationInfo(), null, 100L, 10L, 20L, true)
        val app2 = ApkSource("b.two", "Two", "2.0", 2L, emptyList(), false, ApplicationInfo(), null, 250L, 30L, 0L, false)
        val summary = AppStats.summarize(listOf(app1, app2), emptyList())
        assertEquals(2, summary.totalApps)
        assertEquals(0, summary.totalClones)
        assertEquals(0, summary.outdatedClones)
        assertEquals(1, summary.pinnedApps)
        assertEquals(350L, summary.totalApkBytes)
        assertEquals(0L, summary.cloneApkBytes)
    }
}
