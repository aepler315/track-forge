package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class EditDistanceTest {

    @Test
    fun `identical strings have zero distance`() {
        assertThat(damerauLevenshtein("brightside", "brightside")).isEqualTo(0)
    }

    @Test
    fun `single substitution is distance one`() {
        assertThat(damerauLevenshtein("wonderwall", "wonferwall")).isEqualTo(1)
    }

    @Test
    fun `adjacent transposition is distance one, not two`() {
        // The whole point of Damerau over plain Levenshtein: a swapped pair of letters
        // should cost 1, not 2 (one deletion + one insertion).
        assertThat(damerauLevenshtein("brightside", "brigthside")).isEqualTo(1)
    }

    @Test
    fun `single insertion or deletion is distance one`() {
        assertThat(damerauLevenshtein("black", "blac")).isEqualTo(1)
        assertThat(damerauLevenshtein("blac", "black")).isEqualTo(1)
    }

    @Test
    fun `empty string distance is the length of the other string`() {
        assertThat(damerauLevenshtein("", "black")).isEqualTo(5)
        assertThat(damerauLevenshtein("black", "")).isEqualTo(5)
        assertThat(damerauLevenshtein("", "")).isEqualTo(0)
    }

    @Test
    fun `unrelated strings exceed small thresholds`() {
        assertThat(damerauLevenshtein("black", "parade")).isAtLeast(3)
    }
}
