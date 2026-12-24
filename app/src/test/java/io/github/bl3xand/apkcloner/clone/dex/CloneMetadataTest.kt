package io.github.bl3xand.apkcloner.clone.dex

import org.junit.Assert.assertEquals
import org.junit.Test

class CloneMetadataTest {

    @Test
    fun patchesNotAppliedHandlesNullCompletePartialAndExtra() {
        assertEquals(emptySet<String>(), CloneMetadata("com.a", true, patches = setOf("p1", "p2"), patchesApplied = null).patchesNotApplied)
        assertEquals(emptySet<String>(), CloneMetadata("com.a", true, patches = setOf("p1"), patchesApplied = setOf("p1")).patchesNotApplied)
        assertEquals(setOf("p2"), CloneMetadata("com.a", true, patches = setOf("p1", "p2"), patchesApplied = setOf("p1")).patchesNotApplied)
        assertEquals(emptySet<String>(), CloneMetadata("com.a", true, patches = setOf("p1"), patchesApplied = setOf("p1", "p3")).patchesNotApplied)
    }
}
