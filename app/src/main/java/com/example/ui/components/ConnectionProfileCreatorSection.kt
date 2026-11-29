package com.example.ui.components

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.security.EncryptedMediaCache
import com.example.domain.ai.AiConnectionTestResult
import com.example.domain.ai.AiProviderType
import com.example.domain.ai.ByokConnectionProfile
import com.example.domain.ai.DiscoveredAiModel
import com.example.domain.ai.EndpointModelCatalogResult
import com.example.domain.ai.PrivacyMode
import com.example.domain.ai.SubscriptionInclusionStatus
import com.example.ui.theme.CardBorderSlate
import com.example.ui.theme.CharcoalSurface
import com.example.ui.theme.ElevatedSlate
import com.example.ui.theme.SpineAmber
import com.example.ui.theme.SpineCoral
import com.example.ui.theme.SpineCyan
import com.example.ui.theme.SpineEmerald
import com.example.ui.theme.SpineViolet
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.util.Locale

/**
 * SillyTavern-style Connection Profile Creator & Preset Switcher.
 *
 * Replaces static pre-seeded provider presets with a structured workflow:
 * 1. Saved Preset switcher dropdown + editable Preset Name + Save / New Preset / Delete actions.
 * 2. Endpoint Source dropdown (`NanoGPT`, `OpenRouter`, `OpenAI Vision`, `Google Gemini`,
 *    `Anthropic Claude`, `Custom (OpenAI-Compatible)`) + editable Endpoint URL.
 * 3. Immediate Available Models discovery & filterable browser (`All Models`, `Vision Only`,
 *    `Subscription Included` for NanoGPT, plus search filter).
 * 4. API Key entry (AES-256-GCM encrypted) + `Test Connection` + Privacy Mode selector.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConnectionProfileCreatorSection(
    profiles: List<ByokConnectionProfile>,
    activeProfileId: String,
    profileName: String,
    selectedProvider: AiProviderType,
    customEndpoint: String,
    selectedModel: String,
    customApiKey: String,
    selectedPrivacy: PrivacyMode,
    isNanoGptActive: Boolean,
    isFetchingModels: Boolean,
    modelCatalogResult: EndpointModelCatalogResult?,
    isModelDropdownExpanded: Boolean,
    visionOnlyFilter: Boolean,
    subscriptionIncludedOnlyFilter: Boolean,
    modelDropdownSearchQuery: String,
    isSelectedModelVisionCapable: Boolean,
    selectedCatalogModel: DiscoveredAiModel?,
    compatibleVisionAlternatives: List<String>,
    isTestingConnection: Boolean,
    connectionTestResult: AiConnectionTestResult?,
    securityStorageDescription: String,
    hasKeyForProvider: (AiProviderType) -> Boolean,
    onSelectSavedProfile: (ByokConnectionProfile) -> Unit,
    onProfileNameChange: (String) -> Unit,
    onSaveActivePreset: () -> Unit,
    onCreateNewPreset: () -> Unit,
    onDeleteActivePreset: () -> Unit,
    onSelectEndpointPreset: (AiProviderType) -> Unit,
    onEndpointUrlChange: (String) -> Unit,
    onRefreshModels: () -> Unit,
    onToggleAllModelsFilter: () -> Unit,
    onToggleVisionOnlyFilter: () -> Unit,
    onToggleSubscriptionFilter: () -> Unit,
    onSelectedModelChange: (String) -> Unit,
    onToggleModelDropdownExpanded: () -> Unit,
    onSelectCatalogModel: (DiscoveredAiModel) -> Unit,
    onModelSearchQueryChange: (String) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onTestConnection: () -> Unit,
    onSelectPrivacyMode: (PrivacyMode) -> Unit
) {
    var presetMenuExpanded by remember { mutableStateOf(false) }
    var endpointMenuExpanded by remember { mutableStateOf(false) }
    var showApiKeyPlaintext by remember { mutableStateOf(false) }
    var presetSavedBadgeVisible by remember { mutableStateOf(false) }

    val fallbackEndpointModels = remember(selectedProvider, visionOnlyFilter, subscriptionIncludedOnlyFilter, modelDropdownSearchQuery) {
        val cleanQuery = modelDropdownSearchQuery.trim().lowercase(Locale.US)
        selectedProvider.availableModels.map { id ->
            val supportsVision = !id.contains("deepseek-r1", ignoreCase = true) &&
                !id.contains("deepseek-chat", ignoreCase = true) &&
                !id.contains("embedding", ignoreCase = true)
            DiscoveredAiModel(
                id = id,
                displayName = id,
                supportsVision = supportsVision,
                visionReason = if (supportsVision) "Starter endpoint model" else "Text-Only Model",
                provider = selectedProvider.displayName,
                subscriptionIncluded = null
            )
        }.filter { m ->
            val passesVision = !visionOnlyFilter || m.supportsVision
            val passesSub = !subscriptionIncludedOnlyFilter
            val passesSearch = cleanQuery.isEmpty() ||
                m.id.lowercase(Locale.US).contains(cleanQuery) ||
                m.provider.lowercase(Locale.US).contains(cleanQuery)
            passesVision && passesSub && passesSearch
        }
    }

    SpineCard(
        spineColor = SpineViolet,
        containerColor = CharcoalSurface,
        modifier = Modifier.testTag("connection_profile_creator_card")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Header + Active Preset Badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "1. Connection Profile Creator",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Create, name & switch custom AI presets",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
                TelemetryPill(
                    text = if (presetSavedBadgeVisible) {
                        "Preset Saved ✓"
                    } else {
                        profileName.ifBlank { selectedProvider.displayName }
                    },
                    accentColor = if (presetSavedBadgeVisible) SpineEmerald else SpineViolet
                )
            }

            // Saved Presets Switcher Dropdown
            Box(modifier = Modifier.fillMaxWidth()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ElevatedSlate,
                    border = BorderStroke(1.dp, SpineViolet.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clickable { presetMenuExpanded = true }
                        .testTag("saved_preset_dropdown")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Saved Connection Preset (${profiles.size})",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                            Text(
                                text = "${profileName.ifBlank { "Custom" }} • ${selectedProvider.displayName}",
                                style = MaterialTheme.typography.labelLarge,
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = if (presetMenuExpanded) {
                                Icons.Filled.KeyboardArrowUp
                            } else {
                                Icons.Filled.ArrowDropDown
                            },
                            contentDescription = "Select saved preset",
                            tint = SpineViolet
                        )
                    }
                }

                DropdownMenu(
                    expanded = presetMenuExpanded,
                    onDismissRequest = { presetMenuExpanded = false },
                    modifier = Modifier.fillMaxWidth(0.86f)
                ) {
                    profiles.forEach { preset ->
                        val isCurrent = preset.id == activeProfileId
                        val shownTitle = if (isCurrent) profileName.ifBlank { preset.profileName } else preset.profileName
                        val shownModel = if (isCurrent) selectedModel.ifBlank { preset.modelId } else preset.modelId
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(
                                        text = shownTitle,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (isCurrent) SpineEmerald else TextPrimary,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "${preset.providerType.displayName} • $shownModel",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (isCurrent) Icons.Filled.Check else Icons.Filled.Save,
                                    contentDescription = null,
                                    tint = if (isCurrent) SpineEmerald else SpineViolet,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                presetSavedBadgeVisible = false
                                presetMenuExpanded = false
                                onSelectSavedProfile(preset)
                            },
                            modifier = Modifier.testTag("preset_menu_item_${preset.id}")
                        )
                    }
                }
            }

            // Preset Name Input
            OutlinedTextField(
                value = profileName,
                onValueChange = {
                    presetSavedBadgeVisible = false
                    onProfileNameChange(it)
                },
                label = { Text("Preset Name") },
                placeholder = { Text("e.g. NanoGPT Vision, Fast OpenRouter, My Ollama") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("byok_profile_name_input")
            )

            // Preset CRUD Row (min 48.dp touch targets, single-line button text)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = {
                        onSaveActivePreset()
                        presetSavedBadgeVisible = true
                    },
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, SpineEmerald.copy(alpha = 0.65f)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("save_byok_profile_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Save,
                        contentDescription = null,
                        tint = SpineEmerald,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Save Preset",
                        color = SpineEmerald,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                OutlinedButton(
                    onClick = {
                        presetSavedBadgeVisible = false
                        onCreateNewPreset()
                    },
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, SpineViolet.copy(alpha = 0.65f)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("add_byok_profile_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = null,
                        tint = SpineViolet,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "New Preset",
                        color = SpineViolet,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                if (profiles.size > 1) {
                    OutlinedButton(
                        onClick = {
                            presetSavedBadgeVisible = false
                            onDeleteActivePreset()
                        },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, SpineCoral.copy(alpha = 0.55f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = SpineCoral),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("delete_byok_profile_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteOutline,
                            contentDescription = "Delete active preset",
                            tint = SpineCoral,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Delete",
                            color = SpineCoral,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            HorizontalDivider(color = CardBorderSlate)

            // 2. Endpoint Selector Dropdown + Editable URL
            Text(
                text = "2. API Endpoint",
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                fontWeight = FontWeight.Bold
            )

            Box(modifier = Modifier.fillMaxWidth()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ElevatedSlate,
                    border = BorderStroke(1.dp, SpineCyan.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clickable { endpointMenuExpanded = true }
                        .testTag("endpoint_preset_dropdown")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Endpoint Provider",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                            Text(
                                text = selectedProvider.displayName,
                                style = MaterialTheme.typography.labelLarge,
                                color = SpineCyan,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = customEndpoint.ifBlank { selectedProvider.defaultEndpoint },
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = if (endpointMenuExpanded) {
                                Icons.Filled.KeyboardArrowUp
                            } else {
                                Icons.Filled.ArrowDropDown
                            },
                            contentDescription = "Select API endpoint",
                            tint = SpineCyan
                        )
                    }
                }

                DropdownMenu(
                    expanded = endpointMenuExpanded,
                    onDismissRequest = { endpointMenuExpanded = false },
                    modifier = Modifier.fillMaxWidth(0.86f)
                ) {
                    AiProviderType.entries.forEach { provider ->
                        val isCurrentEndpoint = provider == selectedProvider
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(
                                        text = provider.displayName,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (isCurrentEndpoint) SpineCyan else TextPrimary,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = provider.defaultEndpoint,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            },
                            leadingIcon = if (isCurrentEndpoint) {
                                {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = null,
                                        tint = SpineCyan,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            } else null,
                            onClick = {
                                endpointMenuExpanded = false
                                presetSavedBadgeVisible = false
                                onSelectEndpointPreset(provider)
                            },
                            modifier = Modifier.testTag("endpoint_option_${provider.id.lowercase()}")
                        )
                    }
                }
            }

            OutlinedTextField(
                value = customEndpoint,
                onValueChange = {
                    presetSavedBadgeVisible = false
                    onEndpointUrlChange(it)
                },
                label = { Text("Endpoint URL") },
                placeholder = { Text(selectedProvider.defaultEndpoint) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("byok_endpoint_input")
            )

            HorizontalDivider(color = CardBorderSlate)

            // 3. Available Models & Combinable Filters
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "3. Available Models & Filters",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = onRefreshModels,
                    enabled = !isFetchingModels,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("refresh_models_button")
                ) {
                    if (isFetchingModels) {
                        CircularProgressIndicator(
                            color = SpineCyan,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Fetching...", style = MaterialTheme.typography.labelSmall, color = SpineCyan)
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = "Fetch available models",
                            tint = SpineCyan,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Fetch Models", style = MaterialTheme.typography.labelSmall, color = SpineCyan)
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = !visionOnlyFilter && !subscriptionIncludedOnlyFilter,
                    onClick = onToggleAllModelsFilter,
                    label = {
                        Text(
                            text = "All Models",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            softWrap = false
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = SpineCyan.copy(alpha = 0.20f),
                        selectedLabelColor = SpineCyan
                    ),
                    modifier = Modifier.testTag("filter_all_models_chip")
                )
                FilterChip(
                    selected = visionOnlyFilter,
                    onClick = onToggleVisionOnlyFilter,
                    label = {
                        Text(
                            text = if (visionOnlyFilter) "Vision Only ✓" else "Vision Only",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            softWrap = false
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = SpineEmerald.copy(alpha = 0.22f),
                        selectedLabelColor = SpineEmerald
                    ),
                    modifier = Modifier.testTag("toggle_vision_only_models")
                )
                if (isNanoGptActive) {
                    FilterChip(
                        selected = subscriptionIncludedOnlyFilter,
                        onClick = onToggleSubscriptionFilter,
                        label = {
                            Text(
                                text = if (subscriptionIncludedOnlyFilter) {
                                    "Subscription Included ✓"
                                } else {
                                    "Subscription Included"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                softWrap = false
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = SpineViolet.copy(alpha = 0.24f),
                            selectedLabelColor = SpineViolet
                        ),
                        modifier = Modifier.testTag("toggle_subscription_included_models")
                    )
                }
            }

            OutlinedTextField(
                value = selectedModel,
                onValueChange = {
                    presetSavedBadgeVisible = false
                    onSelectedModelChange(it)
                },
                label = { Text("Selected Model") },
                placeholder = { Text("e.g. ${selectedProvider.defaultModel}") },
                trailingIcon = {
                    IconButton(
                        onClick = onToggleModelDropdownExpanded,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("toggle_model_dropdown_button")
                    ) {
                        Icon(
                            imageVector = if (isModelDropdownExpanded) {
                                Icons.Filled.KeyboardArrowUp
                            } else {
                                Icons.Filled.ArrowDropDown
                            },
                            contentDescription = "Toggle available models list",
                            tint = SpineCyan
                        )
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("byok_model_id_input")
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TelemetryPill(
                    text = if (isSelectedModelVisionCapable) "✓ Vision capable" else "Text-only model",
                    accentColor = if (isSelectedModelVisionCapable) SpineEmerald else SpineAmber
                )
                if (isNanoGptActive) {
                    val subStatus = selectedCatalogModel?.subscriptionStatus ?: SubscriptionInclusionStatus.UNKNOWN
                    val pillText = when (subStatus) {
                        SubscriptionInclusionStatus.INCLUDED -> "✓ Included with NanoGPT subscription"
                        SubscriptionInclusionStatus.NOT_INCLUDED -> "Paid / Per-Prompt model"
                        SubscriptionInclusionStatus.UNKNOWN -> "Subscription status unknown"
                    }
                    val pillColor = when (subStatus) {
                        SubscriptionInclusionStatus.INCLUDED -> SpineEmerald
                        SubscriptionInclusionStatus.NOT_INCLUDED -> SpineAmber
                        SubscriptionInclusionStatus.UNKNOWN -> TextSecondary
                    }
                    TelemetryPill(
                        text = pillText,
                        accentColor = pillColor
                    )
                }
            }

            if (!isSelectedModelVisionCapable) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SpineAmber.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, SpineAmber.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("non_vision_model_warning_card")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Warning,
                                contentDescription = null,
                                tint = SpineAmber,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "This model does not advertise image input. Select a vision model for photo inspection.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        if (compatibleVisionAlternatives.isNotEmpty()) {
                            Text(
                                text = "Compatible vision alternatives:",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                compatibleVisionAlternatives.forEach { altModel ->
                                    FilterChip(
                                        selected = false,
                                        onClick = { onSelectedModelChange(altModel) },
                                        label = { Text(altModel, style = MaterialTheme.typography.labelSmall) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            containerColor = CharcoalSurface,
                                            labelColor = SpineEmerald
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Models Browser Panel (Live catalog when available, filtered endpoint starter models otherwise)
            val liveCatalogModels = remember(
                modelCatalogResult,
                visionOnlyFilter,
                subscriptionIncludedOnlyFilter,
                modelDropdownSearchQuery
            ) {
                val all = modelCatalogResult?.allModels.orEmpty()
                val cleanQuery = modelDropdownSearchQuery.trim().lowercase(Locale.US)
                all.filter { m ->
                    val passesVision = !visionOnlyFilter || m.supportsVision
                    val passesSub = !subscriptionIncludedOnlyFilter || m.subscriptionIncluded == true
                    val passesSearch = cleanQuery.isEmpty() ||
                        m.id.lowercase(Locale.US).contains(cleanQuery) ||
                        m.displayName.lowercase(Locale.US).contains(cleanQuery) ||
                        m.provider.lowercase(Locale.US).contains(cleanQuery) ||
                        m.visionReason.lowercase(Locale.US).contains(cleanQuery)
                    passesVision && passesSub && passesSearch
                }
            }
            val showingLiveModels = modelCatalogResult != null && modelCatalogResult.allModels.isNotEmpty()
            val modelsToDisplay = if (showingLiveModels) liveCatalogModels else fallbackEndpointModels

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = ElevatedSlate,
                border = BorderStroke(1.dp, SpineCyan.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("endpoint_models_dropdown_card")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleModelDropdownExpanded() },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            val headerTitle = when {
                                isFetchingModels -> "Loading models from ${selectedProvider.displayName}..."
                                showingLiveModels -> "Showing ${liveCatalogModels.size} of ${modelCatalogResult!!.allModels.size} Live Models"
                                modelCatalogResult?.errorMessage != null -> "Starter Models (${selectedProvider.displayName})"
                                else -> "Available Models (${modelsToDisplay.size} ${selectedProvider.displayName})"
                            }
                            Text(
                                text = headerTitle,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (modelCatalogResult?.errorMessage != null && !showingLiveModels) SpineAmber else SpineCyan,
                                fontWeight = FontWeight.Bold
                            )
                            val subtitleText = when {
                                modelCatalogResult?.errorMessage != null -> modelCatalogResult.errorMessage
                                modelCatalogResult?.subscriptionMetadataNote != null -> modelCatalogResult.subscriptionMetadataNote
                                modelCatalogResult != null -> "Source: ${modelCatalogResult.modelsEndpointUsed}"
                                else -> "Tap Refresh/Fetch Models for full live catalog, or pick below."
                            }
                            Text(
                                text = subtitleText,
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = if (isModelDropdownExpanded) {
                                Icons.Filled.KeyboardArrowUp
                            } else {
                                Icons.Filled.ArrowDropDown
                            },
                            contentDescription = "Expand models browser",
                            tint = SpineCyan
                        )
                    }

                    if (isModelDropdownExpanded) {
                        OutlinedTextField(
                            value = modelDropdownSearchQuery,
                            onValueChange = onModelSearchQueryChange,
                            placeholder = {
                                Text(
                                    "Filter models (e.g. 'gemini', 'claude', 'gpt', 'qwen')...",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            trailingIcon = if (modelDropdownSearchQuery.isNotEmpty()) {
                                {
                                    IconButton(onClick = { onModelSearchQueryChange("") }) {
                                        Icon(
                                            Icons.Filled.Close,
                                            contentDescription = "Clear filter",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            } else null,
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("model_dropdown_search_input")
                        )

                        if (modelsToDisplay.isEmpty()) {
                            Text(
                                text = if (subscriptionIncludedOnlyFilter) {
                                    "No models matched 'Subscription Included'. ${modelCatalogResult?.subscriptionMetadataNote ?: "Enter your NanoGPT API key and tap Fetch Models to verify subscription entitlement."}"
                                } else {
                                    "No models match current filter."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = SpineAmber,
                                modifier = Modifier.padding(vertical = 6.dp)
                            )
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 260.dp)
                                    .blockSheetSwipeOnVerticalScroll()
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                modelsToDisplay.forEach { modelItem ->
                                    val isCurrent = selectedModel.equals(modelItem.id, ignoreCase = true)
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (isCurrent) {
                                            SpineEmerald.copy(alpha = 0.18f)
                                        } else {
                                            CharcoalSurface
                                        },
                                        border = BorderStroke(
                                            1.dp,
                                            if (isCurrent) SpineEmerald else CardBorderSlate
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { onSelectCatalogModel(modelItem) }
                                            .testTag("dropdown_model_item_${modelItem.id}")
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.Top
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = modelItem.id,
                                                        style = MaterialTheme.typography.labelLarge,
                                                        color = if (isCurrent) SpineEmerald else TextPrimary,
                                                        fontWeight = FontWeight.Bold,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    if (!modelItem.displayName.equals(modelItem.id, ignoreCase = true)) {
                                                        Text(
                                                            text = modelItem.displayName,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = TextSecondary,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                }
                                                if (isCurrent) {
                                                    Spacer(Modifier.width(6.dp))
                                                    Icon(
                                                        imageVector = Icons.Filled.CheckCircle,
                                                        contentDescription = "Selected model",
                                                        tint = SpineEmerald,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                TelemetryPill(
                                                    text = if (modelItem.supportsVision) "Vision" else "Text",
                                                    accentColor = if (modelItem.supportsVision) SpineEmerald else TextMuted
                                                )
                                                if (modelItem.isConfirmedSubscriptionIncluded) {
                                                    TelemetryPill(
                                                        text = "Included",
                                                        accentColor = SpineViolet
                                                    )
                                                }
                                                modelItem.pricingLabel?.let { price ->
                                                    TelemetryPill(
                                                        text = price,
                                                        accentColor = SpineAmber
                                                    )
                                                }
                                                if (modelItem.provider.isNotBlank()) {
                                                    TelemetryPill(
                                                        text = modelItem.provider,
                                                        accentColor = SpineCyan
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = CardBorderSlate)

            // 4. API Key & Connection Test
            Text(
                text = "4. API Key & Connection Test",
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                fontWeight = FontWeight.Bold
            )
            OutlinedTextField(
                value = customApiKey,
                onValueChange = {
                    presetSavedBadgeVisible = false
                    onApiKeyChange(it)
                },
                label = { Text("API Key") },
                placeholder = { Text("••••••••••••") },
                singleLine = true,
                visualTransformation = if (showApiKeyPlaintext) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                trailingIcon = {
                    IconButton(
                        onClick = { showApiKeyPlaintext = !showApiKeyPlaintext },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = if (showApiKeyPlaintext) {
                                Icons.Filled.VisibilityOff
                            } else {
                                Icons.Filled.Visibility
                            },
                            contentDescription = if (showApiKeyPlaintext) "Hide API Key" else "Show API Key",
                            tint = TextSecondary
                        )
                    }
                },
                supportingText = {
                    val storageDesc = securityStorageDescription.ifBlank {
                        "Encrypted locally with AES-256-GCM (excluded from cloud backup)."
                    }
                    val statusText = when {
                        customApiKey.isNotBlank() ->
                            "Stored securely (${EncryptedMediaCache.maskApiKey(customApiKey)}): $storageDesc"
                        hasKeyForProvider(selectedProvider) ->
                            "Using key from AI Studio Secrets Panel."
                        else ->
                            "Enter your API key above (encrypted on device, never logged)."
                    }
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (customApiKey.isNotBlank() || hasKeyForProvider(selectedProvider)) {
                            SpineEmerald
                        } else {
                            SpineAmber
                        }
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("byok_api_key_input")
            )

            OutlinedButton(
                onClick = onTestConnection,
                enabled = !isTestingConnection,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, SpineCyan.copy(alpha = 0.6f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("test_ai_connection_button")
            ) {
                if (isTestingConnection) {
                    CircularProgressIndicator(
                        color = SpineCyan,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Testing Connection...", color = SpineCyan, fontWeight = FontWeight.Bold)
                } else {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = SpineCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Test Connection", color = SpineCyan, fontWeight = FontWeight.Bold)
                }
            }

            connectionTestResult?.let { testRes ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ElevatedSlate,
                    border = BorderStroke(
                        1.dp,
                        if (testRes.connected && testRes.visionSupported) SpineEmerald else SpineAmber
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("connection_test_result_card")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = testRes.headline,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (testRes.connected) SpineEmerald else SpineAmber,
                                fontWeight = FontWeight.Bold
                            )
                            if (testRes.latencyMs > 0L) {
                                TelemetryPill(
                                    text = "${testRes.latencyMs} ms",
                                    accentColor = SpineCyan
                                )
                            }
                        }
                        Text(
                            text = "Preset: ${testRes.providerDisplayName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimary
                        )
                        Text(
                            text = "Model catalog: ${testRes.modelCatalogStatus}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimary
                        )
                        Text(
                            text = "Selected model: ${if (testRes.selectedModelAvailable) "available" else "not found in catalog"} (${testRes.selectedModel})",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimary
                        )
                        Text(
                            text = "Vision: ${testRes.visionStatusLabel}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (testRes.visionSupported) SpineEmerald else SpineAmber
                        )
                        testRes.subscriptionStatusLabel?.let { subLabel ->
                            Text(
                                text = "Subscription: $subLabel",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                        Text(
                            text = "Authentication: ${testRes.authStatusLabel}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (testRes.authenticationValid) SpineEmerald else SpineAmber
                        )
                        testRes.errorDetail?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.labelSmall,
                                color = SpineAmber
                            )
                        }
                    }
                }
            }

            // 5. Privacy Selector
            Text(
                text = "Privacy",
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                fontWeight = FontWeight.Bold
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    PrivacyMode.HYBRID_SMART_TIER,
                    PrivacyMode.LOCAL_ONLY,
                    PrivacyMode.CLOUD_MULTIMODAL
                ).forEach { mode ->
                    val active = selectedPrivacy == mode
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (active) SpineEmerald.copy(alpha = 0.20f) else ElevatedSlate,
                        border = BorderStroke(
                            1.dp,
                            if (active) SpineEmerald else CardBorderSlate
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clickable { onSelectPrivacyMode(mode) }
                            .testTag("privacy_mode_${mode.name.lowercase()}")
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(vertical = 12.dp, horizontal = 6.dp)
                        ) {
                            Text(
                                text = mode.shortLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) SpineEmerald else TextPrimary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
            Text(
                text = selectedPrivacy.subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary
            )
        }
    }
}
