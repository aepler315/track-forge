package dev.trackforge.player.benchmark.micro

import androidx.benchmark.junit4.BenchmarkRule
import androidx.benchmark.junit4.measureRepeated
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.common.MiniPlayer
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The trivial benchmark of the micro skeleton (BN-417): the §18.6 mini-player progress and badge
 * mapping, which runs on every position tick. It proves the harness, not a budget.
 */
@RunWith(AndroidJUnit4::class)
class MiniPlayerBenchmark {

    @get:Rule
    val benchmarkRule = BenchmarkRule()

    @Test
    fun progressAndBadge() {
        var position = 0L
        var last = 0f
        benchmarkRule.measureRepeated {
            position = (position + 250L) % 240_000L
            last = MiniPlayer.progress(position, 240_000L)
            MiniPlayer.badge("STEMS", stemsAltered = position % 2L == 0L)
        }
        assertThat(last).isAtMost(1f)
    }
}
