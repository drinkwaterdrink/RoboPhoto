package com.example.domain.maintenance

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.R
import com.example.data.local.LuminaDatabase
import com.example.data.local.PhotoCategory
import com.example.data.local.PhotoEntity
import com.example.data.local.TriageStatus
import com.example.data.repository.LuminaRepository
import com.example.data.security.EncryptedMediaCache
import com.example.domain.ai.ByokAiAdapterLayer
import com.example.domain.scanner.MediaScannerEngine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class MaintenanceInterval(val label: String, val intervalDays: Long) {
    DAILY("Daily", 1L),
    WEEKLY("Weekly", 7L)
}

data class BackgroundMaintenanceConfig(
    val enabled: Boolean = false,
    val interval: MaintenanceInterval = MaintenanceInterval.WEEKLY,
    val requiresCharging: Boolean = true,
    val notificationsEnabled: Boolean = true,
    val alertThresholdItems: Int = 25,
    val lastRunEpochMs: Long = 0L,
    val lastNewItemsCount: Int = 0,
    val lastOcrProcessedCount: Int = 0,
    val lastCleanableItemsCount: Int = 0,
    val lastRecoverableBytes: Long = 0L,
    val lastRunStatus: String = "Not run yet"
) {
    fun formattedLastRun(): String {
        if (lastRunEpochMs <= 0L) return lastRunStatus
        val dateLabel = runCatching {
            SimpleDateFormat("MMM d • h:mm a", Locale.US).format(Date(lastRunEpochMs))
        }.getOrDefault("Recently")
        return "$dateLabel — $lastRunStatus"
    }
}

object BackgroundMaintenancePrefs {
    private const val PREFS_NAME = "robophoto_maintenance_prefs"
    private const val KEY_ENABLED = "maintenance_enabled"
    private const val KEY_INTERVAL = "maintenance_interval"
    private const val KEY_REQUIRES_CHARGING = "maintenance_requires_charging"
    private const val KEY_NOTIFICATIONS_ENABLED = "maintenance_notifications_enabled"
    private const val KEY_THRESHOLD_ITEMS = "maintenance_threshold_items"
    private const val KEY_LAST_RUN_MS = "maintenance_last_run_ms"
    private const val KEY_LAST_NEW_ITEMS = "maintenance_last_new_items"
    private const val KEY_LAST_OCR_COUNT = "maintenance_last_ocr_count"
    private const val KEY_LAST_CLEANABLE_ITEMS = "maintenance_last_cleanable_items"
    private const val KEY_LAST_RECOVERABLE_BYTES = "maintenance_last_recoverable_bytes"
    private const val KEY_LAST_STATUS = "maintenance_last_status"

