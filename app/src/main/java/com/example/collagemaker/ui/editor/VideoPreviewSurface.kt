package com.example.collagemaker.ui.editor

import android.view.SurfaceView
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.MultipleInputVideoGraph
import androidx.media3.transformer.CompositionPlayer
import com.example.collagemaker.export.BuiltComposition
import com.example.collagemaker.export.VideoCompositionBuilder
import com.example.collagemaker.export.VideoTimelinePlanner
import com.example.collagemaker.history.CollageDocument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Live WYSIWYG preview player rendering the exact same [VideoCompositionBuilder]
 * GPU framing, polygon masks, HDR-to-SDR tone mapping, and audio mixing used on export.
 * Uses [SurfaceView] because Media3's [CompositionPlayer] rejects [android.view.TextureView].
 */
@UnstableApi
@Composable
fun VideoPreviewSurface(
    document: CollageDocument,
    compositionBuilder: VideoCompositionBuilder,
    previewLongEdgePx: Int,
    seekRequestMs: Long?,
    onSeekConsumed: () -> Unit,
    onPositionChanged: (positionMs: Long, durationMs: Long) -> Unit,
    onPlaybackEnded: () -> Unit,
    onPlaybackError: (String) -> Unit,
    onTapToPause: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val interactionSource = remember { MutableInteractionSource() }

    val playerHolder = remember { arrayOfNulls<CompositionPlayer>(1) }
    val builtHolder = remember { arrayOfNulls<BuiltComposition>(1) }
    val surfaceView = remember {
        SurfaceView(context).apply {
            setZOrderMediaOverlay(true)
        }
    }

    LaunchedEffect(
        document.templateId,
        document.aspectRatio,
        document.style,
        document.background,
        document.slotMedia,
        document.cellTransforms,
        document.splitWeightOverrides,
        document.polygonVertexOverrides,
        document.videoDurationPolicy,
        previewLongEdgePx
    ) {
        try {
            // Build static base + composition off the main thread.
            val built = withContext(Dispatchers.IO) {
                val plan = VideoTimelinePlanner.plan(document)
                if (plan.slotPlans.isEmpty()) return@withContext null
                val (w, h) = document.aspectRatio.videoDimensionsForLongEdge(
                    previewLongEdgePx.coerceIn(360, 720)
                )
                compositionBuilder.build(
                    document = document,
                    plan = plan,
                    // Limit live preview decoders to 4 concurrent video slots for smooth playback.
                    slotBatch = plan.slotPlans.take(4),
                    outW = w,
                    outH = h,
                    frameRate = 30
                )
            } ?: run {
                onPlaybackEnded()
                return@LaunchedEffect
            }

            // Release any prior player cleanly before attaching the new one.
            playerHolder[0]?.let { oldPlayer ->
                runCatching { oldPlayer.clearVideoSurfaceView(surfaceView) }
                runCatching { oldPlayer.release() }
            }
            builtHolder[0]?.cleanup()
            builtHolder[0] = built

            val player = CompositionPlayer.Builder(context)
                .setVideoGraphFactory(MultipleInputVideoGraph.Factory())
                .build()
            playerHolder[0] = player
            player.setVideoSurfaceView(surfaceView)
            player.repeatMode = Player.REPEAT_MODE_ALL
            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) {
                        onPlaybackEnded()
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    onPlaybackError(error.localizedMessage ?: "Unable to preview this video.")
                }
            })
            player.setComposition(built.composition)
            player.prepare()
            seekRequestMs?.let {
                player.seekTo(it.coerceIn(0L, built.totalDurationMs))
                onSeekConsumed()
            }
            player.play()
            onPositionChanged(0L, built.totalDurationMs)

            while (isActive) {
                val current = playerHolder[0] ?: break
                onPositionChanged(
                    current.currentPosition.coerceAtLeast(0L),
                    built.totalDurationMs.coerceAtLeast(1L)
                )
                delay(100L)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            onPlaybackError(t.localizedMessage ?: "Unable to start video preview.")
        }
    }

    LaunchedEffect(seekRequestMs) {
        val target = seekRequestMs ?: return@LaunchedEffect
        val player = playerHolder[0] ?: return@LaunchedEffect
        val dur = builtHolder[0]?.totalDurationMs ?: Long.MAX_VALUE
        player.seekTo(target.coerceIn(0L, dur))
        onSeekConsumed()
    }

    DisposableEffect(Unit) {
        onDispose {
            playerHolder[0]?.let { oldPlayer ->
                runCatching { oldPlayer.clearVideoSurfaceView(surfaceView) }
                runCatching { oldPlayer.release() }
            }
            playerHolder[0] = null
            builtHolder[0]?.cleanup()
            builtHolder[0] = null
        }
    }

    AndroidView(
        factory = { surfaceView },
        modifier = modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onTapToPause
        )
    )
}
