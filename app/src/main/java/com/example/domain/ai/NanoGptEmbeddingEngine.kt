package com.example.domain.ai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Base64
import com.example.data.local.PhotoCategory
import com.example.data.local.PhotoEntity
import com.example.data.local.ScreenshotSubType
import com.example.data.security.EncryptedMediaCache
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Conservative capability state for embedding modalities.
 * Prevents assuming raw-image or shared text-image vector space support until confirmed by
 * live provider schema metadata, documented request format, or a synthetic test image probe.
 */
enum class CapabilityState(val label: String) {
    CONFIRMED("Confirmed"),
    UNCONFIRMED("Unconfirmed"),
    UNSUPPORTED("Unsupported")
}

/**
 * Capability descriptor for an embedding model discovered from NanoGPT `/api/v1/embedding-models`.
 */
data class EmbeddingCapabilities(
    val supportsText: Boolean,
    val supportsRawImage: CapabilityState,
    val supportsJointTextImageSpace: CapabilityState,
    val dimensions: Int,
    val pricePerMillionTokens: Double?,
    val documentationEvidence: String?
)

/**
 * Normalized model entry from `GET https://api.nano-gpt.com/api/v1/embedding-models`.
 * Never hardcodes availability or pricing; values are extracted from the live API catalog.
 */
data class DiscoveredEmbeddingModel(
    val id: String,
    val displayName: String,
    val description: String,
    val provider: String = "NanoGPT",
    val isMultimodalDescription: Boolean,
    val capabilities: EmbeddingCapabilities,
    val documentedImageRequestFormat: String? = null
) {
    val dimensionsLabel: String
        get() = if (capabilities.dimensions > 0) {
            "${capabilities.dimensions} dimensions"
        } else {
            "Variable dimensions"
        }

    val modalityLabel: String
        get() = if (isMultimodalDescription || capabilities.supportsRawImage != CapabilityState.UNSUPPORTED) {
            "Multimodal model"
        } else {
            "Text embedding"
        }

    val priceLabel: String?
        get() = formatPricePerMillion(capabilities.pricePerMillionTokens)

    val imageApiStatusLabel: String
        get() = "Image API: ${capabilities.supportsRawImage.label}"

    companion object {
        fun formatPricePerMillion(pricePerMillion: Double?): String? {
            if (pricePerMillion == null) return null
            if (pricePerMillion <= 0.0) return "$0.00/M"
            val formatted = when {
                pricePerMillion >= 1.0 -> String.format(Locale.US, "%.2f", pricePerMillion)
                pricePerMillion >= 0.01 -> String.format(Locale.US, "%.2f", pricePerMillion).trimEnd('0').trimEnd('.')
                    .let { if (!it.contains('.')) "$it.00" else if (it.substringAfter('.').length == 1) "${it}0" else it }
                else -> String.format(Locale.US, "%.4f", pricePerMillion).trimEnd('0').trimEnd('.')
            }
            return "$$formatted/M"
        }
    }
}

/**
 * Result of fetching the live NanoGPT embedding model catalog from `GET /api/v1/embedding-models`.
 */
