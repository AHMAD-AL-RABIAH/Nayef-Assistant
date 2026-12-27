package com.wangzan101.mika.wakeword

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WakePhraseMatcherTest {

    private val phrases = WakeWordConfig.DEFAULT_PHRASES

    @Test
    fun `matches Arabic wake word alone`() {
        val result = WakePhraseMatcher.match("يا نايف", phrases)
        assertTrue(result is WakeMatch.WakeOnly)
    }

    @Test
    fun `matches Arabic wake word with inline command`() {
        val result = WakePhraseMatcher.match("يا نايف افتح جيمناي واكتب كود لعبة ثعبان", phrases)
        assertEquals(
            WakeMatch.WithCommand("يا نايف", "افتح جيمناي واكتب كود لعبة ثعبان"),
            result,
        )
    }

    @Test
    fun `normalizes Arabic diacritics and punctuation`() {
        val result = WakePhraseMatcher.match("يَا نَايِف، افتح واتساب وأرسل رسالة", phrases)
        assertTrue(result is WakeMatch.WithCommand)
        assertEquals("افتح واتساب وأرسل رسالة", (result as WakeMatch.WithCommand).command)
    }

    @Test
    fun `matches English wake phrase case-insensitively`() {
        val result = WakePhraseMatcher.match("Hey Nayef, open Claude and design an Android app", phrases)
        assertEquals(
            WakeMatch.WithCommand("Hey Nayef", "open Claude and design an Android app"),
            result,
        )
    }

    @Test
    fun `ignores unrelated speech without wake phrase`() {
        assertEquals(WakeMatch.None, WakePhraseMatcher.match("مرحبا كيف حالك اليوم", phrases))
        assertEquals(WakeMatch.None, WakePhraseMatcher.match("open settings please", phrases))
    }

    @Test
    fun `parses custom comma separated phrases in Arabic and English`() {
        val parsed = WakePhraseMatcher.parsePhraseList("يا نايف، نايف، MyBot,  ")
        assertEquals(listOf("يا نايف", "نايف", "MyBot"), parsed)
    }

    @Test
    fun `matches natural flexible context prefixes and suffix calls`() {
        val withPrefix = WakePhraseMatcher.match("لو سمحت يا نايف افتح الإعدادات", phrases, flexibleContext = true)
        assertEquals(WakeMatch.WithCommand("يا نايف", "افتح الإعدادات"), withPrefix)

        val suffixCall = WakePhraseMatcher.match("افتح جيمناي يا نايف", phrases, flexibleContext = true)
        assertEquals(WakeMatch.WithCommand("يا نايف", "افتح جيمناي"), suffixCall)

        val custom = WakePhraseMatcher.parsePhraseList("يا صقر، صقر")
        val customMatch = WakePhraseMatcher.match("ممكن يا صقر تفتح واتساب", custom, flexibleContext = true)
        assertEquals(WakeMatch.WithCommand("يا صقر", "تفتح واتساب"), customMatch)
    }
}
