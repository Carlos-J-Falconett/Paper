package com.paper.reader.core.sources

/** Volume and chapter numbers read from a file or entry name, for servers that don't report them. */
data class TitleNumbers(val volume: Double?, val number: Double?, val numberType: String?) {
    companion object {
        private val VOLUME = Regex("""(?i)(?:^|[\s_\-\[(.])(?:vol(?:ume)?|tome|v)\.?\s*(\d+(?:\.\d+)?)""")
        private val CHAPTER = Regex("""(?i)(?:^|[\s_\-\[(.])(?:ch(?:apter|ap)?|c|episode|ep|#)\.?\s*(\d+(?:\.\d+)?)""")
        private val TRAILING = Regex("""(\d+(?:\.\d+)?)\s*$""")
        private val TAGS = Regex("""\[[^\]]*\]|\([^)]*\)|\{[^}]*\}""")
        private val EXTENSION = Regex("""\.(?:cbz|cbr|cb7|cbt|zip|rar|pdf|epub|txt|mobi|azw3?)$""", RegexOption.IGNORE_CASE)

        fun parse(raw: String): TitleNumbers {
            val name = raw.replace(EXTENSION, "").replace('_', ' ')
            val volume = VOLUME.find(name)?.groupValues?.get(1)?.toDoubleOrNull()
            val chapter = CHAPTER.find(name)?.groupValues?.get(1)?.toDoubleOrNull()
            if (chapter != null) return TitleNumbers(volume, chapter, "chapter")
            if (volume != null) return TitleNumbers(volume, null, null)
            val trailing = TRAILING.find(name.replace(TAGS, "").trim())?.groupValues?.get(1)?.toDoubleOrNull()
            return TitleNumbers(null, trailing?.takeIf { it < 100_000 }, null)
        }
    }
}