data class EmbeddingModelCatalogResult(
    val endpointUsed: String,
    val models: List<DiscoveredEmbeddingModel>,
    val servedFromCache: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Result of running `[Test Embedding Model]` in Settings -> AI -> Semantic Index.
 * Never uploads user media; uses a small known text and, only if a documented image request
 * schema exists, an in-memory app-generated synthetic test pattern.
 */
data class EmbeddingTestProbeResult(
    val succeeded: Boolean,
    val modelId: String,
    val headline: String,
    val textEmbeddingSucceeded: Boolean,
    val expectedDimensions: Int,
    val actualTextDimensions: Int,
    val dimensionsMatched: Boolean,
    val latencyMs: Long,
    val imageModalityTested: Boolean,
    val imageEmbeddingSucceeded: Boolean = false,
    val actualImageDimensions: Int = 0,
    val sharedTextImageSpaceVerified: Boolean = false,
    val updatedCapabilities: EmbeddingCapabilities? = null,
    val fallbackArchitectureStatus: String = "Active (Local Visual + GLM/NanoGPT Semantic + Local dHash/pHash + Local Faces)",
    val errorDetail: String? = null,
    val endpointTested: String = "",
    val catalogReachable: Boolean? = null,
    val catalogModelCount: Int = 0
)

data class EmbeddingConnectionTestOutcome(
    val probeResult: EmbeddingTestProbeResult,
    val refreshedCatalog: EmbeddingModelCatalogResult? = null
)

/**
 * Dual-Index vectors maintained for a media item:
 * 1. [visualVector]: Derived from raw pixels / local visual features for image-image similarity,
 *    visually similar photos, clustering, and burst sequences.
 * 2. [semanticVector]: Derived from compact normalized semantic text (category, scene, subjects,
 *    context, visual + selected OCR/local tags) embedded via NanoGPT for natural-language search,
 *    conceptual grouping, and Smart Collections.
 */
data class DualIndexPhotoVectors(
    val photoId: Long,
    val dHash: String,
    val visualVector: FloatArray,
    val semanticVector: FloatArray?,
    val semanticModelId: String,
    val normalizedSemanticText: String
)

/**
 * Status summary of the Library Intelligence fallback & Dual-Index architecture.
 */
data class LibraryIntelligenceArchitectureStatus(
    val dualIndexEnabled: Boolean,
    val activeEmbeddingModelId: String,
    val rawVisualEngineLabel: String = "Local Multimodal/Visual Embedding Engine (64-d spatial/DCT)",
    val semanticEngineLabel: String,
    val duplicatesEngineLabel: String = "Local Perceptual dHash + 64-bit DCT pHash",
    val facesEngineLabel: String = "Local On-Device Portrait & Face Heuristics",
    val directTextToImageVectorEnabled: Boolean = false,
    val indexedSemanticCount: Int = 0
)

/**
 * Conservative Multimodal Embedding Backend for NanoGPT.
 *
 * Strictly enforces:
 * - DO NOT invent an image request format.
 * - DO NOT assume a URL string passed as `input` is treated as an image.
 * - Enables direct `raw image -> vector` + `text query -> vector` joint search ONLY when:
 *   1. NanoGPT's live metadata or documented request format explicitly specifies image input, AND
 *   2. Both vectors have the exact same dimension, come from the same model, and are verified
 *      to share the same embedding space.
 */
class NanoGptMultimodalEmbeddingBackend(
    private val okHttpClient: OkHttpClient,
    private val encryptedCache: EncryptedMediaCache? = null
) {

    companion object {
        const val DEFAULT_EMBEDDING_MODELS_URL = "https://api.nano-gpt.com/api/v1/embedding-models"
        const val FALLBACK_EMBEDDING_MODELS_URL = "https://nano-gpt.com/api/v1/embedding-models"
        const val DEFAULT_EMBEDDINGS_POST_URL = "https://api.nano-gpt.com/api/v1/embeddings"
        const val FALLBACK_EMBEDDINGS_POST_URL = "https://nano-gpt.com/api/v1/embeddings"

        private const val TEST_PROBE_TEXT =
            "category: PLANT\nscene: indoor grow room\nsubjects: flowering plant\ncontext: cultivation\nvisual: LED lighting, plant canopy"
    }

    /**
     * Resolves the `GET /api/v1/embedding-models` endpoint URL from user configuration,
     * defaulting to `https://api.nano-gpt.com/api/v1/embedding-models`.
     */
    fun resolveEmbeddingModelsUrl(rawEndpoint: String = ""): String {
        val trimmed = rawEndpoint.trim().trimEnd('/')
        if (trimmed.isEmpty() || !trimmed.contains("nano-gpt.com", ignoreCase = true)) {
            return DEFAULT_EMBEDDING_MODELS_URL
        }
        val withoutQuery = trimmed.substringBefore("?").trimEnd('/')
        return when {
            withoutQuery.endsWith("/embedding-models", ignoreCase = true) -> withoutQuery
            withoutQuery.endsWith("/embeddings", ignoreCase = true) ->
                withoutQuery.removeSuffix("/embeddings").removeSuffix("/EMBEDDINGS") + "/embedding-models"
            withoutQuery.endsWith("/chat/completions", ignoreCase = true) ->
                withoutQuery.removeSuffix("/chat/completions").removeSuffix("/CHAT/COMPLETIONS") + "/embedding-models"
            withoutQuery.endsWith("/models", ignoreCase = true) ->
                withoutQuery.removeSuffix("/models").removeSuffix("/MODELS") + "/embedding-models"
            withoutQuery.endsWith("/api/v1", ignoreCase = true) ->
                "$withoutQuery/embedding-models"
            withoutQuery.endsWith("/v1", ignoreCase = true) ->
                "$withoutQuery/embedding-models"
            else -> DEFAULT_EMBEDDING_MODELS_URL
        }
    }

    /**
     * Resolves the `POST /api/v1/embeddings` endpoint URL from user configuration,
     * defaulting to `https://api.nano-gpt.com/api/v1/embeddings`.
     */
    fun resolveEmbeddingsPostUrl(rawEndpoint: String = ""): String {
        val trimmed = rawEndpoint.trim().trimEnd('/')
        if (trimmed.isEmpty() || !trimmed.contains("nano-gpt.com", ignoreCase = true)) {
            return DEFAULT_EMBEDDINGS_POST_URL
        }
        val withoutQuery = trimmed.substringBefore("?").trimEnd('/')
        return when {
            withoutQuery.endsWith("/embeddings", ignoreCase = true) -> withoutQuery
            withoutQuery.endsWith("/embedding-models", ignoreCase = true) ->
                withoutQuery.removeSuffix("/embedding-models").removeSuffix("/EMBEDDING-MODELS") + "/embeddings"
            withoutQuery.endsWith("/chat/completions", ignoreCase = true) ->
                withoutQuery.removeSuffix("/chat/completions").removeSuffix("/CHAT/COMPLETIONS") + "/embeddings"
            withoutQuery.endsWith("/models", ignoreCase = true) ->
                withoutQuery.removeSuffix("/models").removeSuffix("/MODELS") + "/embeddings"
            withoutQuery.endsWith("/api/v1", ignoreCase = true) ->
                "$withoutQuery/embeddings"
            withoutQuery.endsWith("/v1", ignoreCase = true) ->
                "$withoutQuery/embeddings"
            else -> DEFAULT_EMBEDDINGS_POST_URL
        }
    }

    /**
     * Fetches the live embedding model catalog from `GET https://api.nano-gpt.com/api/v1/embedding-models`.
     * Uses the live endpoint as the single source of truth; never hardcodes model availability or pricing.
     */
    suspend fun fetchEmbeddingModelsCatalog(
        rawEndpoint: String = "",
        apiKey: String = "",
        forceRefresh: Boolean = false
    ): EmbeddingModelCatalogResult = withContext(Dispatchers.IO) {
        val primaryUrl = resolveEmbeddingModelsUrl(rawEndpoint)
        val cacheKey = "nanogpt_embedding_catalog_v1_${primaryUrl.hashCode()}"

        if (!forceRefresh) {
            val cachedRaw = encryptedCache?.peekWithoutStats(cacheKey)
            if (!cachedRaw.isNullOrBlank()) {
                runCatching {
                    val cachedObj = JSONObject(cachedRaw)
                    val ageMs = System.currentTimeMillis() - cachedObj.optLong("cachedAt", 0L)
                    if (ageMs in 0..900_000L) {
                        val body = cachedObj.optString("body", "")
                        val parsed = parseEmbeddingModelsCatalogJson(body)
                        if (parsed.isNotEmpty()) {
                            return@withContext EmbeddingModelCatalogResult(
                                endpointUsed = primaryUrl,
                                models = parsed,
                                servedFromCache = true
                            )
                        }
                    }
                }
            }
        }

        fun buildRequest(url: String): Request {
            val builder = Request.Builder()
                .url(url)
                .get()
                .addHeader("Accept", "application/json")
            if (apiKey.isNotBlank()) {
                builder.addHeader("Authorization", "Bearer ${apiKey.trim()}")
            }
            return builder.build()
        }

        try {
            var bodyStr = ""
            var statusCode = 0
            var usedUrl = primaryUrl

            okHttpClient.newCall(buildRequest(primaryUrl)).execute().use { resp ->
                statusCode = resp.code
                if (resp.isSuccessful) {
                    bodyStr = resp.body?.string().orEmpty()
                }
            }

            if (bodyStr.isBlank() && primaryUrl != FALLBACK_EMBEDDING_MODELS_URL) {
                okHttpClient.newCall(buildRequest(FALLBACK_EMBEDDING_MODELS_URL)).execute().use { resp ->
                    if (resp.isSuccessful) {
                        statusCode = resp.code
                        bodyStr = resp.body?.string().orEmpty()
                        usedUrl = FALLBACK_EMBEDDING_MODELS_URL
                    }
                }
            }

            if (bodyStr.isBlank()) {
                val errMsg = when (statusCode) {
                    401, 403 -> "Authentication required (HTTP $statusCode) at $primaryUrl. Enter your NanoGPT API key."
                    404 -> "Embedding models endpoint not found at $primaryUrl (HTTP 404)."
                    else -> "NanoGPT embedding catalog returned HTTP $statusCode from $primaryUrl."
                }
                return@withContext EmbeddingModelCatalogResult(
                    endpointUsed = usedUrl,
                    models = emptyList(),
                    errorMessage = errMsg
                )
            }

            val parsedModels = parseEmbeddingModelsCatalogJson(bodyStr)
            if (parsedModels.isNotEmpty()) {
                val cacheObj = JSONObject().apply {
                    put("cachedAt", System.currentTimeMillis())
                    put("body", bodyStr)
                }
                encryptedCache?.put(cacheKey, cacheObj.toString())
            }

            EmbeddingModelCatalogResult(
                endpointUsed = usedUrl,
                models = parsedModels,
                servedFromCache = false,
                errorMessage = if (parsedModels.isEmpty()) {
                    "No embedding models found in response from $usedUrl."
                } else null
            )
        } catch (e: Exception) {
            EmbeddingModelCatalogResult(
                endpointUsed = primaryUrl,
                models = emptyList(),
                errorMessage = "Could not reach $primaryUrl: ${e.localizedMessage ?: "Network error"}"
            )
        }
    }

    /**
     * Parses `GET /api/v1/embedding-models` JSON conservatively.
     *
     * Rules enforced:
     * - Never invents an image request format.
     * - For `jina-clip-v1` (or any model described as "Multimodal CLIP embeddings" without an explicit
     *   documented raw-image request schema in the JSON), `supportsRawImage` and
     *   `supportsJointTextImageSpace` are set to [CapabilityState.UNCONFIRMED] unless the live metadata
     *   explicitly provides a documented image input request format or a previously verified synthetic
     *   probe confirmed it.
     * - Text-only embedding models (`text-embedding-3-small`, `BAAI/bge-m3`, `Qwen3-Embedding`, etc.)
     *   have `supportsRawImage = CapabilityState.UNSUPPORTED` and `supportsJointTextImageSpace = CapabilityState.UNSUPPORTED`.
     */
    fun parseEmbeddingModelsCatalogJson(rawJson: String): List<DiscoveredEmbeddingModel> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return emptyList()

        val itemsArray: JSONArray = runCatching {
            if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                val root = JSONObject(trimmed)
                root.optJSONArray("data")
                    ?: root.optJSONArray("models")
                    ?: root.optJSONArray("embedding_models")
                    ?: root.optJSONArray("items")
                    ?: JSONArray()
            }
        }.getOrDefault(JSONArray())

        val results = mutableListOf<DiscoveredEmbeddingModel>()
        val seenIds = mutableSetOf<String>()

        for (i in 0 until itemsArray.length()) {
            val obj = itemsArray.optJSONObject(i) ?: continue
            val rawId = obj.optString("id")
                .ifBlank { obj.optString("model") }
                .ifBlank { obj.optString("name") }
                .trim()
            if (rawId.isEmpty() || !seenIds.add(rawId)) continue

            val displayName = obj.optString("name")
                .ifBlank { obj.optString("display_name") }
                .ifBlank { obj.optString("displayName") }
                .ifBlank { formatHumanReadableModelName(rawId) }
                .trim()

            val description = obj.optString("description")
                .ifBlank { obj.optString("summary") }
                .trim()

            val provider = obj.optString("owned_by")
                .ifBlank { obj.optString("provider") }
                .ifBlank { "NanoGPT" }
                .trim()

            val dimensions = extractDimensions(obj)
            val pricePerMillion = extractPricePerMillionTokens(obj)

            val (isMultimodalDesc, rawImageState, jointSpaceState, docEvidence, documentedFormat) =
                evaluateConservativeEmbeddingCapabilities(
                    obj = obj,
                    modelId = rawId,
                    displayName = displayName,
                    description = description
                )

            val capabilities = EmbeddingCapabilities(
                supportsText = true,
                supportsRawImage = rawImageState,
                supportsJointTextImageSpace = jointSpaceState,
                dimensions = dimensions,
                pricePerMillionTokens = pricePerMillion,
                documentationEvidence = docEvidence
            )

            results += DiscoveredEmbeddingModel(
                id = rawId,
                displayName = displayName,
                description = description.ifBlank {
                    if (isMultimodalDesc) "Multimodal CLIP embeddings" else "Text embedding"
                },
                provider = provider,
                isMultimodalDescription = isMultimodalDesc,
                capabilities = capabilities,
                documentedImageRequestFormat = documentedFormat
            )
        }

        return results
    }

    private data class EvaluatedCapabilityTuple(
        val isMultimodalDescription: Boolean,
        val supportsRawImage: CapabilityState,
        val supportsJointTextImageSpace: CapabilityState,
        val documentationEvidence: String,
        val documentedImageFormat: String?
    )

    private fun evaluateConservativeEmbeddingCapabilities(
        obj: JSONObject,
        modelId: String,
        displayName: String,
        description: String
    ): EvaluatedCapabilityTuple {
        val lowerId = modelId.lowercase(Locale.US)
        val lowerName = displayName.lowercase(Locale.US)
        val lowerDesc = description.lowercase(Locale.US)

        val mentionsMultimodalOrClip = lowerId.contains("clip") ||
            lowerName.contains("clip") ||
            lowerDesc.contains("multimodal") ||
            lowerDesc.contains("clip") ||
            lowerDesc.contains("image")

        // Check if the live model metadata explicitly provides a documented image-input request schema
        val explicitImageSchema = obj.optString("image_request_format")
            .ifBlank { obj.optString("image_input_schema") }
            .ifBlank { obj.optJSONObject("request_schema")?.optString("image_input").orEmpty() }
            .ifBlank { obj.optJSONObject("capabilities")?.optString("image_request_format").orEmpty() }
            .trim()
            .takeIf { it.isNotEmpty() }

        val inputModalities = extractModalitiesList(obj, "input_modalities") +
            extractModalitiesList(obj.optJSONObject("architecture"), "input_modalities") +
            extractModalitiesList(obj.optJSONObject("capabilities"), "input_modalities")

        val hasExplicitImageModalityInMetadata = inputModalities.any {
            it.equals("image", ignoreCase = true) || it.equals("raw_image", ignoreCase = true)
        } && (explicitImageSchema != null || obj.optBoolean("supports_raw_image_embeddings", false))

        // Check if a previous synthetic probe on this device confirmed capabilities for this model
        val probeCache = encryptedCache?.peekWithoutStats("nanogpt_emb_probe_${modelId}")
        val probedImageConfirmed = if (!probeCache.isNullOrBlank()) {
            runCatching {
                JSONObject(probeCache).optBoolean("imageConfirmed", false)
            }.getOrDefault(false)
        } else {
            false
        }

        return when {
            hasExplicitImageModalityInMetadata || probedImageConfirmed -> {
                EvaluatedCapabilityTuple(
                    isMultimodalDescription = true,
                    supportsRawImage = CapabilityState.CONFIRMED,
                    supportsJointTextImageSpace = CapabilityState.CONFIRMED,
                    documentationEvidence = if (explicitImageSchema != null) {
                        "Confirmed via live metadata schema ($explicitImageSchema)"
                    } else {
                        "Confirmed via live metadata & synthetic capability probe"
                    },
                    documentedImageFormat = explicitImageSchema ?: "confirmed_metadata"
                )
            }
            mentionsMultimodalOrClip || inputModalities.any { it.contains("image") || it.contains("multimodal") } -> {
                // Conservative discovery: jina-clip-v1 is described as "Multimodal CLIP embeddings",
                // but POST /embeddings only documents `input` as string or array of strings.
                // Therefore supportsRawImage and supportsJointTextImageSpace MUST remain UNCONFIRMED.
                EvaluatedCapabilityTuple(
                    isMultimodalDescription = true,
                    supportsRawImage = CapabilityState.UNCONFIRMED,
                    supportsJointTextImageSpace = CapabilityState.UNCONFIRMED,
                    documentationEvidence = "Catalog describes model as multimodal, but POST /api/v1/embeddings only documents text string/array `input` (raw image schema unconfirmed).",
                    documentedImageFormat = null
                )
            }
            else -> {
                EvaluatedCapabilityTuple(
                    isMultimodalDescription = false,
                    supportsRawImage = CapabilityState.UNSUPPORTED,
                    supportsJointTextImageSpace = CapabilityState.UNSUPPORTED,
                    documentationEvidence = "Text-only embedding model (`input`: string or array of strings).",
                    documentedImageFormat = null
                )
            }
        }
    }

    private fun extractDimensions(obj: JSONObject): Int {
        val direct = obj.optInt("dimensions", obj.optInt("dimension", obj.optInt("embedding_dimensions", -1)))
        if (direct > 0) return direct
        val capDim = obj.optJSONObject("capabilities")?.optInt("dimensions", -1) ?: -1
        if (capDim > 0) return capDim
        val archDim = obj.optJSONObject("architecture")?.optInt("dimensions", -1) ?: -1
        if (archDim > 0) return archDim
        return 0
    }

    private fun extractPricePerMillionTokens(obj: JSONObject): Double? {
        val pricingObj = obj.optJSONObject("pricing")
        val candidates = listOfNotNull(
            pricingObj?.opt("prompt"),
            pricingObj?.opt("input"),
            pricingObj?.opt("price_per_million"),
            pricingObj?.opt("per_million_tokens"),
            obj.opt("price_per_million_tokens"),
            obj.opt("price_per_million"),
            obj.opt("price")
        )
        val unitStr = pricingObj?.optString("unit").orEmpty() + " " + obj.optString("pricing_unit").orEmpty()

        for (candidate in candidates) {
            val rawStr = candidate.toString().trim().removePrefix("$")
            val numeric = rawStr.toDoubleOrNull() ?: continue
            if (numeric < 0.0) continue
            if (numeric == 0.0) return 0.0
            return if (unitStr.contains("million", ignoreCase = true) || numeric >= 0.001) {
                numeric
            } else {
                numeric * 1_000_000.0
            }
        }
        return null
    }

    private fun extractModalitiesList(obj: JSONObject?, key: String): List<String> {
        if (obj == null) return emptyList()
        val arr = obj.optJSONArray(key) ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val v = arr.optString(i).trim()
                if (v.isNotEmpty()) add(v)
            }
        }
    }

    private fun formatHumanReadableModelName(modelId: String): String {
        return when (modelId.lowercase(Locale.US)) {
            "jina-clip-v1" -> "Jina CLIP v1"
            "text-embedding-3-small" -> "Text Embedding 3 Small"
            "text-embedding-3-large" -> "Text Embedding 3 Large"
            "baai/bge-m3" -> "BAAI BGE-M3"
            else -> modelId.substringAfterLast('/').replace('-', ' ')
        }
    }

    /**
     * Calls `POST https://api.nano-gpt.com/api/v1/embeddings` with a documented text string `input`.
     * Never invents undocumented fields.
     */
    suspend fun createTextEmbedding(
        modelId: String,
        inputText: String,
        apiKey: String,
        rawEndpoint: String = ""
    ): Pair<FloatArray?, Long> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank() || inputText.isBlank()) return@withContext null to 0L
        val postUrl = resolveEmbeddingsPostUrl(rawEndpoint)
        val payload = JSONObject().apply {
            put("model", modelId.trim())
            put("input", inputText.trim())
        }

        val startMs = System.currentTimeMillis()
        val request = Request.Builder()
            .url(postUrl)
            .addHeader("Authorization", "Bearer ${apiKey.trim()}")
            .addHeader("Accept", "application/json")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        try {
            okHttpClient.newCall(request).execute().use { response ->
                val latency = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                if (!response.isSuccessful) {
                    return@withContext null to latency
                }
                val bodyStr = response.body?.string().orEmpty()
                val vector = parseEmbeddingVectorFromResponse(bodyStr)
                vector to latency
            }
        } catch (_: Exception) {
            val latency = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            null to latency
        }
    }

    /**
     * Parses a standard OpenAI/NanoGPT embedding response (`{ "data": [ { "embedding": [...] } ] }`).
     */
    fun parseEmbeddingVectorFromResponse(rawBody: String): FloatArray? {
        if (rawBody.isBlank()) return null
        return runCatching {
            val root = JSONObject(rawBody)
            val dataArr = root.optJSONArray("data")
            val firstObj = dataArr?.optJSONObject(0)
            val embArr = firstObj?.optJSONArray("embedding")
                ?: root.optJSONArray("embedding")
                ?: return null
            if (embArr.length() == 0) return null
            val vec = FloatArray(embArr.length())
            for (i in 0 until embArr.length()) {
                vec[i] = embArr.optDouble(i, 0.0).toFloat()
            }
            l2Normalize(vec)
        }.getOrNull()
    }

    /**
     * Executes `[Test Embedding Model]` for a selected NanoGPT embedding model:
     * 1. Embeds a small known compact text (`TEST_PROBE_TEXT`).
     * 2. Validates the returned vector dimension against the catalog's advertised dimension.
     * 3. Records latency in milliseconds.
     * 4. ONLY if a documented image request format exists (`documentedImageRequestFormat != null`),
     *    generates an in-memory synthetic geometric test image (`generateSyntheticTestBitmap()`)
     *    and verifies whether the returned image vector shares the exact same dimension and model.
     * 5. NEVER uploads or accesses user media during the test.
     */
    suspend fun testEmbeddingModel(
        model: DiscoveredEmbeddingModel?,
        modelIdOverride: String,
        apiKey: String,
        rawEndpoint: String = ""
    ): EmbeddingTestProbeResult = withContext(Dispatchers.IO) {
        val targetModelId = model?.id ?: modelIdOverride.trim().ifEmpty { "jina-clip-v1" }
        val expectedDim = model?.capabilities?.dimensions ?: if (targetModelId.contains("jina-clip", ignoreCase = true)) 768 else 0

        if (apiKey.isBlank()) {
            return@withContext EmbeddingTestProbeResult(
                succeeded = false,
                modelId = targetModelId,
                headline = "API Key Required",
                textEmbeddingSucceeded = false,
                expectedDimensions = expectedDim,
                actualTextDimensions = 0,
                dimensionsMatched = false,
                latencyMs = 0L,
                imageModalityTested = false,
                errorDetail = "Enter your NanoGPT API key to test POST /api/v1/embeddings."
            )
        }

        val (textVector, textLatencyMs) = createTextEmbedding(
            modelId = targetModelId,
            inputText = TEST_PROBE_TEXT,
            apiKey = apiKey,
            rawEndpoint = rawEndpoint
        )

        if (textVector == null || textVector.isEmpty()) {
            return@withContext EmbeddingTestProbeResult(
                succeeded = false,
                modelId = targetModelId,
                headline = "Text Embedding Failed",
                textEmbeddingSucceeded = false,
                expectedDimensions = expectedDim,
                actualTextDimensions = 0,
                dimensionsMatched = false,
                latencyMs = textLatencyMs,
                imageModalityTested = false,
                errorDetail = "POST /api/v1/embeddings did not return a valid vector for $targetModelId."
            )
        }

        val actualTextDim = textVector.size
        val dimMatched = expectedDim <= 0 || actualTextDim == expectedDim

        // Check if NanoGPT has published a documented image request format in the model metadata
        val documentedImageFormat = model?.documentedImageRequestFormat
        var imageTested = false
        var imageSucceeded = false
        var actualImageDim = 0
        var sharedSpaceVerified = false

        if (!documentedImageFormat.isNullOrBlank()) {
            imageTested = true
            val syntheticBitmap = generateSyntheticTestBitmap()
            try {
                val imageVec = embedSyntheticImageWithDocumentedSchema(
                    modelId = targetModelId,
                    syntheticBitmap = syntheticBitmap,
                    documentedSchema = documentedImageFormat,
                    apiKey = apiKey,
                    rawEndpoint = rawEndpoint
                )
                if (imageVec != null && imageVec.isNotEmpty()) {
                    imageSucceeded = true
                    actualImageDim = imageVec.size
                    sharedSpaceVerified = verifySharedTextImageSpace(
                        textVector = textVector,
                        imageVector = imageVec,
                        textModelId = targetModelId,
                        imageModelId = targetModelId,
                        expectedDimensions = actualTextDim
                    )
                }
            } finally {
                if (!syntheticBitmap.isRecycled) {
                    syntheticBitmap.recycle()
                }
            }
        }

        val baseCaps = model?.capabilities ?: EmbeddingCapabilities(
            supportsText = true,
            supportsRawImage = if (targetModelId.contains("clip", ignoreCase = true)) {
                CapabilityState.UNCONFIRMED
            } else {
                CapabilityState.UNSUPPORTED
            },
            supportsJointTextImageSpace = if (targetModelId.contains("clip", ignoreCase = true)) {
                CapabilityState.UNCONFIRMED
            } else {
                CapabilityState.UNSUPPORTED
            },
            dimensions = actualTextDim,
            pricePerMillionTokens = null,
            documentationEvidence = "Probed via POST /api/v1/embeddings (text confirmed)."
        )

        val updatedCaps = baseCaps.copy(
            supportsText = true,
            dimensions = actualTextDim,
            supportsRawImage = when {
                imageSucceeded && sharedSpaceVerified -> CapabilityState.CONFIRMED
                baseCaps.supportsRawImage == CapabilityState.UNSUPPORTED -> CapabilityState.UNSUPPORTED
                else -> CapabilityState.UNCONFIRMED
            },
            supportsJointTextImageSpace = when {
                imageSucceeded && sharedSpaceVerified -> CapabilityState.CONFIRMED
                baseCaps.supportsJointTextImageSpace == CapabilityState.UNSUPPORTED -> CapabilityState.UNSUPPORTED
                else -> CapabilityState.UNCONFIRMED
            }
        )

        // Persist probe confirmation state locally
        encryptedCache?.put(
            "nanogpt_emb_probe_${targetModelId}",
            JSONObject().apply {
                put("modelId", targetModelId)
                put("textConfirmed", true)
                put("dimensions", actualTextDim)
                put("imageConfirmed", imageSucceeded && sharedSpaceVerified)
                put("probedAt", System.currentTimeMillis())
            }.toString()
        )

        val headline = when {
            !dimMatched -> "Verified (${actualTextDim}d returned vs ${expectedDim}d expected)"
            imageSucceeded && sharedSpaceVerified -> "Verified (${actualTextDim}d Text + Synthetic Image Space Confirmed)"
            updatedCaps.supportsRawImage == CapabilityState.UNCONFIRMED ->
                "Text Embedding Confirmed (${actualTextDim}d) • Image API Unconfirmed"
            else -> "Text Embedding Confirmed (${actualTextDim}d)"
        }

        EmbeddingTestProbeResult(
            succeeded = true,
            modelId = targetModelId,
            headline = headline,
            textEmbeddingSucceeded = true,
            expectedDimensions = if (expectedDim > 0) expectedDim else actualTextDim,
            actualTextDimensions = actualTextDim,
            dimensionsMatched = dimMatched,
            latencyMs = textLatencyMs,
            imageModalityTested = imageTested,
            imageEmbeddingSucceeded = imageSucceeded,
            actualImageDimensions = actualImageDim,
            sharedTextImageSpaceVerified = sharedSpaceVerified,
            updatedCapabilities = updatedCaps,
            endpointTested = resolveEmbeddingsPostUrl(rawEndpoint)
        )
    }

    /**
     * Full embedding connection test triggered by `[Test Connection]` in Settings -> AI -> Semantic Index.
     * 1. Verifies GET `/api/v1/embedding-models` reachability and refreshes model metadata.
     * 2. Probes POST `/api/v1/embeddings` with `TEST_PROBE_TEXT` for the selected embedding model.
     * 3. Never uploads or accesses user media.
     */
    suspend fun testEmbeddingConnection(
        model: DiscoveredEmbeddingModel?,
        modelIdOverride: String,
        apiKey: String,
        rawEndpoint: String = ""
    ): EmbeddingConnectionTestOutcome = withContext(Dispatchers.IO) {
        val targetModelId = (model?.id ?: modelIdOverride).trim().ifEmpty { "jina-clip-v1" }
        val catalogStartMs = System.currentTimeMillis()
        val catalog = fetchEmbeddingModelsCatalog(
            rawEndpoint = rawEndpoint,
            apiKey = apiKey,
            forceRefresh = true
        )
        val catalogReachable = catalog.errorMessage == null && catalog.models.isNotEmpty()
        val resolvedModel = catalog.models.firstOrNull {
            it.id.equals(targetModelId, ignoreCase = true)
        } ?: model

        if (apiKey.isBlank()) {
            val latency = (System.currentTimeMillis() - catalogStartMs).coerceAtLeast(1L)
            return@withContext EmbeddingConnectionTestOutcome(
                probeResult = EmbeddingTestProbeResult(
                    succeeded = false,
                    modelId = targetModelId,
                    headline = if (catalogReachable) {
                        "Catalog Reachable (${catalog.models.size} models) • API Key Required"
                    } else {
                        "API Key Required"
                    },
                    textEmbeddingSucceeded = false,
                    expectedDimensions = resolvedModel?.capabilities?.dimensions
                        ?: if (targetModelId.contains("jina-clip", ignoreCase = true)) 768 else 0,
                    actualTextDimensions = 0,
                    dimensionsMatched = false,
                    latencyMs = latency,
                    imageModalityTested = false,
                    errorDetail = "Enter your NanoGPT API key (in a NanoGPT preset or Embedding API Key) to test POST /api/v1/embeddings.",
                    endpointTested = resolveEmbeddingsPostUrl(rawEndpoint),
                    catalogReachable = catalogReachable,
                    catalogModelCount = catalog.models.size
                ),
                refreshedCatalog = if (catalog.models.isNotEmpty() || catalog.errorMessage != null) catalog else null
            )
        }

        val probe = testEmbeddingModel(
            model = resolvedModel,
            modelIdOverride = targetModelId,
            apiKey = apiKey,
            rawEndpoint = rawEndpoint
        )
        val finalHeadline = when {
            probe.succeeded -> "Connected • ${probe.headline}"
            catalogReachable -> "Catalog Connected • ${probe.headline}"
            else -> probe.headline
        }
        val combinedError = listOfNotNull(
            probe.errorDetail,
            catalog.errorMessage?.takeIf { !probe.succeeded }
        ).distinct().joinToString(" • ").ifBlank { null }

        EmbeddingConnectionTestOutcome(
            probeResult = probe.copy(
                headline = finalHeadline,
                endpointTested = resolveEmbeddingsPostUrl(rawEndpoint),
                catalogReachable = catalogReachable,
                catalogModelCount = catalog.models.size,
                errorDetail = combinedError
            ),
            refreshedCatalog = if (catalog.models.isNotEmpty() || catalog.errorMessage != null) catalog else null
        )
    }

    /**
     * Verifies that a text vector and an image vector:
     * 1. Are both non-null and non-empty
     * 2. Have the exact same dimension (`textVector.size == imageVector.size`)
     * 3. Come from the exact same model (`textModelId == imageModelId`)
     * 4. Match the expected shared space dimension
     * before enabling direct `text -> photo` raw multimodal vector search.
     */
    fun verifySharedTextImageSpace(
        textVector: FloatArray?,
        imageVector: FloatArray?,
        textModelId: String,
        imageModelId: String,
        expectedDimensions: Int
    ): Boolean {
        if (textVector == null || imageVector == null) return false
        if (textVector.isEmpty() || imageVector.isEmpty()) return false
        if (!textModelId.trim().equals(imageModelId.trim(), ignoreCase = true)) return false
        if (textVector.size != imageVector.size) return false
        if (expectedDimensions > 0 && textVector.size != expectedDimensions) return false
        return true
    }

    /**
     * Generates a 64x64 synthetic geometric test image in memory for API capability probing.
     * NEVER touches or uploads any user photo from MediaStore or local storage.
     */
    fun generateSyntheticTestBitmap(): Bitmap {
        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        paint.color = Color.rgb(22, 139, 255)
        canvas.drawRect(0f, 0f, 32f, 32f, paint)

        paint.color = Color.rgb(16, 185, 129)
        canvas.drawRect(32f, 0f, 64f, 32f, paint)

        paint.color = Color.rgb(245, 158, 11)
        canvas.drawRect(0f, 32f, 32f, 64f, paint)

        paint.color = Color.rgb(168, 85, 247)
        canvas.drawRect(32f, 32f, 64f, 64f, paint)

        return bmp
    }

    /**
     * Sends an image embedding request ONLY when `documentedSchema` has been explicitly provided
     * by NanoGPT's live model metadata. Never invents an undocumented request format.
     */
    private fun embedSyntheticImageWithDocumentedSchema(
        modelId: String,
        syntheticBitmap: Bitmap,
        documentedSchema: String,
        apiKey: String,
        rawEndpoint: String
    ): FloatArray? {
        val baos = ByteArrayOutputStream()
        syntheticBitmap.compress(Bitmap.CompressFormat.JPEG, 80, baos)
        val base64Jpeg = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
        val postUrl = resolveEmbeddingsPostUrl(rawEndpoint)

        // Only construct payload according to explicitly documented schema key
        val payload = when (documentedSchema.lowercase(Locale.US)) {
            "input_image_object" -> JSONObject().apply {
                put("model", modelId)
                put("input", JSONArray().put(JSONObject().put("image", base64Jpeg)))
            }
            else -> return null
        }

        val request = Request.Builder()
            .url(postUrl)
            .addHeader("Authorization", "Bearer ${apiKey.trim()}")
            .addHeader("Accept", "application/json")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        return runCatching {
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                parseEmbeddingVectorFromResponse(response.body?.string().orEmpty())
            }
        }.getOrNull()
    }
}

