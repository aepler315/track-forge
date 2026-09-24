package dev.trackforge.player.core.data.output

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.core.data.playback.ApplicationScope
import dev.trackforge.player.core.data.playback.AudioEngine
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
 * §17 / §19.12 audio focus: duck or pause on transient loss, resume after interruption / call.
 */
@Singleton
class AudioFocusController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val playback: PlaybackController,
    private val audioEngine: AudioEngine,
    private val settings: SettingsRepository,
    @ApplicationScope private val scope: CoroutineScope,
) : AudioManager.OnAudioFocusChangeListener {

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
        .setWillPauseWhenDucked(false)
        .build()

    fun start() {
        if (started) return
        started = true
        scope.launch {
            playback.session.map { it.isPlaying }.distinctUntilChanged().collect { playing ->
                if (playing) request() else if (!pausedForFocus) abandon()
            }
        }
    }

    override fun onAudioFocusChange(focusChange: Int) {
        scope.launch {
            when (focusChange) {
                AudioManager.AUDIOFOCUS_GAIN -> onGain()
                AudioManager.AUDIOFOCUS_LOSS -> {
                    pausedForFocus = playback.session.value.isPlaying || playback.session.value.playWhenReady
                    pausedForCall = inCall()
                    unduck()
                    playback.pause()
                    held = false
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK,
                -> onTransient()
            }
        }
    }

    private suspend fun onTransient() {
        val duck = settings.observeValue(SettingsKeys.TRANSIENT_FOCUS).first() != "pause"
        if (duck) {
            val db = settings.observeValue(SettingsKeys.DUCK_LEVEL_DB).first().toFloatOrNull() ?: -12f
            audioEngine.setDuckGainDb(db)
            ducked = true
        } else {
            pausedForFocus = playback.session.value.isPlaying || playback.session.value.playWhenReady
            pausedForCall = inCall()
            playback.pause()
        }
    }

    private suspend fun onGain() {
        unduck()
        val resume = if (pausedForCall) {
            settings.observeValue(SettingsKeys.RESUME_AFTER_CALL).first() != "false"
        } else {
            settings.observeValue(SettingsKeys.RESUME_AFTER_INTERRUPTION).first() != "false"
        }
        if (pausedForFocus && resume) playback.play()
        pausedForFocus = false
        pausedForCall = false
        request()
    }

    private fun unduck() {
        if (ducked) {
            audioEngine.setDuckGainDb(0f)
            ducked = false
        }
    }

    private fun request() {
        val result = audioManager.requestAudioFocus(focusRequest)
        held = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!held) Timber.w("Audio focus denied")
    }

    private fun abandon() {
        if (!held) return
        audioManager.abandonAudioFocusRequest(focusRequest)
        held = false
        unduck()
    }

    private fun inCall(): Boolean {
        val mode = audioManager.mode
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
    }
}
