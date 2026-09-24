package dev.trackforge.player.core.data.output

import android.content.Context
import android.media.AudioManager
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.PlaylistRepository
import dev.trackforge.player.core.data.PrivacyFilter
import dev.trackforge.player.core.data.playback.ApplicationScope
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.settings.DeviceRule
import dev.trackforge.player.core.settings.DeviceRules
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * §17 per-device connect/disconnect: auto-resume / autoplay after delay, pause on disconnect
 * with reconnect grace (position already held by the queue).
 */
@Singleton
class DeviceAutomationController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val monitor: AudioRouteMonitor,
    private val settings: SettingsRepository,
    private val playback: PlaybackController,
    private val library: LibraryRepository,
    private val playlists: PlaylistRepository,
    private val privacy: PrivacyController,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var started = false
    private var lastKey: String = "SPEAKER"
    private var connectJob: Job? = null
    private var disconnectJob: Job? = null
    private var playingAtDisconnect = false

    fun start() {
        if (started) return
        started = true
        lastKey = monitor.deviceKey.value
        scope.launch {
            monitor.deviceKey.drop(1).collect { to ->
                val from = lastKey
                lastKey = to
                onRoute(from, to)
            }
        }
    }

    private fun onRoute(from: String, to: String) {
        if (DeviceRules.isDisconnect(from, to)) {
            connectJob?.cancel()
            scheduleDisconnectPause()
        }
        if (DeviceRules.isConnect(from, to)) {
            disconnectJob?.cancel()
            scheduleConnect(to)
        }
    }

    private fun scheduleDisconnectPause() {
        disconnectJob?.cancel()
        disconnectJob = scope.launch {
            val pause = settings.observeValue(SettingsKeys.PAUSE_ON_DISCONNECT).first() != "false"
            if (!pause) return@launch
            val grace = settings.observeValue(SettingsKeys.RECONNECT_GRACE_SEC).first().toIntOrNull() ?: 15
            delay(grace.coerceIn(0, 60) * 1_000L)
            if (DeviceRules.isExternal(monitor.deviceKey.value)) return@launch
            playingAtDisconnect = playback.session.value.isPlaying || playback.session.value.playWhenReady
            if (playingAtDisconnect) {
                Timber.i("Pause on disconnect after grace")
                playback.pause()
            }
        }
    }

    private fun scheduleConnect(deviceKey: String) {
        connectJob?.cancel()
        connectJob = scope.launch {
            val rules = DeviceRules.parse(settings.observeValue(SettingsKeys.PER_DEVICE_RULES).first())
            val rule = DeviceRules.ruleFor(rules, deviceKey)
            delay(rule.delaySec * 1_000L)
            if (monitor.deviceKey.value != deviceKey) return@launch
            applyVolume(rule)
            when {
                rule.autoplay -> startSource(rule)
                rule.autoResume && playingAtDisconnect -> playback.play()
            }
            playingAtDisconnect = false
        }
    }

    private fun applyVolume(rule: DeviceRule) {
        val percent = rule.volumePercent ?: return
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max <= 0) return
        val index = (percent / 100f * max).toInt().coerceIn(0, max)
        try {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, index, 0)
        } catch (t: Throwable) {
            Timber.e(t, "volume preset failed")
        }
    }

    private suspend fun startSource(rule: DeviceRule) {
        when (rule.startSource) {
            DeviceRules.SOURCE_SHUFFLE_ALL -> {
                val songs = library.observeAllSongs().first()
                val folders = library.observeAllFolders().first()
                val visible = PrivacyFilter.visibleSongs(songs, folders, privacy.state.value.revealed)
                playback.playSongIds(
                    visible.map { it.id },
                    shuffle = true,
                    honorShuffleExclusions = true,
                )
            }
            DeviceRules.SOURCE_PLAYLIST -> {
                val lists = playlists.observePlaylists().first()
                val last = lists.maxByOrNull { it.updatedAt } ?: lists.firstOrNull() ?: return
                val ids = playlists.observeItems(last.id).first().mapNotNull { it.song?.id }
                if (ids.isNotEmpty()) playback.playSongIds(ids)
            }
            else -> playback.play()
        }
    }
}