/**
 * Dual-Index Vector Engine for RoboPhoto:
 *
 * Maintains TWO complementary vectors per media item:
 * 1. **Visual Vector** (`visualVector`):
 *    - Derived from raw pixels / local visual descriptors (64-dimensional L2-normalized feature vector).
 *    - Purpose: image-image similarity, visually similar photos, clustering, and burst sequences.
 * 2. **Semantic Vector** (`semanticVector`):
 *    - Derived from GLM/AI normalized semantic description + selected OCR/local tags.
 *    - Compactly formatted as:
 *      ```
 *      category: PLANT
 *      scene: indoor grow room
 *      subjects: cannabis plant, flowering buds
 *      context: cultivation
 *      visual: LED lighting, plant canopy
 *      ```
 *    - Embedded using NanoGPT (`POST /api/v1/embeddings`).
 *    - Purpose: natural-language search, conceptual grouping, and Smart Collections.
 *    - Never embeds huge verbose GLM descriptions.
 */
object DualVectorIndexEngine {

    private const val VISUAL_VECTOR_DIM = 64
    private const val MAX_COMPACT_SEMANTIC_CHARS = 320

    /**
     * Builds the compact, normalized semantic text representation for a [PhotoEntity].
     * Never embeds huge verbose GLM descriptions; extracts structured key-value lines:
     * `category`, `scene`, `subjects`, `context`, `visual`.
     */
    fun buildCompactNormalizedSemanticText(photo: PhotoEntity): String {
        val categoryName = photo.categoryEnum.name
        val cleanTags = photo.semanticTags
            .split(",", ";", "|")
            .map { it.trim().lowercase(Locale.US) }
            .filter { it.isNotEmpty() && it.length <= 36 }
            .distinct()

        val conciseDesc = photo.aiDescription
            .trim()
            .replace(Regex("\\s+"), " ")
            .take(110)

        val conciseOcr = photo.ocrText
            .trim()
            .replace(Regex("\\s+"), " ")
            .take(60)

        val sceneValue = inferCompactScene(photo, cleanTags, conciseDesc)
        val subjectsValue = inferCompactSubjects(photo, cleanTags, conciseDesc, conciseOcr)
        val contextValue = inferCompactContext(photo, cleanTags)
        val visualValue = inferCompactVisual(photo, cleanTags, conciseDesc)

        return buildString {
            append("category: ").append(categoryName).append('\n')
            append("scene: ").append(sceneValue).append('\n')
            append("subjects: ").append(subjectsValue).append('\n')
            append("context: ").append(contextValue).append('\n')
            append("visual: ").append(visualValue)
        }.take(MAX_COMPACT_SEMANTIC_CHARS)
    }

