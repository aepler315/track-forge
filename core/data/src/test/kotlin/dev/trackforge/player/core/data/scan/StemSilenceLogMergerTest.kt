package dev.trackforge.player.core.data.scan

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.StemSilenceEntry
import dev.trackforge.player.core.model.StemSilenceLog
import org.junit.jupiter.api.Test

class StemSilenceLogMergerTest {

    private fun entry(
        relPath: String,
        savings: Long,
        lead: Long = 1_000,
        status: String = if (savings > 0) "candidate" else "ignored",
        notes: String? = null,
    ) = StemSilenceEntry(
        relPath = relPath,
        leadSilenceMs = lead,
        estimatedSavingsBytes = savings,
        status = status,
        notes = notes,
    )

    private fun log(vararg entries: StemSilenceEntry, at: Long = 0) =
        StemSilenceLog(updatedAtEpochMs = at, entries = entries.toList())

    @Test
    fun `no existing log returns the fresh scan`() {
        val fresh = log(entry("a/drums.flac", 100))
        assertThat(StemSilenceLogMerger.merge(null, fresh, setOf("a/drums.flac"))).isEqualTo(fresh)
    }

    @Test
    fun `measurements update in place while user fields are kept`() {
        val existing = log(
            entry("A/Drums.flac", savings = 500, lead = 4_000, status = "ignored", notes = "keep count-in"),
            entry("a/bass.flac", savings = 300, status = "candidate", notes = "check tail"),
        )
        val fresh = log(
            entry("a/drums.flac", savings = 700, lead = 6_000),
            entry("a/bass.flac", savings = 200),
            at = 99,
        )
        val merged = StemSilenceLogMerger.merge(existing, fresh, setOf("a/drums.flac", "a/bass.flac"))

        assertThat(merged.updatedAtEpochMs).isEqualTo(99)
        val drums = merged.entries.first { it.relPath == "a/drums.flac" }
        assertThat(drums.leadSilenceMs).isEqualTo(6_000)
        assertThat(drums.estimatedSavingsBytes).isEqualTo(700)
        assertThat(drums.status).isEqualTo("ignored") // user decision kept
        assertThat(drums.notes).isEqualTo("keep count-in")
        val bass = merged.entries.first { it.relPath == "a/bass.flac" }
        assertThat(bass.status).isEqualTo("candidate")
        assertThat(bass.notes).isEqualTo("check tail")
    }

    @Test
    fun `automatic ignored status is recomputed`() {
        val existing = log(entry("a/fx.flac", savings = 0, status = "ignored"))
        val fresh = log(entry("a/fx.flac", savings = 900))
        val merged = StemSilenceLogMerger.merge(existing, fresh, setOf("a/fx.flac"))
        assertThat(merged.entries.single().status).isEqualTo("candidate")
    }

    @Test
    fun `entries for deleted files are dropped`() {
        val existing = log(
            entry("a/gone.flac", savings = 100, status = "trimmed", notes = "x"),
            entry("a/keys.flac", savings = 100),
        )
        val fresh = log(entry("a/keys.flac", savings = 120))
        val merged = StemSilenceLogMerger.merge(existing, fresh, setOf("a/keys.flac"))
        assertThat(merged.entries.map { it.relPath }).containsExactly("a/keys.flac")
    }

    @Test
    fun `a trimmed file that no longer measures silence stays listed, a plain one is dropped`() {
        val existing = log(
            entry("a/vox.flac", savings = 400, status = "trimmed"),
            entry("a/gtr.flac", savings = 400),
        )
        val fresh = log() // neither file has silence any more
        val merged = StemSilenceLogMerger.merge(existing, fresh, setOf("a/vox.flac", "a/gtr.flac"))
        assertThat(merged.entries.map { it.relPath }).containsExactly("a/vox.flac")
        assertThat(merged.entries.single().status).isEqualTo("trimmed")
    }

    @Test
    fun `merged entries are ordered by savings`() {
        val existing = log(entry("a/x.flac", savings = 10, status = "trimmed"))
        val fresh = log(entry("a/y.flac", savings = 5), entry("a/z.flac", savings = 50))
        val merged = StemSilenceLogMerger.merge(existing, fresh, setOf("a/x.flac", "a/y.flac", "a/z.flac"))
        assertThat(merged.entries.map { it.relPath }).containsExactly("a/z.flac", "a/x.flac", "a/y.flac").inOrder()
    }

    @Test
    fun `an empty audit run keeps the existing log instead of wiping user state`() {
        val existing = log(entry("a/vox.flac", savings = 400, status = "trimmed", notes = "done by hand"))
        val merged = StemSilenceLogMerger.merge(existing, log(at = 99), emptySet())
        assertThat(merged).isEqualTo(existing)
    }
}
