package com.edgedeck.domain

/** Pure helpers for comparing version strings and SoC names reported by LiteRT-LM and Android. */
object VersionCompare {
    /**
     * Parses the leading numeric dotted part of a version string ("v0.18.1", "1.2", "0.18.1-rc2").
     * Returns null when the string contains no leading number.
     */
    fun parse(version: String): List<Int>? {
        val core = version.trim().removePrefix("v").removePrefix("V")
        val parts = mutableListOf<Int>()
        for (token in core.split('.')) {
            val digits = token.takeWhile { it.isDigit() }
            if (digits.isEmpty()) break
            parts += digits.toIntOrNull() ?: return null
            if (digits.length != token.length) break // suffix such as "1-rc2" ends the numeric core
        }
        return parts.ifEmpty { null }
    }

    /**
     * Semantic comparison of the numeric cores (missing components count as 0, so "1.2" == "1.2.0").
     * Returns null if either side is not parseable; pre-release suffixes are ignored.
     */
    fun compare(a: String, b: String): Int? {
        val pa = parse(a) ?: return null
        val pb = parse(b) ?: return null
        val n = maxOf(pa.size, pb.size)
        for (i in 0 until n) {
            val c = (pa.getOrElse(i) { 0 }).compareTo(pb.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }
}

object SocNames {
    /** Lower-cases and strips everything that is not a letter or digit: "Tensor_G5" and "Tensor G5" -> "tensorg5". */
    fun normalize(name: String): String = name.lowercase().filter { it.isLetterOrDigit() }

    /**
     * True if both names are non-blank and name the same SoC: equal after [normalize], or equal
     * normalized ids per [SocCatalog.normalizedId] ("Qualcomm_SM8850" == "sm8850").
     */
    fun matches(a: String?, b: String?): Boolean = SocCatalog.matches(a, b)

    /**
     * Whether Android's SoC fields indicate a Google Tensor chip. Uses Build.SOC_MANUFACTURER
     * ("Google") or a Build.SOC_MODEL that starts with "Tensor"; the raw values are always shown
     * alongside this result.
     */
    fun isGoogleTensor(socManufacturer: String, socModel: String): Boolean =
        normalize(socManufacturer) == "google" || normalize(socModel).startsWith("tensor")

    /** Whether Android's SoC fields indicate a Qualcomm chip (SOC_MANUFACTURER "QTI"/"Qualcomm", case-insensitive). */
    fun isQualcomm(socManufacturer: String, socModel: String): Boolean =
        SocCatalog.vendorOf(socManufacturer, socModel) == SocVendor.QUALCOMM
}