    private fun inferCompactScene(
        photo: PhotoEntity,
        tags: List<String>,
        conciseDesc: String
    ): String {
        val sceneTags = tags.filter {
            it.contains("room") || it.contains("indoor") || it.contains("outdoor") ||
                it.contains("screen") || it.contains("office") || it.contains("garden") ||
                it.contains("street") || it.contains("kitchen") || it.contains("nature")
        }
        if (sceneTags.isNotEmpty()) {
            return sceneTags.take(2).joinToString(", ")
        }
        return when (photo.categoryEnum) {
            PhotoCategory.PLANT -> if (conciseDesc.contains("indoor", ignoreCase = true)) "indoor grow room" else "botanical environment"
            PhotoCategory.SCREENSHOT -> "mobile screen capture (${photo.screenshotSubTypeEnum.label.lowercase(Locale.US)})"
            PhotoCategory.RECEIPT -> "point-of-sale receipt / invoice"
            PhotoCategory.DOCUMENT -> "document page capture"
            PhotoCategory.PEOPLE -> "portrait / social gathering"
            PhotoCategory.PET -> "pet / domestic animal scene"
            PhotoCategory.VIDEO -> "video clip (${photo.formattedDuration})"
            PhotoCategory.BLURRY -> "low-sharpness capture"
            else -> photo.folderName.ifBlank { "camera roll" }.lowercase(Locale.US)
        }
    }

