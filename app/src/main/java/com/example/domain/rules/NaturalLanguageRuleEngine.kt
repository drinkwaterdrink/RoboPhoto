package com.example.domain.rules

import com.example.data.local.CleanupRuleEntity
import com.example.data.local.PhotoCategory
import com.example.data.local.PhotoEntity
import com.example.data.local.ScreenshotSubType
import com.example.data.local.TriageStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class RuleEvaluationPreview(
    val rule: CleanupRuleEntity,
    val matchedForCleanup: List<PhotoEntity>,
    val protectedByExclusions: List<Pair<PhotoEntity, String>>,
    val totalRecoverableBytes: Long,
    val structuralCandidates: List<PhotoEntity> = emptyList()
) {
    val matchingPhotos: List<PhotoEntity>
        get() = matchedForCleanup

    val recoverableBytes: Long
        get() = totalRecoverableBytes

    val unmatchedStructuralCandidates: List<PhotoEntity>
        get() {
            if (structuralCandidates.isEmpty()) return emptyList()
            val matchedIds = matchedForCleanup.mapTo(HashSet(matchedForCleanup.size)) { it.id }
            return structuralCandidates.filter { it.id !in matchedIds }
        }
}

data class GoalCleanupTier(
    val tierNumber: Int,
    val title: String,
    val riskBadge: String,
    val description: String,
    val photos: List<PhotoEntity>,
    val bytesRecoverable: Long
)

data class GoalCleanupPlan(
    val targetBytes: Long,
    val selectedPhotos: List<PhotoEntity>,
    val achievedBytes: Long,
    val tiers: List<GoalCleanupTier>
)

object NaturalLanguageRuleEngine {

    private val GENERAL_PROMPT_STOPWORDS = setOf(
        "find", "show", "me", "get", "list", "search", "look", "identify", "detect", "tag",
        "delete", "deletion", "remove", "clean", "cleanup", "purge", "move", "stage", "bin",
        "trash", "vault", "review", "suggest", "suggested", "keep", "protect", "never",
        "all", "any", "every", "some", "bunch", "lot", "lots", "stuff", "things", "anything",
        "everything", "nothing", "the", "a", "an", "of", "with", "without", "containing",
        "contain", "contains", "that", "which", "who", "whom", "whose", "what", "where",
        "have", "has", "had", "are", "is", "was", "were", "be", "been", "being", "do", "does",
        "in", "on", "at", "by", "to", "from", "into", "about", "around", "over", "under",
        "more", "less", "than", "older", "newer", "old", "new", "big", "large", "larger",
        "bigger", "long", "longer", "short", "shorter", "days", "day", "weeks", "week",
        "months", "month", "years", "year", "mb", "gb", "minute", "minutes", "min",
        "second", "seconds", "sec", "photo", "photos", "picture", "pictures", "pic", "pics",
        "image", "images", "item", "items", "file", "files", "media", "folder", "folders",
        "only", "other", "others", "extra", "extras", "best", "shot", "shots", "can",
        "could", "would", "should", "probably", "maybe", "please", "my", "your", "our",
        "their", "these", "those", "this", "them", "they", "it", "its", "and", "or", "but",
        "not", "no", "important", "taken", "captured", "saved", "stored"
    )

