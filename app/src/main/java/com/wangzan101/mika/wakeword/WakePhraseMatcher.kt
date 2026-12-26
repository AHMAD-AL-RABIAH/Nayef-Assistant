package com.wangzan101.mika.wakeword

/**
 * Result of checking a recognized speech utterance against configured Nayef wake phrases.
 */
sealed interface WakeMatch {
    data object None : WakeMatch
    data class WakeOnly(val matchedPhrase: String) : WakeMatch
    data class WithCommand(val matchedPhrase: String, val command: String) : WakeMatch
}

/**
 * Pure Arabic/English wake-phrase matcher and command extractor.
 *
 * Normalizes Arabic diacritics (tashkeel), tatweel, hamza variants (أ/إ/آ -> ا),
 * taa marbuta (ة -> ه), alef maksura (ى -> ي), punctuation, and case so spoken
 * variants like "يا نايف افتح جيمناي" or "Hey Nayef open Gemini" match reliably.
 */
object WakePhraseMatcher {

    private val DIACRITICS = Regex("[\\u0610-\\u061A\\u064B-\\u065F\\u0670\\u06D6-\\u06ED\\u0640]")
    private val PUNCTUATION = Regex("[^\\p{L}\\p{N}\\s]")
    private val WHITESPACE = Regex("\\s+")

    fun normalize(raw: String): String {
        if (raw.isBlank()) return ""
        val sb = StringBuilder(raw.length)
        val stripped = DIACRITICS.replace(raw.lowercase(), "")
        for (ch in stripped) {
            when (ch) {
                'أ', 'إ', 'آ', 'ٱ' -> sb.append('ا')
                'ة' -> sb.append('ه')
                'ى' -> sb.append('ي')
                else -> sb.append(ch)
            }
        }
        return WHITESPACE.replace(PUNCTUATION.replace(sb.toString(), " "), " ").trim()
    }

    fun parsePhraseList(raw: String): List<String> = raw
        .split(',', '،', '\n', ';')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinctBy { normalize(it) }

    fun match(utterance: String, phrases: List<String>): WakeMatch {
        val normUtterance = normalize(utterance)
        if (normUtterance.isEmpty() || phrases.isEmpty()) return WakeMatch.None

        val candidates = phrases
            .mapNotNull { original ->
                val norm = normalize(original)
                if (norm.isEmpty()) null else original to norm
            }
            .sortedByDescending { it.second.length }

        for ((original, normPhrase) in candidates) {
            val idx = findWordBoundaryIndex(normUtterance, normPhrase)
            if (idx >= 0) {
                val afterEnd = idx + normPhrase.length
                val trailing = normUtterance.substring(afterEnd).trim()
                return if (trailing.isEmpty()) {
                    WakeMatch.WakeOnly(original)
                } else {
                    val originalCommand = extractOriginalTrailingCommand(utterance, original, trailing)
                    WakeMatch.WithCommand(original, originalCommand)
                }
            }
        }
        return WakeMatch.None
    }

    private fun findWordBoundaryIndex(haystack: String, needle: String): Int {
        var start = 0
        while (start <= haystack.length - needle.length) {
            val found = haystack.indexOf(needle, start)
            if (found < 0) return -1
            val beforeOk = found == 0 || haystack[found - 1] == ' '
            val end = found + needle.length
            val afterOk = end == haystack.length || haystack[end] == ' '
            if (beforeOk && afterOk) return found
            start = found + 1
        }
        return -1
    }

    /**
     * Preserves original capitalization and punctuation of the command portion when possible.
     */
    private fun extractOriginalTrailingCommand(utterance: String, phrase: String, fallbackNormalized: String): String {
        val normPhraseTokens = normalize(phrase).split(' ').filter { it.isNotEmpty() }
        if (normPhraseTokens.isEmpty()) return fallbackNormalized

        val rawTokens = utterance.trim().split(WHITESPACE).filter { it.isNotEmpty() }
        val normRawTokens = rawTokens.map { normalize(it) }

        for (i in 0..(normRawTokens.size - normPhraseTokens.size)) {
            var allMatch = true
            for (j in normPhraseTokens.indices) {
                if (normRawTokens[i + j] != normPhraseTokens[j]) {
                    allMatch = false
                    break
                }
            }
            if (allMatch) {
                val remainder = rawTokens.drop(i + normPhraseTokens.size).joinToString(" ")
                    .trimStart(',', '،', ':', '-', ' ')
                    .trim()
                if (remainder.isNotEmpty()) return remainder
            }
        }
        return fallbackNormalized
    }
}
