package dev.trackforge.player.feature.settings

import dev.trackforge.player.core.data.eq.ReverbEditSession
import dev.trackforge.player.core.data.eq.ReverbEditTarget
import dev.trackforge.player.core.model.ReverbPreset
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

/** Reverb editor state: what is heard ([current]) and the Revert point ([baseline]). */
data class ReverbEditorModel(
    val baseline: ReverbPreset,
    val current: ReverbPreset = baseline,
) {
    val dirty: Boolean get() = !ReverbEditSession.sameSound(baseline, current)

    fun edit(transform: (ReverbPreset) -> ReverbPreset) = copy(current = transform(current))

    /** Takes [preset]'s sound; the current name stays (the target keeps its identity). */
    fun loadSound(preset: ReverbPreset) = copy(current = preset.copy(id = current.id, name = current.name, builtIn = false))

    fun commit() = copy(baseline = current)

    fun revert() = copy(current = baseline)
}

/**
 * Live preview for the reverb editor (§19.5, §12 [R12-22], BN-164), the reverb twin of
 * [EqEditorController]: every change of the heard parameters is written to the
 * [ReverbEditSession] target at most every [throttleMs] (the latest value always lands), and
 * `DspSettingsObserver` re-applies DSP on each write. Android-free, so it is unit-tested directly.
 */
class ReverbEditorController(
    private val scope: CoroutineScope,
    private val session: ReverbEditSession,
    private val throttleMs: Long = EqEditorController.PREVIEW_THROTTLE_MS,
    /** Outlives [scope] (the app scope in production) so [close] can land the last edit. */
    private val flushScope: CoroutineScope = scope,
) {
    private val _model = MutableStateFlow(ReverbEditorModel(session.snapshot))
    val model: StateFlow<ReverbEditorModel> = _model.asStateFlow()

    private val _target = MutableStateFlow(session.target)
    val target: StateFlow<ReverbEditTarget> = _target.asStateFlow()

    private val lock = Mutex()

    /** Last value handed to the session (or the entry state); guarded by [lock]. */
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

    fun mutate(transform: (ReverbEditorModel) -> ReverbEditorModel) {
        _model.value = transform(_model.value)
    }

    /** Save: the heard parameters become the Revert point (they are already live). */
    fun save() = mutate { it.commit() }

    /** Revert: the Revert point back in the model and in storage (undoing a built-in fork). */
    fun revert(): Job = scope.launch {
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

    /** Stops the preview loop and writes the heard value if the throttle still held it back. */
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
}
