package com.example.collagemaker.export

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import com.example.collagemaker.history.CollageDocument
import com.example.collagemaker.history.VideoDurationPolicy
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ExportUiState(
    val config: ExportConfig = ExportConfig(),
    val videoConfig: VideoExportConfig = VideoExportConfig(),
    val exportAsVideo: Boolean = false,
    val isExporting: Boolean = false,
    val progress: Float = 0f,
    val lastResult: ExportResult? = null
)

@UnstableApi
class ExportViewModel(
    private val exporter: CollageExporter,
    private val videoExporter: VideoCollageExporter? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(ExportUiState())
    val uiState: StateFlow<ExportUiState> = _uiState.asStateFlow()

    private var exportJob: Job? = null

    fun prepareForDocument(document: CollageDocument) {
        _uiState.update {
            it.copy(
                exportAsVideo = document.hasVideo && videoExporter != null,
                videoConfig = it.videoConfig.copy(durationPolicy = document.videoDurationPolicy),
                lastResult = null,
                progress = 0f
            )
        }
    }

    fun setExportAsVideo(asVideo: Boolean) {
        _uiState.update { it.copy(exportAsVideo = asVideo && videoExporter != null, lastResult = null) }
    }

    fun setTier(tier: ExportQualityTier) {
        _uiState.update { it.copy(config = it.config.copy(tier = tier), lastResult = null) }
    }

    fun setFormat(format: ExportFormat) {
        _uiState.update { it.copy(config = it.config.copy(format = format), lastResult = null) }
    }

    fun setQuality(quality: Int) {
        _uiState.update {
            it.copy(config = it.config.copy(quality = quality.coerceIn(50, 100)), lastResult = null)
        }
    }

    fun setVideoTier(tier: VideoResolutionTier) {
        _uiState.update { it.copy(videoConfig = it.videoConfig.copy(tier = tier), lastResult = null) }
    }

    fun setVideoCodec(codec: VideoCodecOption) {
        _uiState.update { it.copy(videoConfig = it.videoConfig.copy(codec = codec), lastResult = null) }
    }

    fun setVideoFrameRate(fps: Int) {
        _uiState.update { it.copy(videoConfig = it.videoConfig.copy(frameRate = fps), lastResult = null) }
    }

    fun setVideoDurationPolicy(policy: VideoDurationPolicy) {
        _uiState.update { it.copy(videoConfig = it.videoConfig.copy(durationPolicy = policy), lastResult = null) }
    }

    fun setMuteAllAudio(muteAll: Boolean) {
        _uiState.update { it.copy(videoConfig = it.videoConfig.copy(muteAllAudio = muteAll), lastResult = null) }
    }

    fun startExport(document: CollageDocument) {
        if (exportJob?.isActive == true) return
        val state = _uiState.value
        _uiState.update { it.copy(isExporting = true, progress = 0f, lastResult = null) }

        exportJob = viewModelScope.launch {
            val result = if (state.exportAsVideo && document.hasVideo && videoExporter != null) {
                videoExporter.export(
                    document = document,
                    config = state.videoConfig,
                    onProgress = { p ->
                        _uiState.update { s -> s.copy(progress = p) }
                    }
                )
            } else {
                exporter.export(
                    document = document,
                    config = state.config,
                    onProgress = { p ->
                        _uiState.update { s -> s.copy(progress = p) }
                    }
                )
            }
            _uiState.update {
                it.copy(
                    isExporting = false,
                    progress = if (result is ExportResult.Success) 1f else 0f,
                    lastResult = result
                )
            }
        }
    }

    fun cancelExport() {
        exportJob?.cancel()
        exportJob = null
        _uiState.update { it.copy(isExporting = false, progress = 0f) }
    }

    fun clearResult() {
        _uiState.update { it.copy(lastResult = null, progress = 0f) }
    }

    class Factory(
        private val exporter: CollageExporter,
        private val videoExporter: VideoCollageExporter? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ExportViewModel(exporter, videoExporter) as T
        }
    }
}