    /**
     * Converts a natural-language cleanup instruction into a structured, executable CleanupRuleEntity.
     * Supports both structured rules ("Screenshots older than 90 days...") and arbitrary subject queries
     * ("hose spigot", "find photos of brass hose spigots", etc.).
     */
    fun parseNaturalLanguageToRule(prompt: String): CleanupRuleEntity {
        val lower = prompt.lowercase(Locale.US).trim()

        // 1. Parse Age Threshold ("older than X days / months / weeks / year")
        var minAgeDays = 0
        val daysRegex = Regex("""older than\s+(\d+)\s*day""")
        val weeksRegex = Regex("""older than\s+(\d+|one|two|three|four|six|eight)\s*week""")
        val monthsRegex = Regex("""older than\s+(\d+|six|three|two|one|nine|twelve)\s*month""")
        val yearsRegex = Regex("""older than\s+(\d+|a|one|two|three)\s*year""")
        daysRegex.find(lower)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
            minAgeDays = it
        }
        weeksRegex.find(lower)?.groupValues?.getOrNull(1)?.let { token ->
            val weeks = when (token) {
                "one" -> 1
                "two" -> 2
                "three" -> 3
                "four" -> 4
                "six" -> 6
                "eight" -> 8
                else -> token.toIntOrNull() ?: 2
            }
            minAgeDays = maxOf(minAgeDays, weeks * 7)
        }
        monthsRegex.find(lower)?.groupValues?.getOrNull(1)?.let { token ->
            val months = when (token) {
                "one" -> 1
                "two" -> 2
                "three" -> 3
                "six" -> 6
                "nine" -> 9
                "twelve" -> 12
                else -> token.toIntOrNull() ?: 6
            }
            minAgeDays = maxOf(minAgeDays, months * 30)
        }
        yearsRegex.find(lower)?.groupValues?.getOrNull(1)?.let { token ->
            val years = when (token) {
                "a", "one" -> 1
                "two" -> 2
                "three" -> 3
                else -> token.toIntOrNull() ?: 1
            }
            minAgeDays = maxOf(minAgeDays, years * 365)
        }
        if (lower.contains("2023")) {
            minAgeDays = maxOf(minAgeDays, 365)
        }
        if (minAgeDays == 0 && (lower.contains("old screenshot") || lower.contains("old video") || lower.contains("old photo"))) {
            minAgeDays = 90
        }

        // 2. Parse Exclusions first so category detection only reads positive clauses when needed
        val exclusionSplit = lower.split(
            "unless", "exclud", "except", "without", "don't contain", "do not contain",
            "aren't important", "are not important", "not important", "don't need", "do not need"
        )
        val positiveClause = exclusionSplit.first()

        // 3. Parse Target Categories (from positive clause so "except faces/receipts" doesn't restrict category)
        val categories = mutableSetOf<PhotoCategory>()
        if (positiveClause.contains("video") || positiveClause.contains("clip") || positiveClause.contains("recording")) {
            categories += PhotoCategory.VIDEO
        }
        if (positiveClause.contains("screenshot") || positiveClause.contains("screencap")) {
            categories += PhotoCategory.SCREENSHOT
        }
        if (positiveClause.contains("meme")) categories += PhotoCategory.MEME
        if (positiveClause.contains("blur") || positiveClause.contains("out of focus") || positiveClause.contains("shaky")) {
            categories += PhotoCategory.BLURRY
        }
        if (positiveClause.contains("plant") || positiveClause.contains("cannabis") || positiveClause.contains("botanical") || positiveClause.contains("grow")) {
            categories += PhotoCategory.PLANT
        }
        if (positiveClause.contains("dog") || positiveClause.contains("pet") || positiveClause.contains("cat")) {
            categories += PhotoCategory.PET
        }
        if (positiveClause.contains("document") || positiveClause.contains("pdf")) {
            categories += PhotoCategory.DOCUMENT
        }
        if (positiveClause.contains("download")) {
            categories += PhotoCategory.DOWNLOAD
        }
        if (positiveClause.contains("receipt")) {
            categories += PhotoCategory.RECEIPT
        }

        val excludedKeywords = mutableSetOf<String>()
        if (exclusionSplit.size > 1) {
            val exclusionClause = exclusionSplit.drop(1).joinToString(" ")
            val candidateExclusions = listOf(
                "receipt", "password", "address", "confirmation", "conversation",
                "serial", "invoice", "important", "ticket", "flight", "wifi"
            )
            for (kw in candidateExclusions) {
                if (exclusionClause.contains(kw)) {
                    excludedKeywords += kw
                }
            }
            if (
                exclusionClause.contains("anything important") ||
                lower.contains("aren't important") ||
                lower.contains("are not important") ||
                lower.contains("not important") ||
                lower.contains("don't need") ||
                lower.contains("do not need")
            ) {
                excludedKeywords.addAll(listOf("receipt", "password", "address", "confirmation", "conversation", "serial"))
            }
        }

