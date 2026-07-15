package dev.trackforge.player.app

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import dev.trackforge.player.app.playback.PlaybackServiceConnector
import dev.trackforge.player.core.data.output.OutputRouteController
import timber.log.Timber
import javax.inject.Inject

@HiltAndroidApp
class TrackForgeApplication : Application(), Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory

    /** Eagerly inject so the Media3 service is started when a current track exists. */
    @Inject lateinit var playbackServiceConnector: PlaybackServiceConnector

    /** Route change → output profile + Oboe stream rebuild (§8.6 / §12). */
    @Inject lateinit var outputRouteController: OutputRouteController

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }
        // Touch the field so R8/Hilt cannot treat the injection as unused.
        playbackServiceConnector
        outputRouteController.start()
    }

    // ScanWorker is a @HiltWorker (core:data); this replaces WorkManager's default
    // no-arg factory so its constructor-injected dependencies resolve at run time.
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()
}
