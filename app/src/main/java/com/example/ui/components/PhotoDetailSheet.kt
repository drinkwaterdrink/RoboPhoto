package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.PhotoEntity
import com.example.data.local.TriageStatus
import com.example.domain.ai.AiWorkflowsAndUsageEngine
import com.example.ui.theme.CardBorderSlate
import com.example.ui.theme.CharcoalSurface
import com.example.ui.theme.ElevatedSlate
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PhotoForensicsDetailSheet(
    photo: PhotoEntity,
    onTriage: (TriageStatus) -> Unit,
    onInspectWithAi: (PhotoEntity) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showRoboLabForensics by remember { mutableStateOf(false) }
    var showFullscreenPhoto by remember(photo.stableIdentityKey) { mutableStateOf(false) }

    val isFavorited = photo.triageStatus == TriageStatus.FAVORITE_ARCHIVE.name

    val shortReasons = remember(photo) {
        AiWorkflowsAndUsageEngine.formatUserFacingBestShotExplanations(photo)
    }

    if (showFullscreenPhoto && !photo.isVideo) {
        FullscreenZoomablePhotoDialog(
            photo = photo,
            onDismiss = { showFullscreenPhoto = false }
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = null,
        containerColor = ObsidianBg,
        scrimColor = Color.Black.copy(alpha = 0.75f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .blockSheetSwipeOnVerticalScroll()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = photo.title,
                        style = MaterialTheme.typography.titleLarge,
                        color = TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${photo.folderName} • ${photo.width}×${photo.height} • ${LuminaViewModel.formatBytes(photo.fileSizeBytes)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Close", tint = TextSecondary)
                }
            }

            if (photo.isVideo) {
                IntegratedVideoPlayer(
                    photo = photo,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp),
                    autoPlay = false,
                    showStoryboard = true
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp)
                ) {
                    PhotoThumbnailView(
                        photo = photo,
                        sizeTier = ThumbnailSizeTier.DETAIL,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(320.dp)
                            .clickable { showFullscreenPhoto = true }
                            .testTag("detail_sheet_photo_preview")
                    )

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = ObsidianBg.copy(alpha = 0.84f),
                        border = BorderStroke(1.dp, CardBorderSlate),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(10.dp)
                            .clickable { showFullscreenPhoto = true }
                            .testTag("detail_sheet_fullscreen_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Fullscreen,
                                contentDescription = "View full image",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Full Image / Zoom",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            // Human-Friendly Summary & Quality Card
            SpineCard(
                spineColor = SpineBlue,
                containerColor = CharcoalSurface
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Summary & Quality",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary
                        )
                        ForensicPillBadge(
                            text = "Quality ${photo.overallQualityScore}/100",
                            accentColor = if (photo.overallQualityScore >= 70) SpineEmerald else SpineAmber
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        shortReasons.forEach { reasonChip ->
                            ForensicPillBadge(
                                text = reasonChip,
                                accentColor = SpineEmerald
                            )
                        }
                    }
                    Text(
                        text = photo.humanFriendlyWhy,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextPrimary
                    )
                    if (photo.aiDescription.isNotBlank()) {
                        Text(
                            text = AiWorkflowsAndUsageEngine.sanitizeReasonForNormalUi(photo.aiDescription),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                    if (photo.ocrText.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ElevatedSlate, RoundedCornerShape(8.dp))
                                .padding(10.dp)
                        ) {
                            Text(
                                text = "Detected Text: \"${photo.ocrText}\"",
                                style = MaterialTheme.typography.labelMedium,
                                color = SpineCyan
                            )
                        }
                    }
                }
            }

            // Expandable RoboLab / Technical Forensics Section (hidden by default)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = CharcoalSurface,
                border = BorderStroke(1.dp, CardBorderSlate),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showRoboLabForensics = !showRoboLabForensics }
                    .testTag("toggle_robolab_forensics")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Advanced / RoboLab Forensics",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextSecondary
                        )
                        Icon(
                            imageVector = if (showRoboLabForensics) {
                                Icons.Filled.KeyboardArrowUp
                            } else {
                                Icons.Filled.ArrowDropDown
                            },
                            contentDescription = "Toggle RoboLab details",
                            tint = TextSecondary
                        )
                    }

                    if (showRoboLabForensics) {
                        HorizontalDivider(color = CardBorderSlate)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ForensicPillBadge("Sharpness: ${photo.sharpnessScore}/100", SpineEmerald)
                            ForensicPillBadge("Exposure: ${photo.exposureScore}/100", SpineAmber)
                            ForensicPillBadge("Framing: ${photo.framingScore}/100", SpineBlue)
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ForensicPillBadge("dHash: ${photo.dHash}", SpineCyan)
                            ForensicPillBadge("pHash: ${photo.pHash}", SpineViolet)
                        }
                        Text(
                            text = "Laplacian Variance: ${String.format(Locale.US, "%.1f", photo.laplacianVariance)} • Source: ${photo.analyzedByProvider}",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted
                        )
                        Text(
                            text = "URI: ${photo.uriString}",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Secondary row: AI Inspect & Favorite Archive (always accessible, zero text truncation)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { onInspectWithAi(photo) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("detail_sheet_ai_inspect_button")
                ) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("AI Inspect", maxLines = 1, softWrap = false)
                }

                OutlinedButton(
                    onClick = {
                        onTriage(if (isFavorited) TriageStatus.KEEP else TriageStatus.FAVORITE_ARCHIVE)
                        onDismiss()
                    },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(
                        1.dp,
                        if (isFavorited) SpineAmber else CardBorderSlate
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("detail_sheet_favorite_button")
                ) {
                    Icon(
                        imageVector = if (isFavorited) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = if (isFavorited) "Favorited" else "Favorite",
                        tint = if (isFavorited) SpineAmber else TextPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (isFavorited) "Favorited" else "Favorite",
                        color = if (isFavorited) SpineAmber else TextPrimary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            // Primary triage actions: Keep vs Review Bin
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        onTriage(TriageStatus.KEEP)
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SpineEmerald),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("detail_sheet_keep_button")
                ) {
                    Text(
                        text = "Keep",
                        color = Color(0xFF041E15),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                Button(
                    onClick = {
                        onTriage(TriageStatus.TRASH_VAULT)
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SpineCoral),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("detail_sheet_bin_button")
                ) {
                    Text(
                        text = "Review Bin",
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