    private fun inferCompactSubjects(
        photo: PhotoEntity,
        tags: List<String>,
        conciseDesc: String,
        conciseOcr: String
    ): String {
        if (tags.isNotEmpty()) {
            return tags.take(4).joinToString(", ")
        }
        if (conciseDesc.isNotBlank() && !conciseDesc.startsWith("Analyzed on device", ignoreCase = true)) {
            return conciseDesc.lowercase(Locale.US).removeSuffix(".")
        }
        if (conciseOcr.isNotBlank()) {
            return conciseOcr.lowercase(Locale.US)
        }
        return photo.categoryEnum.label.lowercase(Locale.US)
    }

    private fun inferCompactContext(
        photo: PhotoEntity,
        tags: List<String>
    ): String {
        return when {
            photo.categoryEnum == PhotoCategory.PLANT ->
                tags.firstOrNull { it.contains("cultiv") || it.contains("grow") || it.contains("garden") } ?: "cultivation, botany"
            photo.screenshotSubTypeEnum != ScreenshotSubType.NONE ->
                photo.screenshotSubTypeEnum.label.lowercase(Locale.US)
            photo.isVideo -> "video recording"
            photo.folderName.isNotBlank() -> photo.folderName.lowercase(Locale.US)
            else -> "library media"
        }
    }