        // 4. Parse Duplicate / Sharpness / Size / Duration Flags
        val onlyDuplicates = positiveClause.contains("duplicate") || positiveClause.contains("similar") || positiveClause.contains("burst")
        val maxSharpness = if (positiveClause.contains("blur")) 45 else null

        var minFileSizeBytes = 0L
        val mbRegex = Regex("""(?:over|larger than|bigger than|at least|>)\s*(\d+)\s*mb""")
        val gbRegex = Regex("""(?:over|larger than|bigger than|at least|>)\s*(\d+)\s*gb""")
        mbRegex.find(lower)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let { mb ->
            minFileSizeBytes = mb * 1024L * 1024L
        }
        gbRegex.find(lower)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let { gb ->
            minFileSizeBytes = gb * 1024L * 1024L * 1024L
        }

        var minDurationMs = 0L
        var maxDurationMs: Long? = null
        val minMinutesRegex = Regex("""(?:longer than|over|at least|>)\s*(\d+)\s*(?:minute|min)""")
        val minSecondsRegex = Regex("""(?:longer than|over|at least|>)\s*(\d+)\s*(?:second|sec)""")
        val maxSecondsRegex = Regex("""(?:shorter than|under|less than|<)\s*(\d+)\s*(?:second|sec)""")
        minMinutesRegex.find(lower)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let { mins ->
            minDurationMs = mins * 60_000L
        }
        minSecondsRegex.find(lower)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let { secs ->
            minDurationMs = maxOf(minDurationMs, secs * 1_000L)
        }
        maxSecondsRegex.find(lower)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let { secs ->
            maxDurationMs = secs * 1_000L
        }

        // 5. Parse Required Semantic / Subject / Date Keywords strictly from positive clause
        val requiredKeywords = extractRequiredKeywords(
            positiveClause = positiveClause,
            categories = categories,
            onlyDuplicates = onlyDuplicates,
            maxSharpness = maxSharpness
        )

        // Build concise title
        val title = when {
            categories.contains(PhotoCategory.VIDEO) && minFileSizeBytes > 0L ->
                "Videos > ${minFileSizeBytes / (1024 * 1024)} MB"
            categories.contains(PhotoCategory.VIDEO) && minDurationMs > 0L ->
                "Videos > ${minDurationMs / 1000}s"
            categories.contains(PhotoCategory.SCREENSHOT) && minAgeDays > 0 ->
                "Screenshots > ${minAgeDays}d (Safe Exclusions)"
            onlyDuplicates && categories.contains(PhotoCategory.PLANT) ->
                "Duplicate Plant Photos (Keep Best)"
            onlyDuplicates ->
                "Near-Duplicate Burst Extras"
            categories.contains(PhotoCategory.BLURRY) ->
                "Blurry & Defocused Captures"
            else ->
                prompt.trim().take(42).replaceFirstChar { it.uppercase() }
        }

