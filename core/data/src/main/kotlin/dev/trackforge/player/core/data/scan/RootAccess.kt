package dev.trackforge.player.core.data.scan

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import androidx.room.withTransaction
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootAvailability
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * §5 [R5-04] root availability & grant lifecycle: reconciles a root against the persisted SAF
 * URI permissions and the mounted storage volumes. Fakeable so scanner tests run on the JVM.
 */
interface RootAccess {
    /** Availability of [root] before enumerating it (grant present, volume mounted). */
    suspend fun check(root: Root): RootAvailability

    /** Releases the persisted grant on [treeUri] (root removal); no-op when not held. */
    fun release(treeUri: String) = Unit

    /**
     * Cheap proof that [root]'s tree is readable right now: a query of the tree's root document
     * returned a row. Used only to move a non-OK root back to OK without a full enumeration
     * (availability recovery, BN-120). The default is false, so fakes never claim a false OK.
     */
    suspend fun probe(root: Root): Boolean = false

    companion object {
        /** Every root is reachable — tests and fakes whose tree source models failures itself. */
        val AlwaysAvailable: RootAccess = object : RootAccess {
            override suspend fun check(root: Root): RootAvailability = RootAvailability.OK
        }
    }
}

@Singleton
class SafRootAccess @Inject constructor(
    @ApplicationContext private val context: Context,
) : RootAccess {

    override suspend fun check(root: Root): RootAvailability {
        val volume = root.volumeUuid
        if (volume != null && !isVolumeMounted(volume)) return RootAvailability.UNMOUNTED
        val tree = Uri.parse(root.treeUri)
        val granted = context.contentResolver.persistedUriPermissions.any { permission ->
            permission.isReadPermission && permission.uri == tree
        }
        return if (granted) RootAvailability.OK else RootAvailability.PERMISSION_LOST
    }

    override suspend fun probe(root: Root): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val tree = Uri.parse(root.treeUri)
            val document = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            context.contentResolver.query(
                document,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                null,
                null,
                null,
            )?.use { it.moveToFirst() } ?: false
        }.onFailure { Timber.d(it, "Root probe failed for %s", root.treeUri) }.getOrDefault(false)
    }

    override fun release(treeUri: String) {
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                Uri.parse(treeUri),
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }.recoverCatching {
            context.contentResolver.releasePersistableUriPermission(
                Uri.parse(treeUri),
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }.onFailure { Timber.d(it, "No persisted grant to release for %s", treeUri) }
    }

    private fun isVolumeMounted(volumeUuid: String): Boolean {
        if (volumeUuid.equals("primary", ignoreCase = true)) return true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return true
        val storage = context.getSystemService(StorageManager::class.java) ?: return true
        return storage.storageVolumes.any { volume ->
            volume.uuid.equals(volumeUuid, ignoreCase = true) &&
                volume.state.let { it == android.os.Environment.MEDIA_MOUNTED || it == android.os.Environment.MEDIA_MOUNTED_READ_ONLY }
        }
    }
}

/**
 * Wraps one folder's scanner writes in a single transaction (§5 R5-12 incremental commits: per
 * folder, never per row). Tag extraction happens before [run] so no IO holds the write lock.
 */
interface ScanTransactionRunner {
    suspend fun <T> run(block: suspend () -> T): T

    companion object {
        val Direct: ScanTransactionRunner = object : ScanTransactionRunner {
            override suspend fun <T> run(block: suspend () -> T): T = block()
        }
    }
}

@Singleton
class RoomScanTransactionRunner @Inject constructor(
    private val db: AppDatabase,
) : ScanTransactionRunner {
    override suspend fun <T> run(block: suspend () -> T): T = db.withTransaction { block() }
}
