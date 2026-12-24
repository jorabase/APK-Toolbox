package io.github.bl3xand.apkcloner.data

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import io.github.bl3xand.apkcloner.BuildConfig
import io.github.bl3xand.apkcloner.clone.BadgeStyle
import io.github.bl3xand.apkcloner.clone.CloneRequest
import io.github.bl3xand.apkcloner.clone.dex.PatchIds
import java.io.File
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject

/**
 * One clone as a small JSON file: everything needed to make the same clone again from the
 * installed original - its package names, name, removed permissions, patches, icon mark
 * style and custom icon picture.
 *
 * What is NOT in it, on purpose: the clone's app data and login. Android keeps another
 * app's private data unreadable without root, so no honest backup can carry it; restoring
 * makes a fresh clone that has to be signed in again. The signing key is not in it either,
 * so on a phone without the key that signed the clone, the restored clone is a new install
 * rather than an update that keeps data.
 */
object CloneBackup {

    private const val FORMAT_VERSION = 1

    /** A custom icon is at most a 1024px PNG; anything far bigger is not one of ours. */
    private const val MAX_ICON_BYTES = 4 * 1024 * 1024
    private const val MAX_NOTE_LENGTH = 1000

    /** A validated backup, ready to recreate; nothing has been applied yet. */
    class Parsed(
        val originalPackage: String,
        val clonePackage: String,
        val label: String,
        val removedPermissions: Set<String>,
        val patches: Set<String>,
        val badged: Boolean,
        /** The stored mark style, or null when the clone never had one chosen. */
        val iconStyle: BadgeStyle?,
        /** The custom icon picture as PNG bytes, or null when the clone has none. */
        val customIconPng: ByteArray?,
        val versionName: String?,
        val versionCode: Long,
        val note: String = "",
    ) {
        /** The mark the restored clone is built with: the stored style, else the old default. */
        val effectiveStyle: BadgeStyle
            get() = iconStyle ?: if (badged) BadgeStyle.DOT else BadgeStyle.NONE
    }

    /**
     * The backup of [clone] as JSON text. For a clone a source keeps current, the tracked
     * app's permissions and patches are what it is made with, so those are what is saved -
     * the same choice the clone page shows.
     */
    fun build(context: Context, clone: CloneInfo): String {
        val tracked = clone.tracked?.app
        val iconFile = File(File(context.filesDir, "custom-icons"), "${safe(clone.app.packageName)}.png")
        return JSONObject().apply {
            put("formatVersion", FORMAT_VERSION)
            put("exportedAt", Instant.now().toString())
            put("appVersion", BuildConfig.VERSION_NAME)
            put("originalPackage", clone.originalPackage)
            put("clonePackage", clone.app.packageName)
            put("label", clone.app.label)
            put("removedPermissions", JSONArray((tracked?.cloneRemovedPermissions ?: clone.removedPermissions).sorted()))
            put("patches", JSONArray((tracked?.clonePatches ?: clone.patches).sorted()))
            put("badged", clone.badged)
            IconStyles.load(context, clone.app.packageName)?.let { put("iconStyle", it.name) }
            if (iconFile.isFile && iconFile.length() in 1..MAX_ICON_BYTES) {
                put("customIconPngBase64", Base64.encodeToString(iconFile.readBytes(), Base64.NO_WRAP))
            }
            clone.app.versionName?.let { put("versionName", it) }
            put("versionCode", clone.app.versionCode)
            clone.note.trim().takeIf { it.isNotEmpty() }?.let { put("note", it) }
        }.toString(2)
    }