        return CleanupRuleEntity(
            title = title,
            rawNaturalPrompt = prompt.trim(),
            minAgeDays = minAgeDays,
            targetCategoriesCsv = categories.joinToString(",") { it.name },
            excludedKeywordsCsv = excludedKeywords.joinToString(","),
            requiredKeywordsCsv = requiredKeywords.joinToString(","),
            maxSharpnessScore = maxSharpness,
            onlyNonBestDuplicates = onlyDuplicates,
            minJunkConfidence = 0.30f,
            isEnabled = true,
            minFileSizeBytes = minFileSizeBytes,
            minDurationMs = minDurationMs,
            maxDurationMs = maxDurationMs
        )
    }

    private fun extractRequiredKeywords(
        positiveClause: String,
        categories: Set<PhotoCategory>,
        onlyDuplicates: Boolean,
        maxSharpness: Int?
    ): Set<String> {
        val requiredKeywords = linkedSetOf<String>()
        if (positiveClause.contains("august")) requiredKeywords += "august"
        if (positiveClause.contains("2023")) requiredKeywords += "2023"
        if (positiveClause.contains("cannabis") || positiveClause.contains("plant")) requiredKeywords += "plant"
        if (positiveClause.contains("dog")) requiredKeywords += "dog"
        if (positiveClause.contains("outside") || positiveClause.contains("outdoor")) requiredKeywords += "outside"
        if (positiveClause.contains("serial")) requiredKeywords += "serial"

        val stripped = positiveClause
            .replace(Regex("""older than\s+\S+\s*(?:days?|weeks?|months?|years?)"""), " ")
            .replace(Regex("""(?:over|larger than|bigger than|at least|>)\s*\d+\s*(?:mb|gb)"""), " ")
            .replace(Regex("""(?:longer than|shorter than|over|under|less than|at least|>|<)\s*\d+\s*(?:minutes?|mins?|seconds?|secs?)"""), " ")
            .replace(Regex("""\bbest\s+shots?\b"""), " ")
            .replace(Regex("""\breview\s+bin\b"""), " ")
            .replace(Regex("""\bout\s+of\s+focus\b"""), " ")
            .replace(Regex("""\bsuggested\s+for\s+deletion\b"""), " ")
            .replace(Regex("""\bconfirmation\s+numbers?\b"""), " confirmation ")
            .replace(Regex("""\bserial\s+numbers?\b"""), " serial ")

        val categoryAbsorbedTokens = buildSet {
            if (PhotoCategory.VIDEO in categories) {
                addAll(listOf("video", "videos", "clip", "clips", "recording", "recordings"))
            }
            if (PhotoCategory.SCREENSHOT in categories) {
                addAll(listOf("screenshot", "screenshots", "screencap", "screencaps"))
            }
            if (PhotoCategory.MEME in categories) {
                addAll(listOf("meme", "memes"))
            }
            if (PhotoCategory.BLURRY in categories || maxSharpness != null) {
                addAll(listOf("blur", "blurry", "blurred", "defocused", "shaky", "focus"))
            }
            if (PhotoCategory.PLANT in categories) {
                addAll(listOf("plant", "plants", "cannabis", "botanical", "grow"))
            }
            if (PhotoCategory.PET in categories) {
                addAll(listOf("pet", "pets"))
            }
            if (PhotoCategory.DOCUMENT in categories) {
                addAll(listOf("document", "documents", "doc", "docs", "pdf", "pdfs"))
            }
            if (PhotoCategory.DOWNLOAD in categories) {
                addAll(listOf("download", "downloads"))
            }
            if (PhotoCategory.RECEIPT in categories) {
                addAll(listOf("receipt", "receipts"))
            }
            if (onlyDuplicates) {
                addAll(listOf("duplicate", "duplicates", "similar", "burst", "bursts"))
            }
            if (positiveClause.contains("outside") || positiveClause.contains("outdoor")) {
                addAll(listOf("outside", "outdoor", "outdoors"))
            }
        }

        val rawTokens = stripped.split(Regex("""[\s,?!.;:()/"']+"""))
        for (raw in rawTokens) {
            val token = raw.trim { !it.isLetterOrDigit() }
            if (token.length <= 1) continue
            val isYear = token.length == 4 && token.toIntOrNull()?.let { it in 2010..2040 } == true
            if (token.all { it.isDigit() } && !isYear) continue
            if (token in GENERAL_PROMPT_STOPWORDS) continue
            if (token in categoryAbsorbedTokens) continue
            requiredKeywords += token
        }

        return requiredKeywords
    }

    internal fun matchesKeywordToken(searchableBlob: String, keyword: String): Boolean {
        val kw = keyword.trim().lowercase(Locale.US)
        if (kw.isEmpty()) return true
        if (searchableBlob.contains(kw)) return true
        if (kw == "outside" && searchableBlob.contains("outdoor")) return true
        if (kw == "outdoor" && searchableBlob.contains("outside")) return true
        if (kw.endsWith("ies") && kw.length >= 5) {
            val singular = kw.dropLast(3) + "y"
            if (searchableBlob.contains(singular)) return true
        }
        if (kw.endsWith("es") && kw.length >= 5) {
            val singular = kw.dropLast(2)
            if (searchableBlob.contains(singular)) return true
        }
        if (kw.endsWith("s") && !kw.endsWith("ss") && kw.length >= 4) {
            val singular = kw.dropLast(1)
            if (searchableBlob.contains(singular)) return true
        }
        return false
    }

    /**
     * Evaluates a CleanupRuleEntity against the active photo library, returning both matched candidates
     * and items explicitly protected by the rule's exclusion clauses.
     */
    fun evaluateRule(rule: CleanupRuleEntity, allPhotos: List<PhotoEntity>): RuleEvaluationPreview {
        val activePhotos = allPhotos.filter { it.triageStatusEnum != TriageStatus.TRASH_VAULT }

        val targetCategories = rule.targetCategoriesCsv
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

        val excludedKeywords = rule.excludedKeywordsCsv
            .split(",")
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }

        val requiredKeywords = rule.requiredKeywordsCsv
            .split(",")
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }

        val matched = mutableListOf<PhotoEntity>()
        val protectedList = mutableListOf<Pair<PhotoEntity, String>>()
        val structuralCandidates = if (requiredKeywords.isNotEmpty()) mutableListOf<PhotoEntity>() else null

        val dateFormatter = if (requiredKeywords.isNotEmpty()) {
            SimpleDateFormat("MMMM yyyy", Locale.US)
        } else {
            null
        }

        for (photo in activePhotos) {
            // 1. Category check
            if (targetCategories.isNotEmpty() && photo.category !in targetCategories) continue

            // 2. Age check
            if (photo.ageInDays < rule.minAgeDays) continue
            if (rule.maxAgeDays != null && photo.ageInDays > rule.maxAgeDays) continue

            // 3. Sharpness, file size, and duration checks
            if (rule.maxSharpnessScore != null && photo.sharpnessScore > rule.maxSharpnessScore) continue
            if (rule.minFileSizeBytes > 0L && photo.fileSizeBytes < rule.minFileSizeBytes) continue
            if (rule.minDurationMs > 0L && photo.durationMs < rule.minDurationMs) continue
            if (rule.maxDurationMs != null && photo.durationMs > rule.maxDurationMs) continue

            // 4. Required keywords check (track structural candidates before keyword gate)
            val dateBlob = if (dateFormatter != null && photo.hasReliableCaptureDate) {
                dateFormatter.format(Date(photo.capturedAtEpochMs?.takeIf { it > 0L } ?: photo.dateTakenEpochMs)).lowercase()
            } else ""
            val searchableBlob = "${photo.title} ${photo.folderName} ${photo.ocrText} ${photo.aiDescription} ${photo.semanticTags} $dateBlob".lowercase()

            if (structuralCandidates != null &&
                photo.triageStatusEnum != TriageStatus.FAVORITE_ARCHIVE &&
                (!rule.onlyNonBestDuplicates || (photo.duplicateClusterId != null && !photo.isBestShotInCluster))
            ) {
                structuralCandidates += photo
            }

            if (requiredKeywords.isNotEmpty() && !requiredKeywords.all { kw -> matchesKeywordToken(searchableBlob, kw) }) {
                continue
            }

            // 5. Duplicate check
            if (rule.onlyNonBestDuplicates) {
                if (photo.duplicateClusterId == null) continue
                if (photo.isBestShotInCluster) {
                    protectedList += photo to "Protected: Nominated Best-Shot in duplicate cluster (${photo.sharpnessScore}/100 Sharpness)"
                    continue
                }
            }

            // 6. Check Exclusion Clauses (receipts, passwords, addresses, important conversations, confirmation numbers, serial tags)
            val triggeredExclusion = excludedKeywords.firstOrNull { kw ->
                searchableBlob.contains(kw) ||
                    ((kw == "receipt" || kw == "invoice") &&
                        (photo.screenshotSubTypeEnum == ScreenshotSubType.RECEIPT_INVOICE || photo.categoryEnum == PhotoCategory.RECEIPT)) ||
                    (kw == "confirmation" && photo.screenshotSubTypeEnum == ScreenshotSubType.CONFIRMATION_NUMBER) ||
                    ((kw == "password" || kw == "wifi") && photo.screenshotSubTypeEnum == ScreenshotSubType.PASSWORD_WIFI) ||
                    (kw == "conversation" && photo.screenshotSubTypeEnum == ScreenshotSubType.IMPORTANT_CONVERSATION) ||
                    (kw == "address" && photo.screenshotSubTypeEnum == ScreenshotSubType.ADDRESS_MAP) ||
                    (kw == "serial" && photo.screenshotSubTypeEnum == ScreenshotSubType.SERIAL_MODEL_TAG) ||
                    (kw == "important" && (photo.sentimentalProtected || photo.screenshotSubTypeEnum.isImportantDefault || photo.categoryEnum == PhotoCategory.RECEIPT))
            }

            if (triggeredExclusion != null) {
                protectedList += photo to "Excluded by rule: Contains '$triggeredExclusion' (${photo.screenshotSubTypeEnum.label})"
                continue
            }

            if (photo.triageStatusEnum == TriageStatus.FAVORITE_ARCHIVE) {
                protectedList += photo to "Protected: Marked as Favorite / Archive"
                continue
            }

            matched += photo
        }

        val recoverableBytes = matched.sumOf { it.fileSizeBytes }
        return RuleEvaluationPreview(
            rule = rule,
            matchedForCleanup = matched,
            protectedByExclusions = protectedList,
            totalRecoverableBytes = recoverableBytes,
            structuralCandidates = structuralCandidates ?: emptyList()
        )
    }

    /**
     * Semantic & OCR Search across natural language queries:
     * e.g., "pictures of my dog outside", "receipts from 2023", "grow room equipment", "hose spigots"
     */
    fun semanticSearch(query: String, allPhotos: List<PhotoEntity>): List<PhotoEntity> {
        val clean = query.trim().lowercase()
        if (clean.isEmpty()) return allPhotos.filter { it.triageStatusEnum != TriageStatus.TRASH_VAULT }

        val stopWords = setOf(
            "pictures", "photos", "images", "of", "my", "the", "show", "me", "find",
            "containing", "with", "from", "in", "that", "are", "all", "for"
        )
        val tokens = clean.split(Regex("""[\s,?!.;:()]+"""))
            .map { it.trim { ch -> !ch.isLetterOrDigit() } }
            .filter { it.length > 1 && it !in stopWords }

        if (tokens.isEmpty()) return allPhotos.filter { it.triageStatusEnum != TriageStatus.TRASH_VAULT }

        val dateFormatter = SimpleDateFormat("MMMM yyyy", Locale.US)

        return allPhotos
            .filter { it.triageStatusEnum != TriageStatus.TRASH_VAULT }
            .mapNotNull { photo ->
                val haystack = buildString {
                    append(photo.title.lowercase()).append(' ')
                    append(photo.folderName.lowercase()).append(' ')
                    append(photo.categoryEnum.label.lowercase()).append(' ')
                    append(photo.screenshotSubTypeEnum.label.lowercase()).append(' ')
                    append(photo.ocrText.lowercase()).append(' ')
                    append(photo.aiDescription.lowercase()).append(' ')
                    append(photo.semanticTags.lowercase()).append(' ')
                    if (photo.hasReliableCaptureDate) {
                        val ts = photo.capturedAtEpochMs?.takeIf { it > 0L } ?: photo.dateTakenEpochMs
                        append(dateFormatter.format(Date(ts)).lowercase()).append(' ')
                    }
                    if (photo.duplicateClusterId != null) append("duplicate similar burst ")
                }

                val matchedTokens = tokens.count { token ->
                    matchesKeywordToken(haystack, token)
                }
                if (matchedTokens > 0) {
                    photo to matchedTokens
                } else {
                    null
                }
            }
            .sortedWith(
                compareByDescending<Pair<PhotoEntity, Int>> { it.second }
                    .thenByDescending { it.first.overallQualityScore }
            )
            .map { it.first }
    }

    /**
     * Constructs a safest-first tiered Cleanup Plan to achieve a user's target byte recovery goal.
     */
    fun buildCleanupGoalPlan(targetBytes: Long, allPhotos: List<PhotoEntity>): GoalCleanupPlan {
        val candidates = allPhotos.filter {
            it.triageStatusEnum == TriageStatus.UNREVIEWED &&
                !it.isBestShotInCluster &&
                !it.sentimentalProtected
        }

        val exactAndClusterDuplicates = candidates.filter {
            it.duplicateClusterId != null && !it.isBestShotInCluster
        }.sortedBy { it.sharpnessScore }

        val blurryShots = candidates.filter {
            it !in exactAndClusterDuplicates &&
                !it.isVideo &&
                (it.categoryEnum == PhotoCategory.BLURRY || it.sharpnessScore < 42)
        }.sortedByDescending { it.junkConfidence }

        val tempScreenshots = candidates.filter {
            it !in exactAndClusterDuplicates &&
                it !in blurryShots &&
                (it.categoryEnum == PhotoCategory.SCREENSHOT ||
                    it.categoryEnum == PhotoCategory.MEME ||
                    it.screenshotSubTypeEnum == ScreenshotSubType.TEMPORARY_OTP) &&
                !it.screenshotSubTypeEnum.isImportantDefault
        }.sortedByDescending { it.junkConfidence }

        val largeVideos = candidates.filter {
            it !in exactAndClusterDuplicates &&
                it !in blurryShots &&
                it !in tempScreenshots &&
                (it.isVideo || it.categoryEnum == PhotoCategory.VIDEO)
        }.sortedByDescending { it.fileSizeBytes }

        val tiers = listOf(
            GoalCleanupTier(
                tierNumber = 1,
                title = "Exact duplicates",
                riskBadge = "Best-Shot Preserved",
                description = "Extra duplicate & burst frames where a sharper Best Shot is already kept.",
                photos = exactAndClusterDuplicates,
                bytesRecoverable = exactAndClusterDuplicates.sumOf { it.fileSizeBytes }
            ),
            GoalCleanupTier(
                tierNumber = 2,
                title = "Blurry shots",
                riskBadge = "Zero Sentimental Risk",
                description = "Out-of-focus pocket shots and motion-blurred frames.",
                photos = blurryShots,
                bytesRecoverable = blurryShots.sumOf { it.fileSizeBytes }
            ),
            GoalCleanupTier(
                tierNumber = 3,
                title = "Temporary screenshots",
                riskBadge = "OCR Verified Safe",
                description = "Old temporary screenshots & memes with receipts and passwords excluded.",
                photos = tempScreenshots,
                bytesRecoverable = tempScreenshots.sumOf { it.fileSizeBytes }
            ),
            GoalCleanupTier(
                tierNumber = 4,
                title = "Large videos",
                riskBadge = "High Space Recovery",
                description = "Large video clips ready for quick storyboard review.",
                photos = largeVideos,
                bytesRecoverable = largeVideos.sumOf { it.fileSizeBytes }
            )
        )

        val orderedPool = exactAndClusterDuplicates + blurryShots + tempScreenshots + largeVideos
        val selected = mutableListOf<PhotoEntity>()
        var runningBytes = 0L
        for (photo in orderedPool) {
            if (runningBytes >= targetBytes && selected.isNotEmpty()) break
            selected += photo
            runningBytes += photo.fileSizeBytes
        }

        return GoalCleanupPlan(
            targetBytes = targetBytes,
            selectedPhotos = selected,
            achievedBytes = runningBytes,
            tiers = tiers
        )
    }

    fun defaultStarterRules(): List<CleanupRuleEntity> {
        return listOf(
            parseNaturalLanguageToRule(
                "Screenshots older than 90 days can be suggested for deletion unless they contain receipts, passwords, addresses, important conversations, or confirmation numbers."
            ),
            parseNaturalLanguageToRule(
                "Show me duplicate cannabis plant photos from August excluding best shots."
            ),
            parseNaturalLanguageToRule(
                "Find blurry photos that don't contain anything important."
            )
        )
    }
}
