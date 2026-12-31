package com.example.collagemaker.export

import com.example.collagemaker.history.CollageDocument
import com.example.collagemaker.history.SlotMedia
import com.example.collagemaker.history.SlotMediaType
import com.example.collagemaker.history.VideoDurationPolicy
import com.example.collagemaker.layout.CollageAspectRatio
import com.example.collagemaker.layout.LayoutJson
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.sqrt

class VideoTimelinePlannerTest {

    @Test
    fun videoDimensionsAreAlwaysEvenAcrossAll10Ratios() {
        for (tier in listOf(1920, 3840)) {
            for (aspect in CollageAspectRatio.entries) {
                val (w, h) = aspect.videoDimensionsForLongEdge(tier)
                assertTrue(w >= 2 && w % 2 == 0, "Width $w not even for ${aspect.label} @ $tier")
                assertTrue(h >= 2 && h % 2 == 0, "Height $h not even for ${aspect.label} @ $tier")
            }
        }
    }

    @Test
    fun matchLongestLoopLoopsShorterAndAppliesHeadroomGain() {
        val doc = CollageDocument(
            templateId = "grid_3_hero_top",
            slotMedia = listOf(
                SlotMedia("v1", mediaType = SlotMediaType.VIDEO, durationMs = 4000L, hasAudio = true, volume = 1f),
                SlotMedia("v2", mediaType = SlotMediaType.VIDEO, durationMs = 10000L, hasAudio = true, volume = 0.8f),
                SlotMedia("p1", mediaType = SlotMediaType.IMAGE)
            ),
            videoDurationPolicy = VideoDurationPolicy.MATCH_LONGEST_LOOP
        )

        val plan = VideoTimelinePlanner.plan(doc)
        assertEquals(10_000L, plan.totalDurationMs)
        assertEquals(2, plan.slotPlans.size)
        assertEquals(2, plan.unmutedAudioCount)

        val expectedScale = 1f / sqrt(2f)
        val p0 = plan.slotPlans[0]
        assertTrue(p0.loop)
        assertEquals(0L, p0.freezeTailMs)
        assertTrue(p0.includeAudio)
        assertEquals(1f * expectedScale, p0.gain, 1e-4f)

        val p1 = plan.slotPlans[1]
        assertFalse(p1.loop)
        assertEquals(0L, p1.freezeTailMs)
        assertTrue(p1.includeAudio)
        assertEquals(0.8f * expectedScale, p1.gain, 1e-4f)
    }

    @Test
    fun matchLongestFreezeAndShortestAndMuteBehavior() {
        val doc = CollageDocument(
            templateId = "grid_2_editorial_stack",
            slotMedia = listOf(
                SlotMedia("v1", mediaType = SlotMediaType.VIDEO, durationMs = 3000L, hasAudio = true, isMuted = true, volume = 1f),
                SlotMedia("v2", mediaType = SlotMediaType.VIDEO, durationMs = 9000L, hasAudio = true, isMuted = false, volume = 0.6f)
            )
        )

        val freezePlan = VideoTimelinePlanner.plan(doc, VideoDurationPolicy.MATCH_LONGEST_FREEZE)
        assertEquals(9000L, freezePlan.totalDurationMs)
        assertEquals(6000L, freezePlan.slotPlans[0].freezeTailMs)
        assertFalse(freezePlan.slotPlans[0].includeAudio)
        assertEquals(0f, freezePlan.slotPlans[0].gain)
        assertEquals(1, freezePlan.unmutedAudioCount)
        assertEquals(0.6f, freezePlan.slotPlans[1].gain, 1e-4f)

        val shortestPlan = VideoTimelinePlanner.plan(doc, VideoDurationPolicy.MATCH_SHORTEST)
        assertEquals(3000L, shortestPlan.totalDurationMs)
        assertEquals(3000L, shortestPlan.slotPlans[1].clipEndMs)

        val masterMuted = VideoTimelinePlanner.plan(doc, VideoDurationPolicy.MATCH_LONGEST_LOOP, muteAllAudio = true)
        assertEquals(0, masterMuted.unmutedAudioCount)
        assertTrue(masterMuted.slotPlans.all { !it.includeAudio && it.gain == 0f })
    }

    @Test
    fun legacyV1DocumentJsonDeserializesWithVideoDefaults() {
        val legacyJson = """
            {
              "schemaVersion": 1,
              "templateId": "grid_2_editorial_stack",
              "aspectRatio": "4:5",
              "slotMedia": [
                { "sourceUri": "content://media/picker/1" },
                { "sourceUri": "content://media/picker/2" }
              ]
            }
        """.trimIndent()

        val doc = LayoutJson.decodeFromString(CollageDocument.serializer(), legacyJson)
        assertFalse(doc.hasVideo)
        assertEquals(VideoDurationPolicy.MATCH_LONGEST_LOOP, doc.videoDurationPolicy)
        assertEquals(SlotMediaType.IMAGE, doc.slotMedia[0].mediaType)
        assertEquals(1f, doc.slotMedia[0].volume)
        assertFalse(doc.slotMedia[0].isMuted)
    }

    @Test
    fun withUpdatedMediaPreservesAudioState() {
        val doc = CollageDocument(
            templateId = "grid_2_editorial_stack",
            slotMedia = listOf(
                SlotMedia(
                    sourceUri = "content://media/picker/v1",
                    mediaType = SlotMediaType.VIDEO,
                    isMuted = true,
                    volume = 0.4f,
                    trimStartMs = 500L
                )
            )
        )
        val updated = doc.withUpdatedMedia(
            mapOf(
                "content://media/picker/v1" to SlotMedia(
                    sourceUri = "content://media/picker/v1",
                    localFilePath = "/files/draft_media/abc.vid",
                    assetHash = "abc",
                    mediaType = SlotMediaType.VIDEO,
                    durationMs = 8000L,
                    hasAudio = true
                )
            )
        )
        val slot = updated.slotMedia.first()
        assertEquals("/files/draft_media/abc.vid", slot.localFilePath)
        assertTrue(slot.isMuted)
        assertEquals(0.4f, slot.volume, 1e-5f)
        assertEquals(500L, slot.trimStartMs)
        assertEquals(8000L, slot.durationMs)
        assertTrue(slot.hasAudio)
    }
}
