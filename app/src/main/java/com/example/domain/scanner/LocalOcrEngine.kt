package com.example.domain.scanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.example.data.local.OcrStatus
import com.example.data.local.PhotoCategory
import com.example.data.local.PhotoEntity
import com.example.data.local.ScreenshotSubType
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Result of running on-device OCR & semantic text classification on a media item.
 */
data class LocalOcrAnalysisResult(
    val status: OcrStatus,
    val recognizedText: String,
    val analyzedAtEpochMs: Long,
    val engineVersion: String,
    val refinedCategory: PhotoCategory?,
    val refinedScreenshotSubType: ScreenshotSubType?,
    val isImportantProtected: Boolean,
    val refinedJunkConfidence: Float?,
    val refinedJunkReason: String?
)

/**
 * Pluggable text extractor interface so production runs real Google ML Kit Text Recognition
 * on-device while unit/Robolectric tests can also inject deterministic OCR results or test
 * failure/no-text paths cleanly.
 */
fun interface OnDeviceTextExtractor {
    suspend fun recognizeText(bitmap: Bitmap): Result<String>
}

/**
 * Production Google ML Kit Text Recognition (Latin v16) implementation.
 */
class MlKitOnDeviceTextExtractor : OnDeviceTextExtractor {
    override suspend fun recognizeText(bitmap: Bitmap): Result<String> = withContext(Dispatchers.Default) {
        runCatching {
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            try {
                val inputImage = InputImage.fromBitmap(bitmap, 0)
                val recognized = withTimeoutOrNull(4_500L) {
                    suspendCancellableCoroutine<String?> { cont ->
                        val task = recognizer.process(inputImage)
                        task.addOnSuccessListener { visionText ->
                            if (cont.isActive) {
                                cont.resume(visionText?.text.orEmpty().trim())
                            }
                        }
                        task.addOnFailureListener { err ->
                            if (cont.isActive) {
                                cont.resume(null)
                            }
                        }
                    }
                } ?: throw IllegalStateException("ML Kit OCR timed out or unavailable in current runtime")
                recognized
            } finally {
                runCatching { recognizer.close() }
            }
        }
    }
}

/**
 * Section G: Real On-Device Local OCR Engine.
 * - Primarily runs for screenshots, receipts, documents, confirmation pages, and serial/model labels.
 * - Does not waste CPU/battery running OCR on ordinary camera photos or videos during initial scan.
 * - Persists `ocrText`, `ocrAnalyzedAt`, `ocrEngineVersion`, and `ocrStatus` (`NOT_NEEDED`, `PENDING`, `SUCCESS`, `NO_TEXT_FOUND`, `FAILED`).
 * - Never claims "OCR verified" unless OCR genuinely executed (`SUCCESS` or `NO_TEXT_FOUND`).
 */