    fun load(context: Context): BackgroundMaintenanceConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val intervalName = prefs.getString(KEY_INTERVAL, MaintenanceInterval.WEEKLY.name)
            ?: MaintenanceInterval.WEEKLY.name
        val parsedInterval = runCatching { MaintenanceInterval.valueOf(intervalName) }
            .getOrDefault(MaintenanceInterval.WEEKLY)
        return BackgroundMaintenanceConfig(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            interval = parsedInterval,
            requiresCharging = prefs.getBoolean(KEY_REQUIRES_CHARGING, true),
            notificationsEnabled = prefs.getBoolean(KEY_NOTIFICATIONS_ENABLED, true),
            alertThresholdItems = prefs.getInt(KEY_THRESHOLD_ITEMS, 25).coerceIn(5, 500),
            lastRunEpochMs = prefs.getLong(KEY_LAST_RUN_MS, 0L),
            lastNewItemsCount = prefs.getInt(KEY_LAST_NEW_ITEMS, 0),
            lastOcrProcessedCount = prefs.getInt(KEY_LAST_OCR_COUNT, 0),
            lastCleanableItemsCount = prefs.getInt(KEY_LAST_CLEANABLE_ITEMS, 0),
            lastRecoverableBytes = prefs.getLong(KEY_LAST_RECOVERABLE_BYTES, 0L),
            lastRunStatus = prefs.getString(KEY_LAST_STATUS, "Not run yet") ?: "Not run yet"
        )
    }

    fun save(context: Context, config: BackgroundMaintenanceConfig) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, config.enabled)
            .putString(KEY_INTERVAL, config.interval.name)
            .putBoolean(KEY_REQUIRES_CHARGING, config.requiresCharging)
            .putBoolean(KEY_NOTIFICATIONS_ENABLED, config.notificationsEnabled)
            .putInt(KEY_THRESHOLD_ITEMS, config.alertThresholdItems.coerceIn(5, 500))
            .putLong(KEY_LAST_RUN_MS, config.lastRunEpochMs)
            .putInt(KEY_LAST_NEW_ITEMS, config.lastNewItemsCount)
            .putInt(KEY_LAST_OCR_COUNT, config.lastOcrProcessedCount)
            .putInt(KEY_LAST_CLEANABLE_ITEMS, config.lastCleanableItemsCount)
            .putLong(KEY_LAST_RECOVERABLE_BYTES, config.lastRecoverableBytes)
            .putString(KEY_LAST_STATUS, config.lastRunStatus)
            .apply()
    }
}

object BackgroundMaintenanceScheduler {
    const val UNIQUE_WORK_NAME = "robophoto_periodic_library_maintenance"
    const val UNIQUE_IMMEDIATE_WORK_NAME = "robophoto_immediate_library_maintenance"

    fun applySchedule(context: Context, config: BackgroundMaintenanceConfig) {
        val appCtx = context.applicationContext
        BackgroundMaintenancePrefs.save(appCtx, config)
        val workManager = WorkManager.getInstance(appCtx)

        if (!config.enabled) {
            workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
            return
        }

        val constraints = Constraints.Builder()
            .setRequiresBatteryNotLow(true)
            .setRequiresCharging(config.requiresCharging)
            .build()

        val periodicRequest = PeriodicWorkRequestBuilder<LibraryMaintenanceWorker>(
            config.interval.intervalDays,
            TimeUnit.DAYS
        )
            .setConstraints(constraints)
            .build()

        workManager.enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            periodicRequest
        )
    }

    fun runMaintenanceNow(context: Context) {
        val appCtx = context.applicationContext
        val request = OneTimeWorkRequestBuilder<LibraryMaintenanceWorker>()
            .build()
        WorkManager.getInstance(appCtx).enqueueUniqueWork(
            UNIQUE_IMMEDIATE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }
}

object CleanupAlertNotifier {
    const val CHANNEL_ID = "robophoto_cleanup_alerts"
    const val NOTIFICATION_ID = 4102

    fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            val existing = manager.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Library Cleanup Alerts",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Notifies when background library scans find batches of duplicates or clutter to review."
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun showCleanupReadyNotification(
        context: Context,
        cleanableCount: Int,
        recoverableBytes: Long
    ): Boolean {
        if (cleanableCount <= 0 || !canPostNotifications(context)) return false
        ensureChannel(context)

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val sizeLabel = formatBytesCompact(recoverableBytes)
        val bodyText = if (recoverableBytes > 0L) {
            "$cleanableCount items (~$sizeLabel) ready in RoboPhoto for cleanup review."
        } else {
            "$cleanableCount items ready in RoboPhoto for cleanup review."
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("RoboPhoto Cleanup Ready")
            .setContentText(bodyText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .build()

        return runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
            true
        }.getOrDefault(false)
    }

    internal fun formatBytesCompact(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return when {
            mb >= 1024.0 -> String.format(Locale.US, "%.1f GB", mb / 1024.0)
            mb >= 1.0 -> String.format(Locale.US, "%.0f MB", mb)
            bytes > 0L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
            else -> "0 MB"
        }
    }
}

/**
 * Pure helper evaluating which unreviewed items qualify as actionable cleanup candidates.
 */
object MaintenanceSummaryEvaluator {
    data class CleanupCandidateSummary(
        val cleanableCount: Int,
        val recoverableBytes: Long
    )

