package dev.trackforge.player.core.data.scan

import dev.trackforge.player.core.data.playback.ApplicationScope
import dev.trackforge.player.core.database.dao.RootDao
import dev.trackforge.player.core.model.RootAvailability
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * App-level scan triggers (§5 R5-04, R5-13, §19.1 Scan on launch, scanner-rule settings).
 *
 * - [onLaunch]: reconciles every enabled root's availability against the persisted grants and
 *   mounted volumes (R5-04), restores readable non-OK roots to OK ([RootRecovery]), starts the
 *   volume-mount recovery trigger, then enqueues the scan-on-launch QUICK scan with KEEP —
 *   throttled by the newest `roots.lastSeenAt`, so service/widget process starts right after a
 *   scan do not rescan.
 * - [observeScannerRules]: a change to a §19.1 scanner-rule setting (.nomedia, ignore
 *   patterns, minimum duration, cue split/hide, matcher suffixes / lenient track numbers)
 *   enqueues one debounced QUICK scan.
 */
@Singleton
class LibraryScanTriggers @Inject constructor(
    private val settings: SettingsRepository,
    private val rootDao: RootDao,
    private val rootAccess: RootAccess,
    private val scheduler: ScanScheduler,
    @ApplicationScope private val scope: CoroutineScope,
    private val recovery: RootRecovery = RootRecovery.None,
    private val volumeMounts: VolumeMountSource = VolumeMountSource.None,
) {
    private val rulesObserved = AtomicBoolean(false)

    fun onLaunch() {
        volumeMounts.start {
            scope.launch {
                try {
                    recovery.recover()
                } catch (t: Throwable) {
                    Timber.e(t, "Root recovery after a volume mount failed")
                }
            }
        }
        scope.launch {
            try {
                reconcileAvailability()
            } catch (t: Throwable) {
                Timber.e(t, "Root availability reconciliation failed")
            }
            if (settings.observeValue(SettingsKeys.SCAN_ON_LAUNCH).first() == "false") return@launch
            val last = rootDao.lastEnumeratedAt()
            if (!shouldScanOnLaunch(last, System.currentTimeMillis())) {
                Timber.d("Scan on launch skipped: last enumeration %d ms ago", System.currentTimeMillis() - (last ?: 0))
                return@launch
            }
            scheduler.scan(ScanMode.QUICK, ScanTrigger.BACKGROUND)
        }
    }

    /**
     * R5-04: record PERMISSION_LOST / UNMOUNTED now. A recorded non-OK root returns to OK only
     * through a successful enumeration or [RootRecovery] (check passes AND the tree root document
     * is readable, BN-120) — never on the check alone.
     */
    suspend fun reconcileAvailability() {
        for (root in rootDao.getAllEnabled()) {
            val availability = rootAccess.check(root)
            if (availability != RootAvailability.OK && availability != root.availability) {
                rootDao.setAvailability(root.id, availability)
            }
        }
        recovery.recover()
    }

    @OptIn(FlowPreview::class)
    fun observeScannerRules() {
        if (!rulesObserved.compareAndSet(false, true)) return
        scope.launch {
            scannerRuleSnapshot()
                .distinctUntilChanged()
                .drop(1)
                .debounce(RULE_DEBOUNCE_MS)
                .collect {
                    Timber.i("Scanner rules changed; enqueueing a quick scan")
                    scheduler.scan(ScanMode.QUICK, ScanTrigger.USER)
                }
        }
    }

    private fun scannerRuleSnapshot(): Flow<List<Any>> = combine(
        listOf<Flow<Any>>(
            settings.respectNoMedia,
            settings.ignorePatterns,
            settings.minimumDurationFilterEnabled,
            settings.minimumDurationSeconds,
            settings.preferCueSplit,
            settings.hideCueSource,
            // Matcher settings change normKeys; the quick diff rebuilds rows whose normKey moved.
            settings.instrumentalSuffixes,
            settings.stemsSuffixes,
            settings.lenientIgnoreLeadingTrackNumbers,
        ),
    ) { values -> values.toList() }

    companion object {
        /** A scan that enumerated within this window makes scan-on-launch a no-op. */
        const val LAUNCH_THROTTLE_MS = 5 * 60_000L
        const val RULE_DEBOUNCE_MS = 1_500L

        fun shouldScanOnLaunch(lastEnumeratedAt: Long?, now: Long): Boolean =
            lastEnumeratedAt == null || now - lastEnumeratedAt !in 0 until LAUNCH_THROTTLE_MS
    }
}
