package com.example

import android.content.Context
import android.content.IntentSender
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.LuminaDatabase
import com.example.data.local.OcrStatus
import com.example.data.local.PhotoCategory
import com.example.data.local.PhotoEntity
import com.example.data.local.ScreenshotSubType
import com.example.data.local.TokenUsageSource
import com.example.data.local.TriageStatus
import com.example.data.repository.LuminaRepository
import com.example.data.security.EncryptedMediaCache
import com.example.domain.ai.AiAdapterConfig
import com.example.domain.ai.AiImageQualityPreset
import com.example.domain.ai.AiProviderType
import com.example.domain.ai.ByokAiAdapterLayer
import com.example.domain.ai.ByokConnectionProfile
import com.example.domain.ai.SubscriptionInclusionStatus
import com.example.domain.maintenance.BackgroundMaintenanceConfig
import com.example.domain.maintenance.BackgroundMaintenancePrefs
import com.example.domain.maintenance.BackgroundMaintenanceScheduler
import com.example.domain.maintenance.LibraryMaintenanceWorker
import com.example.domain.maintenance.MaintenanceInterval
import com.example.domain.maintenance.MaintenanceSummaryEvaluator
import com.example.domain.rules.NaturalLanguageRuleEngine
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.domain.scanner.DeletionExecutionOutcome
import com.example.domain.scanner.LocalOcrEngine
import com.example.domain.scanner.MediaDeletionCoordinator
import com.example.domain.scanner.MediaIdentityVerifier
import com.example.domain.scanner.MediaMetadataReader
import com.example.domain.scanner.MediaScanDecision
import com.example.domain.scanner.MediaScannerEngine
import com.example.domain.scanner.OnDeviceTextExtractor
import com.example.domain.scanner.SourceDeleteAttemptResult
import com.example.domain.scanner.SourceMediaDeletionGateway
import com.example.domain.scanner.SourceMediaMetadata
import com.example.domain.scanner.VerifiedUndoEntry
import com.example.ui.viewmodel.LuminaViewModel
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExampleRobolectricTest {

    @Test
    fun appNameAndByokProfilesAndScannerForensicsWork() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("RoboPhoto", appName)

        // Verify AES-256-GCM EncryptedMediaCache round-trip & security description
        val cache = EncryptedMediaCache(context)
        cache.put("test_dhash_key", "verified_encrypted_payload")
        assertEquals("verified_encrypted_payload", cache.get("test_dhash_key"))
        assertTrue(cache.securityStorageDescription().contains("AES-256-GCM"))
        assertEquals("sk-••••••••2345", EncryptedMediaCache.maskApiKey("sk-custom-test-12345"))

        // Verify BYOK Connection Profiles & Custom OpenAI-Compatible Adapter persistence
        val adapterLayer = ByokAiAdapterLayer(context, cache)
        val initialCfg = adapterLayer.loadConfig()
        assertEquals("Custom", initialCfg.activeProfileName)

        assertEquals(
            "https://custom-provider.example.com/api/v1/chat/completions",
            adapterLayer.normalizeOpenAiEndpoint("https://custom-provider.example.com/api/v1")
        )
        assertEquals(
            "https://custom-provider.example.com/api/v1/chat/completions",
            adapterLayer.normalizeOpenAiEndpoint("https://custom-provider.example.com/api/v1/chat/completions")
        )

        val renamedCustomProfile = ByokConnectionProfile(
            id = "profile_custom_default",
            profileName = "My Renamed Provider",
            providerType = AiProviderType.CUSTOM_OPENAI,
            endpointUrl = "https://custom-provider.example.com/api/v1",
            modelId = "custom-vision-model-v1",
            apiKey = "sk-custom-test-12345"
        )
        adapterLayer.saveConfig(
            AiAdapterConfig(
                activeProfileId = renamedCustomProfile.id,
                activeProfileName = renamedCustomProfile.profileName,
                profiles = listOf(renamedCustomProfile),
                activeProvider = AiProviderType.CUSTOM_OPENAI,
                selectedModel = renamedCustomProfile.modelId,
                customEndpointUrl = renamedCustomProfile.endpointUrl,
                customApiKey = renamedCustomProfile.apiKey
            )
        )
        val loadedCfg = adapterLayer.loadConfig()
        assertEquals("My Renamed Provider", loadedCfg.activeProfileName)
        assertEquals("My Renamed Provider", loadedCfg.profiles.first().profileName)
        assertEquals("custom-vision-model-v1", loadedCfg.selectedModel)
        assertEquals("https://custom-provider.example.com/api/v1", loadedCfg.customEndpointUrl)
        assertEquals("sk-custom-test-12345", adapterLayer.resolveEffectiveApiKey(AiProviderType.CUSTOM_OPENAI))
        assertNull(cache.peekWithoutStats("byok_budget_usd"))

        // Verify Perceptual Hash & Laplacian Sharpness
        val scanner = MediaScannerEngine(cache)
        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        for (y in 0 until 64) {
            for (x in 0 until 64) {
                bmp.setPixel(x, y, if ((x + y) % 2 == 0) Color.WHITE else Color.BLACK)
            }
        }
        val dHash = scanner.computeDHash(bmp)
        val pHash = scanner.computePHash(bmp)
        assertNotNull(dHash)
        assertEquals(16, dHash.length)
        assertEquals(0, scanner.computeHammingDistance(dHash, dHash))
        assertEquals(16, pHash.length)

        val (_, sharpness) = scanner.computeLaplacianSharpness(bmp)
        assertTrue(sharpness > 50)

        // Verify Video PhotoEntity formatting & NaturalLanguageRuleEngine video rules
        val videoEntity = PhotoEntity(
            uriString = "content://media/external/video/media/42",
            title = "Screen_Recording_Clip.mp4",
            folderName = "Movies",
            mimeType = "video/mp4",
            durationMs = 125_000L,
            fileSizeBytes = 28_500_000L,
            width = 1920,
            height = 1080,
            dateTakenEpochMs = System.currentTimeMillis(),
            dHash = dHash,
            pHash = pHash,
            laplacianVariance = 420.0f,
            sharpnessScore = 65,
            exposureScore = 78,
            framingScore = 80,
            overallQualityScore = 72,
            category = PhotoCategory.VIDEO.name,
            screenshotSubType = ScreenshotSubType.NONE.name,
            ocrText = "",
            aiDescription = "Video clip (2:05) • 1920x1080",
            semanticTags = "video,clip",
            junkConfidence = 0.62f,
            junkReason = "Large video clip"
        )
        assertTrue(videoEntity.isVideo)
        assertEquals("2:05", videoEntity.formattedDuration)

        val videoRule = NaturalLanguageRuleEngine.parseNaturalLanguageToRule(
            "Videos older than 30 days can be suggested for deletion"
        )
        assertTrue(videoRule.targetCategoriesCsv.contains("VIDEO"))

        // Verify NanoGPT /models endpoint resolution & Vision-Only model filtering
        assertEquals(
            "https://nano-gpt.com/api/v1/models?detailed=true",
            adapterLayer.resolveModelsEndpointUrl("https://nano-gpt.com/api/v1/chat/completions")
        )
        assertEquals(
            "https://nano-gpt.com/api/v1/models?detailed=true",
            adapterLayer.resolveModelsEndpointUrl("https://nano-gpt.com")
        )
        assertEquals(
            "https://openrouter.ai/api/v1/models",
            adapterLayer.resolveModelsEndpointUrl("https://openrouter.ai/api/v1/chat/completions")
        )

        val sampleModelsJson = """
            {
              "data": [
                {
                  "id": "gpt-4o-mini",
                  "name": "GPT-4o Mini",
                  "capabilities": { "vision": true }
                },
                {
                  "id": "qwen/qwen2.5-vl-72b-instruct",
                  "name": "Qwen 2.5 VL 72B",
                  "input_modalities": ["text", "image"],
                  "output_modalities": ["text"]
                },
                {
                  "id": "deepseek-r1",
                  "name": "DeepSeek R1",
                  "capabilities": { "vision": false }
                },
                {
                  "id": "flux-pro",
                  "name": "Flux Pro Image Generator",
                  "input_modalities": ["text"],
                  "output_modalities": ["image"]
                }
              ]
            }
        """.trimIndent()

        val parsedModels = adapterLayer.parseModelsJsonAndDetectVision(sampleModelsJson)
        assertEquals(4, parsedModels.size)
        val visionOnly = parsedModels.filter { it.supportsVision }
        assertEquals(2, visionOnly.size)
        assertTrue(visionOnly.any { it.id == "gpt-4o-mini" })
        assertTrue(visionOnly.any { it.id == "qwen/qwen2.5-vl-72b-instruct" })

        // Verify strict clustering safety & media identity invariants:
        val nowMs = 1_750_000_000_000L
        val photoItem = videoEntity.copy(
            id = 101L,
            uriString = "content://media/external/images/media/101",
            title = "IMG_001.jpg",
            mediaType = "IMAGE",
            mimeType = "image/jpeg",
            durationMs = 0L,
            dateTakenEpochMs = nowMs,
            dHash = "55aa55aa55aa55aa",
            pHash = "33cc33cc33cc33cc",
            sharpnessScore = 88,
            overallQualityScore = 88
        )
        val videoWithSameHash = videoEntity.copy(
            id = 102L,
            uriString = "content://media/external/video/media/102",
            title = "VID_001.mp4",
            mediaType = "VIDEO",
            mimeType = "video/mp4",
            durationMs = 15_000L,
            dateTakenEpochMs = nowMs + 1000L,
            dHash = "55aa55aa55aa55aa",
            pHash = "33cc33cc33cc33cc",
            sharpnessScore = 70,
            overallQualityScore = 72
        )
        val mixedClusterResult = scanner.clusterAndNominateBestShots(listOf(photoItem, videoWithSameHash))
        assertTrue(mixedClusterResult.all { it.duplicateClusterId == null })

        // Two genuine burst photos taken 2 seconds apart ARE clustered and sharpest is Best Shot
        val burstShotSharp = photoItem.copy(
            id = 201L,
            uriString = "content://media/external/images/media/201",
            sharpnessScore = 92,
            overallQualityScore = 91
        )
        val burstShotSoft = photoItem.copy(
            id = 202L,
            uriString = "content://media/external/images/media/202",
            dateTakenEpochMs = nowMs + 2000L,
            sharpnessScore = 54,
            overallQualityScore = 58
        )
        val burstClustered = scanner.clusterAndNominateBestShots(listOf(burstShotSharp, burstShotSoft))
        val bestWinner = burstClustered.first { it.id == 201L }
        val extraVariant = burstClustered.first { it.id == 202L }
        assertNotNull(bestWinner.duplicateClusterId)
        assertEquals(bestWinner.duplicateClusterId, extraVariant.duplicateClusterId)
        assertTrue(bestWinner.isBestShotInCluster)
        assertFalse(extraVariant.isBestShotInCluster)

        // Marking an item as 'Not Duplicate' (ALL_EXCLUDED) prevents clustering
        val excludedBurst = scanner.clusterAndNominateBestShots(
            listOf(burstShotSharp, burstShotSoft.copy(excludedClusterKeys = "ALL_EXCLUDED"))
        )
        assertTrue(excludedBurst.all { it.duplicateClusterId == null })

        // Verify stableIdentityKey uniqueness even when filenames match
        val sameTitleDifferentUri = burstShotSharp.copy(
            id = 203L,
            uriString = "content://media/external/images/media/203"
        )
        assertNotEquals(burstShotSharp.stableIdentityKey, sameTitleDifferentUri.stableIdentityKey)
    }

    @Test
    fun identitySafetyRejectsMismatchedUriWithoutIdOnlyFallback() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, LuminaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dao = db.luminaDao()
        val verifier = MediaIdentityVerifier(dao)
        val cache = EncryptedMediaCache(context)
        val scanner = MediaScannerEngine(cache)
        val aiLayer = ByokAiAdapterLayer(context, cache)
        val repository = LuminaRepository(context, dao, cache, scanner, aiLayer, verifier)

        val itemA = PhotoEntity(
            uriString = "content://media/external/images/media/5001",
            title = "Family_Photo_A.jpg",
            folderName = "Camera",
            dateTakenEpochMs = 1_750_000_000_000L,
            fileSizeBytes = 2_400_000L,
            width = 1920,
            height = 1080,
            dHash = "55aa55aa55aa55aa",
            pHash = "33cc33cc33cc33cc",
            sharpnessScore = 85,
            laplacianVariance = 500f,
            exposureScore = 80,
            framingScore = 80,
            overallQualityScore = 83,
            category = PhotoCategory.LANDSCAPE.name
        )
        val rowIds = dao.insertPhotosIgnoreConflicts(listOf(itemA))
        val insertedId = rowIds.first()
        val dbItemA = dao.getPhotoById(insertedId)!!

        // 1. Stale/mismatched UI snapshot with same ID but DIFFERENT URI must be REJECTED (no ID-only fallback!)
        val mismatchedSnapshot = dbItemA.copy(uriString = "content://media/external/images/media/9999_wrong")
        val staleOutcome = repository.triagePhotoVerified(mismatchedSnapshot, TriageStatus.TRASH_VAULT)
        assertFalse(staleOutcome.allSucceeded)
        assertEquals(0, staleOutcome.verifiedUpdatedCount)
        assertEquals(1, staleOutcome.staleRejectedCount)
        assertEquals(MediaIdentityVerifier.STALE_SINGLE_ITEM_NOTICE, staleOutcome.userRefreshNotice)
        assertEquals(TriageStatus.UNREVIEWED, dao.getPhotoById(insertedId)!!.triageStatusEnum)
        assertTrue(verifier.getAuditEvents().isNotEmpty())

        // 2. Verified snapshot with matching (id, uriString) succeeds
        val validOutcome = repository.triagePhotoVerified(dbItemA, TriageStatus.TRASH_VAULT)
        assertTrue(validOutcome.allSucceeded)
        assertEquals(1, validOutcome.verifiedUpdatedCount)
        assertEquals(TriageStatus.TRASH_VAULT, dao.getPhotoById(insertedId)!!.triageStatusEnum)

        // 3. Undo with mismatched URI is rejected without modifying DB row
        val badUndoOutcome = repository.undoTriageVerified(
            listOf(
                VerifiedUndoEntry(
                    photoId = insertedId,
                    expectedUri = "content://media/external/images/media/9999_wrong",
                    previousStatus = TriageStatus.UNREVIEWED
                )
            )
        )
        assertFalse(badUndoOutcome.allSucceeded)
        assertEquals(TriageStatus.TRASH_VAULT, dao.getPhotoById(insertedId)!!.triageStatusEnum)

        // 4. Undo with exact matching (id, expectedUri) succeeds
        val goodUndoOutcome = repository.undoTriageVerified(
            listOf(
                VerifiedUndoEntry(
                    photoId = insertedId,
                    expectedUri = dbItemA.uriString,
                    previousStatus = TriageStatus.UNREVIEWED
                )
            )
        )
        assertTrue(goodUndoOutcome.allSucceeded)
        assertEquals(TriageStatus.UNREVIEWED, dao.getPhotoById(insertedId)!!.triageStatusEnum)

        db.close()
    }

    @Test
    fun permanentDeleteFlowOnlyRemovesRoomRowAndCountsBytesWhenSourceDeleted() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, LuminaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dao = db.luminaDao()
        val verifier = MediaIdentityVerifier(dao)

        // Create two temporary files to test real file deletion vs failed source deletion
        val deletableFile = File(context.cacheDir, "test_deletable_photo.jpg").apply {
            writeBytes(ByteArray(4096) { 0x42 })
        }
        val protectedUri = "content://media/external/images/media/7777"

        val itemDeletable = PhotoEntity(
            uriString = Uri.fromFile(deletableFile).toString(),
            title = "test_deletable_photo.jpg",
            folderName = "Cache",
            dateTakenEpochMs = 1_750_000_000_000L,
            fileSizeBytes = 4096L,
            width = 800,
            height = 600,
            dHash = "123456789abcdef0",
            pHash = "0fedcba987654321",
            sharpnessScore = 50,
            laplacianVariance = 200f,
            exposureScore = 70,
            framingScore = 70,
            overallQualityScore = 60,
            category = PhotoCategory.SCREENSHOT.name,
            triageStatus = TriageStatus.TRASH_VAULT.name,
            vaultedAtEpochMs = System.currentTimeMillis()
        )
        val itemFailingContent = itemDeletable.copy(
            uriString = protectedUri,
            title = "protected_media.jpg",
            fileSizeBytes = 10_000_000L
        )

        val ids = dao.insertPhotosIgnoreConflicts(listOf(itemDeletable, itemFailingContent))
        val savedDeletable = dao.getPhotoById(ids[0])!!
        val savedFailing = dao.getPhotoById(ids[1])!!

        val fakeGateway = object : SourceMediaDeletionGateway {
            override suspend fun attemptDirectSourceDelete(photo: PhotoEntity): SourceDeleteAttemptResult {
                return if (photo.uriString.startsWith("file://")) {
                    val f = File(Uri.parse(photo.uriString).path!!)
                    if (f.delete() && !f.exists()) {
                        SourceDeleteAttemptResult.ConfirmedDeleted
                    } else {
                        SourceDeleteAttemptResult.Failed("Could not delete file")
                    }
                } else {
                    SourceDeleteAttemptResult.Failed("ContentResolver permission denied")
                }
            }

            override fun isSourceUriStillAccessible(uri: Uri): Boolean {
                return if (uri.scheme == "file") {
                    File(uri.path!!).exists()
                } else {
                    true
                }
            }

            override fun createBatchDeleteIntentSender(uris: List<Uri>): IntentSender? = null
        }

        val coordinator = MediaDeletionCoordinator(dao, verifier, fakeGateway)
        val outcome = coordinator.executePermanentDelete(listOf(savedDeletable, savedFailing))
        assertTrue(outcome is DeletionExecutionOutcome.Completed)
        val result = (outcome as DeletionExecutionOutcome.Completed).result

        // Only the confirmed-deleted file is counted and removed from Room; the failed content:// item remains in DB!
        assertEquals(2, result.requestedCount)
        assertEquals(1, result.confirmedDeletedCount)
        assertEquals(1, result.failedCount)
        assertEquals(4096L, result.confirmedFreedBytes)
        assertFalse(deletableFile.exists())
        assertNull(dao.getPhotoById(savedDeletable.id))
        assertNotNull(dao.getPhotoById(savedFailing.id))
        assertEquals(TriageStatus.TRASH_VAULT, dao.getPhotoById(savedFailing.id)!!.triageStatusEnum)

        db.close()
    }

    @Test
    fun databaseExplicitMigrationsPreserveUserTriageRulesAndBackfillMetadata() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_test_${System.currentTimeMillis()}.db"
        context.deleteDatabase(dbName)

        val callback = object : SupportSQLiteOpenHelper.Callback(2) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `photos` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `uriString` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `folderName` TEXT NOT NULL,
                        `dateTakenEpochMs` INTEGER NOT NULL,
                        `fileSizeBytes` INTEGER NOT NULL,
                        `width` INTEGER NOT NULL,
                        `height` INTEGER NOT NULL,
                        `dHash` TEXT NOT NULL,
                        `pHash` TEXT NOT NULL,
                        `sharpnessScore` INTEGER NOT NULL,
                        `laplacianVariance` REAL NOT NULL,
                        `exposureScore` INTEGER NOT NULL,
                        `framingScore` INTEGER NOT NULL,
                        `overallQualityScore` INTEGER NOT NULL,
                        `duplicateClusterId` TEXT,
                        `isBestShotInCluster` INTEGER NOT NULL,
                        `bestShotReason` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `screenshotSubType` TEXT NOT NULL,
                        `ocrText` TEXT NOT NULL,
                        `aiDescription` TEXT NOT NULL,
                        `semanticTags` TEXT NOT NULL,
                        `junkConfidence` REAL NOT NULL,
                        `junkReason` TEXT NOT NULL,
                        `sentimentalProtected` INTEGER NOT NULL,
                        `triageStatus` TEXT NOT NULL,
                        `vaultedAtEpochMs` INTEGER,
                        `analyzedByProvider` TEXT NOT NULL,
                        `mediaType` TEXT NOT NULL DEFAULT 'IMAGE',
                        `durationMs` INTEGER NOT NULL DEFAULT 0,
                        `mimeType` TEXT NOT NULL DEFAULT 'image/jpeg'
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cleanup_rules` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `rawNaturalPrompt` TEXT NOT NULL,
                        `minAgeDays` INTEGER NOT NULL,
                        `maxAgeDays` INTEGER,
                        `targetCategoriesCsv` TEXT NOT NULL,
                        `excludedKeywordsCsv` TEXT NOT NULL,
                        `requiredKeywordsCsv` TEXT NOT NULL,
                        `maxSharpnessScore` INTEGER,
                        `onlyNonBestDuplicates` INTEGER NOT NULL,
                        `minJunkConfidence` REAL NOT NULL,
                        `isEnabled` INTEGER NOT NULL,
                        `createdAtEpochMs` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `ai_audit_logs` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `timestampEpochMs` INTEGER NOT NULL,
                        `providerId` TEXT NOT NULL,
                        `modelName` TEXT NOT NULL,
                        `photoTitle` TEXT NOT NULL,
                        `downscaledDimension` TEXT NOT NULL,
                        `payloadBytes` INTEGER NOT NULL,
                        `estimatedTokens` INTEGER NOT NULL,
                        `estimatedCostUsd` REAL NOT NULL,
                        `servedFromEncryptedCache` INTEGER NOT NULL,
                        `verdictSummary` TEXT NOT NULL
                    )
                    """.trimIndent()
                )

                // Insert a row at schema v2 with KEEP status
                db.execSQL(
                    """
                    INSERT INTO `photos` (
                        `id`, `uriString`, `title`, `folderName`, `dateTakenEpochMs`, `fileSizeBytes`,
                        `width`, `height`, `dHash`, `pHash`, `sharpnessScore`, `laplacianVariance`,
                        `exposureScore`, `framingScore`, `overallQualityScore`, `duplicateClusterId`,
                        `isBestShotInCluster`, `bestShotReason`, `category`, `screenshotSubType`,
                        `ocrText`, `aiDescription`, `semanticTags`, `junkConfidence`, `junkReason`,
                        `sentimentalProtected`, `triageStatus`, `vaultedAtEpochMs`, `analyzedByProvider`,
                        `mediaType`, `durationMs`, `mimeType`
                    ) VALUES (
                        1, 'content://media/external/images/media/321', 'Kept_Memory.jpg', 'Camera',
                        1740000000000, 3500000, 1920, 1080, '55aa55aa55aa55aa', '33cc33cc33cc33cc',
                        90, 600.0, 85, 85, 88, NULL, 0, '', 'LANDSCAPE', 'NONE', '', 'Saved photo',
                        'photo', 0.1, 'Keep', 1, 'KEEP', NULL, 'On-Device analysis', 'IMAGE', 0, 'image/jpeg'
                    )
                    """.trimIndent()
                )
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(callback)
                .build()
        )
        val sqliteDb = helper.writableDatabase
        LuminaDatabase.MIGRATION_2_3.migrate(sqliteDb)
        LuminaDatabase.MIGRATION_3_4.migrate(sqliteDb)
        LuminaDatabase.MIGRATION_4_5.migrate(sqliteDb)
        LuminaDatabase.MIGRATION_5_6.migrate(sqliteDb)
        sqliteDb.close()
        helper.close()

        // Now open with Room at version 6 with ALL_MIGRATIONS (no fallbackToDestructiveMigration!)
        val migratedRoomDb = Room.databaseBuilder(context, LuminaDatabase::class.java, dbName)
            .addMigrations(*LuminaDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()

        runBlocking {
            val photos = migratedRoomDb.luminaDao().getAllPhotosOnce()
            assertEquals(1, photos.size)
            val kept = photos.first()
            assertEquals("content://media/external/images/media/321", kept.uriString)
            assertEquals(TriageStatus.KEEP, kept.triageStatusEnum)
            assertEquals(1_740_000_000_000L, kept.capturedAtEpochMs)
            assertEquals(1_740_000_000_000L, kept.dateModifiedEpochMs)
        }

        migratedRoomDb.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun staleMediaRevisionAndGenuineCaptureTimestampsWork() {
        val scanner = MediaScannerEngine()

        // 1. Imported metadata without a known capture date never invents System.currentTimeMillis()
        val unknownDateMeta = SourceMediaMetadata(
            uri = Uri.parse("content://picker/media/10"),
            displayName = "Picked_No_Exif.jpg",
            folderName = "Picked Media",
            fileSizeBytes = 150_000L,
            width = 1080,
            height = 1080,
            mimeType = "image/jpeg",
            isVideo = false,
            durationMs = 0L,
            capturedAtEpochMs = null,
            dateModifiedEpochMs = 0L,
            importedAtEpochMs = 1_755_000_000_000L,
            sourceGenerationModified = 1L,
            isUriPermissionPersisted = false
        )
        assertEquals(0L, unknownDateMeta.canonicalDateTakenEpochMs)
        val builtEntity = scanner.buildAnalyzedPhotoEntity(unknownDateMeta, bitmap = null)
        assertFalse(builtEntity.hasReliableCaptureDate)
        assertEquals("Capture date unknown", builtEntity.formattedCaptureDate)

        // 2. Two items without reliable capture dates and moderate hash distance are NEVER clustered as a 2-minute burst
        val undatedA = builtEntity.copy(
            id = 1L,
            uriString = "content://picker/media/10",
            dHash = "55aa55aa55aa55aa",
            pHash = "33cc33cc33cc33cc"
        )
        val undatedB = builtEntity.copy(
            id = 2L,
            uriString = "content://picker/media/11",
            dHash = "55aa55aa55aa5500", // distance 4 (> 2 required when capture time is unknown)
            pHash = "33cc33cc33cc3300"
        )
        assertFalse(scanner.areCandidatesSimilar(undatedA, undatedB))

        // 3. Low-entropy check guards when EITHER candidate A or candidate B has low entropy
        val normalPhoto = undatedA.copy(
            id = 3L,
            uriString = "content://media/external/images/media/3",
            capturedAtEpochMs = 1_750_000_000_000L,
            dateTakenEpochMs = 1_750_000_000_000L,
            dHash = "000000000000003f", // 6 bits set (normal boundary)
            pHash = "000000000000003f"
        )
        val darkFrameB = normalPhoto.copy(
            id = 4L,
            uriString = "content://media/external/images/media/4",
            capturedAtEpochMs = 1_750_000_090_000L, // 90s apart (> 45s low-entropy window)
            dateTakenEpochMs = 1_750_000_090_000L,
            dHash = "0000000000000001", // 1 bit set (low entropy!)
            pHash = "0000000000000001"
        )
        assertFalse(scanner.areCandidatesSimilar(normalPhoto, darkFrameB))

        // 4. Revision classification detects UNCHANGED_ITEM vs CHANGED_ITEM and preserves ID & triageStatus
        val keptOriginal = normalPhoto.copy(
            id = 44L,
            triageStatus = TriageStatus.KEEP.name,
            fileSizeBytes = 200_000L,
            dateModifiedEpochMs = 1_750_000_000_000L,
            sourceGenerationModified = 10L
        )
        assertEquals(
            MediaScanDecision.UNCHANGED_ITEM,
            MediaMetadataReader.classifyRevision(
                existing = keptOriginal,
                currentSizeBytes = 200_000L,
                currentDateModifiedMs = 1_750_000_000_000L,
                currentGenerationModified = 10L
            )
        )

        val editedMetadata = unknownDateMeta.copy(
            uri = Uri.parse(keptOriginal.uriString),
            fileSizeBytes = 265_000L,
            capturedAtEpochMs = 1_750_000_000_000L,
            dateModifiedEpochMs = 1_750_000_500_000L,
            sourceGenerationModified = 11L
        )
        val (decision, reanalyzed) = scanner.evaluateAndReanalyzeIfChanged(
            existing = keptOriginal,
            currentMetadata = editedMetadata,
            updatedBitmap = null
        )
        assertEquals(MediaScanDecision.CHANGED_ITEM, decision)
        assertEquals(44L, reanalyzed.id)
        assertEquals(TriageStatus.KEEP, reanalyzed.triageStatusEnum)
        assertEquals(265_000L, reanalyzed.fileSizeBytes)
        assertNotEquals(keptOriginal.stableIdentityKey, reanalyzed.stableIdentityKey)
    }

    @Test
    fun aiSchemaCanonicalEnumsAndProviderTokenUsageParsingWork() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cache = EncryptedMediaCache(context)
        val adapterLayer = ByokAiAdapterLayer(context, cache)

        // 1. Prompt embeds canonical enum lists directly from PhotoCategory & ScreenshotSubType
        val samplePhoto = PhotoEntity(
            id = 77L,
            uriString = "content://media/external/images/media/77",
            title = "IMG_0077.jpg",
            folderName = "Screenshots",
            dateTakenEpochMs = 1_750_000_000_000L,
            fileSizeBytes = 500_000L,
            width = 1080,
            height = 2400,
            dHash = "55aa55aa55aa55aa",
            pHash = "33cc33cc33cc33cc",
            sharpnessScore = 80,
            laplacianVariance = 400f,
            exposureScore = 80,
            framingScore = 80,
            overallQualityScore = 80,
            category = PhotoCategory.SCREENSHOT.name
        )
        val prompt = adapterLayer.buildMultimodalForensicPrompt(samplePhoto)
        assertTrue(prompt.contains(PhotoCategory.canonicalPromptValues()))
        assertTrue(prompt.contains(ScreenshotSubType.canonicalPromptValues()))

        // 2. Legacy synonyms and unknown AI categories map safely with audit notes
        val (mappedSelfie, selfieNote) = PhotoCategory.parseFromAi("SELFIE")
        assertEquals(PhotoCategory.PEOPLE, mappedSelfie)
        assertNotNull(selfieNote)

        val (mappedUnknown, unknownNote) = PhotoCategory.parseFromAi("TOTALLY_INVENTED_CATEGORY")
        assertEquals(PhotoCategory.UNKNOWN, mappedUnknown)
        assertNotNull(unknownNote)

        val (mappedSubType, subTypeNote) = ScreenshotSubType.parseFromAi("MEME_SOCIAL")
        assertEquals(ScreenshotSubType.MEME_REPOST, mappedSubType)
        assertNotNull(subTypeNote)

        // 3. Provider token usage extraction distinguishes ACTUAL_FROM_PROVIDER vs ESTIMATED
        val openAiResponse = JSONObject(
            """
            {
              "choices": [{"message": {"content": "{}"}}],
              "usage": {
                "prompt_tokens": 310,
                "completion_tokens": 45,
                "total_tokens": 355
              }
            }
            """.trimIndent()
        )
        val actualUsage = adapterLayer.extractTokenUsageFromProviderResponse(openAiResponse, fallbackEstimatedTokens = 500)
        assertEquals(TokenUsageSource.ACTUAL_FROM_PROVIDER, actualUsage.source)
        assertEquals(310, actualUsage.promptTokens)
        assertEquals(45, actualUsage.completionTokens)
        assertEquals(355, actualUsage.totalTokens)

        val missingUsageResponse = JSONObject("""{"choices": [{"message": {"content": "{}"}}]}""")
        val estimatedUsage = adapterLayer.extractTokenUsageFromProviderResponse(missingUsageResponse, fallbackEstimatedTokens = 420)
        assertEquals(TokenUsageSource.ESTIMATED, estimatedUsage.source)
        assertEquals(420, estimatedUsage.totalTokens)
    }

    @Test
    fun persistentPairwiseExclusionsAndUserBestShotOverrideSurviveRescans() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, LuminaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dao = db.luminaDao()
        val verifier = MediaIdentityVerifier(dao)
        val cache = EncryptedMediaCache(context)
        val scanner = MediaScannerEngine(cache)
        val aiLayer = ByokAiAdapterLayer(context, cache)
        val repository = LuminaRepository(context, dao, cache, scanner, aiLayer, verifier)

        val now = 1_750_000_000_000L
        val shot1 = PhotoEntity(
            uriString = "content://media/external/images/media/8001",
            title = "Burst_1.jpg",
            folderName = "Camera",
            dateTakenEpochMs = now,
            capturedAtEpochMs = now,
            fileSizeBytes = 3_000_000L,
            width = 4000,
            height = 3000,
            dHash = "55aa55aa55aa55aa",
            pHash = "33cc33cc33cc33cc",
            sharpnessScore = 94,
            laplacianVariance = 400f,
            exposureScore = 88,
            framingScore = 86,
            overallQualityScore = 91,
            category = PhotoCategory.PEOPLE.name
        )
        val shot2 = shot1.copy(
            uriString = "content://media/external/images/media/8002",
            title = "Burst_2.jpg",
            dateTakenEpochMs = now + 1_000L,
            capturedAtEpochMs = now + 1_000L,
            sharpnessScore = 76,
            overallQualityScore = 78
        )
        val shot3 = shot1.copy(
            uriString = "content://media/external/images/media/8003",
            title = "Burst_3.jpg",
            dateTakenEpochMs = now + 2_000L,
            capturedAtEpochMs = now + 2_000L,
            sharpnessScore = 70,
            overallQualityScore = 72
        )

        val initialClustered = scanner.clusterAndNominateBestShots(listOf(shot1, shot2, shot3))
        dao.insertPhotosIgnoreConflicts(initialClustered)
        val allInDb = dao.getAllPhotosOnce()
        val dbShot1 = allInDb.first { it.title == "Burst_1.jpg" }
        val dbShot2 = allInDb.first { it.title == "Burst_2.jpg" }
        val dbShot3 = allInDb.first { it.title == "Burst_3.jpg" }
        val clusterId = dbShot1.duplicateClusterId!!

        // 1. User manually overrides Best Shot to Burst_2.jpg (even though Burst_1 has higher sharpness)
        val selectedOk = repository.selectBestShotInCluster(clusterId, dbShot2.id)
        assertTrue(selectedOk)
        assertTrue(dao.getPhotoById(dbShot2.id)!!.userSelectedBestShot)
        assertTrue(dao.getPhotoById(dbShot2.id)!!.isBestShotInCluster)

        // Re-running clustering preserves Burst_2.jpg as the best shot because userSelectedBestShot = true!
        val reclustered = scanner.clusterAndNominateBestShots(dao.getAllPhotosOnce())
        dao.updatePhotos(reclustered)
        assertTrue(dao.getPhotoById(dbShot2.id)!!.isBestShotInCluster)
        assertFalse(dao.getPhotoById(dbShot1.id)!!.isBestShotInCluster)

        // 2. User marks Burst_3.jpg as "Not a Duplicate" -> persists pairwise exclusions in Room
        val excludedOk = repository.markPhotoNotDuplicate(dao.getPhotoById(dbShot3.id)!!)
        assertTrue(excludedOk)
        val savedExclusions = dao.getAllPairExclusionsOnce()
        assertTrue(savedExclusions.isNotEmpty())

        // Even if excludedClusterKeys on Burst_3 were cleared, pairwise exclusions prevent Burst_3 from re-clustering with Burst_1/Burst_2
        val pairSet = savedExclusions.map { it.canonicalPairKey }.toSet()
        val reclusteredWithPairExclusions = scanner.clusterAndNominateBestShots(
            photos = dao.getAllPhotosOnce().map { if (it.id == dbShot3.id) it.copy(excludedClusterKeys = "") else it },
            explicitExcludedPairKeys = pairSet
        )
        val afterShot3 = reclusteredWithPairExclusions.first { it.id == dbShot3.id }
        val afterShot1 = reclusteredWithPairExclusions.first { it.id == dbShot1.id }
        val afterShot2 = reclusteredWithPairExclusions.first { it.id == dbShot2.id }
        assertNull(afterShot3.duplicateClusterId)
        assertNotNull(afterShot1.duplicateClusterId)
        assertEquals(afterShot1.duplicateClusterId, afterShot2.duplicateClusterId)

        // 3. IncrementalScanCoordinator persists checkpoint and skips unchanged items on subsequent scan
        val coordinator = com.example.domain.scanner.IncrementalScanCoordinator(context, dao, scanner)
        val existingMeta = dao.getAllPhotosOnce().map { photo ->
            SourceMediaMetadata(
                uri = Uri.parse(photo.uriString),
                displayName = photo.title,
                folderName = photo.folderName,
                fileSizeBytes = photo.fileSizeBytes,
                width = photo.width,
                height = photo.height,
                mimeType = photo.mimeType,
                isVideo = photo.isVideo,
                durationMs = photo.durationMs,
                capturedAtEpochMs = photo.capturedAtEpochMs,
                dateModifiedEpochMs = photo.dateModifiedEpochMs,
                importedAtEpochMs = photo.importedAtEpochMs,
                sourceGenerationModified = photo.sourceGenerationModified,
                isUriPermissionPersisted = photo.isUriPermissionPersisted
            )
        }
        val summary = coordinator.runIncrementalScan(
            discoveredRecordsOverride = existingMeta,
            chunkSize = 2,
            resumeFromCheckpoint = false
        )
        assertEquals(3, summary.unchangedItemsReused.size)
        assertEquals(0, summary.newItemsAdded.size)
        val checkpoint = dao.getScanCheckpointOnce()
        assertNotNull(checkpoint)
        assertEquals("COMPLETE", checkpoint!!.phase)
        assertEquals(3, checkpoint.analyzedCount)
        assertEquals(3, checkpoint.unchangedSkippedCount)

        db.close()
    }

    @Test
    fun nanoGptSubscriptionModelFilteringProviderTokenParsingAndPrivacyPreviewWork() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cache = EncryptedMediaCache(context)
        val adapterLayer = ByokAiAdapterLayer(context, cache)

        val nanoGptDetailedResponse = """
            {
              "data": [
                {
                  "id": "google/gemini-2.0-flash-001",
                  "name": "Gemini 2.0 Flash",
                  "input_modalities": ["text", "image"],
                  "output_modalities": ["text"],
                  "subscription": { "included": true, "plan": "NanoGPT Subscription" },
                  "pricing": { "prompt": "0", "completion": "0" }
                },
                {
                  "id": "openai/gpt-4o",
                  "name": "GPT-4o",
                  "input_modalities": ["text", "image"],
                  "output_modalities": ["text"],
                  "subscription": { "included": false },
                  "pricing": { "prompt": "0.0025", "completion": "0.01" }
                },
                {
                  "id": "deepseek/deepseek-chat",
                  "name": "DeepSeek V3",
                  "input_modalities": ["text"],
                  "output_modalities": ["text"],
                  "free_with_subscription": true
                },
                {
                  "id": "custom/mystery-vision-model",
                  "name": "Mystery Vision Model",
                  "capabilities": { "vision": true }
                }
              ]
            }
        """.trimIndent()

        val models = adapterLayer.parseModelsJsonAndDetectVision(
            rawJson = nanoGptDetailedResponse
        )
        assertEquals(4, models.size)

        val geminiFlash = models.first { it.id == "google/gemini-2.0-flash-001" }
        assertTrue(geminiFlash.supportsVision)
        assertEquals(SubscriptionInclusionStatus.INCLUDED, geminiFlash.subscriptionStatus)
        assertTrue(geminiFlash.isConfirmedSubscriptionIncluded)

        val gpt4o = models.first { it.id == "openai/gpt-4o" }
        assertTrue(gpt4o.supportsVision)
        assertEquals(SubscriptionInclusionStatus.NOT_INCLUDED, gpt4o.subscriptionStatus)
        assertFalse(gpt4o.isConfirmedSubscriptionIncluded)

        val deepseek = models.first { it.id == "deepseek/deepseek-chat" }
        assertFalse(deepseek.supportsVision)
        assertEquals(SubscriptionInclusionStatus.INCLUDED, deepseek.subscriptionStatus)

        // When subscription metadata is absent, status MUST be UNKNOWN (never falsely labeled Included!)
        val mystery = models.first { it.id == "custom/mystery-vision-model" }
        assertTrue(mystery.supportsVision)
        assertEquals(SubscriptionInclusionStatus.UNKNOWN, mystery.subscriptionStatus)
        assertFalse(mystery.isConfirmedSubscriptionIncluded)

        // Combined filter: Vision Only + Subscription Included -> returns ONLY Gemini 2.0 Flash
        val combinedVisionAndSub = models.filter { it.supportsVision && it.isConfirmedSubscriptionIncluded }
        assertEquals(1, combinedVisionAndSub.size)
        assertEquals("google/gemini-2.0-flash-001", combinedVisionAndSub.first().id)

        // Verify Anthropic & Gemini token usage extraction
        val anthropicJson = JSONObject(
            """
            {
              "content": [{"type": "text", "text": "{}"}],
              "usage": { "input_tokens": 520, "output_tokens": 95 }
            }
            """.trimIndent()
        )
        val anthropicUsage = adapterLayer.extractTokenUsageFromProviderResponse(anthropicJson, 400)
        assertEquals(TokenUsageSource.ACTUAL_FROM_PROVIDER, anthropicUsage.source)
        assertEquals(520, anthropicUsage.promptTokens)
        assertEquals(95, anthropicUsage.completionTokens)
        assertEquals(615, anthropicUsage.totalTokens)

        val geminiJson = JSONObject(
            """
            {
              "candidates": [],
              "usageMetadata": {
                "promptTokenCount": 410,
                "candidatesTokenCount": 60,
                "totalTokenCount": 470
              }
            }
            """.trimIndent()
        )
        val geminiUsage = adapterLayer.extractTokenUsageFromProviderResponse(geminiJson, 400)
        assertEquals(TokenUsageSource.ACTUAL_FROM_PROVIDER, geminiUsage.source)
        assertEquals(410, geminiUsage.promptTokens)
        assertEquals(60, geminiUsage.completionTokens)
        assertEquals(470, geminiUsage.totalTokens)
    }

    @Suppress("DEPRECATION")
    @Test
    fun performancePassByteBudgetedCachesDownscalingAndMemoryTrimming_stayWithinBounds() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // 1. Verify MediaThumbnailIdentityCache enforces byte budget & downscales oversized bitmaps
        com.example.ui.components.MediaThumbnailIdentityCache.clearAll()
        com.example.ui.components.MediaThumbnailIdentityCache.configureMaxBytes(512L * 1024L) // 512 KB budget

        // Insert a full-HD 1920x1080 bitmap into GRID tier (288px max) -> must be downscaled before caching!
        val fullHdBitmap = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val cachedBounded = com.example.ui.components.MediaThumbnailIdentityCache.put(
            identityKey = "test_video_1",
            bitmap = fullHdBitmap,
            tier = com.example.ui.components.ThumbnailSizeTier.GRID
        )
        assertTrue(maxOf(cachedBounded.width, cachedBounded.height) <= 288)
        assertTrue(com.example.ui.components.MediaThumbnailIdentityCache.currentBytes <= 512L * 1024L)

        // Insert several more bitmaps to trigger byte-budgeted LRU eviction
        for (idx in 2..12) {
            val bmp = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
            com.example.ui.components.MediaThumbnailIdentityCache.put(
                identityKey = "test_video_$idx",
                bitmap = bmp,
                tier = com.example.ui.components.ThumbnailSizeTier.GRID
            )
        }
        val thumbSnap = com.example.ui.components.MediaThumbnailIdentityCache.statsSnapshot()
        assertTrue(thumbSnap.currentBytes <= thumbSnap.maxBytes)
        assertTrue(thumbSnap.evictionCount > 0)

        // 2. Verify VideoStoryboardCache enforces byte budget & downscales frames to STORYBOARD tier (144px)
        com.example.ui.components.VideoStoryboardCache.clearAll()
        com.example.ui.components.VideoStoryboardCache.configureMaxBytes(256L * 1024L)
        val rawFrames = List(4) { Bitmap.createBitmap(800, 450, Bitmap.Config.ARGB_8888) }
        com.example.ui.components.VideoStoryboardCache.put("storyboard_key_1", rawFrames)
        val retrievedFrames = com.example.ui.components.VideoStoryboardCache.get("storyboard_key_1")
        assertNotNull(retrievedFrames)
        assertTrue(retrievedFrames!!.all { maxOf(it.width, it.height) <= 144 })
        assertTrue(com.example.ui.components.VideoStoryboardCache.currentBytes <= 256L * 1024L)

        // 3. Verify SharedCoilImageLoader returns a singleton instance
        val loaderA = com.example.ui.components.SharedCoilImageLoader.get(context)
        val loaderB = com.example.ui.components.SharedCoilImageLoader.get(context)
        assertTrue(loaderA === loaderB)

        // 4. Verify MediaCacheManager responds to Android memory pressure (RUNNING_LOW -> trim, RUNNING_CRITICAL -> clear)
        com.example.ui.components.MediaCacheManager.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        assertTrue(com.example.ui.components.MediaThumbnailIdentityCache.currentBytes <= 128L * 1024L)

        com.example.ui.components.MediaCacheManager.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(0L, com.example.ui.components.MediaThumbnailIdentityCache.currentBytes)
        assertEquals(0L, com.example.ui.components.VideoStoryboardCache.currentBytes)

        // 5. Verify active video player counter & diagnostic snapshot
        com.example.ui.components.RoboPerformanceMonitor.onVideoPlayerActiveChanged(true)
        assertEquals(1, com.example.ui.components.RoboPerformanceMonitor.getActiveVideoPlayerCount())
        com.example.ui.components.RoboPerformanceMonitor.onVideoPlayerActiveChanged(false)
        assertEquals(0, com.example.ui.components.RoboPerformanceMonitor.getActiveVideoPlayerCount())

        val diagReport = com.example.ui.components.RoboPerformanceMonitor.runDiagnosticCheck(context, 2500)
        assertTrue(diagReport.contains("Heap"))
        assertTrue(diagReport.contains("ThumbCache"))

        // Restore default cache budgets
        com.example.ui.components.MediaThumbnailIdentityCache.resetToDefaultBudget()
        com.example.ui.components.VideoStoryboardCache.resetToDefaultBudget()
    }

    @Test
    fun performancePassLibraryDerivedStateIsolationAndSettingsRoboLabDiagnosticsWork() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scanner = MediaScannerEngine()

        // 1. Verify MediaScannerEngine hash & quality functions recycle intermediate scaled bitmaps and leave source bitmap intact
        val srcBitmap = Bitmap.createBitmap(512, 384, Bitmap.Config.ARGB_8888)
        srcBitmap.eraseColor(Color.rgb(64, 128, 220))
        val dHash = scanner.computeDifferenceHash64(srcBitmap)
        val pHash = scanner.computePerceptualHash64(srcBitmap)
        val (lapVar, sharp) = scanner.computeLaplacianSharpness(srcBitmap)
        val exposure = scanner.computeExposureScore(srcBitmap)
        val framing = scanner.computeFramingScore(srcBitmap)

        assertEquals(16, dHash.length)
        assertEquals(16, pHash.length)
        assertTrue(lapVar >= 0f)
        assertTrue(sharp in 8..99)
        assertTrue(exposure in 15..98)
        assertTrue(framing in 35..96)
        assertFalse(srcBitmap.isRecycled)

        // 2. Verify RoboLab Performance & Memory Diagnostics snapshot captures all required fields
        com.example.ui.components.RoboPerformanceMonitor.latestScanDurationMs = 142L
        com.example.ui.components.RoboPerformanceMonitor.lastDashboardDerivationMs = 18L
        val snapshot = com.example.ui.components.RoboPerformanceMonitor.captureSnapshot(
            context = context,
            currentScanPhase = "Scan Complete",
            librarySize = 5_000
        )
        assertTrue(snapshot.javaHeapMaxBytes > 0L)
        assertEquals("Scan Complete", snapshot.currentScanPhase)
        assertEquals(5_000, snapshot.librarySize)
        assertEquals(142L, snapshot.latestScanDurationMs)
        assertEquals(18L, snapshot.lastDashboardDerivationMs)
        assertTrue(snapshot.thumbnailCacheStats.maxBytes >= 8L * 1024L * 1024L)
        assertTrue(snapshot.storyboardCacheStats.maxBytes >= 6L * 1024L * 1024L)
    }

    @Test
    fun nanoGptEmbeddingCatalogAndSyntheticTestBitmap_parseConservativelyUnderRobolectric() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cache = com.example.data.security.EncryptedMediaCache(context)
        val backend = com.example.domain.ai.NanoGptMultimodalEmbeddingBackend(
            okHttpClient = okhttp3.OkHttpClient(),
            encryptedCache = cache
        )

        val sampleCatalogJson = """
            {
              "data": [
                {
                  "id": "jina-clip-v1",
                  "name": "Jina CLIP v1",
                  "description": "Multimodal CLIP embeddings",
                  "dimensions": 768,
                  "pricing": { "prompt": "0.04", "unit": "per_million_tokens" }
                },
                {
                  "id": "Qwen3-Embedding-0.6B",
                  "name": "Qwen3 Embedding 0.6B",
                  "description": "Text embedding",
                  "dimensions": 1024,
                  "pricing": { "prompt": "0.01", "unit": "per_million_tokens" }
                }
              ]
            }
        """.trimIndent()

        val models = backend.parseEmbeddingModelsCatalogJson(sampleCatalogJson)
        assertEquals(2, models.size)

        val jinaClip = models.first { it.id == "jina-clip-v1" }
        assertEquals("Jina CLIP v1", jinaClip.displayName)
        assertEquals(768, jinaClip.capabilities.dimensions)
        assertEquals("768 dimensions", jinaClip.dimensionsLabel)
        assertEquals("Multimodal model", jinaClip.modalityLabel)
        assertEquals("$0.04/M", jinaClip.priceLabel)
        assertTrue(jinaClip.capabilities.supportsText)
        assertEquals(
            com.example.domain.ai.CapabilityState.UNCONFIRMED,
            jinaClip.capabilities.supportsRawImage
        )
        assertEquals(
            com.example.domain.ai.CapabilityState.UNCONFIRMED,
            jinaClip.capabilities.supportsJointTextImageSpace
        )
        assertEquals("Image API: Unconfirmed", jinaClip.imageApiStatusLabel)

        val qwen3 = models.first { it.id == "Qwen3-Embedding-0.6B" }
        assertEquals(1024, qwen3.capabilities.dimensions)
        assertEquals("Text embedding", qwen3.modalityLabel)
        assertEquals("$0.01/M", qwen3.priceLabel)
        assertEquals(
            com.example.domain.ai.CapabilityState.UNSUPPORTED,
            qwen3.capabilities.supportsRawImage
        )

        // Verify synthetic test bitmap never accesses user media and creates a valid 64x64 pattern
        val syntheticBmp = backend.generateSyntheticTestBitmap()
        assertEquals(64, syntheticBmp.width)
        assertEquals(64, syntheticBmp.height)
        syntheticBmp.recycle()
    }

    @Test
    fun reviewBinPermanentDeleteHandlesPhotoPickerUrisMissingFilesAndCacheEviction() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, LuminaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dao = db.luminaDao()
        val verifier = MediaIdentityVerifier(dao)
        val gateway = com.example.domain.scanner.AndroidSourceMediaDeletionGateway(context)

        // 1. URI classification: Photo Picker URIs MUST NOT be classified as MediaStore volume URIs
        val pickerUri = Uri.parse("content://media/picker/0/com.android.providers.media.photopicker/media/10000123")
        val legacyPickerUri = Uri.parse("content://media/picker_get_content/0/com.android.providers.media.photopicker/media/555")
        val volumePhotoUri = Uri.parse("content://media/external/images/media/9012")
        val volumeVideoUri = Uri.parse("content://media/external_primary/video/media/9013")

        assertTrue(com.example.domain.scanner.AndroidSourceMediaDeletionGateway.isPhotoPickerUri(pickerUri))
        assertTrue(com.example.domain.scanner.AndroidSourceMediaDeletionGateway.isPhotoPickerUri(legacyPickerUri))
        assertFalse(com.example.domain.scanner.AndroidSourceMediaDeletionGateway.isMediaStoreVolumeUri(pickerUri))
        assertFalse(com.example.domain.scanner.AndroidSourceMediaDeletionGateway.isMediaStoreVolumeUri(legacyPickerUri))
        assertTrue(com.example.domain.scanner.AndroidSourceMediaDeletionGateway.isMediaStoreVolumeUri(volumePhotoUri))
        assertTrue(com.example.domain.scanner.AndroidSourceMediaDeletionGateway.isMediaStoreVolumeUri(volumeVideoUri))

        // 2. Prepare 2 file items: one real file on disk, one already missing on disk, plus 1 simulated read-only picker item
        val realFile = File(context.cacheDir, "bin_real_delete.jpg").apply {
            writeBytes(ByteArray(2048) { 0x11 })
        }
        val missingFile = File(context.cacheDir, "bin_already_missing.jpg").apply {
            if (exists()) delete()
        }

        val realEntity = PhotoEntity(
            uriString = Uri.fromFile(realFile).toString(),
            title = "bin_real_delete.jpg",
            folderName = "Cache",
            dateTakenEpochMs = 1_750_000_000_000L,
            fileSizeBytes = 2048L,
            width = 400,
            height = 400,
            dHash = "1111222233334444",
            pHash = "4444333322221111",
            sharpnessScore = 60,
            laplacianVariance = 100f,
            exposureScore = 70,
            framingScore = 70,
            overallQualityScore = 65,
            category = PhotoCategory.SCREENSHOT.name,
            triageStatus = TriageStatus.TRASH_VAULT.name,
            vaultedAtEpochMs = System.currentTimeMillis()
        )
        val missingEntity = realEntity.copy(
            uriString = Uri.fromFile(missingFile).toString(),
            title = "bin_already_missing.jpg",
            fileSizeBytes = 5000L
        )
        val pickerEntity = realEntity.copy(
            uriString = pickerUri.toString(),
            title = "picker_readonly.jpg",
            fileSizeBytes = 8192L
        )

        val insertedIds = dao.insertPhotosIgnoreConflicts(listOf(realEntity, missingEntity, pickerEntity))
        val savedReal = dao.getPhotoById(insertedIds[0])!!
        val savedMissing = dao.getPhotoById(insertedIds[1])!!
        val savedPicker = dao.getPhotoById(insertedIds[2])!!

        // Populate caches to verify both thumbnail and storyboard eviction on deletion
        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        com.example.ui.components.MediaThumbnailIdentityCache.put(savedReal.stableIdentityKey, bmp)
        com.example.ui.components.VideoStoryboardCache.put(savedReal.stableIdentityKey, listOf(bmp))

        // Custom gateway wrapping Android gateway while forcing pickerUri to be treated as accessible read-only picker URI
        val testGateway = object : SourceMediaDeletionGateway {
            override suspend fun attemptDirectSourceDelete(photo: PhotoEntity): SourceDeleteAttemptResult {
                return if (photo.uriString == pickerUri.toString()) {
                    SourceDeleteAttemptResult.Failed(
                        reason = "Imported via Photo Picker (read-only access on Android).",
                        isReadOnlyReference = true
                    )
                } else {
                    gateway.attemptDirectSourceDelete(photo)
                }
            }

            override fun isSourceUriStillAccessible(uri: Uri): Boolean = gateway.isSourceUriStillAccessible(uri)
            override fun createBatchDeleteIntentSender(uris: List<Uri>): IntentSender? = gateway.createBatchDeleteIntentSender(uris)
        }

        val coordinator = MediaDeletionCoordinator(dao, verifier, testGateway)
        val outcome = coordinator.executePermanentDelete(listOf(savedReal, savedMissing, savedPicker))
        assertTrue(outcome is DeletionExecutionOutcome.Completed)
        val result = (outcome as DeletionExecutionOutcome.Completed).result

        // Real file deleted (2048 bytes counted), already-missing file cleaned from Room (0 extra bytes), picker item failed cleanly
        assertEquals(3, result.requestedCount)
        assertEquals(2, result.confirmedDeletedCount)
        assertEquals(1, result.failedCount)
        assertEquals(2048L, result.confirmedFreedBytes)
        assertTrue(result.confirmedDeletedPhotoIds.contains(savedReal.id))
        assertTrue(result.confirmedDeletedPhotoIds.contains(savedMissing.id))
        assertTrue(result.hasRemovableFailedReferences)
        assertTrue(result.failedItems.first().isReadOnlyReference)

        assertNull(dao.getPhotoById(savedReal.id))
        assertNull(dao.getPhotoById(savedMissing.id))
        assertNotNull(dao.getPhotoById(savedPicker.id))
        assertNull(com.example.ui.components.MediaThumbnailIdentityCache.get(savedReal.stableIdentityKey))
        assertNull(com.example.ui.components.VideoStoryboardCache.get(savedReal.stableIdentityKey))

        // 3. Explicit index removal of read-only Photo Picker reference clears Room without misreporting freed bytes
        val refRemoval = coordinator.removeUnremovableReferencesFromBin(listOf(savedPicker))
        assertEquals(1, refRemoval.referenceRemovedCount)
        assertEquals(0, refRemoval.confirmedDeletedCount)
        assertEquals(0L, refRemoval.confirmedFreedBytes)
        assertNull(dao.getPhotoById(savedPicker.id))

        db.close()
    }

    @Test
    fun aiImageQualityPresetsDefaultToBalancedPreserveCustomConfigAndEstimatePayloads() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        File(context.filesDir, EncryptedMediaCache.VAULT_FILE_NAME).delete()
        val cache = EncryptedMediaCache(context)

        val adapterLayer = ByokAiAdapterLayer(context, cache)
        val freshCfg = adapterLayer.loadConfig()
        assertEquals(768, freshCfg.maxImageDimensionPx)
        assertEquals(85, freshCfg.jpegQuality)
        assertEquals(
            AiImageQualityPreset.BALANCED,
            AiImageQualityPreset.matchingPreset(freshCfg.maxImageDimensionPx, freshCfg.jpegQuality)
        )

        // Verify persisted custom config is preserved and never overwritten back to Balanced
        adapterLayer.saveConfig(
            freshCfg.copy(
                maxImageDimensionPx = 1024,
                jpegQuality = 92
            )
        )
        val reloadedMax = adapterLayer.loadConfig()
        assertEquals(1024, reloadedMax.maxImageDimensionPx)
        assertEquals(92, reloadedMax.jpegQuality)
        assertEquals(
            AiImageQualityPreset.MAXIMUM_DETAIL,
            AiImageQualityPreset.matchingPreset(reloadedMax.maxImageDimensionPx, reloadedMax.jpegQuality)
        )

        // Verify non-preset custom pair returns null for matchingPreset & renders valid range estimate
        assertNull(AiImageQualityPreset.matchingPreset(768, 65))
        val efficientBytes = AiImageQualityPreset.estimateTypicalCompressedBytesPerImage(512, 75)
        val balancedBytes = AiImageQualityPreset.estimateTypicalCompressedBytesPerImage(768, 85)
        val maxBytes = AiImageQualityPreset.estimateTypicalCompressedBytesPerImage(1024, 92)
        assertTrue(efficientBytes < balancedBytes)
        assertTrue(balancedBytes < maxBytes)

        val balancedRangeLabel = AiImageQualityPreset.estimatePreviewPayloadRangeLabel(768, 85)
        assertTrue(balancedRangeLabel.startsWith("Approx. ~"))
        assertTrue(balancedRangeLabel.contains("KB"))
    }

    @Test
    fun localOcrPipelinePersistsRecognizedTextAndSearchabilityInRoom() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, LuminaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dao = db.luminaDao()
        val cache = EncryptedMediaCache(context)
        val scanner = MediaScannerEngine(cache)
        val aiAdapter = ByokAiAdapterLayer(context, cache)

        val imgFile = File(context.cacheDir, "Screenshot_2026_receipt_test.jpg")
        FileOutputStream(imgFile).use { out ->
            val bmp = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
            bmp.recycle()
        }

        val pendingReceipt = PhotoEntity(
            uriString = Uri.fromFile(imgFile).toString(),
            title = "Screenshot_2026_receipt_test.jpg",
            folderName = "Screenshots",
            dateTakenEpochMs = 1_750_000_000_000L,
            fileSizeBytes = imgFile.length(),
            width = 120,
            height = 120,
            dHash = "aaaabbbbccccdddd",
            pHash = "1111222233334444",
            sharpnessScore = 80,
            laplacianVariance = 240f,
            exposureScore = 80,
            framingScore = 80,
            overallQualityScore = 80,
            category = PhotoCategory.SCREENSHOT.name,
            screenshotSubType = ScreenshotSubType.OLD_UI_CAPTURE.name,
            ocrStatus = OcrStatus.PENDING.name,
            triageStatus = TriageStatus.UNREVIEWED.name
        )
        val normalCameraPhoto = pendingReceipt.copy(
            uriString = "content://media/external/images/media/99901",
            title = "IMG_20260401_120000.jpg",
            folderName = "Camera",
            category = PhotoCategory.LANDSCAPE.name,
            screenshotSubType = ScreenshotSubType.NONE.name,
            ocrStatus = OcrStatus.NOT_NEEDED.name
        )

        val insertedIds = dao.insertPhotosIgnoreConflicts(listOf(pendingReceipt, normalCameraPhoto))
        assertEquals(2, insertedIds.size)
        assertEquals(1, dao.getPendingOcrCandidates(10).size)

        val fakeExtractor = OnDeviceTextExtractor { _ ->
            Result.success("ORDER #88412 TOTAL $42.99 RECEIPT PAID")
        }
        val repo = LuminaRepository(
            appContext = context,
            dao = dao,
            encryptedCache = cache,
            scannerEngine = scanner,
            aiAdapterLayer = aiAdapter,
            localOcrEngine = LocalOcrEngine(fakeExtractor)
        )

        val processed = repo.runPendingLocalOcrPass(limit = 10)
        assertEquals(1, processed)
        assertEquals(0, dao.getPendingOcrCandidates(10).size)

        val updated = dao.getPhotoById(insertedIds[0])!!
        assertEquals(OcrStatus.SUCCESS.name, updated.ocrStatus)
        assertEquals("ORDER #88412 TOTAL $42.99 RECEIPT PAID", updated.ocrText)
        assertEquals(LocalOcrEngine.ENGINE_VERSION_MLKIT, updated.ocrEngineVersion)
        assertTrue(updated.ocrAnalyzedAt > 0L)
        assertEquals(PhotoCategory.RECEIPT.name, updated.category)
        assertTrue(updated.sentimentalProtected)

        db.close()
    }

    @Test
    fun emptyLibraryDerivedStateHasZeroFoldersPlacesAndHonestCounts() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, LuminaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val cache = EncryptedMediaCache(context)
        val scanner = MediaScannerEngine(cache)
        val aiAdapter = ByokAiAdapterLayer(context, cache)
        val repo = LuminaRepository(
            appContext = context,
            dao = db.luminaDao(),
            encryptedCache = cache,
            scannerEngine = scanner,
            aiAdapterLayer = aiAdapter
        )
        val viewModel = LuminaViewModel(repo)

        val emptyDerived = viewModel.computeLibraryDerivedState(
            photos = emptyList(),
            rules = emptyList(),
            goalMb = 1000
        )
        assertEquals(0, emptyDerived.photoCount)
        assertEquals(0, emptyDerived.videoCount)
        assertEquals(0, emptyDerived.folderCount)
        assertEquals(0, emptyDerived.peoplePhotoCount)
        assertEquals(0, emptyDerived.duplicateClusters.size)

        db.close()
    }

    @Test
    fun naturalLanguageRuleEngineExclusionsAgeParsingAndSemanticSearchWork() {
        val now = 1_750_000_000_000L
        val oldMs = now - (120L * 24L * 60L * 60L * 1000L)

        // 1. Address exclusion protects ADDRESS_MAP (and NOT IMPORTANT_CONVERSATION when only address is excluded)
        val addressRule = NaturalLanguageRuleEngine.parseNaturalLanguageToRule(
            "Screenshots older than 2 weeks except addresses"
        )
        assertEquals(14, addressRule.minAgeDays)
        val yearsRule = NaturalLanguageRuleEngine.parseNaturalLanguageToRule(
            "Documents older than 2 years"
        )
        assertEquals(730, yearsRule.minAgeDays)
        assertTrue(yearsRule.targetCategoriesCsv.contains(PhotoCategory.DOCUMENT.name))

        val addressMapShot = PhotoEntity(
            id = 1L,
            uriString = "content://media/external/images/media/9101",
            title = "Screen_9101.png",
            folderName = "Screenshots",
            dateTakenEpochMs = oldMs,
            capturedAtEpochMs = oldMs,
            fileSizeBytes = 250_000L,
            width = 1080,
            height = 2400,
            dHash = "1111222233334444",
            pHash = "4444333322221111",
            sharpnessScore = 80,
            laplacianVariance = 300f,
            exposureScore = 80,
            framingScore = 80,
            overallQualityScore = 80,
            category = PhotoCategory.SCREENSHOT.name,
            screenshotSubType = ScreenshotSubType.ADDRESS_MAP.name
        )
        val conversationShot = addressMapShot.copy(
            id = 2L,
            uriString = "content://media/external/images/media/9102",
            title = "Screen_9102.png",
            screenshotSubType = ScreenshotSubType.IMPORTANT_CONVERSATION.name
        )
        val serialTagShot = addressMapShot.copy(
            id = 3L,
            uriString = "content://media/external/images/media/9103",
            title = "Screen_9103.png",
            screenshotSubType = ScreenshotSubType.SERIAL_MODEL_TAG.name
        )
        val wifiPasswordShot = addressMapShot.copy(
            id = 4L,
            uriString = "content://media/external/images/media/9104",
            title = "Screen_9104.png",
            screenshotSubType = ScreenshotSubType.PASSWORD_WIFI.name
        )

        val addrPreview = NaturalLanguageRuleEngine.evaluateRule(addressRule, listOf(addressMapShot, conversationShot))
        assertEquals(1, addrPreview.protectedByExclusions.size)
        assertEquals(addressMapShot.id, addrPreview.protectedByExclusions.first().first.id)
        assertEquals(1, addrPreview.matchedForCleanup.size)
        assertEquals(conversationShot.id, addrPreview.matchedForCleanup.first().id)

        // 2. Serial & WiFi exclusions protect matching screenshot subtypes
        val serialAndWifiRule = NaturalLanguageRuleEngine.parseNaturalLanguageToRule(
            "Screenshots older than 90 days unless they contain serial numbers or wifi"
        )
        val serialWifiPreview = NaturalLanguageRuleEngine.evaluateRule(
            serialAndWifiRule,
            listOf(serialTagShot, wifiPasswordShot)
        )
        assertEquals(0, serialWifiPreview.matchedForCleanup.size)
        assertEquals(2, serialWifiPreview.protectedByExclusions.size)

        // 3. Semantic search strips trailing punctuation and matches capture year/month
        val receiptPhoto = addressMapShot.copy(
            id = 5L,
            uriString = "content://media/external/images/media/9105",
            title = "Grocery_Order.jpg",
            category = PhotoCategory.RECEIPT.name,
            screenshotSubType = ScreenshotSubType.RECEIPT_INVOICE.name
        )
        val searchResults = NaturalLanguageRuleEngine.semanticSearch(
            query = "receipts, please?",
            allPhotos = listOf(receiptPhoto, conversationShot)
        )
        assertEquals(1, searchResults.size)
        assertEquals(receiptPhoto.id, searchResults.first().id)
    }

    @Test
    fun smartBatchesKeepDuplicatesAndSimilarPhotosDisjointAndSkipWrapsCleanly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, LuminaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val cache = EncryptedMediaCache(context)
        val scanner = MediaScannerEngine(cache)
        val aiAdapter = ByokAiAdapterLayer(context, cache)
        val repo = LuminaRepository(
            appContext = context,
            dao = db.luminaDao(),
            encryptedCache = cache,
            scannerEngine = scanner,
            aiAdapterLayer = aiAdapter
        )
        val viewModel = LuminaViewModel(repo)

        val now = 1_750_000_000_000L
        val bestNear = PhotoEntity(
            id = 10L,
            uriString = "content://media/external/images/media/10",
            title = "Park_1.jpg",
            folderName = "Camera",
            dateTakenEpochMs = now,
            capturedAtEpochMs = now,
            fileSizeBytes = 2_000_000L,
            width = 1920,
            height = 1080,
            dHash = "55aa55aa55aa55aa",
            pHash = "33cc33cc33cc33cc",
            sharpnessScore = 92,
            laplacianVariance = 400f,
            exposureScore = 85,
            framingScore = 85,
            overallQualityScore = 90,
            duplicateClusterId = "cluster_near_1",
            clusterType = com.example.data.local.MediaClusterType.NEAR_DUPLICATE.name,
            isBestShotInCluster = true,
            category = PhotoCategory.LANDSCAPE.name,
            triageStatus = TriageStatus.UNREVIEWED.name
        )
        val extraNearA = bestNear.copy(
            id = 11L,
            uriString = "content://media/external/images/media/11",
            title = "Park_2.jpg",
            isBestShotInCluster = false,
            sharpnessScore = 70
        )
        val extraNearB = bestNear.copy(
            id = 12L,
            uriString = "content://media/external/images/media/12",
            title = "Park_3.jpg",
            isBestShotInCluster = false,
            sharpnessScore = 65
        )

        // With zero EXACT_DUPLICATE items, Duplicates must be omitted and extras appear only in Similar Photos
        val derived = viewModel.computeLibraryDerivedState(
            photos = listOf(bestNear, extraNearA, extraNearB),
            rules = emptyList(),
            goalMb = 500
        )
        assertNull(derived.smartBatches.find { it.id == "queue_duplicates" })
        val similarBatch = derived.smartBatches.find { it.id == "queue_similar" }
        assertNotNull(similarBatch)
        assertEquals(2, similarBatch!!.photos.size)

        // Verify Skip wraps cleanly through a 3-item deck without stalling on the final item
        val deck = listOf(bestNear, extraNearA, extraNearB)
        val deckIds = deck.map { it.id }

        viewModel.skipPhotoInReview(bestNear, deckIds)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(setOf(10L), viewModel.uiState.value.skippedPhotoIds)

        viewModel.skipPhotoInReview(extraNearA, deckIds)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(setOf(10L, 11L), viewModel.uiState.value.skippedPhotoIds)

        // Skipping the 3rd (last unskipped) item wraps cleanly so 10L & 11L become reviewable again while 12L moves behind them
        viewModel.skipPhotoInReview(extraNearB, deckIds)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(setOf(12L), viewModel.uiState.value.skippedPhotoIds)

        // Subsequent skip of 10L advances without getting stuck!
        viewModel.skipPhotoInReview(bestNear, deckIds)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(setOf(12L, 10L), viewModel.uiState.value.skippedPhotoIds)

        db.close()
    }

    @Test
    fun encryptedCacheUsesAtomicPersistenceAndReportsZeroHitRateBeforeLookups() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cacheFile = File(context.filesDir, EncryptedMediaCache.VAULT_FILE_NAME)
        val tempFile = File(context.filesDir, "${EncryptedMediaCache.VAULT_FILE_NAME}.tmp")
        cacheFile.delete()
        tempFile.writeText("leftover_corrupted_temp_data")

        val freshCache = EncryptedMediaCache(context)
        // Leftover temp file is cleaned up on load and initial empty hit rate is honestly 0%
        assertFalse(tempFile.exists())
        assertEquals(0, freshCache.hitRatePercent())

        val emptyStats = com.example.ui.components.CacheStatsSnapshot(
            name = "TestCache",
            currentBytes = 0L,
            maxBytes = 1024L,
            entryCount = 0,
            hitCount = 0,
            missCount = 0,
            evictionCount = 0
        )
        assertEquals(0, emptyStats.hitRatePercent)

        freshCache.put("atomic_test_key", "atomic_test_value")
        assertTrue(cacheFile.exists())
        assertFalse(tempFile.exists())

        val reloadedCache = EncryptedMediaCache(context)
        assertEquals("atomic_test_value", reloadedCache.get("atomic_test_key"))
        assertEquals(100, reloadedCache.hitRatePercent())
        assertNull(reloadedCache.get("missing_key"))
        assertEquals(50, reloadedCache.hitRatePercent())
    }

    @Test
    fun explicitMigration6To7BackfillsOcrStatusAndPreservesUserTriage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_migration_6_to_7_${System.currentTimeMillis()}.db"
        context.deleteDatabase(dbName)

        val callback = object : SupportSQLiteOpenHelper.Callback(2) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `photos` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `uriString` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `folderName` TEXT NOT NULL,
                        `dateTakenEpochMs` INTEGER NOT NULL,
                        `fileSizeBytes` INTEGER NOT NULL,
                        `width` INTEGER NOT NULL,
                        `height` INTEGER NOT NULL,
                        `dHash` TEXT NOT NULL,
                        `pHash` TEXT NOT NULL,
                        `sharpnessScore` INTEGER NOT NULL,
                        `laplacianVariance` REAL NOT NULL,
                        `exposureScore` INTEGER NOT NULL,
                        `framingScore` INTEGER NOT NULL,
                        `overallQualityScore` INTEGER NOT NULL,
                        `duplicateClusterId` TEXT,
                        `isBestShotInCluster` INTEGER NOT NULL,
                        `bestShotReason` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `screenshotSubType` TEXT NOT NULL,
                        `ocrText` TEXT NOT NULL,
                        `aiDescription` TEXT NOT NULL,
                        `semanticTags` TEXT NOT NULL,
                        `junkConfidence` REAL NOT NULL,
                        `junkReason` TEXT NOT NULL,
                        `sentimentalProtected` INTEGER NOT NULL,
                        `triageStatus` TEXT NOT NULL,
                        `vaultedAtEpochMs` INTEGER,
                        `analyzedByProvider` TEXT NOT NULL,
                        `mediaType` TEXT NOT NULL DEFAULT 'IMAGE',
                        `durationMs` INTEGER NOT NULL DEFAULT 0,
                        `mimeType` TEXT NOT NULL DEFAULT 'image/jpeg'
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cleanup_rules` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `rawNaturalPrompt` TEXT NOT NULL,
                        `minAgeDays` INTEGER NOT NULL,
                        `maxAgeDays` INTEGER,
                        `targetCategoriesCsv` TEXT NOT NULL,
                        `excludedKeywordsCsv` TEXT NOT NULL,
                        `requiredKeywordsCsv` TEXT NOT NULL,
                        `maxSharpnessScore` INTEGER,
                        `onlyNonBestDuplicates` INTEGER NOT NULL,
                        `minJunkConfidence` REAL NOT NULL,
                        `isEnabled` INTEGER NOT NULL,
                        `createdAtEpochMs` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `ai_audit_logs` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `timestampEpochMs` INTEGER NOT NULL,
                        `providerId` TEXT NOT NULL,
                        `modelName` TEXT NOT NULL,
                        `photoTitle` TEXT NOT NULL,
                        `downscaledDimension` TEXT NOT NULL,
                        `payloadBytes` INTEGER NOT NULL,
                        `estimatedTokens` INTEGER NOT NULL,
                        `estimatedCostUsd` REAL NOT NULL,
                        `servedFromEncryptedCache` INTEGER NOT NULL,
                        `verdictSummary` TEXT NOT NULL
                    )
                    """.trimIndent()
                )
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(callback)
                .build()
        )
        val sqliteDb = helper.writableDatabase
        LuminaDatabase.MIGRATION_2_3.migrate(sqliteDb)
        LuminaDatabase.MIGRATION_3_4.migrate(sqliteDb)
        LuminaDatabase.MIGRATION_4_5.migrate(sqliteDb)
        LuminaDatabase.MIGRATION_5_6.migrate(sqliteDb)
        sqliteDb.version = 6

        // Row 1: Legacy receipt with existing OCR text -> expects SUCCESS + legacy_v1
        sqliteDb.execSQL(
            """
            INSERT INTO `photos` (
                `id`, `uriString`, `title`, `folderName`, `dateTakenEpochMs`, `fileSizeBytes`,
                `width`, `height`, `dHash`, `pHash`, `sharpnessScore`, `laplacianVariance`,
                `exposureScore`, `framingScore`, `overallQualityScore`, `duplicateClusterId`,
                `isBestShotInCluster`, `bestShotReason`, `category`, `screenshotSubType`,
                `ocrText`, `aiDescription`, `semanticTags`, `junkConfidence`, `junkReason`,
                `sentimentalProtected`, `triageStatus`, `vaultedAtEpochMs`, `analyzedByProvider`,
                `mediaType`, `durationMs`, `mimeType`
            ) VALUES (
                1, 'content://media/external/images/media/601', 'Receipt_Legacy.jpg', 'Receipts',
                1740000000000, 120000, 1080, 1920, '1111', '2222', 88, 120.0, 80, 80, 85,
                NULL, 0, '', 'RECEIPT', 'RECEIPT_INVOICE', 'TOTAL $42.00', '', '', 0.1, '', 1,
                'KEEP', NULL, 'Local', 'IMAGE', 0, 'image/jpeg'
            )
            """.trimIndent()
        )
        // Row 2: Screenshot without OCR text -> expects PENDING
        sqliteDb.execSQL(
            """
            INSERT INTO `photos` (
                `id`, `uriString`, `title`, `folderName`, `dateTakenEpochMs`, `fileSizeBytes`,
                `width`, `height`, `dHash`, `pHash`, `sharpnessScore`, `laplacianVariance`,
                `exposureScore`, `framingScore`, `overallQualityScore`, `duplicateClusterId`,
                `isBestShotInCluster`, `bestShotReason`, `category`, `screenshotSubType`,
                `ocrText`, `aiDescription`, `semanticTags`, `junkConfidence`, `junkReason`,
                `sentimentalProtected`, `triageStatus`, `vaultedAtEpochMs`, `analyzedByProvider`,
                `mediaType`, `durationMs`, `mimeType`
            ) VALUES (
                2, 'content://media/external/images/media/602', 'Screen_Pending.png', 'Screenshots',
                1740000005000, 220000, 1080, 2400, '3333', '4444', 90, 150.0, 82, 82, 86,
                NULL, 0, '', 'SCREENSHOT', 'NONE', '', '', '', 0.7, '', 0,
                'UNREVIEWED', NULL, 'Local', 'IMAGE', 0, 'image/png'
            )
            """.trimIndent()
        )
        // Row 3: Camera landscape photo without OCR text -> expects NOT_NEEDED
        sqliteDb.execSQL(
            """
            INSERT INTO `photos` (
                `id`, `uriString`, `title`, `folderName`, `dateTakenEpochMs`, `fileSizeBytes`,
                `width`, `height`, `dHash`, `pHash`, `sharpnessScore`, `laplacianVariance`,
                `exposureScore`, `framingScore`, `overallQualityScore`, `duplicateClusterId`,
                `isBestShotInCluster`, `bestShotReason`, `category`, `screenshotSubType`,
                `ocrText`, `aiDescription`, `semanticTags`, `junkConfidence`, `junkReason`,
                `sentimentalProtected`, `triageStatus`, `vaultedAtEpochMs`, `analyzedByProvider`,
                `mediaType`, `durationMs`, `mimeType`
            ) VALUES (
                3, 'content://media/external/images/media/603', 'Sunset.jpg', 'Camera',
                1740000010000, 3200000, 4000, 3000, '5555', '6666', 95, 250.0, 88, 90, 92,
                NULL, 0, '', 'LANDSCAPE', 'NONE', '', '', '', 0.0, '', 0,
                'UNREVIEWED', NULL, 'Local', 'IMAGE', 0, 'image/jpeg'
            )
            """.trimIndent()
        )

        sqliteDb.close()
        helper.close()

        val dbV7 = Room.databaseBuilder(context, LuminaDatabase::class.java, dbName)
            .addMigrations(*LuminaDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()

        runBlocking {
            val all = dbV7.luminaDao().getAllPhotosOnce().sortedBy { it.id }
            assertEquals(3, all.size)

            assertEquals(OcrStatus.SUCCESS, all[0].ocrStatusEnum)
            assertEquals("legacy_v1", all[0].ocrEngineVersion)
            assertEquals("TOTAL $42.00", all[0].ocrText)
            assertEquals(TriageStatus.KEEP, all[0].triageStatusEnum)

            assertEquals(OcrStatus.PENDING, all[1].ocrStatusEnum)
            assertEquals(TriageStatus.UNREVIEWED, all[1].triageStatusEnum)

            assertEquals(OcrStatus.NOT_NEEDED, all[2].ocrStatusEnum)
            assertEquals(TriageStatus.UNREVIEWED, all[2].triageStatusEnum)
        }

        dbV7.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun backgroundMaintenanceSchedulingAndWorkerEvaluateCleanableCandidatesSafely() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        val workManager = WorkManager.getInstance(context)

        val config = BackgroundMaintenanceConfig(
            enabled = true,
            interval = MaintenanceInterval.DAILY,
            requiresCharging = true,
            notificationsEnabled = false,
            alertThresholdItems = 10
        )
        BackgroundMaintenanceScheduler.applySchedule(context, config)

        val scheduledInfos = workManager
            .getWorkInfosForUniqueWork(BackgroundMaintenanceScheduler.UNIQUE_WORK_NAME)
            .get()
        assertEquals(1, scheduledInfos.size)
        assertEquals(WorkInfo.State.ENQUEUED, scheduledInfos.first().state)

        // Verify candidate evaluator ignores KEEP/VAULT and counts duplicate extras + blurry/screenshot items
        val samplePhotos = listOf(
            PhotoEntity(
                id = 1L,
                uriString = "content://media/1",
                title = "Best.jpg",
                folderName = "Camera",
                dateTakenEpochMs = 1_740_000_000_000L,
                fileSizeBytes = 2_000_000L,
                width = 4000,
                height = 3000,
                dHash = "1",
                pHash = "1",
                sharpnessScore = 92,
                laplacianVariance = 300f,
                exposureScore = 85,
                framingScore = 85,
                overallQualityScore = 90,
                duplicateClusterId = "c1",
                isBestShotInCluster = true,
                category = PhotoCategory.LANDSCAPE.name,
                triageStatus = TriageStatus.UNREVIEWED.name
            ),
            PhotoEntity(
                id = 2L,
                uriString = "content://media/2",
                title = "DupExtra.jpg",
                folderName = "Camera",
                dateTakenEpochMs = 1_740_000_001_000L,
                fileSizeBytes = 1_500_000L,
                width = 4000,
                height = 3000,
                dHash = "1",
                pHash = "1",
                sharpnessScore = 75,
                laplacianVariance = 180f,
                exposureScore = 80,
                framingScore = 80,
                overallQualityScore = 78,
                duplicateClusterId = "c1",
                isBestShotInCluster = false,
                category = PhotoCategory.LANDSCAPE.name,
                triageStatus = TriageStatus.UNREVIEWED.name
            ),
            PhotoEntity(
                id = 3L,
                uriString = "content://media/3",
                title = "Blurry.jpg",
                folderName = "Camera",
                dateTakenEpochMs = 1_740_000_002_000L,
                fileSizeBytes = 500_000L,
                width = 1920,
                height = 1080,
                dHash = "2",
                pHash = "2",
                sharpnessScore = 24,
                laplacianVariance = 15f,
                exposureScore = 60,
                framingScore = 60,
                overallQualityScore = 30,
                category = PhotoCategory.BLURRY.name,
                triageStatus = TriageStatus.UNREVIEWED.name
            ),
            PhotoEntity(
                id = 4L,
                uriString = "content://media/4",
                title = "KeptScreenshot.png",
                folderName = "Screenshots",
                dateTakenEpochMs = 1_740_000_003_000L,
                fileSizeBytes = 800_000L,
                width = 1080,
                height = 2400,
                dHash = "3",
                pHash = "3",
                sharpnessScore = 90,
                laplacianVariance = 200f,
                exposureScore = 85,
                framingScore = 85,
                overallQualityScore = 88,
                category = PhotoCategory.SCREENSHOT.name,
                triageStatus = TriageStatus.KEEP.name
            )
        )
        val summary = MaintenanceSummaryEvaluator.summarizeCleanableCandidates(samplePhotos)
        assertEquals(2, summary.cleanableCount)
        assertEquals(2_000_000L, summary.recoverableBytes)

        // Execute worker directly via TestListenableWorkerBuilder
        val worker = TestListenableWorkerBuilder<LibraryMaintenanceWorker>(context)
            .build()
        val result = worker.doWork()
        assertEquals(androidx.work.ListenableWorker.Result.success(), result)

        val updatedPrefs = BackgroundMaintenancePrefs.load(context)
        assertTrue(updatedPrefs.lastRunEpochMs > 0L)
        assertTrue(updatedPrefs.lastRunStatus.isNotBlank())

        // Disabling schedule cancels periodic work cleanly
        BackgroundMaintenanceScheduler.applySchedule(context, config.copy(enabled = false))
        val cancelledInfos = workManager
            .getWorkInfosForUniqueWork(BackgroundMaintenanceScheduler.UNIQUE_WORK_NAME)
            .get()
        assertTrue(cancelledInfos.all { it.state == WorkInfo.State.CANCELLED })
    }

    @Test
    fun focusQueryVisionPromptParsingAndReadinessGatingWorkCorrectly() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, LuminaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dao = db.luminaDao()
        val verifier = MediaIdentityVerifier(dao)
        val cacheFile = File(context.filesDir, EncryptedMediaCache.VAULT_FILE_NAME)
        cacheFile.delete()
        val cache = EncryptedMediaCache(context)
        cache.clearAnalysisCacheKeepKeys()
        val scanner = MediaScannerEngine(cache)
        val aiLayer = ByokAiAdapterLayer(context, cache)
        val repository = LuminaRepository(context, dao, cache, scanner, aiLayer, verifier)

        val samplePhoto = PhotoEntity(
            uriString = "content://media/external/images/media/9010",
            title = "IMG_YARD_9010.jpg",
            folderName = "Camera",
            dateTakenEpochMs = 1_750_000_000_000L,
            fileSizeBytes = 1_800_000L,
            width = 3000,
            height = 4000,
            dHash = "aabbccddeeff0011",
            pHash = "1100ffeeddccbbaa",
            sharpnessScore = 88,
            laplacianVariance = 260f,
            exposureScore = 84,
            framingScore = 82,
            overallQualityScore = 85,
            ocrText = "EXISTING_OCR_TEXT",
            sentimentalProtected = true,
            category = PhotoCategory.LANDSCAPE.name
        )
        val insertedId = dao.insertPhotosIgnoreConflicts(listOf(samplePhoto)).first()
        val savedPhoto = dao.getPhotoById(insertedId)!!

        // 1. Focus prompt instructs the vision model to identify the target subject cleanly
        val focusPrompt = aiLayer.buildMultimodalForensicPrompt(savedPhoto, focusQuery = "hose spigot")
        assertTrue(focusPrompt.contains("hose spigot"))
        assertTrue(focusPrompt.contains("matchesFocusQuery"))
        assertTrue(focusPrompt.contains("focusMatchReason"))

        // 2. Parsing a positive focus match merges focus keywords without wiping existing OCR or protection
        val positiveFocusJson = JSONObject(
            """
            {
              "category": "LANDSCAPE",
              "screenshotSubType": "NONE",
              "ocrText": "",
              "aiDescription": "Brass outdoor hose spigot attached to exterior brick wall",
              "semanticTags": "brick wall, brass valve, outdoor",
              "junkConfidence": 0.25,
              "junkReason": "Clear hardware reference photo",
              "sentimentalProtected": false,
              "matchesFocusQuery": true,
              "focusMatchReason": "A brass outdoor hose spigot is clearly visible."
            }
            """.trimIndent()
        )
        val parsed = aiLayer.parseJsonToInspectionResult(
            obj = positiveFocusJson,
            photo = savedPhoto,
            providerUsed = "NanoGPT (gpt-4o-mini)",
            modelUsed = "gpt-4o-mini",
            downscaledDim = "768px",
            payloadBytes = 42_000,
            tokenUsage = com.example.domain.ai.ParsedTokenUsage(200, 60, 260, TokenUsageSource.ACTUAL_FROM_PROVIDER),
            fromCache = false,
            requestSucceeded = true,
            focusQuery = "hose spigot"
        )
        assertEquals(true, parsed.matchesFocusQuery)
        assertEquals("EXISTING_OCR_TEXT", parsed.ocrText)
        assertTrue(parsed.sentimentalProtected)
        assertTrue(parsed.semanticTags.contains("hose", ignoreCase = true))
        assertTrue(parsed.semanticTags.contains("spigot", ignoreCase = true))

        // 3. LOCAL_ONLY mode never poisons cloud caches and honestly reports LOCAL_ONLY_MODE
        val rule = NaturalLanguageRuleEngine.parseNaturalLanguageToRule("hose spigot")
        aiLayer.saveConfig(
            AiAdapterConfig(
                activeProfileId = "test_prof",
                activeProfileName = "Test Profile",
                activeProvider = AiProviderType.CUSTOM_OPENAI,
                selectedModel = "gpt-4o-mini",
                customEndpointUrl = "https://example.invalid/v1/chat/completions",
                customApiKey = "sk-test-key",
                privacyMode = com.example.domain.ai.PrivacyMode.LOCAL_ONLY
            )
        )
        val localResult = aiLayer.inspectPhotoWithPolicies(savedPhoto, focusQuery = "hose spigot")
        assertFalse(localResult.auditLog.requestSucceeded)
        assertFalse(aiLayer.isPhotoFocusChecked(savedPhoto, "hose spigot"))
        val localOutcome = repository.identifyPhotosForRuleSubject(rule, listOf(savedPhoto))
        assertEquals(com.example.data.repository.RuleAiIdentificationStatus.LOCAL_ONLY_MODE, localOutcome.status)

        // 4. Switching to HYBRID with no API key reports NEEDS_API_KEY
        aiLayer.saveConfig(
            AiAdapterConfig(
                activeProfileId = "test_prof",
                activeProfileName = "Test Profile",
                activeProvider = AiProviderType.CUSTOM_OPENAI,
                selectedModel = "gpt-4o-mini",
                customEndpointUrl = "https://example.invalid/v1/chat/completions",
                customApiKey = "",
                privacyMode = com.example.domain.ai.PrivacyMode.HYBRID_SMART_TIER
            )
        )
        val noKeyOutcome = repository.identifyPhotosForRuleSubject(rule, listOf(savedPhoto))
        assertEquals(com.example.data.repository.RuleAiIdentificationStatus.NEEDS_API_KEY, noKeyOutcome.status)

        // 5. Text-only model reports VISION_NOT_SUPPORTED cleanly
        aiLayer.saveConfig(
            AiAdapterConfig(
                activeProfileId = "test_prof",
                activeProfileName = "Test Profile",
                activeProvider = AiProviderType.CUSTOM_OPENAI,
                selectedModel = "deepseek-r1",
                customEndpointUrl = "https://example.invalid/v1/chat/completions",
                customApiKey = "sk-test-key",
                privacyMode = com.example.domain.ai.PrivacyMode.HYBRID_SMART_TIER
            )
        )
        val textOnlyOutcome = repository.identifyPhotosForRuleSubject(rule, listOf(savedPhoto))
        assertEquals(com.example.data.repository.RuleAiIdentificationStatus.VISION_NOT_SUPPORTED, textOnlyOutcome.status)

        db.close()
    }
}

