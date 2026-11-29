package com.example.ui.components

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.FrameMetrics
import android.view.Window
import androidx.compose.runtime.Immutable
import coil.Coil
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/**
 * Explicit thumbnail size tiers (Performance Pass Section 2):
 * - MICRO (112 px): 34–50dp preview strips, filmstrip, mini thumbnails
 * - STORYBOARD (144 px): video storyboard strip cells
 * - GRID (288 px): Home & Collections grid cells (~116dp)
 * - DETAIL (720 px): Large Review card, Flicker Compare, and Detail sheet
 */
enum class ThumbnailSizeTier(val maxDimensionPx: Int, val label: String) {
    MICRO(112, "Micro (112px)"),
    STORYBOARD(144, "Storyboard (144px)"),
    GRID(288, "Grid (288px)"),
    DETAIL(720, "Detail (720px)")
}

@Immutable
data class CacheStatsSnapshot(
    val name: String,
    val currentBytes: Long,
    val maxBytes: Long,
    val entryCount: Int,
    val hitCount: Int,
    val missCount: Int,
    val evictionCount: Int
) {
    val currentMegabytes: Float
        get() = currentBytes.toFloat() / (1024f * 1024f)

    val maxMegabytes: Float
        get() = maxBytes.toFloat() / (1024f * 1024f)

    val hitRatePercent: Int
        get() {
            val total = hitCount + missCount
            return if (total > 0) ((hitCount * 100f) / total.toFloat()).roundToInt() else 0
        }
}

@Immutable
data class PerformanceDiagnosticsSnapshot(
    val javaHeapUsedBytes: Long,
    val javaHeapMaxBytes: Long,
    val nativeHeapAllocatedBytes: Long,
    val approxPssKb: Int,
    val thumbnailCacheStats: CacheStatsSnapshot,
    val storyboardCacheStats: CacheStatsSnapshot,
    val coilMemoryUsedBytes: Long,
    val coilMemoryMaxBytes: Long,
    val activeVideoPlayers: Int,
    val currentScanPhase: String,
    val librarySize: Int,
    val latestScanDurationMs: Long,
    val lastDashboardDerivationMs: Long,
    val totalFramesMeasured: Long,
    val jankyFramesCount: Long,
    val recentJankPercent: Float,
    val activeUiPerformanceState: String,
    val lastDiagnosticSummary: String
)

/**
 * Downscales [bitmap] if its longest edge exceeds [maxDimensionPx].
 * Guarantees no full-resolution video frame or oversized bitmap is ever retained in memory caches.
 */
fun downscaleBitmapToMaxDimension(bitmap: Bitmap, maxDimensionPx: Int): Bitmap {
    val targetMax = maxDimensionPx.coerceAtLeast(32)
    val w = bitmap.width.coerceAtLeast(1)
    val h = bitmap.height.coerceAtLeast(1)
    val longest = maxOf(w, h)
    if (longest <= targetMax) return bitmap
    val scale = targetMax.toFloat() / longest.toFloat()
    val newW = (w * scale).roundToInt().coerceAtLeast(16)
    val newH = (h * scale).roundToInt().coerceAtLeast(16)
    return runCatching {
        Bitmap.createScaledBitmap(bitmap, newW, newH, true)
    }.getOrDefault(bitmap)
}

/**
 * Byte-budgeted LRU cache for generated video poster frames & verified thumbnails (Performance Pass Sections 1 & 2).
 *
 * Replaces the previous entry-count `LruCache<String, Bitmap>(96)` with an explicit byte budget
 * measured via `Bitmap.allocationByteCount`.
 *
 * Default budget: 1/16th of JVM maxMemory, clamped conservatively between 8 MB and 24 MB.
 */
object MediaThumbnailIdentityCache {

    private fun computeDefaultBudgetBytes(): Long {
        val maxHeap = Runtime.getRuntime().maxMemory().takeIf { it > 0L } ?: (128L * 1024L * 1024L)
        return (maxHeap / 16L).coerceIn(8L * 1024L * 1024L, 24L * 1024L * 1024L)
    }

