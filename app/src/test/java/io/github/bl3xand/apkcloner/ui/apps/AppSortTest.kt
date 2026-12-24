package io.github.bl3xand.apkcloner.ui.apps

import android.content.pm.ApplicationInfo
import io.github.bl3xand.apkcloner.data.ApkSource
import org.junit.Assert.assertEquals
import org.junit.Test

class AppSortTest {

    private fun app(
        pkg: String,
        label: String,
        size: Long = 0L,
        updated: Long = 0L,
        used: Long = 0L,
        pinned: Boolean = false,
    ) = ApkSource(
        packageName = pkg,
        label = label,
        versionName = "1.0",
        versionCode = 1L,
        apkPaths = emptyList(),
        isSystem = false,
        appInfo = ApplicationInfo(),
        origin = null,
        apkSizeBytes = size,
        lastUpdateTime = updated,
        lastUsedTime = used,
        isPinned = pinned,
    )

    @Test
    fun fromKeyFallsBackToNameAsc() {
        assertEquals(AppSort.NAME_ASC, AppSort.fromKey(null))
        assertEquals(AppSort.NAME_ASC, AppSort.fromKey("unknown_key"))
        assertEquals(AppSort.SIZE_DESC, AppSort.fromKey("size_desc"))
        assertEquals(AppSort.LAST_USED_DESC, AppSort.fromKey("last_used_desc"))
    }

    @Test
    fun sortAppsOrdersAllModesAndKeepsPinnedFirst() {
        val alpha = app("com.alpha", "Alpha", size = 100L, updated = 200L, used = 50L)
        val beta = app("com.beta", "Beta", size = 500L, updated = 100L, used = 0L)
        val gamma = app("com.gamma", "Gamma", size = 250L, updated = 300L, used = 400L)
        val pinned = app("com.zeta", "Zeta", size = 10L, updated = 1L, used = 1L, pinned = true)
        val list = listOf(gamma, alpha, beta, pinned)

        assertEquals(listOf("Zeta", "Alpha", "Beta", "Gamma"), sortApps(list, AppSort.NAME_ASC).map { it.label })
        assertEquals(listOf("Zeta", "Gamma", "Beta", "Alpha"), sortApps(list, AppSort.NAME_DESC).map { it.label })
        assertEquals(listOf("Zeta", "Beta", "Gamma", "Alpha"), sortApps(list, AppSort.SIZE_DESC).map { it.label })
        assertEquals(listOf("Zeta", "Gamma", "Alpha", "Beta"), sortApps(list, AppSort.UPDATED_DESC).map { it.label })
        assertEquals(listOf("Zeta", "Gamma", "Beta", "Alpha"), sortApps(list, AppSort.LAST_USED_DESC).map { it.label })
    }
}