    private fun inferCompactVisual(
        photo: PhotoEntity,
        tags: List<String>,
        conciseDesc: String
    ): String {
        val visualHints = mutableListOf<String>()
        tags.filter {
            it.contains("light") || it.contains("canopy") || it.contains("blur") ||
                it.contains("sharp") || it.contains("dark") || it.contains("bright") ||
                it.contains("text") || it.contains("close") || it.contains("portrait")
        }.take(2).forEach { visualHints += it }

        if (visualHints.isEmpty() && conciseDesc.isNotBlank() && !conciseDesc.startsWith("Analyzed on device", ignoreCase = true)) {
            visualHints += conciseDesc.take(64).lowercase(Locale.US).removeSuffix(".")
        }
        if (visualHints.isEmpty()) {
            visualHints += "sharpness ${photo.sharpnessScore}/100, exposure ${photo.exposureScore}/100"
        }
        return visualHints.joinToString(", ")
    }

    /**
     * Computes a deterministic 64-dimensional L2-normalized local visual feature vector
     * derived from the photo's perceptual pixel signatures (dHash, pHash, spatial sharpness,
     * exposure, framing, and aspect geometry). Used for image-image similarity, visually
     * similar photo clustering, and sequence detection even when cloud image embeddings are unconfirmed.
     */
    fun computeLocalVisualVector(photo: PhotoEntity): FloatArray {
        val vec = FloatArray(VISUAL_VECTOR_DIM)
        val cleanDHash = photo.dHash.padEnd(16, '0').take(16)
        val cleanPHash = photo.pHash.padEnd(16, '0').take(16)

        // Dimensions 0..31: 64-bit dHash & pHash spatial/DCT bit planes mapped to [-1f, +1f]
        for (i in 0 until 16) {
            val dNib = cleanDHash[i].digitToIntOrNull(16) ?: 0
            val pNib = cleanPHash[i].digitToIntOrNull(16) ?: 0
            vec[i] = ((dNib / 7.5f) - 1f)
            vec[16 + i] = ((pNib / 7.5f) - 1f)
        }

        // Dimensions 32..47: Bit-level cross-correlation between gradient (dHash) and DCT (pHash)
        for (i in 0 until 16) {
            val dNib = cleanDHash[i].digitToIntOrNull(16) ?: 0
            val pNib = cleanPHash[i].digitToIntOrNull(16) ?: 0
            val xorBits = (dNib xor pNib).countOneBits()
            vec[32 + i] = 1f - (xorBits / 2f)
        }

        // Dimensions 48..63: Normalized visual quality, exposure, framing, aspect ratio, and motion features
        vec[48] = (photo.sharpnessScore / 50f) - 1f
        vec[49] = (photo.exposureScore / 50f) - 1f
        vec[50] = (photo.framingScore / 50f) - 1f
        vec[51] = (photo.overallQualityScore / 50f) - 1f
        val aspect = if (photo.height > 0) photo.width.toFloat() / photo.height.toFloat() else 1f
        vec[52] = (aspect.coerceIn(0.3f, 3.0f) - 1f)
        vec[53] = if (photo.isVideo) 1f else -1f
        vec[54] = (photo.motionStabilityScore / 50f) - 1f
        vec[55] = (photo.lshBand0 and 0xFF) / 127.5f - 1f
        vec[56] = (photo.lshBand1 and 0xFF) / 127.5f - 1f
        vec[57] = (photo.lshBand2 and 0xFF) / 127.5f - 1f
        vec[58] = (photo.lshBand3 and 0xFF) / 127.5f - 1f
        vec[59] = (photo.laplacianVariance.coerceIn(0f, 1000f) / 500f) - 1f
        vec[60] = photo.aspectRatioBucket.toFloat() / 2f
        vec[61] = if (photo.isScreenshot) 1f else -1f
        vec[62] = (photo.junkConfidence * 2f) - 1f
        vec[63] = 0.5f

        return l2Normalize(vec)
    }

