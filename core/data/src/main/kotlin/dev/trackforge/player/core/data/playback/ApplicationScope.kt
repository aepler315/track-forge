package dev.trackforge.player.core.data.playback

import javax.inject.Qualifier

/** Process-lifetime coroutine scope for engine tickers and playback orchestration. */
@Qualifier
@Retention(AnnotationRetention.RUNTIME)
annotation class ApplicationScope
