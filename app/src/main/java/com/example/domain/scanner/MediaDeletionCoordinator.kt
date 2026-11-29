package com.example.domain.scanner

import android.app.RecoverableSecurityException
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.example.data.local.LuminaDao
import com.example.data.local.PhotoEntity
import com.example.data.local.TriageStatus
import com.example.ui.components.MediaThumbnailIdentityCache
import com.example.ui.components.VideoStoryboardCache
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class FailedDeletionItem(
    val photoId: Long,
    val uriString: String,
    val title: String,
    val reason: String,
    val isReadOnlyReference: Boolean = false,
    val isMissingSource: Boolean = false
)

data class DeletionResult(
    val requestedCount: Int,
    val confirmedDeletedCount: Int,
    val failedCount: Int,
    val confirmedFreedBytes: Long,
    val failedItems: List<FailedDeletionItem>,
    val confirmedDeletedPhotoIds: Set<Long> = emptySet(),
    val referenceRemovedCount: Int = 0
) {
    val allSucceeded: Boolean
        get() = requestedCount > 0 && confirmedDeletedCount == requestedCount && failedCount == 0

    val hasRemovableFailedReferences: Boolean
        get() = failedItems.any { it.isReadOnlyReference || it.isMissingSource }
}

sealed class SourceDeleteAttemptResult {
    data object ConfirmedDeleted : SourceDeleteAttemptResult()
    data object SourceAlreadyMissing : SourceDeleteAttemptResult()
    data class RequiresSystemConfirmation(
        val uri: Uri,
        val fallbackIntentSender: IntentSender? = null
    ) : SourceDeleteAttemptResult()
    data class Failed(
        val reason: String,
        val isReadOnlyReference: Boolean = false,
        val isMissingSource: Boolean = false
    ) : SourceDeleteAttemptResult()
}

sealed class DeletionExecutionOutcome {
    data class Completed(val result: DeletionResult) : DeletionExecutionOutcome()
    data class RequiresSystemDialog(
        val intentSender: IntentSender,
        val pendingItems: List<PhotoEntity>,
        val partialDirectDeletedCount: Int,
        val partialDirectFreedBytes: Long,
        val preFailedItems: List<FailedDeletionItem>,
        val partialDirectDeletedPhotoIds: Set<Long> = emptySet()
    ) : DeletionExecutionOutcome()
}

interface SourceMediaDeletionGateway {
    suspend fun attemptDirectSourceDelete(photo: PhotoEntity): SourceDeleteAttemptResult
    fun isSourceUriStillAccessible(uri: Uri): Boolean
    fun createBatchDeleteIntentSender(uris: List<Uri>): IntentSender?
}

