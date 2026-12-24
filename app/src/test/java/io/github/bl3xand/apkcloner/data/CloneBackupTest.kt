package io.github.bl3xand.apkcloner.data

import io.github.bl3xand.apkcloner.clone.BadgeStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CloneBackupTest {

    private val valid = """
        {
          "formatVersion": 1,
          "originalPackage": "com.example.app",
          "clonePackage": "com.example.app.clone2",
          "label": "Example 2",
          "removedPermissions": ["android.permission.CAMERA"],
          "patches": ["keepAlive"],
          "badged": true,
          "iconStyle": "NUMBER",
          "versionName": "1.2",
          "versionCode": 12
        }
    """.trimIndent()

    @Test
    fun parsesAValidBackup() {
        val parsed = CloneBackup.parse(valid)
        assertEquals("com.example.app", parsed.originalPackage)
        assertEquals("com.example.app.clone2", parsed.clonePackage)
        assertEquals("Example 2", parsed.label)
        assertEquals(setOf("android.permission.CAMERA"), parsed.removedPermissions)
        assertEquals(setOf("keepAlive"), parsed.patches)
        assertTrue(parsed.badged)
        assertEquals(BadgeStyle.NUMBER, parsed.iconStyle)
        assertEquals(BadgeStyle.NUMBER, parsed.effectiveStyle)
        assertNull(parsed.customIconPng)
        assertEquals("1.2", parsed.versionName)
        assertEquals(12L, parsed.versionCode)
    }

    @Test
    fun rejectsWhatIsNotABackup() {
        assertThrows(IllegalArgumentException::class.java) { CloneBackup.parse("not json") }
        assertThrows(IllegalArgumentException::class.java) { CloneBackup.parse("{}") }
        // A whole-app backup is a different file and must not be taken for a clone backup.
        assertThrows(IllegalArgumentException::class.java) {
            CloneBackup.parse("""{"backupVersion":1,"sources":{}}""")
        }
    }

    @Test
    fun rejectsBadFieldsBeforeAnythingIsApplied() {
        fun bad(changed: String) {
            assertThrows(IllegalArgumentException::class.java) { CloneBackup.parse(changed) }
        }
        bad(valid.replace("\"formatVersion\": 1", "\"formatVersion\": 99"))
        bad(valid.replace("com.example.app.clone2", "not a package"))
        bad(valid.replace("com.example.app.clone2", "com.example.app"))
        bad(valid.replace("\"label\": \"Example 2\"", "\"label\": 7"))
        bad(valid.replace("android.permission.CAMERA", "CAMERA"))
        bad(valid.replace("keepAlive", "noSuchPatch"))
        bad(valid.replace("\"badged\": true", "\"badged\": \"yes\""))
        bad(valid.replace("\"NUMBER\"", "\"SPARKLE\""))
        bad(valid.replace("\"versionCode\": 12", "\"versionCode\": \"12\""))
    }

    @Test
    fun missingOptionalFieldsFallBackToTheOldDefaults() {
        val parsed = CloneBackup.parse(
            """{"formatVersion":1,"originalPackage":"com.example.app",""" +
                """"clonePackage":"com.example.app.clone","label":"Example"}""",
        )
        assertEquals(emptySet<String>(), parsed.removedPermissions)
        assertEquals(emptySet<String>(), parsed.patches)
        assertEquals(BadgeStyle.NONE, parsed.effectiveStyle)
        assertNull(parsed.versionName)
        assertEquals(0L, parsed.versionCode)
    }

    @Test
    fun rejectsFractionalOrNegativeVersionAndBadIconTypes() {
        assertThrows(IllegalArgumentException::class.java) {
            CloneBackup.parse(valid.replace("\"formatVersion\": 1", "\"formatVersion\": 1.5"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            CloneBackup.parse(valid.replace("\"formatVersion\": 1", "\"formatVersion\": 0"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            CloneBackup.parse(valid.replace("}", """, "customIconPngBase64": 123 }"""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            CloneBackup.parse(valid.replace("}", """, "customIconPngBase64": "" }"""))
        }
    }

    @Test
    fun explicitNoneStyleOverridesLegacyBadgedFlag() {
        val parsed = CloneBackup.parse(valid.replace("\"NUMBER\"", "\"NONE\""))
        assertTrue(parsed.badged)
        assertEquals(BadgeStyle.NONE, parsed.iconStyle)
        assertEquals(BadgeStyle.NONE, parsed.effectiveStyle)
    }

    @Test
    fun parsesOptionalNoteAndRejectsOversizedOrBadType() {
        assertEquals("", CloneBackup.parse(valid).note)

        val withNote = valid.replace("}", """, "note": "  Work profile  " }""")
        assertEquals("Work profile", CloneBackup.parse(withNote).note)

        val tooLong = "x".repeat(1001)
        assertThrows(IllegalArgumentException::class.java) {
            CloneBackup.parse(valid.replace("}", """, "note": "$tooLong" }"""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            CloneBackup.parse(valid.replace("}", """, "note": 42 }"""))
        }
    }
}
