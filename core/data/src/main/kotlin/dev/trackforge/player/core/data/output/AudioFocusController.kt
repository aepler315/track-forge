package dev.trackforge.player.core.data.output

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.core.data.playback.ApplicationScope
import dev.trackforge.player.core.data.playback.FocusGate
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * §9 R9-24 / §9.2 / §19.12 audio focus. Focus is requested *before* transport starts through the
 * [FocusGate] hook (denial keeps playWhenReady false). Plain transient loss pauses; may-duck loss
 * ducks (engine output gain via [OutputGainMixer], platform auto-duck disabled) or pauses per the
 * setting; calls always pause and resume afterwards per Resume after call.
 */
@Singleton
class AudioFocusController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val playback: PlaybackController,
    private val gain: OutputGainMixer,
    private val settings: SettingsRepository,
    @ApplicationScope private val scope: CoroutineScope,
) : AudioManager.OnAudioFocusChangeListener, FocusGate {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var started = false
    private var held = false
    private var ducked = false
    private var pausedForFocus = false
    private var pausedForCall = false
    private val focusRequest: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setOnAudioFocusChangeListener(this)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build(),
        )
        // R9.2-02: never let the platform auto-duck; the Duck level is applied as engine gain.
        .setWillPauseWhenDucked(true)
        .build()

    fun start() {
        if (started) return
        started = true
        playback.attachFocusGate(this)
        registerModeListener()
        scope.launch {
            playback.session.map { it.isPlaying }.distinctUntilChanged().collect { playing ->
                if (playing) {
                    if (!held) request()
                } else if (!pausedForFocus) {
                    abandon()
                }
            }
        }
    }

    /** [FocusGate]: request AUDIOFOCUS_GAIN before the engine starts (idempotent while held). */
    override fun requestFocus(): Boolean {
        if (held) return true
        pausedForFocus = false
        pausedForCall = false
        return request()
    }

    override fun onAudioFocusChange(focusChange: Int) {
        scope.launch {
            when (focusChange) {
                AudioManager.AUDIOFOCUS_GAIN -> onGain()
                AudioManager.AUDIOFOCUS_LOSS -> {
                    pausedForFocus = playback.session.value.isPlaying || playback.session.value.playWhenReady
                    pausedForCall = FocusPolicy.isCallMode(audioManager.mode)
                    unduck()
                    playback.pause()
                    held = false
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> onTransient(canDuck = false)
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> onTransient(canDuck = true)
            }
        }
    }

    private suspend fun onTransient(canDuck: Boolean) {
        val setting = settings.observeValue(SettingsKeys.TRANSIENT_FOCUS).first()
        when (FocusPolicy.onTransientLoss(canDuck, setting, audioManager.mode)) {
            FocusPolicy.TransientAction.DUCK -> {
                val db = settings.observeValue(SettingsKeys.DUCK_LEVEL_DB).first().toFloatOrNull() ?: -12f
                gain.setFocusDuckDb(db)
                ducked = true
            }
            FocusPolicy.TransientAction.PAUSE -> pauseForInterruption(call = false)
            FocusPolicy.TransientAction.PAUSE_FOR_CALL -> pauseForInterruption(call = true)
        }
    }

    private fun pauseForInterruption(call: Boolean) {
        val wasActive = playback.session.value.isPlaying || playback.session.value.playWhenReady
        // Keep an earlier suppression (e.g. ringing → in call) instead of overwriting it with false.
        pausedForFocus = pausedForFocus || wasActive
        pausedForCall = pausedForCall || call
        unduck()
        if (wasActive) playback.pause()
    }

    private suspend fun onGain() {
        unduck()
        val resume = FocusPolicy.shouldResume(
            pausedForFocus = pausedForFocus,
            pausedForCall = pausedForCall,
            resumeAfterCall = settings.observeValue(SettingsKeys.RESUME_AFTER_CALL).first() != "false",
            resumeAfterInterruption =
                settings.observeValue(SettingsKeys.RESUME_AFTER_INTERRUPTION).first() != "false",
        )
        pausedForFocus = false
        pausedForCall = false
        held = true
        if (resume) playback.play()
    }

    /**
     * API 31+: a call can start without a further focus callback (focus already lost transiently
     * for a ringtone, or held by a VoIP app). Pause when the mode turns into a call while playing.
     */
    private fun registerModeListener() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        try {
            audioManager.addOnModeChangedListener(context.mainExecutor) { mode ->
                if (FocusPolicy.isCallMode(mode) && playback.session.value.isPlaying) {
                    scope.launch { pauseForInterruption(call = true) }
                }
            }
        } catch (t: Throwable) {
            Timber.w(t, "OnModeChangedListener unavailable")
        }
    }

    private fun unduck() {
        if (ducked) {
            gain.setFocusDuckDb(0f)
            ducked = false
        }
    }

    private fun request(): Boolean {
        val result = audioManager.requestAudioFocus(focusRequest)
        held = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!held) Timber.w("Audio focus denied")
        return held
    }

    private fun abandon() {
        if (!held) return
        audioManager.abandonAudioFocusRequest(focusRequest)
        held = false
        unduck()
    }
}
