package com.example.ui.viewmodel

import android.content.IntentSender
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.AiAuditLogEntity
import com.example.data.local.CleanupRuleEntity
import com.example.data.local.MediaClusterType
import com.example.data.local.PhotoCategory
import com.example.data.local.PhotoEntity
import com.example.data.local.TriageStatus
import com.example.data.repository.LuminaRepository
import com.example.domain.ai.AiAdapterConfig
import com.example.domain.ai.AiConnectionTestResult
import com.example.domain.ai.AiHomeSuggestion
import com.example.domain.ai.AiPrivacyPreview
import com.example.domain.ai.AiProviderType
import com.example.domain.ai.AiUsageSummary
import com.example.domain.ai.AiWorkflowsAndUsageEngine
import com.example.domain.ai.CloudVisionReadiness
import com.example.domain.ai.NaturalLanguageCleanupPlan
import com.example.domain.ai.PrivacyMode
import com.example.domain.ai.UsageRangeOption
import com.example.domain.rules.GoalCleanupPlan
import com.example.domain.rules.NaturalLanguageRuleEngine
import com.example.domain.rules.RuleEvaluationPreview
import com.example.domain.scanner.CandidateIndexEngine
import com.example.domain.scanner.DeletionExecutionOutcome
import com.example.domain.scanner.DeletionResult
import com.example.domain.scanner.FailedDeletionItem
import com.example.domain.scanner.MediaCluster
import com.example.domain.scanner.MediaIdentityVerifier
import com.example.domain.scanner.ScanProgress
import com.example.domain.scanner.VerifiedUndoEntry
import com.example.ui.components.RoboPerformanceMonitor
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class AppDestination(val route: String, val label: String) {
    QUEUES("queues", "Home"),
    SWIPE_DECK("swipe_deck", "Review"),
    CLUSTERS("clusters", "Collections"),
    AI_RULES("ai_rules", "Automations"),
    TRASH_VAULT("trash_vault", "Review Bin")
}

@Immutable
data class SmartCleanupBatch(
    val id: String,
    val title: String,
    val subtitle: String,
    val badgeText: String,
    val spineColorHex: Long,
    val photos: List<PhotoEntity>,
    val totalBytes: Long,
    val averageConfidence: Float
)

@Immutable
data class DuplicateClusterGroup(
    val clusterId: String,
    val title: String,
    val bestShot: PhotoEntity,
    val redundantVariants: List<PhotoEntity>,
    val allMembers: List<PhotoEntity>,
    val recoverableBytes: Long,
    val type: MediaClusterType = MediaClusterType.NEAR_DUPLICATE,
    val confidence: Float = 0.90f,
    val reason: String = "Similar media group",
    val bestShotExplanations: List<String> = emptyList(),
    val clusterGenerationVersion: Int = MediaCluster.CLUSTER_GENERATION_VERSION
) {
    val bestShotCandidate: PhotoEntity
        get() = bestShot

    val members: List<PhotoEntity>
        get() = allMembers
}

@Immutable
data class UndoTriageRecord(
    val entries: List<VerifiedUndoEntry>,
    val description: String,
    val actionCategory: String = "Review decision",
    val bytesAffected: Long = 0L,
    val bestShotRevertClusterId: String? = null,
    val bestShotRevertPhotoId: Long? = null,
    val timestampEpochMs: Long = System.currentTimeMillis()
) {
    val photoIds: List<Long>
        get() = entries.map { it.photoId }
}

@Immutable
data class PendingSystemDeleteRequest(
    val totalRequestedCount: Int,
    val intentSender: IntentSender,
    val pendingItems: List<PhotoEntity>,
    val partialDirectDeletedCount: Int,
    val partialDirectFreedBytes: Long,
    val preFailedItems: List<FailedDeletionItem>,
    val partialDirectDeletedPhotoIds: Set<Long> = emptySet()
)

@Immutable
data class SprintSessionState(
    val isActive: Boolean = false,
    val remainingSeconds: Int = 300,
    val targetCount: Int = 25,
    val completedCount: Int = 0,
    val recoveredBytesInSprint: Long = 0L
)

@Immutable
data class AutomationAiProgress(
    val isRunning: Boolean = false,
    val ruleId: Long? = null,
    val prompt: String = "",
    val processed: Int = 0,
    val total: Int = 0,
    val matchedCount: Int = 0
)

/**
 * Performance Pass Sections 7, 8 & 9:
 * Heavy derived library state computed on [Dispatchers.Default] ONLY when the underlying
 * photo library, automation rules, or cleanup goal changes.
 * Precomputes all scalar metrics so Compose never iterates lists on the Main thread.
 */
@Immutable
data class LibraryDerivedState(
    val libraryRevision: Long = 0L,
    val allPhotos: List<PhotoEntity> = emptyList(),
    val activePhotos: List<PhotoEntity> = emptyList(),
    val vaultPhotos: List<PhotoEntity> = emptyList(),
    val recentPhotos: List<PhotoEntity> = emptyList(),
    val smartBatches: List<SmartCleanupBatch> = emptyList(),
    val duplicateClusters: List<DuplicateClusterGroup> = emptyList(),
    val cleanupRules: List<CleanupRuleEntity> = emptyList(),
    val ruleEvaluations: List<RuleEvaluationPreview> = emptyList(),
    val currentGoalPlan: GoalCleanupPlan? = null,
    val homeSuggestions: List<AiHomeSuggestion> = emptyList(),
    val totalLibraryBytes: Long = 0L,
    val vaultRecoverableBytes: Long = 0L,
    val potentialQueueSavingsBytes: Long = 0L,
    val totalCleanableBytes: Long = 0L,
    val unreviewedCount: Int = 0,
    val photoCount: Int = 0,
    val videoCount: Int = 0,
    val folderCount: Int = 0,
    val peoplePhotoCount: Int = 0,
    val cleanableBytes: Long = 0L,
    val vaultBytes: Long = 0L,
    val reviewedKeepOrVaultCount: Int = 0,
    val libraryHealthScore: Int = 100,
    val derivationDurationMs: Long = 0L
)

@Immutable
data class AiUsageState(
    val aiAuditLogs: List<AiAuditLogEntity> = emptyList(),
    val totalProviderTokens: Long = 0L,
    val todayUsageSummary: AiUsageSummary = AiUsageSummary(
        rangeOption = UsageRangeOption.TODAY,
        totalTokens = 0L,
        inputTokens = 0L,
        outputTokens = 0L,
        requestCount = 0,
        actualRequestCount = 0,
        estimatedRequestCount = 0,
        cachedHitCount = 0,
        localAnalysisCount = 0,
        activeProviderLabel = "Custom",
        activeModelLabel = "gpt-4o-mini"
    ),
    val sevenDayUsageSummary: AiUsageSummary = AiUsageSummary(
        rangeOption = UsageRangeOption.LAST_7_DAYS,
        totalTokens = 0L,
        inputTokens = 0L,
        outputTokens = 0L,
        requestCount = 0,
        actualRequestCount = 0,
        estimatedRequestCount = 0,
        cachedHitCount = 0,
        localAnalysisCount = 0,
        activeProviderLabel = "Custom",
        activeModelLabel = "gpt-4o-mini"
    ),
    val thirtyDayUsageSummary: AiUsageSummary = AiUsageSummary(
        rangeOption = UsageRangeOption.LAST_30_DAYS,
        totalTokens = 0L,
        inputTokens = 0L,
        outputTokens = 0L,
        requestCount = 0,
        actualRequestCount = 0,
        estimatedRequestCount = 0,
        cachedHitCount = 0,
        localAnalysisCount = 0,
        activeProviderLabel = "Custom",
        activeModelLabel = "gpt-4o-mini"
    ),
    val encryptedCacheEntries: Int = 0,
    val encryptedCacheHitRate: Int = 0,
    val encryptedCacheSizeBytes: Long = 0L,
    val securityStorageDescription: String = ""
)

@Immutable
data class ScanUiState(
    val isScanning: Boolean = false,
    val scanProgress: ScanProgress = ScanProgress()
)

@Immutable
data class ReviewSessionState(
    val activeQueueIdForSwipe: String? = null,
    val skippedPhotoIds: Set<Long> = emptySet(),
    val undoHistory: List<UndoTriageRecord> = emptyList(),
    val lastUndoRecord: UndoTriageRecord? = null,
    val sprintState: SprintSessionState = SprintSessionState(),
    val sessionSavedBytes: Long = 0L,
    val sessionReviewedCount: Int = 0,
    val sessionKeptCount: Int = 0,
    val sessionMovedToBinCount: Int = 0,
    val customReviewSetTitle: String? = null,
    val customReviewSetPhotos: List<PhotoEntity>? = null
)

@Immutable
data class UiTransientState(
    val statusBannerMessage: String? = null,
    val searchQuery: String = "",
    val selectedCategoryFilter: PhotoCategory? = null,
    val aiConfig: AiAdapterConfig = AiAdapterConfig(),
    val goalTargetMegabytes: Int = 500,
    val pendingSystemDeleteRequest: PendingSystemDeleteRequest? = null,
    val lastDeletionResult: DeletionResult? = null,
    val showCleanupReceipt: Boolean = false,
    val isSprintCompletionReceipt: Boolean = false,
    val activeNaturalCleanupPlan: NaturalLanguageCleanupPlan? = null,
    val pendingPrivacyPreview: AiPrivacyPreview? = null,
    val automationAiProgress: AutomationAiProgress = AutomationAiProgress(),
    val cloudVisionReadiness: CloudVisionReadiness = CloudVisionReadiness(
        isReady = false,
        isLocalOnlyMode = false,
        hasApiKey = false,
        supportsVision = true,
        statusReason = ""
    )
)

