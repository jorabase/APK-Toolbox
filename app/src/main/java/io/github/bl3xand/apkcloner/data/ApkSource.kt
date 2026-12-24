package io.github.bl3xand.apkcloner.data

import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import io.github.bl3xand.apkcloner.clone.BadgeStyle
import io.github.bl3xand.apkcloner.clone.CloneRequest
import io.github.bl3xand.apkcloner.clone.build.SigningKey
import java.io.File

/** Something that can be cloned: an installed app, or an APK file picked by the user. */
class ApkSource(
    val packageName: String,
    val label: String,
    val versionName: String?,
    val versionCode: Long,
    /** Base APK first, followed by any splits. */
    val apkPaths: List<String>,
    val isSystem: Boolean,
    val appInfo: ApplicationInfo,
    /**
     * Where the installed app came from, in a word or two: the source it is tracked from, or the
     * store or app that installed it. Null for a file that is not installed.
     */
    val origin: String? = null,
    val apkSizeBytes: Long = 0L,
    val lastUpdateTime: Long = 0L,
    val lastUsedTime: Long = 0L,
    val isPinned: Boolean = false,
) {
    fun withPinned(pinned: Boolean) = ApkSource(
        packageName, label, versionName, versionCode, apkPaths, isSystem, appInfo, origin,
        apkSizeBytes, lastUpdateTime, lastUsedTime, pinned,
    )
    fun cloneRequest(
        newPackage: String,
        newLabel: String,
        badgeIcon: Boolean,
        key: SigningKey? = null,
        removedPermissions: Set<String> = emptySet(),
        patches: Set<String> = emptySet(),
        customIcon: Bitmap? = null,
        badgeStyle: BadgeStyle = BadgeStyle.DOT,
    ) = CloneRequest(
        apks = apkPaths.map(::File),
        newPackage = newPackage,
        newLabel = newLabel.takeIf { it != label },
        key = key,
        badgeIconOf = appInfo.takeIf { customIcon != null || (badgeIcon && badgeStyle != BadgeStyle.NONE) },
        customIcon = customIcon,
        badgeStyle = badgeStyle,
        removedPermissions = removedPermissions,
        patches = patches,
    )
}