    /**
     * Parses and fully validates [text] before anything is applied, so a bad file changes
     * nothing. Throws with a readable reason when the file is not a clone backup.
     */
    fun parse(text: String): Parsed {
        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw IllegalArgumentException("Not a clone backup file (invalid JSON)")
        }
        val version = root.opt("formatVersion") as? Number
            ?: throw IllegalArgumentException("Not a clone backup file")
        if (version.toDouble() != version.toInt().toDouble() || version.toInt() < 1) {
            throw IllegalArgumentException("Not a clone backup file")
        }
        if (version.toInt() > FORMAT_VERSION) {
            throw IllegalArgumentException(
                "Clone backup v${version.toInt()} is newer than this app supports (v$FORMAT_VERSION)",
            )
        }
        val originalPackage = packageField(root, "originalPackage")
        val clonePackage = packageField(root, "clonePackage")
        if (clonePackage == originalPackage) {
            throw IllegalArgumentException("Clone backup names the original as its own clone")
        }
        val label = root.opt("label") as? String
            ?: throw IllegalArgumentException("Clone backup has no clone name")
        if (label.isBlank() || label.length > 200) {
            throw IllegalArgumentException("Clone backup clone name is unusable")
        }
        val removedPermissions = stringSet(root, "removedPermissions")
        for (permission in removedPermissions) {
            // A permission name, like android.permission.CAMERA; anything else is not one.
            if (!CloneRequest.PACKAGE_NAME.matches(permission)) {
                throw IllegalArgumentException("Clone backup lists a bad permission: $permission")
            }
        }
        val patches = stringSet(root, "patches")
        for (patch in patches) {
            if (patch !in PatchIds.ALL) {
                throw IllegalArgumentException("Clone backup lists an unknown patch: $patch")
            }
        }
        val badged = when (val value = root.opt("badged")) {
            null, JSONObject.NULL -> false
            is Boolean -> value
            else -> throw IllegalArgumentException("Clone backup badged flag is unreadable")
        }
        val iconStyle = when (val value = root.opt("iconStyle")) {
            null, JSONObject.NULL -> null
            is String -> BadgeStyle.of(value)
                ?: throw IllegalArgumentException("Unknown icon style in clone backup: $value")
            else -> throw IllegalArgumentException("Clone backup icon style is unreadable")
        }
        val customIconPng = when (val value = root.opt("customIconPngBase64")) {
            null, JSONObject.NULL -> null
            is String -> {
                if (value.isBlank()) {
                    throw IllegalArgumentException("Custom icon picture in clone backup is damaged")
                }
                val bytes = try {
                    Base64.decode(value, Base64.DEFAULT)
                } catch (e: Exception) {
                    throw IllegalArgumentException("Custom icon picture in clone backup is damaged")
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                if (bytes == null || bytes.isEmpty() || bytes.size > MAX_ICON_BYTES) {
                    throw IllegalArgumentException("Custom icon picture in clone backup is damaged")
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    throw IllegalArgumentException("Custom icon picture in clone backup is damaged")
                }
                bytes
            }
            else -> throw IllegalArgumentException("Clone backup custom icon is unreadable")
        }
        val versionName = when (val value = root.opt("versionName")) {
            null, JSONObject.NULL -> null
            is String -> value.takeIf { it.isNotBlank() }
            else -> throw IllegalArgumentException("Clone backup version is unreadable")
        }
        val versionCode = when (val value = root.opt("versionCode")) {
            null, JSONObject.NULL -> 0L
            is Number -> value.toLong()
            else -> throw IllegalArgumentException("Clone backup version is unreadable")
        }
        if (versionCode < 0) throw IllegalArgumentException("Clone backup version is unreadable")
        val note = when (val value = root.opt("note")) {
            null, JSONObject.NULL -> ""
            is String -> {
                if (value.length > MAX_NOTE_LENGTH) {
                    throw IllegalArgumentException("Clone backup note is too long (max $MAX_NOTE_LENGTH chars)")
                }
                value.trim()
            }
            else -> throw IllegalArgumentException("Clone backup note is unreadable")
        }
        return Parsed(
            originalPackage, clonePackage, label, removedPermissions, patches,
            badged, iconStyle, customIconPng, versionName, versionCode, note,
        )
    }

    /**
     * Keeps the restored clone's icon picture and mark style where every rebuild looks for
     * them, before the clone is built - so the first build already carries them, and later
     * updates keep them. A backup with no picture or style leaves nothing stale behind.
     */
    fun saveIcon(context: Context, parsed: Parsed) {
        val bytes = parsed.customIconPng
        if (bytes != null) {
            CustomIcons.saveBytes(context, parsed.clonePackage, bytes)
        } else {
            CustomIcons.delete(context, parsed.clonePackage)
        }
        IconStyles.save(context, parsed.clonePackage, parsed.effectiveStyle)
    }

    private fun packageField(root: JSONObject, name: String): String {
        val value = root.opt(name) as? String
            ?: throw IllegalArgumentException("Clone backup has no $name")
        if (!CloneRequest.PACKAGE_NAME.matches(value)) {
            throw IllegalArgumentException("Clone backup $name is not a package name: $value")
        }
        return value
    }

    private fun stringSet(root: JSONObject, name: String): Set<String> {
        val array = when (val value = root.opt(name)) {
            null, JSONObject.NULL -> return emptySet()
            is JSONArray -> value
            else -> throw IllegalArgumentException("Clone backup $name is unreadable")
        }
        val result = LinkedHashSet<String>()
        for (index in 0 until array.length()) {
            val entry = array.opt(index) as? String
                ?: throw IllegalArgumentException("Clone backup $name is unreadable")
            result += entry
        }
        return result
    }

    /** The file-name form [CustomIcons] and [IconStyles] keep a clone's picture under. */
    private fun safe(clonePackage: String): String =
        clonePackage.replace(Regex("[^A-Za-z0-9._-]"), "_")
}
