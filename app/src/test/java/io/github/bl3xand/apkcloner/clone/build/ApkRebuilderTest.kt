package io.github.bl3xand.apkcloner.clone.build

import com.reandroid.arsc.chunk.xml.ResXmlDocument
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class ApkRebuilderTest {

    private fun manifest(): ByteArray {
        val document = ResXmlDocument()
        val root = document.newElement("manifest")
        root.getOrCreateAttribute(null, null, "package", 0).setValueAsString("com.example.app")
        root.newElement("application").getOrCreateAndroidAttribute("name", 0x01010003).setValueAsString(".App")
        document.refreshFull()
        return document.bytes
    }

    @Test
    fun storedEntryWithWrongCentralDirectoryCrcStillRebuilds() {
        // Some installed/repacked APKs carry a central-directory CRC that does not match the
        // entry data; Android installs them anyway. Trusting that CRC made cloning fail with
        // "invalid entry crc-32", so the rebuild must measure the actual bytes.
        val library = ByteArray(4096) { (it * 31).toByte() }
        val source = File.createTempFile("wrong-crc", ".apk")
        val target = File.createTempFile("rebuilt", ".apk")
        try {
            ZipOutputStream(source.outputStream()).use { zip ->
                val manifestBytes = manifest()
                zip.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zip.write(manifestBytes)
                zip.closeEntry()
                zip.putNextEntry(
                    ZipEntry("lib/arm64-v8a/libtest.so").apply {
                        method = ZipEntry.STORED
                        size = library.size.toLong()
                        crc = CRC32().apply { update(library) }.value
                    },
                )
                zip.write(library)
                zip.closeEntry()
            }
            // Corrupt the CRC in the central directory only, as the affected APKs have it.
            val bytes = source.readBytes()
            val name = "lib/arm64-v8a/libtest.so".toByteArray()
            var patched = false
            for (i in 0..bytes.size - name.size) {
                if (name.indices.all { bytes[i + it] == name[it] } &&
                    i >= 46 && bytes[i - 46] == 'P'.code.toByte() && bytes[i - 45] == 'K'.code.toByte() &&
                    bytes[i - 44] == 1.toByte() && bytes[i - 43] == 2.toByte()
                ) {
                    ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(i - 46 + 16, 0x0badc0de)
                    patched = true
                }
            }
            check(patched) { "central directory entry not found" }
            source.writeBytes(bytes)

            ApkRebuilder.rebuild(
                source, target, ManifestPatcher("com.example.app.clone", null),
                emptyMap(), null,
            )

            ZipFile(target).use { zip ->
                val entry = zip.getEntry("lib/arm64-v8a/libtest.so")
                assertEquals(CRC32().apply { update(library) }.value, entry.crc)
                assertArrayEquals(library, zip.getInputStream(entry).use { it.readBytes() })
            }
        } finally {
            source.delete()
            target.delete()
        }
    }
}
