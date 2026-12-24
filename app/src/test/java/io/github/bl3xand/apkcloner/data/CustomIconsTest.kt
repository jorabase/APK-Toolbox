package io.github.bl3xand.apkcloner.data

import org.junit.Assert.assertEquals
import org.junit.Test

class CustomIconsTest {

    @Test
    fun sanitizesClonePackageForFileNames() {
        assertEquals("com.example.app.clone2", CustomIcons.safeName("com.example.app.clone2"))
        assertEquals(".._.._etc_passwd", CustomIcons.safeName("../../etc/passwd"))
        assertEquals("com_foo_bar", CustomIcons.safeName("com:foo/bar"))
    }

    @Test
    fun computesPowerOfTwoSampleSize() {
        assertEquals(1, CustomIcons.sampleSizeFor(512, 512, 1024))
        assertEquals(1, CustomIcons.sampleSizeFor(1024, 1024, 1024))
        assertEquals(1, CustomIcons.sampleSizeFor(2047, 1024, 1024))
        assertEquals(2, CustomIcons.sampleSizeFor(2048, 1024, 1024))
        assertEquals(4, CustomIcons.sampleSizeFor(4096, 3072, 1024))
        assertEquals(4, CustomIcons.sampleSizeFor(1000, 5000, 1024))
    }
}
