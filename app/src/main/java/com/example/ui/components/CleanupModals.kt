package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.PhotoEntity
import com.example.domain.ai.NaturalLanguageCleanupPlan
import com.example.domain.rules.GoalCleanupPlan
import com.example.domain.scanner.AndroidSourceMediaDeletionGateway
import com.example.ui.theme.CardBorderSlate
import com.example.ui.theme.CharcoalSurface
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElevatedSlate
import com.example.ui.theme.KeepEmerald
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SpineAmber
import com.example.ui.theme.SpineBlue
import com.example.ui.theme.SpineCoral
import com.example.ui.theme.SpineCyan
import com.example.ui.theme.SpineEmerald
import com.example.ui.theme.SpineViolet
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.viewmodel.LuminaViewModel
import java.util.Locale

/**
 * Natural-Language Cleanup Plan Sheet:
 * Converts a natural-language cleanup request into a structured, reversible preview with
 * candidate count, recoverable size, and automatic safety exclusions. Never immediately deletes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NaturalLanguageCleanupPlanSheet(
    plan: NaturalLanguageCleanupPlan,
    uninspectedAiCount: Int = plan.aiCandidateCount,
    isCloudVisionReady: Boolean = false,
    cloudVisionStatusReason: String = "",
    isAiRunning: Boolean = false,
    onIdentifyWithAi: (NaturalLanguageCleanupPlan) -> Unit = {},
    onOpenAiSettings: () -> Unit = {},
    onReviewCandidates: (NaturalLanguageCleanupPlan) -> Unit,
    onSaveAutomation: (NaturalLanguageCleanupPlan) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val breakdown = plan.protectedBreakdown

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ObsidianBg,
        scrimColor = Color.Black.copy(alpha = 0.72f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .testTag("natural_cleanup_plan_sheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Cleanup Plan",
                        style = MaterialTheme.typography.labelLarge,
                        color = SpineCyan,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = plan.title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Close", tint = TextSecondary)
                }
            }

            SpineCard(
                spineColor = ElectricBlue,
                containerColor = CharcoalSurface
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${plan.candidates.size} candidates",
                            style = MaterialTheme.typography.headlineSmall,
                            color = TextPrimary,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = plan.plainEnglishSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                    TelemetryPill(
                        text = LuminaViewModel.formatBytes(plan.recoverableBytes),
                        accentColor = KeepEmerald
                    )
                }
            }

            if (plan.requiresAiIdentification && (uninspectedAiCount > 0 || plan.candidates.isEmpty())) {
                SpineCard(
                    spineColor = if (isCloudVisionReady) SpineViolet else SpineAmber,
                    containerColor = CharcoalSurface
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AutoAwesome,
                                contentDescription = null,
                                tint = if (isCloudVisionReady) SpineViolet else SpineAmber,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Vision AI Subject Identification",
                                style = MaterialTheme.typography.titleSmall,
                                color = if (isCloudVisionReady) SpineViolet else SpineAmber,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        when {
                            uninspectedAiCount > 0 && isCloudVisionReady -> {
                                Text(
                                    text = "Matched ${plan.candidates.size} item(s) from local tags/filenames. $uninspectedAiCount item(s) haven't been inspected with Vision AI for \"${plan.prompt}\" yet.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                                val batchSize = minOf(40, uninspectedAiCount)
                                val label = if (uninspectedAiCount > 40) {
                                    "Identify with AI ($batchSize of $uninspectedAiCount)"
                                } else {
                                    "Identify with AI ($uninspectedAiCount)"
                                }
                                Button(
                                    onClick = { onIdentifyWithAi(plan) },
                                    enabled = !isAiRunning,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = SpineViolet,
                                        contentColor = Color.White
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("cleanup_plan_ai_identify_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.AutoAwesome,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = if (isAiRunning) "Identifying..." else label,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            uninspectedAiCount > 0 && !isCloudVisionReady -> {
                                Text(
                                    text = "Matched ${plan.candidates.size} item(s) from local tags/filenames. ${cloudVisionStatusReason.ifBlank { "Configure a Vision AI profile in Settings to visually identify objects like \"${plan.prompt}\"." }}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                                OutlinedButton(
                                    onClick = onOpenAiSettings,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, SpineAmber.copy(alpha = 0.65f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("cleanup_plan_ai_settings_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Settings,
                                        contentDescription = null,
                                        tint = SpineAmber,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "Configure Vision AI",
                                        color = SpineAmber,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            else -> {
                                Text(
                                    text = "All candidate items have already been checked for \"${plan.prompt}\" with 0 matches.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextMuted
                                )
                            }
                        }
                    }
                }
            }

            SpineCard(
                spineColor = SpineEmerald,
                containerColor = CharcoalSurface
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Security,
                            contentDescription = null,
                            tint = SpineEmerald,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Protected automatically:",
                            style = MaterialTheme.typography.titleSmall,
                            color = SpineEmerald,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = "• ${breakdown.receiptsCount} receipts",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextPrimary
                    )
                    Text(
                        text = "• ${breakdown.confirmationNumbersCount} confirmation numbers",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextPrimary
                    )
                    Text(
                        text = "• ${breakdown.conversationsCount} conversations",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextPrimary
                    )
                    Text(
                        text = "• ${breakdown.credentialsCount} credential screenshots",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextPrimary
                    )
                    if (breakdown.bestShotsAndFavoritesCount > 0) {
                        Text(
                            text = "• ${breakdown.bestShotsAndFavoritesCount} best shots & favorites",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimary
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { onSaveAutomation(plan) },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, SpineViolet),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("cleanup_plan_save_automation_button")
                ) {
                    Text(
                        text = "Save Automation",
                        color = SpineViolet,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                Button(
                    onClick = { onReviewCandidates(plan) },
                    enabled = plan.candidates.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("cleanup_plan_review_button")
                ) {
                    Text(
                        text = "Review ${plan.candidates.size}",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GoalPlannerSheet(
    goalTargetMb: Int,
    goalPlan: GoalCleanupPlan?,
    onUpdateTargetMb: (Int) -> Unit,
    onExecutePlanToVault: (List<PhotoEntity>) -> Unit,
    onReviewSelectedPhotos: (List<PhotoEntity>) -> Unit = onExecutePlanToVault,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showCustomSlider by remember {
        mutableStateOf(goalTargetMb !in listOf(500, 1000, 5000))
    }
    var selectedTierNumbers by remember(goalPlan) {
        mutableStateOf(
            goalPlan?.tiers
                ?.filter { it.photos.isNotEmpty() }
                ?.map { it.tierNumber }
                ?.toSet()
                ?: setOf(1, 2, 3, 4)
        )
    }

    val chosenPhotos = remember(goalPlan, selectedTierNumbers) {
        goalPlan?.tiers
            ?.filter { it.tierNumber in selectedTierNumbers }
            ?.flatMap { it.photos }
            .orEmpty()
    }
    val chosenBytes = remember(chosenPhotos) {
        chosenPhotos.sumOf { it.fileSizeBytes }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ObsidianBg,
        scrimColor = Color.Black.copy(alpha = 0.74f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .testTag("goal_planner_sheet"),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Storage,
                        contentDescription = null,
                        tint = SpineEmerald,
                        modifier = Modifier.size(24.dp)
                    )
                    Column {
                        Text(
                            text = "How much space do you want to free?",
                            style = MaterialTheme.typography.titleLarge,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Choose a goal and select which proposed groups to review",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Close", tint = TextSecondary)
                }
            }

            SpineCard(
                spineColor = SpineEmerald,
                containerColor = CharcoalSurface
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Target Space Goal",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        TelemetryPill(
                            text = if (goalTargetMb >= 1000) {
                                String.format(Locale.US, "Goal: %.1f GB", goalTargetMb / 1000.0)
                            } else {
                                "Goal: $goalTargetMb MB"
                            },
                            accentColor = SpineEmerald
                        )
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val presets = listOf(
                            500 to "500 MB",
                            1000 to "1 GB",
                            5000 to "5 GB"
                        )
                        presets.forEach { (mb, label) ->
                            FilterChip(
                                selected = !showCustomSlider && goalTargetMb == mb,
                                onClick = {
                                    showCustomSlider = false
                                    onUpdateTargetMb(mb)
                                },
                                label = {
                                    Text(
                                        text = label,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = SpineEmerald.copy(alpha = 0.22f),
                                    selectedLabelColor = SpineEmerald
                                ),
                                modifier = Modifier.testTag("goal_preset_${mb}mb")
                            )
                        }
                        FilterChip(
                            selected = showCustomSlider,
                            onClick = { showCustomSlider = true },
                            label = {
                                Text(
                                    text = "Custom",
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = SpineCyan.copy(alpha = 0.22f),
                                selectedLabelColor = SpineCyan
                            ),
                            modifier = Modifier.testTag("goal_preset_custom")
                        )
                    }

                    if (showCustomSlider) {
                        Slider(
                            value = goalTargetMb.coerceIn(50, 5000).toFloat(),
                            onValueChange = { onUpdateTargetMb(it.toInt()) },
                            valueRange = 50f..5000f,
                            colors = SliderDefaults.colors(
                                thumbColor = SpineEmerald,
                                activeTrackColor = SpineEmerald
                            ),
                            modifier = Modifier.testTag("goal_planner_slider")
                        )
                    }
                }
            }

            if (goalPlan != null) {
                Text(
                    text = "Safest Proposed Plan (Tap groups to include or exclude)",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold
                )

                goalPlan.tiers.forEach { tier ->
                    val isTierSelected = tier.tierNumber in selectedTierNumbers
                    val tierColor = when (tier.tierNumber) {
                        1 -> SpineBlue
                        2 -> SpineCoral
                        3 -> SpineCyan
                        else -> SpineAmber
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isTierSelected) CharcoalSurface else CharcoalSurface.copy(alpha = 0.55f),
                        border = BorderStroke(
                            width = if (isTierSelected) 1.5.dp else 1.dp,
                            color = if (isTierSelected) tierColor else CardBorderSlate
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selectedTierNumbers = if (isTierSelected) {
                                    selectedTierNumbers - tier.tierNumber
                                } else {
                                    selectedTierNumbers + tier.tierNumber
                                }
                            }
                            .testTag("goal_tier_card_${tier.tierNumber}")
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = if (isTierSelected) tierColor else ElevatedSlate,
                                modifier = Modifier.size(24.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    if (isTierSelected) {
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = "Selected",
                                            tint = Color(0xFF041E15),
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = tier.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${tier.photos.size} items • ${tier.description}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Text(
                                text = LuminaViewModel.formatBytes(tier.bytesRecoverable),
                                style = MaterialTheme.typography.titleSmall,
                                color = if (isTierSelected) tierColor else TextMuted,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }

                HorizontalDivider(color = CardBorderSlate)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onExecutePlanToVault(chosenPhotos)
                            onDismiss()
                        },
                        enabled = chosenPhotos.isNotEmpty(),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, CardBorderSlate),
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .testTag("execute_goal_plan_button")
                    ) {
                        Text(
                            text = "Stage to Bin (${LuminaViewModel.formatBytes(chosenBytes)})",
                            style = MaterialTheme.typography.labelLarge,
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Button(
                        onClick = {
                            onReviewSelectedPhotos(chosenPhotos)
                            onDismiss()
                        },
                        enabled = chosenPhotos.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = SpineEmerald),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1.15f)
                            .height(52.dp)
                            .testTag("review_goal_plan_button")
                    ) {
                        Text(
                            text = "Review ${chosenPhotos.size} Items",
                            style = MaterialTheme.typography.titleSmall,
                            color = Color(0xFF041E15),
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
fun TwoStepPermanentDeleteDialog(
    vaultPhotos: List<PhotoEntity>,
    totalRecoverableBytes: Long,
    onConfirmPermanentDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    var safetyAcknowledged by remember { mutableStateOf(false) }
    val pickerCount = remember(vaultPhotos) {
        vaultPhotos.count { photo ->
            val parsed = runCatching { android.net.Uri.parse(photo.uriString) }.getOrNull()
            parsed != null && AndroidSourceMediaDeletionGateway.isPhotoPickerUri(parsed)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CharcoalSurface,
        titleContentColor = TextPrimary,
        textContentColor = TextSecondary,
        title = {
            Text(
                text = "Permanently Delete ${vaultPhotos.size} Item(s)?",
                style = MaterialTheme.typography.titleLarge,
                color = TextPrimary,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "This will permanently remove ${vaultPhotos.size} item(s) (${LuminaViewModel.formatBytes(totalRecoverableBytes)}) from your device storage. Android may prompt you once more to confirm OS deletion.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )

                val previewNames = vaultPhotos.take(3).joinToString(", ") { it.title }
                if (previewNames.isNotBlank()) {
                    Text(
                        text = if (vaultPhotos.size > 3) {
                            "Including: $previewNames (+${vaultPhotos.size - 3} more)"
                        } else {
                            "Item(s): $previewNames"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (pickerCount > 0) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = ElevatedSlate,
                        border = BorderStroke(1.dp, SpineAmber.copy(alpha = 0.6f))
                    ) {
                        Text(
                            text = "$pickerCount item(s) came from Android's Photo Picker (read-only). Android blocks 3rd-party apps from deleting Photo Picker originals, so they will offer index removal instead.",
                            style = MaterialTheme.typography.labelSmall,
                            color = SpineAmber,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ElevatedSlate,
                    border = BorderStroke(
                        1.dp,
                        if (safetyAcknowledged) SpineCoral else CardBorderSlate
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { safetyAcknowledged = !safetyAcknowledged }
                        .testTag("two_step_safety_checkbox")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Checkbox(
                            checked = safetyAcknowledged,
                            onCheckedChange = { safetyAcknowledged = it },
                            colors = CheckboxDefaults.colors(
                                checkedColor = SpineCoral,
                                uncheckedColor = TextSecondary
                            )
                        )
                        Text(
                            text = "I have reviewed these ${vaultPhotos.size} item(s) and want to delete them permanently.",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirmPermanentDelete,
                enabled = safetyAcknowledged,
                colors = ButtonDefaults.buttonColors(
                    containerColor = SpineCoral,
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("confirm_permanent_delete_button")
            ) {
                Text("Delete Permanently", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.height(48.dp)
            ) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}
