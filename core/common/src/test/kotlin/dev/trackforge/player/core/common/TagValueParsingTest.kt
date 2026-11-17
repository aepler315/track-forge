package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class TagValueParsingTest {

    @Test
    fun `clean normalizes, strips control and BOM, collapses whitespace`() {
        assertThat(TagValueParsing.clean("  Hello   World  ")).isEqualTo("Hello World")
        assertThat(TagValueParsing.clean("﻿Title")).isEqualTo("Title")
        assertThat(TagValueParsing.clean("a\tb\r\nc")).isEqualTo("a b c")
        assertThat(TagValueParsing.clean("é")).isEqualTo("é")  // NFC
        assertThat(TagValueParsing.clean("   ")).isNull()
        assertThat(TagValueParsing.clean(null)).isNull()
    }

    @Test
    fun `values split only on NUL and repeated fields`() {
        assertThat(TagValueParsing.values(listOf("A", "B"))).containsExactly("A", "B").inOrder()
        assertThat(TagValueParsing.values(listOf("A\u0000B"))).containsExactly("A", "B").inOrder()
        // Never split on slash, semicolon or feat. (R5-28).
        assertThat(TagValueParsing.values(listOf("AC/DC"))).containsExactly("AC/DC")
        assertThat(TagValueParsing.values(listOf("A; B"))).containsExactly("A; B")
        assertThat(TagValueParsing.values(listOf("A feat. B"))).containsExactly("A feat. B")
        assertThat(TagValueParsing.values(listOf(" ", "A", "A", ""))).containsExactly("A")
        assertThat(TagValueParsing.values(null)).isEmpty()
    }

    @Test
    fun `join uses the semicolon display joiner`() {
        assertThat(TagValueParsing.join(listOf("A", "B"))).isEqualTo("A; B")
        assertThat(TagValueParsing.join(emptyList())).isNull()
    }

    @Test
    fun `number pairs`() {
        assertThat(TagValueParsing.numberPair("3")).isEqualTo(3 to null)
        assertThat(TagValueParsing.numberPair("3/12")).isEqualTo(3 to 12)
        assertThat(TagValueParsing.numberPair(" 03 / 12 ")).isEqualTo(3 to 12)
        assertThat(TagValueParsing.numberPair("0")).isEqualTo(null to null)
        assertThat(TagValueParsing.numberPair("0/12")).isEqualTo(null to 12)
        assertThat(TagValueParsing.numberPair("A")).isEqualTo(null to null)
        assertThat(TagValueParsing.numberPair("1a")).isEqualTo(null to null)
        assertThat(TagValueParsing.numberPair(null)).isEqualTo(null to null)
        assertThat(TagValueParsing.positiveInt("12")).isEqualTo(12)
        assertThat(TagValueParsing.positiveInt("0")).isNull()
    }

    @Test
    fun `year derives from partial and full dates`() {
        assertThat(TagValueParsing.yearOf("2004")).isEqualTo(2004)
        assertThat(TagValueParsing.yearOf("2004-05")).isEqualTo(2004)
        assertThat(TagValueParsing.yearOf("2004-05-03T10:00")).isEqualTo(2004)
        assertThat(TagValueParsing.yearOf("May 2004")).isNull()
        assertThat(TagValueParsing.yearOf("")).isNull()
    }

    @Test
    fun `bpm`() {
        assertThat(TagValueParsing.bpm("120")).isEqualTo(120f)
        assertThat(TagValueParsing.bpm("127,456")).isEqualTo(127.46f)
        assertThat(TagValueParsing.bpm("0")).isNull()
        assertThat(TagValueParsing.bpm("fast")).isNull()
    }

    @Test
    fun `R15-25 scaled rating table`() {
        // Fraction.
        assertThat(TagValueParsing.ratingFromScaledValue("0.8")).isEqualTo(8)
        assertThat(TagValueParsing.ratingFromScaledValue("1.0")).isEqualTo(10)
        assertThat(TagValueParsing.ratingFromScaledValue("0.25")).isEqualTo(3)  // 2.5 half-up
        // Stars.
        assertThat(TagValueParsing.ratingFromScaledValue("3")).isEqualTo(6)
        assertThat(TagValueParsing.ratingFromScaledValue("4.5")).isEqualTo(9)
        assertThat(TagValueParsing.ratingFromScaledValue("5")).isEqualTo(10)
        // Half-stars.
        assertThat(TagValueParsing.ratingFromScaledValue("7")).isEqualTo(7)
        assertThat(TagValueParsing.ratingFromScaledValue("10")).isEqualTo(10)
        // Percent.
        assertThat(TagValueParsing.ratingFromScaledValue("60")).isEqualTo(6)
        assertThat(TagValueParsing.ratingFromScaledValue("85")).isEqualTo(9)  // 8.5 half-up
        assertThat(TagValueParsing.ratingFromScaledValue("100")).isEqualTo(10)
        // Absent / zero = unrated.
        assertThat(TagValueParsing.ratingFromScaledValue("0")).isEqualTo(0)
        // Ignored: non-numeric, > 100, negative.
        assertThat(TagValueParsing.ratingFromScaledValue("good")).isNull()
        assertThat(TagValueParsing.ratingFromScaledValue("101")).isNull()
        assertThat(TagValueParsing.ratingFromScaledValue("-1")).isNull()
        assertThat(TagValueParsing.ratingFromScaledValue(null)).isNull()
    }
}
