package dev.trackforge.player.feature.settings

import dev.trackforge.player.core.data.eq.EqEditSession
import dev.trackforge.player.core.data.eq.EqEditTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Live preview for the band editor (§19.5, BN-083): holds the [EqEditorModel] and writes the heard
 * slot to the [EqEditSession] target at most every [throttleMs] (the latest value always lands).
 * `DspSettingsObserver` re-applies DSP on each write. Android-free, so it is unit-tested directly.
 */
class EqEditorController(
    private val scope: CoroutineScope,
    private val session: EqEditSession,
    private val throttleMs: Long = PREVIEW_THROTTLE_MS,
    /**
     * Outlives [scope] (the app scope in production) so [close] can land the last edit after the
     * ViewModel scope is cancelled. Without it, an edit made less than [throttleMs] before Back was
     * shown in the editor but never written.
     */
    private val flushScope: CoroutineScope = scope,
) {
    private val _model = MutableStateFlow(EqEditorModel(session.snapshot))
    val model: StateFlow<EqEditorModel> = _model.asStateFlow()

    private val _target = MutableStateFlow(session.target)
    val target: StateFlow<EqEditTarget> = _target.asStateFlow()

    private val lock = Mutex()

    /** Last heard-slot value handed to the session (or the entry state); guarded by [lock]. */
    private var lastSent = session.snapshot
    private val previewJob: Job = scope.launch {
        _model.map { it.current }
            .distinctUntilChanged()
            .drop(1) // opening the editor writes nothing
            .conflate()
            .collect { preset ->
                lock.withLock {
                    // A value taken before a Revert must not land after it (it would re-fork).
                    if (preset == _model.value.current) {
                        session.push(preset)
                        lastSent = preset
                    }
                }
                _target.value = session.target
                delay(throttleMs)
            }
    }

    fun mutate(transform: (EqEditorModel) -> EqEditorModel) {
        _model.value = transform(_model.value)
    }

    /** Save: the heard slot becomes the Revert point (it is already live). */
    fun save() = mutate { it.commit() }

    /** Revert: entry state back in the model and in storage (undoing a built-in fork). */
    fun revert(): Job = scope.launch {
        // Storage must follow the model even if the screen closes mid-revert (a half-done revert
        // could leave a built-in fork bound).
        withContext(NonCancellable) {
            lock.withLock {
                val reverted = _model.value.revert()
                _model.value = reverted
                session.revert(to = reverted.baseline)
                lastSent = reverted.current
                _target.value = session.target
            }
        }
    }

    /**
     * Stops the preview loop and writes the heard slot if the throttle was still holding it back
     * (the session skips the write when it already landed). Called from `onCleared`.
     */
    fun close(): Job {
        previewJob.cancel()
        return flushScope.launch {
            withContext(NonCancellable) {
                lock.withLock {
                    val current = _model.value.current
                    if (current != lastSent) {
                        session.push(current)
                        lastSent = current
                    }
                }
            }
        }
    }

    companion object {
        const val PREVIEW_THROTTLE_MS = 50L
    }
}
