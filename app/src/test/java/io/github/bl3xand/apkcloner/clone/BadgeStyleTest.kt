package io.github.bl3xand.apkcloner.clone

import io.github.bl3xand.apkcloner.clone.build.BadgeXml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The icon mark styles' pure logic: which number/letter a clone package gets, that every
 * digit and letter has a glyph to draw, and that the adaptive-icon XML built for each style
 * really carries the elements the launcher needs (ring stroke, badge disc, vector glyph).
 */
class BadgeStyleTest {

    @Test
    fun labelsFollowTheCloneSuffix() {
        assertEquals("1", BadgeStyle.labelFor("com.example.app.clone", BadgeStyle.NUMBER))
        assertEquals("2", BadgeStyle.labelFor("com.example.app.clone2", BadgeStyle.NUMBER))
        assertEquals("3", BadgeStyle.labelFor("com.example.app.clone3", BadgeStyle.NUMBER))
        assertEquals("A", BadgeStyle.labelFor("com.example.app.clone", BadgeStyle.LETTER))
        assertEquals("B", BadgeStyle.labelFor("com.example.app.clone2", BadgeStyle.LETTER))
        assertEquals("C", BadgeStyle.labelFor("com.example.app.clone3", BadgeStyle.LETTER))
        // No clone suffix counts as the first clone; counts wrap past 9 and Z.
        assertEquals("1", BadgeStyle.labelFor("com.example.app", BadgeStyle.NUMBER))
        assertEquals("1", BadgeStyle.labelFor("com.example.app.clone10", BadgeStyle.NUMBER))
        assertEquals("A", BadgeStyle.labelFor("com.example.app.clone27", BadgeStyle.LETTER))
        // Only number and letter carry a label.
        assertNull(BadgeStyle.labelFor("com.example.app.clone", BadgeStyle.DOT))
        assertNull(BadgeStyle.labelFor("com.example.app.clone", BadgeStyle.RING))
        assertNull(BadgeStyle.labelFor("com.example.app.clone", BadgeStyle.NONE))
    }

    @Test
    fun everyDigitAndLetterHasAGlyph() {
        for (c in '0'..'9') assertNotNull("glyph for $c", BadgeGlyphs.pathFor(c.toString()))
        for (c in 'A'..'Z') assertNotNull("glyph for $c", BadgeGlyphs.pathFor(c.toString()))
        assertEquals(36, BadgeGlyphs.characters.size)
        // Every label labelFor can produce has a glyph.
        for (n in 1..30) {
            val pkg = if (n == 1) "com.example.app.clone" else "com.example.app.clone$n"
            assertNotNull(BadgeGlyphs.pathFor(BadgeStyle.labelFor(pkg, BadgeStyle.NUMBER)))
            assertNotNull(BadgeGlyphs.pathFor(BadgeStyle.labelFor(pkg, BadgeStyle.LETTER)))
        }
    }

    @Test
    fun storedNamesRoundTrip() {
        for (style in BadgeStyle.entries) assertEquals(style, BadgeStyle.of(style.name))
        assertNull(BadgeStyle.of(null))
        assertNull(BadgeStyle.of("photo"))
    }

    /** The string pool of a binary XML document, as text, for element/attribute names. */
    private fun poolText(bytes: ByteArray): String =
        String(bytes, Charsets.UTF_16LE) + String(bytes, Charsets.UTF_8)

    @Test
    fun adaptiveXmlCarriesEachStyle() {
        val background = 0x7f010001
        val foreground = 0x7f010002
        val monochrome = 0x7f010003
        val color = 0xFF336699.toInt()

        val dot = poolText(BadgeXml.adaptive(background, foreground, monochrome, color, BadgeStyle.DOT, null))
        assertTrue(dot.contains("adaptive-icon"))
        assertTrue(dot.contains("layer-list"))
        assertTrue(dot.contains("shape"))

        val ring = poolText(BadgeXml.adaptive(background, foreground, monochrome, color, BadgeStyle.RING, null))
        assertTrue(ring.contains("stroke"))
        assertTrue(ring.contains("width"))

        val number = BadgeXml.adaptive(background, foreground, monochrome, color, BadgeStyle.NUMBER, "2")
        val numberText = poolText(number)
        assertTrue(numberText.contains("vector"))
        assertTrue(numberText.contains("path"))
        assertTrue(numberText.contains("pathData"))
        assertTrue(numberText.contains("viewportWidth"))
        // The glyph path itself is in the document.
        assertTrue(numberText.contains(BadgeGlyphs.pathFor("2")!!))

        val letter = poolText(BadgeXml.adaptive(background, foreground, null, color, BadgeStyle.LETTER, "B"))
        assertTrue(letter.contains(BadgeGlyphs.pathFor("B")!!))
    }

    @Test
    fun dimensionEncodingMatchesAapt() {
        // 5dp: mantissa 5 at radix 23p0, unit dip (1) -> (5 shl 8) or 1.
        assertEquals((5 shl 8) or 1, BadgeXml.complex(5f, 1))
        // 24dp -> (24 shl 8) or 1.
        assertEquals((24 shl 8) or 1, BadgeXml.complex(24f, 1))
        // A fraction of 0.5: mantissa 1 at radix 0p23... 0.5 * 2^23 = 2^22, which the
        // encoder writes as mantissa 4 at radix 23p0 only if exact; either way decoding
        // mantissa/radix must give back 0.5.
        val encoded = BadgeXml.complex(0.5f, 0)
        val mantissa = encoded ushr 8
        val radix = (encoded shr 4) and 0x3
        val shifts = intArrayOf(0, 7, 15, 23) // radix 23p0, 16p7, 8p15, 0p23
        val decoded = mantissa.toFloat() / (1 shl shifts[radix]).toFloat()
        assertEquals(0.5f, decoded, 0.0001f)
        assertEquals(0, encoded and 0xF)
    }
}