class AndroidSourceMediaDeletionGateway(
    private val context: Context
) : SourceMediaDeletionGateway {

    override suspend fun attemptDirectSourceDelete(photo: PhotoEntity): SourceDeleteAttemptResult =
        withContext(Dispatchers.IO) {
            val rawUri = photo.uriString.trim()
            if (rawUri.isEmpty()) {
                return@withContext SourceDeleteAttemptResult.Failed("Missing URI string", isMissingSource = true)
            }
            val uri = runCatching { Uri.parse(rawUri) }.getOrNull()
                ?: return@withContext SourceDeleteAttemptResult.Failed("Malformed URI: $rawUri", isMissingSource = true)

            when (uri.scheme?.lowercase()) {
                "file" -> {
                    val path = uri.path
                    if (path.isNullOrBlank()) {
                        return@withContext SourceDeleteAttemptResult.Failed("Empty file path", isMissingSource = true)
                    }
                    val file = File(path)
                    if (!file.exists()) {
                        return@withContext SourceDeleteAttemptResult.SourceAlreadyMissing
                    }
                    val deleted = runCatching { file.delete() }.getOrDefault(false)
                    if (deleted && !file.exists()) {
                        SourceDeleteAttemptResult.ConfirmedDeleted
                    } else {
                        SourceDeleteAttemptResult.Failed("File system rejected deletion for $path")
                    }
                }

                "content" -> {
                    if (isPhotoPickerUri(uri)) {
                        return@withContext if (!isSourceUriStillAccessible(uri)) {
                            SourceDeleteAttemptResult.SourceAlreadyMissing
                        } else {
                            SourceDeleteAttemptResult.Failed(
                                reason = "Imported via Photo Picker (read-only access on Android). Delete in your Photos app or remove reference from RoboPhoto.",
                                isReadOnlyReference = true
                            )
                        }
                    }

                    // Attempt SAF document deletion first when applicable
                    if (runCatching { DocumentsContract.isDocumentUri(context, uri) }.getOrDefault(false)) {
                        val docDeleted = runCatching {
                            DocumentsContract.deleteDocument(context.contentResolver, uri)
                        }.getOrNull()
                        if (docDeleted == true && !isSourceUriStillAccessible(uri)) {
                            return@withContext SourceDeleteAttemptResult.ConfirmedDeleted
                        }
                    }

                    try {
                        val rowsDeleted = context.contentResolver.delete(uri, null, null)
                        if (rowsDeleted > 0 && !isSourceUriStillAccessible(uri)) {
                            SourceDeleteAttemptResult.ConfirmedDeleted
                        } else if (rowsDeleted > 0) {
                            SourceDeleteAttemptResult.Failed("ContentResolver reported $rowsDeleted row(s) but URI is still accessible")
                        } else if (!isSourceUriStillAccessible(uri)) {
                            SourceDeleteAttemptResult.SourceAlreadyMissing
                        } else {
                            // On Android 11+, MediaStore URIs owned by other apps return 0 or throw SecurityException
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && isMediaStoreVolumeUri(uri)) {
                                SourceDeleteAttemptResult.RequiresSystemConfirmation(uri)
                            } else {
                                SourceDeleteAttemptResult.Failed(
                                    reason = "Storage provider denied direct delete (read-only URI).",
                                    isReadOnlyReference = true
                                )
                            }
                        }
                    } catch (secEx: SecurityException) {
                        if (!isSourceUriStillAccessible(uri)) {
                            return@withContext SourceDeleteAttemptResult.SourceAlreadyMissing
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && isMediaStoreVolumeUri(uri)) {
                            return@withContext SourceDeleteAttemptResult.RequiresSystemConfirmation(uri)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && secEx is RecoverableSecurityException) {
                            return@withContext SourceDeleteAttemptResult.RequiresSystemConfirmation(
                                uri = uri,
                                fallbackIntentSender = secEx.userAction.actionIntent.intentSender
                            )
                        }
                        SourceDeleteAttemptResult.Failed(
                            reason = "Permission denied by provider: ${secEx.message ?: "SecurityException"}"
                        )
                    } catch (e: Exception) {
                        if (!isSourceUriStillAccessible(uri)) {
                            SourceDeleteAttemptResult.SourceAlreadyMissing
                        } else {
                            SourceDeleteAttemptResult.Failed(
                                reason = "Source deletion error: ${e.message ?: e.javaClass.simpleName}",
                                isReadOnlyReference = e is UnsupportedOperationException || e is IllegalArgumentException
                            )
                        }
                    }
                }

                else -> SourceDeleteAttemptResult.Failed("Unsupported URI scheme: ${uri.scheme}")
            }
        }

    override fun isSourceUriStillAccessible(uri: Uri): Boolean {
        return when (uri.scheme?.lowercase()) {
            "file" -> {
                val path = uri.path ?: return false
                File(path).exists()
            }
            "content" -> {
                val queryFound = runCatching {
                    context.contentResolver.query(uri, arrayOf("_id"), null, null, null)?.use { cursor ->
                        cursor.moveToFirst()
                    } ?: false
                }.getOrDefault(false)
                if (queryFound) return true

                runCatching {
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
                }.getOrDefault(false)
            }
            else -> false
        }
    }

    override fun createBatchDeleteIntentSender(uris: List<Uri>): IntentSender? {
        if (uris.isEmpty()) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val mediaStoreUris = uris.filter { isMediaStoreVolumeUri(it) && isSourceUriStillAccessible(it) }
            if (mediaStoreUris.isEmpty()) return null

            val directBatch = runCatching {
                MediaStore.createDeleteRequest(context.contentResolver, mediaStoreUris).intentSender
            }.getOrNull()
            if (directBatch != null) return directBatch

            // Isolate individual bad URIs so one invalid URI cannot poison the entire batch
            val validSubset = mediaStoreUris.filter { singleUri ->
                runCatching {
                    MediaStore.createDeleteRequest(context.contentResolver, listOf(singleUri))
                }.isSuccess
            }
            if (validSubset.isNotEmpty()) {
                return runCatching {
                    MediaStore.createDeleteRequest(context.contentResolver, validSubset).intentSender
                }.getOrNull()
            }
        }
        return null
    }

    companion object {
        fun isPhotoPickerUri(uri: Uri): Boolean {
            if (!uri.scheme.equals("content", ignoreCase = true)) return false
            val auth = uri.authority?.lowercase().orEmpty()
            val path = uri.path?.lowercase().orEmpty()
            return (auth == MediaStore.AUTHORITY || auth == "media" || auth.contains("photopicker")) &&
                (path.startsWith("/picker/") || path.startsWith("/picker_get_content/") || path.contains("photopicker"))
        }

        fun isMediaStoreVolumeUri(uri: Uri): Boolean {
            if (!uri.scheme.equals("content", ignoreCase = true)) return false
            if (isPhotoPickerUri(uri)) return false
            val auth = uri.authority?.lowercase().orEmpty()
            if (auth != MediaStore.AUTHORITY && auth != "media") return false
            val path = uri.path?.lowercase().orEmpty()
            return path.contains("/images/") || path.contains("/video/") || path.contains("/file/")
        }
    }
}

