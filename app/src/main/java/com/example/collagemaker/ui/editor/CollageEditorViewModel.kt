package com.example.collagemaker.ui.editor

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.example.collagemaker.canvas.ActiveEdgeState
import com.example.collagemaker.canvas.CellMatrixEngine
import com.example.collagemaker.canvas.CellTransform
import com.example.collagemaker.canvas.SwapOverlayState
import com.example.collagemaker.export.CollageBackground
import com.example.collagemaker.history.CollageDocument
import com.example.collagemaker.history.CollageDraftRepository
import com.example.collagemaker.history.CollageHistoryManager
import com.example.collagemaker.history.DraftMediaStore
import com.example.collagemaker.history.EditorTrayTab
import com.example.collagemaker.history.EditorUiState
import com.example.collagemaker.history.SlotMedia
import com.example.collagemaker.history.SlotMediaType
import com.example.collagemaker.history.VideoDurationPolicy
import com.example.collagemaker.layout.AutoGridGenerator
import com.example.collagemaker.layout.CollageAspectRatio
import com.example.collagemaker.layout.CollageLayoutResolver
import com.example.collagemaker.layout.LayoutTemplate
import com.example.collagemaker.layout.LayoutTemplateRepository
import com.example.collagemaker.layout.NormPoint
import com.example.collagemaker.layout.PolygonEdgeHandle
import com.example.collagemaker.layout.ResolvedLayout
import com.example.collagemaker.media.MediaMetadataHelper
import com.example.collagemaker.media.PreviewImageLoader
import com.example.collagemaker.ui.navigation.PhotoPickHandoffStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

