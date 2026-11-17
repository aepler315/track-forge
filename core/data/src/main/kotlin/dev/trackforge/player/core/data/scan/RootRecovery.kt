package dev.trackforge.player.core.data.scan

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.core.database.dao.RootDao
import dev.trackforge.player.core.model.RootAvailability
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * §5 [R5-04] availability recovery (BN-120): moves an enabled root that was recorded
 * PERMISSION_LOST / UNMOUNTED back to OK once it is provably readable again, and enqueues one
 * QUICK scan so its rows are reconciled.
 *
 * The rule keeps the "no false OK" intent of the old enumerate-only invariant: a root returns to
 * OK only when BOTH the reconcile check passes (persisted read grant held, volume UUID mounted)
 * AND a query of the tree's root document succeeds ([RootAccess.probe]). Either failing leaves
 * the recorded state untouched. A successful scan enumeration still also restores OK.
 */
interface RootRecovery {
    /**
     * Probes the non-OK enabled roots among [rootIds] (all of them when null) and restores the
     * readable ones to OK. Returns the restored root ids; when non-empty a QUICK scan (KEEP) has
     * been enqueued.
     */
    suspend fun recover(rootIds: Set<Long>? = null): Set<Long>

    companion object {
        /** Never recovers (tests and fakes that model availability themselves). */
        val None: RootRecovery = object : RootRecovery {
            override suspend fun recover(rootIds: Set<Long>?): Set<Long> = emptySet()
        }
    }
}

@Singleton
class DefaultRootRecovery @Inject constructor(
    private val rootDao: RootDao,
    private val rootAccess: RootAccess,
    private val scheduler: ScanScheduler,
) : RootRecovery {

    override suspend fun recover(rootIds: Set<Long>?): Set<Long> {
        val restored = HashSet<Long>()
        for (root in rootDao.getAllEnabled()) {
            if (root.removed || root.availability == RootAvailability.OK) continue
            if (rootIds != null && root.id !in rootIds) continue
            if (rootAccess.check(root) != RootAvailability.OK) continue
            if (!rootAccess.probe(root)) continue
            rootDao.setAvailability(root.id, RootAvailability.OK)
            restored += root.id
        }
        if (restored.isNotEmpty()) {
            Timber.i("Roots readable again: %s; enqueueing a quick scan", restored)
            scheduler.scan(ScanMode.QUICK, ScanTrigger.BACKGROUND)
        }
        return restored
    }
}

/** Storage volume mount events (§5 R5-04 recovery trigger). */
fun interface VolumeMountSource {
    /** Calls [onMounted] on every volume mount from now on. Idempotent. */
    fun start(onMounted: () -> Unit)

    companion object {
        val None = VolumeMountSource { }
    }
}

/**
 * `ACTION_MEDIA_MOUNTED` receiver (the broadcast carries a `file:` data URI, so the filter needs
 * that scheme or it never matches). Registered not-exported: system broadcasts still arrive.
 */
@Singleton
class BroadcastVolumeMountSource @Inject constructor(
    @ApplicationContext private val context: Context,
) : VolumeMountSource {
    private val started = AtomicBoolean(false)

    override fun start(onMounted: () -> Unit) {
        if (!started.compareAndSet(false, true)) return
        val filter = IntentFilter(Intent.ACTION_MEDIA_MOUNTED).apply { addDataScheme("file") }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_MEDIA_MOUNTED) onMounted()
            }
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }
}