@Immutable
data class LuminaUiState(
    val isScanning: Boolean = false,
    val scanProgress: ScanProgress = ScanProgress(),
    val statusBannerMessage: String? = null,
    val allPhotos: List<PhotoEntity> = emptyList(),
    val activePhotos: List<PhotoEntity> = emptyList(),
    val vaultPhotos: List<PhotoEntity> = emptyList(),
    val recentPhotos: List<PhotoEntity> = emptyList(),
    val smartBatches: List<SmartCleanupBatch> = emptyList(),
    val duplicateClusters: List<DuplicateClusterGroup> = emptyList(),
    val cleanupRules: List<CleanupRuleEntity> = emptyList(),
    val ruleEvaluations: List<RuleEvaluationPreview> = emptyList(),
    val aiAuditLogs: List<AiAuditLogEntity> = emptyList(),
    val totalProviderTokens: Long = 0L,
    val aiConfig: AiAdapterConfig = AiAdapterConfig(),
    val todayUsageSummary: AiUsageSummary = AiUsageSummary(
        rangeOption = UsageRangeOption.TODAY,
        totalTokens = 0L,
        inputTokens = 0L,
        outputTokens = 0L,
        requestCount = 0,
        actualRequestCount = 0,
        estimatedRequestCount = 0,
        cachedHitCount = 0,
        localAnalysisCount = 0,
        activeProviderLabel = "Custom",
        activeModelLabel = "gpt-4o-mini"
    ),
    val sevenDayUsageSummary: AiUsageSummary = AiUsageSummary(
        rangeOption = UsageRangeOption.LAST_7_DAYS,
        totalTokens = 0L,
        inputTokens = 0L,
        outputTokens = 0L,
        requestCount = 0,
        actualRequestCount = 0,
        estimatedRequestCount = 0,
        cachedHitCount = 0,
        localAnalysisCount = 0,
        activeProviderLabel = "Custom",
        activeModelLabel = "gpt-4o-mini"
    ),
    val thirtyDayUsageSummary: AiUsageSummary = AiUsageSummary(
        rangeOption = UsageRangeOption.LAST_30_DAYS,
        totalTokens = 0L,
        inputTokens = 0L,
        outputTokens = 0L,
        requestCount = 0,
        actualRequestCount = 0,
        estimatedRequestCount = 0,
        cachedHitCount = 0,
        localAnalysisCount = 0,
        activeProviderLabel = "Custom",
        activeModelLabel = "gpt-4o-mini"
    ),
    val homeSuggestions: List<AiHomeSuggestion> = emptyList(),
    val activeNaturalCleanupPlan: NaturalLanguageCleanupPlan? = null,
    val pendingPrivacyPreview: AiPrivacyPreview? = null,
    val automationAiProgress: AutomationAiProgress = AutomationAiProgress(),
    val cloudVisionReadiness: CloudVisionReadiness = CloudVisionReadiness(
        isReady = false,
        isLocalOnlyMode = false,
        hasApiKey = false,
        supportsVision = true,
        statusReason = ""
    ),
    val customReviewSetTitle: String? = null,
    val customReviewSetPhotos: List<PhotoEntity>? = null,
    val encryptedCacheEntries: Int = 0,
    val encryptedCacheHitRate: Int = 0,
    val encryptedCacheSizeBytes: Long = 0L,
    val securityStorageDescription: String = "",
    val searchQuery: String = "",
    val selectedCategoryFilter: PhotoCategory? = null,
    val activeQueueIdForSwipe: String? = null,
    val skippedPhotoIds: Set<Long> = emptySet(),
    val undoHistory: List<UndoTriageRecord> = emptyList(),
    val lastUndoRecord: UndoTriageRecord? = null,
    val pendingSystemDeleteRequest: PendingSystemDeleteRequest? = null,
    val lastDeletionResult: DeletionResult? = null,
    val sprintState: SprintSessionState = SprintSessionState(),
    val goalTargetMegabytes: Int = 500,
    val currentGoalPlan: GoalCleanupPlan? = null,
    val sessionSavedBytes: Long = 0L,
    val sessionReviewedCount: Int = 0,
    val sessionKeptCount: Int = 0,
    val sessionMovedToBinCount: Int = 0,
    val showCleanupReceipt: Boolean = false,
    val isSprintCompletionReceipt: Boolean = false,
    // Precomputed scalar metrics (Performance Pass Section 9): O(1) access in Compose
    val totalLibraryBytes: Long = allPhotos.sumOf { it.fileSizeBytes },
    val vaultRecoverableBytes: Long = vaultPhotos.sumOf { it.fileSizeBytes },
    val potentialQueueSavingsBytes: Long = activePhotos
        .filter {
            (it.junkConfidence >= 0.60f || (it.duplicateClusterId != null && !it.isBestShotInCluster)) &&
                !it.isBestShotInCluster &&
                !it.sentimentalProtected
        }
        .sumOf { it.fileSizeBytes },
    val totalCleanableBytes: Long = potentialQueueSavingsBytes + vaultRecoverableBytes,
    val unreviewedCount: Int = activePhotos.count { it.triageStatusEnum == TriageStatus.UNREVIEWED },
    val photoCount: Int = allPhotos.count { !it.isVideo },
    val videoCount: Int = allPhotos.count { it.isVideo },
    val folderCount: Int = allPhotos.map { it.folderName }.distinct().size,
    val peoplePhotoCount: Int = allPhotos.count {
        it.categoryEnum == PhotoCategory.PEOPLE || it.categoryEnum == PhotoCategory.PET
    },
    val cleanableBytes: Long = totalCleanableBytes,
    val vaultBytes: Long = vaultRecoverableBytes,
    val reviewedKeepOrVaultCount: Int = allPhotos.count { it.triageStatusEnum != TriageStatus.UNREVIEWED },
    val libraryHealthScore: Int = if (allPhotos.isNotEmpty()) {
        ((reviewedKeepOrVaultCount * 100f) / allPhotos.size.toFloat()).roundToInt().coerceIn(18, 100)
    } else 100,
    val libraryRevision: Long = 0L,
    val lastDerivationDurationMs: Long = 0L
)