class CollageEditorViewModel(
    private val appContext: Context,
    private val savedStateHandle: SavedStateHandle,
    private val applicationScope: CoroutineScope,
    private val draftRepository: CollageDraftRepository,
    private val draftMediaStore: DraftMediaStore,
    private val layoutRepository: LayoutTemplateRepository,
    private val previewImageLoader: PreviewImageLoader,
    private val handoffStore: PhotoPickHandoffStore,
    initialDraftId: String?,
    initialPickHandoffId: String?
) : ViewModel() {

    private val saveMutex = Mutex()
    private val initialized = AtomicBoolean(false)

    private val placeholderDoc = CollageDocument(
        templateId = AutoGridGenerator.templateIdFor(2, CollageAspectRatio.PORTRAIT_4_5),
        aspectRatio = CollageAspectRatio.PORTRAIT_4_5,
        slotMedia = emptyList()
    )

    val historyManager = CollageHistoryManager(placeholderDoc)

    val document: StateFlow<CollageDocument> = historyManager.state

    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    private val _slotBitmaps = MutableStateFlow<Map<Int, Bitmap>>(emptyMap())
    val slotBitmaps: StateFlow<Map<Int, Bitmap>> = _slotBitmaps.asStateFlow()

    private val _swapOverlay = MutableStateFlow<SwapOverlayState?>(null)
    val swapOverlay: StateFlow<SwapOverlayState?> = _swapOverlay.asStateFlow()

    private val _activeEdge = MutableStateFlow<ActiveEdgeState?>(null)
    val activeEdge: StateFlow<ActiveEdgeState?> = _activeEdge.asStateFlow()

    private val _isPlayingVideo = MutableStateFlow(false)
    val isPlayingVideo: StateFlow<Boolean> = _isPlayingVideo.asStateFlow()

    private val _playbackPositionMs = MutableStateFlow(0L)
    val playbackPositionMs: StateFlow<Long> = _playbackPositionMs.asStateFlow()

    private val _playbackDurationMs = MutableStateFlow(0L)
    val playbackDurationMs: StateFlow<Long> = _playbackDurationMs.asStateFlow()

    private val _seekRequestMs = MutableStateFlow<Long?>(null)
    val seekRequestMs: StateFlow<Long?> = _seekRequestMs.asStateFlow()

    private var currentPreviewLongEdgePx: Int = DEFAULT_PREVIEW_LONG_EDGE_PX

    @Volatile
    private var lastSavedDocument: CollageDocument? = null

    init {
        viewModelScope.launch {
            historyManager.canUndo.collectLatest { canUndo ->
                _uiState.update { it.copy(canUndo = canUndo) }
            }
        }
        viewModelScope.launch {
            historyManager.canRedo.collectLatest { canRedo ->
                _uiState.update { it.copy(canRedo = canRedo) }
            }
        }

        val savedDraftId: String? = savedStateHandle.get<String>(KEY_DRAFT_ID) ?: initialDraftId
        val pickedUris = handoffStore.consume(initialPickHandoffId)

        viewModelScope.launch {
            if (!pickedUris.isNullOrEmpty() && savedDraftId == null) {
                initNewCollage(pickedUris)
            } else if (savedDraftId != null) {
                loadExistingDraft(savedDraftId)
            } else {
                initialized.set(true)
            }

            startAutoSaveObserver()
        }
    }

    private suspend fun buildInitialSlotMedia(uri: Uri): SlotMedia = withContext(Dispatchers.IO) {
        if (MediaMetadataHelper.isGifUri(appContext, uri)) {
            val ingested = draftMediaStore.ingest(uri.toString())
            if (ingested != null) {
                return@withContext SlotMedia(
                    sourceUri = uri.toString(),
                    localFilePath = ingested.localFilePath,
                    assetHash = ingested.assetHash,
                    widthPx = ingested.widthPx,
                    heightPx = ingested.heightPx,
                    mimeType = ingested.mimeType,
                    mediaType = ingested.mediaType,
                    durationMs = ingested.durationMs,
                    hasAudio = ingested.hasAudio
                )
            }
        }
        val (mediaType, mimeType) = MediaMetadataHelper.classifyMimeType(appContext, uri)
        if (mediaType == SlotMediaType.VIDEO) {
            val probed = MediaMetadataHelper.probeVideo(appContext, uri.toString())
            SlotMedia(
                sourceUri = uri.toString(),
                widthPx = probed?.widthPx ?: 0,
                heightPx = probed?.heightPx ?: 0,
                mimeType = probed?.mimeType ?: mimeType ?: "video/mp4",
                mediaType = SlotMediaType.VIDEO,
                durationMs = probed?.durationMs ?: 0L,
                hasAudio = probed?.hasAudio ?: false
            )
        } else {
            SlotMedia(
                sourceUri = uri.toString(),
                mimeType = mimeType,
                mediaType = SlotMediaType.IMAGE
            )
        }
    }

    private suspend fun initNewCollage(uris: List<Uri>) {
        val aspect = CollageAspectRatio.PORTRAIT_4_5
        val slots = uris.map { buildInitialSlotMedia(it) }
        val templates = layoutRepository.templatesFor(slots.size.coerceAtLeast(1), aspect)
        val initialTemplate = templates.first()
        val doc = CollageDocument(
            templateId = initialTemplate.id,
            aspectRatio = aspect,
            style = initialTemplate.defaultStyle,
            slotMedia = slots
        )
        historyManager.reset(doc)
        _uiState.update {
            it.copy(
                title = EditorUiState.DEFAULT_DRAFT_TITLE,
                availableTemplates = templates
            )
        }
        initialized.set(true)

        loadSlotPreviews(doc, currentPreviewLongEdgePx)
        persistNow(doc, useAppScope = false)
    }

    private suspend fun loadExistingDraft(draftId: String) {
        val loaded = draftRepository.loadDraft(draftId)
        if (loaded == null) {
            _uiState.update { it.copy(statusMessage = "Draft could not be loaded.") }
            initialized.set(true)
            return
        }
        savedStateHandle[KEY_DRAFT_ID] = loaded.draftId
        val templates = layoutRepository.templatesFor(
            photoCount = loaded.document.photoCount.coerceAtLeast(1),
            aspectRatio = loaded.document.aspectRatio
        )
        // Upgrade any previously saved animated GIF slots to looping MP4 clips automatically.
        val upgradedDoc = upgradeLegacyGifSlots(loaded.document)
        historyManager.reset(upgradedDoc)
        lastSavedDocument = if (upgradedDoc != loaded.document) null else loaded.document
        _uiState.update {
            it.copy(
                draftId = loaded.draftId,
                title = loaded.title,
                availableTemplates = templates
            )
        }
        initialized.set(true)
        loadSlotPreviews(upgradedDoc, currentPreviewLongEdgePx)
        if (upgradedDoc != loaded.document) {
            persistNow(upgradedDoc, useAppScope = false)
        }
    }

    private suspend fun upgradeLegacyGifSlots(doc: CollageDocument): CollageDocument =
        withContext(Dispatchers.IO) {
            var changed = false
            val upgraded = doc.slotMedia.map { slot ->
                if (!slot.isVideo && slot.mimeType.equals("image/gif", ignoreCase = true) && !slot.localFilePath.isNullOrBlank()) {
                    val asset = draftMediaStore.ingest(slot.localFilePath)
                    if (asset != null && asset.mediaType == SlotMediaType.VIDEO) {
                        changed = true
                        slot.copy(
                            localFilePath = asset.localFilePath,
                            assetHash = asset.assetHash,
                            mimeType = asset.mimeType,
                            widthPx = asset.widthPx,
                            heightPx = asset.heightPx,
                            mediaType = SlotMediaType.VIDEO,
                            durationMs = asset.durationMs,
                            hasAudio = false
                        )
                    } else {
                        slot
                    }
                } else {
                    slot
                }
            }
            if (changed) doc.copy(slotMedia = upgraded) else doc
        }

    private fun startAutoSaveObserver() {
        viewModelScope.launch {
            draftRepository.observeAutoSave(
                documentFlow = historyManager.state,
                isInTransactionProvider = { historyManager.isInGestureTransaction }
            ).collectLatest { doc ->
                if (!initialized.get() || doc.slotMedia.isEmpty()) return@collectLatest
                if (doc == lastSavedDocument) return@collectLatest
                persistNow(doc, useAppScope = false)
            }
        }
    }

    fun flushDraftOnStop() {
        if (!initialized.get()) return
        if (historyManager.isInGestureTransaction) {
            historyManager.commitTransaction()
        }
        val snapshot = historyManager.current
        if (snapshot.slotMedia.isEmpty() || snapshot == lastSavedDocument) return
        persistNow(snapshot, useAppScope = true)
    }

    private fun persistNow(doc: CollageDocument, useAppScope: Boolean) {
        val scope = if (useAppScope) applicationScope else viewModelScope
        scope.launch {
            saveMutex.withLock {
                if (doc == lastSavedDocument && _uiState.value.draftId != null) return@withLock
                _uiState.update { it.copy(isSaving = true) }
                try {
                    val saved = draftRepository.saveDraft(
                        draftId = _uiState.value.draftId ?: savedStateHandle.get<String>(KEY_DRAFT_ID),
                        title = _uiState.value.title,
                        document = doc
                    )
                    savedStateHandle[KEY_DRAFT_ID] = saved.draftId
                    lastSavedDocument = saved.updatedDocument

                    if (saved.updatedMediaBySourceUri.isNotEmpty()) {
                        historyManager.syncSystemMetadata { entry ->
                            entry.withUpdatedMedia(saved.updatedMediaBySourceUri)
                        }
                    }

                    _uiState.update {
                        it.copy(
                            draftId = saved.draftId,
                            title = saved.title,
                            isSaving = false
                        )
                    }
                } catch (_: Throwable) {
                    _uiState.update { it.copy(isSaving = false) }
                }
            }
        }
    }

    fun resolveCurrentTemplate(doc: CollageDocument): LayoutTemplate =
        layoutRepository.resolveTemplate(
            templateId = doc.templateId,
            photoCount = doc.photoCount.coerceAtLeast(1),
            aspectRatio = doc.aspectRatio
        )

    fun onCanvasSizeChanged(canvasLongEdgePx: Int) {
        val safePx = canvasLongEdgePx.coerceAtLeast(256)
        val delta = kotlin.math.abs(safePx - currentPreviewLongEdgePx)
        currentPreviewLongEdgePx = safePx
        val doc = historyManager.current
        if (doc.slotMedia.isNotEmpty() && (delta > 64 || _slotBitmaps.value.size < doc.slotMedia.size)) {
            seedCachedBitmapsSynchronously(doc, safePx)
            viewModelScope.launch {
                loadSlotPreviews(doc, safePx)
            }
        }
    }

    private fun seedCachedBitmapsSynchronously(doc: CollageDocument, longEdgePx: Int) {
        val existing = _slotBitmaps.value.toMutableMap()
        var changed = false
        doc.slotMedia.forEachIndexed { index, media ->
            val best = previewImageLoader.getBestCached(media, longEdgePx)
            if (best != null && existing[index] !== best) {
                existing[index] = best
                changed = true
            }
        }
        if (changed) _slotBitmaps.value = existing
    }

    private suspend fun loadSlotPreviews(doc: CollageDocument, longEdgePx: Int) {
        seedCachedBitmapsSynchronously(doc, longEdgePx)
        val perCellEdge = when {
            doc.photoCount >= 14 -> (longEdgePx / 2).coerceAtLeast(256)
            doc.photoCount >= 7 -> ((longEdgePx * 2) / 3).coerceAtLeast(384)
            else -> longEdgePx
        }
        doc.slotMedia.forEachIndexed { index, media ->
            val loaded = previewImageLoader.load(media, perCellEdge)
            if (loaded != null) {
                _slotBitmaps.update { current ->
                    current + (index to loaded)
                }
            }
        }
    }

    // Playback controls
    fun togglePlayback() {
        if (!historyManager.current.hasVideo) return
        val next = !_isPlayingVideo.value
        if (next) {
            _uiState.update { it.copy(selectedSlotIndex = null) }
        }
        _isPlayingVideo.value = next
    }

    fun pausePlayback() {
        _isPlayingVideo.value = false
    }

    fun onPlaybackPositionChanged(positionMs: Long, durationMs: Long) {
        _playbackPositionMs.value = positionMs
        _playbackDurationMs.value = durationMs
    }

    fun seekTo(positionMs: Long) {
        _playbackPositionMs.value = positionMs
        _seekRequestMs.value = positionMs
    }

    fun onSeekConsumed() {
        _seekRequestMs.value = null
    }

    fun selectTab(tab: EditorTrayTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun selectSlot(slotIndex: Int?) {
        _uiState.update { it.copy(selectedSlotIndex = slotIndex) }
    }

    fun setShowExportSheet(show: Boolean) {
        if (show) pausePlayback()
        _uiState.update { it.copy(showExportSheet = show) }
    }

    fun selectTemplate(template: LayoutTemplate) {
        pausePlayback()
        historyManager.commitDiscrete { doc ->
            doc.copy(
                templateId = template.id,
                splitWeightOverrides = emptyMap(),
                polygonVertexOverrides = emptyMap()
            )
        }
    }

    fun resetLayoutProportions() {
        pausePlayback()
        historyManager.commitDiscrete { doc ->
            if (!doc.hasCustomProportions) return@commitDiscrete doc
            doc.copy(
                splitWeightOverrides = emptyMap(),
                polygonVertexOverrides = emptyMap()
            )
        }
    }

    fun selectAspectRatio(aspectRatio: CollageAspectRatio) {
        pausePlayback()
        historyManager.commitDiscrete { doc ->
            val updatedTemplates = layoutRepository.templatesFor(
                photoCount = doc.photoCount.coerceAtLeast(1),
                aspectRatio = aspectRatio
            )
            _uiState.update { it.copy(availableTemplates = updatedTemplates) }

            val nextTemplateId = if (AutoGridGenerator.isAutoTemplateId(doc.templateId)) {
                val prefix = AutoGridGenerator.extractAutoVariantPrefix(doc.templateId) ?: "auto_grid_"
                "${prefix}${doc.photoCount.coerceAtLeast(1)}_${aspectRatio.name.lowercase()}"
            } else {
                doc.templateId
            }
            doc.copy(aspectRatio = aspectRatio, templateId = nextTemplateId)
        }
    }

    fun setVideoDurationPolicy(policy: VideoDurationPolicy) {
        historyManager.commitDiscrete { doc ->
            doc.copy(videoDurationPolicy = policy)
        }
    }

    fun beginStyleTransaction() {
        pausePlayback()
        historyManager.beginTransaction()
    }

    fun updateOuterMargin(factor: Float) {
        historyManager.updateInTransaction { doc ->
            doc.copy(style = doc.style.copy(outerMarginFactor = factor).clamped())
        }
    }

    fun updateInnerGutter(factor: Float) {
        historyManager.updateInTransaction { doc ->
            doc.copy(style = doc.style.copy(innerGutterFactor = factor).clamped())
        }
    }

    fun updateCornerRadius(factor: Float) {
        historyManager.updateInTransaction { doc ->
            doc.copy(style = doc.style.copy(cornerRadiusFactor = factor).clamped())
        }
    }

    fun commitStyleTransaction() {
        historyManager.commitTransaction()
    }

    fun selectBackground(background: CollageBackground) {
        pausePlayback()
        historyManager.commitDiscrete { doc ->
            doc.copy(background = background)
        }
    }

    fun onGestureStart() {
        pausePlayback()
        historyManager.beginTransaction()
    }

    fun onActiveEdgeChange(state: ActiveEdgeState?) {
        _activeEdge.value = state
    }

    fun onDividerDrag(splitId: String, newWeights: List<Float>) {
        historyManager.updateInTransaction { doc ->
            val updated = doc.splitWeightOverrides.toMutableMap()
            updated[splitId] = newWeights
            doc.copy(splitWeightOverrides = updated)
        }
    }

    fun onPolygonEdgeDrag(
        handle: PolygonEdgeHandle,
        startOverrides: Map<String, NormPoint>,
        deltaNormX: Float,
        deltaNormY: Float,
        layout: ResolvedLayout
    ) {
        val doc = historyManager.current
        val template = resolveCurrentTemplate(doc)
        val adjusted = CollageLayoutResolver.adjustPolygonEdge(
            template = template,
            startOverrides = startOverrides,
            handle = handle,
            deltaNormX = deltaNormX,
            deltaNormY = deltaNormY,
            canvasWidth = layout.canvasWidth,
            canvasHeight = layout.canvasHeight,
            style = doc.style
        )
        historyManager.updateInTransaction { curr ->
            curr.copy(polygonVertexOverrides = adjusted)
        }
    }

    fun onCellTransformDelta(
        slotIndex: Int,
        layout: ResolvedLayout,
        focalX: Float,
        focalY: Float,
        zoomFactor: Float,
        panDeltaX: Float,
        panDeltaY: Float,
        rotationDeltaDegrees: Float
    ) {
        val cell = layout.cellForSlot(slotIndex) ?: return
        val bitmap = _slotBitmaps.value[slotIndex] ?: return
        historyManager.updateInTransaction { doc ->
            val current = doc.transformFor(slotIndex)
            val next = CellMatrixEngine.applyFocalZoomAndPan(
                current = current,
                cellRect = cell.bounds,
                bitmapWidth = bitmap.width.toFloat(),
                bitmapHeight = bitmap.height.toFloat(),
                focalX = focalX,
                focalY = focalY,
                zoomFactor = zoomFactor,
                panDeltaX = panDeltaX,
                panDeltaY = panDeltaY,
                rotationDeltaDegrees = rotationDeltaDegrees
            )
            doc.copy(cellTransforms = doc.cellTransforms + (slotIndex to next))
        }
    }

    fun onGestureCommit() {
        historyManager.commitTransaction()
    }

    fun onSwapOverlayChange(state: SwapOverlayState?) {
        _swapOverlay.value = state
    }

    fun swapSlots(sourceSlot: Int, targetSlot: Int) {
        pausePlayback()
        if (sourceSlot == targetSlot) return
        historyManager.commitDiscrete { doc ->
            if (sourceSlot !in doc.slotMedia.indices || targetSlot !in doc.slotMedia.indices) {
                return@commitDiscrete doc
            }
            val media = doc.slotMedia.toMutableList()
            val tmp = media[sourceSlot]
            media[sourceSlot] = media[targetSlot]
            media[targetSlot] = tmp

            val transforms = doc.cellTransforms.toMutableMap()
            transforms[sourceSlot] = CellTransform.IDENTITY
            transforms[targetSlot] = CellTransform.IDENTITY

            doc.copy(slotMedia = media, cellTransforms = transforms)
        }

        _slotBitmaps.update { current ->
            val mutable = current.toMutableMap()
            val srcBmp = mutable[sourceSlot]
            val tgtBmp = mutable[targetSlot]
            if (tgtBmp != null) mutable[sourceSlot] = tgtBmp else mutable.remove(sourceSlot)
            if (srcBmp != null) mutable[targetSlot] = srcBmp else mutable.remove(targetSlot)
            mutable
        }
        _uiState.update { it.copy(selectedSlotIndex = targetSlot) }
    }

    fun replaceSelectedSlotPhoto(newUri: Uri) {
        pausePlayback()
        val slotIndex = _uiState.value.selectedSlotIndex ?: return
        viewModelScope.launch {
            val newMedia = buildInitialSlotMedia(newUri)
            historyManager.commitDiscrete { doc ->
                if (slotIndex !in doc.slotMedia.indices) return@commitDiscrete doc
                val mediaList = doc.slotMedia.toMutableList()
                mediaList[slotIndex] = newMedia
                val transforms = doc.cellTransforms + (slotIndex to CellTransform.IDENTITY)
                doc.copy(slotMedia = mediaList, cellTransforms = transforms)
            }
            val loaded = previewImageLoader.load(newMedia, currentPreviewLongEdgePx)
            if (loaded != null) {
                _slotBitmaps.update { it + (slotIndex to loaded) }
            }
        }
    }

    fun toggleSelectedSlotMute() {
        val slotIndex = _uiState.value.selectedSlotIndex ?: return
        historyManager.commitDiscrete { doc ->
            val slot = doc.slotMedia.getOrNull(slotIndex) ?: return@commitDiscrete doc
            if (!slot.isVideo) return@commitDiscrete doc
            val nextMuted = !slot.isMuted
            val nextVolume = if (!nextMuted && slot.volume <= 0f) 1f else slot.volume
            val updatedList = doc.slotMedia.toMutableList()
            updatedList[slotIndex] = slot.copy(isMuted = nextMuted, volume = nextVolume)
            doc.copy(slotMedia = updatedList)
        }
    }

    fun beginSelectedSlotVolumeTransaction() {
        historyManager.beginTransaction()
    }

    fun updateSelectedSlotVolume(volume: Float) {
        val slotIndex = _uiState.value.selectedSlotIndex ?: return
        val clamped = volume.coerceIn(0f, 1f)
        historyManager.updateInTransaction { doc ->
            val slot = doc.slotMedia.getOrNull(slotIndex) ?: return@updateInTransaction doc
            if (!slot.isVideo) return@updateInTransaction doc
            val updatedList = doc.slotMedia.toMutableList()
            updatedList[slotIndex] = slot.copy(
                volume = clamped,
                isMuted = clamped <= 0.001f
            )
            doc.copy(slotMedia = updatedList)
        }
    }

    fun commitSelectedSlotVolumeTransaction() {
        historyManager.commitTransaction()
    }

    fun rotateSelectedSlot90() {
        pausePlayback()
        val slotIndex = _uiState.value.selectedSlotIndex ?: return
        historyManager.commitDiscrete { doc ->
            val curr = doc.transformFor(slotIndex)
            val next = curr.copy(rotationDegrees = CellMatrixEngine.normalizeRotation(curr.rotationDegrees + 90f))
            doc.copy(cellTransforms = doc.cellTransforms + (slotIndex to next))
        }
    }

    fun flipSelectedSlotHorizontal() {
        pausePlayback()
        val slotIndex = _uiState.value.selectedSlotIndex ?: return
        historyManager.commitDiscrete { doc ->
            val curr = doc.transformFor(slotIndex)
            val next = curr.copy(flipHorizontal = !curr.flipHorizontal)
            doc.copy(cellTransforms = doc.cellTransforms + (slotIndex to next))
        }
    }

    fun resetSelectedSlotTransform() {
        pausePlayback()
        val slotIndex = _uiState.value.selectedSlotIndex ?: return
        historyManager.commitDiscrete { doc ->
            doc.copy(cellTransforms = doc.cellTransforms + (slotIndex to CellTransform.IDENTITY))
        }
    }

    fun undo() {
        pausePlayback()
        if (historyManager.undo()) {
            viewModelScope.launch {
                loadSlotPreviews(historyManager.current, currentPreviewLongEdgePx)
            }
        }
    }

    fun redo() {
        pausePlayback()
        if (historyManager.redo()) {
            viewModelScope.launch {
                loadSlotPreviews(historyManager.current, currentPreviewLongEdgePx)
            }
        }
    }

    companion object {
        private const val KEY_DRAFT_ID = "editor_draft_id"
        private const val DEFAULT_PREVIEW_LONG_EDGE_PX = 1024
    }

    class Factory(
        private val appContext: Context,
        private val applicationScope: CoroutineScope,
        private val draftRepository: CollageDraftRepository,
        private val draftMediaStore: DraftMediaStore,
        private val layoutRepository: LayoutTemplateRepository,
        private val previewImageLoader: PreviewImageLoader,
        private val handoffStore: PhotoPickHandoffStore,
        private val initialDraftId: String?,
        private val initialPickHandoffId: String?
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
            return CollageEditorViewModel(
                appContext = appContext.applicationContext,
                savedStateHandle = extras.createSavedStateHandle(),
                applicationScope = applicationScope,
                draftRepository = draftRepository,
                draftMediaStore = draftMediaStore,
                layoutRepository = layoutRepository,
                previewImageLoader = previewImageLoader,
                handoffStore = handoffStore,
                initialDraftId = initialDraftId,
                initialPickHandoffId = initialPickHandoffId
            ) as T
        }
    }
}