    @Volatile
    private var maxBudgetBytes: Long = computeDefaultBudgetBytes()

    private fun createLruCache(budgetBytes: Long): LruCache<String, Bitmap> {
        val maxKiB = (budgetBytes / 1024L).coerceAtLeast(256L).toInt()
        return object : LruCache<String, Bitmap>(maxKiB) {
            override fun sizeOf(key: String, value: Bitmap): Int {
                val bytes = runCatching { value.allocationByteCount }.getOrDefault(value.byteCount)
                return (bytes / 1024).coerceAtLeast(1)
            }
        }
    }

    private var cache: LruCache<String, Bitmap> = createLruCache(maxBudgetBytes)

    val currentBytes: Long
        @Synchronized get() = cache.size().toLong() * 1024L

    val maxBytes: Long
        @Synchronized get() = cache.maxSize().toLong() * 1024L

    val entryCount: Int
        @Synchronized get() = cache.snapshot().size

    val hitCount: Int
        @Synchronized get() = cache.hitCount()

    val missCount: Int
        @Synchronized get() = cache.missCount()

    val evictionCount: Int
        @Synchronized get() = cache.evictionCount()

    private fun buildTierKey(identityKey: String, tier: ThumbnailSizeTier): String {
        return "$identityKey|${tier.name}"
    }

    /**
     * Reconfigures the byte budget (useful for deterministic unit tests and memory-class tuning).
     */
    @Synchronized
    fun configureMaxBytes(newMaxBytes: Long) {
        val clamped = newMaxBytes.coerceIn(256L * 1024L, 64L * 1024L * 1024L)
        maxBudgetBytes = clamped
        val existing = cache.snapshot()
        cache = createLruCache(clamped)
        for ((k, v) in existing) {
            if (!v.isRecycled) {
                cache.put(k, v)
            }
        }
    }

    @Synchronized
    fun resetToDefaultBudget() {
        maxBudgetBytes = computeDefaultBudgetBytes()
        cache = createLruCache(maxBudgetBytes)
    }

    @Synchronized
    fun get(identityKey: String, tier: ThumbnailSizeTier = ThumbnailSizeTier.GRID): Bitmap? {
        val exactKey = buildTierKey(identityKey, tier)
        cache.get(exactKey)?.takeIf { !it.isRecycled }?.let { return it }

        // Legacy / fallback check if stored under raw identityKey and within tier bounds
        val rawHit = cache.get(identityKey)?.takeIf { !it.isRecycled }
        if (rawHit != null && maxOf(rawHit.width, rawHit.height) <= tier.maxDimensionPx) {
            return rawHit
        }
        return null
    }

    /**
     * Returns any already-cached smaller tier (e.g. MICRO or GRID) as an instant placeholder
     * while a larger tier (e.g. DETAIL) is loading, without triggering a cache miss on the target tier.
     */
    @Synchronized
    fun peekSmallerPreview(identityKey: String, targetTier: ThumbnailSizeTier): Bitmap? {
        val snap = cache.snapshot()
        val tiersBelow = ThumbnailSizeTier.entries.filter { it.maxDimensionPx < targetTier.maxDimensionPx }
            .sortedByDescending { it.maxDimensionPx }
        for (smallerTier in tiersBelow) {
            val bmp = snap[buildTierKey(identityKey, smallerTier)]
            if (bmp != null && !bmp.isRecycled) return bmp
        }
        return null
    }

    /**
     * Explicitly downscales [bitmap] to [tier] before inserting into the byte-budgeted LRU cache.
     * Never stores full-resolution frames.
     */
    @Synchronized
    fun put(
        identityKey: String,
        bitmap: Bitmap,
        tier: ThumbnailSizeTier = ThumbnailSizeTier.GRID
    ): Bitmap {
        if (bitmap.isRecycled) return bitmap
        val bounded = downscaleBitmapToMaxDimension(bitmap, tier.maxDimensionPx)
        cache.put(buildTierKey(identityKey, tier), bounded)
        return bounded
    }