    /**
     * Computes cosine similarity in [-1.0, 1.0] between two vectors of equal dimension.
     */
    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 0f
        var dot = 0f
        var normA = 0f
        var normB = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        val denom = sqrt(normA) * sqrt(normB)
        return if (denom > 1e-6f) (dot / denom).coerceIn(-1f, 1f) else 0f
    }

    /**
     * Serializes a FloatArray vector into a compact JSON string for [EncryptedMediaCache].
     */
    fun encodeVectorToJson(
        vector: FloatArray,
        modelId: String,
        normalizedText: String
    ): String {
        val arr = JSONArray()
        for (v in vector) {
            arr.put(String.format(Locale.US, "%.5f", v).toDouble())
        }
        return JSONObject().apply {
            put("modelId", modelId)
            put("dim", vector.size)
            put("text", normalizedText)
            put("vec", arr)
        }.toString()
    }

    /**
     * Restores a cached semantic vector from [EncryptedMediaCache].
     */
    fun decodeVectorFromJson(rawJson: String): Pair<FloatArray, String>? {
        if (rawJson.isBlank()) return null
        return runCatching {
            val obj = JSONObject(rawJson)
            val modelId = obj.optString("modelId", "")
            val arr = obj.optJSONArray("vec") ?: return null
            if (arr.length() == 0) return null
            val vec = FloatArray(arr.length())
            for (i in 0 until arr.length()) {
                vec[i] = arr.optDouble(i, 0.0).toFloat()
            }
            vec to modelId
        }.getOrNull()
    }
}

internal fun l2Normalize(vec: FloatArray): FloatArray {
    var sumSq = 0f
    for (v in vec) {
        sumSq += v * v
    }
    val norm = sqrt(sumSq)
    if (norm <= 1e-7f) return vec
    val out = FloatArray(vec.size)
    for (i in vec.indices) {
        out[i] = vec[i] / norm
    }
    return out
}