/**
 * Coordinates P0 identity-verified permanent deletion:
 * - Verifies (id, uriString) in Room and ensures item is in Review Bin (TRASH_VAULT).
 * - Never deletes the Room record if the underlying source media is still on storage and deletion fails/is cancelled.
 * - Counts ONLY newly confirmed-deleted items toward confirmedFreedBytes.
 */
class MediaDeletionCoordinator(
    private val dao: LuminaDao,
    private val identityVerifier: MediaIdentityVerifier,
    private val deletionGateway: SourceMediaDeletionGateway
) {

    suspend fun executePermanentDelete(
        requestedPhotos: List<PhotoEntity>
    ): DeletionExecutionOutcome = withContext(Dispatchers.IO) {
        if (requestedPhotos.isEmpty()) {
            return@withContext DeletionExecutionOutcome.Completed(
                DeletionResult(
                    requestedCount = 0,
                    confirmedDeletedCount = 0,
                    failedCount = 0,
                    confirmedFreedBytes = 0L,
                    failedItems = emptyList()
                )
            )
        }

        var confirmedCount = 0
        var confirmedBytes = 0L
        val deletedIds = mutableSetOf<Long>()
        val failedList = mutableListOf<FailedDeletionItem>()
        val pendingSystemItems = mutableListOf<PhotoEntity>()
        val recoverableSendersById = mutableMapOf<Long, IntentSender>()

        for (candidate in requestedPhotos) {
            when (val verification = identityVerifier.verifyPhotoIdentity(candidate, "permanent_delete")) {
                is IdentityVerificationResult.StaleOrMismatched -> {
                    failedList += FailedDeletionItem(
                        photoId = candidate.id,
                        uriString = candidate.uriString,
                        title = candidate.title,
                        reason = verification.auditEvent.reason,
                        isMissingSource = true
                    )
                }

                is IdentityVerificationResult.Verified -> {
                    val dbPhoto = verification.currentDbPhoto
                    if (dbPhoto.triageStatusEnum != TriageStatus.TRASH_VAULT) {
                        failedList += FailedDeletionItem(
                            photoId = dbPhoto.id,
                            uriString = dbPhoto.uriString,
                            title = dbPhoto.title,
                            reason = "Item is not in Review Bin (status=${dbPhoto.triageStatus})"
                        )
                        continue
                    }

                    when (val sourceAttempt = deletionGateway.attemptDirectSourceDelete(dbPhoto)) {
                        is SourceDeleteAttemptResult.ConfirmedDeleted -> {
                            val deletedRows = dao.permanentlyDeleteVerifiedPhoto(dbPhoto.id, dbPhoto.uriString)
                            if (deletedRows == 1) {
                                evictCachesForPhoto(dbPhoto)
                                deletedIds += dbPhoto.id
                                confirmedCount++
                                confirmedBytes += dbPhoto.fileSizeBytes
                            } else {
                                failedList += FailedDeletionItem(
                                    photoId = dbPhoto.id,
                                    uriString = dbPhoto.uriString,
                                    title = dbPhoto.title,
                                    reason = "Database row identity changed before removal"
                                )
                            }
                        }

                        is SourceDeleteAttemptResult.SourceAlreadyMissing -> {
                            // Underlying file/URI was already removed outside RoboPhoto -> safely clean stale index entry
                            val deletedRows = dao.permanentlyDeleteVerifiedPhoto(dbPhoto.id, dbPhoto.uriString)
                            if (deletedRows == 1) {
                                evictCachesForPhoto(dbPhoto)
                                deletedIds += dbPhoto.id
                                confirmedCount++
                            } else {
                                failedList += FailedDeletionItem(
                                    photoId = dbPhoto.id,
                                    uriString = dbPhoto.uriString,
                                    title = dbPhoto.title,
                                    reason = "Missing source row identity changed before cleanup",
                                    isMissingSource = true
                                )
                            }
                        }

                        is SourceDeleteAttemptResult.RequiresSystemConfirmation -> {
                            pendingSystemItems += dbPhoto
                            if (sourceAttempt.fallbackIntentSender != null) {
                                recoverableSendersById[dbPhoto.id] = sourceAttempt.fallbackIntentSender
                            }
                        }

                        is SourceDeleteAttemptResult.Failed -> {
                            // Retain Room record because source deletion did not succeed
                            failedList += FailedDeletionItem(
                                photoId = dbPhoto.id,
                                uriString = dbPhoto.uriString,
                                title = dbPhoto.title,
                                reason = sourceAttempt.reason,
                                isReadOnlyReference = sourceAttempt.isReadOnlyReference,
                                isMissingSource = sourceAttempt.isMissingSource
                            )
                        }
                    }
                }
            }
        }

        if (pendingSystemItems.isNotEmpty()) {
            val uris = pendingSystemItems.mapNotNull { runCatching { Uri.parse(it.uriString) }.getOrNull() }
            var activePendingItems = pendingSystemItems
            var batchSender = deletionGateway.createBatchDeleteIntentSender(uris)

            if (batchSender == null && pendingSystemItems.size > 1) {
                // Probe individually so items rejected by MediaStore don't block valid ones
                val validPending = mutableListOf<PhotoEntity>()
                for (item in pendingSystemItems) {
                    val uri = runCatching { Uri.parse(item.uriString) }.getOrNull()
                    if (uri != null && deletionGateway.createBatchDeleteIntentSender(listOf(uri)) != null) {
                        validPending += item
                    } else {
                        failedList += FailedDeletionItem(
                            photoId = item.id,
                            uriString = item.uriString,
                            title = item.title,
                            reason = "System delete confirmation unsupported for this URI",
                            isReadOnlyReference = uri != null && AndroidSourceMediaDeletionGateway.isPhotoPickerUri(uri)
                        )
                    }
                }
                if (validPending.isNotEmpty()) {
                    activePendingItems = validPending
                    batchSender = deletionGateway.createBatchDeleteIntentSender(
                        validPending.mapNotNull { runCatching { Uri.parse(it.uriString) }.getOrNull() }
                    )
                }
            }

            if (batchSender == null && activePendingItems.isNotEmpty()) {
                val firstRecoverable = activePendingItems.firstNotNullOfOrNull { item ->
                    recoverableSendersById[item.id]?.let { sender -> item to sender }
                }
                if (firstRecoverable != null) {
                    val (selectedItem, sender) = firstRecoverable
                    activePendingItems.filter { it.id != selectedItem.id }.forEach { skipped ->
                        failedList += FailedDeletionItem(
                            photoId = skipped.id,
                            uriString = skipped.uriString,
                            title = skipped.title,
                            reason = "Retry after confirming the current system prompt"
                        )
                    }
                    activePendingItems = mutableListOf(selectedItem)
                    batchSender = sender
                }
            }

            if (batchSender != null && activePendingItems.isNotEmpty()) {
                return@withContext DeletionExecutionOutcome.RequiresSystemDialog(
                    intentSender = batchSender,
                    pendingItems = activePendingItems,
                    partialDirectDeletedCount = confirmedCount,
                    partialDirectFreedBytes = confirmedBytes,
                    preFailedItems = failedList,
                    partialDirectDeletedPhotoIds = deletedIds.toSet()
                )
            } else {
                // Could not create OS confirmation intent sender -> retain unconfirmed items in DB
                pendingSystemItems.filterNot { p -> failedList.any { it.photoId == p.id } }.forEach { pending ->
                    val uri = runCatching { Uri.parse(pending.uriString) }.getOrNull()
                    val pickerUri = uri != null && AndroidSourceMediaDeletionGateway.isPhotoPickerUri(uri)
                    failedList += FailedDeletionItem(
                        photoId = pending.id,
                        uriString = pending.uriString,
                        title = pending.title,
                        reason = if (pickerUri) {
                            "Imported via Photo Picker (read-only access on Android). Remove reference from RoboPhoto or delete inside Photos."
                        } else {
                            "System deletion confirmation unavailable for URI"
                        },
                        isReadOnlyReference = pickerUri
                    )
                }
            }
        }

        DeletionExecutionOutcome.Completed(
            DeletionResult(
                requestedCount = requestedPhotos.size,
                confirmedDeletedCount = confirmedCount,
                failedCount = failedList.size,
                confirmedFreedBytes = confirmedBytes,
                failedItems = failedList,
                confirmedDeletedPhotoIds = deletedIds.toSet()
            )
        )
    }

    /**
     * Removes verified Review Bin references from RoboPhoto's index ONLY for items that cannot be
     * deleted via Android MediaStore (read-only Photo Picker references) or whose source file no longer exists.
     * Never misreports device storage freed (`confirmedFreedBytes = 0L`).
     */
    suspend fun removeUnremovableReferencesFromBin(
        photos: List<PhotoEntity>
    ): DeletionResult = withContext(Dispatchers.IO) {
        var removedCount = 0
        val removedIds = mutableSetOf<Long>()
        val failedList = mutableListOf<FailedDeletionItem>()

        for (candidate in photos) {
            when (val verification = identityVerifier.verifyPhotoIdentity(candidate, "remove_bin_reference")) {
                is IdentityVerificationResult.StaleOrMismatched -> {
                    failedList += FailedDeletionItem(
                        photoId = candidate.id,
                        uriString = candidate.uriString,
                        title = candidate.title,
                        reason = verification.auditEvent.reason
                    )
                }
                is IdentityVerificationResult.Verified -> {
                    val dbPhoto = verification.currentDbPhoto
                    if (dbPhoto.triageStatusEnum != TriageStatus.TRASH_VAULT) {
                        failedList += FailedDeletionItem(
                            photoId = dbPhoto.id,
                            uriString = dbPhoto.uriString,
                            title = dbPhoto.title,
                            reason = "Item is not in Review Bin"
                        )
                        continue
                    }
                    val deletedRows = dao.permanentlyDeleteVerifiedPhoto(dbPhoto.id, dbPhoto.uriString)
                    if (deletedRows == 1) {
                        evictCachesForPhoto(dbPhoto)
                        removedIds += dbPhoto.id
                        removedCount++
                    } else {
                        failedList += FailedDeletionItem(
                            photoId = dbPhoto.id,
                            uriString = dbPhoto.uriString,
                            title = dbPhoto.title,
                            reason = "Database row changed before removal"
                        )
                    }
                }
            }
        }

        DeletionResult(
            requestedCount = photos.size,
            confirmedDeletedCount = 0,
            failedCount = failedList.size,
            confirmedFreedBytes = 0L,
            failedItems = failedList,
            confirmedDeletedPhotoIds = removedIds,
            referenceRemovedCount = removedCount
        )
    }

    /**
     * Completes a system-confirmed deletion request after the Android OS MediaStore dialog finishes.
     * Re-verifies every item's source URI is actually gone before removing its Room record.
     */
    suspend fun finalizeAfterSystemConfirmation(
        totalRequestedCount: Int,
        pendingItems: List<PhotoEntity>,
        systemDialogConfirmedOk: Boolean,
        partialDirectDeletedCount: Int,
        partialDirectFreedBytes: Long,
        preFailedItems: List<FailedDeletionItem>,
        partialDirectDeletedPhotoIds: Set<Long> = emptySet()
    ): DeletionResult = withContext(Dispatchers.IO) {
        var confirmedCount = partialDirectDeletedCount
        var confirmedBytes = partialDirectFreedBytes
        val deletedIds = partialDirectDeletedPhotoIds.toMutableSet()
        val failedList = preFailedItems.toMutableList()

        if (!systemDialogConfirmedOk) {
            pendingItems.forEach { item ->
                failedList += FailedDeletionItem(
                    photoId = item.id,
                    uriString = item.uriString,
                    title = item.title,
                    reason = "Deletion cancelled or denied in system dialog"
                )
            }
            return@withContext DeletionResult(
                requestedCount = totalRequestedCount,
                confirmedDeletedCount = confirmedCount,
                failedCount = failedList.size,
                confirmedFreedBytes = confirmedBytes,
                failedItems = failedList,
                confirmedDeletedPhotoIds = deletedIds.toSet()
            )
        }

        for (item in pendingItems) {
            val uri = runCatching { Uri.parse(item.uriString) }.getOrNull()
            val stillAccessible = uri != null && deletionGateway.isSourceUriStillAccessible(uri)
            if (stillAccessible) {
                // Source media was NOT removed -> retain Room record!
                failedList += FailedDeletionItem(
                    photoId = item.id,
                    uriString = item.uriString,
                    title = item.title,
                    reason = "Source media still present after system dialog"
                )
            } else {
                val rows = dao.permanentlyDeleteVerifiedPhoto(item.id, item.uriString)
                if (rows == 1) {
                    evictCachesForPhoto(item)
                    deletedIds += item.id
                    confirmedCount++
                    confirmedBytes += item.fileSizeBytes
                } else {
                    failedList += FailedDeletionItem(
                        photoId = item.id,
                        uriString = item.uriString,
                        title = item.title,
                        reason = "Database row changed before final deletion"
                    )
                }
            }
        }

        DeletionResult(
            requestedCount = totalRequestedCount,
            confirmedDeletedCount = confirmedCount,
            failedCount = failedList.size,
            confirmedFreedBytes = confirmedBytes,
            failedItems = failedList,
            confirmedDeletedPhotoIds = deletedIds.toSet()
        )
    }

    private fun evictCachesForPhoto(photo: PhotoEntity) {
        MediaThumbnailIdentityCache.evict(photo.stableIdentityKey)
        VideoStoryboardCache.evict(photo.stableIdentityKey)
    }
}