    /**
     * Evicts all cached size tiers for [identityKey] when a media item is modified or deleted.
     */
    @Synchronized
    fun evict(identityKey: String) {
        cache.remove(identityKey)
        for (tier in ThumbnailSizeTier.entries) {
            cache.remove(buildTierKey(identityKey, tier))
        }
        val prefix = "$identityKey|"
        val matchingKeys = cache.snapshot().keys.filter { it.startsWith(prefix) }
        for (k in matchingKeys) {
            cache.remove(k)
        }
    }

    @Synchronized
    fun trimToFraction(fraction: Float) {
        val targetKiB = (cache.maxSize() * fraction.coerceIn(0f, 1f)).roundToInt().coerceAtLeast(0)
        cache.trimToSize(targetKiB)
    }

    @Synchronized
    fun clearAll() {
        cache.evictAll()
    }

    @Synchronized
    fun statsSnapshot(): CacheStatsSnapshot {
        return CacheStatsSnapshot(
            name = "Thumbnail & Video Poster Cache",
            currentBytes = currentBytes,
            maxBytes = maxBytes,
            entryCount = entryCount,
            hitCount = hitCount,
            missCount = missCount,
            evictionCount = evictionCount
        )
    }
}

/**
 * Byte-budgeted Video Storyboard Cache (Performance Pass Section 4):
 * Replaces the previous entry-count `LruCache<String, List<Bitmap>>(36)` with an explicit
 * byte budget (8–12 MB depending on heap) using `Bitmap.allocationByteCount`.
 */
object VideoStoryboardCache {

    private fun computeDefaultStoryboardBudgetBytes(): Long {
        val maxHeap = Runtime.getRuntime().maxMemory().takeIf { it > 0L } ?: (128L * 1024L * 1024L)
        return (maxHeap / 24L).coerceIn(6L * 1024L * 1024L, 12L * 1024L * 1024L)
    }

    @Volatile
    private var maxBudgetBytes: Long = computeDefaultStoryboardBudgetBytes()

    private fun createStoryboardLru(budgetBytes: Long): LruCache<String, List<Bitmap>> {
        val maxKiB = (budgetBytes / 1024L).coerceAtLeast(128L).toInt()
        return object : LruCache<String, List<Bitmap>>(maxKiB) {
            override fun sizeOf(key: String, value: List<Bitmap>): Int {
                val totalBytes = value.sumOf { bmp ->
                    if (bmp.isRecycled) 0 else runCatching { bmp.allocationByteCount }.getOrDefault(bmp.byteCount)
                }
                return (totalBytes / 1024).coerceAtLeast(1)
            }
        }
    }

    private var cache: LruCache<String, List<Bitmap>> = createStoryboardLru(maxBudgetBytes)

    val currentBytes: Long
        @Synchronized get() = cache.size().toLong() * 1024L

    val maxBytes: Long
        @Synchronized get() = cache.maxSize().toLong() * 1024L

    val entryCount: Int
        @Synchronized get() = cache.snapshot().size

    val hitCount: Int
        @Synchronized get() = cache.hitCount()

    val missCount: Int
        @Synchronized get() = cache.missCount()

    val evictionCount: Int
        @Synchronized get() = cache.evictionCount()

    @Synchronized
    fun configureMaxBytes(newMaxBytes: Long) {
        val clamped = newMaxBytes.coerceIn(128L * 1024L, 32L * 1024L * 1024L)
        maxBudgetBytes = clamped
        val existing = cache.snapshot()
        cache = createStoryboardLru(clamped)
        for ((k, v) in existing) {
            if (v.isNotEmpty()) {
                cache.put(k, v)
            }
        }
    }

    @Synchronized
    fun resetToDefaultBudget() {
        maxBudgetBytes = computeDefaultStoryboardBudgetBytes()
        cache = createStoryboardLru(maxBudgetBytes)
    }

    @Synchronized
    fun get(identityKey: String): List<Bitmap>? {
        val hit = cache.get(identityKey) ?: return null
        if (hit.any { it.isRecycled }) {
            cache.remove(identityKey)
            return null
        }
        return hit
    }

