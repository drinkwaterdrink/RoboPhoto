package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.ai.CapabilityState
import com.example.domain.ai.DiscoveredEmbeddingModel
import com.example.domain.ai.EmbeddingModelCatalogResult
import com.example.domain.ai.EmbeddingTestProbeResult
import com.example.ui.theme.CardBorderSlate
import com.example.ui.theme.CharcoalSurface
import com.example.ui.theme.ElevatedSlate
import com.example.ui.theme.SpineAmber
import com.example.ui.theme.SpineCyan
import com.example.ui.theme.SpineEmerald
import com.example.ui.theme.SpineViolet
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation

/**
 * Settings -> AI -> Semantic Index
 *
 * Implements:
 * 1. Dynamic NanoGPT Embedding Model Picker (`GET https://api.nano-gpt.com/api/v1/embedding-models`)
 *    without hardcoding availability or pricing.
 * 2. Conservative capability display (`Image API: Unconfirmed / Confirmed / Unsupported`).
 * 3. Dual-Index Architecture toggle (Visual Vector from raw pixels + Semantic Vector from
 *    compact normalized semantic description via NanoGPT).
 * 4. `[Test Connection]` & `[Test Model]` actions that verify `/api/v1/embedding-models`
 *    reachability, embed a small known text, validate dimension, record latency, and never
 *    upload user media.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NanoGptSemanticIndexSection(
    selectedEmbeddingModel: String,
    onSelectEmbeddingModel: (String) -> Unit,
    dualIndexEnabled: Boolean,
    onToggleDualIndex: (Boolean) -> Unit,
    embeddingApiKey: String = "",
    onEmbeddingApiKeyChange: (String) -> Unit = {},
    hasInheritedNanoGptKey: Boolean = false,
    isFetchingEmbeddingModels: Boolean,
    embeddingCatalogResult: EmbeddingModelCatalogResult?,
    isEmbeddingDropdownExpanded: Boolean,
    onToggleEmbeddingDropdown: () -> Unit,
    onRefreshEmbeddingCatalog: (Boolean) -> Unit,
    isTestingEmbeddingModel: Boolean,
    embeddingTestResult: EmbeddingTestProbeResult?,
    onTestEmbeddingModelClick: () -> Unit,
    onTestEmbeddingConnectionClick: () -> Unit = onTestEmbeddingModelClick
) {
    var showEmbeddingKeyPlaintext by remember { mutableStateOf(false) }
    val selectedCatalogItem: DiscoveredEmbeddingModel? = embeddingCatalogResult?.models?.firstOrNull {
        it.id.equals(selectedEmbeddingModel.trim(), ignoreCase = true)
    }

    SpineCard(
        spineColor = SpineEmerald,
        containerColor = CharcoalSurface,
        modifier = Modifier.testTag("nanogpt_semantic_index_card")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                        imageVector = Icons.Filled.Storage,
                        contentDescription = null,
                        tint = SpineEmerald,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "Semantic Index",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Provider: NanoGPT • GET /api/v1/embedding-models",
                            style = MaterialTheme.typography.labelSmall,
                            color = SpineCyan
                        )
                    }
                }

                TextButton(
                    onClick = { onRefreshEmbeddingCatalog(true) },
                    enabled = !isFetchingEmbeddingModels,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.testTag("refresh_embedding_models_button")
                ) {
                    if (isFetchingEmbeddingModels) {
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
                            contentDescription = "Fetch NanoGPT Embedding Models",
                            tint = SpineCyan,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Fetch Models", style = MaterialTheme.typography.labelSmall, color = SpineCyan)
                    }
                }
            }

            // Dual-Index Option Toggle (Visual Vector + Semantic Vector)
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = ElevatedSlate,
                border = BorderStroke(1.dp, CardBorderSlate),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Dual-Index Vector Architecture",
                                style = MaterialTheme.typography.labelLarge,
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "1. Visual Vector (raw pixels -> similarity, clustering & sequences)\n2. Semantic Vector (compact GLM tags + OCR -> NanoGPT text embedding)",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                        }
                        Switch(
                            checked = dualIndexEnabled,
                            onCheckedChange = onToggleDualIndex,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = SpineEmerald,
                                checkedTrackColor = SpineEmerald.copy(alpha = 0.35f)
                            ),
                            modifier = Modifier.testTag("dual_index_toggle_switch")
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        TelemetryPill(text = "Visual: Local 64-d Engine", accentColor = SpineEmerald)
                        TelemetryPill(text = "Semantic: Compact Text -> NanoGPT", accentColor = SpineCyan)
                        TelemetryPill(text = "Duplicates: dHash/pHash", accentColor = SpineViolet)
                        TelemetryPill(text = "Faces: Local On-Device", accentColor = SpineAmber)
                    }
                }
            }

            // Embedding Model Input + Dynamic Catalog Picker
            OutlinedTextField(
                value = selectedEmbeddingModel,
                onValueChange = onSelectEmbeddingModel,
                label = { Text("NanoGPT Embedding Model") },
                placeholder = { Text("e.g. jina-clip-v1, Qwen/Qwen3-Embedding-0.6B, BAAI/bge-m3") },
                trailingIcon = {
                    IconButton(
                        onClick = {
                            if (embeddingCatalogResult == null && !isFetchingEmbeddingModels) {
                                onRefreshEmbeddingCatalog(false)
                            } else {
                                onToggleEmbeddingDropdown()
                            }
                        },
                        modifier = Modifier.testTag("toggle_embedding_model_dropdown_button")
                    ) {
                        Icon(
                            imageVector = if (isEmbeddingDropdownExpanded) {
                                Icons.Filled.KeyboardArrowUp
                            } else {
                                Icons.Filled.ArrowDropDown
                            },
                            contentDescription = "Toggle embedding models dropdown",
                            tint = SpineCyan
                        )
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("embedding_model_id_input")
            )

            // Selected Model Capability Summary Pills
            selectedCatalogItem?.let { item ->
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TelemetryPill(
                        text = item.dimensionsLabel,
                        accentColor = SpineCyan
                    )
                    TelemetryPill(
                        text = item.modalityLabel,
                        accentColor = if (item.isMultimodalDescription) SpineViolet else SpineEmerald
                    )
                    item.priceLabel?.let { price ->
                        TelemetryPill(
                            text = price,
                            accentColor = SpineAmber
                        )
                    }
                    val imgStateColor = when (item.capabilities.supportsRawImage) {
                        CapabilityState.CONFIRMED -> SpineEmerald
                        CapabilityState.UNCONFIRMED -> SpineAmber
                        CapabilityState.UNSUPPORTED -> TextMuted
                    }
                    TelemetryPill(
                        text = item.imageApiStatusLabel,
                        accentColor = imgStateColor
                    )
                }
            } ?: run {
                val isClip = selectedEmbeddingModel.contains("clip", ignoreCase = true)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TelemetryPill(
                        text = if (isClip) "Multimodal model" else "Text embedding",
                        accentColor = if (isClip) SpineViolet else SpineEmerald
                    )
                    TelemetryPill(
                        text = if (isClip) "Image API: Unconfirmed" else "Image API: Unsupported",
                        accentColor = if (isClip) SpineAmber else TextMuted
                    )
                }
            }

            // Dynamic Catalog Dropdown List from GET /api/v1/embedding-models
            embeddingCatalogResult?.let { catalog ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ElevatedSlate,
                    border = BorderStroke(1.dp, SpineCyan.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("embedding_models_catalog_card")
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
                                .clickable { onToggleEmbeddingDropdown() },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (catalog.errorMessage != null) {
                                        "Embedding Catalog Notice"
                                    } else {
                                        "${catalog.models.size} Embedding Models Discovered"
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (catalog.errorMessage != null) SpineAmber else SpineCyan,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = catalog.errorMessage ?: "Source: ${catalog.endpointUsed}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = if (isEmbeddingDropdownExpanded) {
                                    Icons.Filled.KeyboardArrowUp
                                } else {
                                    Icons.Filled.ArrowDropDown
                                },
                                contentDescription = null,
                                tint = SpineCyan
                            )
                        }

                        if (isEmbeddingDropdownExpanded && catalog.models.isNotEmpty()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 260.dp)
                                    .blockSheetSwipeOnVerticalScroll()
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                catalog.models.forEach { embModel ->
                                    val isSelected = embModel.id.equals(selectedEmbeddingModel.trim(), ignoreCase = true)
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (isSelected) SpineEmerald.copy(alpha = 0.18f) else CharcoalSurface,
                                        border = BorderStroke(
                                            1.dp,
                                            if (isSelected) SpineEmerald else CardBorderSlate
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                onSelectEmbeddingModel(embModel.id)
                                                onToggleEmbeddingDropdown()
                                            }
                                            .testTag("embedding_model_item_${embModel.id}")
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
                                                        text = embModel.displayName,
                                                        style = MaterialTheme.typography.labelLarge,
                                                        color = if (isSelected) SpineEmerald else TextPrimary,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                    Text(
                                                        text = embModel.id,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = TextSecondary
                                                    )
                                                }
                                                if (isSelected) {
                                                    Icon(
                                                        imageVector = Icons.Filled.CheckCircle,
                                                        contentDescription = "Selected embedding model",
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
                                                    text = embModel.dimensionsLabel,
                                                    accentColor = SpineCyan
                                                )
                                                TelemetryPill(
                                                    text = embModel.modalityLabel,
                                                    accentColor = if (embModel.isMultimodalDescription) SpineViolet else SpineEmerald
                                                )
                                                embModel.priceLabel?.let { price ->
                                                    TelemetryPill(
                                                        text = price,
                                                        accentColor = SpineAmber
                                                    )
                                                }
                                                if (embModel.isMultimodalDescription || embModel.capabilities.supportsRawImage != CapabilityState.UNSUPPORTED) {
                                                    val stateColor = when (embModel.capabilities.supportsRawImage) {
                                                        CapabilityState.CONFIRMED -> SpineEmerald
                                                        CapabilityState.UNCONFIRMED -> SpineAmber
                                                        CapabilityState.UNSUPPORTED -> TextMuted
                                                    }
                                                    TelemetryPill(
                                                        text = embModel.imageApiStatusLabel,
                                                        accentColor = stateColor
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

            OutlinedTextField(
                value = embeddingApiKey,
                onValueChange = onEmbeddingApiKeyChange,
                label = { Text("NanoGPT Embedding API Key (Optional Override)") },
                placeholder = {
                    Text(
                        if (hasInheritedNanoGptKey) {
                            "Using NanoGPT preset / Secrets key"
                        } else {
                            "Enter NanoGPT key if active preset is another provider"
                        }
                    )
                },
                singleLine = true,
                visualTransformation = if (showEmbeddingKeyPlaintext) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                trailingIcon = {
                    IconButton(
                        onClick = { showEmbeddingKeyPlaintext = !showEmbeddingKeyPlaintext },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = if (showEmbeddingKeyPlaintext) {
                                Icons.Filled.VisibilityOff
                            } else {
                                Icons.Filled.Visibility
                            },
                            contentDescription = if (showEmbeddingKeyPlaintext) {
                                "Hide Embedding API Key"
                            } else {
                                "Show Embedding API Key"
                            },
                            tint = TextSecondary
                        )
                    }
                },
                supportingText = {
                    val keyNote = when {
                        embeddingApiKey.isNotBlank() ->
                            "Using dedicated encrypted embedding key (${com.example.data.security.EncryptedMediaCache.maskApiKey(embeddingApiKey)})."
                        hasInheritedNanoGptKey ->
                            "Using NanoGPT key from your saved NanoGPT preset or Secrets Panel."
                        else ->
                            "Needed for live NanoGPT POST /api/v1/embeddings calls when active preset is non-NanoGPT."
                    }
                    Text(
                        text = keyNote,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (embeddingApiKey.isNotBlank() || hasInheritedNanoGptKey) SpineEmerald else TextSecondary
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("embedding_api_key_input")
            )

            HorizontalDivider(color = CardBorderSlate)

            // [Test Connection] & [Test Model] Buttons + Structured Result
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onTestEmbeddingConnectionClick,
                    enabled = !isTestingEmbeddingModel,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, SpineCyan.copy(alpha = 0.7f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("test_embedding_connection_button")
                ) {
                    if (isTestingEmbeddingModel) {
                        CircularProgressIndicator(
                            color = SpineCyan,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Testing...",
                            color = SpineCyan,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = SpineCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Test Connection",
                            color = SpineCyan,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                OutlinedButton(
                    onClick = onTestEmbeddingModelClick,
                    enabled = !isTestingEmbeddingModel,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, SpineEmerald.copy(alpha = 0.65f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("test_embedding_model_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Storage,
                        contentDescription = null,
                        tint = SpineEmerald,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Test Model",
                        color = SpineEmerald,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            embeddingTestResult?.let { probe ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ElevatedSlate,
                    border = BorderStroke(
                        1.dp,
                        if (probe.succeeded && probe.dimensionsMatched) SpineEmerald else SpineAmber
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("embedding_test_result_card")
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
                                text = probe.headline,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (probe.succeeded) SpineEmerald else SpineAmber,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            if (probe.latencyMs > 0L) {
                                TelemetryPill(
                                    text = "${probe.latencyMs} ms",
                                    accentColor = SpineCyan
                                )
                            }
                        }
                        Text(
                            text = "Model: ${probe.modelId}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimary
                        )
                        if (probe.endpointTested.isNotBlank()) {
                            Text(
                                text = "Endpoint: ${probe.endpointTested}",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        probe.catalogReachable?.let { reachable ->
                            Text(
                                text = if (reachable) {
                                    "Catalog: Connected (${probe.catalogModelCount} embedding models available)"
                                } else {
                                    "Catalog: Unavailable"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (reachable) SpineCyan else SpineAmber
                            )
                        }
                        Text(
                            text = if (probe.textEmbeddingSucceeded) {
                                "Text Embedding: Verified (${probe.actualTextDimensions} dimensions${if (probe.dimensionsMatched) " ✓" else ", expected ${probe.expectedDimensions}"})"
                            } else {
                                "Text Embedding: Failed"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (probe.textEmbeddingSucceeded) SpineEmerald else SpineAmber
                        )
                        val rawImageState = probe.updatedCapabilities?.supportsRawImage ?: CapabilityState.UNCONFIRMED
                        Text(
                            text = when {
                                probe.imageModalityTested && probe.sharedTextImageSpaceVerified ->
                                    "Image API: Confirmed (synthetic test image -> ${probe.actualImageDimensions}d shared space verified)"
                                rawImageState == CapabilityState.UNCONFIRMED ->
                                    "Image API: Unconfirmed (POST /embeddings documents text input only; Dual-Index fallback active)"
                                else ->
                                    "Image API: Unsupported (Text embedding model; Dual-Index fallback active)"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        Text(
                            text = "Fallback Intelligence: ${probe.fallbackArchitectureStatus}",
                            style = MaterialTheme.typography.labelSmall,
                            color = SpineCyan
                        )
                        Text(
                            text = "Privacy guarantee: Tested with synthetic probe only — zero user media uploaded.",
                            style = MaterialTheme.typography.labelSmall,
                            color = SpineEmerald
                        )
                        probe.errorDetail?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.labelSmall,
                                color = SpineAmber
                            )
                        }
                    }
                }
            }
        }
    }
}
