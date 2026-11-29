package com.example.data.repository

import android.content.Context
import android.net.Uri
import com.example.data.local.AiAuditLogEntity
import com.example.data.local.CleanupRuleEntity
import com.example.data.local.DuplicatePairExclusionEntity
import com.example.data.local.LuminaDao
import com.example.data.local.PhotoEntity
import com.example.data.local.TriageStatus
import com.example.data.security.EncryptedMediaCache
import com.example.domain.ai.AiAdapterConfig
import com.example.domain.ai.AiProviderType
import com.example.domain.ai.ByokAiAdapterLayer
import com.example.domain.rules.NaturalLanguageRuleEngine
import com.example.domain.scanner.AndroidSourceMediaDeletionGateway
import com.example.domain.scanner.DeletionExecutionOutcome
import com.example.domain.scanner.DeletionResult
import com.example.domain.scanner.FailedDeletionItem
import com.example.domain.scanner.IdentityVerificationResult
import com.example.domain.scanner.IncrementalScanCoordinator
import com.example.domain.scanner.LocalOcrEngine
import com.example.domain.scanner.MediaDeletionCoordinator
import com.example.domain.scanner.MediaIdentityVerifier
import com.example.domain.scanner.MediaScannerEngine
import com.example.domain.scanner.ScanProgress
import com.example.domain.scanner.SourceMediaDeletionGateway
import com.example.domain.scanner.TriageActionOutcome
import com.example.domain.scanner.VerifiedUndoEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

