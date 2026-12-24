package io.github.bl3xand.apkcloner.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IconDesignTest {

    @Test
    fun jsonRoundTrip() {
        val design = IconDesign(
            text = "F2",
            backgroundColor = 0xFF1E88E5.toInt(),
            gradient = false,
            shape = IconShape.CIRCLE,
            textColor = 0xFFFFEB3B.toInt(),
            textScale = 0.7f,
            border = true,
        )
        assertEquals(design, IconDesign.fromJson(design.toJson()))
    }

    @Test
    fun damagedJsonIsNull() {
        assertNull(IconDesign.fromJson(null))
        assertNull(IconDesign.fromJson("not json"))
    }

    @Test
    fun scaleIsClamped() {
        val parsed = IconDesign.fromJson("""{"text":"X","textScale":5.0}""")
        assertEquals(0.9f, parsed?.textScale)
    }
}