@OptIn(ExperimentalCoroutinesApi::class)
class LuminaViewModel(
    private val repository: LuminaRepository
) : ViewModel() {

    private val _currentDestination = MutableStateFlow(AppDestination.QUEUES)
    val currentDestination: StateFlow<AppDestination> = _currentDestination.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    private val _statusMessage = MutableStateFlow<String?>(null)
    private val _searchQuery = MutableStateFlow("")
    private val _selectedCategory = MutableStateFlow<PhotoCategory?>(null)
    private val _activeSwipeQueueId = MutableStateFlow<String?>(null)
    private val _skippedPhotoIds = MutableStateFlow<Set<Long>>(emptySet())
    private val _aiConfig = MutableStateFlow(repository.loadAiConfig())
    private val _undoHistory = MutableStateFlow<List<UndoTriageRecord>>(emptyList())
    private val _pendingSystemDelete = MutableStateFlow<PendingSystemDeleteRequest?>(null)
    private val _lastDeletionResult = MutableStateFlow<DeletionResult?>(null)
    private val _sprintState = MutableStateFlow(SprintSessionState())
    private val _goalTargetMb = MutableStateFlow(500)
    private val _sessionSavedBytes = MutableStateFlow(0L)
    private val _sessionReviewedCount = MutableStateFlow(0)
    private val _sessionKeptCount = MutableStateFlow(0)
    private val _sessionMovedToBinCount = MutableStateFlow(0)
    private val _showCleanupReceipt = MutableStateFlow(false)
    private val _isSprintCompletionReceipt = MutableStateFlow(false)
    private val _activeNaturalCleanupPlan = MutableStateFlow<NaturalLanguageCleanupPlan?>(null)
    private val _pendingPrivacyPreview = MutableStateFlow<AiPrivacyPreview?>(null)
    private val _automationAiProgress = MutableStateFlow(AutomationAiProgress())
    private val _customReviewSetTitle = MutableStateFlow<String?>(null)
    private val _customReviewSetPhotos = MutableStateFlow<List<PhotoEntity>?>(null)

    private sealed interface PendingPrivacyAiAction {
        data object BatchUnreviewed : PendingPrivacyAiAction
        data class RuleSubjectIdentify(
            val rule: CleanupRuleEntity,
            val candidates: List<PhotoEntity>
        ) : PendingPrivacyAiAction
    }

    private var pendingPrivacyAiAction: PendingPrivacyAiAction? = null
    private var sprintTimerJob: Job? = null
    private var ocrPassJob: Job? = null
    private var automationAiJob: Job? = null
    private val libraryRevisionSequence = AtomicLong(0L)
    private val libraryDerivationCounter = AtomicInteger(0)

    /**
     * Exposes how many times heavy library derivation has executed.
     * Used by RoboLab diagnostics and unit tests to verify that sprint timer ticks,
     * search typing, and scan progress updates do NOT trigger library re-clustering.
     */
    val libraryDerivationCount: Int
        get() = libraryDerivationCounter.get()

    private data class LibraryInputs(
        val photos: List<PhotoEntity>,
        val rules: List<CleanupRuleEntity>,
        val goalMb: Int
    )

    /**
     * Domain 1: Heavy LibraryDerivedState computed on [Dispatchers.Default] ONLY when
     * `allPhotosFlow`, `cleanupRulesFlow`, or `_goalTargetMb` actually changes.
     */
    val libraryDerivedState: StateFlow<LibraryDerivedState> = combine(
        repository.allPhotosFlow,
        repository.cleanupRulesFlow,
        _goalTargetMb
    ) { photos, rules, goalMb ->
        LibraryInputs(photos, rules, goalMb)
    }
        .distinctUntilChanged()
        .mapLatest { input ->
            computeLibraryDerivedState(input.photos, input.rules, input.goalMb)
        }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = LibraryDerivedState()
        )

    private data class AiUsageInputs(
        val logs: List<AiAuditLogEntity>,
        val totalTokens: Long,
        val aiCfg: AiAdapterConfig
    )

    /**
     * Domain 2: AI Usage & Encrypted Cache State computed on [Dispatchers.Default] ONLY when
     * audit logs, token counter, or AI config changes.
     */
    val aiUsageState: StateFlow<AiUsageState> = combine(
        repository.aiAuditLogsFlow,
        repository.totalProviderTokensFlow,
        _aiConfig
    ) { logs, tokens, cfg ->
        AiUsageInputs(logs, tokens, cfg)
    }
        .distinctUntilChanged()
        .mapLatest { input ->
            val today = AiWorkflowsAndUsageEngine.computeTodayUsageSummary(
                allLogs = input.logs,
                activeConfig = input.aiCfg
            )
            val sevenDay = AiWorkflowsAndUsageEngine.computeUsageSummary(
                allLogs = input.logs,
                rangeOption = UsageRangeOption.LAST_7_DAYS,
                activeConfig = input.aiCfg
            )
            val thirtyDay = AiWorkflowsAndUsageEngine.computeUsageSummary(
                allLogs = input.logs,
                rangeOption = UsageRangeOption.LAST_30_DAYS,
                activeConfig = input.aiCfg
            )
            AiUsageState(
                aiAuditLogs = input.logs,
                totalProviderTokens = input.totalTokens,
                todayUsageSummary = today,
                sevenDayUsageSummary = sevenDay,
                thirtyDayUsageSummary = thirtyDay,
                encryptedCacheEntries = repository.encryptedCache.entryCount(),
                encryptedCacheHitRate = repository.encryptedCache.hitRatePercent(),
                encryptedCacheSizeBytes = repository.encryptedCache.encryptedSizeBytes(),
                securityStorageDescription = repository.encryptedCache.securityStorageDescription()
            )
        }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = AiUsageState()
        )

    /**
     * Domain 3: Scan Progress State (isolated so progress bar ticks never trigger library clustering).
     */
    val scanUiState: StateFlow<ScanUiState> = combine(
        _isScanning,
        repository.scanProgressFlow
    ) { scanning, progress ->
        val active = scanning || progress.isActive
        if (active) {
            RoboPerformanceMonitor.setUiState(RoboPerformanceMonitor.UiPerfState.SCANNING)
        }
        ScanUiState(
            isScanning = active,
            scanProgress = progress
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = ScanUiState(isScanning = true)
    )

    private data class SessionCountersSlice(
        val savedBytes: Long,
        val reviewedCount: Int,
        val keptCount: Int,
        val movedToBinCount: Int
    )

    private data class CustomReviewSlice(
        val queueId: String?,
        val skippedIds: Set<Long>,
        val customTitle: String?,
        val customPhotos: List<PhotoEntity>?
    )

    /**
     * Domain 4: Review Session State (sprint timer, undo stack, session counters, active queue).
     * Isolated from LibraryDerivedState so `5:00 -> 4:59` sprint ticks are O(1) scalar updates.
     */
    val reviewSessionState: StateFlow<ReviewSessionState> = combine(
        _undoHistory,
        _sprintState,
        combine(
            _sessionSavedBytes,
            _sessionReviewedCount,
            _sessionKeptCount,
            _sessionMovedToBinCount
        ) { saved, reviewed, kept, binned ->
            SessionCountersSlice(saved, reviewed, kept, binned)
        },
        combine(
            _activeSwipeQueueId,
            _skippedPhotoIds,
            _customReviewSetTitle,
            _customReviewSetPhotos
        ) { qId, skipped, cTitle, cPhotos ->
            CustomReviewSlice(qId, skipped, cTitle, cPhotos)
        }
    ) { undoStack, sprint, counters, customSlice ->
        ReviewSessionState(
            activeQueueIdForSwipe = customSlice.queueId,
            skippedPhotoIds = customSlice.skippedIds,
            undoHistory = undoStack,
            lastUndoRecord = undoStack.firstOrNull(),
            sprintState = sprint,
            sessionSavedBytes = counters.savedBytes,
            sessionReviewedCount = counters.reviewedCount,
            sessionKeptCount = counters.keptCount,
            sessionMovedToBinCount = counters.movedToBinCount,
            customReviewSetTitle = customSlice.customTitle,
            customReviewSetPhotos = customSlice.customPhotos
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = ReviewSessionState()
    )

    private data class FilterBarSlice(
        val banner: String?,
        val query: String,
        val category: PhotoCategory?,
        val aiCfg: AiAdapterConfig,
        val goalMb: Int
    )

    private data class ModalStateSlice(
        val pendingDelete: PendingSystemDeleteRequest?,
        val lastDeleteResult: DeletionResult?,
        val showReceipt: Boolean,
        val sprintReceipt: Boolean,
        val activeCleanupPlan: NaturalLanguageCleanupPlan?,
        val pendingPrivacy: AiPrivacyPreview?,
        val automationProgress: AutomationAiProgress
    )

    /**
     * Domain 5: Transient UI State (search query, selected category, banners, modals).
     */
    val uiTransientState: StateFlow<UiTransientState> = combine(
        combine(
            _statusMessage,
            _searchQuery,
            _selectedCategory,
            _aiConfig,
            _goalTargetMb
        ) { banner, query, category, aiCfg, goalMb ->
            FilterBarSlice(banner, query, category, aiCfg, goalMb)
        },
        combine(
            combine(_pendingSystemDelete, _lastDeletionResult, _showCleanupReceipt) { pd, ldr, sr ->
                Triple(pd, ldr, sr)
            },
            combine(_isSprintCompletionReceipt, _activeNaturalCleanupPlan, _pendingPrivacyPreview, _automationAiProgress) { scr, ncp, pp, prog ->
                Pair(Triple(scr, ncp, pp), prog)
            }
        ) { delTriple, planPair ->
            ModalStateSlice(
                pendingDelete = delTriple.first,
                lastDeleteResult = delTriple.second,
                showReceipt = delTriple.third,
                sprintReceipt = planPair.first.first,
                activeCleanupPlan = planPair.first.second,
                pendingPrivacy = planPair.first.third,
                automationProgress = planPair.second
            )
        }
    ) { filterSlice, modalSlice ->
        UiTransientState(
            statusBannerMessage = filterSlice.banner,
            searchQuery = filterSlice.query,
            selectedCategoryFilter = filterSlice.category,
            aiConfig = filterSlice.aiCfg,
            goalTargetMegabytes = filterSlice.goalMb,
            pendingSystemDeleteRequest = modalSlice.pendingDelete,
            lastDeletionResult = modalSlice.lastDeleteResult,
            showCleanupReceipt = modalSlice.showReceipt,
            isSprintCompletionReceipt = modalSlice.sprintReceipt,
            activeNaturalCleanupPlan = modalSlice.activeCleanupPlan,
            pendingPrivacyPreview = modalSlice.pendingPrivacy,
            automationAiProgress = modalSlice.automationProgress,
            cloudVisionReadiness = repository.evaluateCloudVisionReadiness()
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = UiTransientState()
    )

    /**
     * Unified UI state assembled via O(1) field copies from the 5 independent domain StateFlows.
     */
    val uiState: StateFlow<LuminaUiState> = combine(
        libraryDerivedState,
        aiUsageState,
        scanUiState,
        reviewSessionState,
        uiTransientState
    ) { lib, ai, scan, session, transient ->
        LuminaUiState(
            isScanning = scan.isScanning,
            scanProgress = scan.scanProgress,
            statusBannerMessage = transient.statusBannerMessage,
            allPhotos = lib.allPhotos,
            activePhotos = lib.activePhotos,
            vaultPhotos = lib.vaultPhotos,
            recentPhotos = lib.recentPhotos,
            smartBatches = lib.smartBatches,
            duplicateClusters = lib.duplicateClusters,
            cleanupRules = lib.cleanupRules,
            ruleEvaluations = lib.ruleEvaluations,
            aiAuditLogs = ai.aiAuditLogs,
            totalProviderTokens = ai.totalProviderTokens,
            aiConfig = transient.aiConfig,
            todayUsageSummary = ai.todayUsageSummary,
            sevenDayUsageSummary = ai.sevenDayUsageSummary,
            thirtyDayUsageSummary = ai.thirtyDayUsageSummary,
            homeSuggestions = lib.homeSuggestions,
            activeNaturalCleanupPlan = transient.activeNaturalCleanupPlan,
            pendingPrivacyPreview = transient.pendingPrivacyPreview,
            automationAiProgress = transient.automationAiProgress,
            cloudVisionReadiness = transient.cloudVisionReadiness,
            customReviewSetTitle = session.customReviewSetTitle,
            customReviewSetPhotos = session.customReviewSetPhotos,
            encryptedCacheEntries = ai.encryptedCacheEntries,
            encryptedCacheHitRate = ai.encryptedCacheHitRate,
            encryptedCacheSizeBytes = ai.encryptedCacheSizeBytes,
            securityStorageDescription = ai.securityStorageDescription,
            searchQuery = transient.searchQuery,
            selectedCategoryFilter = transient.selectedCategoryFilter,
            activeQueueIdForSwipe = session.activeQueueIdForSwipe,
            skippedPhotoIds = session.skippedPhotoIds,
            undoHistory = session.undoHistory,
            lastUndoRecord = session.lastUndoRecord,
            pendingSystemDeleteRequest = transient.pendingSystemDeleteRequest,
            lastDeletionResult = transient.lastDeletionResult,
            sprintState = session.sprintState,
            goalTargetMegabytes = transient.goalTargetMegabytes,
            currentGoalPlan = lib.currentGoalPlan,
            sessionSavedBytes = session.sessionSavedBytes,
            sessionReviewedCount = session.sessionReviewedCount,
            sessionKeptCount = session.sessionKeptCount,
            sessionMovedToBinCount = session.sessionMovedToBinCount,
            showCleanupReceipt = transient.showCleanupReceipt,
            isSprintCompletionReceipt = transient.isSprintCompletionReceipt,
            totalLibraryBytes = lib.totalLibraryBytes,
            vaultRecoverableBytes = lib.vaultRecoverableBytes,
            potentialQueueSavingsBytes = lib.potentialQueueSavingsBytes,
            totalCleanableBytes = lib.totalCleanableBytes,
            unreviewedCount = lib.unreviewedCount,
            photoCount = lib.photoCount,
            videoCount = lib.videoCount,
            folderCount = lib.folderCount,
            peoplePhotoCount = lib.peoplePhotoCount,
            cleanableBytes = lib.cleanableBytes,
            vaultBytes = lib.vaultBytes,
            reviewedKeepOrVaultCount = lib.reviewedKeepOrVaultCount,
            libraryHealthScore = lib.libraryHealthScore,
            libraryRevision = lib.libraryRevision,
            lastDerivationDurationMs = lib.derivationDurationMs
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = LuminaUiState(isScanning = true)
    )

    internal fun computeLibraryDerivedState(
        photos: List<PhotoEntity>,
        rules: List<CleanupRuleEntity>,
        goalMb: Int
    ): LibraryDerivedState {
        val startMs = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(System.currentTimeMillis())
        libraryDerivationCounter.incrementAndGet()
        val rev = libraryRevisionSequence.incrementAndGet()

        val activePhotos = ArrayList<PhotoEntity>(photos.size)
        val vaultPhotos = ArrayList<PhotoEntity>()
        var totalLibBytes = 0L
        var vaultBytes = 0L
        var potentialQueueBytes = 0L
        var unreviewedCnt = 0
        var photoCnt = 0
        var videoCnt = 0
        var peopleCnt = 0
        var reviewedCnt = 0
        val folderNames = HashSet<String>()

        for (item in photos) {
            totalLibBytes += item.fileSizeBytes
            if (item.isVideo) videoCnt++ else photoCnt++
            if (item.folderName.isNotBlank()) folderNames.add(item.folderName)
            val cat = item.categoryEnum
            if (cat == PhotoCategory.PEOPLE || cat == PhotoCategory.PET) {
                peopleCnt++
            }
            val status = item.triageStatusEnum
            if (status != TriageStatus.UNREVIEWED) {
                reviewedCnt++
            }
            if (status == TriageStatus.TRASH_VAULT) {
                vaultPhotos.add(item)
                vaultBytes += item.fileSizeBytes
            } else {
                activePhotos.add(item)
                if (status == TriageStatus.UNREVIEWED) {
                    unreviewedCnt++
                }
                val isCandidate = (item.junkConfidence >= 0.60f ||
                    (item.duplicateClusterId != null && !item.isBestShotInCluster)) &&
                    !item.isBestShotInCluster &&
                    !item.sentimentalProtected
                if (isCandidate) {
                    potentialQueueBytes += item.fileSizeBytes
                }
            }
        }

        val smartBatches = buildSmartBatches(activePhotos)
        val duplicateClusters = buildDuplicateClusters(activePhotos)
        val ruleEvaluations = rules.map { rule ->
            NaturalLanguageRuleEngine.evaluateRule(rule, photos)
        }
        val goalPlan = NaturalLanguageRuleEngine.buildCleanupGoalPlan(
            targetBytes = goalMb * 1_000_000L,
            allPhotos = photos
        )
        val suggestions = AiWorkflowsAndUsageEngine.generateHomeSuggestions(activePhotos)
        val recentPhotos = activePhotos
            .sortedByDescending { it.dateTakenEpochMs }
            .take(8)
        val totalCleanable = potentialQueueBytes + vaultBytes
        val healthScore = if (photos.isNotEmpty()) {
            ((reviewedCnt * 100f) / photos.size.toFloat()).roundToInt().coerceIn(18, 100)
        } else {
            100
        }

        val endMs = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(System.currentTimeMillis())
        val elapsed = (endMs - startMs).coerceAtLeast(0L)
        RoboPerformanceMonitor.lastDashboardDerivationMs = elapsed

        return LibraryDerivedState(
            libraryRevision = rev,
            allPhotos = photos,
            activePhotos = activePhotos,
            vaultPhotos = vaultPhotos,
            recentPhotos = recentPhotos,
            smartBatches = smartBatches,
            duplicateClusters = duplicateClusters,
            cleanupRules = rules,
            ruleEvaluations = ruleEvaluations,
            currentGoalPlan = goalPlan,
            homeSuggestions = suggestions,
            totalLibraryBytes = totalLibBytes,
            vaultRecoverableBytes = vaultBytes,
            potentialQueueSavingsBytes = potentialQueueBytes,
            totalCleanableBytes = totalCleanable,
            unreviewedCount = unreviewedCnt,
            photoCount = photoCnt,
            videoCount = videoCnt,
            folderCount = folderNames.size,
            peoplePhotoCount = peopleCnt,
            cleanableBytes = totalCleanable,
            vaultBytes = vaultBytes,
            reviewedKeepOrVaultCount = reviewedCnt,
            libraryHealthScore = healthScore,
            derivationDurationMs = elapsed
        )
    }

    init {
        viewModelScope.launch {
            _isScanning.value = true
            repository.ensureSeededAndScanned()
            _isScanning.value = false
            schedulePendingLocalOcrPass()
        }
    }

    private fun schedulePendingLocalOcrPass(limit: Int = 24) {
        ocrPassJob?.cancel()
        ocrPassJob = viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                repository.runPendingLocalOcrPass(limit = limit)
            }
        }
    }

    private fun pushUndoRecord(record: UndoTriageRecord) {
        _undoHistory.value = (listOf(record) + _undoHistory.value).take(MAX_UNDO_HISTORY_SIZE)
    }

    fun navigateTo(destination: AppDestination) {
        _currentDestination.value = destination
    }

    fun openQueueInSwipeDeck(queueId: String?) {
        _customReviewSetPhotos.value = null
        _customReviewSetTitle.value = null
        _activeSwipeQueueId.value = queueId
        _skippedPhotoIds.value = emptySet()
        _currentDestination.value = AppDestination.SWIPE_DECK
    }

    fun openCustomReviewSet(title: String, photos: List<PhotoEntity>) {
        _customReviewSetTitle.value = title
        _customReviewSetPhotos.value = photos
        _activeSwipeQueueId.value = null
        _skippedPhotoIds.value = emptySet()
        _currentDestination.value = AppDestination.SWIPE_DECK
    }

    fun clearCustomReviewSet() {
        _customReviewSetTitle.value = null
        _customReviewSetPhotos.value = null
    }

    fun openCategoryInCollections(category: PhotoCategory?) {
        _selectedCategory.value = category
        _currentDestination.value = AppDestination.CLUSTERS
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun selectCategoryFilter(category: PhotoCategory?) {
        _selectedCategory.value = if (_selectedCategory.value == category) null else category
    }

    fun dismissBanner() {
        _statusMessage.value = null
    }

    fun openCleanupReceipt() {
        _isSprintCompletionReceipt.value = false
        _showCleanupReceipt.value = true
    }

    fun dismissCleanupReceipt() {
        _showCleanupReceipt.value = false
        _isSprintCompletionReceipt.value = false
    }

    fun dismissLastDeletionResult() {
        _lastDeletionResult.value = null
    }

    fun triggerLibraryRescan(resumeFromCheckpoint: Boolean = false) {
        viewModelScope.launch {
            _isScanning.value = true
            _statusMessage.value = if (resumeFromCheckpoint) {
                "Resuming library scan..."
            } else {
                "Scanning phone photos & videos..."
            }
            delay(100)
            val newCount = if (resumeFromCheckpoint) {
                repository.scanFullPhoneMediaLibrary(resumeFromCheckpoint = true)
            } else {
                repository.rescanAndClusterLibrary()
            }
            _isScanning.value = false
            schedulePendingLocalOcrPass()
            val totalNow = uiState.value.allPhotos.size
            _statusMessage.value = if (newCount > 0) {
                "Added $newCount new item(s) • $totalNow total in library."
            } else if (totalNow > 0) {
                "Library up to date ($totalNow items)."
            } else {
                "Grant photo & video permission or pick from Google Photos to begin."
            }
        }
    }

    fun pauseLibraryScan() {
        repository.pauseIncrementalScan()
        _isScanning.value = false
        _statusMessage.value = "Library scan paused. You can resume anytime."
    }

    fun resumeLibraryScan() {
        repository.resumeIncrementalScan()
        triggerLibraryRescan(resumeFromCheckpoint = true)
    }

    fun cancelLibraryScan() {
        repository.cancelIncrementalScan()
        _isScanning.value = false
        _statusMessage.value = "Library scan cancelled."
    }

    fun onPhotosPicked(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _isScanning.value = true
            _statusMessage.value = "Importing ${uris.size} item(s)..."
            val count = repository.importPhotosFromPicker(uris)
            _isScanning.value = false
            schedulePendingLocalOcrPass()
            _statusMessage.value = "Imported $count photo(s)/video(s)."
        }
    }

    fun skipPhotoInReview(photo: PhotoEntity, deckPhotoIds: List<Long> = emptyList()) {
        val nextSkipped = _skippedPhotoIds.value + photo.id
        if (deckPhotoIds.isNotEmpty() && deckPhotoIds.all { it in nextSkipped }) {
            // Wrap cleanly around skipped items so Skip never stalls on a frozen card
            _skippedPhotoIds.value = if (deckPhotoIds.size > 1) setOf(photo.id) else emptySet()
            _statusMessage.value = if (deckPhotoIds.size > 1) {
                "Wrapped back to skipped items in this queue."
            } else {
                "Only 1 item remaining in this queue."
            }
        } else {
            _skippedPhotoIds.value = nextSkipped
        }
    }

    fun clearSkippedPhotos() {
        _skippedPhotoIds.value = emptySet()
    }

    /**
     * P0 Identity-verified swipe triage:
     * Verifies both `photo.id` and `photo.uriString` (plus revision metadata) against the database row.
     * NEVER falls back to updating by ID alone. If verification fails, no mutation occurs and the
     * user sees a non-alarming refresh notice.
     */
    fun swipeTriagePhoto(photo: PhotoEntity, targetStatus: TriageStatus) {
        viewModelScope.launch {
            val prevStatus = photo.triageStatusEnum
            val outcome = repository.triagePhotoVerified(photo, targetStatus)
            if (!outcome.allSucceeded) {
                _statusMessage.value = outcome.userRefreshNotice
                    ?: MediaIdentityVerifier.STALE_SINGLE_ITEM_NOTICE
                return@launch
            }

            _sessionReviewedCount.value += 1
            if (targetStatus == TriageStatus.TRASH_VAULT) {
                _sessionSavedBytes.value += photo.fileSizeBytes
                _sessionMovedToBinCount.value += 1
            } else if (targetStatus == TriageStatus.KEEP || targetStatus == TriageStatus.FAVORITE_ARCHIVE) {
                _sessionKeptCount.value += 1
            }

            val actionPrefix = when (targetStatus) {
                TriageStatus.TRASH_VAULT -> "Review Bin"
                TriageStatus.KEEP -> "Keep"
                TriageStatus.FAVORITE_ARCHIVE -> "Favorite"
                TriageStatus.UNREVIEWED -> "Unreviewed"
            }
            val categoryLabel = when (targetStatus) {
                TriageStatus.TRASH_VAULT -> "Moved to Review Bin"
                TriageStatus.KEEP -> "Kept safe"
                TriageStatus.FAVORITE_ARCHIVE -> "Saved to Favorites"
                TriageStatus.UNREVIEWED -> "Reset to Unreviewed"
            }

            pushUndoRecord(
                UndoTriageRecord(
                    entries = listOf(
                        VerifiedUndoEntry(
                            photoId = photo.id,
                            expectedUri = photo.uriString,
                            previousStatus = prevStatus
                        )
                    ),
                    description = "$actionPrefix — ${photo.title}",
                    actionCategory = categoryLabel,
                    bytesAffected = photo.fileSizeBytes
                )
            )

            if (_sprintState.value.isActive) {
                val cur = _sprintState.value
                val addedBytes = if (targetStatus == TriageStatus.TRASH_VAULT) photo.fileSizeBytes else 0L
                val nextCount = cur.completedCount + 1
                val finished = nextCount >= cur.targetCount
                _sprintState.value = cur.copy(
                    completedCount = nextCount,
                    recoveredBytesInSprint = cur.recoveredBytesInSprint + addedBytes,
                    isActive = !finished
                )
                if (finished) {
                    sprintTimerJob?.cancel()
                    _isSprintCompletionReceipt.value = true
                    _showCleanupReceipt.value = true
                    _statusMessage.value = "Nice work • $nextCount reviewed • ${formatBytes(cur.recoveredBytesInSprint + addedBytes)} cleaned"
                }
            }
        }
    }

    fun batchMoveToVault(photos: List<PhotoEntity>, reasonLabel: String) {
        if (photos.isEmpty()) return
        viewModelScope.launch {
            val outcome = repository.triageBatchVerified(
                photos = photos,
                newStatus = TriageStatus.TRASH_VAULT,
                actionName = "batch_vault_$reasonLabel"
            )
            val rejectedIds = outcome.auditEvents.map { it.requestedId }.toSet()
            val verifiedPhotos = photos.filterNot { it.id in rejectedIds }

            if (verifiedPhotos.isNotEmpty()) {
                val movedBytes = verifiedPhotos.sumOf { it.fileSizeBytes }
                _sessionSavedBytes.value += movedBytes
                _sessionReviewedCount.value += verifiedPhotos.size
                _sessionMovedToBinCount.value += verifiedPhotos.size
                val isClusterCleanup = reasonLabel.contains("Cluster", ignoreCase = true)
                val desc = if (isClusterCleanup) {
                    "Cluster cleanup — ${verifiedPhotos.size} extras"
                } else {
                    "Review Bin — ${verifiedPhotos.size} items ($reasonLabel)"
                }
                pushUndoRecord(
                    UndoTriageRecord(
                        entries = verifiedPhotos.map { item ->
                            VerifiedUndoEntry(
                                photoId = item.id,
                                expectedUri = item.uriString,
                                previousStatus = item.triageStatusEnum
                            )
                        },
                        description = desc,
                        actionCategory = reasonLabel,
                        bytesAffected = movedBytes
                    )
                )
                _statusMessage.value = outcome.userRefreshNotice
                    ?: "Moved ${verifiedPhotos.size} item(s) (${formatBytes(movedBytes)}) to Review Bin."
            } else {
                _statusMessage.value = outcome.userRefreshNotice
                    ?: MediaIdentityVerifier.STALE_SINGLE_ITEM_NOTICE
            }
        }
    }

    fun undoLastTriage() {
        if (_undoHistory.value.isEmpty()) return
        undoDecisionAt(0)
    }

    fun undoDecisionAt(index: Int) {
        val stack = _undoHistory.value
        if (index !in stack.indices) return
        val record = stack[index]
        _undoHistory.value = stack.toMutableList().also { it.removeAt(index) }

        viewModelScope.launch {
            if (record.bestShotRevertClusterId != null && record.bestShotRevertPhotoId != null) {
                val ok = repository.selectBestShotInCluster(
                    clusterId = record.bestShotRevertClusterId,
                    chosenBestPhotoId = record.bestShotRevertPhotoId
                )
                _statusMessage.value = if (ok) {
                    "Undid: ${record.description}"
                } else {
                    MediaIdentityVerifier.STALE_SINGLE_ITEM_NOTICE
                }
            } else if (record.entries.isNotEmpty()) {
                val outcome = repository.undoTriageVerified(record.entries)
                _statusMessage.value = outcome.userRefreshNotice ?: "Undid: ${record.description}"
            }
        }
    }

    fun restoreFromVault(photos: List<PhotoEntity>) {
        if (photos.isEmpty()) return
        viewModelScope.launch {
            val outcome = repository.restoreVaultItemsVerified(photos)
            _statusMessage.value = outcome.userRefreshNotice
                ?: "Restored ${outcome.verifiedUpdatedCount} item(s) from Review Bin."
        }
    }

    /**
     * Initiates P0 permanent deletion via [MediaDeletionCoordinator]:
     * - Never removes Room rows unless the underlying source file/URI is confirmed deleted.
     * - Reports ONLY confirmed-deleted bytes.
     * - If Android 11+ MediaStore requires a system confirmation dialog, emits [pendingSystemDeleteRequest].
     * - Note: Confirmed permanent deletions NEVER enter the Undo stack.
     */
    fun confirmTwoStepPermanentDelete(vaultPhotos: List<PhotoEntity>) {
        if (vaultPhotos.isEmpty()) return
        viewModelScope.launch {
            when (val outcome = repository.executePermanentDelete(vaultPhotos)) {
                is DeletionExecutionOutcome.Completed -> {
                    applyDeletionResultBanner(outcome.result)
                }
                is DeletionExecutionOutcome.RequiresSystemDialog -> {
                    _pendingSystemDelete.value = PendingSystemDeleteRequest(
                        totalRequestedCount = vaultPhotos.size,
                        intentSender = outcome.intentSender,
                        pendingItems = outcome.pendingItems,
                        partialDirectDeletedCount = outcome.partialDirectDeletedCount,
                        partialDirectFreedBytes = outcome.partialDirectFreedBytes,
                        preFailedItems = outcome.preFailedItems,
                        partialDirectDeletedPhotoIds = outcome.partialDirectDeletedPhotoIds
                    )
                }
            }
        }
    }

    fun removeUnremovableBinReferences(failedItems: List<FailedDeletionItem>) {
        val targetIds = failedItems
            .filter { it.isReadOnlyReference || it.isMissingSource }
            .map { it.photoId }
            .toSet()
        if (targetIds.isEmpty()) return
        val targets = uiState.value.vaultPhotos.filter { it.id in targetIds }
        if (targets.isEmpty()) return
        viewModelScope.launch {
            val result = repository.removeUnremovableReferencesFromBin(targets)
            applyDeletionResultBanner(result)
        }
    }

    fun onSystemDeleteDialogResult(confirmedOk: Boolean) {
        val pending = _pendingSystemDelete.value ?: return
        _pendingSystemDelete.value = null
        viewModelScope.launch {
            val finalResult = repository.finalizeSystemDelete(
                totalRequestedCount = pending.totalRequestedCount,
                pendingItems = pending.pendingItems,
                systemDialogConfirmedOk = confirmedOk,
                partialDirectDeletedCount = pending.partialDirectDeletedCount,
                partialDirectFreedBytes = pending.partialDirectFreedBytes,
                preFailedItems = pending.preFailedItems,
                partialDirectDeletedPhotoIds = pending.partialDirectDeletedPhotoIds
            )
            applyDeletionResultBanner(finalResult)
        }
    }

    private fun applyDeletionResultBanner(result: DeletionResult) {
        _lastDeletionResult.value = result
        if (result.confirmedDeletedPhotoIds.isNotEmpty()) {
            val deletedIds = result.confirmedDeletedPhotoIds
            _undoHistory.value = _undoHistory.value.filterNot { rec ->
                rec.photoIds.any { it in deletedIds }
            }
        } else if (result.confirmedDeletedCount > 0 || result.referenceRemovedCount > 0) {
            val remainingIds = uiState.value.allPhotos.map { it.id }.toSet()
            _undoHistory.value = _undoHistory.value.filter { rec ->
                rec.photoIds.all { it in remainingIds }
            }
        }
        _statusMessage.value = when {
            result.confirmedDeletedCount > 0 && result.failedCount == 0 ->
                "${formatBytes(result.confirmedFreedBytes)} actually recovered (${result.confirmedDeletedCount} item(s) permanently deleted)."
            result.referenceRemovedCount > 0 && result.confirmedDeletedCount == 0 && result.failedCount == 0 ->
                "Removed ${result.referenceRemovedCount} Photo Picker / missing reference(s) from RoboPhoto Review Bin."
            result.confirmedDeletedCount > 0 && result.failedCount > 0 ->
                "${formatBytes(result.confirmedFreedBytes)} actually recovered (${result.confirmedDeletedCount} deleted). ${result.failedCount} item(s) remain safely in Review Bin."
            else ->
                "Could not delete ${result.failedCount} item(s) from device storage; see Review Bin details."
        }
    }

    fun renameDuplicateCluster(clusterId: String, newTitle: String) {
        viewModelScope.launch {
            repository.renameDuplicateCluster(clusterId, newTitle)
            _statusMessage.value = "Renamed group to \"${newTitle.trim()}\""
        }
    }

    fun markPhotoNotDuplicate(photo: PhotoEntity) {
        viewModelScope.launch {
            val ok = repository.markPhotoNotDuplicate(photo)
            _statusMessage.value = if (ok) {
                "Removed \"${photo.title}\" from duplicate group."
            } else {
                MediaIdentityVerifier.STALE_SINGLE_ITEM_NOTICE
            }
        }
    }

    fun selectBestShotInCluster(clusterId: String, photoId: Long) {
        viewModelScope.launch {
            val existingCluster = uiState.value.duplicateClusters.find { it.clusterId == clusterId }
            val previousBestShot = existingCluster?.bestShot
            val targetPhoto = existingCluster?.allMembers?.find { it.id == photoId }
            val ok = repository.selectBestShotInCluster(clusterId, photoId)
            if (ok) {
                if (previousBestShot != null && previousBestShot.id != photoId) {
                    pushUndoRecord(
                        UndoTriageRecord(
                            entries = emptyList(),
                            description = "Best Shot — ${targetPhoto?.title ?: "#$photoId"}",
                            actionCategory = "Manual Best Shot selection",
                            bytesAffected = 0L,
                            bestShotRevertClusterId = clusterId,
                            bestShotRevertPhotoId = previousBestShot.id
                        )
                    )
                }
                _statusMessage.value = "Selected Best Shot: ${targetPhoto?.title ?: "Updated"}"
            } else {
                _statusMessage.value = MediaIdentityVerifier.STALE_SINGLE_ITEM_NOTICE
            }
        }
    }

    fun startFiveMinuteSprint() {
        sprintTimerJob?.cancel()
        val unreviewedCount = uiState.value.activePhotos.count { it.triageStatusEnum == TriageStatus.UNREVIEWED }
        val target = minOf(25, maxOf(5, unreviewedCount))
        _sprintState.value = SprintSessionState(
            isActive = true,
            remainingSeconds = 300,
            targetCount = target,
            completedCount = 0,
            recoveredBytesInSprint = 0L
        )
        _activeSwipeQueueId.value = null
        _skippedPhotoIds.value = emptySet()
        _currentDestination.value = AppDestination.SWIPE_DECK

        sprintTimerJob = viewModelScope.launch {
            while (_sprintState.value.isActive && _sprintState.value.remainingSeconds > 0) {
                delay(1000L)
                val cur = _sprintState.value
                if (!cur.isActive) break
                val nextSeconds = (cur.remainingSeconds - 1).coerceAtLeast(0)
                _sprintState.value = cur.copy(
                    remainingSeconds = nextSeconds,
                    isActive = nextSeconds > 0
                )
                if (nextSeconds == 0) {
                    _isSprintCompletionReceipt.value = true
                    _showCleanupReceipt.value = true
                }
            }
        }
    }

    fun stopSprintSession() {
        sprintTimerJob?.cancel()
        val cur = _sprintState.value
        _sprintState.value = cur.copy(isActive = false)
        if (cur.completedCount > 0) {
            _isSprintCompletionReceipt.value = true
            _showCleanupReceipt.value = true
        }
    }

    fun updateGoalTargetMb(megabytes: Int) {
        _goalTargetMb.value = megabytes.coerceIn(50, 10_000)
    }

    fun createNaturalLanguageRule(prompt: String) {
        if (prompt.isBlank()) return
        viewModelScope.launch {
            val created = repository.addNaturalLanguageRule(prompt)
            val eval = NaturalLanguageRuleEngine.evaluateRule(created, uiState.value.allPhotos)
            val unchecked = if (created.requiredKeywordsCsv.isNotBlank()) {
                repository.filterUncheckedRuleCandidates(created.rawNaturalPrompt, eval.unmatchedStructuralCandidates)
            } else {
                emptyList()
            }
            val readiness = repository.evaluateCloudVisionReadiness()
            when {
                created.requiredKeywordsCsv.isNotBlank() && unchecked.isNotEmpty() && readiness.isReady -> {
                    _statusMessage.value = "Saved automation: ${created.title}"
                    requestRuleAiIdentification(created)
                }
                created.requiredKeywordsCsv.isNotBlank() && unchecked.isNotEmpty() && !readiness.isReady && eval.matchedForCleanup.isEmpty() -> {
                    _statusMessage.value = "Saved \"${created.title}\" (0 local matches). ${readiness.statusReason}"
                }
                else -> {
                    _statusMessage.value = "Saved automation: ${created.title}"
                }
            }
        }
    }

    /**
     * Generates a structured Natural-Language Cleanup Plan preview (Pass 3 Sections I & J)
     * without immediately deleting anything.
     */
    fun previewNaturalLanguageCleanupPlan(prompt: String) {
        if (prompt.isBlank()) return
        val plan = AiWorkflowsAndUsageEngine.generateCleanupPlan(
            naturalQuery = prompt,
            allPhotos = uiState.value.allPhotos
        )
        _activeNaturalCleanupPlan.value = plan
    }

    fun dismissNaturalCleanupPlan() {
        _activeNaturalCleanupPlan.value = null
    }

    fun reviewNaturalCleanupPlan(plan: NaturalLanguageCleanupPlan) {
        _activeNaturalCleanupPlan.value = null
        if (plan.candidates.isNotEmpty()) {
            openCustomReviewSet(title = plan.title, photos = plan.candidates)
        } else {
            _statusMessage.value = "No matching items to review for \"${plan.title}\"."
        }
    }

    fun saveCleanupPlanAsAutomation(plan: NaturalLanguageCleanupPlan) {
        viewModelScope.launch {
            val created = repository.addNaturalLanguageRule(plan.rawPrompt)
            _activeNaturalCleanupPlan.value = null
            val eval = NaturalLanguageRuleEngine.evaluateRule(created, uiState.value.allPhotos)
            val unchecked = if (created.requiredKeywordsCsv.isNotBlank()) {
                repository.filterUncheckedRuleCandidates(created.rawNaturalPrompt, eval.unmatchedStructuralCandidates)
            } else {
                emptyList()
            }
            val readiness = repository.evaluateCloudVisionReadiness()
            if (created.requiredKeywordsCsv.isNotBlank() && unchecked.isNotEmpty() && readiness.isReady) {
                _statusMessage.value = "Saved automation: ${created.title}"
                requestRuleAiIdentification(created)
            } else {
                _statusMessage.value = "Saved automation: ${created.title}"
            }
        }
    }

    fun countUncheckedCandidatesForRule(
        rulePrompt: String,
        unmatchedStructuralCandidates: List<PhotoEntity>
    ): Int {
        if (rulePrompt.isBlank() || unmatchedStructuralCandidates.isEmpty()) return 0
        return repository.filterUncheckedRuleCandidates(rulePrompt, unmatchedStructuralCandidates).size
    }

    fun requestPromptAiIdentification(prompt: String) {
        val clean = prompt.trim()
        if (clean.isEmpty()) return
        val parsedRule = NaturalLanguageRuleEngine.parseNaturalLanguageToRule(clean)
        requestRuleAiIdentification(parsedRule)
    }

    fun requestRuleAiIdentification(rule: CleanupRuleEntity) {
        if (_automationAiProgress.value.isRunning) {
            _statusMessage.value = "AI identification is already running (${_automationAiProgress.value.processed}/${_automationAiProgress.value.total})."
            return
        }
        val eval = NaturalLanguageRuleEngine.evaluateRule(rule, uiState.value.allPhotos)
        val structural = eval.unmatchedStructuralCandidates
        if (structural.isEmpty()) {
            _statusMessage.value = if (eval.matchedForCleanup.isNotEmpty()) {
                "Found ${eval.matchedForCleanup.size} matching item(s) for \"${rule.title}\"."
            } else {
                "No candidate photos match this rule's filters."
            }
            return
        }
        val unchecked = repository.filterUncheckedRuleCandidates(rule.rawNaturalPrompt, structural)
        if (unchecked.isEmpty()) {
            _statusMessage.value = "All ${structural.size} candidate item(s) were already AI-checked for \"${rule.rawNaturalPrompt}\"."
            return
        }

        val readiness = repository.evaluateCloudVisionReadiness()
        if (!readiness.isReady) {
            _statusMessage.value = readiness.statusReason
            return
        }

        val cfg = _aiConfig.value
        if (!cfg.skipPrivacyPreviewDialog) {
            pendingPrivacyAiAction = PendingPrivacyAiAction.RuleSubjectIdentify(
                rule = rule,
                candidates = unchecked
            )
            _pendingPrivacyPreview.value = repository.aiAdapterLayer.buildPrivacyPreview(
                photos = unchecked,
                config = cfg,
                maxBatchSize = 40
            )
        } else {
            executeRuleAiIdentification(rule, unchecked)
        }
    }

    fun cancelAutomationAiIdentification() {
        automationAiJob?.cancel()
        automationAiJob = null
        _automationAiProgress.value = AutomationAiProgress()
        _statusMessage.value = "Stopped AI identification."
    }

    private fun executeRuleAiIdentification(
        rule: CleanupRuleEntity,
        candidates: List<PhotoEntity>
    ) {
        automationAiJob?.cancel()
        val batchCount = minOf(40, candidates.size)
        automationAiJob = viewModelScope.launch {
            _automationAiProgress.value = AutomationAiProgress(
                isRunning = true,
                ruleId = rule.id.takeIf { it > 0L },
                prompt = rule.rawNaturalPrompt,
                processed = 0,
                total = batchCount,
                matchedCount = 0
            )
            _statusMessage.value = "AI identifying \"${rule.rawNaturalPrompt}\" across $batchCount photo(s)..."
            try {
                val outcome = repository.identifyPhotosForRuleSubject(
                    rule = rule,
                    structuralCandidates = candidates,
                    maxBatchSize = 40
                ) { processed, total, matched ->
                    _automationAiProgress.value = AutomationAiProgress(
                        isRunning = true,
                        ruleId = rule.id.takeIf { it > 0L },
                        prompt = rule.rawNaturalPrompt,
                        processed = processed,
                        total = total,
                        matchedCount = matched
                    )
                }
                _statusMessage.value = outcome.statusMessage
                // Refresh open NaturalLanguageCleanupPlanSheet if it matches this prompt
                val openPlan = _activeNaturalCleanupPlan.value
                if (openPlan != null && openPlan.rawPrompt.equals(rule.rawNaturalPrompt, ignoreCase = true)) {
                    val refreshedPhotos = uiState.value.allPhotos
                    _activeNaturalCleanupPlan.value = AiWorkflowsAndUsageEngine.generateCleanupPlan(
                        naturalQuery = openPlan.rawPrompt,
                        allPhotos = refreshedPhotos
                    )
                }
            } finally {
                _automationAiProgress.value = AutomationAiProgress()
            }
        }
    }

    fun openHomeSuggestionInReview(suggestion: AiHomeSuggestion) {
        if (suggestion.candidatePhotos.isEmpty()) return
        openCustomReviewSet(
            title = suggestion.title,
            photos = suggestion.candidatePhotos
        )
    }

    fun toggleCleanupRule(rule: CleanupRuleEntity) {
        viewModelScope.launch {
            repository.toggleRule(rule)
        }
    }

    fun deleteCleanupRule(ruleId: Long) {
        viewModelScope.launch {
            repository.deleteRule(ruleId)
        }
    }

    fun updateAiAdapterConfig(newConfig: AiAdapterConfig) {
        viewModelScope.launch {
            repository.saveAiConfig(newConfig)
            _aiConfig.value = newConfig
            _statusMessage.value = "Saved AI profile: ${newConfig.activeProfileName} (${newConfig.selectedModel})"
        }
    }

    fun inspectSinglePhotoWithAi(photo: PhotoEntity) {
        viewModelScope.launch {
            _isScanning.value = true
            val updated = repository.inspectPhotoWithByokAi(photo)
            _isScanning.value = false
            _statusMessage.value = if (updated != null) {
                "Analyzed ${updated.title}"
            } else {
                MediaIdentityVerifier.STALE_SINGLE_ITEM_NOTICE
            }
        }
    }

    /**
     * Initiates a batch AI pass. If cloud AI is active and the user hasn't opted to skip the
     * Privacy Preview dialog, presents [AiPrivacyPreview] first (Pass 3 Section H).
     */
    fun requestBatchByokAiPass() {
        val unreviewed = uiState.value.activePhotos.filter { it.triageStatusEnum == TriageStatus.UNREVIEWED }
        if (unreviewed.isEmpty()) {
            _statusMessage.value = "No unreviewed items need AI inspection."
            return
        }
        val cfg = _aiConfig.value
        val hasKey = repository.hasSecretKeyFor(cfg.activeProvider) || cfg.customApiKey.isNotBlank()
        if (cfg.privacyMode != PrivacyMode.LOCAL_ONLY && hasKey && !cfg.skipPrivacyPreviewDialog) {
            pendingPrivacyAiAction = PendingPrivacyAiAction.BatchUnreviewed
            _pendingPrivacyPreview.value = repository.aiAdapterLayer.buildPrivacyPreview(
                photos = unreviewed,
                config = cfg,
                maxBatchSize = 12
            )
        } else {
            runBatchByokAiPass()
        }
    }

    fun dismissPrivacyPreview() {
        _pendingPrivacyPreview.value = null
        pendingPrivacyAiAction = null
    }

    fun confirmPrivacyPreviewAndAnalyze(rememberConsent: Boolean = false) {
        val action = pendingPrivacyAiAction
        pendingPrivacyAiAction = null
        _pendingPrivacyPreview.value = null
        if (rememberConsent) {
            val updatedCfg = _aiConfig.value.copy(skipPrivacyPreviewDialog = true)
            viewModelScope.launch {
                repository.saveAiConfig(updatedCfg)
                _aiConfig.value = updatedCfg
            }
        }
        when (action) {
            is PendingPrivacyAiAction.RuleSubjectIdentify ->
                executeRuleAiIdentification(action.rule, action.candidates)
            else ->
                runBatchByokAiPass()
        }
    }

    fun runBatchByokAiPass() {
        viewModelScope.launch {
            val unreviewed = uiState.value.activePhotos.filter { it.triageStatusEnum == TriageStatus.UNREVIEWED }
            if (unreviewed.isEmpty()) return@launch
            _isScanning.value = true
            _statusMessage.value = "Running AI analysis on ${minOf(12, unreviewed.size)} items..."
            val count = repository.runBatchAiInspection(unreviewed)
            _isScanning.value = false
            _statusMessage.value = "AI analysis complete for $count items."
        }
    }

    fun clearEncryptedCache() {
        viewModelScope.launch {
            repository.clearEncryptedAnalysisCache()
            _statusMessage.value = "Cleared analysis cache (API keys & automations preserved)."
        }
    }

    fun hasConfiguredKey(provider: AiProviderType): Boolean {
        return repository.hasSecretKeyFor(provider)
    }

    suspend fun fetchEndpointModels(
        rawEndpoint: String,
        provider: AiProviderType,
        apiKeyOverride: String,
        forceRefresh: Boolean = false
    ): com.example.domain.ai.EndpointModelCatalogResult {
        return repository.fetchAvailableModels(rawEndpoint, provider, apiKeyOverride, forceRefresh)
    }

    suspend fun testAiConnection(
        config: AiAdapterConfig,
        catalogOverride: com.example.domain.ai.EndpointModelCatalogResult? = null
    ): AiConnectionTestResult {
        return repository.testAiConnection(config, catalogOverride)
    }

    suspend fun fetchNanoGptEmbeddingModels(
        rawEndpoint: String = "",
        apiKeyOverride: String = "",
        forceRefresh: Boolean = false
    ): com.example.domain.ai.EmbeddingModelCatalogResult {
        return repository.fetchNanoGptEmbeddingModels(
            rawEndpoint = rawEndpoint,
            apiKeyOverride = apiKeyOverride,
            forceRefresh = forceRefresh
        )
    }

    suspend fun testNanoGptEmbeddingModel(
        model: com.example.domain.ai.DiscoveredEmbeddingModel?,
        modelIdOverride: String,
        rawEndpoint: String = "",
        apiKeyOverride: String = ""
    ): com.example.domain.ai.EmbeddingTestProbeResult {
        return repository.testNanoGptEmbeddingModel(
            model = model,
            modelIdOverride = modelIdOverride,
            rawEndpoint = rawEndpoint,
            apiKeyOverride = apiKeyOverride
        )
    }

    suspend fun testNanoGptEmbeddingConnection(
        model: com.example.domain.ai.DiscoveredEmbeddingModel?,
        modelIdOverride: String,
        rawEndpoint: String = "",
        apiKeyOverride: String = ""
    ): com.example.domain.ai.EmbeddingConnectionTestOutcome {
        return repository.testNanoGptEmbeddingConnection(
            model = model,
            modelIdOverride = modelIdOverride,
            rawEndpoint = rawEndpoint,
            apiKeyOverride = apiKeyOverride
        )
    }

    private fun buildSmartBatches(activePhotos: List<PhotoEntity>): List<SmartCleanupBatch> {
        val unreviewed = activePhotos.filter { it.triageStatusEnum == TriageStatus.UNREVIEWED }

        val exactDuplicates = unreviewed.filter {
            it.duplicateClusterId != null &&
                !it.isBestShotInCluster &&
                it.clusterTypeEnum == MediaClusterType.EXACT_DUPLICATE
        }

        val similarPhotos = unreviewed.filter {
            it.duplicateClusterId != null &&
                !it.isBestShotInCluster &&
                it !in exactDuplicates
        }

        val allDuplicateExtras = unreviewed.filter {
            it.duplicateClusterId != null && !it.isBestShotInCluster
        }

        val screenshots = unreviewed.filter {
            (it.categoryEnum == PhotoCategory.SCREENSHOT || it.categoryEnum == PhotoCategory.MEME) &&
                !it.screenshotSubTypeEnum.isImportantDefault
        }

        val blurryPhotos = unreviewed.filter {
            !it.isVideo && (it.categoryEnum == PhotoCategory.BLURRY || it.sharpnessScore < 42)
        }

        val videoItems = unreviewed.filter {
            it.isVideo || it.categoryEnum == PhotoCategory.VIDEO
        }.sortedByDescending { it.fileSizeBytes }

        val downloadsAndDocs = activePhotos.filter {
            it.categoryEnum == PhotoCategory.DOWNLOAD ||
                it.categoryEnum == PhotoCategory.RECEIPT ||
                it.categoryEnum == PhotoCategory.DOCUMENT ||
                it.screenshotSubTypeEnum.isImportantDefault
        }

        // Strict disjoint split: exactDuplicates stay in Duplicates; all other cluster extras live exclusively in Similar Photos
        val dupGroupPhotos = exactDuplicates

        return listOfNotNull(
            SmartCleanupBatch(
                id = "queue_duplicates",
                title = "Duplicates",
                subtitle = "${dupGroupPhotos.size} exact extras • Best shots safely kept",
                badgeText = formatBytes(dupGroupPhotos.sumOf { it.fileSizeBytes }),
                spineColorHex = 0xFF168BFF,
                photos = dupGroupPhotos,
                totalBytes = dupGroupPhotos.sumOf { it.fileSizeBytes },
                averageConfidence = 0.92f
            ).takeIf { it.photos.isNotEmpty() },
            SmartCleanupBatch(
                id = "queue_old_screenshots",
                title = "Screenshots",
                subtitle = "${screenshots.size} screen captures ready to review",
                badgeText = formatBytes(screenshots.sumOf { it.fileSizeBytes }),
                spineColorHex = 0xFF38BDF8,
                photos = screenshots,
                totalBytes = screenshots.sumOf { it.fileSizeBytes },
                averageConfidence = 0.88f
            ).takeIf { it.photos.isNotEmpty() },
            SmartCleanupBatch(
                id = "queue_similar",
                title = "Similar Photos",
                subtitle = "${similarPhotos.size} near-duplicate or burst variations",
                badgeText = formatBytes(similarPhotos.sumOf { it.fileSizeBytes }),
                spineColorHex = 0xFF2DD4BF,
                photos = similarPhotos,
                totalBytes = similarPhotos.sumOf { it.fileSizeBytes },
                averageConfidence = 0.86f
            ).takeIf { it.photos.isNotEmpty() },
            SmartCleanupBatch(
                id = "queue_blurry",
                title = "Blurry",
                subtitle = "${blurryPhotos.size} low-sharpness or misfocused shots",
                badgeText = formatBytes(blurryPhotos.sumOf { it.fileSizeBytes }),
                spineColorHex = 0xFFE5484D,
                photos = blurryPhotos,
                totalBytes = blurryPhotos.sumOf { it.fileSizeBytes },
                averageConfidence = 0.94f
            ).takeIf { it.photos.isNotEmpty() },
            SmartCleanupBatch(
                id = "queue_videos",
                title = "Large Videos",
                subtitle = "${videoItems.size} video clips sorted by size",
                badgeText = formatBytes(videoItems.sumOf { it.fileSizeBytes }),
                spineColorHex = 0xFF818CF8,
                photos = videoItems,
                totalBytes = videoItems.sumOf { it.fileSizeBytes },
                averageConfidence = 0.78f
            ).takeIf { it.photos.isNotEmpty() },
            SmartCleanupBatch(
                id = "queue_receipts_protected",
                title = "Documents",
                subtitle = "${downloadsAndDocs.size} receipts, documents & downloads",
                badgeText = formatBytes(downloadsAndDocs.sumOf { it.fileSizeBytes }),
                spineColorHex = 0xFF10B981,
                photos = downloadsAndDocs,
                totalBytes = downloadsAndDocs.sumOf { it.fileSizeBytes },
                averageConfidence = 0.15f
            ).takeIf { it.photos.isNotEmpty() }
        )
    }

    private fun buildDuplicateClusters(activePhotos: List<PhotoEntity>): List<DuplicateClusterGroup> {
        return activePhotos
            .filter { !it.duplicateClusterId.isNullOrBlank() }
            .groupBy { it.duplicateClusterId!! }
            .values
            .filter { it.size > 1 }
            .map { members ->
                val sorted = members.sortedWith(
                    compareByDescending<PhotoEntity> { if (it.userSelectedBestShot) 1 else 0 }
                        .thenByDescending { if (it.isBestShotInCluster) 1 else 0 }
                        .thenByDescending { it.overallQualityScore }
                        .thenByDescending { it.sharpnessScore }
                )
                val best = sorted.first()
                val redundant = sorted.drop(1)
                val clusterId = best.duplicateClusterId ?: "cluster"
                val classified = CandidateIndexEngine.classifyCluster(clusterId, sorted, best)
                val resolvedType = best.clusterTypeEnum ?: classified.type
                val resolvedConfidence = best.clusterConfidence.takeIf { it > 0f } ?: classified.confidence
                val resolvedReason = best.clusterReason.ifBlank { classified.reason }

                val descriptiveTitle = AiWorkflowsAndUsageEngine.generateDescriptiveClusterTitle(
                    members = sorted,
                    clusterType = resolvedType
                )
                val bestShotExplanations = AiWorkflowsAndUsageEngine.formatUserFacingBestShotExplanations(
                    bestShot = best,
                    clusterMembers = sorted
                )
                DuplicateClusterGroup(
                    clusterId = clusterId,
                    title = descriptiveTitle,
                    bestShot = best,
                    redundantVariants = redundant,
                    allMembers = sorted,
                    recoverableBytes = redundant.sumOf { it.fileSizeBytes },
                    type = resolvedType,
                    confidence = resolvedConfidence,
                    reason = resolvedReason,
                    bestShotExplanations = bestShotExplanations,
                    clusterGenerationVersion = best.clusterGenerationVersion
                )
            }
            .sortedByDescending { it.recoverableBytes }
    }

    companion object {
        private const val MAX_UNDO_HISTORY_SIZE = 50

        fun formatBytes(bytes: Long): String {
            if (bytes <= 0L) return "0 MB"
            val mb = bytes.toDouble() / (1024.0 * 1024.0)
            return if (mb >= 1024.0) {
                String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0)
            } else {
                String.format(java.util.Locale.US, "%.1f MB", mb)
            }
        }

        fun provideFactory(repository: LuminaRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return LuminaViewModel(repository) as T
                }
            }
    }
}
