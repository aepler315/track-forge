package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** BN-463: what the second-chance matcher forgives, and when it must refuse to guess. */
class LooseVariantMatcherTest {
    private fun matcher(vararg mains: String) = LooseVariantMatcher(mains.mapIndexed { i, key -> key to i + 1L })

    @Test
    fun `other spellings of the marker, track numbers and underscores`() {
        val m = matcher("muse/absolution/08 hysteria", "muse/absolution/01 intro")
        listOf(
            "muse/absolution/hysteria",
            "muse/absolution/8. hysteria [instrumental]",
            "muse/absolution/1-08 hysteria - instrumental",
            "muse (instrumentals)/absolution (instrumentals)/08 hysteria (instrumental version)",
            "muse/absolution/08_hysteria_(inst)",
            "muse [stems]/absolution/08 hysteria stems",
        ).forEach { assertThat(m.match(it)).isEqualTo(1L) }
    }

    @Test
    fun `an album folder on one side only`() {
        assertThat(matcher("muse/absolution/08 hysteria").match("muse/hysteria (stems)")).isEqualTo(1L)
        assertThat(matcher("muse/hysteria").match("muse/absolution/08 hysteria")).isEqualTo(1L)
    }

    @Test
    fun `no guessing`() {
        // Two songs fit.
        assertThat(matcher("muse/a/01 intro", "muse/a/05 intro").match("muse/a/intro")).isNull()
        assertThat(matcher("muse/studio/hysteria", "muse/live/hysteria").match("muse/hysteria")).isNull()
        // Another album is another recording; another artist is another song.
        assertThat(matcher("muse/absolution/hysteria").match("muse/live/hysteria")).isNull()
        assertThat(matcher("muse/absolution/hysteria").match("def leppard/hysteria")).isNull()
        // Part of a title is not the title.
        assertThat(matcher("muse/absolution/hysteria").match("muse/absolution/hysteria live")).isNull()
    }

    @Test
    fun `names that are only a number or only the marker survive`() {
        assertThat(LooseVariantMatcher.title("1979")).isEqualTo("1979")
        assertThat(LooseVariantMatcher.title("04 1979")).isEqualTo("1979")
        assertThat(LooseVariantMatcher.title("Instrumental")).isEqualTo("instrumental")
        assertThat(LooseVariantMatcher.title("7 Rings (Instrumental)")).isEqualTo("rings")
    }
}
