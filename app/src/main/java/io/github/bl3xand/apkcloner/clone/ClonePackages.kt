package io.github.bl3xand.apkcloner.clone

/**
 * Clone package names for one original app: the first clone is `<original>.clone`, the
 * second `<original>.clone2`, the third `<original>.clone3` and so on, so an app can be
 * cloned as many times as the user wants and every clone stays its own installed app.
 */
object ClonePackages {

    /** The package of clone number [number] (1-based) of [originalPackage]. */
    fun packageFor(originalPackage: String, number: Int): String =
        if (number <= 1) "$originalPackage.clone" else "$originalPackage.clone$number"

    /**
     * Which clone [clonePackage] of [originalPackage] is, or null when it is not one of the
     * numbered clone packages (a clone the user named by hand, say).
     */
    fun numberOf(originalPackage: String, clonePackage: String): Int? {
        val prefix = "$originalPackage.clone"
        if (!clonePackage.startsWith(prefix)) return null
        val suffix = clonePackage.removePrefix(prefix)
        if (suffix.isEmpty()) return 1
        return suffix.toIntOrNull()?.takeIf { it > 1 }
    }

    /**
     * The first clone package of [originalPackage] that is not in [taken], with its number:
     * `.clone` when free, else `.clone2`, `.clone3`, ... skipping every taken slot, so a
     * second or third clone never lands on the one that is already there.
     */
    fun nextFree(originalPackage: String, taken: Set<String>): Pair<String, Int> {
        var number = 1
        while (packageFor(originalPackage, number) in taken) number++
        return packageFor(originalPackage, number) to number
    }

    /** The name to offer clone number [number] of an app called [baseLabel]. */
    fun label(baseLabel: String, number: Int): String =
        if (number <= 1) "$baseLabel Clone" else "$baseLabel $number"
}
