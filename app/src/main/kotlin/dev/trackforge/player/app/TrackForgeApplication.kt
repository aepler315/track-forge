package dev.trackforge.player.app

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.StrictMode
import coil.ImageLoader
import coil.ImageLoaderFactory
import dev.trackforge.player.core.data.art.EmbeddedArtReader
import dev.trackforge.player.app.art.EmbeddedArtFetcher
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import dev.trackforge.player.app.playback.PlaybackServiceConnector
import dev.trackforge.player.app.widget.WidgetUpdater
import dev.trackforge.player.app.shortcuts.LauncherShortcuts
import dev.trackforge.player.core.data.output.AudioFocusController
import dev.trackforge.player.core.data.output.DeviceAutomationController
import dev.trackforge.player.core.data.output.OutputRouteController
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.data.playback.ApplicationScope
import dev.trackforge.player.core.data.playback.NativeLibraryPreload
import dev.trackforge.player.core.data.scan.LibraryChangeWatcher
import dev.trackforge.player.core.data.secrets.SecretStore
import dev.trackforge.player.core.data.scan.LibraryScanTriggers
import dev.trackforge.player.core.data.stats.StatsScheduler
import dev.trackforge.player.core.data.search.SearchIndexMaintainer
import dev.trackforge.player.core.data.tags.TagBackupStore
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import dev.trackforge.player.core.data.maintenance.AppLogController
import timber.log.Timber
import javax.inject.Inject

@HiltAndroidApp
class TrackForgeApplication : Application(), Configuration.Provider, ImageLoaderFactory {

    @Inject lateinit var workerFactory: HiltWorkerFactory

    /** Eagerly inject so the Media3 service is started when a current track exists. */
    @Inject lateinit var playbackServiceConnector: PlaybackServiceConnector

    /** Route change → output profile + Oboe stream rebuild (§8.6 / §12). */
    @Inject lateinit var outputRouteController: OutputRouteController

    /** Home-screen widgets follow the playback session (§18.7). */
    @Inject lateinit var widgetUpdater: WidgetUpdater

    /** §16 session: auto-hide private folders on screen off. */
    @Inject lateinit var privacyController: PrivacyController

    @Inject lateinit var deviceAutomation: DeviceAutomationController

    @Inject lateinit var audioFocus: AudioFocusController

    @Inject lateinit var launcherShortcuts: LauncherShortcuts

    /** Nightly §14 daily_stats rollup from play_events. */
    @Inject lateinit var statsScheduler: StatsScheduler

    @Inject lateinit var scanTriggers: LibraryScanTriggers

    /** §5 / §19.1 FileObserver + MediaStore watch → rescan. */
    @Inject lateinit var libraryChangeWatcher: LibraryChangeWatcher

    @Inject lateinit var settings: SettingsRepository

    /** §4 [R4-15]: M1 plaintext secrets move out of the settings table at launch (M2-A4). */
    @Inject lateinit var secretStore: SecretStore

    /** §19.15 Logging (BN-266): buffers redacted log lines while advanced.logging is on. */
    @Inject lateinit var appLog: AppLogController

    @Inject lateinit var searchIndex: SearchIndexMaintainer

    @Inject lateinit var tagBackups: TagBackupStore

    /** Lazy: covers are first needed when a song is shown. */
    @Inject lateinit var embeddedArt: dagger.Lazy<EmbeddedArtReader>

    @Inject @ApplicationScope lateinit var appScope: CoroutineScope

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) privacyController.onScreenOff()
        }
    }

    /** Coil's app-wide loader, which also reads covers out of audio files (§15, BN-464). */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .components {
            add(EmbeddedArtFetcher.Keys)
            add(EmbeddedArtFetcher.Factory(embeddedArt))
        }
        .build()

    override fun onCreate() {
        // §21.1 [R21.1-10] / BN-210: System.loadLibrary for the engine runs on its own thread,
        // overlapping injection and the first frame, instead of on the first main-thread engine call.
        NativeLibraryPreload.start()
        // §21.1 [R21.1-10]: main-thread disk/network I/O is flagged in debug builds. Installed
        // before super.onCreate() so Hilt's eager graph (DB open, settings) is covered. Log
        // penalty only for now (BN-106): the first emulator run must count, not crash.
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().detectNetwork()
                    .penaltyLog().build(),
            )
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder().detectLeakedClosableObjects().detectLeakedSqlLiteObjects()
                    .penaltyLog().build(),
            )
        }
        super.onCreate()
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }
        // Touch the field so R8/Hilt cannot treat the injection as unused.
        playbackServiceConnector
        widgetUpdater
        appLog.start()
        outputRouteController.start()
        deviceAutomation.start()
        audioFocus.start()
        launcherShortcuts.publish()
        statsScheduler.start()
        libraryChangeWatcher.start()
        appScope.launch {
            // R19.10-02: the upgrade deletes any stored meta.geniusKey (and other removed keys).
            try {
                settings.purgeRemovedKeys()
            } catch (t: Throwable) {
                Timber.e(t, "Purging removed settings failed")
            }
            try {
                secretStore.migrateFromSettings(settings)
            } catch (t: Throwable) {
                Timber.e("Moving legacy secrets failed: %s", t.javaClass.simpleName)
            }
        }
        // One-shot work the v13 migration leaves behind (BN-400): fill the search index, move tag
        // backups to files. Both are no-ops once done, and both also run on first use.
        appScope.launch {
            try {
                searchIndex.ensureBuilt()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Building the search index failed")
            }
            try {
                tagBackups.relocateLegacy()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Moving tag backups to files failed")
            }
        }
        // §5 R5-04 availability reconcile + throttled scan-on-launch (quick, KEEP), and a
        // debounced quick scan whenever a §19.1 scanner-rule setting changes.
        scanTriggers.onLaunch()
        scanTriggers.observeScannerRules()
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(screenOffReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(screenOffReceiver, filter)
        }
    }

    // ScanWorker is a @HiltWorker (core:data); this replaces WorkManager's default
    // no-arg factory so its constructor-injected dependencies resolve at run time.
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()
}