class LocalOcrEngine(
    private val textExtractor: OnDeviceTextExtractor = MlKitOnDeviceTextExtractor()
) {
    companion object {
        const val ENGINE_VERSION_MLKIT = "mlkit_latin_v16"

        /**
         * Determines whether a media item should be queued for local OCR during scanning.
         * OCR primarily targets:
         * - screenshots
         * - receipts
         * - documents
         * - confirmation pages
         * - serial/model labels
         * Ordinary camera photos and videos return false (`OcrStatus.NOT_NEEDED`).
         */
        fun shouldRunOcrForItem(
            isVideo: Boolean,
            title: String,
            folderName: String,
            category: PhotoCategory,
            width: Int,
            height: Int
        ): Boolean {
            if (isVideo) return false
            if (category in setOf(PhotoCategory.SCREENSHOT, PhotoCategory.RECEIPT, PhotoCategory.DOCUMENT)) {
                return true
            }
            val lower = "${title.lowercase(Locale.US)} ${folderName.lowercase(Locale.US)}"
            val ocrTargetTokens = listOf(
                "screenshot", "screen_shot", "screencap", "receipt", "invoice",
                "order", "confirm", "booking", "ticket", "boarding", "serial",
                "model", "imei", "label", "barcode", "wifi", "password", "otp",
                "code", "verification", "doc", "scan", "note", "whiteboard", "map", "address"
            )
            if (ocrTargetTokens.any { lower.contains(it) }) {
                return true
            }
            // Portrait phone-screen aspect ratio images in Downloads/Pictures that look like captures
            val minDim = minOf(width, height).coerceAtLeast(1)
            val maxDim = maxOf(width, height).coerceAtLeast(1)
            val ratio = maxDim.toFloat() / minDim.toFloat()
            if (category == PhotoCategory.DOWNLOAD && ratio in 1.75f..2.35f) {
                return true
            }
            return false
        }

        fun shouldRunOcrForPhoto(photo: PhotoEntity): Boolean {
            return shouldRunOcrForItem(
                isVideo = photo.isVideo,
                title = photo.title,
                folderName = photo.folderName,
                category = photo.categoryEnum,
                width = photo.width,
                height = photo.height
            )
        }

        /**
         * Classifies recognized OCR text (plus filename/folder context) into the 12 Screenshot Inbox categories:
         * - Temporary (`OLD_UI_CAPTURE`)
         * - Receipt / Invoice (`RECEIPT_INVOICE`)
         * - Order Confirmation (`CONFIRMATION_NUMBER`)
         * - Conversation (`IMPORTANT_CONVERSATION`)
         * - Map / Address (`ADDRESS_MAP`)
         * - OTP / Verification (`TEMPORARY_OTP`)
         * - Credential / WiFi (`PASSWORD_WIFI`)
         * - Serial / Hardware Label (`SERIAL_MODEL_TAG`)
         * - Product (`PRODUCT_SHOPPING`)
         * - Reference (`REFERENCE_DOCUMENT`)
         * - Meme / Social (`MEME_REPOST`)
         * - Unknown (`NONE`)
         */
        fun classifyOcrText(
            rawOcrText: String,
            title: String = "",
            folderName: String = "",
            currentCategory: PhotoCategory = PhotoCategory.SCREENSHOT
        ): ScreenshotSubType {
            val textLower = rawOcrText.lowercase(Locale.US)
            val combined = "$textLower ${title.lowercase(Locale.US)} ${folderName.lowercase(Locale.US)}"

            if (rawOcrText.isBlank() && !combined.contains("screenshot")) {
                return ScreenshotSubType.NONE
            }

            // 1. Credential / WiFi / Recovery Key
            if (
                combined.contains("password") ||
                combined.contains("passcode") ||
                combined.contains("wpa2") ||
                combined.contains("wifi") ||
                combined.contains("wi-fi") ||
                combined.contains("recovery key") ||
                combined.contains("backup code") ||
                combined.contains("secret key") ||
                combined.contains("ssid")
            ) {
                return ScreenshotSubType.PASSWORD_WIFI
            }

            // 2. OTP / Verification Code
            val hasSixDigitCode = Regex("""\b\d{4,8}\b""").containsMatchIn(textLower) &&
                (textLower.contains("code") || textLower.contains("verify") || textLower.contains("otp") ||
                    textLower.contains("expires") || textLower.contains("security code") || textLower.contains("2fa"))
            if (
                hasSixDigitCode ||
                combined.contains("verification code") ||
                combined.contains("one-time") ||
                combined.contains("otp")
            ) {
                return ScreenshotSubType.TEMPORARY_OTP
            }

            // 3. Receipt / Invoice
            val hasCurrencyAmount = Regex("""(\$\d+|\d+\.\d{2}|usd|eur|gbp|subtotal|total\s*[:$])""").containsMatchIn(textLower)
            if (
                combined.contains("receipt") ||
                combined.contains("invoice") ||
                (hasCurrencyAmount && (textLower.contains("subtotal") || textLower.contains("tax") || textLower.contains("paid") || textLower.contains("payment")))
            ) {
                return ScreenshotSubType.RECEIPT_INVOICE
            }

            // 4. Order Confirmation / Booking / Boarding
            if (
                combined.contains("order #") ||
                combined.contains("order number") ||
                combined.contains("confirmation") ||
                combined.contains("booking") ||
                combined.contains("itinerary") ||
                combined.contains("boarding pass") ||
                combined.contains("tracking number") ||
                combined.contains("reservation")
            ) {
                return ScreenshotSubType.CONFIRMATION_NUMBER
            }

            // 5. Serial / Hardware Label
            if (
                combined.contains("serial") ||
                combined.contains("s/n") ||
                combined.contains("model no") ||
                combined.contains("model:") ||
                combined.contains("imei") ||
                combined.contains("mac address") ||
                combined.contains("part no") ||
                combined.contains("fcc id")
            ) {
                return ScreenshotSubType.SERIAL_MODEL_TAG
            }

            // 6. Map / Address / Directions
            if (
                combined.contains("directions") ||
                combined.contains("route") ||
                combined.contains("miles away") ||
                combined.contains("min drive") ||
                combined.contains("street") ||
                combined.contains("avenue") ||
                combined.contains("blvd") ||
                combined.contains("google maps") ||
                combined.contains("navigate") ||
                combined.contains("address")
            ) {
                return ScreenshotSubType.ADDRESS_MAP
            }

            // 7. Conversation / Chat / Messages
            if (
                combined.contains("delivered") ||
                combined.contains("read ") ||
                combined.contains("imessage") ||
                combined.contains("whatsapp") ||
                combined.contains("telegram") ||
                combined.contains("signal") ||
                combined.contains("typed a message") ||
                combined.contains("reply") ||
                combined.contains("chat") ||
                combined.contains("conversation")
            ) {
                return ScreenshotSubType.IMPORTANT_CONVERSATION
            }

            // 8. Product / Shopping
            if (
                combined.contains("add to cart") ||
                combined.contains("buy now") ||
                combined.contains("in stock") ||
                combined.contains("out of stock") ||
                combined.contains("free shipping") ||
                combined.contains("reviews") ||
                combined.contains("product") ||
                combined.contains("wishlist")
            ) {
                return ScreenshotSubType.PRODUCT_SHOPPING
            }

            // 9. Meme / Social
            if (
                combined.contains("retweet") ||
                combined.contains("likes") ||
                combined.contains("comments") ||
                combined.contains("upvote") ||
                combined.contains("reddit") ||
                combined.contains("instagram") ||
                combined.contains("tiktok") ||
                combined.contains("meme") ||
                currentCategory == PhotoCategory.MEME
            ) {
                return ScreenshotSubType.MEME_REPOST
            }

            // 10. Reference / Document / Notes
            if (
                rawOcrText.length >= 120 ||
                combined.contains("chapter") ||
                combined.contains("summary") ||
                combined.contains("notes") ||
                combined.contains("reference") ||
                combined.contains("article") ||
                combined.contains("instructions") ||
                currentCategory == PhotoCategory.DOCUMENT
            ) {
                return ScreenshotSubType.REFERENCE_DOCUMENT
            }

            // 11. Temporary UI capture (when OCR succeeded with short UI text or battery/clock header)
            if (rawOcrText.isNotBlank()) {
                return ScreenshotSubType.OLD_UI_CAPTURE
            }

            return if (currentCategory == PhotoCategory.SCREENSHOT) {
                ScreenshotSubType.OLD_UI_CAPTURE
            } else {
                ScreenshotSubType.NONE
            }
        }
    }

    /**
     * Runs on-device OCR on [bitmap] for an eligible [photo] (or when [force] is true).
     */
    suspend fun analyzeBitmapForPhoto(
        photo: PhotoEntity,
        bitmap: Bitmap?,
        force: Boolean = false
    ): LocalOcrAnalysisResult {
        val now = System.currentTimeMillis()
        if (!force && !shouldRunOcrForPhoto(photo)) {
            return LocalOcrAnalysisResult(
                status = OcrStatus.NOT_NEEDED,
                recognizedText = "",
                analyzedAtEpochMs = 0L,
                engineVersion = "",
                refinedCategory = null,
                refinedScreenshotSubType = null,
                isImportantProtected = photo.sentimentalProtected,
                refinedJunkConfidence = null,
                refinedJunkReason = null
            )
        }

        if (bitmap == null || bitmap.isRecycled) {
            return LocalOcrAnalysisResult(
                status = OcrStatus.FAILED,
                recognizedText = "",
                analyzedAtEpochMs = now,
                engineVersion = ENGINE_VERSION_MLKIT,
                refinedCategory = null,
                refinedScreenshotSubType = null,
                isImportantProtected = photo.sentimentalProtected,
                refinedJunkConfidence = null,
                refinedJunkReason = null
            )
        }

        val extractionResult = textExtractor.recognizeText(bitmap)
        return extractionResult.fold(
            onSuccess = { rawText ->
                val cleanedText = rawText
                    .replace(Regex("""\s+"""), " ")
                    .trim()
                    .take(1200)
                val status = if (cleanedText.isNotEmpty()) {
                    OcrStatus.SUCCESS
                } else {
                    OcrStatus.NO_TEXT_FOUND
                }
                buildRefinedResultFromText(
                    photo = photo,
                    cleanedText = cleanedText,
                    status = status,
                    analyzedAt = now
                )
            },
            onFailure = {
                LocalOcrAnalysisResult(
                    status = OcrStatus.FAILED,
                    recognizedText = "",
                    analyzedAtEpochMs = now,
                    engineVersion = ENGINE_VERSION_MLKIT,
                    refinedCategory = null,
                    refinedScreenshotSubType = null,
                    isImportantProtected = photo.sentimentalProtected,
                    refinedJunkConfidence = null,
                    refinedJunkReason = null
                )
            }
        )
    }

    /**
     * Decodes a bounded bitmap (max 1024px) from [photo.uriString] and executes local OCR.
     */
    suspend fun analyzePhotoUri(
        context: Context,
        photo: PhotoEntity,
        force: Boolean = false
    ): LocalOcrAnalysisResult = withContext(Dispatchers.IO) {
        if (!force && !shouldRunOcrForPhoto(photo)) {
            return@withContext LocalOcrAnalysisResult(
                status = OcrStatus.NOT_NEEDED,
                recognizedText = "",
                analyzedAtEpochMs = 0L,
                engineVersion = "",
                refinedCategory = null,
                refinedScreenshotSubType = null,
                isImportantProtected = photo.sentimentalProtected,
                refinedJunkConfidence = null,
                refinedJunkReason = null
            )
        }

        val decoded = decodeBoundedBitmapForOcr(context, Uri.parse(photo.uriString), maxDimensionPx = 1024)
        try {
            analyzeBitmapForPhoto(photo = photo, bitmap = decoded, force = force)
        } finally {
            if (decoded != null && !decoded.isRecycled) {
                runCatching { decoded.recycle() }
            }
        }
    }

    fun applyResultToPhoto(photo: PhotoEntity, result: LocalOcrAnalysisResult): PhotoEntity {
        val newCategory = result.refinedCategory?.name ?: photo.category
        val newSubType = result.refinedScreenshotSubType?.name ?: photo.screenshotSubType
        val newJunkConf = result.refinedJunkConfidence ?: photo.junkConfidence
        val newJunkReason = result.refinedJunkReason ?: photo.junkReason
        return photo.copy(
            ocrText = if (result.status == OcrStatus.SUCCESS) result.recognizedText else photo.ocrText,
            ocrAnalyzedAt = result.analyzedAtEpochMs,
            ocrEngineVersion = result.engineVersion,
            ocrStatus = result.status.name,
            category = newCategory,
            screenshotSubType = newSubType,
            sentimentalProtected = result.isImportantProtected,
            junkConfidence = newJunkConf,
            junkReason = newJunkReason
        )
    }

    private fun buildRefinedResultFromText(
        photo: PhotoEntity,
        cleanedText: String,
        status: OcrStatus,
        analyzedAt: Long
    ): LocalOcrAnalysisResult {
        val subType = classifyOcrText(
            rawOcrText = cleanedText,
            title = photo.title,
            folderName = photo.folderName,
            currentCategory = photo.categoryEnum
        )

        val refinedCategory = when (subType) {
            ScreenshotSubType.RECEIPT_INVOICE -> PhotoCategory.RECEIPT
            ScreenshotSubType.REFERENCE_DOCUMENT,
            ScreenshotSubType.SERIAL_MODEL_TAG -> if (photo.isScreenshot) PhotoCategory.SCREENSHOT else PhotoCategory.DOCUMENT
            ScreenshotSubType.MEME_REPOST -> if (photo.isScreenshot) PhotoCategory.SCREENSHOT else PhotoCategory.MEME
            else -> photo.categoryEnum
        }

        val isProtected = photo.sentimentalProtected || subType.isImportantDefault
        val refinedJunkConfidence = when {
            subType.isImportantDefault -> 0.08f
            subType == ScreenshotSubType.TEMPORARY_OTP -> 0.92f
            subType == ScreenshotSubType.OLD_UI_CAPTURE && photo.ageInDays >= 30 -> 0.80f
            subType == ScreenshotSubType.MEME_REPOST -> 0.72f
            else -> photo.junkConfidence
        }
        val refinedJunkReason = when {
            subType.isImportantDefault && status == OcrStatus.SUCCESS ->
                "Protected (${subType.displayName}) • OCR text recognized on-device"
            subType == ScreenshotSubType.TEMPORARY_OTP && status == OcrStatus.SUCCESS ->
                "One-time verification code screenshot • Safe to clean up"
            status == OcrStatus.SUCCESS && photo.isScreenshot ->
                "${subType.displayName} screenshot • OCR text indexed"
            status == OcrStatus.NO_TEXT_FOUND && photo.isScreenshot ->
                "Screenshot with no detected text"
            else -> photo.junkReason
        }

        return LocalOcrAnalysisResult(
            status = status,
            recognizedText = cleanedText,
            analyzedAtEpochMs = analyzedAt,
            engineVersion = ENGINE_VERSION_MLKIT,
            refinedCategory = refinedCategory,
            refinedScreenshotSubType = subType,
            isImportantProtected = isProtected,
            refinedJunkConfidence = refinedJunkConfidence,
            refinedJunkReason = refinedJunkReason
        )
    }

    private fun decodeBoundedBitmapForOcr(
        context: Context,
        uri: Uri,
        maxDimensionPx: Int = 1024
    ): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sampleSize = 1
            while ((bounds.outWidth / sampleSize) > maxDimensionPx * 2 ||
                (bounds.outHeight / sampleSize) > maxDimensionPx * 2
            ) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize.coerceAtLeast(1)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            }
        }.getOrNull()
    }
}
