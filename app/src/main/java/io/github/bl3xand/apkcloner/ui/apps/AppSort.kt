package io.github.bl3xand.apkcloner.ui.apps

import io.github.bl3xand.apkcloner.R
import io.github.bl3xand.apkcloner.data.ApkSource
import io.github.bl3xand.apkcloner.data.CloneInfo

/** Sort orders shared by Installed, Clones, Install, and Split lists. */
enum class AppSort(val key: String, val labelRes: Int) {
    NAME_ASC("name_asc", R.string.sort_name_asc),
    NAME_DESC("name_desc", R.string.sort_name_desc),
    SIZE_DESC("size_desc", R.string.sort_size_desc),
    UPDATED_DESC("updated_desc", R.string.sort_updated_desc),
    LAST_USED_DESC("last_used_desc", R.string.sort_last_used_desc),
    ;

    companion object {
        fun fromKey(key: String?): AppSort =
            entries.firstOrNull { it.key == key } ?: NAME_ASC
    }
}

/** Sorts [apps] with pinned favorites always first, then by [sort], breaking ties by label. */
fun sortApps(apps: List<ApkSource>, sort: AppSort): List<ApkSource> {
    val byName = compareBy<ApkSource> { it.label.lowercase() }.thenBy { it.packageName }
    val body = when (sort) {
        AppSort.NAME_ASC -> byName
        AppSort.NAME_DESC -> compareByDescending<ApkSource> { it.label.lowercase() }.thenBy { it.packageName }
        AppSort.SIZE_DESC -> compareByDescending<ApkSource> { it.apkSizeBytes }.then(byName)
        AppSort.UPDATED_DESC -> compareByDescending<ApkSource> { it.lastUpdateTime }.then(byName)
        AppSort.LAST_USED_DESC -> compareByDescending<ApkSource> { it.lastUsedTime.takeIf { t -> t > 0L } ?: it.lastUpdateTime }.then(byName)
    }
    return apps.sortedWith(compareByDescending<ApkSource> { it.isPinned }.then(body))
}

/** Sorts [clones] by [sort], with pinned clones first and ties broken by label. */
fun sortClones(clones: List<CloneInfo>, sort: AppSort): List<CloneInfo> {
    val byName = compareBy<CloneInfo> { it.app.label.lowercase() }.thenBy { it.app.packageName }
    val body = when (sort) {
        AppSort.NAME_ASC -> byName
        AppSort.NAME_DESC -> compareByDescending<CloneInfo> { it.app.label.lowercase() }.thenBy { it.app.packageName }
        AppSort.SIZE_DESC -> compareByDescending<CloneInfo> { it.app.apkSizeBytes }.then(byName)
        AppSort.UPDATED_DESC -> compareByDescending<CloneInfo> { it.app.lastUpdateTime }.then(byName)
        AppSort.LAST_USED_DESC -> compareByDescending<CloneInfo> { it.app.lastUsedTime.takeIf { t -> t > 0L } ?: it.app.lastUpdateTime }.then(byName)
    }
    return clones.sortedWith(compareByDescending<CloneInfo> { it.app.isPinned }.then(body))
}
