package com.edgedeck.app.feature.live

/**
 * Cuts streamed model text into speakable pieces as tokens arrive, so text-to-speech can start
 * before the reply is complete. A piece ends at . ! ? … (optionally followed by closing quotes or
 * brackets) followed by whitespace, or at a line break. "3.5", "e.g. " and similar are not cut.
 * Very long runs without punctuation are cut at the last comma/space before [maxChars].
 * Markdown emphasis/heading/bullet markers are removed so the voice does not read them.
 */
class SentenceSplitter(private val maxChars: Int = 220) {
    private val buffer = StringBuilder()

    /** Adds a token; returns the pieces it completed (possibly none). */
    fun add(token: String): List<String> {
        buffer.append(token)
        val out = ArrayList<String>()
        while (true) {
            val cut = findCut() ?: break
            val piece = buffer.substring(0, cut)
            buffer.delete(0, cut)
            speakable(piece)?.let(out::add)
        }
        return out
    }

    /** Whatever is left at the end of the reply (null if nothing speakable). */
    fun flush(): String? {
        val rest = buffer.toString()
        buffer.clear()
        return speakable(rest)
    }

    fun clear() = buffer.clear()

    private fun findCut(): Int? {
        val s = buffer
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\n') return i + 1
            if (c == '.' || c == '!' || c == '?' || c == '…') {
                var j = i + 1
                while (j < s.length && (s[j] == '.' || s[j] == '!' || s[j] == '?' || s[j] in CLOSERS)) j++
                // Need to see the following character to know the sentence really ended.
                if (j < s.length && s[j].isWhitespace() && !(c == '.' && isAbbreviation(s, i))) return j + 1
                i = j
                continue
            }
            i++
        }
        if (s.length > maxChars) {
            val window = s.substring(0, maxChars)
            val at = maxOf(window.lastIndexOf(", "), window.lastIndexOf("; "))
            if (at > maxChars / 3) return at + 2
            val space = window.lastIndexOf(' ')
            return if (space > 0) space + 1 else maxChars
        }
        return null
    }

    private fun isAbbreviation(s: CharSequence, dot: Int): Boolean {
        var start = dot
        while (start > 0 && !s[start - 1].isWhitespace()) start--
        val word = s.substring(start, dot + 1).lowercase().trimStart('(', '"', '\'')
        if (word in ABBREVIATIONS) return true
        // Single letters ("J. Smith") and dotted initialisms ("U.S.") are not sentence ends.
        val core = word.trimEnd('.')
        return core.length == 1 && core[0].isLetter() || (core.contains('.') && core.replace(".", "").all { it.isLetter() } && core.length <= 6)
    }

    private companion object {
        val CLOSERS = setOf('"', '\'', ')', ']', '”', '’', '*', '_')
        val ABBREVIATIONS = setOf(
            "e.g.", "i.e.", "etc.", "vs.", "mr.", "mrs.", "ms.", "dr.", "prof.", "st.", "no.", "approx.", "fig.",
        )
    }
}

/** Text the TTS engine should read, or null if nothing audible is left. */
internal fun speakable(piece: String): String? {
    val cleaned = piece
        .replace(Regex("```[a-zA-Z0-9]*"), " ")
        .replace(Regex("^\\s*#{1,6}\\s+", RegexOption.MULTILINE), "")
        .replace(Regex("^\\s*[-*+]\\s+", RegexOption.MULTILINE), "")
        .replace(Regex("[*_`]+"), "")
        .replace(Regex("\\s+"), " ")
        .trim()
    return cleaned.takeIf { s -> s.any { it.isLetterOrDigit() } }
}
