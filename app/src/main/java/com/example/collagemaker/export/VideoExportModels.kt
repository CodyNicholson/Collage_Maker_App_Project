package com.example.collagemaker.export

import androidx.media3.common.MimeTypes
import com.example.collagemaker.history.VideoDurationPolicy

enum class VideoResolutionTier(
    val label: String,
    val shortLabel: String,
    val longEdgePx: Int
) {
    FULL_HD_1080P("1080p Full HD", "1080p", 1920),
    ULTRA_HD_4K("4K Ultra HD", "4K", 3840)
}

enum class VideoCodecOption(
    val label: String,
    val shortLabel: String,
    val mimeType: String
) {
    H264("H.264 (Best Compatibility)", "H.264", MimeTypes.VIDEO_H264),
    HEVC("H.265 / HEVC (Smaller)", "HEVC", MimeTypes.VIDEO_H265)
}

data class VideoExportConfig(
    val tier: VideoResolutionTier = VideoResolutionTier.FULL_HD_1080P,
    val codec: VideoCodecOption = VideoCodecOption.H264,
    val frameRate: Int = 30,
    val durationPolicy: VideoDurationPolicy = VideoDurationPolicy.MATCH_LONGEST_LOOP,
    val muteAllAudio: Boolean = false
)
