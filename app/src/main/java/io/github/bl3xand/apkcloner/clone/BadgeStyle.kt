package io.github.bl3xand.apkcloner.clone

/**
 * How a clone's launcher icon is told apart from the original's. Every style except [NONE] is
 * drawn over the app's own icon layers, so it works on adaptive icons (vector foreground
 * included) and on plain bitmap icons alike - unlike a photo, which can only replace bitmap
 * layers.
 */
enum class BadgeStyle {
    NONE, DOT, RING, NUMBER, LETTER;

    companion object {
        private val CLONE_SUFFIX = Regex("""\.clone(\d*)$""")

        /** The stored name back to a style; null for anything unknown or absent. */
        fun of(name: String?): BadgeStyle? = entries.firstOrNull { it.name == name }

        /**
         * The badge text for a clone package: `.clone` is the first clone, `.clone2` the
         * second and so on, so NUMBER gives "1", "2", ... and LETTER gives "A", "B", ....
         * A package with no clone suffix counts as the first. Past 9 / Z the count wraps.
         */
        fun labelFor(clonePackage: String, style: BadgeStyle): String? {
            if (style != NUMBER && style != LETTER) return null
            val number = CLONE_SUFFIX.find(clonePackage)
                ?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 } ?: 1
            return if (style == NUMBER) ((number - 1) % 9 + 1).toString()
            else ('A' + (number - 1) % 26).toString()
        }
    }
}

/**
 * Stroke outlines of the badge glyphs, drawn as vector paths in a 100x100 viewport so an
 * adaptive icon can carry the number or letter without any font or bitmap resource. Simple
 * segment letterforms: they stay readable at badge size and need no fill.
 */
object BadgeGlyphs {

    private val PATHS = mapOf(
        '0' to "M38,20 H62 V80 H38 Z",
        '1' to "M42,34 L58,20 V80 M42,80 H70",
        '2' to "M32,34 L50,20 L68,34 L68,48 L32,80 H70",
        '3' to "M32,24 H66 L50,48 H62 L68,62 L54,80 H32",
        '4' to "M62,80 V20 L30,58 H72",
        '5' to "M68,20 H36 V46 H62 L68,62 L54,80 H32",
        '6' to "M66,26 L38,50 V66 L50,80 H64 L70,66 L58,50 H38",
        '7' to "M30,20 H70 L48,80",
        '8' to "M38,20 H62 V48 H38 Z M35,48 H65 V80 H35 Z",
        '9' to "M34,74 L62,52 V34 L50,20 H36 L30,34 L42,52 H62",
        'A' to "M28,80 L50,20 L72,80 M38,58 H62",
        'B' to "M36,20 V80 M36,20 H58 L66,32 L58,48 H36 M58,48 L68,62 L58,80 H36",
        'C' to "M68,32 L52,20 H40 L30,38 V62 L40,80 H52 L68,68",
        'D' to "M36,20 V80 M36,20 H54 L70,42 V58 L54,80 H36",
        'E' to "M68,20 H36 V80 H68 M36,50 H60",
        'F' to "M68,20 H36 V80 M36,50 H58",
        'G' to "M68,34 L52,20 H40 L30,38 V62 L42,80 H62 V58 H52",
        'H' to "M34,20 V80 M66,20 V80 M34,50 H66",
        'I' to "M50,20 V80 M36,20 H64 M36,80 H64",
        'J' to "M66,20 V64 L54,80 H40 L30,68",
        'K' to "M36,20 V80 M68,20 L38,52 L70,80",
        'L' to "M36,20 V80 H68",
        'M' to "M28,80 V20 L50,52 L72,20 V80",
        'N' to "M32,80 V20 L68,80 V20",
        'O' to "M36,20 H64 V80 H36 Z",
        'P' to "M36,80 V20 H60 L70,34 L60,50 H36",
        'Q' to "M36,20 H64 V80 H36 Z M56,62 L74,84",
        'R' to "M36,80 V20 H60 L70,34 L60,50 H36 M54,50 L70,80",
        'S' to "M66,28 L50,20 H38 L32,36 L42,48 H60 L68,62 L54,80 H36 L30,70",
        'T' to "M28,20 H72 M50,20 V80",
        'U' to "M32,20 V64 L44,80 H56 L68,64 V20",
        'V' to "M30,20 L50,80 L70,20",
        'W' to "M26,20 L38,80 L50,42 L62,80 L74,20",
        'X' to "M32,20 L68,80 M68,20 L32,80",
        'Y' to "M30,20 L50,48 L70,20 M50,48 V80",
        'Z' to "M30,20 H70 L30,80 H70",
    )

    /** The stroke path for [label]'s first character, or null when there is none. */
    fun pathFor(label: String?): String? = label?.firstOrNull()?.uppercaseChar()?.let { PATHS[it] }

    /** Every character that has a glyph; the tests hold this to 0-9 and A-Z. */
    val characters: Set<Char> get() = PATHS.keys
}