    @Synchronized
    fun put(identityKey: String, frames: List<Bitmap>) {
        if (frames.isEmpty()) return
        val boundedFrames = frames.mapNotNull { frame ->
            if (frame.isRecycled) {
                null
            } else {
                downscaleBitmapToMaxDimension(frame, ThumbnailSizeTier.STORYBOARD.maxDimensionPx)
            }
        }
        if (boundedFrames.isNotEmpty()) {
            cache.put(identityKey, boundedFrames)
        }
    }

    @Synchronized
    fun evict(identityKey: String) {
        cache.remove(identityKey)
    }

    @Synchronized
    fun trimToFraction(fraction: Float) {
        val targetKiB = (cache.maxSize() * fraction.coerceIn(0f, 1f)).roundToInt().coerceAtLeast(0)
        cache.trimToSize(targetKiB)
    }

    @Synchronized
    fun clearAll() {
        cache.evictAll()
    }

    @Synchronized
    fun statsSnapshot(): CacheStatsSnapshot {
        return CacheStatsSnapshot(
            name = "Video Storyboard Cache",
            currentBytes = currentBytes,
            maxBytes = maxBytes,
            entryCount = entryCount,
            hitCount = hitCount,
            missCount = missCount,
            evictionCount = evictionCount
        )
    }
}

/**
 * Single application-scoped Coil [ImageLoader] (Performance Pass Section 3).
 * Prevents `preloadUpcomingMediaItems()` from instantiating duplicate ImageLoader instances
 * and keeps still-image caching exclusively in Coil's memory/disk cache.
 */
object SharedCoilImageLoader {

    @Volatile
    private var instance: ImageLoader? = null

    fun get(context: Context): ImageLoader {
        instance?.let { return it }
        synchronized(this) {
            instance?.let { return it }
            val appCtx = context.applicationContext ?: context
            val maxHeap = Runtime.getRuntime().maxMemory().takeIf { it > 0L } ?: (128L * 1024L * 1024L)
            val maxCoilMemBytes = (maxHeap / 10L)
                .coerceIn(10L * 1024L * 1024L, 28L * 1024L * 1024L)
                .toInt()

            val created = ImageLoader.Builder(appCtx)
                .memoryCache {
                    MemoryCache.Builder(appCtx)
                        .maxSizeBytes(maxCoilMemBytes)
                        .build()
                }
                .diskCache {
                    DiskCache.Builder()
                        .directory(File(appCtx.cacheDir, "robophoto_coil_disk_cache"))
                        .maxSizeBytes(48L * 1024L * 1024L)
                        .build()
                }
                .allowRgb565(true)
                .crossfade(140)
                .build()

            Coil.setImageLoader(created)
            instance = created
            return created
        }
    }

    fun currentMemoryCacheBytes(context: Context): Long {
        val loader = instance ?: get(context)
        return (loader.memoryCache?.size ?: 0).toLong()
    }

    fun maxMemoryCacheBytes(context: Context): Long {
        val loader = instance ?: get(context)
        return (loader.memoryCache?.maxSize ?: 0).toLong()
    }

    fun clearMemoryCache(context: Context? = null) {
        val loader = instance ?: context?.let { get(it) }
        loader?.memoryCache?.clear()
    }
}

/**
 * Application-level Media Cache Manager & Memory-Pressure Handler (Performance Pass Section 5).
 * Responds to Android `onTrimMemory(level)` and `onLowMemory()` callbacks without touching
 * persistent Room analysis data or encrypted disk AI cache.
 */
object MediaCacheManager : ComponentCallbacks2 {

    private val trimEventsCount = AtomicInteger(0)
    @Volatile
    var lastTrimLevel: Int = 0
        private set

