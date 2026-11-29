package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.domain.maintenance.BackgroundMaintenancePrefs
import com.example.domain.maintenance.BackgroundMaintenanceScheduler
import com.example.domain.maintenance.MaintenanceInterval
import com.example.ui.theme.CharcoalSurface
import com.example.ui.theme.ElevatedSlate
import com.example.ui.theme.SpineAmber
import com.example.ui.theme.SpineCyan
import com.example.ui.theme.SpineEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BackgroundMaintenanceSection(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var config by remember { mutableStateOf(BackgroundMaintenancePrefs.load(context)) }
    var notificationPermissionDeniedNote by remember { mutableStateOf(false) }
    var queuedImmediateBanner by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationPermissionDeniedNote = !granted
        val updated = config.copy(notificationsEnabled = granted)
        config = updated
        BackgroundMaintenanceScheduler.applySchedule(context, updated)
    }

    fun requestAlertsToggle(enableAlerts: Boolean) {
        if (!enableAlerts) {
            notificationPermissionDeniedNote = false
            val updated = config.copy(notificationsEnabled = false)
            config = updated
            BackgroundMaintenanceScheduler.applySchedule(context, updated)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val alreadyGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!alreadyGranted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        notificationPermissionDeniedNote = false
        val updated = config.copy(notificationsEnabled = true)
        config = updated
        BackgroundMaintenanceScheduler.applySchedule(context, updated)
    }

    SpineCard(
        spineColor = SpineCyan,
        containerColor = CharcoalSurface,
        modifier = modifier.testTag("background_maintenance_card")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                        imageVector = Icons.Filled.Schedule,
                        contentDescription = null,
                        tint = SpineCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "Background Maintenance",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Periodic delta scan, local OCR indexing & cleanup alerts",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                }
                Switch(
                    checked = config.enabled,
                    onCheckedChange = { enabled ->
                        val updated = config.copy(enabled = enabled)
                        config = updated
                        BackgroundMaintenanceScheduler.applySchedule(context, updated)
                        if (enabled && updated.notificationsEnabled &&
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                        ) {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.POST_NOTIFICATIONS
                            ) == PackageManager.PERMISSION_GRANTED
                            if (!granted) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                    },
                    modifier = Modifier.testTag("background_maintenance_toggle"),
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = SpineCyan,
                        checkedTrackColor = SpineCyan.copy(alpha = 0.35f)
                    )
                )
            }

            AnimatedVisibility(visible = config.enabled) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Cadence",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        MaintenanceInterval.entries.forEach { interval ->
                            val selected = config.interval == interval
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    val updated = config.copy(interval = interval)
                                    config = updated
                                    BackgroundMaintenanceScheduler.applySchedule(context, updated)
                                },
                                label = {
                                    Text(
                                        text = interval.label,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("maintenance_interval_${interval.name.lowercase()}"),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = SpineCyan.copy(alpha = 0.2f),
                                    selectedLabelColor = SpineCyan,
                                    containerColor = ElevatedSlate,
                                    labelColor = TextSecondary
                                )
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Run only while charging",
                                style = MaterialTheme.typography.labelLarge,
                                color = TextPrimary
                            )
                            Text(
                                text = "Conserves battery during background indexing",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                        }
                        Switch(
                            checked = config.requiresCharging,
                            onCheckedChange = { chargingOnly ->
                                val updated = config.copy(requiresCharging = chargingOnly)
                                config = updated
                                BackgroundMaintenanceScheduler.applySchedule(context, updated)
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = SpineEmerald,
                                checkedTrackColor = SpineEmerald.copy(alpha = 0.35f)
                            )
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.NotificationsActive,
                                contentDescription = null,
                                tint = SpineAmber,
                                modifier = Modifier.size(16.dp)
                            )
                            Column {
                                Text(
                                    text = "Notify when cleanup builds up",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = TextPrimary
                                )
                                Text(
                                    text = "Alerts only when ${config.alertThresholdItems}+ reviewable items accumulate",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary
                                )
                            }
                        }
                        Switch(
                            checked = config.notificationsEnabled,
                            onCheckedChange = { requestAlertsToggle(it) },
                            modifier = Modifier.testTag("background_alerts_toggle"),
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = SpineAmber,
                                checkedTrackColor = SpineAmber.copy(alpha = 0.35f)
                            )
                        )
                    }

                    if (notificationPermissionDeniedNote) {
                        Text(
                            text = "Notification permission was declined; background scans will still run quietly without alerts.",
                            style = MaterialTheme.typography.labelSmall,
                            color = SpineAmber
                        )
                    }

                    if (config.notificationsEnabled) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(10, 25, 50).forEach { threshold ->
                                val selected = config.alertThresholdItems == threshold
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        val updated = config.copy(alertThresholdItems = threshold)
                                        config = updated
                                        BackgroundMaintenanceScheduler.applySchedule(context, updated)
                                    },
                                    label = {
                                        Text(
                                            text = "$threshold+ items",
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = SpineAmber.copy(alpha = 0.2f),
                                        selectedLabelColor = SpineAmber,
                                        containerColor = ElevatedSlate,
                                        labelColor = TextSecondary
                                    )
                                )
                            }
                        }
                    }
                }
            }

            Text(
                text = "Last check: ${config.formattedLastRun()}",
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted,
                modifier = Modifier.testTag("background_maintenance_status_text")
            )

            OutlinedButton(
                onClick = {
                    BackgroundMaintenanceScheduler.runMaintenanceNow(context)
                    queuedImmediateBanner = true
                    config = BackgroundMaintenancePrefs.load(context)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("run_maintenance_now_button")
            ) {
                Icon(Icons.Filled.Schedule, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (queuedImmediateBanner) "Maintenance Check Queued" else "Run Maintenance Check Now",
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}
