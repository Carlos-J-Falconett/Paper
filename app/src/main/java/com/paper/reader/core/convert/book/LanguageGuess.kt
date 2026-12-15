package com.paper.reader.core.convert.book

/**
 * Guesses a book's language from its most common short words. Readers use the language for
 * hyphenation and fonts, so a wrong "en" on a Spanish novel gives bad line breaks.
 */
object LanguageGuess {
    private val STOPWORDS = mapOf(
        "en" to setOf("the", "and", "of", "to", "was", "he", "she", "it", "that", "his", "her", "with", "had", "you", "is"),
        "es" to setOf("el", "la", "de", "que", "y", "los", "las", "en", "un", "una", "por", "con", "no", "se", "su", "del", "lo"),
        "fr" to setOf("le", "la", "les", "de", "et", "des", "un", "une", "est", "il", "elle", "que", "qui", "dans", "pas", "du"),
        "de" to setOf("der", "die", "und", "das", "ist", "nicht", "ich", "sie", "er", "zu", "den", "mit", "ein", "eine", "es"),
        "it" to setOf("il", "di", "che", "la", "e", "non", "un", "una", "per", "con", "del", "della", "gli", "le", "si"),
        "pt" to setOf("o", "a", "de", "que", "e", "do", "da", "em", "um", "uma", "não", "com", "os", "as", "para")
    )

    fun guess(text: String, fallback: String): String {
        val counts = HashMap<String, Int>()
        var words = 0
        for (raw in text.splitToSequence(' ', '\n', '\t')) {
            val word = raw.trim { !it.isLetter() }.lowercase()
            if (word.isEmpty() || word.length > 6) continue
            words++
            for ((lang, set) in STOPWORDS) if (word in set) counts[lang] = (counts[lang] ?: 0) + 1
            if (words > 20_000) break
        }
        val best = counts.maxByOrNull { it.value } ?: return fallback
        val second = counts.filterKeys { it != best.key }.values.maxOrNull() ?: 0
        // Needs a clear winner; otherwise trust the phone's language.
        return if (best.value >= 20 && best.value >= second * 1.3) best.key else fallback
    }
}
