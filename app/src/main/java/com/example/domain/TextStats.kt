package com.example.domain

import kotlin.math.ceil

/** Word count and reading time shown in focus mode. */
data class TextStats(val words: Int, val characters: Int, val readingMinutes: Int) {
    companion object {
        private const val WORDS_PER_MINUTE = 230.0
        private val WORD_REGEX = Regex("""[\p{L}\p{N}][\p{L}\p{N}'’\-]*""")

        fun of(text: String): TextStats {
            val words = WORD_REGEX.findAll(text).count()
            val minutes = if (words == 0) 0 else ceil(words / WORDS_PER_MINUTE).toInt()
            return TextStats(words = words, characters = text.length, readingMinutes = minutes)
        }
    }
}
