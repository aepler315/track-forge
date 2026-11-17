package dev.trackforge.player.core.data.output

import dev.trackforge.player.core.common.ReplayGain
import dev.trackforge.player.core.data.eq.EqPresetStore
import dev.trackforge.player.core.data.eq.EqSwapGeneration
import dev.trackforge.player.core.data.eq.ReverbEditSession
import dev.trackforge.player.core.data.eq.ReverbPresetStore
import dev.trackforge.player.core.model.OutputProfile
import dev.trackforge.player.core.model.PracticeState
import dev.trackforge.player.core.model.ReverbPreset
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.settings.SettingsRepository
import dev.trackforge.player.engine.audio.DspConfig
import dev.trackforge.player.engine.audio.EqBandType
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Builds a [DspConfig] from song tags + global settings + the active [OutputProfile]
 * + optional [PracticeState] stretch/pitch.
 * Used by prepare-time DSP, route-change and live settings re-apply so all paths stay in sync.
 *
 * Profile precedence (§12 R12-21, §19.4 R19.4-01, §21.3 R21.3-20):
 * - a bound EQ / reverb preset overrides the global §19.5 toggle (on even when the global is off);
 *   an unbound field follows the global toggle and the global working set;
 * - a non-null `limiterOn` overrides the global `audio.limiter`; null follows it;
 * - profiles carry no volume (R12-18): output gain stays unity, volume is the device rule's
 *   STREAM_MUSIC percent (§17).
 */
