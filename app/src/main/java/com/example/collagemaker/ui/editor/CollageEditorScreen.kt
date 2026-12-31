package com.example.collagemaker.ui.editor

import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.BorderOuter
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Flip
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.example.collagemaker.canvas.CollageCanvas
import com.example.collagemaker.canvas.CollageHitTester
import com.example.collagemaker.canvas.collageGestures
import com.example.collagemaker.export.ExportViewModel
import com.example.collagemaker.export.VideoCompositionBuilder
import com.example.collagemaker.export.VideoTimelinePlanner
import com.example.collagemaker.history.EditorTrayTab
import com.example.collagemaker.layout.CollageLayoutResolver
import com.example.collagemaker.media.rememberCollagePhotoPickerController
import com.example.collagemaker.ui.theme.StudioBackdrop
import com.example.collagemaker.ui.theme.StudioBorder
import com.example.collagemaker.ui.theme.StudioSurface
import com.example.collagemaker.ui.theme.StudioSurfaceElevated
import com.example.collagemaker.ui.theme.StudioTextPrimary
import com.example.collagemaker.ui.theme.StudioTextSecondary
import kotlin.math.max
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CollageEditorScreen(
    editorViewModel: CollageEditorViewModel,
    exportViewModel: ExportViewModel,
    compositionBuilder: VideoCompositionBuilder,
    onNavigateBack: () -> Unit
) {
    val document by editorViewModel.document.collectAsStateWithLifecycle()
    val uiState by editorViewModel.uiState.collectAsStateWithLifecycle()
    val slotBitmaps by editorViewModel.slotBitmaps.collectAsStateWithLifecycle()
    val swapOverlay by editorViewModel.swapOverlay.collectAsStateWithLifecycle()
    val activeEdge by editorViewModel.activeEdge.collectAsStateWithLifecycle()
    val isPlayingVideo by editorViewModel.isPlayingVideo.collectAsStateWithLifecycle()
    val playbackPositionMs by editorViewModel.playbackPositionMs.collectAsStateWithLifecycle()
    val playbackDurationMs by editorViewModel.playbackDurationMs.collectAsStateWithLifecycle()
    val seekRequestMs by editorViewModel.seekRequestMs.collectAsStateWithLifecycle()
    val exportState by exportViewModel.uiState.collectAsStateWithLifecycle()

    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    val picker = rememberCollagePhotoPickerController(
        onMultiplePicked = { /* not used inside editor */ },
        onSinglePicked = { uri ->
            editorViewModel.replaceSelectedSlotPhoto(uri)
        }
    )

    val activeTemplate = remember(document.templateId, document.photoCount, document.aspectRatio) {
        editorViewModel.resolveCurrentTemplate(document)
    }

    val estimatedDurationMs = remember(document.slotMedia, document.videoDurationPolicy) {
        if (document.hasVideo) VideoTimelinePlanner.plan(document).totalDurationMs else 0L
    }

    val selectedMedia = uiState.selectedSlotIndex?.let { document.slotMedia.getOrNull(it) }

    Scaffold(
        containerColor = StudioBackdrop,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = StudioBackdrop,
                    titleContentColor = StudioTextPrimary
                ),
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Back",
                            tint = StudioTextPrimary
                        )
                    }
                },
                title = {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = editorViewModel::undo,
                            enabled = uiState.canUndo
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.Undo,
                                contentDescription = "Undo"
                            )
                        }
                        IconButton(
                            onClick = editorViewModel::redo,
                            enabled = uiState.canRedo
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.Redo,
                                contentDescription = "Redo"
                            )
                        }
                        if (document.hasCustomProportions) {
                            TextButton(onClick = editorViewModel::resetLayoutProportions) {
                                Icon(
                                    imageVector = Icons.Outlined.RestartAlt,
                                    contentDescription = "Reset layout",
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.size(4.dp))
                                Text("Reset Grid", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                },
                actions = {
                    Button(
                        onClick = {
                            exportViewModel.prepareForDocument(document)
                            editorViewModel.setShowExportSheet(true)
                        },
                        enabled = document.slotMedia.isNotEmpty(),
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Download,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text("Save")
                    }
                }
            )
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(StudioBackdrop)
        ) {
            val useSideRail = maxWidth > maxHeight && maxWidth >= 600.dp
            val isCompactHeight = maxHeight < 620.dp

            val canvasContent: @Composable (Modifier) -> Unit = { stageModifier ->
                Column(
                    modifier = stageModifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        val maxW = with(density) { maxWidth.toPx() }
                        val maxH = with(density) { maxHeight.toPx() }
                        val ratio = document.aspectRatio.ratio

                        val (canvasWPx, canvasHPx) = if (maxW / maxH > ratio) {
                            val h = maxH
                            val w = h * ratio
                            w to h
                        } else {
                            val w = maxW
                            val h = w / ratio
                            w to h
                        }

                        val longEdgePx = max(canvasWPx, canvasHPx).roundToInt().coerceAtLeast(256)
                        LaunchedEffect(longEdgePx, document.photoCount) {
                            editorViewModel.onCanvasSizeChanged(longEdgePx)
                        }

                        val minHitPx = max(
                            CollageLayoutResolver.DEFAULT_MIN_HIT_THICKNESS_PX,
                            with(density) { 32.dp.toPx() }
                        )
                        val resolvedLayout = remember(
                            activeTemplate,
                            canvasWPx,
                            canvasHPx,
                            document.style,
                            document.splitWeightOverrides,
                            document.polygonVertexOverrides,
                            minHitPx
                        ) {
                            CollageLayoutResolver.resolve(
                                template = activeTemplate,
                                canvasWidth = canvasWPx,
                                canvasHeight = canvasHPx,
                                style = document.style,
                                splitWeightOverrides = document.splitWeightOverrides,
                                polygonVertexOverrides = document.polygonVertexOverrides,
                                minHitThicknessPx = minHitPx
                            )
                        }
                        val hitTester = remember(resolvedLayout) { CollageHitTester(resolvedLayout) }
                        val currentHitTester by rememberUpdatedState(hitTester)
                        val currentLayout by rememberUpdatedState(resolvedLayout)

                        val currentBitmaps by rememberUpdatedState(slotBitmaps)
                        val currentTransforms by rememberUpdatedState(document.cellTransforms)
                        val currentPolygonOverrides by rememberUpdatedState(document.polygonVertexOverrides)
                        val currentSlotMedia by rememberUpdatedState(document.slotMedia)
                        val currentSelectedSlot by rememberUpdatedState(uiState.selectedSlotIndex)
                        val currentSwapOverlay by rememberUpdatedState(swapOverlay)
                        val currentActiveEdge by rememberUpdatedState(activeEdge)

                        val canvasWDp = with(density) { canvasWPx.toDp() }
                        val canvasHDp = with(density) { canvasHPx.toDp() }

                        Box(modifier = Modifier.size(width = canvasWDp, height = canvasHDp)) {
                            CollageCanvas(
                                layout = resolvedLayout,
                                background = document.background,
                                bitmapsProvider = { currentBitmaps },
                                transformsProvider = { currentTransforms },
                                selectedSlotProvider = { currentSelectedSlot },
                                swapOverlayProvider = { currentSwapOverlay },
                                activeEdgeProvider = { currentActiveEdge },
                                slotMediaProvider = { currentSlotMedia },
                                showEdgeHandles = !isPlayingVideo,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .collageGestures(
                                        gestureKey = Unit,
                                        hitTesterProvider = { currentHitTester },
                                        polygonOverridesProvider = { currentPolygonOverrides },
                                        hapticFeedback = haptic,
                                        onCellTap = { tappedSlot ->
                                            editorViewModel.selectSlot(tappedSlot)
                                        },
                                        onGestureStart = editorViewModel::onGestureStart,
                                        onActiveEdgeChange = editorViewModel::onActiveEdgeChange,
                                        onDividerDrag = editorViewModel::onDividerDrag,
                                        onPolygonEdgeDrag = { handle, startOverrides, dnx, dny ->
                                            editorViewModel.onPolygonEdgeDrag(
                                                handle = handle,
                                                startOverrides = startOverrides,
                                                deltaNormX = dnx,
                                                deltaNormY = dny,
                                                layout = currentLayout
                                            )
                                        },
                                        onCellTransformDelta = { slot, fx, fy, zoom, panX, panY, rot ->
                                            editorViewModel.onCellTransformDelta(
                                                slotIndex = slot,
                                                layout = currentLayout,
                                                focalX = fx,
                                                focalY = fy,
                                                zoomFactor = zoom,
                                                panDeltaX = panX,
                                                panDeltaY = panY,
                                                rotationDeltaDegrees = rot
                                            )
                                        },
                                        onSwapOverlayChange = editorViewModel::onSwapOverlayChange,
                                        onSwapCommit = editorViewModel::swapSlots,
                                        onGestureCommit = editorViewModel::onGestureCommit
                                    )
                            )

                            // Live WYSIWYG Media3 CompositionPlayer overlay during playback only.
                            if (isPlayingVideo && document.hasVideo) {
                                VideoPreviewSurface(
                                    document = document,
                                    compositionBuilder = compositionBuilder,
                                    previewLongEdgePx = longEdgePx,
                                    seekRequestMs = seekRequestMs,
                                    onSeekConsumed = editorViewModel::onSeekConsumed,
                                    onPositionChanged = editorViewModel::onPlaybackPositionChanged,
                                    onPlaybackEnded = editorViewModel::pausePlayback,
                                    onPlaybackError = { message ->
                                        editorViewModel.pausePlayback()
                                        coroutineScope.launch {
                                            snackbarHostState.showSnackbar(message)
                                        }
                                    },
                                    onTapToPause = editorViewModel::pausePlayback,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }

                        // Floating contextual cell action pill on tap (with Mute + Volume Slider for videos).
                        androidx.compose.animation.AnimatedVisibility(
                            visible = uiState.selectedSlotIndex != null && swapOverlay == null && activeEdge == null && !isPlayingVideo,
                            enter = fadeIn(),
                            exit = fadeOut(),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 8.dp)
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (selectedMedia?.isVideo == true && selectedMedia.hasAudio) {
                                    var inVolumeDrag by remember { mutableStateOf(false) }
                                    val displayVol = if (selectedMedia.isMuted) 0f else selectedMedia.volume
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = StudioSurfaceElevated,
                                        border = BorderStroke(1.dp, StudioBorder),
                                        shadowElevation = 6.dp
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .width(236.dp)
                                                .padding(horizontal = 12.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (displayVol <= 0.001f) {
                                                    Icons.AutoMirrored.Outlined.VolumeOff
                                                } else {
                                                    Icons.AutoMirrored.Outlined.VolumeUp
                                                },
                                                contentDescription = null,
                                                tint = StudioTextSecondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Slider(
                                                value = displayVol,
                                                onValueChange = { v ->
                                                    if (!inVolumeDrag) {
                                                        inVolumeDrag = true
                                                        editorViewModel.beginSelectedSlotVolumeTransaction()
                                                    }
                                                    editorViewModel.updateSelectedSlotVolume(v)
                                                },
                                                onValueChangeFinished = {
                                                    if (inVolumeDrag) {
                                                        inVolumeDrag = false
                                                        editorViewModel.commitSelectedSlotVolumeTransaction()
                                                    }
                                                },
                                                valueRange = 0f..1f,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Text(
                                                text = "${(displayVol * 100).roundToInt()}%",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = StudioTextPrimary
                                            )
                                        }
                                    }
                                }

                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = StudioSurfaceElevated,
                                    border = BorderStroke(1.dp, StudioBorder),
                                    shadowElevation = 6.dp
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        PillIconAction(
                                            icon = Icons.Outlined.PhotoLibrary,
                                            label = "Replace",
                                            onClick = { picker.pickReplacementPhoto() }
                                        )
                                        if (selectedMedia?.isVideo == true) {
                                            val muted = selectedMedia.isMuted || !selectedMedia.hasAudio
                                            PillIconAction(
                                                icon = if (muted) {
                                                    Icons.AutoMirrored.Outlined.VolumeOff
                                                } else {
                                                    Icons.AutoMirrored.Outlined.VolumeUp
                                                },
                                                label = if (muted) "Unmute" else "Mute",
                                                tint = if (muted) StudioTextSecondary else MaterialTheme.colorScheme.primary,
                                                onClick = editorViewModel::toggleSelectedSlotMute
                                            )
                                        }
                                        PillIconAction(
                                            icon = Icons.AutoMirrored.Outlined.RotateRight,
                                            label = "Rotate 90°",
                                            onClick = editorViewModel::rotateSelectedSlot90
                                        )
                                        PillIconAction(
                                            icon = Icons.Outlined.Flip,
                                            label = "Flip H",
                                            onClick = editorViewModel::flipSelectedSlotHorizontal
                                        )
                                        PillIconAction(
                                            icon = Icons.Outlined.RestartAlt,
                                            label = "Reset",
                                            onClick = editorViewModel::resetSelectedSlotTransform
                                        )
                                        PillIconAction(
                                            icon = Icons.Outlined.Close,
                                            label = "Dismiss",
                                            tint = StudioTextSecondary,
                                            onClick = { editorViewModel.selectSlot(null) }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Compact playback bar when the collage contains at least one video.
                    if (document.hasVideo) {
                        val totalMs = max(playbackDurationMs, estimatedDurationMs).coerceAtLeast(1L)
                        val currMs = playbackPositionMs.coerceIn(0L, totalMs)
                        Surface(
                            color = StudioSurface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, StudioBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                IconButton(
                                    onClick = editorViewModel::togglePlayback,
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isPlayingVideo) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                        contentDescription = if (isPlayingVideo) "Pause" else "Play",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Text(
                                    text = formatTimestamp(currMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = StudioTextSecondary
                                )
                                Slider(
                                    value = currMs.toFloat(),
                                    onValueChange = { editorViewModel.seekTo(it.toLong()) },
                                    valueRange = 0f..totalMs.toFloat(),
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = formatTimestamp(totalMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = StudioTextSecondary
                                )
                            }
                        }
                    }
                }
            }

            val controlsContent: @Composable (Boolean) -> Unit = { isSideRail ->
                when (uiState.activeTab) {
                    EditorTrayTab.LAYOUT -> LayoutThumbnailStrip(
                        templates = uiState.availableTemplates,
                        selectedTemplateId = document.templateId,
                        aspectRatio = document.aspectRatio,
                        onSelectTemplate = editorViewModel::selectTemplate,
                        isSideRail = isSideRail
                    )

                    EditorTrayTab.RATIO -> AspectRatioBar(
                        selectedRatio = document.aspectRatio,
                        onSelectRatio = editorViewModel::selectAspectRatio
                    )

                    EditorTrayTab.BORDERS -> BorderControlsPanel(
                        style = document.style,
                        onBeginChange = editorViewModel::beginStyleTransaction,
                        onOuterMarginChange = editorViewModel::updateOuterMargin,
                        onInnerGutterChange = editorViewModel::updateInnerGutter,
                        onCornerRadiusChange = editorViewModel::updateCornerRadius,
                        onCommitChange = editorViewModel::commitStyleTransaction
                    )

                    EditorTrayTab.COLOR -> BackgroundControlsPanel(
                        selectedBackground = document.background,
                        onSelectBackground = editorViewModel::selectBackground
                    )
                }
            }

            val tabRow: @Composable () -> Unit = {
                PrimaryTabRow(
                    selectedTabIndex = uiState.activeTab.ordinal,
                    containerColor = StudioSurface,
                    contentColor = StudioTextPrimary
                ) {
                    EditorTrayTab.entries.forEach { tab ->
                        val icon = when (tab) {
                            EditorTrayTab.LAYOUT -> Icons.Outlined.GridView
                            EditorTrayTab.RATIO -> Icons.Outlined.AspectRatio
                            EditorTrayTab.BORDERS -> Icons.Outlined.BorderOuter
                            EditorTrayTab.COLOR -> Icons.Outlined.Palette
                        }
                        Tab(
                            selected = uiState.activeTab == tab,
                            onClick = { editorViewModel.selectTab(tab) },
                            text = { Text(tab.label, style = MaterialTheme.typography.labelSmall) },
                            icon = { Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp)) },
                            selectedContentColor = MaterialTheme.colorScheme.primary,
                            unselectedContentColor = StudioTextSecondary
                        )
                    }
                }
            }

            if (useSideRail) {
                Row(modifier = Modifier.fillMaxSize()) {
                    canvasContent(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                    Surface(
                        color = StudioSurface,
                        tonalElevation = 0.dp,
                        modifier = Modifier
                            .width(300.dp)
                            .fillMaxHeight()
                            .navigationBarsPadding()
                    ) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            tabRow()
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                contentAlignment = Alignment.TopCenter
                            ) {
                                controlsContent(true)
                            }
                        }
                    }
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    canvasContent(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                    Surface(
                        color = StudioSurface,
                        tonalElevation = 0.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(if (isCompactHeight) 128.dp else 148.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                controlsContent(false)
                            }
                            tabRow()
                        }
                    }
                }
            }
        }
    }

    if (uiState.showExportSheet) {
        ExportSettingsBottomSheet(
            aspectRatio = document.aspectRatio,
            hasVideo = document.hasVideo,
            exportState = exportState,
            onExportAsVideoChanged = exportViewModel::setExportAsVideo,
            onTierSelected = exportViewModel::setTier,
            onFormatSelected = exportViewModel::setFormat,
            onQualityChanged = exportViewModel::setQuality,
            onVideoTierSelected = exportViewModel::setVideoTier,
            onVideoCodecSelected = exportViewModel::setVideoCodec,
            onVideoFrameRateSelected = exportViewModel::setVideoFrameRate,
            onVideoDurationPolicySelected = { policy ->
                editorViewModel.setVideoDurationPolicy(policy)
                exportViewModel.setVideoDurationPolicy(policy)
            },
            onMuteAllChanged = exportViewModel::setMuteAllAudio,
            onStartExport = { exportViewModel.startExport(document) },
            onCancelExport = exportViewModel::cancelExport,
            onDismiss = { editorViewModel.setShowExportSheet(false) }
        )
    }
}

@Composable
private fun PillIconAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color = StudioTextPrimary,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(40.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
    }
}

private fun formatTimestamp(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    return "%d:%02d".format(totalSec / 60L, totalSec % 60L)
}
