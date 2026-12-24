package io.github.bl3xand.apkcloner.clone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClonePackagesTest {

    @Test
    fun packageForNumbersClones() {
        assertEquals("com.example.app.clone", ClonePackages.packageFor("com.example.app", 1))
        assertEquals("com.example.app.clone2", ClonePackages.packageFor("com.example.app", 2))
        assertEquals("com.example.app.clone3", ClonePackages.packageFor("com.example.app", 3))
    }

    @Test
    fun nextFreeSkipsTakenSlots() {
        val original = "com.example.app"
        assertEquals("com.example.app.clone" to 1, ClonePackages.nextFree(original, setOf(original)))
        assertEquals(
            "com.example.app.clone2" to 2,
            ClonePackages.nextFree(original, setOf(original, "com.example.app.clone")),
        )
        assertEquals(
            "com.example.app.clone3" to 3,
            ClonePackages.nextFree(original, setOf("com.example.app.clone", "com.example.app.clone2")),
        )
        // A gap is filled first: clone3 alone does not push the next clone to clone4.
        assertEquals(
            "com.example.app.clone2" to 2,
            ClonePackages.nextFree(original, setOf("com.example.app.clone", "com.example.app.clone3")),
        )
        // Another app's clones do not count.
        assertEquals(
            "com.example.app.clone" to 1,
            ClonePackages.nextFree(original, setOf("com.other.app.clone", "com.other.app.clone2")),
        )
    }

    @Test
    fun numberOfReadsClonePackages() {
        assertEquals(1, ClonePackages.numberOf("com.example.app", "com.example.app.clone"))
        assertEquals(2, ClonePackages.numberOf("com.example.app", "com.example.app.clone2"))
        assertEquals(12, ClonePackages.numberOf("com.example.app", "com.example.app.clone12"))
        assertNull(ClonePackages.numberOf("com.example.app", "com.example.app"))
        assertNull(ClonePackages.numberOf("com.example.app", "com.example.app.clonex"))
        assertNull(ClonePackages.numberOf("com.example.app", "com.example.app.clone1"))
        assertNull(ClonePackages.numberOf("com.example.app", "com.other.app.clone2"))
    }

    @Test
    fun labelNumbersLaterClones() {
        assertEquals("Shikho Clone", ClonePackages.label("Shikho", 1))
        assertEquals("Shikho 2", ClonePackages.label("Shikho", 2))
        assertEquals("Shikho 3", ClonePackages.label("Shikho", 3))
    }
}
