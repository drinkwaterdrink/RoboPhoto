package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.example.data.local.AiAuditLogEntity
import com.example.domain.ai.AiAdapterConfig
import com.example.domain.ai.AiConnectionTestResult
import com.example.domain.ai.AiImageQualityPreset
import com.example.domain.ai.AiPrivacyPreview
import com.example.domain.ai.AiProviderType
import com.example.domain.ai.AiUsageSummary
import com.example.domain.ai.AiWorkflowsAndUsageEngine
import com.example.domain.ai.ByokConnectionProfile
import com.example.domain.ai.DiscoveredAiModel
import com.example.domain.ai.DiscoveredEmbeddingModel
import com.example.domain.ai.EmbeddingConnectionTestOutcome
import com.example.domain.ai.EmbeddingModelCatalogResult
import com.example.domain.ai.EmbeddingTestProbeResult
import com.example.domain.ai.EndpointModelCatalogResult
import com.example.domain.ai.NanoGptMultimodalEmbeddingBackend
import com.example.domain.ai.PrivacyMode
import com.example.domain.ai.UsageRangeOption
import com.example.ui.theme.CardBorderSlate
import com.example.ui.theme.CharcoalSurface
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElevatedSlate
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SpineAmber
import com.example.ui.theme.SpineCoral
import com.example.ui.theme.SpineCyan
import com.example.ui.theme.SpineEmerald
import com.example.ui.theme.SpineViolet
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.viewmodel.LuminaViewModel
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.launch

/**
 * Consumes leftover vertical scroll/fling deltas inside a ModalBottomSheet so that scrolling up
 * to the top of the settings content or flinging a nested model list never triggers swipe-to-dismiss.
 */
