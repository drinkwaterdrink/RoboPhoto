package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.PhotoEntity
import com.example.domain.scanner.FailedDeletionItem
import com.example.ui.components.PhotoThumbnailView
import com.example.ui.theme.CardBorderSlate
import com.example.ui.theme.CharcoalSurface
import com.example.ui.theme.DestructiveRed
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElevatedSlate
import com.example.ui.theme.KeepEmerald
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.RoboCard
import com.example.ui.theme.RoboHaptics
import com.example.ui.theme.RoboPill
import com.example.ui.theme.RoboProgressNumber
import com.example.ui.theme.SpineAmber
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.roboPressScale
import com.example.ui.viewmodel.LuminaUiState
import com.example.ui.viewmodel.LuminaViewModel

private enum class ReviewBinSortOrder(val label: String) {
    LARGEST("Largest"),
    NEWEST("Newest"),
    NAME("Name")
}

/**
 * Reassuring Review Bin UX:
 * - Supports multi-select, single-item delete/restore, sorting, and two-step confirmation.
 * - Renders verified OS-confirmed deletion receipts AND actionable failure diagnostics when any
 *   item cannot be deleted (e.g., read-only Photo Picker references or permission denial).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VaultScreen(
    uiState: LuminaUiState,
    onRestorePhotos: (List<PhotoEntity>) -> Unit,
    onRequestPermanentDeleteModal: (List<PhotoEntity>) -> Unit,
    onRemoveUnremovableReferences: (List<FailedDeletionItem>) -> Unit,
    onDismissDeletionResult: () -> Unit,
    onInspectPhoto: (PhotoEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val binPhotos = uiState.vaultPhotos
    val recoverableBytes = uiState.vaultRecoverableBytes
    val lastDeletion = uiState.lastDeletionResult
    val haptic = LocalHapticFeedback.current

    var sortOrder by rememberSaveable { mutableStateOf(ReviewBinSortOrder.LARGEST) }
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }

    val sortedPhotos = remember(binPhotos, sortOrder) {
        when (sortOrder) {
            ReviewBinSortOrder.LARGEST -> binPhotos.sortedByDescending { it.fileSizeBytes }
            ReviewBinSortOrder.NEWEST -> binPhotos.sortedByDescending { it.dateTakenEpochMs }
            ReviewBinSortOrder.NAME -> binPhotos.sortedBy { it.title.lowercase() }
        }
    }

    val activeIdSet = remember(binPhotos) { binPhotos.map { it.id }.toSet() }
    val effectiveSelectedIds = remember(selectedIds, activeIdSet) {
        selectedIds.intersect(activeIdSet)
    }
    val selectedPhotos = remember(sortedPhotos, effectiveSelectedIds) {
        sortedPhotos.filter { it.id in effectiveSelectedIds }
    }
    val targetPhotos = if (selectedPhotos.isNotEmpty()) selectedPhotos else sortedPhotos
    val targetBytes = remember(targetPhotos) { targetPhotos.sumOf { it.fileSizeBytes } }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .align(Alignment.TopCenter),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Verified OS-Confirmed Recovery Receipt Banner
            if (lastDeletion != null && (lastDeletion.confirmedDeletedCount > 0 || lastDeletion.referenceRemovedCount > 0)) {
                item(key = "verified_permanent_delete_receipt") {
                    RoboCard(
                        containerColor = CharcoalSurface,
                        borderColor = KeepEmerald.copy(alpha = 0.55f),
                        modifier = Modifier.testTag("verified_deletion_receipt_card")
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = KeepEmerald.copy(alpha = 0.16f),
                                modifier = Modifier.size(42.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Filled.CheckCircle,
                                        contentDescription = null,
                                        tint = KeepEmerald,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                if (lastDeletion.confirmedDeletedCount > 0) {
                                    RoboProgressNumber(
                                        targetValue = lastDeletion.confirmedFreedBytes,
                                        formatter = { bytes -> "${LuminaViewModel.formatBytes(bytes)} actually recovered" },
                                        style = MaterialTheme.typography.titleLarge,
                                        color = KeepEmerald,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                    Text(
                                        text = "${lastDeletion.confirmedDeletedCount} item(s) permanently deleted from device storage.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary
                                    )
                                } else {
                                    Text(
                                        text = "${lastDeletion.referenceRemovedCount} reference(s) removed from Bin",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = KeepEmerald,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Read-only Photo Picker or missing-file references were cleared from RoboPhoto's index.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary
                                    )
                                }
                            }
                            if (lastDeletion.failedCount == 0) {
                                IconButton(
                                    onClick = onDismissDeletionResult,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "Dismiss receipt",
                                        tint = TextSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Actionable Failure Diagnostics Card (never silently drop failure reasons)
            if (lastDeletion != null && lastDeletion.failedCount > 0) {
                item(key = "permanent_delete_failure_diagnostics") {
                    val removableRefs = remember(lastDeletion.failedItems) {
                        lastDeletion.failedItems.filter { it.isReadOnlyReference || it.isMissingSource }
                    }
                    RoboCard(
                        containerColor = CharcoalSurface,
                        borderColor = SpineAmber.copy(alpha = 0.7f),
                        modifier = Modifier.testTag("deletion_failure_diagnostics_card")
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Warning,
                                        contentDescription = null,
                                        tint = SpineAmber,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Text(
                                        text = "${lastDeletion.failedCount} item(s) could not be deleted",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = TextPrimary,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                IconButton(
                                    onClick = onDismissDeletionResult,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "Dismiss deletion notice",
                                        tint = TextSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            lastDeletion.failedItems.take(4).forEach { failed ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = ElevatedSlate,
                                    border = BorderStroke(1.dp, CardBorderSlate),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = failed.title,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = TextPrimary,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = failed.reason,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = TextSecondary
                                        )
                                    }
                                }
                            }

                            if (lastDeletion.failedItems.size > 4) {
                                Text(
                                    text = "+${lastDeletion.failedItems.size - 4} more item(s) retained safely in Review Bin.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextMuted
                                )
                            }

                            if (removableRefs.isNotEmpty()) {
                                OutlinedButton(
                                    onClick = {
                                        RoboHaptics.explicitAction(haptic)
                                        onRemoveUnremovableReferences(removableRefs)
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, SpineAmber.copy(alpha = 0.65f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("remove_unremovable_references_button")
                                ) {
                                    Text(
                                        text = "Remove ${removableRefs.size} Read-Only / Missing Reference(s) from Bin",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = SpineAmber,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item(key = "review_bin_header") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = CharcoalSurface),
                    border = BorderStroke(1.dp, CardBorderSlate)
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Review Bin",
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = if (selectedPhotos.isNotEmpty()) {
                                        "${selectedPhotos.size} of ${binPhotos.size} selected • ${LuminaViewModel.formatBytes(targetBytes)}"
                                    } else {
                                        "${binPhotos.size} items • ${LuminaViewModel.formatBytes(recoverableBytes)}"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = TextSecondary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            RoboPill(
                                text = "Staged Safely",
                                accentColor = KeepEmerald
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = ElevatedSlate,
                            border = BorderStroke(1.dp, CardBorderSlate)
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Security,
                                    contentDescription = null,
                                    tint = ElectricBlue,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Nothing here is permanently deleted until you confirm.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        if (binPhotos.isNotEmpty()) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ReviewBinSortOrder.entries.forEach { order ->
                                    val active = sortOrder == order
                                    FilterChip(
                                        selected = active,
                                        onClick = { sortOrder = order },
                                        label = {
                                            Text(
                                                text = order.label,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = ElectricBlue.copy(alpha = 0.18f),
                                            selectedLabelColor = ElectricBlue
                                        )
                                    )
                                }
                                FilterChip(
                                    selected = selectedPhotos.size == binPhotos.size && binPhotos.isNotEmpty(),
                                    onClick = {
                                        selectedIds = if (selectedPhotos.size == binPhotos.size) {
                                            emptySet()
                                        } else {
                                            binPhotos.map { it.id }.toSet()
                                        }
                                    },
                                    label = {
                                        Text(
                                            text = if (selectedPhotos.size == binPhotos.size) "Clear Selection" else "Select All",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    },
                                    modifier = Modifier.testTag("vault_select_all_chip")
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        RoboHaptics.explicitAction(haptic)
                                        onRestorePhotos(targetPhotos)
                                        selectedIds = emptySet()
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, CardBorderSlate),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .roboPressScale()
                                        .testTag("vault_restore_all_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.RestoreFromTrash,
                                        contentDescription = null,
                                        tint = KeepEmerald,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = if (selectedPhotos.isNotEmpty()) "Restore (${selectedPhotos.size})" else "Restore All",
                                        color = TextPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }

                                Button(
                                    onClick = {
                                        RoboHaptics.explicitAction(haptic)
                                        onRequestPermanentDeleteModal(targetPhotos)
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = DestructiveRed,
                                        contentColor = Color.White
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1.35f)
                                        .height(48.dp)
                                        .roboPressScale()
                                        .testTag("vault_empty_permanent_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.DeleteForever,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = if (selectedPhotos.isNotEmpty()) {
                                            "Delete (${selectedPhotos.size})"
                                        } else {
                                            "Delete Permanently"
                                        },
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (binPhotos.isEmpty()) {
                item(key = "empty_bin_card") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = CharcoalSurface),
                        border = BorderStroke(1.dp, CardBorderSlate)
                    ) {
                        Column(
                            modifier = Modifier.padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CheckCircle,
                                contentDescription = null,
                                tint = KeepEmerald,
                                modifier = Modifier.size(40.dp)
                            )
                            Text(
                                text = "Review Bin is Empty",
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Items you move to the Review Bin wait here safely until you confirm permanent deletion.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondary
                            )
                        }
                    }
                }
            } else {
                items(
                    items = sortedPhotos,
                    key = { it.stableIdentityKey }
                ) { photo ->
                    val isChecked = photo.id in effectiveSelectedIds
                    key(photo.stableIdentityKey) {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onInspectPhoto(photo) }
                                .testTag("vault_item_${photo.id}"),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = CharcoalSurface),
                            border = BorderStroke(
                                width = if (isChecked) 1.5.dp else 1.dp,
                                color = if (isChecked) ElectricBlue else CardBorderSlate
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = { checked ->
                                        selectedIds = if (checked) {
                                            selectedIds + photo.id
                                        } else {
                                            selectedIds - photo.id
                                        }
                                    },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = ElectricBlue,
                                        uncheckedColor = TextSecondary
                                    ),
                                    modifier = Modifier.testTag("vault_checkbox_${photo.id}")
                                )

                                PhotoThumbnailView(
                                    photo = photo,
                                    showBadges = false,
                                    modifier = Modifier.size(64.dp)
                                )

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = photo.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = TextPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${photo.folderName} • ${LuminaViewModel.formatBytes(photo.fileSizeBytes)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary
                                    )
                                    Text(
                                        text = photo.humanFriendlyWhy,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        RoboHaptics.explicitAction(haptic)
                                        onRestorePhotos(listOf(photo))
                                        selectedIds = selectedIds - photo.id
                                    },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("restore_single_${photo.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.RestoreFromTrash,
                                        contentDescription = "Restore ${photo.title}",
                                        tint = KeepEmerald,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        RoboHaptics.explicitAction(haptic)
                                        onRequestPermanentDeleteModal(listOf(photo))
                                    },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("delete_single_${photo.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.DeleteForever,
                                        contentDescription = "Delete ${photo.title} permanently",
                                        tint = DestructiveRed,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
