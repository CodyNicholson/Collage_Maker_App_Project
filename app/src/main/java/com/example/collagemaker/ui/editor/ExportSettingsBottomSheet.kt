package com.example.collagemaker.ui.editor

import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.collagemaker.export.ExportFormat
import com.example.collagemaker.export.ExportQualityTier
import com.example.collagemaker.export.ExportResult
import com.example.collagemaker.export.ExportUiState
import com.example.collagemaker.export.VideoCodecOption
import com.example.collagemaker.export.VideoResolutionTier
import com.example.collagemaker.history.VideoDurationPolicy
import com.example.collagemaker.layout.CollageAspectRatio
import com.example.collagemaker.ui.theme.StudioSurface
import com.example.collagemaker.ui.theme.StudioTextPrimary
import com.example.collagemaker.ui.theme.StudioTextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSettingsBottomSheet(
    aspectRatio: CollageAspectRatio,
    hasVideo: Boolean,
    exportState: ExportUiState,
    onExportAsVideoChanged: (Boolean) -> Unit,
    onTierSelected: (ExportQualityTier) -> Unit,
    onFormatSelected: (ExportFormat) -> Unit,
    onQualityChanged: (Int) -> Unit,
    onVideoTierSelected: (VideoResolutionTier) -> Unit,
    onVideoCodecSelected: (VideoCodecOption) -> Unit,
    onVideoFrameRateSelected: (Int) -> Unit,
    onVideoDurationPolicySelected: (VideoDurationPolicy) -> Unit,
    onMuteAllChanged: (Boolean) -> Unit,
    onStartExport: () -> Unit,
    onCancelExport: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isVideoMode = hasVideo && exportState.exportAsVideo
    val (previewW, previewH) = if (isVideoMode) {
        aspectRatio.videoDimensionsForLongEdge(exportState.videoConfig.tier.longEdgePx)
    } else {
        aspectRatio.dimensionsForLongEdge(exportState.config.tier.longEdgePx)
    }

    ModalBottomSheet(
        onDismissRequest = {
            if (!exportState.isExporting) onDismiss()
        },
        sheetState = sheetState,
        containerColor = StudioSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isVideoMode) "Export Video" else "Save & Export",
                    style = MaterialTheme.typography.titleLarge,
                    color = StudioTextPrimary
                )
                Text(
                    text = "$previewW × $previewH px",
                    style = MaterialTheme.typography.labelMedium,
                    color = StudioTextSecondary
                )
            }

            if (hasVideo) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilterChip(
                        selected = exportState.exportAsVideo,
                        onClick = { onExportAsVideoChanged(true) },
                        enabled = !exportState.isExporting,
                        label = { Text("Video (MP4)") }
                    )
                    FilterChip(
                        selected = !exportState.exportAsVideo,
                        onClick = { onExportAsVideoChanged(false) },
                        enabled = !exportState.isExporting,
                        label = { Text("Still Image") }
                    )
                }
            }

            if (isVideoMode) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Resolution", style = MaterialTheme.typography.labelLarge, color = StudioTextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        VideoResolutionTier.entries.forEach { tier ->
                            FilterChip(
                                selected = exportState.videoConfig.tier == tier,
                                onClick = { onVideoTierSelected(tier) },
                                enabled = !exportState.isExporting,
                                label = { Text(tier.label) }
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Codec", style = MaterialTheme.typography.labelLarge, color = StudioTextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        VideoCodecOption.entries.forEach { codec ->
                            FilterChip(
                                selected = exportState.videoConfig.codec == codec,
                                onClick = { onVideoCodecSelected(codec) },
                                enabled = !exportState.isExporting,
                                label = { Text(codec.shortLabel) }
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Frame Rate", style = MaterialTheme.typography.labelLarge, color = StudioTextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf(30, 60).forEach { fps ->
                            FilterChip(
                                selected = exportState.videoConfig.frameRate == fps,
                                onClick = { onVideoFrameRateSelected(fps) },
                                enabled = !exportState.isExporting,
                                label = { Text("$fps fps") }
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Clip Length Mode", style = MaterialTheme.typography.labelLarge, color = StudioTextSecondary)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        VideoDurationPolicy.entries.forEach { policy ->
                            FilterChip(
                                selected = exportState.videoConfig.durationPolicy == policy,
                                onClick = { onVideoDurationPolicySelected(policy) },
                                enabled = !exportState.isExporting,
                                label = { Text(policy.label) }
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Audio", style = MaterialTheme.typography.labelLarge, color = StudioTextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilterChip(
                            selected = !exportState.videoConfig.muteAllAudio,
                            onClick = { onMuteAllChanged(false) },
                            enabled = !exportState.isExporting,
                            label = { Text("Keep Unmuted Sound") }
                        )
                        FilterChip(
                            selected = exportState.videoConfig.muteAllAudio,
                            onClick = { onMuteAllChanged(true) },
                            enabled = !exportState.isExporting,
                            label = { Text("Mute All") }
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Resolution", style = MaterialTheme.typography.labelLarge, color = StudioTextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ExportQualityTier.entries.forEach { tier ->
                            FilterChip(
                                selected = exportState.config.tier == tier,
                                onClick = { onTierSelected(tier) },
                                enabled = !exportState.isExporting,
                                label = { Text(tier.label) }
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Format", style = MaterialTheme.typography.labelLarge, color = StudioTextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ExportFormat.entries.forEach { format ->
                            FilterChip(
                                selected = exportState.config.format == format,
                                onClick = { onFormatSelected(format) },
                                enabled = !exportState.isExporting,
                                label = { Text(format.label) }
                            )
                        }
                    }
                }

                if (exportState.config.format.supportsQuality) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Compression Quality", style = MaterialTheme.typography.labelLarge, color = StudioTextSecondary)
                            Text("${exportState.config.quality}%", style = MaterialTheme.typography.labelMedium, color = StudioTextPrimary)
                        }
                        Slider(
                            value = exportState.config.quality.toFloat(),
                            onValueChange = { onQualityChanged(it.toInt()) },
                            valueRange = 50f..100f,
                            enabled = !exportState.isExporting
                        )
                    }
                }
            }

            if (exportState.isExporting) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearProgressIndicator(
                        progress = { exportState.progress },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = if (isVideoMode) {
                            "Encoding video offline… ${(exportState.progress * 100).toInt()}%"
                        } else {
                            "Rendering collage offline… ${(exportState.progress * 100).toInt()}%"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioTextSecondary
                    )
                    OutlinedButton(
                        onClick = onCancelExport,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Cancel Export")
                    }
                }
            } else {
                when (val result = exportState.lastResult) {
                    is ExportResult.Success -> {
                        val isVideoResult = result.mimeType.startsWith("video/")
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary
                            )
                            Column {
                                Text(
                                    text = if (isVideoResult) "Saved to Movies/CollageMaker" else "Saved to Pictures/CollageMaker",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = StudioTextPrimary
                                )
                                val detail = buildString {
                                    append("${result.widthPx} × ${result.heightPx} px")
                                    if (result.usedOomFallback) {
                                        append(if (isVideoResult) " · Auto-adjusted to 1080p" else " · Auto-adjusted to HD")
                                    }
                                }
                                Text(
                                    text = detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = StudioTextSecondary
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = result.mimeType
                                        putExtra(Intent.EXTRA_STREAM, result.contentUri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "Share Collage"))
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.size(8.dp))
                                Text("Share")
                            }
                            Button(
                                onClick = onDismiss,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Done")
                            }
                        }
                    }

                    is ExportResult.Failure -> {
                        Text(
                            text = result.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        Button(
                            onClick = onStartExport,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Retry Export")
                        }
                    }

                    null -> {
                        Button(
                            onClick = onStartExport,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (isVideoMode) "Export Video to Gallery" else "Save to Gallery")
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}