    fun summarizeCleanableCandidates(photos: List<PhotoEntity>): CleanupCandidateSummary {
        var count = 0
        var bytes = 0L
        for (photo in photos) {
            if (photo.triageStatusEnum != TriageStatus.UNREVIEWED) continue
            val isDuplicateVariant = !photo.duplicateClusterId.isNullOrBlank() && !photo.isBestShotInCluster
            val isLowQualityOrClutter =
                photo.sharpnessScore < 42 ||
                    photo.junkConfidence >= 0.6f ||
                    photo.categoryEnum == PhotoCategory.BLURRY ||
                    photo.categoryEnum == PhotoCategory.SCREENSHOT ||
                    photo.categoryEnum == PhotoCategory.RECEIPT
            if (isDuplicateVariant || isLowQualityOrClutter) {
                count++
                bytes += photo.fileSizeBytes.coerceAtLeast(0L)
            }
        }
        return CleanupCandidateSummary(cleanableCount = count, recoverableBytes = bytes)
    }
}

class LibraryMaintenanceWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val context = applicationContext
        val currentConfig = BackgroundMaintenancePrefs.load(context)

        return@withContext try {
            val database = LuminaDatabase.getInstance(context)
            val dao = database.luminaDao()
            val encryptedCache = EncryptedMediaCache(context)
            val scannerEngine = MediaScannerEngine(encryptedCache)
            val aiAdapterLayer = ByokAiAdapterLayer(context, encryptedCache)
            val repository = LuminaRepository(
                appContext = context,
                dao = dao,
                encryptedCache = encryptedCache,
                scannerEngine = scannerEngine,
                aiAdapterLayer = aiAdapterLayer
            )

            val hasMediaPermission = scannerEngine.hasMediaStorePermission(context)
            val newlyAdded = if (hasMediaPermission) {
                repository.rescanAndClusterLibrary()
            } else {
                0
            }
            val ocrProcessed = repository.runPendingLocalOcrPass(limit = 24)
            val summary = MaintenanceSummaryEvaluator.summarizeCleanableCandidates(
                dao.getAllPhotosOnce()
            )

            val statusLabel = buildString {
                if (!hasMediaPermission) {
                    append("MediaStore permission needed for full delta scan")
                    if (ocrProcessed > 0) append(" • $ocrProcessed OCR indexed")
                } else {
                    append("+$newlyAdded new, $ocrProcessed OCR indexed, ${summary.cleanableCount} cleanable")
                }
            }

            BackgroundMaintenancePrefs.save(
                context,
                currentConfig.copy(
                    lastRunEpochMs = System.currentTimeMillis(),
                    lastNewItemsCount = newlyAdded,
                    lastOcrProcessedCount = ocrProcessed,
                    lastCleanableItemsCount = summary.cleanableCount,
                    lastRecoverableBytes = summary.recoverableBytes,
                    lastRunStatus = statusLabel
                )
            )

            if (currentConfig.notificationsEnabled &&
                summary.cleanableCount >= currentConfig.alertThresholdItems
            ) {
                CleanupAlertNotifier.showCleanupReadyNotification(
                    context = context,
                    cleanableCount = summary.cleanableCount,
                    recoverableBytes = summary.recoverableBytes
                )
            }

            Result.success()
        } catch (t: Throwable) {
            BackgroundMaintenancePrefs.save(
                context,
                currentConfig.copy(
                    lastRunEpochMs = System.currentTimeMillis(),
                    lastRunStatus = "Deferred: ${t.message ?: "temporary error"}"
                )
            )
            Result.retry()
        }
    }
}