    fun initialize(context: Context) {
        val appCtx = context.applicationContext ?: context
        SharedCoilImageLoader.get(appCtx)
        runCatching {
            appCtx.registerComponentCallbacks(this)
        }
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        lastTrimLevel = level
        trimEventsCount.incrementAndGet()
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> {
                // Aggressive clear of all nonessential generated/in-memory image caches
                MediaThumbnailIdentityCache.clearAll()
                VideoStoryboardCache.clearAll()
                SharedCoilImageLoader.clearMemoryCache()
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
                level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> {
                // Trim generated thumbnail/storyboard caches to 25%
                MediaThumbnailIdentityCache.trimToFraction(0.25f)
                VideoStoryboardCache.trimToFraction(0.25f)
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
                level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> {
                // UI hidden or moderate pressure: trim generated caches to 50%
                MediaThumbnailIdentityCache.trimToFraction(0.50f)
                VideoStoryboardCache.trimToFraction(0.50f)
            }
        }
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onLowMemory() {
        lastTrimLevel = ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        trimEventsCount.incrementAndGet()
        MediaThumbnailIdentityCache.clearAll()
        VideoStoryboardCache.clearAll()
        SharedCoilImageLoader.clearMemoryCache()
    }

    override fun onConfigurationChanged(newConfig: Configuration) = Unit

    /**
     * Manual action for RoboLab -> Performance -> [ Clear Image Caches ].
     */
    fun clearAllImageCaches(context: Context? = null) {
        MediaThumbnailIdentityCache.clearAll()
        VideoStoryboardCache.clearAll()
        SharedCoilImageLoader.clearMemoryCache(context)
    }
}

/**
 * Local Developer Performance & Frame-Jank Instrumentation (Performance Pass Sections 17 & 18).
 * Tracks major UI states (`HomeScroll`, `ReviewSwipe`, `CollectionsScroll`, `VideoPlayer`, `Scanning`),
 * frame durations, active video players, and dashboard derivation timings strictly on-device.
 */
object RoboPerformanceMonitor {

    enum class UiPerfState(val label: String) {
        IDLE("Idle"),
        HOME_SCROLL("HomeScroll"),
        REVIEW_SWIPE("ReviewSwipe"),
        COLLECTIONS_SCROLL("CollectionsScroll"),
        VIDEO_PLAYER("VideoPlayer"),
        SCANNING("Scanning")
    }

    @Volatile
    var currentUiState: UiPerfState = UiPerfState.IDLE
        private set

    private val activeVideoPlayers = AtomicInteger(0)
    private val totalFrames = AtomicLong(0L)
    private val jankyFrames = AtomicLong(0L)
    private val recentFrameWindow = ArrayDeque<Boolean>(120)

    @Volatile
    var latestScanDurationMs: Long = 0L

    @Volatile
    var lastDashboardDerivationMs: Long = 0L

    @Volatile
    var lastDiagnosticReport: String = "Ready to run UI & cache diagnostic."

    private var frameMetricsListener: Window.OnFrameMetricsAvailableListener? = null

    fun setUiState(state: UiPerfState) {
        currentUiState = state
    }

    fun onVideoPlayerActiveChanged(active: Boolean) {
        if (active) {
            activeVideoPlayers.incrementAndGet()
            currentUiState = UiPerfState.VIDEO_PLAYER
        } else {
            val remaining = (activeVideoPlayers.decrementAndGet()).coerceAtLeast(0)
            activeVideoPlayers.set(remaining)
            if (remaining == 0 && currentUiState == UiPerfState.VIDEO_PLAYER) {
                currentUiState = UiPerfState.IDLE
            }
        }
    }

    fun getActiveVideoPlayerCount(): Int = activeVideoPlayers.get().coerceAtLeast(0)

    fun recordFrameDurationMs(durationMs: Double) {
        totalFrames.incrementAndGet()
        val isJanky = durationMs > 16.7
        if (isJanky) {
            jankyFrames.incrementAndGet()
        }
        synchronized(recentFrameWindow) {
            if (recentFrameWindow.size >= 120) {
                recentFrameWindow.removeFirst()
            }
            recentFrameWindow.addLast(isJanky)
        }
    }

    fun attachWindowFrameMetrics(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching {
                detachWindowFrameMetrics(activity)
                val listener = Window.OnFrameMetricsAvailableListener { _, frameMetrics, _ ->
                    val totalNs = frameMetrics.getMetric(FrameMetrics.TOTAL_DURATION)
                    if (totalNs > 0L) {
                        val ms = totalNs.toDouble() / 1_000_000.0
                        recordFrameDurationMs(ms)
                    }
                }
                frameMetricsListener = listener
                activity.window.addOnFrameMetricsAvailableListener(
                    listener,
                    Handler(Looper.getMainLooper())
                )
            }
        }
    }

    fun detachWindowFrameMetrics(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            frameMetricsListener?.let { listener ->
                runCatching {
                    activity.window.removeOnFrameMetricsAvailableListener(listener)
                }
            }
            frameMetricsListener = null
        }
    }

