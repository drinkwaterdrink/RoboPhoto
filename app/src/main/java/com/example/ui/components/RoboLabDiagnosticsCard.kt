package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.CharcoalSurface
import com.example.ui.theme.SpineCyan
import com.example.ui.theme.SpineEmerald
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.util.Locale

@Composable
fun RoboLabDiagnosticsCard(
    perfSnapshot: PerformanceDiagnosticsSnapshot,
    librarySize: Int,
    onRefreshSnapshot: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    SpineCard(
        spineColor = SpineEmerald,
        containerColor = CharcoalSurface,
        modifier = modifier.testTag("robolab_performance_diagnostics_card")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Speed,
                        contentDescription = null,
                        tint = SpineEmerald,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "RoboLab Performance & Memory",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
                TelemetryPill(
                    text = "UI: ${perfSnapshot.activeUiPerformanceState}",
                    accentColor = SpineCyan
                )
            }

            val heapUsedMb = perfSnapshot.javaHeapUsedBytes / (1024 * 1024)
            val heapMaxMb = perfSnapshot.javaHeapMaxBytes / (1024 * 1024)
            val nativeMb = perfSnapshot.nativeHeapAllocatedBytes / (1024 * 1024)
            val pssMb = perfSnapshot.approxPssKb / 1024
            val coilUsedMb = perfSnapshot.coilMemoryUsedBytes.toFloat() / (1024f * 1024f)
            val coilMaxMb = perfSnapshot.coilMemoryMaxBytes.toFloat() / (1024f * 1024f)
            val thumbStats = perfSnapshot.thumbnailCacheStats
            val storyStats = perfSnapshot.storyboardCacheStats

            Text(
                text = "Java Heap: ${heapUsedMb}/${heapMaxMb} MB • Native Heap: ${nativeMb} MB • Approx PSS: ${pssMb} MB",
                style = MaterialTheme.typography.labelSmall,
                color = TextPrimary,
                modifier = Modifier.testTag("robolab_heap_summary_text")
            )
            Text(
                text = String.format(
                    Locale.US,
                    "Thumbnail Cache: %.1f / %.1f MB (%d items • %d%% hit • %d evictions)",
                    thumbStats.currentMegabytes,
                    thumbStats.maxMegabytes,
                    thumbStats.entryCount,
                    thumbStats.hitRatePercent,
                    thumbStats.evictionCount
                ),
                style = MaterialTheme.typography.labelSmall,
                color = SpineEmerald,
                modifier = Modifier.testTag("robolab_thumbnail_cache_text")
            )
            Text(
                text = String.format(
                    Locale.US,
                    "Storyboard Cache: %.1f / %.1f MB (%d strips • %d%% hit) • Coil Memory: %.1f / %.1f MB",
                    storyStats.currentMegabytes,
                    storyStats.maxMegabytes,
                    storyStats.entryCount,
                    storyStats.hitRatePercent,
                    coilUsedMb,
                    coilMaxMb
                ),
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                modifier = Modifier.testTag("robolab_storyboard_cache_text")
            )
            Text(
                text = String.format(
                    Locale.US,
                    "Active Video Players: %d • Scan Phase: %s (%d ms) • Derivation: %d ms • Jank: %.1f%% (%d/%d frames)",
                    perfSnapshot.activeVideoPlayers,
                    perfSnapshot.currentScanPhase,
                    perfSnapshot.latestScanDurationMs,
                    perfSnapshot.lastDashboardDerivationMs,
                    perfSnapshot.recentJankPercent,
                    perfSnapshot.jankyFramesCount,
                    perfSnapshot.totalFramesMeasured
                ),
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary
            )
            Text(
                text = perfSnapshot.lastDiagnosticSummary,
                style = MaterialTheme.typography.labelSmall,
                color = SpineCyan,
                modifier = Modifier.testTag("robolab_diagnostic_report_text")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        MediaCacheManager.clearAllImageCaches(context)
                        onRefreshSnapshot()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("clear_image_caches_button")
                ) {
                    Text("Clear Image Caches", style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(
                    onClick = {
                        RoboPerformanceMonitor.runDiagnosticCheck(context, librarySize)
                        onRefreshSnapshot()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("run_ui_performance_diagnostic_button")
                ) {
                    Text("Run UI Diagnostic", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