class LuminaRepository(
    private val appContext: Context,
    private val dao: LuminaDao,
    val encryptedCache: EncryptedMediaCache,
    val scannerEngine: MediaScannerEngine,
    val aiAdapterLayer: ByokAiAdapterLayer,
    val identityVerifier: MediaIdentityVerifier = MediaIdentityVerifier(dao),
    deletionGateway: SourceMediaDeletionGateway = AndroidSourceMediaDeletionGateway(appContext),
    val localOcrEngine: LocalOcrEngine = LocalOcrEngine()
) {
    val deletionCoordinator: MediaDeletionCoordinator = MediaDeletionCoordinator(
        dao = dao,
        identityVerifier = identityVerifier,
        deletionGateway = deletionGateway
    )

    val incrementalScanCoordinator: IncrementalScanCoordinator = IncrementalScanCoordinator(
        appContext = appContext,
        dao = dao,
        scannerEngine = scannerEngine
    )

    val scanProgressFlow: StateFlow<ScanProgress> = incrementalScanCoordinator.scanProgressFlow

    val allPhotosFlow: Flow<List<PhotoEntity>> = dao.observeAllPhotos()
    val cleanupRulesFlow: Flow<List<CleanupRuleEntity>> = dao.observeCleanupRules()
    val aiAuditLogsFlow: Flow<List<AiAuditLogEntity>> = dao.observeAiAuditLogs()
    val totalProviderTokensFlow: Flow<Long> = dao.observeTotalProviderTokens()

    suspend fun ensureSeededAndScanned() {
        dao.deleteLegacySamplePhotos()
        scannerEngine.cleanupLegacySampleDir(appContext)

        val rules = dao.getCleanupRulesOnce()
        if (rules.isEmpty()) {
            NaturalLanguageRuleEngine.defaultStarterRules().forEach { rule ->
                dao.insertCleanupRule(rule)
            }
        }

        val checkpoint = incrementalScanCoordinator.restoreCheckpointFromDb()
        val shouldResume = checkpoint.isPaused || checkpoint.isActive
        scanFullPhoneMediaLibrary(resumeFromCheckpoint = shouldResume)
    }

    /**
     * Runs the Pass 2 incremental, chunked scanning pipeline over the phone's MediaStore for all
     * accessible Photos & Videos, preserving checkpoints, detecting in-place file revisions, removing
     * confirmed-deleted local source rows, and clustering near-duplicates with staged LSH + BK-Tree indexing.
     */
    suspend fun scanFullPhoneMediaLibrary(resumeFromCheckpoint: Boolean = false): Int {
        val summary = incrementalScanCoordinator.runIncrementalScan(
            resumeFromCheckpoint = resumeFromCheckpoint
        )
        return summary.newItemsAdded.size
    }

    fun pauseIncrementalScan() {
        incrementalScanCoordinator.requestPause()
    }

    fun resumeIncrementalScan() {
        incrementalScanCoordinator.resumePausedScan()
    }

    fun cancelIncrementalScan() {
        incrementalScanCoordinator.requestCancel()
    }

    suspend fun rescanAndClusterLibrary(): Int {
        val newlyAdded = scanFullPhoneMediaLibrary(resumeFromCheckpoint = false)
        val allNow = dao.getAllPhotosOnce()
        if (allNow.isNotEmpty()) {
            val pairExclusions = dao.getAllPairExclusionsOnce().map { it.canonicalPairKey }.toSet()
            val reclustered = scannerEngine.clusterAndNominateBestShots(
                photos = allNow,
                explicitExcludedPairKeys = pairExclusions
            )
            dao.updatePhotos(reclustered)
        }
        return newlyAdded
    }

    suspend fun importPhotosFromPicker(uris: List<Uri>): Int {
        if (uris.isEmpty()) return 0
        val existing = dao.getAllPhotosOnce()
        val combinedClustered = scannerEngine.scanImportedUris(appContext, uris, existing)
        val (newItems, existingUpdated) = combinedClustered.partition { it.id == 0L }

        var insertedCount = 0
        if (newItems.isNotEmpty()) {
            val rowIds = dao.insertPhotosIgnoreConflicts(newItems)
            insertedCount = rowIds.count { it != -1L }
        }
        if (existingUpdated.isNotEmpty()) {
            dao.updatePhotos(existingUpdated)
        }
        return insertedCount
    }

    /**
     * Runs bounded on-device ML Kit OCR across pending screenshots, receipts, and documents,
     * persisting recognized text and refined sub-classification via `(id, uriString)` verified SQL update.
     */
    suspend fun runPendingLocalOcrPass(limit: Int = 24): Int {
        val candidates = dao.getPendingOcrCandidates(limit)
        if (candidates.isEmpty()) return 0

        var processedCount = 0
        for (candidate in candidates) {
            val verification = identityVerifier.verifyPhotoIdentity(candidate, "local_ocr_pass")
            if (verification !is IdentityVerificationResult.Verified) continue
            val current = verification.currentDbPhoto
            val result = localOcrEngine.analyzePhotoUri(appContext, current)
            val rows = dao.updateOcrResultVerified(
                photoId = current.id,
                expectedUri = current.uriString,
                ocrText = result.recognizedText,
                ocrAnalyzedAt = result.analyzedAtEpochMs,
                ocrEngineVersion = result.engineVersion,
                ocrStatus = result.status.name,
                category = result.refinedCategory?.name ?: current.category,
                screenshotSubType = result.refinedScreenshotSubType?.name ?: current.screenshotSubType,
                junkConfidence = result.refinedJunkConfidence ?: current.junkConfidence,
                junkReason = result.refinedJunkReason ?: current.junkReason,
                sentimentalProtected = result.isImportantProtected || current.sentimentalProtected
            )
            if (rows > 0) processedCount++
        }
        return processedCount
    }

    /**
     * Verifies both `photo.id` and `photo.uriString` (plus revision metadata) against the database row
     * before updating triage status.
     *
     * NEVER falls back to updating by ID alone. If verification fails, no mutation is performed and
     * a non-alarming refresh notice + audit event are returned in [TriageActionOutcome].
     */
    suspend fun triagePhotoVerified(
        photo: PhotoEntity,
        newStatus: TriageStatus
    ): TriageActionOutcome {
        return identityVerifier.applyVerifiedSingleTriage(photo, newStatus)
    }

    /**
     * Batch triage that verifies each PhotoEntity's `(id, uriString)` pair individually.
     * Never falls back to ID-only mutations.
     */
    suspend fun triageBatchVerified(
        photos: List<PhotoEntity>,
        newStatus: TriageStatus,
        actionName: String = "batch_triage_${newStatus.name}"
    ): TriageActionOutcome {
        return identityVerifier.applyVerifiedBatchTriage(photos, newStatus, actionName)
    }

    /**
     * Restores items from Review Bin ONLY after verifying `(id, uriString)` for each item.
     */
    suspend fun restoreVaultItemsVerified(photos: List<PhotoEntity>): TriageActionOutcome {
        return identityVerifier.applyVerifiedBatchTriage(
            photos = photos,
            newStatus = TriageStatus.UNREVIEWED,
            actionName = "restore_from_review_bin"
        )
    }

    /**
     * Applies undo entries ONLY after verifying `(photoId, expectedUri)` for each entry.
     */
    suspend fun undoTriageVerified(entries: List<VerifiedUndoEntry>): TriageActionOutcome {
        return identityVerifier.applyVerifiedUndo(entries)
    }

    /**
     * Executes P0 identity-verified permanent deletion via [MediaDeletionCoordinator].
     * May complete immediately or return [DeletionExecutionOutcome.RequiresSystemDialog] for
     * Android 11+ MediaStore confirmation.
     */
    suspend fun executePermanentDelete(photos: List<PhotoEntity>): DeletionExecutionOutcome {
        return deletionCoordinator.executePermanentDelete(photos)
    }

    /**
     * Finalizes a system-confirmed MediaStore deletion dialog after re-verifying source removal.
     */
    suspend fun finalizeSystemDelete(
        totalRequestedCount: Int,
        pendingItems: List<PhotoEntity>,
        systemDialogConfirmedOk: Boolean,
        partialDirectDeletedCount: Int,
        partialDirectFreedBytes: Long,
        preFailedItems: List<FailedDeletionItem>,
        partialDirectDeletedPhotoIds: Set<Long> = emptySet()
    ): DeletionResult {
        return deletionCoordinator.finalizeAfterSystemConfirmation(
            totalRequestedCount = totalRequestedCount,
            pendingItems = pendingItems,
            systemDialogConfirmedOk = systemDialogConfirmedOk,
            partialDirectDeletedCount = partialDirectDeletedCount,
            partialDirectFreedBytes = partialDirectFreedBytes,
            preFailedItems = preFailedItems,
            partialDirectDeletedPhotoIds = partialDirectDeletedPhotoIds
        )
    }

    /**
     * Removes unremovable read-only Photo Picker references or missing sources from Review Bin index
     * without misreporting device storage freed.
     */
    suspend fun removeUnremovableReferencesFromBin(photos: List<PhotoEntity>): DeletionResult {
        return deletionCoordinator.removeUnremovableReferencesFromBin(photos)
    }

    /**
     * Convenience wrapper that executes permanent deletion and returns a structured [DeletionResult].
     * Never deletes Room rows if source media deletion fails or requires an unconfirmed dialog.
     */
    suspend fun permanentlyDeleteVaultItems(photos: List<PhotoEntity>): DeletionResult {
        return when (val outcome = deletionCoordinator.executePermanentDelete(photos)) {
            is DeletionExecutionOutcome.Completed -> outcome.result
            is DeletionExecutionOutcome.RequiresSystemDialog -> {
                val unconfirmedFailures = outcome.pendingItems.map { pending ->
                    FailedDeletionItem(
                        photoId = pending.id,
                        uriString = pending.uriString,
                        title = pending.title,
                        reason = "Requires Android system deletion confirmation dialog"
                    )
                }
                val allFailures = outcome.preFailedItems + unconfirmedFailures
                DeletionResult(
                    requestedCount = photos.size,
                    confirmedDeletedCount = outcome.partialDirectDeletedCount,
                    failedCount = allFailures.size,
                    confirmedFreedBytes = outcome.partialDirectFreedBytes,
                    failedItems = allFailures,
                    confirmedDeletedPhotoIds = outcome.partialDirectDeletedPhotoIds
                )
            }
        }
    }

    /**
     * Renames a duplicate/similar cluster group across all its verified members.
     */
    suspend fun renameDuplicateCluster(clusterId: String, newTitle: String) {
        val all = dao.getAllPhotosOnce()
        val clusterMembers = all.filter { it.duplicateClusterId == clusterId }
        if (clusterMembers.isEmpty()) return
        val trimmed = newTitle.trim()
        dao.updatePhotos(clusterMembers.map { it.copy(clusterTitleOverride = trimmed) })
    }

    /**
     * Marks a specific item as "Not a Duplicate" after verifying `(id, uriString)` identity,
     * removing it from its cluster and recording pairwise [DuplicatePairExclusionEntity] entries
     * so future rescans never re-group it with any member of that cluster.
     */
    suspend fun markPhotoNotDuplicate(photo: PhotoEntity): Boolean {
        val verification = identityVerifier.verifyPhotoIdentity(photo, "mark_not_duplicate")
        if (verification !is IdentityVerificationResult.Verified) {
            return false
        }
        val dbPhoto = verification.currentDbPhoto
        val oldClusterId = dbPhoto.duplicateClusterId
        val allPhotos = dao.getAllPhotosOnce()
        val siblings = if (!oldClusterId.isNullOrBlank()) {
            allPhotos.filter { it.duplicateClusterId == oldClusterId && it.id != dbPhoto.id }
        } else {
            emptyList()
        }

        // Persist pairwise exclusions in duplicate_pair_exclusions table
        if (siblings.isNotEmpty()) {
            val pairEntities = siblings.map { sibling ->
                val a = minOf(dbPhoto.uriString, sibling.uriString)
                val b = maxOf(dbPhoto.uriString, sibling.uriString)
                DuplicatePairExclusionEntity(
                    uriA = a,
                    uriB = b,
                    clusterId = oldClusterId.orEmpty()
                )
            }
            dao.insertPairExclusions(pairEntities)
        }

        val updatedExcludedCsv = buildSet {
            dbPhoto.excludedClusterKeys.split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach { add(it) }
            siblings.forEach { add(it.uriString) }
            add("ALL_EXCLUDED")
        }.joinToString(",")

        val updatedPhoto = dbPhoto.copy(
            duplicateClusterId = null,
            isBestShotInCluster = false,
            userSelectedBestShot = false,
            bestShotReason = "",
            clusterType = "",
            clusterConfidence = 0f,
            clusterReason = "",
            excludedClusterKeys = updatedExcludedCsv,
            junkConfidence = minOf(dbPhoto.junkConfidence, 0.20f)
        )
        dao.updatePhoto(updatedPhoto)

        if (!oldClusterId.isNullOrBlank()) {
            if (siblings.size <= 1) {
                dao.updatePhotos(
                    siblings.map {
                        it.copy(
                            duplicateClusterId = null,
                            isBestShotInCluster = false,
                            bestShotReason = "",
                            clusterType = "",
                            clusterConfidence = 0f,
                            clusterReason = ""
                        )
                    }
                )
            } else {
                val pairExclusions = dao.getAllPairExclusionsOnce().map { it.canonicalPairKey }.toSet()
                val reclustered = scannerEngine.clusterAndNominateBestShots(
                    photos = siblings,
                    explicitExcludedPairKeys = pairExclusions
                )
                dao.updatePhotos(reclustered)
            }
        }
        return true
    }

    /**
     * Lets the user manually promote a specific item in a cluster as the "Best Shot" to keep.
     * Sets `userSelectedBestShot = true` on the chosen item so future rescans preserve the user's choice.
     */
    suspend fun selectBestShotInCluster(clusterId: String, chosenBestPhotoId: Long): Boolean {
        val members = dao.getAllPhotosOnce().filter { it.duplicateClusterId == clusterId }
        if (members.size < 2) return false
        val chosen = members.find { it.id == chosenBestPhotoId } ?: return false
        val verification = identityVerifier.verifyPhotoIdentity(chosen, "select_best_shot")
        if (verification !is IdentityVerificationResult.Verified) return false

        val updated = members.map { member ->
            val isBest = member.id == chosen.id && member.uriString == chosen.uriString
            member.copy(
                isBestShotInCluster = isBest,
                userSelectedBestShot = isBest,
                bestShotReason = if (isBest) {
                    "Selected by you as Best Shot"
                } else {
                    "Similar to ${chosen.title}"
                },
                junkConfidence = if (isBest) 0.10f else maxOf(member.junkConfidence, 0.88f)
            )
        }
        dao.updatePhotos(updated)
        return true
    }

    suspend fun inspectPhotoWithByokAi(
        photo: PhotoEntity,
        knownCatalogModels: List<com.example.domain.ai.DiscoveredAiModel> = emptyList()
    ): PhotoEntity? {
        val verification = identityVerifier.verifyPhotoIdentity(photo, "ai_inspect_single")
        if (verification !is IdentityVerificationResult.Verified) {
            return null
        }
        val dbPhoto = verification.currentDbPhoto
        val result = aiAdapterLayer.inspectPhotoWithPolicies(
            photo = dbPhoto,
            requestType = "SINGLE_PHOTO_INSPECTION",
            knownCatalogModels = knownCatalogModels
        )
        val recheck = dao.getVerifiedPhoto(dbPhoto.id, dbPhoto.uriString) ?: return null
        val updated = recheck.copy(
            category = result.category.name,
            screenshotSubType = result.screenshotSubType.name,
            ocrText = result.ocrText,
            aiDescription = result.aiDescription,
            semanticTags = result.semanticTags,
            junkConfidence = result.junkConfidence,
            junkReason = result.junkReason,
            sentimentalProtected = result.sentimentalProtected,
            analyzedByProvider = result.providerUsed
        )
        dao.updatePhoto(updated)
        dao.insertAiAuditLog(result.auditLog)
        runCatching { aiAdapterLayer.computeOrFetchDualIndexVectors(updated) }
        return updated
    }

    suspend fun runBatchAiInspection(
        photos: List<PhotoEntity>,
        knownCatalogModels: List<com.example.domain.ai.DiscoveredAiModel> = emptyList()
    ): Int {
        var count = 0
        for (photo in photos.take(12)) {
            val verification = identityVerifier.verifyPhotoIdentity(photo, "ai_inspect_batch")
            if (verification !is IdentityVerificationResult.Verified) continue
            val dbPhoto = verification.currentDbPhoto
            val result = aiAdapterLayer.inspectPhotoWithPolicies(
                photo = dbPhoto,
                requestType = "BATCH_PHOTO_INSPECTION",
                knownCatalogModels = knownCatalogModels
            )
            val recheck = dao.getVerifiedPhoto(dbPhoto.id, dbPhoto.uriString) ?: continue
            val updated = recheck.copy(
                category = result.category.name,
                screenshotSubType = result.screenshotSubType.name,
                ocrText = result.ocrText,
                aiDescription = result.aiDescription,
                semanticTags = result.semanticTags,
                junkConfidence = result.junkConfidence,
                junkReason = result.junkReason,
                sentimentalProtected = result.sentimentalProtected,
                analyzedByProvider = result.providerUsed
            )
            dao.updatePhoto(updated)
            dao.insertAiAuditLog(result.auditLog)
            runCatching { aiAdapterLayer.computeOrFetchDualIndexVectors(updated) }
            count++
        }
        return count
    }

    suspend fun identifyPhotosForRuleSubject(
        rule: com.example.data.local.CleanupRuleEntity,
        structuralCandidates: List<PhotoEntity>,
        maxBatchSize: Int = 40,
        knownCatalogModels: List<com.example.domain.ai.DiscoveredAiModel> = emptyList(),
        onProgress: (processed: Int, total: Int, matchedCount: Int) -> Unit = { _, _, _ -> }
    ): RuleAiIdentificationOutcome {
        val cleanPrompt = rule.rawNaturalPrompt.trim()
        if (cleanPrompt.isEmpty()) {
            return RuleAiIdentificationOutcome(
                status = RuleAiIdentificationStatus.NO_CANDIDATES,
                statusMessage = "Enter a subject or prompt to identify photos."
            )
        }

        val config = aiAdapterLayer.loadConfig()
        val readiness = aiAdapterLayer.evaluateCloudVisionReadiness(config, knownCatalogModels)
        if (readiness.isLocalOnlyMode) {
            return RuleAiIdentificationOutcome(
                status = RuleAiIdentificationStatus.LOCAL_ONLY_MODE,
                statusMessage = readiness.statusReason
            )
        }
        if (!readiness.hasApiKey) {
            return RuleAiIdentificationOutcome(
                status = RuleAiIdentificationStatus.NEEDS_API_KEY,
                statusMessage = readiness.statusReason
            )
        }
        if (!readiness.supportsVision) {
            return RuleAiIdentificationOutcome(
                status = RuleAiIdentificationStatus.VISION_NOT_SUPPORTED,
                statusMessage = readiness.statusReason
            )
        }

        val unchecked = filterUncheckedRuleCandidates(cleanPrompt, structuralCandidates)
        if (unchecked.isEmpty()) {
            return RuleAiIdentificationOutcome(
                status = RuleAiIdentificationStatus.NO_CANDIDATES,
                statusMessage = "All candidate items have already been AI-checked for \"$cleanPrompt\"."
            )
        }

        val batch = unchecked.take(maxBatchSize)
        val remainingAfterBatch = (unchecked.size - batch.size).coerceAtLeast(0)
        var inspectedCount = 0
        var matchedCount = 0
        var failedCount = 0
        var lastErrorNote: String? = null

        for ((index, candidate) in batch.withIndex()) {
            kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.let { job ->
                if (!job.isActive) break
            }
            val verification = identityVerifier.verifyPhotoIdentity(candidate, "automation_ai_identify")
            if (verification !is IdentityVerificationResult.Verified) {
                onProgress(index + 1, batch.size, matchedCount)
                continue
            }
            val dbPhoto = verification.currentDbPhoto
            val result = aiAdapterLayer.inspectPhotoWithPolicies(
                photo = dbPhoto,
                requestType = "AUTOMATION_AI_IDENTIFY",
                knownCatalogModels = knownCatalogModels,
                focusQuery = cleanPrompt
            )
            dao.insertAiAuditLog(result.auditLog)

            val succeeded = result.auditLog.requestSucceeded
            if (succeeded) {
                val recheck = dao.getVerifiedPhoto(dbPhoto.id, dbPhoto.uriString)
                if (recheck != null) {
                    val updated = recheck.copy(
                        category = result.category.name,
                        screenshotSubType = result.screenshotSubType.name,
                        ocrText = result.ocrText.ifBlank { recheck.ocrText },
                        aiDescription = result.aiDescription,
                        semanticTags = result.semanticTags,
                        junkConfidence = result.junkConfidence,
                        junkReason = result.junkReason,
                        sentimentalProtected = recheck.sentimentalProtected || result.sentimentalProtected,
                        analyzedByProvider = result.providerUsed
                    )
                    dao.updatePhoto(updated)
                    runCatching { aiAdapterLayer.computeOrFetchDualIndexVectors(updated) }

                    val evalAfter = NaturalLanguageRuleEngine.evaluateRule(rule, listOf(updated))
                    if (evalAfter.matchedForCleanup.isNotEmpty() || result.matchesFocusQuery == true) {
                        matchedCount++
                    }
                }
                inspectedCount++
            } else {
                failedCount++
                if (lastErrorNote == null) {
                    lastErrorNote = result.auditLog.verdictSummary
                }
            }

            onProgress(index + 1, batch.size, matchedCount)
        }

        if (rule.id > 0L) {
            dao.updateCleanupRule(rule.copy(lastEvaluatedAtEpochMs = System.currentTimeMillis()))
        }

        val message = buildString {
            when {
                inspectedCount == 0 && failedCount > 0 ->
                    append("AI identification failed for $failedCount item(s). Check your provider key/model in AI Settings.")
                remainingAfterBatch > 0 ->
                    append("AI identified $matchedCount match(es) across $inspectedCount photo(s) • $remainingAfterBatch more waiting (tap AI Identify for next batch).")
                failedCount > 0 ->
                    append("AI identified $matchedCount match(es) across $inspectedCount photo(s) ($failedCount failed).")
                else ->
                    append("AI check complete: $matchedCount match(es) found for \"$cleanPrompt\" across $inspectedCount photo(s).")
            }
        }

        return RuleAiIdentificationOutcome(
            status = if (inspectedCount > 0 || failedCount == 0) {
                RuleAiIdentificationStatus.COMPLETED
            } else {
                RuleAiIdentificationStatus.FAILED
            },
            inspectedCount = inspectedCount,
            matchedCount = matchedCount,
            failedCount = failedCount,
            remainingCount = remainingAfterBatch,
            statusMessage = message,
            failureDetail = lastErrorNote
        )
    }

    fun filterUncheckedRuleCandidates(
        rulePrompt: String,
        structuralCandidates: List<PhotoEntity>
    ): List<PhotoEntity> {
        val clean = rulePrompt.trim()
        if (clean.isEmpty()) return emptyList()
        val cfg = aiAdapterLayer.loadConfig()
        return structuralCandidates.filter { candidate ->
            !aiAdapterLayer.isPhotoFocusChecked(candidate, clean, cfg)
        }
    }

    fun evaluateCloudVisionReadiness(
        knownCatalogModels: List<com.example.domain.ai.DiscoveredAiModel> = emptyList()
    ): com.example.domain.ai.CloudVisionReadiness {
        return aiAdapterLayer.evaluateCloudVisionReadiness(
            config = aiAdapterLayer.loadConfig(),
            knownCatalogModels = knownCatalogModels
        )
    }

    suspend fun addNaturalLanguageRule(prompt: String): CleanupRuleEntity {
        val rule = NaturalLanguageRuleEngine.parseNaturalLanguageToRule(prompt)
        val enriched = rule.copy(
            lastEvaluatedAtEpochMs = System.currentTimeMillis()
        )
        val id = dao.insertCleanupRule(enriched)
        return enriched.copy(id = id)
    }

    suspend fun toggleRule(rule: CleanupRuleEntity) {
        dao.updateCleanupRule(rule.copy(isEnabled = !rule.isEnabled))
    }

    suspend fun deleteRule(ruleId: Long) {
        dao.deleteCleanupRule(ruleId)
    }

    fun loadAiConfig(): AiAdapterConfig = aiAdapterLayer.loadConfig()

    suspend fun saveAiConfig(config: AiAdapterConfig) = aiAdapterLayer.saveConfig(config)

    fun hasSecretKeyFor(provider: AiProviderType): Boolean = aiAdapterLayer.hasConfiguredSecretKey(provider)

    suspend fun fetchAvailableModels(
        rawEndpoint: String,
        provider: AiProviderType,
        apiKeyOverride: String,
        forceRefresh: Boolean = false
    ) = aiAdapterLayer.fetchAvailableModelsFromEndpoint(
        rawEndpoint = rawEndpoint,
        provider = provider,
        apiKeyOverride = apiKeyOverride,
        forceRefresh = forceRefresh
    )

    suspend fun testAiConnection(
        config: AiAdapterConfig,
        catalogOverride: com.example.domain.ai.EndpointModelCatalogResult? = null
    ) = aiAdapterLayer.testConnection(config, catalogOverride)

    suspend fun fetchNanoGptEmbeddingModels(
        rawEndpoint: String = "",
        apiKeyOverride: String = "",
        forceRefresh: Boolean = false
    ) = aiAdapterLayer.fetchNanoGptEmbeddingModels(
        rawEndpoint = rawEndpoint,
        apiKeyOverride = apiKeyOverride,
        forceRefresh = forceRefresh
    )

    suspend fun testNanoGptEmbeddingModel(
        model: com.example.domain.ai.DiscoveredEmbeddingModel?,
        modelIdOverride: String,
        rawEndpoint: String = "",
        apiKeyOverride: String = ""
    ) = aiAdapterLayer.testNanoGptEmbeddingModel(
        model = model,
        modelIdOverride = modelIdOverride,
        rawEndpoint = rawEndpoint,
        apiKeyOverride = apiKeyOverride
    )

    suspend fun testNanoGptEmbeddingConnection(
        model: com.example.domain.ai.DiscoveredEmbeddingModel?,
        modelIdOverride: String,
        rawEndpoint: String = "",
        apiKeyOverride: String = ""
    ) = aiAdapterLayer.testNanoGptEmbeddingConnection(
        model = model,
        modelIdOverride = modelIdOverride,
        rawEndpoint = rawEndpoint,
        apiKeyOverride = apiKeyOverride
    )

    suspend fun clearEncryptedAnalysisCache() {
        encryptedCache.clearAnalysisCacheKeepKeys()
    }
}

enum class RuleAiIdentificationStatus {
    COMPLETED,
    NO_CANDIDATES,
    NEEDS_API_KEY,
    LOCAL_ONLY_MODE,
    VISION_NOT_SUPPORTED,
    FAILED
}

data class RuleAiIdentificationOutcome(
    val status: RuleAiIdentificationStatus,
    val inspectedCount: Int = 0,
    val matchedCount: Int = 0,
    val failedCount: Int = 0,
    val remainingCount: Int = 0,
    val statusMessage: String,
    val failureDetail: String? = null
)

