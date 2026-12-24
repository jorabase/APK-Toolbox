package io.github.bl3xand.apkcloner.analyze

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import io.github.bl3xand.apkcloner.compat.SIGNERS_FLAG
import io.github.bl3xand.apkcloner.compat.currentSigners
import io.github.bl3xand.apkcloner.compat.packageInfoOrNull
import io.github.bl3xand.apkcloner.compat.versionCodeLong
import io.github.bl3xand.apkcloner.sources.core.CertHashes
import java.io.ByteArrayInputStream
import java.io.File
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/** One permission an APK asks for; [dangerous] ones can reach private data or hardware. */
class AnalyzedPermission(val name: String, val dangerous: Boolean)

/** Everything the analyzer sheet shows about an app, installed or still a file. */
class ApkAnalysis(
    val label: String,
    val packageName: String?,
    val versionName: String?,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    /** Total bytes of the APK file(s) the app is made of. */
    val sizeBytes: Long,
    /** The APK files it is made of, base first: name and size of each. */
    val parts: List<Pair<String, Long>>,
    val permissions: List<AnalyzedPermission>,
    /** Who signed it, as the certificate names them; null when unsigned or unreadable. */
    val signer: String?,
    /** SHA-256 of the signing certificate, colon-separated hex; null like [signer]. */
    val certSha256: String?,
    /** Processor types native code is included for; empty for a pure managed-code app. */
    val abis: List<String>,
    val features: List<String>,
    /** For the icon; its sourceDir points at a real APK file. */
    val appInfo: ApplicationInfo?,
    /** The installed package, when this is one, so its settings page can be opened. */
    val installedPackage: String?,
    /** Temporary extracted base APK for a bundle preview; deleted when the sheet closes. */
    val tempPreview: File? = null,
    /** Component counts from the manifest: activities, services, receivers, providers. */
    val componentCounts: List<Int> = emptyList(),
)

/**
 * Reads what an APK says about itself without installing it: the system parses the manifest,
 * the archive itself is listed for its parts and native libraries.
 */
object ApkAnalyzer {

    private const val FLAGS = PackageManager.GET_PERMISSIONS or PackageManager.GET_CONFIGURATIONS or
        PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or
        PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS

    fun installed(context: Context, packageName: String): ApkAnalysis {
        val info = context.packageManager.packageInfoOrNull(packageName, FLAGS or SIGNERS_FLAG)
            ?: error("Package not found: $packageName")
        val app = info.applicationInfo ?: error("No application info for $packageName")
        val paths = listOfNotNull(app.sourceDir) + app.splitSourceDirs.orEmpty()
        val parts = paths.mapIndexed { index, path ->
            val file = File(path)
            (if (index == 0) "base.apk" else file.name) to file.length()
        }
        return describe(context, info, app, parts, paths.map(::File), installedPackage = packageName)
    }

    /**
     * A picked file: a plain APK, or a bundle (.apks/.xapk/.apkm/.zip) holding several, in
     * which case the base inside it is what is described and every APK in it is listed.
     */
    fun file(context: Context, file: File, displayName: String): ApkAnalysis {
        val inside = runCatching {
            ZipFile(file).use { zip ->
                zip.entries().asSequence()
                    .filter { !it.isDirectory && it.name.endsWith(".apk", ignoreCase = true) }
                    .map { it.name to it.size.coerceAtLeast(0L) }
                    .toList()
            }
        }.getOrDefault(emptyList())
        // A plain APK is a zip too, but holds no .apk entries; a bundle holds at least one.
        if (inside.isEmpty()) return singleFile(context, file, displayName, listOf(displayName to file.length()))

        val baseName = inside.firstOrNull { it.first.substringAfterLast('/') == "base.apk" }?.first
            ?: inside.filterNot {
                val name = it.first.substringAfterLast('/')
                name.startsWith("config") || name.startsWith("split")
            }.ifEmpty { inside }.maxBy { it.second }.first
        val previewDir = file.parentFile ?: context.cacheDir
        previewDir.mkdirs()
        val preview = File.createTempFile("analyze-base-", ".apk", previewDir)
        var succeeded = false
        try {
            val bundleAbis = sortedSetOf<String>()
            ZipFile(file).use { zip ->
                val baseEntry = zip.getEntry(baseName) ?: error("Missing base APK in bundle: $displayName")
                zip.getInputStream(baseEntry).use { input ->
                    preview.outputStream().use { input.copyTo(it, 1 shl 16) }
                }
                for ((entryName, _) in inside) {
                    runCatching {
                        val entry = zip.getEntry(entryName) ?: return@runCatching
                        zip.getInputStream(entry).use { raw ->
                            ZipInputStream(raw).use { inner ->
                                while (true) {
                                    val nested = inner.nextEntry ?: break
                                    abiFromEntryName(nested.name)?.let { bundleAbis += it }
                                    inner.closeEntry()
                                }
                            }
                        }
                    }
                }
            }
            val parts = inside.sortedByDescending { it.first == baseName }
                .map { it.first.substringAfterLast('/') to it.second }
            val result = singleFile(
                context, preview, displayName, parts,
                sizeBytes = file.length(), abisOverride = bundleAbis.toList(), tempPreview = preview,
            )
            succeeded = true
            return result
        } finally {
            if (!succeeded) preview.delete()
        }
    }

