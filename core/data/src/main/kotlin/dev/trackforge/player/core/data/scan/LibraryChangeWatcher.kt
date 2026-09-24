package dev.trackforge.player.core.data.scan

import android.content.Context
import android.database.ContentObserver
import android.os.Environment
import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.playback.ApplicationScope
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * §5 change watching: FileObserver on primary-external trees, MediaStore ContentObserver
 * otherwise. Honors [SettingsKeys.WATCH_FOR_CHANGES] and per-root [Root.watch].
 */
@Singleton
class LibraryChangeWatcher @Inject constructor(
    @ApplicationContext private val context: Context,
    private val library: LibraryRepository,
    private val settings: SettingsRepository,
    private val scanScheduler: ScanScheduler,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val rebuildMutex = Mutex()
    private val coordinator = LibraryWatchCoordinator(
        scan = { scanScheduler.scanNow() },
        scope = scope,
    )
    private val fileWatchers = mutableListOf<RecursiveTreeWatcher>()
    private var mediaRegistered = false
    private var started = false

    private val mediaObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = coordinator.onEvent()
        override fun onChange(selfChange: Boolean, uri: android.net.Uri?) = coordinator.onEvent()
    }

    fun start() {
        if (started) return
        started = true
        scope.launch {
            combine(
                settings.observeValue(SettingsKeys.WATCH_FOR_CHANGES),
                library.observeRoots(),
            ) { raw, roots -> raw to roots }
                .collect { (raw, roots) ->
                    rebuild(WatchPolicy.isGlobalWatchEnabled(raw), roots)
                }
        }
    }

    private suspend fun rebuild(globalEnabled: Boolean, roots: List<Root>) {
        rebuildMutex.withLock {
            withContext(Dispatchers.IO) {
                stopAllLocked(cancelPending = !globalEnabled)
                if (!globalEnabled) return@withContext
                val primary = primaryStoragePath()
                var needMedia = false
                for (root in WatchPolicy.watchableRoots(roots, globalEnabled = true)) {
                    val path = WatchPolicy.resolvePrimaryPath(root.treeUri, primary)
                    if (path != null) {
                        val watcher = RecursiveTreeWatcher(path, coordinator)
                        val count = watcher.start()
                        if (count > 0) {
                            fileWatchers += watcher
                        } else {
                            watcher.stop()
                            needMedia = true
                        }
                    } else {
                        needMedia = true
                    }
                }
                if (needMedia) registerMediaStoreLocked()
                Timber.d(
                    "Library watch rebuilt: fileTrees=%d mediaStore=%s roots=%d",
                    fileWatchers.size,
                    needMedia,
                    roots.size,
                )
            }
        }
    }

    private fun stopAllLocked(cancelPending: Boolean) {
        if (cancelPending) coordinator.cancel()
        fileWatchers.forEach { it.stop() }
        fileWatchers.clear()
        if (mediaRegistered) {
            try {
                context.contentResolver.unregisterContentObserver(mediaObserver)
            } catch (t: Throwable) {
                Timber.w(t, "MediaStore observer unregister failed")
            }
            mediaRegistered = false
        }
    }

    private fun registerMediaStoreLocked() {
        if (mediaRegistered) return
        context.contentResolver.registerContentObserver(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            true,
            mediaObserver,
        )
        mediaRegistered = true
    }

    @Suppress("DEPRECATION")
    private fun primaryStoragePath(): String =
        Environment.getExternalStorageDirectory().absolutePath
}

/** One [FileObserver] per directory so nested creates/deletes are visible (inotify is not recursive). */
@Suppress("DEPRECATION")
private class RecursiveTreeWatcher(
    private val rootPath: String,
    private val coordinator: LibraryWatchCoordinator,
) {
    private val lock = Any()
    private val observers = LinkedHashMap<String, FileObserver>()

    fun start(): Int = synchronized(lock) {
        val root = File(rootPath)
        if (!root.isDirectory) return 0
        try {
            root.walkTopDown().forEach { file ->
                if (file.isDirectory) watchDir(file)
            }
        } catch (t: Throwable) {
            Timber.w(t, "Failed walking %s for FileObserver", rootPath)
            return observers.size
        }
        observers.size
    }

    fun stop() = synchronized(lock) {
        observers.values.forEach { observer ->
            try {
                observer.stopWatching()
            } catch (_: Throwable) {
            }
        }
        observers.clear()
    }

    private fun watchDir(dir: File) {
        val path = dir.absolutePath
        if (path in observers) return
        val observer = object : FileObserver(path, EVENT_MASK) {
            override fun onEvent(event: Int, child: String?) {
                handle(path, event, child)
            }
        }
        try {
            observer.startWatching()
            observers[path] = observer
        } catch (t: Throwable) {
            Timber.w(t, "FileObserver.startWatching failed for %s", path)
        }
    }

    private fun handle(dirPath: String, event: Int, child: String?) = synchronized(lock) {
        val kind = event and FileObserver.ALL_EVENTS
        if (kind == 0) return
        val full = if (child.isNullOrEmpty()) dirPath else "$dirPath${File.separator}$child"
        when (kind) {
            FileObserver.CREATE, FileObserver.MOVED_TO -> {
                val created = File(full)
                if (created.isDirectory) watchDir(created)
            }
            FileObserver.DELETE, FileObserver.MOVED_FROM,
            FileObserver.DELETE_SELF, FileObserver.MOVE_SELF,
            -> unwatchTree(full)
        }
        coordinator.onEvent()
    }

    private fun unwatchTree(path: String) {
        val prefix = path + File.separator
        val gone = observers.keys.filter { it == path || it.startsWith(prefix) }
        for (key in gone) {
            observers.remove(key)?.stopWatching()
        }
    }

    companion object {
        private const val EVENT_MASK =
            FileObserver.CREATE or
                FileObserver.DELETE or
                FileObserver.DELETE_SELF or
                FileObserver.MOVED_FROM or
                FileObserver.MOVED_TO or
                FileObserver.MOVE_SELF or
                FileObserver.CLOSE_WRITE or
                FileObserver.ATTRIB
    }
}
