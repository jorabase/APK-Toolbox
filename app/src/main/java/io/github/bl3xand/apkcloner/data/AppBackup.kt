package io.github.bl3xand.apkcloner.data

import android.content.Context
import android.util.Base64
import io.github.bl3xand.apkcloner.BuildConfig
import io.github.bl3xand.apkcloner.clone.BadgeStyle
import io.github.bl3xand.apkcloner.clone.build.SigningKeys
import io.github.bl3xand.apkcloner.log.AppLog
import io.github.bl3xand.apkcloner.sources.data.SourcesRepository
import io.github.bl3xand.apkcloner.sources.model.JsonValues
import io.github.bl3xand.apkcloner.sources.model.appFromStoredJson
import java.io.File
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject

/**
 * One-file backup of everything the user set up: tracked Sources entries (with their
 * settings, clone target and frozen state), Sources settings, app settings, clone icon
 * styles and custom icon pictures, and the NAME of the signing key in use.
 *
 * Never backed up: signing key material or passwords, per-source credentials/tokens
 * (the Sources export is generated with credentials stripped), Telegram sessions.
 * Restoring on a new phone therefore keeps the setup, but clones signed with a custom
 * key still need that key imported separately to be updated in place.
 */
object AppBackup {

    private const val BACKUP_VERSION = 1
    private const val MAX_ICON_BYTES = 4 * 1024 * 1024

    /** A validated backup, ready to apply; counts are for telling the user what is in it. */
    class Parsed(
        val root: JSONObject,
        val trackedApps: Int,
        val iconStyles: Int,
        val customIcons: Int,
    )

