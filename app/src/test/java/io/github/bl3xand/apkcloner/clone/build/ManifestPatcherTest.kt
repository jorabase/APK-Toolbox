package io.github.bl3xand.apkcloner.clone.build

import com.reandroid.arsc.chunk.xml.ResXmlDocument
import com.reandroid.arsc.chunk.xml.ResXmlElement
import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ManifestPatcherTest {
    private val nameAttribute = 0x01010003

    /** A small compiled manifest: a package, some permissions and an application. */
    private fun manifest(vararg permissions: String): ByteArray {
        val document = ResXmlDocument()
        val root = document.newElement("manifest")
        root.getOrCreateAttribute(null, null, "package", 0).setValueAsString("com.example.app")
        for (permission in permissions) {
            root.newElement("uses-permission").getOrCreateAndroidAttribute("name", nameAttribute).setValueAsString(permission)
        }
        root.newElement("application").getOrCreateAndroidAttribute("name", nameAttribute).setValueAsString(".App")
        document.refreshFull()
        return document.bytes
    }

    private fun parse(bytes: ByteArray): ResXmlElement =
        ResXmlDocument().also { it.readBytes(ByteArrayInputStream(bytes)) }.documentElement

    private fun permissionsOf(root: ResXmlElement): List<String> =
        root.getElements("uses-permission").asSequence().map { it.searchAttributeByResourceId(nameAttribute).valueAsString }.toList()

    @Test
    fun renamesThePackage() {
        val patcher = ManifestPatcher("com.example.app.clone", null)
        val root = parse(patcher.patch(manifest("android.permission.INTERNET")))
        assertEquals("com.example.app", patcher.oldPackage)
        assertEquals("com.example.app.clone", root.searchAttributeByName("package").valueAsString)
        assertEquals(listOf("android.permission.INTERNET"), permissionsOf(root))
    }

    @Test
    fun leavesOutThePermissionsAskedFor() {
        val source = manifest("android.permission.INTERNET", "android.permission.CAMERA", "android.permission.RECORD_AUDIO")
        val patcher = ManifestPatcher("com.example.app.clone", null, setOf("android.permission.INTERNET", "android.permission.RECORD_AUDIO"))
        val root = parse(patcher.patch(source))
        assertEquals(listOf("android.permission.CAMERA"), permissionsOf(root))
        // Everything after the removed elements is still there and still well formed.
        assertTrue(root.getElements("application").hasNext())
    }

    @Test
    fun removingNothingKeepsEveryPermission() {
        val source = manifest("android.permission.INTERNET", "android.permission.CAMERA")
        val root = parse(ManifestPatcher("com.example.app.clone", null, setOf("android.permission.NFC")).patch(source))
        assertEquals(listOf("android.permission.INTERNET", "android.permission.CAMERA"), permissionsOf(root))
        assertFalse(permissionsOf(root).contains("android.permission.NFC"))
    }

    @Test
    fun addsTheOriginalToQueriesWhenAsked() {
        // The mimicry flag: the original's name must become visible to the clone.
        val source = manifest("android.permission.INTERNET")
        val patcher = ManifestPatcher("com.example.app.clone", null, addOriginalToQueries = true)
        val root = parse(patcher.patch(source))
        val queries = root.getElements("queries").asSequence().toList()
        assertEquals("one <queries> element", 1, queries.size)
        val packages = queries.single().getElements("package").asSequence().toList()
        assertEquals("one <package> entry", 1, packages.size)
        assertEquals(
            "the entry names the ORIGINAL package",
            "com.example.app",
            packages.single().searchAttributeByResourceId(nameAttribute).valueAsString,
        )
    }

    @Test
    fun noQueriesElementWithoutTheFlag() {
        val root = parse(ManifestPatcher("com.example.app.clone", null).patch(manifest()))
        assertFalse(root.getElements("queries").hasNext())
    }

    @Test
    fun renamesOwnProviderProcessAndMetaDataButNotQueries() {
        val document = ResXmlDocument()
        val root = document.newElement("manifest")
        root.getOrCreateAttribute(null, null, "package", 0).setValueAsString("com.example.app")
        root.newElement("uses-permission").getOrCreateAndroidAttribute("name", nameAttribute)
            .setValueAsString("com.example.app.PERMISSION")
        val queries = root.newElement("queries")
        queries.newElement("provider").getOrCreateAndroidAttribute("authorities", 0x01010018)
            .setValueAsString("com.other.provider")
        val application = root.newElement("application")
        application.getOrCreateAndroidAttribute("name", nameAttribute).setValueAsString(".App")
        application.getOrCreateAndroidAttribute("taskAffinity", 0x01010012).setValueAsString("com.example.app")
        val provider = application.newElement("provider")
        provider.getOrCreateAndroidAttribute("name", nameAttribute).setValueAsString(".Files")
        provider.getOrCreateAndroidAttribute("authorities", 0x01010018).setValueAsString("com.other.provider")
        provider.getOrCreateAndroidAttribute("process", 0x01010011).setValueAsString("com.example.app.push")
        val metaData = application.newElement("meta-data")
        metaData.getOrCreateAndroidAttribute("name", nameAttribute).setValueAsString("provider.authority")
        metaData.getOrCreateAndroidAttribute("value", 0x01010024).setValueAsString("com.other.provider")
        val service = application.newElement("service")
        service.getOrCreateAndroidAttribute("name", nameAttribute).setValueAsString(".Push")
        service.getOrCreateAndroidAttribute("process", 0x01010011).setValueAsString(":push")
        document.refreshFull()

        // The permission is declared in another APK of the bundle, passed in as known.
        val patcher = ManifestPatcher(
            "com.example.app.clone", null,
            knownDeclaredPermissions = setOf("com.example.app.PERMISSION"),
        )
        val patched = parse(patcher.patch(document.bytes))

        assertEquals(listOf("com.example.app.clone.PERMISSION"), permissionsOf(patched))
        val patchedQueries = patched.getElements("queries").asSequence().single()
        assertEquals(
            "a <queries> provider names another app and stays",
            "com.other.provider",
            patchedQueries.getElements("provider").asSequence().single()
                .searchAttributeByResourceId(0x01010018).valueAsString,
        )
        val patchedApplication = patched.getElements("application").asSequence().single()
        assertEquals(
            "com.example.app.clone",
            patchedApplication.searchAttributeByResourceId(0x01010012).valueAsString,
        )
        val patchedProvider = patchedApplication.getElements("provider").asSequence().single()
        assertEquals(
            "com.example.app.clone.com.other.provider",
            patchedProvider.searchAttributeByResourceId(0x01010018).valueAsString,
        )
        assertEquals(
            "com.example.app.clone.push",
            patchedProvider.searchAttributeByResourceId(0x01010011).valueAsString,
        )
        assertEquals(
            "meta-data naming the authority follows the rename",
            "com.example.app.clone.com.other.provider",
            patchedApplication.getElements("meta-data").asSequence().single()
                .searchAttributeByResourceId(0x01010024).valueAsString,
        )
        assertEquals(
            "relative process names resolve under the clone package by themselves",
            ":push",
            patchedApplication.getElements("service").asSequence().single()
                .searchAttributeByResourceId(0x01010011).valueAsString,
        )
        assertEquals(
            mapOf("com.other.provider" to "com.example.app.clone.com.other.provider"),
            patcher.providerAuthorities,
        )
    }
}
