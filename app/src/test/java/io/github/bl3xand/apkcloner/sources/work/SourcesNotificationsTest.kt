package io.github.bl3xand.apkcloner.sources.work

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SourcesNotificationsTest {

    @Test
    fun safeIdOffsetIsAlwaysBoundedAndNonNegative() {
        val samples = listOf("", "com.example.app", "https://github.com/owner/repo", "polygenelubricants")
        for (sample in samples) {
            val offset = SourcesNotifications.safeIdOffset(sample, 10_000)
            assertTrue("offset=$offset for $sample", offset in 0 until 10_000)
        }
        assertEquals(
            SourcesNotifications.safeIdOffset("same-key", 500),
            SourcesNotifications.safeIdOffset("same-key", 500),
        )
        assertThrows(IllegalArgumentException::class.java) {
            SourcesNotifications.safeIdOffset("x", 0)
        }
    }
}