    fun build(context: Context): String {
        val repo = SourcesRepository.get(context)
        // exportSettings=1: settings included, credentials stripped (see SourcesBackup).
        val sources = repo.backup.generateExportJson(overrideExportSettings = 1)
        val appSettings = JSONObject()
        for ((key, value) in context.getSharedPreferences("settings", Context.MODE_PRIVATE).all) {
            appSettings.put(key, if (value is Set<*>) JSONArray(value) else value)
        }
        val styles = JSONObject()
        File(context.filesDir, "icon-styles").listFiles()?.forEach { file ->
            if (file.name.endsWith(".txt")) {
                styles.put(file.name.removeSuffix(".txt"), file.readText().trim())
            }
        }
        val icons = JSONObject()
        File(context.filesDir, "custom-icons").listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(".png") && file.length() in 1..MAX_ICON_BYTES) {
                icons.put(
                    file.name.removeSuffix(".png"),
                    Base64.encodeToString(file.readBytes(), Base64.NO_WRAP),
                )
            }
        }
        val designs = JSONObject()
        File(context.filesDir, "icon-designs").listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(".json") && file.length() in 1..65536) {
                designs.put(file.name.removeSuffix(".json"), file.readText())
            }
        }
        val keyName = SigningKeys.get(context).custom?.certificate?.subjectX500Principal?.name ?: "bundled"
        return JSONObject().apply {
            put("backupVersion", BACKUP_VERSION)
            put("exportedAt", Instant.now().toString())
            put("appVersion", BuildConfig.VERSION_NAME)
            put("sources", sources)
            put("appSettings", appSettings)
            put("iconStyles", styles)
            put("customIcons", icons)
            put("iconDesigns", designs)
            // Name only, so the user knows which key the clones expect; never the key itself.
            put("signingKeyName", keyName)
        }.toString(2)
    }

    /**
     * Parses and fully validates [text] before anything is applied, so a bad file
     * changes nothing. Throws with a readable reason when the file is not a backup.
     */
    fun parse(text: String): Parsed {
        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw IllegalArgumentException("Not a backup file (invalid JSON)")
        }
        val versionRaw = root.opt("backupVersion") as? Number
            ?: throw IllegalArgumentException("Not an APK Toolbox Max backup file")
        val version = versionRaw.toInt()
        if (version < 1 || versionRaw.toDouble() != version.toDouble()) {
            throw IllegalArgumentException("Not an APK Toolbox Max backup file")
        }
        if (version > BACKUP_VERSION) {
            throw IllegalArgumentException("Backup v$version is newer than this app supports (v$BACKUP_VERSION)")
        }
        val sources = root.optJSONObject("sources")
            ?: throw IllegalArgumentException("Backup has no Sources list")
        val apps = sources.optJSONArray("apps") ?: JSONArray()
        // Every tracked entry must decode now, not halfway through applying.
        val decoded = JsonValues.parse(sources.toString()) as? Map<*, *>
            ?: throw IllegalArgumentException("Backup Sources list is unreadable")
        val appMaps = decoded["apps"] as? List<*> ?: emptyList<Any?>()
        for (entry in appMaps) {
            @Suppress("UNCHECKED_CAST")
            val map = entry as? Map<String, Any?>
                ?: throw IllegalArgumentException("Backup Sources list contains an invalid entry")
            appFromStoredJson(map)
        }
        if (root.has("iconStyles") && root.optJSONObject("iconStyles") == null && !root.isNull("iconStyles")) {
            throw IllegalArgumentException("Backup icon styles are unreadable")
        }
        val styles = root.optJSONObject("iconStyles") ?: JSONObject()
        for (key in styles.keys()) {
            val styleName = styles.opt(key) as? String
                ?: throw IllegalArgumentException("Backup icon style is unreadable: $key")
            if (BadgeStyle.of(styleName) == null) {
                throw IllegalArgumentException("Unknown icon style in backup: $styleName")
            }
        }
        if (root.has("customIcons") && root.optJSONObject("customIcons") == null && !root.isNull("customIcons")) {
            throw IllegalArgumentException("Backup custom icons are unreadable")
        }
        val icons = root.optJSONObject("customIcons") ?: JSONObject()
        for (key in icons.keys()) {
            val encoded = icons.opt(key) as? String
                ?: throw IllegalArgumentException("Custom icon picture in backup is unreadable")
            val bytes = try {
                Base64.decode(encoded, Base64.DEFAULT)
            } catch (e: Exception) {
                throw IllegalArgumentException("Custom icon picture in backup is damaged")
            }
            if (bytes.isEmpty() || bytes.size > MAX_ICON_BYTES) {
                throw IllegalArgumentException("Custom icon picture in backup is damaged")
            }
        }
        if (root.has("iconDesigns") && root.optJSONObject("iconDesigns") == null && !root.isNull("iconDesigns")) {
            throw IllegalArgumentException("Backup icon designs are unreadable")
        }
        val designs = root.optJSONObject("iconDesigns") ?: JSONObject()
        for (key in designs.keys()) {
            val raw = designs.opt(key) as? String
                ?: throw IllegalArgumentException("Icon design in backup is unreadable")
            if (IconDesign.fromJson(raw) == null) {
                throw IllegalArgumentException("Icon design in backup is damaged")
            }
        }
        if (root.optJSONObject("appSettings") == null && root.has("appSettings")) {
            throw IllegalArgumentException("Backup app settings are unreadable")
        }
        return Parsed(root, apps.length(), styles.length(), icons.length())
    }

    /**
     * Applies a validated backup. [replace] clears the current tracked list, app
     * settings and icon files first; otherwise entries merge by id/package.
     * Returns a one-line summary of what came back.
     */
    fun apply(context: Context, parsed: Parsed, replace: Boolean): String {
        val root = parsed.root
        // Decode every icon and validate style names before mutating any state on disk.
        val styles = root.optJSONObject("iconStyles") ?: JSONObject()
        val decodedStyles = styles.keys().asSequence().map { key ->
            val style = BadgeStyle.of(styles.opt(key) as? String)
                ?: throw IllegalArgumentException("Unknown icon style in backup: $key")
            key to style
        }.toList()
        val designs = root.optJSONObject("iconDesigns") ?: JSONObject()
        val decodedDesigns = designs.keys().asSequence().map { key ->
            val design = IconDesign.fromJson(designs.opt(key) as? String)
                ?: throw IllegalArgumentException("Icon design in backup is damaged")
            key to design
        }.toList()
        val icons = root.optJSONObject("customIcons") ?: JSONObject()
        val decodedIcons = icons.keys().asSequence().map { key ->
            val encoded = icons.opt(key) as? String
                ?: throw IllegalArgumentException("Custom icon picture in backup is unreadable")
            key to Base64.decode(encoded, Base64.DEFAULT)
        }.toList()

        val repo = SourcesRepository.get(context)
        val previousIds = if (replace) repo.all().map { it.app.id }.toSet() else emptySet()
        val (imported, _) = repo.backup.importJson(root.getJSONObject("sources").toString())
        if (replace) {
            val importedIds = imported.map { it.id }.toSet()
            val stale = previousIds - importedIds
            if (stale.isNotEmpty()) repo.removeApps(stale.toList())
        }

        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val editor = prefs.edit()
        if (replace) editor.clear()
        val appSettings = root.optJSONObject("appSettings")
        if (appSettings != null) {
            for (key in appSettings.keys()) {
                when (val value = appSettings.get(key)) {
                    is Boolean -> editor.putBoolean(key, value)
                    is Int -> editor.putInt(key, value)
                    is Long -> editor.putLong(key, value)
                    is Double -> editor.putFloat(key, value.toFloat())
                    is JSONArray -> editor.putStringSet(
                        key,
                        (0 until value.length()).map { value.optString(it) }.toSet(),
                    )
                    is String -> editor.putString(key, value)
                }
            }
        }
        editor.apply()

        val stylesDir = File(context.filesDir, "icon-styles")
        val iconsDir = File(context.filesDir, "custom-icons")
        val designsDir = File(context.filesDir, "icon-designs")
        if (replace) {
            stylesDir.deleteRecursively()
            iconsDir.deleteRecursively()
            designsDir.deleteRecursively()
        }
        stylesDir.mkdirs()
        iconsDir.mkdirs()
        for ((key, style) in decodedStyles) {
            IconStyles.save(context, key, style)
        }
        for ((key, bytes) in decodedIcons) {
            CustomIcons.saveBytes(context, key, bytes)
        }
        for ((key, design) in decodedDesigns) {
            IconDesigns.save(context, key, design)
        }
        AppLog.info(
            "Backup restored (${if (replace) "replace" else "merge"}): ${imported.size} tracked, " +
                "${parsed.iconStyles} icon styles, ${parsed.customIcons} custom icons",
        )
        return "${imported.size} tracked · ${parsed.iconStyles} icon styles · ${parsed.customIcons} custom icons"
    }
}
