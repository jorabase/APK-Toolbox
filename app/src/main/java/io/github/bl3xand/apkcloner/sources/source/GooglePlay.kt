package io.github.bl3xand.apkcloner.sources.source

import io.github.bl3xand.apkcloner.sources.core.InvalidUrlError
import io.github.bl3xand.apkcloner.sources.core.NoVersionError
import io.github.bl3xand.apkcloner.sources.core.Tr
import io.github.bl3xand.apkcloner.sources.core.Url
import io.github.bl3xand.apkcloner.sources.core.rethrowOrWrap
import io.github.bl3xand.apkcloner.sources.model.ApkDetails
import io.github.bl3xand.apkcloner.sources.model.AppNames
import io.github.bl3xand.apkcloner.sources.net.Http
import org.jsoup.Jsoup

/**
 * Google Play Store, track-only: Play does not offer APK downloads to third-party apps
 * (downloading needs a Google account session), so this source reports the version Play
 * shows and the update itself is installed from Play or another source carrying the app.
 * The version is read from the public store page, whose embedded data carries it.
 */
class GooglePlay : AppSource("GooglePlay") {
    override val shortName: String get() = "Play Store"
    override val supportedNote: String get() = Tr.get("playStoreNote")

    init {
        fixedName = "Google Play Store"
        hosts = listOf("play.google.com")
        enforceTrackOnly = true
        inferAppIdEvenWhenTrackOnly = true
        inferAppIdFromUrlPath = false
        allowOverride = false
        naiveStandardVersionDetection = true
        changeLogIfAnyIsMarkDown = false
    }

    override fun getRequestHeaders(
        additionalSettings: Map<String, Any?>,
        url: String,
        forAPKDownload: Boolean,
    ): Map<String, String> = mapOf(
        // The public page only embeds its data for a browser-like request, in English so
        // the version text ("Varies with device") reads the same everywhere.
        "User-Agent" to "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36",
        "Accept-Language" to "en-US,en;q=0.9",
    )

    override fun sourceSpecificStandardizeURL(url: String, forSelection: Boolean): String {
        val packageName = packageFromUrl(url) ?: throw InvalidUrlError(name).also { it.url = url }
        return "$DETAILS_URL$packageName"
    }

    override fun tryInferringAppId(standardUrl: String, additionalSettings: Map<String, Any?>): String? =
        packageFromUrl(standardUrl)

    override fun getLatestAPKDetails(standardUrl: String, additionalSettings: Map<String, Any?>): ApkDetails = try {
        val packageName = packageFromUrl(standardUrl) ?: throw InvalidUrlError(name)
        val res = sourceRequest("$standardUrl&hl=en&gl=US", additionalSettings)
        if (res.statusCode != 200) throw Http.errorFor(res)
        val version = playVersionFromPage(res.body) ?: throw NoVersionError()
        val doc = Jsoup.parse(res.body)
        val title = doc.selectFirst("meta[property=og:title]")?.attr("content")
            ?.substringBefore(" - Apps on Google Play")?.trim()?.ifEmpty { null }
        ApkDetails(
            version,
            // Track-only: no file to download here, by design (see class note).
            emptyList(),
            AppNames(shortName, title ?: packageName),
            releaseUrl = standardUrl,
        )
    } catch (e: Throwable) {
        rethrowOrWrap(e)
    }

    private fun packageFromUrl(url: String): String? {
        val uri = Url.tryParse(url) ?: return null
        if (uri.host != "play.google.com" && uri.host != "www.play.google.com") return null
        val id = uri.queryParameters["id"]?.trim()?.ifEmpty { null } ?: return null
        return id.takeIf { PACKAGE_NAME.matches(it) }
    }

    companion object {
        private const val DETAILS_URL = "https://play.google.com/store/apps/details?id="
        private val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
    }
}

/**
 * The version a Play store page shows, or null when the page does not say one
 * ("Varies with device" for multi-APK apps, or a layout this does not know).
 *
 * The page embeds its data in AF_initDataCallback blobs; the about section carries the
 * version as `[[["1.2.3"]],[[[36]],[[[24,...` - version, then target/minimum SDK. Older
 * pages carried schema.org "softwareVersion" instead. Both are tried, newest first.
 */
fun playVersionFromPage(html: String): String? {
    val blobs = AF_BLOB.findAll(html).map { it.value }.toList().ifEmpty { listOf(html) }
    for (blob in blobs) {
        val match = ABOUT_VERSION.find(blob) ?: continue
        val version = match.groupValues[1].trim()
        if (version.contains("varies", ignoreCase = true)) return null
        if (version.any { it.isDigit() }) return version
    }
    val ld = SOFTWARE_VERSION.find(html)?.groupValues?.get(1)?.trim() ?: return null
    if (ld.contains("varies", ignoreCase = true)) return null
    return ld.takeIf { it.any { ch -> ch.isDigit() } }
}

private val AF_BLOB = Regex("AF_initDataCallback\\(\\{key: 'ds:\\d+'[\\s\\S]*?</script>")
private val ABOUT_VERSION = Regex("\\[\\[\\[\"([^\"]+)\"\\]\\],\\[\\[\\[\\d+\\]\\]")
private val SOFTWARE_VERSION = Regex("\"softwareVersion\"\\s*:\\s*\"([^\"]+)\"")