@Singleton
class PlaybackDspBuilder @Inject constructor(
    private val settings: SettingsRepository,
    private val eqPresets: EqPresetStore,
    private val reverbPresets: ReverbPresetStore,
    /** §12 R12-15 EQ swap generation; process-wide in the app (Hilt singleton). */
    private val eqSwaps: EqSwapGeneration = EqSwapGeneration(),
) {
    /**
     * [albumContext] is the §8.8 R8.8-01 Smart ReplayGain context of [song] (album playback
     * context, or adjacent queue rows on the same album key); null = unknown (legacy rule).
     */
    suspend fun build(
        song: Song?,
        profile: OutputProfile?,
        practice: PracticeState? = null,
        albumContext: Boolean? = null,
    ): DspConfig {
        val mode = ReplayGain.parseMode(settings.observeValue("audio.replayGainMode").first())
        val rg = if (song != null) {
            ReplayGain.resolve(
                mode = mode,
                trackGainDb = song.rgTrackGain,
                trackPeak = song.rgTrackPeak,
                albumGainDb = song.rgAlbumGain,
                albumPeak = song.rgAlbumPeak,
                r128TrackGainDb = song.r128TrackGain,
                r128AlbumGainDb = song.r128AlbumGain,
                r128Enabled = settings.observeValue("audio.r128Support").first()
                    .toBooleanStrictOrNull() ?: true,
                isOpus = song.codec.equals("opus", ignoreCase = true),
                albumContext = albumContext,
            )
        } else {
            ReplayGain.Result(0f, null, false)
        }
        val basePreamp = ReplayGain.preampDb(
            hasData = rg.hasData,
            rgPreampDb = settings.observeValue("audio.rgPreampDb").first().toFloatOrNull() ?: 0f,
            noRgPreampDb = settings.observeValue("audio.noRgPreampDb").first().toFloatOrNull() ?: 0f,
        )
        val profileOffset = profile?.rgPreampOffsetDb ?: 0f
        val bitDepthRaw = settings.observeValue("audio.bitDepth").first()
        val outputBits = when (bitDepthRaw) {
            "16" -> 16
            "24" -> 24
            "32f" -> 32
            else -> 0
        }
        val globalLimiterOn = settings.observeValue("audio.limiter").first().toBooleanStrictOrNull() ?: true
        val globalEqOn = settings.observeValue("eq.enabled").first().toBooleanStrictOrNull() ?: false
        val boundEq = profile?.eqPresetId?.takeIf { it.isNotBlank() }?.let { eqPresets.getById(it) }
        val eqOn = boundEq != null || globalEqOn
        val eqSource = when {
            boundEq != null -> boundEq
            globalEqOn -> eqPresets.getWorking()
            else -> null
        }

        val eqEnabled = eqOn && eqSource != null
        val eqBands = eqSource?.let { EqPresetStore.toEngineBands(it.bands) }.orEmpty()
        // R12-15: a changed EQ shape (on/off, source preset, band count / types / enabled) is a
        // chain swap; drags and numeric edits keep the shape and ramp.
        val eqSwapGen = eqSwaps.forStructure(
            EqShape(
                enabled = eqEnabled,
                source = when {
                    !eqEnabled -> "off"
                    boundEq != null -> "preset:" + boundEq.id.lowercase()
                    else -> "working"
                },
                bands = if (eqEnabled) eqBands.map { it.type to it.enabled } else emptyList(),
            ),
        )

        val globalRevOn = settings.observeValue("reverb.enabled").first().toBooleanStrictOrNull() ?: false
        val boundRev = profile?.reverbPresetId?.takeIf { it.isNotBlank() }
            ?.let { reverbPresets.getById(it) }
        val revOn = boundRev != null || globalRevOn
        // One clamp for what plays and what the reverb editor stores (ReverbEditSession.clamp).
        val revSource: ReverbPreset? = when {
            boundRev != null -> boundRev
            globalRevOn -> reverbPresets.getWorking()
            else -> null
        }?.let(ReverbEditSession::clamp)

        return DspConfig(
            trimDb = practice?.trimDb?.coerceIn(-15f, 15f) ?: 0f,
            rgGainDb = rg.gainDb,
            // 0 = unknown peak: native clip protection then relies on the limiter (R8.8-03).
            rgPeak = rg.peak?.takeIf { it > 0f } ?: 0f,
            rgPreampDb = basePreamp + profileOffset,
            clipProtection = settings.observeValue("audio.clipProtection").first()
                .toBooleanStrictOrNull() ?: true,
            eqEnabled = eqEnabled,
            eqPreampDb = eqSource?.preampDb ?: 0f,
            eqBands = eqBands,
            eqSwapGen = eqSwapGen,
            limiterOn = profile?.limiterOn ?: globalLimiterOn,
            limiterCeilingDb = settings.observeValue("audio.limiterCeilingDb").first()
                .toFloatOrNull() ?: -0.5f,
            ditherOn = settings.observeValue("audio.dither").first().toBooleanStrictOrNull() ?: true,
            outputBitDepth = outputBits,
            // R12-18: no per-profile volume; system STREAM_MUSIC is the only volume control.
            masterVolume = 1f,
            sampleRate = song?.sampleRate?.takeIf { it > 0 } ?: 48000,
            balance = profile?.balance?.coerceIn(-1f, 1f) ?: 0f,
            width = profile?.width?.coerceIn(0f, 2f) ?: 1f,
            mono = profile?.mono ?: false,
            reverbEnabled = revOn && revSource != null,
            reverbDecaySec = revSource?.decaySec ?: 1.5f,
            reverbPreDelayMs = revSource?.preDelayMs ?: 20f,
            reverbDamping = revSource?.damping ?: 0.5f,
            // §12 R12-07 physical units: preset size and HF cutoff (legacy 0–1 damping is
            // migrated on read, so the engine's own legacy path is no longer used).
            reverbSize = revSource?.size ?: ReverbPreset.DEFAULT_SIZE,
            reverbDampingHz = revSource?.effectiveDampingHz ?: 0f,
            reverbDiffusion = revSource?.diffusion ?: 0.7f,
            reverbWet = revSource?.wet ?: 0.25f,
            reverbDry = revSource?.dry ?: 1f,
            reverbWetLowCutHz = revSource?.wetLowCutHz ?: 80f,
            tempoRatio = ((practice?.speedPct ?: 100) / 100f).coerceIn(0.25f, 2f),
            pitchSemitones = (practice?.pitchSemitones ?: 0).toFloat().coerceIn(-12f, 12f),
            pitchCents = (practice?.pitchCents ?: 0).toFloat().coerceIn(-100f, 100f),
            formantPreserve = practice?.formantPreserve
                ?: (settings.observeValue("practice.formantPreserve").first()
                    .toBooleanStrictOrNull() ?: true),
        )
    }

    /** Structural shape of the EQ for [EqSwapGeneration.forStructure]. */
    private data class EqShape(val enabled: Boolean, val source: String, val bands: List<Pair<EqBandType, Boolean>>)

    /** Global sample-rate policy from settings, overridden by profile when set. */
    suspend fun sampleRatePolicyHz(profile: OutputProfile?): Int? {
        profile?.sampleRateOverride?.takeIf { it > 0 }?.let { return it }
        val raw = settings.observeValue("audio.sampleRate").first()
        return when (raw) {
            "match_source", "" -> null
            else -> raw.toIntOrNull()?.takeIf { it > 0 }
        }
    }
}
