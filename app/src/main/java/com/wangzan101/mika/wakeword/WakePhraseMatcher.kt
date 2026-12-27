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
 * Multi-context, flexible Arabic/English wake-phrase matcher and command extractor.
 *
 * Users can define any custom names, nicknames, or phrases and summon Nayef naturally in
 * any context ("يا نايف افتح جيمناي", "لو سمحت يا نايف...", "ألو نايف", "افتح يوتيوب يا نايف",
 * "Hey Nayef open Claude", etc.), with Arabic normalization and 1-edit fuzzy ASR tolerance.
 */
object WakePhraseMatcher {

    private val DIACRITICS = Regex("[\\u0610-\\u061A\\u064B-\\u065F\\u0670\\u06D6-\\u06ED\\u0640]")
    private val PUNCTUATION = Regex("[^\\p{L}\\p{N}\\s]")
    private val WHITESPACE = Regex("\\s+")

    private val NATURAL_PREFIXES = setOf(
        "يا", "الو", "هلا", "اهلا", "مرحبا", "اسمعني", "ساعدني", "لو", "سمحت", "ممكن", "عزيزي", "صديقي",
        "hey", "ok", "okay", "hi", "hello", "yo", "please", "excuse", "me",
    )

    fun normalize(raw: String): String {
        if (raw.isBlank()) return ""
        val sb = StringBuilder(raw.length)
        val stripped = DIACRITICS.replace(raw.lowercase(), "")
        for (ch in stripped) {
            when (ch) {
                'أ', 'إ', 'آ', 'ٱ' -> sb.append('ا')
                'ة' -> sb.append('ه')
                'ى' -> sb.append('ي')
                'ڤ' -> sb.append('ف')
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

    fun match(
        utterance: String,
        phrases: List<String>,
        flexibleContext: Boolean = true,
    ): WakeMatch {
        val rawTokens = utterance.trim().split(WHITESPACE).filter { it.isNotEmpty() }
        if (rawTokens.isEmpty() || phrases.isEmpty()) return WakeMatch.None
        val normTokens = rawTokens.map { normalize(it) }

        val candidates = phrases
            .mapNotNull { orig ->
                val tokens = normalize(orig).split(' ').filter { it.isNotEmpty() }
                if (tokens.isEmpty()) null else orig to tokens
            }
            .sortedByDescending { it.second.size * 100 + it.second.sumOf { t -> t.length } }

        // Pass 1: exact normalized token-sequence match
        for ((orig, targetTokens) in candidates) {
            val maxStart = if (flexibleContext) normTokens.size - targetTokens.size else 0
            for (start in 0..maxStart) {
                if (start < 0 || start + targetTokens.size > normTokens.size) continue
                if (matchesSlice(normTokens, start, targetTokens, allowFuzzy = false)) {
                    return buildResult(orig, rawTokens, normTokens, start, start + targetTokens.size)
                }
            }
        }

        // Pass 2: 1-character fuzzy tolerance for ASR mishearings on names >= 4 chars
        if (flexibleContext) {
            for ((orig, targetTokens) in candidates) {
                for (start in 0..(normTokens.size - targetTokens.size)) {
                    if (start < 0 || start + targetTokens.size > normTokens.size) continue
                    if (matchesSlice(normTokens, start, targetTokens, allowFuzzy = true)) {
                        return buildResult(orig, rawTokens, normTokens, start, start + targetTokens.size)
                    }
                }
            }
        }
        return WakeMatch.None
    }

    private fun buildResult(
        matchedPhrase: String,
        rawTokens: List<String>,
        normTokens: List<String>,
        matchStart: Int,
        matchEnd: Int,
    ): WakeMatch {
        val after = rawTokens.drop(matchEnd).joinToString(" ")
            .trimStart(',', '،', ':', '-', '!', '?', '؟', ' ')
            .trim()
        if (after.isNotEmpty()) {
            return WakeMatch.WithCommand(matchedPhrase, after)
        }
        val beforeList = mutableListOf<String>()
        for (idx in 0 until matchStart) {
            if (normTokens[idx] !in NATURAL_PREFIXES && normTokens[idx].isNotEmpty()) {
                beforeList += rawTokens[idx]
            }
        }
        val meaningfulBefore = beforeList.joinToString(" ").trim()
        return if (meaningfulBefore.isNotEmpty()) {
            WakeMatch.WithCommand(matchedPhrase, meaningfulBefore)
        } else {
            WakeMatch.WakeOnly(matchedPhrase)
        }
    }

    private fun matchesSlice(
        utteranceTokens: List<String>,
        start: Int,
        targetTokens: List<String>,
        allowFuzzy: Boolean,
    ): Boolean {
        for (j in targetTokens.indices) {
            val u = utteranceTokens[start + j]
            val t = targetTokens[j]
            if (u == t) continue
            if (!allowFuzzy || t.length < 4 || u.length < 3) return false
            if (levenshtein(u, t) > 1) return false
        }
        return true
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (kotlin.math.abs(a.length - b.length) > 1) return 2
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            System.arraycopy(curr, 0, prev, 0, prev.size)
        }
        return prev[b.length]
    }
}