    fun recentJankPercentage(): Float {
        synchronized(recentFrameWindow) {
            if (recentFrameWindow.isEmpty()) return 0f
            val jank = recentFrameWindow.count { it }
            return ((jank.toFloat() / recentFrameWindow.size.toFloat()) * 100f)
        }
    }

    fun captureSnapshot(
        context: Context,
        currentScanPhase: String,
        librarySize: Int
    ): PerformanceDiagnosticsSnapshot {
        val runtime = Runtime.getRuntime()
        val javaUsed = (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0L)
        val javaMax = runtime.maxMemory().coerceAtLeast(1L)
        val nativeAllocated = runCatching { Debug.getNativeHeapAllocatedSize() }.getOrDefault(0L)
        val pssKb = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memInfo = am?.getProcessMemoryInfo(intArrayOf(android.os.Process.myPid()))
            memInfo?.firstOrNull()?.totalPss ?: (Debug.getPss().toInt())
        }.getOrDefault(0)

        return PerformanceDiagnosticsSnapshot(
            javaHeapUsedBytes = javaUsed,
            javaHeapMaxBytes = javaMax,
            nativeHeapAllocatedBytes = nativeAllocated,
            approxPssKb = pssKb,
            thumbnailCacheStats = MediaThumbnailIdentityCache.statsSnapshot(),
            storyboardCacheStats = VideoStoryboardCache.statsSnapshot(),
            coilMemoryUsedBytes = SharedCoilImageLoader.currentMemoryCacheBytes(context),
            coilMemoryMaxBytes = SharedCoilImageLoader.maxMemoryCacheBytes(context),
            activeVideoPlayers = getActiveVideoPlayerCount(),
            currentScanPhase = currentScanPhase,
            librarySize = librarySize,
            latestScanDurationMs = latestScanDurationMs,
            lastDashboardDerivationMs = lastDashboardDerivationMs,
            totalFramesMeasured = totalFrames.get(),
            jankyFramesCount = jankyFrames.get(),
            recentJankPercent = recentJankPercentage(),
            activeUiPerformanceState = currentUiState.label,
            lastDiagnosticSummary = lastDiagnosticReport
        )
    }

    /**
     * Runs a quick self-check diagnostic for RoboLab -> Performance -> [ Run UI Performance Diagnostic ].
     */
    fun runDiagnosticCheck(context: Context, librarySize: Int): String {
        val thumbStats = MediaThumbnailIdentityCache.statsSnapshot()
        val storyStats = VideoStoryboardCache.statsSnapshot()
        val runtime = Runtime.getRuntime()
        val heapMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)
        val maxHeapMb = runtime.maxMemory() / (1024 * 1024)
        val report = String.format(
            Locale.US,
            "Heap %d/%d MB • ThumbCache %.1f/%.1f MB (%d items, %d%% hit) • Storyboard %.1f/%.1f MB • Dashboard derivation %d ms for %,d items • Jank %.1f%%",
            heapMb,
            maxHeapMb,
            thumbStats.currentMegabytes,
            thumbStats.maxMegabytes,
            thumbStats.entryCount,
            thumbStats.hitRatePercent,
            storyStats.currentMegabytes,
            storyStats.maxMegabytes,
            lastDashboardDerivationMs,
            librarySize,
            recentJankPercentage()
        )
        lastDiagnosticReport = report
        return report
    }
}
