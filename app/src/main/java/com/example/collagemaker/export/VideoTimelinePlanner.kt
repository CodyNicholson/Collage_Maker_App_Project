package com.example.collagemaker.export

import com.example.collagemaker.history.CollageDocument
import com.example.collagemaker.history.VideoDurationPolicy
import kotlin.math.sqrt

data class VideoSlotPlan(
    val slotIndex: Int,
    val clipStartMs: Long,
    val clipEndMs: Long,
    val loop: Boolean,
    val freezeTailMs: Long,
    val includeAudio: Boolean,
    val gain: Float
)

data class VideoTimelinePlan(
    val totalDurationMs: Long,
    val policy: VideoDurationPolicy,
    val slotPlans: List<VideoSlotPlan>,
    val unmutedAudioCount: Int
)

object VideoTimelinePlanner {

    private const val MIN_LOOP_OR_FREEZE_MS = 1000L
    private const val MIN_SHORTEST_MS = 500L

    fun plan(
        document: CollageDocument,
        policy: VideoDurationPolicy = document.videoDurationPolicy,
        muteAllAudio: Boolean = false
    ): VideoTimelinePlan {
        val videoEntries = document.slotMedia.mapIndexedNotNull { index, media ->
            if (media.isVideo) index to media else null
        }
        if (videoEntries.isEmpty()) {
            return VideoTimelinePlan(
                totalDurationMs = 0L,
                policy = policy,
                slotPlans = emptyList(),
                unmutedAudioCount = 0
            )
        }

        val knownDurations = videoEntries.map { (_, m) -> m.effectiveDurationMs }.filter { it > 0L }
        val totalDurationMs = when (policy) {
            VideoDurationPolicy.MATCH_LONGEST_LOOP,
            VideoDurationPolicy.MATCH_LONGEST_FREEZE -> {
                (knownDurations.maxOrNull() ?: MIN_LOOP_OR_FREEZE_MS).coerceAtLeast(MIN_LOOP_OR_FREEZE_MS)
            }

            VideoDurationPolicy.MATCH_SHORTEST -> {
                (knownDurations.minOrNull() ?: MIN_SHORTEST_MS).coerceAtLeast(MIN_SHORTEST_MS)
            }
        }

        val unmutedCount = if (muteAllAudio) {
            0
        } else {
            videoEntries.count { (_, m) -> m.effectiveVolume > 0f }
        }

        // Headroom scaling prevents clipping when multiple unmuted tracks mix simultaneously.
        val headroomFactor = if (unmutedCount >= 2) {
            1f / sqrt(unmutedCount.toFloat())
        } else {
            1f
        }

        val slotPlans = videoEntries.map { (slotIndex, media) ->
            val rawDuration = media.effectiveDurationMs.let { if (it > 0L) it else totalDurationMs }
            val startMs = media.trimStartMs.coerceAtLeast(0L)
            val naturalEndMs = startMs + rawDuration

            val clipEndMs: Long
            val loop: Boolean
            val freezeTailMs: Long

            when (policy) {
                VideoDurationPolicy.MATCH_LONGEST_LOOP -> {
                    clipEndMs = naturalEndMs
                    loop = rawDuration < totalDurationMs
                    freezeTailMs = 0L
                }

                VideoDurationPolicy.MATCH_LONGEST_FREEZE -> {
                    clipEndMs = naturalEndMs
                    loop = false
                    freezeTailMs = (totalDurationMs - rawDuration).coerceAtLeast(0L)
                }

                VideoDurationPolicy.MATCH_SHORTEST -> {
                    clipEndMs = startMs + minOf(rawDuration, totalDurationMs)
                    loop = false
                    freezeTailMs = 0L
                }
            }

            val effVol = if (muteAllAudio) 0f else media.effectiveVolume
            val includeAudio = effVol > 0f
            val gain = if (includeAudio) (effVol * headroomFactor).coerceIn(0f, 1f) else 0f

            VideoSlotPlan(
                slotIndex = slotIndex,
                clipStartMs = startMs,
                clipEndMs = clipEndMs,
                loop = loop,
                freezeTailMs = freezeTailMs,
                includeAudio = includeAudio,
                gain = gain
            )
        }

        return VideoTimelinePlan(
            totalDurationMs = totalDurationMs,
            policy = policy,
            slotPlans = slotPlans,
            unmutedAudioCount = unmutedCount
        )
    }
}
