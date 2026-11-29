package com.example

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.example.data.security.EncryptedMediaCache
import com.example.domain.ai.AiAdapterConfig
import com.example.domain.ai.AiProviderType
import com.example.domain.ai.ByokAiAdapterLayer
import com.example.domain.ai.ByokConnectionProfile
import com.example.domain.ai.CapabilityState
import com.example.domain.ai.DiscoveredAiModel
import com.example.domain.ai.EmbeddingCapabilities
import com.example.domain.ai.EmbeddingModelCatalogResult
import com.example.domain.ai.EmbeddingTestProbeResult
import com.example.domain.ai.EndpointModelCatalogResult
import com.example.domain.ai.PrivacyMode
import com.example.ui.components.ConnectionProfileCreatorSection
import com.example.ui.components.NanoGptSemanticIndexSection
import com.example.ui.theme.LuminaCleanTheme
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConnectionProfileCreatorAndEmbeddingTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun connectionProfileConfigStartsWithoutPreSeededPresetsAndIsolatesNanoGptEmbeddingKey() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        File(context.filesDir, EncryptedMediaCache.VAULT_FILE_NAME).delete()
        val cache = EncryptedMediaCache(context)
        val adapter = ByokAiAdapterLayer(context, cache)

        // Fresh state starts only with a single editable Custom starter — no forced 6-provider presets
        val fresh = adapter.loadConfig()
        assertEquals(1, fresh.profiles.size)
        assertEquals("Custom", fresh.activeProfileName)

        // Saving user-named OpenRouter preset must NOT auto-inject NanoGPT or leak OpenRouter key into embeddings
        val openRouterPreset = ByokConnectionProfile(
            id = "preset_user_or",
            profileName = "My OpenRouter Preset",
            providerType = AiProviderType.OPENROUTER,
            endpointUrl = AiProviderType.OPENROUTER.defaultEndpoint,
            modelId = "google/gemini-2.0-flash-001",
            apiKey = "sk-or-only-chat-key"
        )
        adapter.saveConfig(
            AiAdapterConfig(
                activeProfileId = openRouterPreset.id,
                activeProfileName = openRouterPreset.profileName,
                profiles = listOf(openRouterPreset),
                activeProvider = AiProviderType.OPENROUTER,
                selectedModel = openRouterPreset.modelId,
                customEndpointUrl = openRouterPreset.endpointUrl,
                customApiKey = openRouterPreset.apiKey,
                embeddingApiKey = ""
            )
        )
        val reloadedOpenRouterOnly = adapter.loadConfig()
        assertEquals(1, reloadedOpenRouterOnly.profiles.size)
        assertFalse(reloadedOpenRouterOnly.profiles.any { it.providerType == AiProviderType.NANOGPT })
        assertFalse(adapter.resolveNanoGptEmbeddingApiKey() == "sk-or-only-chat-key")

        // Explicit embeddingApiKey or saved NanoGPT preset key resolves and persists cleanly
        adapter.saveConfig(
            reloadedOpenRouterOnly.copy(embeddingApiKey = "sk-nanogpt-emb-secret")
        )
        val reloadedWithEmbKey = adapter.loadConfig()
        assertEquals("sk-nanogpt-emb-secret", reloadedWithEmbKey.embeddingApiKey)
        assertEquals("sk-nanogpt-emb-secret", adapter.resolveNanoGptEmbeddingApiKey())
    }

    @Test
    fun connectionProfileCreatorDropdownSelectsEndpointShowsFilteredModelsAllowsNamingAndTestsEmbeddingConnection() {
        var savedSnapshot: Pair<String, AiProviderType>? = null
        var testedEmbeddingConnection = false

        composeRule.setContent {
            LuminaCleanTheme {
                var profiles by remember {
                    mutableStateOf(ByokConnectionProfile.defaultStarterProfiles())
                }
                var activeProfileId by remember { mutableStateOf(profiles.first().id) }
                var profileName by remember { mutableStateOf("Custom") }
                var selectedProvider by remember { mutableStateOf(AiProviderType.CUSTOM_OPENAI) }
                var customEndpoint by remember { mutableStateOf(AiProviderType.CUSTOM_OPENAI.defaultEndpoint) }
                var selectedModel by remember { mutableStateOf("gpt-4o-mini") }
                var customApiKey by remember { mutableStateOf("") }
                var selectedPrivacy by remember { mutableStateOf(PrivacyMode.HYBRID_SMART_TIER) }
                var visionOnly by remember { mutableStateOf(true) }
                var subOnly by remember { mutableStateOf(false) }
                var searchQuery by remember { mutableStateOf("") }
                var modelDropdownExpanded by remember { mutableStateOf(false) }
                var catalog by remember { mutableStateOf<EndpointModelCatalogResult?>(null) }

                var embeddingModel by remember { mutableStateOf("jina-clip-v1") }
                var dualIndex by remember { mutableStateOf(true) }
                var embeddingKey by remember { mutableStateOf("sk-nano-test-12345") }
                var embeddingTestResult by remember { mutableStateOf<EmbeddingTestProbeResult?>(null) }

                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    ConnectionProfileCreatorSection(
                        profiles = profiles,
                        activeProfileId = activeProfileId,
                        profileName = profileName,
                        selectedProvider = selectedProvider,
                        customEndpoint = customEndpoint,
                        selectedModel = selectedModel,
                        customApiKey = customApiKey,
                        selectedPrivacy = selectedPrivacy,
                        isNanoGptActive = selectedProvider == AiProviderType.NANOGPT,
                        isFetchingModels = false,
                        modelCatalogResult = catalog,
                        isModelDropdownExpanded = modelDropdownExpanded,
                        visionOnlyFilter = visionOnly,
                        subscriptionIncludedOnlyFilter = subOnly,
                        modelDropdownSearchQuery = searchQuery,
                        isSelectedModelVisionCapable = true,
                        selectedCatalogModel = null,
                        compatibleVisionAlternatives = emptyList(),
                        isTestingConnection = false,
                        connectionTestResult = null,
                        securityStorageDescription = "AES-256-GCM",
                        hasKeyForProvider = { false },
                        onSelectSavedProfile = { preset ->
                            activeProfileId = preset.id
                            profileName = preset.profileName
                            selectedProvider = preset.providerType
                            customEndpoint = preset.endpointUrl
                            selectedModel = preset.modelId
                        },
                        onProfileNameChange = { profileName = it },
                        onSaveActivePreset = {
                            val updated = ByokConnectionProfile(
                                id = activeProfileId,
                                profileName = profileName,
                                providerType = selectedProvider,
                                endpointUrl = customEndpoint,
                                modelId = selectedModel,
                                apiKey = customApiKey
                            )
                            profiles = profiles.map { if (it.id == activeProfileId) updated else it }
                            savedSnapshot = profileName to selectedProvider
                        },
                        onCreateNewPreset = { },
                        onDeleteActivePreset = { },
                        onSelectEndpointPreset = { provider ->
                            selectedProvider = provider
                            customEndpoint = provider.defaultEndpoint
                            selectedModel = provider.defaultModel
                            modelDropdownExpanded = true
                            catalog = EndpointModelCatalogResult(
                                modelsEndpointUsed = "${provider.defaultEndpoint}/models",
                                allModels = listOf(
                                    DiscoveredAiModel(
                                        id = "google/gemini-2.0-flash-001",
                                        displayName = "Gemini 2.0 Flash",
                                        supportsVision = true,
                                        visionReason = "Vision Input"
                                    ),
                                    DiscoveredAiModel(
                                        id = "deepseek-r1",
                                        displayName = "DeepSeek R1",
                                        supportsVision = false,
                                        visionReason = "Text-Only Model"
                                    )
                                ),
                                visionModels = listOf(
                                    DiscoveredAiModel(
                                        id = "google/gemini-2.0-flash-001",
                                        displayName = "Gemini 2.0 Flash",
                                        supportsVision = true,
                                        visionReason = "Vision Input"
                                    )
                                )
                            )
                        },
                        onEndpointUrlChange = { customEndpoint = it },
                        onRefreshModels = { },
                        onToggleAllModelsFilter = {
                            visionOnly = false
                            subOnly = false
                        },
                        onToggleVisionOnlyFilter = { visionOnly = !visionOnly },
                        onToggleSubscriptionFilter = { subOnly = !subOnly },
                        onSelectedModelChange = { selectedModel = it },
                        onToggleModelDropdownExpanded = { modelDropdownExpanded = !modelDropdownExpanded },
                        onSelectCatalogModel = { selectedModel = it.id },
                        onModelSearchQueryChange = { searchQuery = it },
                        onApiKeyChange = { customApiKey = it },
                        onTestConnection = { },
                        onSelectPrivacyMode = { selectedPrivacy = it }
                    )

                    NanoGptSemanticIndexSection(
                        selectedEmbeddingModel = embeddingModel,
                        onSelectEmbeddingModel = { embeddingModel = it },
                        dualIndexEnabled = dualIndex,
                        onToggleDualIndex = { dualIndex = it },
                        embeddingApiKey = embeddingKey,
                        onEmbeddingApiKeyChange = { embeddingKey = it },
                        hasInheritedNanoGptKey = false,
                        isFetchingEmbeddingModels = false,
                        embeddingCatalogResult = EmbeddingModelCatalogResult(
                            endpointUsed = "https://api.nano-gpt.com/api/v1/embedding-models",
                            models = emptyList()
                        ),
                        isEmbeddingDropdownExpanded = false,
                        onToggleEmbeddingDropdown = {},
                        onRefreshEmbeddingCatalog = {},
                        isTestingEmbeddingModel = false,
                        embeddingTestResult = embeddingTestResult,
                        onTestEmbeddingModelClick = {},
                        onTestEmbeddingConnectionClick = {
                            testedEmbeddingConnection = true
                            embeddingTestResult = EmbeddingTestProbeResult(
                                succeeded = true,
                                modelId = embeddingModel,
                                headline = "Connected • Text Embedding Confirmed (768d) • Image API Unconfirmed",
                                textEmbeddingSucceeded = true,
                                expectedDimensions = 768,
                                actualTextDimensions = 768,
                                dimensionsMatched = true,
                                latencyMs = 38L,
                                imageModalityTested = false,
                                updatedCapabilities = EmbeddingCapabilities(
                                    supportsText = true,
                                    supportsRawImage = CapabilityState.UNCONFIRMED,
                                    supportsJointTextImageSpace = CapabilityState.UNCONFIRMED,
                                    dimensions = 768,
                                    pricePerMillionTokens = 0.04,
                                    documentationEvidence = "Test probe"
                                ),
                                endpointTested = "https://api.nano-gpt.com/api/v1/embeddings",
                                catalogReachable = true,
                                catalogModelCount = 6
                            )
                        }
                    )
                }
            }
        }

        // 1. Open Endpoint Dropdown and select OpenRouter -> automatically displays models + filters
        composeRule.onNodeWithTag("endpoint_preset_dropdown").performScrollTo().performClick()
        composeRule.onNodeWithTag("endpoint_option_openrouter").performClick()

        composeRule.onNodeWithTag("filter_all_models_chip").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("toggle_vision_only_models").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("endpoint_models_dropdown_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("model_dropdown_search_input").performScrollTo().assertIsDisplayed()
        // Vision-only filter active by default -> shows Gemini 2.0 Flash, hides DeepSeek R1
        composeRule.onNodeWithTag("dropdown_model_item_google/gemini-2.0-flash-001").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("dropdown_model_item_deepseek-r1").assertDoesNotExist()

        // Toggle "All Models" filter -> now text-only DeepSeek R1 appears too
        composeRule.onNodeWithTag("filter_all_models_chip").performScrollTo().performClick()
        composeRule.onNodeWithTag("endpoint_models_dropdown_card").performScrollTo()
        composeRule.onNodeWithTag("dropdown_model_item_deepseek-r1").performScrollTo().assertIsDisplayed()

        // 2. Name the preset and save it
        composeRule.onNodeWithTag("byok_profile_name_input").performScrollTo().performTextReplacement("SillyTavern OpenRouter Vision")
        composeRule.onNodeWithTag("save_byok_profile_button").performScrollTo().performClick()
        assertEquals("SillyTavern OpenRouter Vision" to AiProviderType.OPENROUTER, savedSnapshot)

        // 3. Test embedding connection button triggers connection probe and renders diagnostics
        composeRule.onNodeWithTag("test_embedding_connection_button").performScrollTo().performClick()
        assertTrue(testedEmbeddingConnection)
        composeRule.onNodeWithTag("embedding_test_result_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Catalog: Connected (6 embedding models available)").performScrollTo().assertIsDisplayed()
    }
}
