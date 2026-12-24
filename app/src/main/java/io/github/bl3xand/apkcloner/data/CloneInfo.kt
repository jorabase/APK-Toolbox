package io.github.bl3xand.apkcloner.data

import io.github.bl3xand.apkcloner.clone.BadgeStyle
import io.github.bl3xand.apkcloner.clone.CloneRequest
import io.github.bl3xand.apkcloner.clone.build.SigningKey
import io.github.bl3xand.apkcloner.sources.core.compareVersionsNumerically
import io.github.bl3xand.apkcloner.sources.data.AppEntry

/** An installed app that was produced by this tool. */
class CloneInfo(
    val app: ApkSource,
    val originalPackage: String,
    /** Null when the app it was cloned from is no longer installed. */
    val original: ApkSource?,
    /** The key this clone is signed with; updates must use the same one. */
    val key: SigningKey,
    /** Whether its launcher icon carries the clone mark, so an update keeps it. */
    val badged: Boolean,
    /** Permissions the clone was made without; an update leaves them out again. */
    val removedPermissions: Set<String> = emptySet(),
    /** Dex patches the clone was built with; an update keeps them on again. */
    val patches: Set<String> = emptySet(),
    /** Picked identity patches the last build could not apply (no certificate to read). */
    val patchesNotApplied: Set<String> = emptySet(),
    /**
     * The tracked app this clone is installed as, when it is one that is installed as a clone of
     * itself. Its source is then what keeps the clone current, whether or not an original is
     * installed as well, and everything that rebuilds the clone goes through the source.
     */
    val tracked: AppEntry? = null,
    /** Set for this clone in the Clones tab; a clone that a source keeps current has it there. */
    private val keptAsIs: Boolean = false,
    private val ownCategories: Set<String> = emptySet(),
    val note: String = "",
) {
    /** The categories it is filed under: the tracked app's, when a source keeps it current. */
    val categories: Set<String> get() = tracked?.app?.categories?.toSet() ?: ownCategories

    /** Kept at the version it has: nothing updates it by itself, and nothing offers to. */
    val frozen: Boolean get() = tracked?.app?.updatesOff ?: keptAsIs

    /** Behind what it is made from, and meant to follow it. */
    val wantsUpdate: Boolean get() = updateAvailable && !frozen

    val updateAvailable: Boolean
        get() = if (tracked != null) {
            // At or past what the source offers is not an update; offering it would
            // downgrade the clone. Uncomparable versions keep the difference test.
            val installed = tracked.app.installedVersion
            installed != null && installed != tracked.app.latestVersion &&
                compareVersionsNumerically(installed, tracked.app.latestVersion)?.let { it < 0 } != false
        } else original != null && original.versionCode > app.versionCode

    /** The same clone as [entry] now has it: tracked by it, or by nothing. */
    fun withTracked(entry: AppEntry?) = CloneInfo(app, originalPackage, original, key, badged, removedPermissions, patches, patchesNotApplied, entry, keptAsIs, ownCategories, note)

    fun withFrozen(value: Boolean) = CloneInfo(app, originalPackage, original, key, badged, removedPermissions, patches, patchesNotApplied, tracked, value, ownCategories, note)

    fun withCategories(value: Set<String>) = CloneInfo(app, originalPackage, original, key, badged, removedPermissions, patches, patchesNotApplied, tracked, keptAsIs, value, note)

    fun withNote(value: String) = CloneInfo(app, originalPackage, original, key, badged, removedPermissions, patches, patchesNotApplied, tracked, keptAsIs, ownCategories, value.trim())

    fun withPinned(pinned: Boolean) = CloneInfo(app.withPinned(pinned), originalPackage, original, key, badged, removedPermissions, patches, patchesNotApplied, tracked, keptAsIs, ownCategories, note)

    /** Whether the clone can be built again: from its source, or from the installed original. */
    val canRebuild: Boolean get() = tracked != null || original != null

    /**
     * Re-cloning the original under this clone's package name. Both builds are signed with the
     * same key, so installing the result is an ordinary in-place update that keeps the data.
     */
    fun updateRequest(customIcon: android.graphics.Bitmap? = null, badgeStyle: BadgeStyle? = null): CloneRequest? =
        request(customIcon, badgeStyle, removedPermissions, patches)

    /**
     * Re-cloning the original under this clone's package name without [removed] instead of what it
     * was made without. Both builds are signed with the same key, so installing the result is an
     * ordinary in-place update that keeps the data.
     */
    fun permissionsRequest(removed: Set<String>, customIcon: android.graphics.Bitmap? = null, badgeStyle: BadgeStyle? = null): CloneRequest? =
        request(customIcon, badgeStyle, removed, patches)

    /**
     * Re-cloning the original under this clone's package name with [withPatches] instead of what
     * it was built with. Both builds are signed with the same key, so installing the result is an
     * ordinary in-place update that keeps the data.
     */
    fun patchesRequest(withPatches: Set<String>, customIcon: android.graphics.Bitmap? = null, badgeStyle: BadgeStyle? = null): CloneRequest? =
        request(customIcon, badgeStyle, removedPermissions, withPatches)

    /**
     * A stored style is the user's explicit choice and wins over [badged] either way - picking
     * NUMBER on an unbadged clone marks it, picking NONE on a badged one unmarks it. With no
     * stored style the old behaviour stands: a dot when badged, nothing otherwise.
     */
    private fun request(
        customIcon: android.graphics.Bitmap?,
        badgeStyle: BadgeStyle?,
        removed: Set<String>,
        withPatches: Set<String>,
    ): CloneRequest? {
        val style = badgeStyle ?: if (badged) BadgeStyle.DOT else BadgeStyle.NONE
        return original?.takeIf { tracked == null }
            ?.cloneRequest(app.packageName, app.label, style != BadgeStyle.NONE, key, removed, withPatches, customIcon, style)
    }
}