    private fun singleFile(
        context: Context,
        apk: File,
        displayName: String,
        parts: List<Pair<String, Long>>,
        sizeBytes: Long = apk.length(),
        abisOverride: List<String>? = null,
        tempPreview: File? = null,
    ): ApkAnalysis {
        val info = context.packageManager.getPackageArchiveInfo(apk.path, FLAGS or SIGNERS_FLAG)
            ?: error("Not a readable APK: $displayName")
        val app = info.applicationInfo?.apply {
            // Not filled in for archives; without them the label and icon cannot be resolved.
            sourceDir = apk.path
            publicSourceDir = apk.path
        }
        return describe(
            context, info, app, parts, listOf(apk), installedPackage = null,
            sizeBytes = sizeBytes, abisOverride = abisOverride, tempPreview = tempPreview,
        )
    }

    private fun describe(
        context: Context,
        info: PackageInfo,
        app: ApplicationInfo?,
        parts: List<Pair<String, Long>>,
        apkFiles: List<File>,
        installedPackage: String?,
        sizeBytes: Long = parts.sumOf { it.second },
        abisOverride: List<String>? = null,
        tempPreview: File? = null,
    ): ApkAnalysis {
        val packageManager = context.packageManager
        val permissions = info.requestedPermissions.orEmpty().map { name ->
            val level = runCatching { packageManager.getPermissionInfo(name, 0).protectionLevel }.getOrNull()
            AnalyzedPermission(
                name,
                dangerous = level != null &&
                    level and PermissionInfo.PROTECTION_MASK_BASE == PermissionInfo.PROTECTION_DANGEROUS,
            )
        }.sortedWith(compareByDescending<AnalyzedPermission> { it.dangerous }.thenBy { it.name })
        val certificate = info.currentSigners.firstOrNull()?.toByteArray()
        val signer = certificate?.let { bytes ->
            runCatching {
                val parsed = CertificateFactory.getInstance("X.509")
                    .generateCertificate(ByteArrayInputStream(bytes)) as X509Certificate
                parsed.subjectX500Principal.name
            }.getOrNull()
        }
        return ApkAnalysis(
            label = app?.loadLabel(packageManager)?.toString() ?: info.packageName.orEmpty(),
            packageName = info.packageName,
            versionName = info.versionName,
            versionCode = info.versionCodeLong,
            minSdk = app?.minSdkVersion ?: 0,
            targetSdk = app?.targetSdkVersion ?: 0,
            sizeBytes = sizeBytes,
            parts = parts,
            permissions = permissions,
            signer = signer,
            certSha256 = certificate?.let(CertHashes::format),
            abis = abisOverride ?: abisOf(apkFiles),
            features = info.reqFeatures.orEmpty().mapNotNull { it.name }.sorted(),
            appInfo = app,
            installedPackage = installedPackage,
            tempPreview = tempPreview,
            componentCounts = listOf(
                info.activities?.size ?: 0,
                info.services?.size ?: 0,
                info.receivers?.size ?: 0,
                info.providers?.size ?: 0,
            ),
        )
    }

    /** Extracts `<abi>` from a `lib/<abi>/...` entry path, or null otherwise. */
    internal fun abiFromEntryName(entryName: String): String? {
        val parts = entryName.split('/')
        return if (parts.size >= 3 && parts[0] == "lib" && parts[1].isNotEmpty()) parts[1] else null
    }

    /** The `lib/<abi>/` folders across the APKs; a split for one processor names it there too. */
    private fun abisOf(apkFiles: List<File>): List<String> {
        val abis = sortedSetOf<String>()
        for (apk in apkFiles) {
            runCatching {
                ZipFile(apk).use { zip ->
                    for (entry in zip.entries()) {
                        abiFromEntryName(entry.name)?.let { abis += it }
                    }
                }
            }
        }
        return abis.toList()
    }
}
