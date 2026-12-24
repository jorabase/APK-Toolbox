package io.github.bl3xand.apkcloner.analyze

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ApkAnalyzerTest {

    @Test
    fun extractsAbiFromNativeLibEntries() {
        assertEquals("arm64-v8a", ApkAnalyzer.abiFromEntryName("lib/arm64-v8a/libapp.so"))
        assertEquals("armeabi-v7a", ApkAnalyzer.abiFromEntryName("lib/armeabi-v7a/nested/libfoo.so"))
        assertEquals("x86_64", ApkAnalyzer.abiFromEntryName("lib/x86_64/libbar.so"))
    }

    @Test
    fun ignoresEntriesWithoutAbiSegment() {
        assertNull(ApkAnalyzer.abiFromEntryName("classes.dex"))
        assertNull(ApkAnalyzer.abiFromEntryName("lib/"))
        assertNull(ApkAnalyzer.abiFromEntryName("lib//libapp.so"))
        assertNull(ApkAnalyzer.abiFromEntryName("lib/arm64-v8a"))
        assertNull(ApkAnalyzer.abiFromEntryName("assets/lib/arm64-v8a/libapp.so"))
    }
}