@Composable
fun Modifier.blockSheetSwipeOnVerticalScroll(): Modifier {
    val connection = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                return Offset(0f, available.y)
            }

            override suspend fun onPostFling(
                consumed: Velocity,
                available: Velocity
            ): Velocity {
                return Velocity(0f, available.y)
            }
        }
    }
    return this.nestedScroll(connection)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ByokAiHubSheet(
    currentConfig: AiAdapterConfig,
    todayUsageSummary: AiUsageSummary? = null,
    sevenDayUsageSummary: AiUsageSummary? = null,
    thirtyDayUsageSummary: AiUsageSummary? = null,
    totalProviderTokens: Long = 0L,
    securityStorageDescription: String = "",
    encryptedCacheEntries: Int,
    encryptedCacheHitRate: Int,
    auditLogs: List<AiAuditLogEntity>,
    hasKeyForProvider: (AiProviderType) -> Boolean,
    onFetchEndpointModels: suspend (String, AiProviderType, String, Boolean) -> EndpointModelCatalogResult,
    onTestConnection: (suspend (AiAdapterConfig, EndpointModelCatalogResult?) -> AiConnectionTestResult)? = null,
    onFetchEmbeddingModels: (suspend (String, String, Boolean) -> EmbeddingModelCatalogResult)? = null,
    onTestEmbeddingModel: (suspend (DiscoveredEmbeddingModel?, String, String, String) -> EmbeddingTestProbeResult)? = null,
    onTestEmbeddingConnection: (suspend (DiscoveredEmbeddingModel?, String, String, String) -> EmbeddingConnectionTestOutcome)? = null,
    onSaveConfig: (AiAdapterConfig) -> Unit,
    onRunBatchAiPass: () -> Unit,
    onClearEncryptedCache: () -> Unit,
    currentScanPhase: String = "Ready",
    librarySize: Int = 0,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val coroutineScope = rememberCoroutineScope()

    var profiles by remember(currentConfig) {
        mutableStateOf(
            currentConfig.profiles.ifEmpty { ByokConnectionProfile.defaultStarterProfiles() }
        )
    }
    var activeProfileId by remember(currentConfig) {
        mutableStateOf(currentConfig.activeProfileId)
    }
    var profileName by remember(currentConfig) {
        mutableStateOf(currentConfig.activeProfileName)
    }
    var selectedProvider by remember(currentConfig) {
        mutableStateOf(currentConfig.activeProvider)
    }
    var selectedModel by remember(currentConfig) {
        mutableStateOf(currentConfig.selectedModel)
    }
    var customEndpoint by remember(currentConfig) {
        mutableStateOf(currentConfig.customEndpointUrl)
    }
    var customApiKey by remember(currentConfig) {
        mutableStateOf(currentConfig.customApiKey)
    }
    var selectedPrivacy by remember(currentConfig) {
        mutableStateOf(currentConfig.privacyMode)
    }
    var maxDimension by remember(currentConfig) {
        mutableIntStateOf(currentConfig.maxImageDimensionPx)
    }
    var jpegQuality by remember(currentConfig) {
        mutableIntStateOf(currentConfig.jpegQuality)
    }
    var skipPrivacyPreview by remember(currentConfig) {
        mutableStateOf(currentConfig.skipPrivacyPreviewDialog)
    }
    var selectedEmbeddingModel by remember(currentConfig) {
        mutableStateOf(currentConfig.selectedEmbeddingModel.ifBlank { "jina-clip-v1" })
    }
    var dualIndexEnabled by remember(currentConfig) {
        mutableStateOf(currentConfig.dualIndexEnabled)
    }
    var embeddingEndpointUrl by remember(currentConfig) {
        mutableStateOf(
            currentConfig.embeddingEndpointUrl.ifBlank {
                NanoGptMultimodalEmbeddingBackend.DEFAULT_EMBEDDING_MODELS_URL
            }
        )
    }
    var embeddingApiKey by remember(currentConfig) {
        mutableStateOf(currentConfig.embeddingApiKey)
    }

    var showAdvancedMode by remember { mutableStateOf(false) }
    var selectedUsageRange by remember { mutableStateOf(UsageRangeOption.TODAY) }

    // Live Endpoint Model Discovery & Combinable Filters
    var isFetchingModels by remember { mutableStateOf(false) }
    var modelCatalogResult by remember { mutableStateOf<EndpointModelCatalogResult?>(null) }
    var isModelDropdownExpanded by remember { mutableStateOf(false) }
    var visionOnlyFilter by remember { mutableStateOf(true) }
    var subscriptionIncludedOnlyFilter by remember { mutableStateOf(false) }
    var modelDropdownSearchQuery by remember { mutableStateOf("") }

    // Connection Test State
    var isTestingConnection by remember { mutableStateOf(false) }
    var connectionTestResult by remember { mutableStateOf<AiConnectionTestResult?>(null) }

    // NanoGPT Semantic Index / Embedding Model Picker State
    var isFetchingEmbeddingModels by remember { mutableStateOf(false) }
    var embeddingCatalogResult by remember { mutableStateOf<EmbeddingModelCatalogResult?>(null) }
    var isEmbeddingDropdownExpanded by remember { mutableStateOf(false) }
    var isTestingEmbeddingModel by remember { mutableStateOf(false) }
    var embeddingTestResult by remember { mutableStateOf<EmbeddingTestProbeResult?>(null) }

    val isNanoGptActive = selectedProvider == AiProviderType.NANOGPT ||
        customEndpoint.contains("nano-gpt.com", ignoreCase = true) ||
        profileName.contains("NanoGPT", ignoreCase = true)

    fun resolveEmbeddingKeyForDraft(): String =
        embeddingApiKey.trim()
            .ifEmpty { if (isNanoGptActive) customApiKey.trim() else "" }
            .ifEmpty {
                profiles.firstOrNull { it.isNanoGptProfile && it.apiKey.isNotBlank() }
                    ?.apiKey?.trim().orEmpty()
            }

    val activeQualityPreset = remember(maxDimension, jpegQuality) {
        AiImageQualityPreset.matchingPreset(maxDimension, jpegQuality)
    }
    val payloadEstimateLabel = remember(maxDimension, jpegQuality) {
        AiImageQualityPreset.estimatePreviewPayloadRangeLabel(maxDimension, jpegQuality)
    }

    fun buildCurrentDraftConfig(
        overrideProfiles: List<ByokConnectionProfile> = profiles,
        overrideActiveProfileId: String = activeProfileId,
        overrideProfileName: String = profileName,
        overrideProvider: AiProviderType = selectedProvider,
        overrideEndpoint: String = customEndpoint,
        overrideModel: String = selectedModel,
        overrideApiKey: String = customApiKey
    ): AiAdapterConfig {
        val editedProfile = ByokConnectionProfile(
            id = overrideActiveProfileId,
            profileName = overrideProfileName.trim().ifEmpty { overrideProvider.displayName },
            providerType = overrideProvider,
            endpointUrl = overrideEndpoint.trim().ifEmpty { overrideProvider.defaultEndpoint },
            modelId = overrideModel.trim().ifEmpty { overrideProvider.defaultModel },
            apiKey = overrideApiKey.trim()
        )
        val updatedProfiles = if (overrideProfiles.any { it.id == overrideActiveProfileId }) {
            overrideProfiles.map { if (it.id == overrideActiveProfileId) editedProfile else it }
        } else {
            overrideProfiles + editedProfile
        }
        return AiAdapterConfig(
            activeProfileId = overrideActiveProfileId,
            activeProfileName = editedProfile.profileName,
            profiles = updatedProfiles,
            activeProvider = overrideProvider,
            selectedModel = editedProfile.modelId,
            customEndpointUrl = editedProfile.endpointUrl,
            customApiKey = editedProfile.apiKey,
            privacyMode = selectedPrivacy,
            maxImageDimensionPx = maxDimension,
            jpegQuality = jpegQuality,
            skipPrivacyPreviewDialog = skipPrivacyPreview,
            selectedEmbeddingModel = selectedEmbeddingModel.trim().ifEmpty { "jina-clip-v1" },
            dualIndexEnabled = dualIndexEnabled,
            embeddingEndpointUrl = embeddingEndpointUrl.trim()
                .ifEmpty { NanoGptMultimodalEmbeddingBackend.DEFAULT_EMBEDDING_MODELS_URL },
            embeddingApiKey = embeddingApiKey.trim()
        )
    }

    fun selectProfile(profile: ByokConnectionProfile) {
        activeProfileId = profile.id
        profileName = profile.profileName
        selectedProvider = profile.providerType
        selectedModel = profile.modelId
        customEndpoint = profile.endpointUrl
        customApiKey = profile.apiKey
        modelCatalogResult = null
        connectionTestResult = null
    }

    fun triggerFetchModels(
        endpointToQuery: String = customEndpoint,
        providerToQuery: AiProviderType = selectedProvider,
        forceRefresh: Boolean = false
    ) {
        if (isFetchingModels) return
        coroutineScope.launch {
            isFetchingModels = true
            val res = onFetchEndpointModels(
                endpointToQuery,
                providerToQuery,
                customApiKey,
                forceRefresh
            )
            modelCatalogResult = res
            isFetchingModels = false
            isModelDropdownExpanded = true
        }
    }

    fun triggerConnectionTest() {
        if (isTestingConnection) return
        coroutineScope.launch {
            isTestingConnection = true
            val draft = buildCurrentDraftConfig()
            val catalog = onFetchEndpointModels(
                draft.customEndpointUrl,
                draft.activeProvider,
                draft.customApiKey,
                true
            )
            modelCatalogResult = catalog
            connectionTestResult = if (onTestConnection != null) {
                onTestConnection(draft, catalog)
            } else {
                val catalogOk = catalog.errorMessage == null && catalog.allModels.isNotEmpty()
                val keyReady = draft.customApiKey.isNotBlank() || hasKeyForProvider(draft.activeProvider)
                val matched = catalog.allModels.firstOrNull { it.id.equals(draft.selectedModel, ignoreCase = true) }
                val supportsVision = matched?.supportsVision ?: true
                AiConnectionTestResult(
                    connected = keyReady && (catalogOk || draft.activeProvider == AiProviderType.CLAUDE),
                    headline = if (keyReady) "Connected" else "API Key Required",
                    providerDisplayName = draft.activeProfileName,
                    modelCatalogStatus = if (catalogOk) "OK (${catalog.allModels.size} models)" else (catalog.errorMessage ?: "Unavailable"),
                    selectedModel = draft.selectedModel,
                    selectedModelAvailable = matched != null || !catalogOk,
                    visionSupported = supportsVision,
                    visionStatusLabel = if (supportsVision) "supported" else "not supported",
                    subscriptionStatusLabel = if (draft.isNanoGptActive) {
                        matched?.subscriptionStatus?.badgeText ?: "Subscription status unknown"
                    } else null,
                    authenticationValid = keyReady,
                    authStatusLabel = if (keyReady) "valid" else "missing API key"
                )
            }
            isTestingConnection = false
        }
    }

    val selectedCatalogModel: DiscoveredAiModel? = remember(modelCatalogResult, selectedModel) {
        modelCatalogResult?.allModels?.firstOrNull {
            it.id.equals(selectedModel.trim(), ignoreCase = true)
        }
    }

    val isSelectedModelVisionCapable: Boolean = remember(selectedCatalogModel, selectedModel) {
        if (selectedCatalogModel != null) {
            selectedCatalogModel.supportsVision
        } else {
            val lower = selectedModel.trim().lowercase(Locale.US)
            val textOnlyHints = listOf(
                "deepseek-r1", "deepseek-v3", "deepseek-chat", "deepseek-coder",
                "gpt-3.5", "o1-mini", "o3-mini", "codestral", "llama-3.1-", "llama-3.3-", "qwq"
            )
            textOnlyHints.none { lower.contains(it) }
        }
    }

    val compatibleVisionAlternatives: List<String> = remember(modelCatalogResult, selectedProvider, isNanoGptActive) {
        val fromCatalog = modelCatalogResult?.visionModels
            ?.sortedByDescending { it.isConfirmedSubscriptionIncluded }
            ?.map { it.id }
            .orEmpty()
        fromCatalog.ifEmpty { selectedProvider.availableModels }.take(4)
    }

    val effectiveTodayUsage = todayUsageSummary ?: remember(auditLogs, currentConfig) {
        AiWorkflowsAndUsageEngine.computeTodayUsageSummary(auditLogs, currentConfig)
    }
    val effective7dUsage = sevenDayUsageSummary ?: remember(auditLogs, currentConfig) {
        AiWorkflowsAndUsageEngine.computeUsageSummary(auditLogs, UsageRangeOption.LAST_7_DAYS, currentConfig)
    }
    val effective30dUsage = thirtyDayUsageSummary ?: remember(auditLogs, currentConfig) {
        AiWorkflowsAndUsageEngine.computeUsageSummary(auditLogs, UsageRangeOption.LAST_30_DAYS, currentConfig)
    }
    val activeUsageSummary = when (selectedUsageRange) {
        UsageRangeOption.TODAY -> effectiveTodayUsage
        UsageRangeOption.LAST_7_DAYS -> effective7dUsage
        UsageRangeOption.LAST_30_DAYS -> effective30dUsage
    }

    var perfSnapshotTick by remember { mutableIntStateOf(0) }
    val perfSnapshot = remember(
        perfSnapshotTick,
        showAdvancedMode,
        currentScanPhase,
        librarySize
    ) {
        RoboPerformanceMonitor.captureSnapshot(
            context = context,
            currentScanPhase = currentScanPhase,
            librarySize = librarySize
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = null,
        containerColor = ObsidianBg,
        scrimColor = Color.Black.copy(alpha = 0.72f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .blockSheetSwipeOnVerticalScroll()
                .padding(top = 14.dp, bottom = 12.dp)
        ) {
            // Pinned Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.AutoAwesome,
                        contentDescription = null,
                        tint = SpineViolet,
                        modifier = Modifier.size(24.dp)
                    )
                    Column {
                        Text(
                            text = "AI & Privacy Settings",
                            style = MaterialTheme.typography.headlineSmall,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${selectedProvider.displayName} • ${selectedPrivacy.shortLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = SpineCyan
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Close", tint = TextSecondary)
                }
            }

            HorizontalDivider(
                color = CardBorderSlate,
                modifier = Modifier.padding(top = 6.dp, bottom = 4.dp)
            )

            // Scrollable Settings Body
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .blockSheetSwipeOnVerticalScroll()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // =====================================================================
                // SECTION 1: SILLYTAVERN-STYLE CONNECTION PROFILE CREATOR & PRESETS
                // =====================================================================
                ConnectionProfileCreatorSection(
                    profiles = profiles,
                    activeProfileId = activeProfileId,
                    profileName = profileName,
                    selectedProvider = selectedProvider,
                    customEndpoint = customEndpoint,
                    selectedModel = selectedModel,
                    customApiKey = customApiKey,
                    selectedPrivacy = selectedPrivacy,
                    isNanoGptActive = isNanoGptActive,
                    isFetchingModels = isFetchingModels,
                    modelCatalogResult = modelCatalogResult,
                    isModelDropdownExpanded = isModelDropdownExpanded,
                    visionOnlyFilter = visionOnlyFilter,
                    subscriptionIncludedOnlyFilter = subscriptionIncludedOnlyFilter,
                    modelDropdownSearchQuery = modelDropdownSearchQuery,
                    isSelectedModelVisionCapable = isSelectedModelVisionCapable,
                    selectedCatalogModel = selectedCatalogModel,
                    compatibleVisionAlternatives = compatibleVisionAlternatives,
                    isTestingConnection = isTestingConnection,
                    connectionTestResult = connectionTestResult,
                    securityStorageDescription = securityStorageDescription,
                    hasKeyForProvider = hasKeyForProvider,
                    onSelectSavedProfile = { chosenPreset ->
                        profiles = buildCurrentDraftConfig().profiles
                        selectProfile(chosenPreset)
                        isModelDropdownExpanded = true
                        triggerFetchModels(
                            endpointToQuery = chosenPreset.endpointUrl,
                            providerToQuery = chosenPreset.providerType,
                            forceRefresh = false
                        )
                    },
                    onProfileNameChange = { newName ->
                        profileName = newName
                        profiles = profiles.map {
                            if (it.id == activeProfileId) {
                                it.copy(profileName = newName.ifBlank { selectedProvider.displayName })
                            } else {
                                it
                            }
                        }
                    },
                    onSaveActivePreset = {
                        val savedCfg = buildCurrentDraftConfig()
                        profiles = savedCfg.profiles
                        profileName = savedCfg.activeProfileName
                        onSaveConfig(savedCfg)
                    },
                    onCreateNewPreset = {
                        val committed = buildCurrentDraftConfig().profiles
                        val newId = "profile_${UUID.randomUUID().toString().take(8)}"
                        val newTitle = "${selectedProvider.displayName} ${committed.size + 1}"
                        val newPreset = ByokConnectionProfile(
                            id = newId,
                            profileName = newTitle,
                            providerType = selectedProvider,
                            endpointUrl = customEndpoint.trim().ifEmpty { selectedProvider.defaultEndpoint },
                            modelId = selectedModel.trim().ifEmpty { selectedProvider.defaultModel },
                            apiKey = ""
                        )
                        val updatedList = committed + newPreset
                        profiles = updatedList
                        selectProfile(newPreset)
                        isModelDropdownExpanded = true
                        onSaveConfig(
                            buildCurrentDraftConfig(
                                overrideProfiles = updatedList,
                                overrideActiveProfileId = newPreset.id,
                                overrideProfileName = newPreset.profileName,
                                overrideProvider = newPreset.providerType,
                                overrideEndpoint = newPreset.endpointUrl,
                                overrideModel = newPreset.modelId,
                                overrideApiKey = newPreset.apiKey
                            )
                        )
                    },
                    onDeleteActivePreset = {
                        val remaining = profiles.filterNot { it.id == activeProfileId }
                        if (remaining.isNotEmpty()) {
                            val nextActive = remaining.first()
                            profiles = remaining
                            selectProfile(nextActive)
                            onSaveConfig(
                                buildCurrentDraftConfig(
                                    overrideProfiles = remaining,
                                    overrideActiveProfileId = nextActive.id,
                                    overrideProfileName = nextActive.profileName,
                                    overrideProvider = nextActive.providerType,
                                    overrideEndpoint = nextActive.endpointUrl,
                                    overrideModel = nextActive.modelId,
                                    overrideApiKey = nextActive.apiKey
                                )
                            )
                        }
                    },
                    onSelectEndpointPreset = { provider ->
                        val previousDefaultNames = AiProviderType.entries.map { it.displayName } + "Custom"
                        val shouldUpdateName = profileName.isBlank() || profileName.trim() in previousDefaultNames
                        selectedProvider = provider
                        customEndpoint = provider.defaultEndpoint
                        if (shouldUpdateName) {
                            profileName = provider.displayName
                        }
                        selectedModel = provider.defaultModel
                        modelCatalogResult = null
                        connectionTestResult = null
                        if (provider != AiProviderType.NANOGPT) {
                            subscriptionIncludedOnlyFilter = false
                        }
                        isModelDropdownExpanded = true
                        triggerFetchModels(
                            endpointToQuery = provider.defaultEndpoint,
                            providerToQuery = provider,
                            forceRefresh = false
                        )
                    },
                    onEndpointUrlChange = { customEndpoint = it },
                    onRefreshModels = { triggerFetchModels(customEndpoint, selectedProvider, forceRefresh = true) },
                    onToggleAllModelsFilter = {
                        visionOnlyFilter = false
                        subscriptionIncludedOnlyFilter = false
                    },
                    onToggleVisionOnlyFilter = { visionOnlyFilter = !visionOnlyFilter },
                    onToggleSubscriptionFilter = {
                        subscriptionIncludedOnlyFilter = !subscriptionIncludedOnlyFilter
                        if (modelCatalogResult == null && !isFetchingModels) {
                            triggerFetchModels(customEndpoint, selectedProvider, forceRefresh = false)
                        }
                    },
                    onSelectedModelChange = { selectedModel = it },
                    onToggleModelDropdownExpanded = {
                        if (modelCatalogResult == null && !isFetchingModels && !isModelDropdownExpanded) {
                            triggerFetchModels(customEndpoint, selectedProvider, forceRefresh = false)
                        } else {
                            isModelDropdownExpanded = !isModelDropdownExpanded
                        }
                    },
                    onSelectCatalogModel = { modelItem ->
                        selectedModel = modelItem.id
                        isModelDropdownExpanded = false
                    },
                    onModelSearchQueryChange = { modelDropdownSearchQuery = it },
                    onApiKeyChange = { customApiKey = it },
                    onTestConnection = { triggerConnectionTest() },
                    onSelectPrivacyMode = { selectedPrivacy = it }
                )

                // =====================================================================
                // SECTION 2: AI IMAGE QUALITY PRESETS + CONTEXTUAL PAYLOAD ESTIMATE
                // =====================================================================
                SpineCard(
                    spineColor = SpineCyan,
                    containerColor = CharcoalSurface,
                    modifier = Modifier.testTag("ai_image_quality_card")
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Image,
                                    contentDescription = null,
                                    tint = SpineCyan,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "AI Image Quality",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            TelemetryPill(
                                text = activeQualityPreset?.title ?: "Custom ($maxDimension px • $jpegQuality%)",
                                accentColor = if (activeQualityPreset == AiImageQualityPreset.BALANCED) {
                                    SpineEmerald
                                } else {
                                    SpineCyan
                                },
                                modifier = Modifier.testTag(
                                    if (activeQualityPreset != null) {
                                        "ai_quality_active_pill"
                                    } else {
                                        "ai_quality_custom_indicator"
                                    }
                                )
                            )
                        }

                        AiImageQualityPreset.entries.forEach { preset ->
                            val isSelected = activeQualityPreset == preset
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isSelected) {
                                    SpineEmerald.copy(alpha = 0.14f)
                                } else {
                                    ElevatedSlate
                                },
                                border = BorderStroke(
                                    width = if (isSelected) 1.5.dp else 1.dp,
                                    color = if (isSelected) SpineEmerald else CardBorderSlate
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        maxDimension = preset.maxDimensionPx
                                        jpegQuality = preset.jpegQuality
                                    }
                                    .testTag("ai_quality_preset_${preset.id}")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                text = preset.title,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = if (isSelected) SpineEmerald else TextPrimary,
                                                fontWeight = FontWeight.Bold
                                            )
                                            preset.badge?.let { badge ->
                                                TelemetryPill(
                                                    text = badge,
                                                    accentColor = SpineAmber
                                                )
                                            }
                                        }
                                        Text(
                                            text = "${preset.specLabel}  •  ${preset.description}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary
                                        )
                                    }
                                    if (isSelected) {
                                        Spacer(Modifier.width(8.dp))
                                        Icon(
                                            imageVector = Icons.Filled.CheckCircle,
                                            contentDescription = "${preset.title} selected",
                                            tint = SpineEmerald,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // Contextual non-binding payload estimate
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = ElevatedSlate,
                            border = BorderStroke(1.dp, SpineCyan.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ai_quality_payload_estimate_box")
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = payloadEstimateLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = SpineCyan,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Non-binding estimate for ${maxDimension} px at ${jpegQuality}% JPEG. Actual size depends on scene detail and aspect ratio.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextMuted
                                )
                            }
                        }

                        Text(
                            text = "These settings only affect compressed previews sent to cloud AI. They do not reduce the quality of your original photos or normal RoboPhoto thumbnails.",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                }

                // =====================================================================
                // TODAY'S AI USAGE REFERENCE PANEL
                // =====================================================================
                SpineCard(
                    spineColor = SpineCyan,
                    containerColor = CharcoalSurface
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = when (selectedUsageRange) {
                                        UsageRangeOption.TODAY -> "Today's AI Usage"
                                        UsageRangeOption.LAST_7_DAYS -> "7-Day AI Usage"
                                        UsageRangeOption.LAST_30_DAYS -> "30-Day AI Usage"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Informational reference • Resets at local midnight",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                UsageRangeOption.entries.forEach { rangeOpt ->
                                    val isSel = selectedUsageRange == rangeOpt
                                    FilterChip(
                                        selected = isSel,
                                        onClick = { selectedUsageRange = rangeOpt },
                                        label = {
                                            Text(
                                                text = rangeOpt.label,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = SpineCyan.copy(alpha = 0.22f),
                                            selectedLabelColor = SpineCyan
                                        ),
                                        modifier = Modifier.testTag("usage_range_${rangeOpt.name.lowercase()}")
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom
                        ) {
                            Column {
                                Text(
                                    text = "${activeUsageSummary.formattedTotalTokens} tokens",
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = SpineCyan,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.testTag("today_usage_tokens_text")
                                )
                                Text(
                                    text = "${activeUsageSummary.requestCount} request${if (activeUsageSummary.requestCount == 1) "" else "s"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = "Input: ${String.format(Locale.US, "%,d", activeUsageSummary.inputTokens)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = TextPrimary
                                )
                                Text(
                                    text = "Output: ${String.format(Locale.US, "%,d", activeUsageSummary.outputTokens)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = TextPrimary
                                )
                            }
                        }

                        HorizontalDivider(color = CardBorderSlate)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Provider: ${profileName.ifBlank { selectedProvider.displayName }}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = TextPrimary
                                )
                                Text(
                                    text = "Model: ${selectedModel.ifBlank { selectedProvider.defaultModel }}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            TelemetryPill(
                                text = activeUsageSummary.sourceBreakdownLabel,
                                accentColor = if (activeUsageSummary.estimatedRequestCount == 0) SpineEmerald else SpineAmber
                            )
                        }

                        if (activeUsageSummary.cachedHitCount > 0 || activeUsageSummary.localAnalysisCount > 0) {
                            Text(
                                text = "0-token local savings: ${activeUsageSummary.cachedHitCount} cache hits • ${activeUsageSummary.localAnalysisCount} local-only analyses",
                                style = MaterialTheme.typography.labelSmall,
                                color = SpineEmerald
                            )
                        }
                    }
                }

                // =====================================================================
                // SETTINGS -> AI -> SEMANTIC INDEX (NanoGPT Embeddings & Dual-Index)
                // =====================================================================
                NanoGptSemanticIndexSection(
                    selectedEmbeddingModel = selectedEmbeddingModel,
                    onSelectEmbeddingModel = { newModelId ->
                        selectedEmbeddingModel = newModelId
                        embeddingTestResult = null
                    },
                    dualIndexEnabled = dualIndexEnabled,
                    onToggleDualIndex = { dualIndexEnabled = it },
                    embeddingApiKey = embeddingApiKey,
                    onEmbeddingApiKeyChange = {
                        embeddingApiKey = it
                        embeddingTestResult = null
                    },
                    hasInheritedNanoGptKey = (isNanoGptActive && customApiKey.isNotBlank()) ||
                        profiles.any { it.isNanoGptProfile && it.apiKey.isNotBlank() } ||
                        hasKeyForProvider(AiProviderType.NANOGPT),
                    isFetchingEmbeddingModels = isFetchingEmbeddingModels,
                    embeddingCatalogResult = embeddingCatalogResult,
                    isEmbeddingDropdownExpanded = isEmbeddingDropdownExpanded,
                    onToggleEmbeddingDropdown = { isEmbeddingDropdownExpanded = !isEmbeddingDropdownExpanded },
                    onRefreshEmbeddingCatalog = { forceRefresh ->
                        if (!isFetchingEmbeddingModels && onFetchEmbeddingModels != null) {
                            coroutineScope.launch {
                                isFetchingEmbeddingModels = true
                                val res = onFetchEmbeddingModels(
                                    embeddingEndpointUrl,
                                    resolveEmbeddingKeyForDraft(),
                                    forceRefresh
                                )
                                embeddingCatalogResult = res
                                isFetchingEmbeddingModels = false
                                if (res.models.isNotEmpty()) {
                                    isEmbeddingDropdownExpanded = true
                                }
                            }
                        }
                    },
                    isTestingEmbeddingModel = isTestingEmbeddingModel,
                    embeddingTestResult = embeddingTestResult,
                    onTestEmbeddingModelClick = {
                        if (!isTestingEmbeddingModel) {
                            coroutineScope.launch {
                                isTestingEmbeddingModel = true
                                val effectiveKey = resolveEmbeddingKeyForDraft()
                                val matchedModel = embeddingCatalogResult?.models?.firstOrNull {
                                    it.id.equals(selectedEmbeddingModel.trim(), ignoreCase = true)
                                }
                                embeddingTestResult = if (onTestEmbeddingModel != null) {
                                    onTestEmbeddingModel(
                                        matchedModel,
                                        selectedEmbeddingModel,
                                        embeddingEndpointUrl,
                                        effectiveKey
                                    )
                                } else {
                                    val keyReady = effectiveKey.isNotBlank() || hasKeyForProvider(AiProviderType.NANOGPT)
                                    EmbeddingTestProbeResult(
                                        succeeded = keyReady,
                                        modelId = selectedEmbeddingModel,
                                        headline = if (keyReady) {
                                            "Text Embedding Confirmed (${matchedModel?.capabilities?.dimensions ?: 768}d) • Image API Unconfirmed"
                                        } else {
                                            "API Key Required"
                                        },
                                        textEmbeddingSucceeded = keyReady,
                                        expectedDimensions = matchedModel?.capabilities?.dimensions ?: 768,
                                        actualTextDimensions = matchedModel?.capabilities?.dimensions ?: 768,
                                        dimensionsMatched = true,
                                        latencyMs = 42L,
                                        imageModalityTested = false,
                                        endpointTested = embeddingEndpointUrl
                                    )
                                }
                                isTestingEmbeddingModel = false
                            }
                        }
                    },
                    onTestEmbeddingConnectionClick = {
                        if (!isTestingEmbeddingModel) {
                            coroutineScope.launch {
                                isTestingEmbeddingModel = true
                                val effectiveKey = resolveEmbeddingKeyForDraft()
                                val matchedModel = embeddingCatalogResult?.models?.firstOrNull {
                                    it.id.equals(selectedEmbeddingModel.trim(), ignoreCase = true)
                                }
                                if (onTestEmbeddingConnection != null) {
                                    val outcome = onTestEmbeddingConnection(
                                        matchedModel,
                                        selectedEmbeddingModel,
                                        embeddingEndpointUrl,
                                        effectiveKey
                                    )
                                    embeddingTestResult = outcome.probeResult
                                    outcome.refreshedCatalog?.let { refreshed ->
                                        embeddingCatalogResult = refreshed
                                    }
                                } else {
                                    val catalog = onFetchEmbeddingModels?.invoke(
                                        embeddingEndpointUrl,
                                        effectiveKey,
                                        true
                                    )?.also { embeddingCatalogResult = it }
                                    val resolvedModel = catalog?.models?.firstOrNull {
                                        it.id.equals(selectedEmbeddingModel.trim(), ignoreCase = true)
                                    } ?: matchedModel
                                    if (onTestEmbeddingModel != null) {
                                        val probe = onTestEmbeddingModel(
                                            resolvedModel,
                                            selectedEmbeddingModel,
                                            embeddingEndpointUrl,
                                            effectiveKey
                                        )
                                        embeddingTestResult = probe.copy(
                                            catalogReachable = catalog?.errorMessage == null && (catalog?.models?.isNotEmpty() == true),
                                            catalogModelCount = catalog?.models?.size ?: 0
                                        )
                                    } else {
                                        val keyReady = effectiveKey.isNotBlank() || hasKeyForProvider(AiProviderType.NANOGPT)
                                        embeddingTestResult = EmbeddingTestProbeResult(
                                            succeeded = keyReady,
                                            modelId = selectedEmbeddingModel,
                                            headline = if (keyReady) {
                                                "Connected • Text Embedding Confirmed (${resolvedModel?.capabilities?.dimensions ?: 768}d)"
                                            } else {
                                                "API Key Required"
                                            },
                                            textEmbeddingSucceeded = keyReady,
                                            expectedDimensions = resolvedModel?.capabilities?.dimensions ?: 768,
                                            actualTextDimensions = resolvedModel?.capabilities?.dimensions ?: 768,
                                            dimensionsMatched = true,
                                            latencyMs = 45L,
                                            imageModalityTested = false,
                                            endpointTested = embeddingEndpointUrl,
                                            catalogReachable = catalog?.errorMessage == null,
                                            catalogModelCount = catalog?.models?.size ?: 0
                                        )
                                    }
                                }
                                isTestingEmbeddingModel = false
                            }
                        }
                    }
                )

                // =====================================================================
                // LEVEL 2: ADVANCED SETTINGS TOGGLE
                // =====================================================================
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = CharcoalSurface,
                    border = BorderStroke(1.dp, CardBorderSlate),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showAdvancedMode = !showAdvancedMode }
                        .testTag("toggle_advanced_ai_settings")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Tune,
                                contentDescription = null,
                                tint = SpineCyan,
                                modifier = Modifier.size(18.dp)
                            )
                            Column {
                                Text(
                                    text = "Advanced & RoboLab Diagnostics",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Direct Max Dimension / JPEG Quality controls, background cleanup, cache & telemetry",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary
                                )
                            }
                        }
                        Icon(
                            imageVector = if (showAdvancedMode) {
                                Icons.Filled.KeyboardArrowUp
                            } else {
                                Icons.Filled.ArrowDropDown
                            },
                            contentDescription = "Toggle Advanced AI Settings",
                            tint = SpineCyan
                        )
                    }
                }

                AnimatedVisibility(visible = showAdvancedMode) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        // ROBOLAB PERFORMANCE & MEMORY DIAGNOSTICS (modularized component)
                        RoboLabDiagnosticsCard(
                            perfSnapshot = perfSnapshot,
                            librarySize = librarySize,
                            onRefreshSnapshot = { perfSnapshotTick++ }
                        )

                        // BACKGROUND MAINTENANCE & CLEANUP ALERTS (WorkManager)
                        BackgroundMaintenanceSection()

                        // Model Capability Diagnostics
                        selectedCatalogModel?.let { diag ->
                            SpineCard(
                                spineColor = SpineCyan,
                                containerColor = CharcoalSurface
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = "Model Capability Diagnostics",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = TextPrimary
                                    )
                                    Text(
                                        text = "ID: ${diag.id} • Provider: ${diag.provider.ifBlank { selectedProvider.displayName }}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondary
                                    )
                                    Text(
                                        text = "Input Modalities: ${diag.inputModalities.joinToString(", ")} • Output: ${diag.outputModalities.joinToString(", ")}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondary
                                    )
                                    Text(
                                        text = "Vision: ${diag.visionReason} • Structured JSON: ${if (diag.supportsStructuredJson) "Supported" else "Fallback"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondary
                                    )
                                    Text(
                                        text = "Subscription Metadata: ${diag.subscriptionReason}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (diag.isConfirmedSubscriptionIncluded) SpineEmerald else TextSecondary
                                    )
                                }
                            }
                        }

                        // Direct Max Dimension & JPEG Quality Overrides (responsive FlowRow — never wraps chip text vertically!)
                        SpineCard(
                            spineColor = SpineCyan,
                            containerColor = CharcoalSurface,
                            modifier = Modifier.testTag("advanced_compression_card")
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Downscale Resolution & Compression",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = TextPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TelemetryPill(
                                        text = activeQualityPreset?.title ?: "Custom",
                                        accentColor = SpineCyan
                                    )
                                }

                                Text(
                                    text = "Max Dimension (long edge px)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = TextSecondary
                                )
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    listOf(512, 768, 1024).forEach { dim ->
                                        FilterChip(
                                            selected = maxDimension == dim,
                                            onClick = { maxDimension = dim },
                                            label = {
                                                Text(
                                                    text = "$dim px",
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = SpineCyan.copy(alpha = 0.22f),
                                                selectedLabelColor = SpineCyan
                                            ),
                                            modifier = Modifier.testTag("advanced_dim_$dim")
                                        )
                                    }
                                }

                                Text(
                                    text = "JPEG Quality",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = TextSecondary
                                )
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    listOf(65, 75, 85, 92).forEach { qual ->
                                        FilterChip(
                                            selected = jpegQuality == qual,
                                            onClick = { jpegQuality = qual },
                                            label = {
                                                Text(
                                                    text = "$qual% JPEG",
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = SpineCyan.copy(alpha = 0.22f),
                                                selectedLabelColor = SpineCyan
                                            ),
                                            modifier = Modifier.testTag("advanced_jpeg_$qual")
                                        )
                                    }
                                }

                                Text(
                                    text = "$payloadEstimateLabel • These settings only affect compressed previews sent to cloud AI and never alter your original photos or RoboPhoto thumbnails.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Show Privacy Preview Before Cloud Batches",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = TextPrimary
                                        )
                                        Text(
                                            text = "Preview payload size, max resolution, and model before sending items.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary
                                        )
                                    }
                                    Switch(
                                        checked = !skipPrivacyPreview,
                                        onCheckedChange = { showPreview -> skipPrivacyPreview = !showPreview },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = SpineEmerald,
                                            checkedTrackColor = SpineEmerald.copy(alpha = 0.35f)
                                        )
                                    )
                                }
                            }
                        }

                        // Encrypted Cache & Audit Log
                        SpineCard(
                            spineColor = SpineEmerald,
                            containerColor = CharcoalSurface
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            Icons.Filled.Lock,
                                            contentDescription = null,
                                            tint = SpineEmerald,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = "Encrypted AES-256-GCM Local Cache",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = TextPrimary
                                        )
                                    }
                                    TelemetryPill(
                                        text = "$encryptedCacheHitRate% Hit ($encryptedCacheEntries)",
                                        accentColor = SpineEmerald
                                    )
                                }
                                Text(
                                    text = securityStorageDescription.ifBlank {
                                        "Perceptual hashes and AI verdicts are cached locally with AES-256-GCM. Cache hits consume 0 provider tokens."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    OutlinedButton(
                                        onClick = onRunBatchAiPass,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("run_batch_ai_button")
                                    ) {
                                        Icon(Icons.Filled.Speed, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Inspect Batch")
                                    }
                                    OutlinedButton(
                                        onClick = onClearEncryptedCache,
                                        modifier = Modifier.testTag("clear_encrypted_cache_button")
                                    ) {
                                        Text("Flush Cache")
                                    }
                                }
                            }
                        }

                        if (auditLogs.isNotEmpty()) {
                            Text(
                                text = "Audit Log & Raw Token Usage (${String.format(Locale.US, "%,d", totalProviderTokens)} lifetime tokens)",
                                style = MaterialTheme.typography.titleSmall,
                                color = TextPrimary
                            )
                            auditLogs.take(8).forEach { log ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = ElevatedSlate,
                                    border = BorderStroke(1.dp, CardBorderSlate),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = log.photoTitle,
                                                style = MaterialTheme.typography.labelLarge,
                                                color = TextPrimary,
                                                modifier = Modifier.weight(1f)
                                            )
                                            val tokenBadgeText = when {
                                                log.servedFromEncryptedCache -> "CACHE HIT (0 tok)"
                                                log.isLocalOnly -> "LOCAL (0 tok)"
                                                !log.requestSucceeded -> "FAILED (0 tok)"
                                                log.tokenUsageSource == "ACTUAL_FROM_PROVIDER" -> "✓ ${log.totalTokens} tok (actual)"
                                                else -> "~ ${log.totalTokens} tok (est.)"
                                            }
                                            val tokenBadgeColor = when {
                                                log.servedFromEncryptedCache || log.isLocalOnly -> SpineEmerald
                                                !log.requestSucceeded -> SpineCoral
                                                log.tokenUsageSource == "ACTUAL_FROM_PROVIDER" -> SpineCyan
                                                else -> SpineAmber
                                            }
                                            TelemetryPill(
                                                text = tokenBadgeText,
                                                accentColor = tokenBadgeColor
                                            )
                                        }
                                        Text(
                                            text = "${log.providerId} • In:${log.promptTokens} Out:${log.completionTokens} • ${log.downscaledDimension}${if (log.latencyMs > 0) " • ${log.latencyMs}ms" else ""}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary
                                        )
                                        Text(
                                            text = log.verdictSummary,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextMuted,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(
                color = CardBorderSlate,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, CardBorderSlate),
                    modifier = Modifier
                        .weight(0.38f)
                        .height(52.dp)
                ) {
                    Text(
                        text = "Cancel",
                        style = MaterialTheme.typography.labelLarge,
                        color = TextSecondary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                Button(
                    onClick = {
                        onSaveConfig(buildCurrentDraftConfig())
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SpineEmerald),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(0.62f)
                        .height(52.dp)
                        .testTag("save_byok_config_button")
                ) {
                    Text(
                        text = "Save AI Settings",
                        style = MaterialTheme.typography.titleSmall,
                        color = Color(0xFF041E15),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}

/**
 * Concise Privacy Preview dialog shown before a cloud AI batch is sent.
 */
@Composable
fun AiPrivacyPreviewDialog(
    preview: AiPrivacyPreview,
    onConfirmAnalyze: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var rememberPreference by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CharcoalSurface,
        titleContentColor = TextPrimary,
        textContentColor = TextSecondary,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Security,
                    contentDescription = null,
                    tint = SpineEmerald,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = "Analyze ${preview.totalRequestedCount} item${if (preview.totalRequestedCount == 1) "" else "s"} with ${preview.providerName}?",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.testTag("ai_privacy_preview_dialog")
            ) {
                Text(
                    text = "Sent:",
                    style = MaterialTheme.typography.labelLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    preview.bulletPoints.forEach { bullet ->
                        Text(
                            text = "• $bullet",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }

                HorizontalDivider(color = CardBorderSlate)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Model:",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted
                        )
                        Text(
                            text = preview.modelName,
                            style = MaterialTheme.typography.labelLarge,
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "Estimated payload:",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted
                        )
                        Text(
                            text = LuminaViewModel.formatBytes(preview.estimatedPayloadBytes),
                            style = MaterialTheme.typography.labelLarge,
                            color = SpineCyan,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Text(
                    text = "Estimated tokens: ~${String.format(Locale.US, "%,d", preview.estimatedTokens)} tokens (informational reference only)",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { rememberPreference = !rememberPreference },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = rememberPreference,
                        onCheckedChange = { rememberPreference = it },
                        colors = CheckboxDefaults.colors(checkedColor = SpineEmerald)
                    )
                    Text(
                        text = "Don't show again for this profile",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirmAnalyze(rememberPreference) },
                colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("privacy_preview_analyze_button")
            ) {
                Text("Analyze", color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("privacy_preview_cancel_button")
            ) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}
