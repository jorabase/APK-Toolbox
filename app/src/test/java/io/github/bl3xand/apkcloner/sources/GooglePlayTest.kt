package io.github.bl3xand.apkcloner.sources

import io.github.bl3xand.apkcloner.sources.source.GooglePlay
import io.github.bl3xand.apkcloner.sources.source.playVersionFromPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GooglePlayTest {

    @Test
    fun versionFromEmbeddedData() {
        val html = """<script>AF_initDataCallback({key: 'ds:5', hash: '2', data:[[[["0.8.1"]],[[[36]],[[[24,"Android 7.0"]]]]]]});</script>"""
        assertEquals("0.8.1", playVersionFromPage(html))
    }

    @Test
    fun variesWithDeviceHasNoVersion() {
        val html = """<script>AF_initDataCallback({key: 'ds:5', data:[[[["Varies with device"]],[[[36]]]]]});</script>"""
        assertNull(playVersionFromPage(html))
    }

    @Test
    fun versionFromSoftwareVersionFallback() {
        val html = """<script type="application/ld+json">{"softwareVersion":"2.11.0"}</script>"""
        assertEquals("2.11.0", playVersionFromPage(html))
    }

    @Test
    fun noVersionAnywhere() {
        assertNull(playVersionFromPage("<html><body>nothing</body></html>"))
    }

    @Test
    fun standardizesDetailsUrl() {
        val source = GooglePlay()
        assertEquals(
            "https://play.google.com/store/apps/details?id=com.example.app",
            source.sourceSpecificStandardizeURL(
                "https://play.google.com/store/apps/details?id=com.example.app&hl=bn&pcampaignid=x",
            ),
        )
        assertEquals(
            "com.example.app",
            source.tryInferringAppId(
                "https://play.google.com/store/apps/details?id=com.example.app", emptyMap(),
            ),
        )
    }
}
