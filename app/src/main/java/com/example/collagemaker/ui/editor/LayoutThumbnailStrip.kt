package com.example.collagemaker.ui.editor

import android.graphics.Paint
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.collagemaker.layout.CollageAspectRatio
import com.example.collagemaker.layout.CollageLayoutResolver
import com.example.collagemaker.layout.LayoutStyle
import com.example.collagemaker.layout.LayoutTemplate
import com.example.collagemaker.layout.toAndroidPath
import com.example.collagemaker.ui.theme.StudioAccent
import com.example.collagemaker.ui.theme.StudioSurfaceElevated
import com.example.collagemaker.ui.theme.StudioTextPrimary
import com.example.collagemaker.ui.theme.StudioTextSecondary

@Composable
fun LayoutThumbnailStrip(
    templates: List<LayoutTemplate>,
    selectedTemplateId: String,
    aspectRatio: CollageAspectRatio,
    onSelectTemplate: (LayoutTemplate) -> Unit,
    isSideRail: Boolean = false,
    modifier: Modifier = Modifier
) {
    // Render each template preview proportionally to the active aspect ratio.
    val (thumbW, thumbH) = remember(aspectRatio) {
        val ratio = aspectRatio.ratio
        if (ratio >= 1f) {
            val w = 68f
            val h = (w / ratio).coerceIn(28f, 56f)
            w.dp to h.dp
        } else {
            val h = 56f
            val w = (h * ratio).coerceIn(26f, 56f)
            w.dp to h.dp
        }
    }

    if (isSideRail) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(items = templates, key = { it.id }) { template ->
                LayoutThumbnailItem(
                    template = template,
                    isSelected = template.id == selectedTemplateId,
                    thumbWidth = thumbW,
                    thumbHeight = thumbH,
                    onClick = { onSelectTemplate(template) }
                )
            }
        }
    } else {
        LazyRow(
            modifier = modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items(items = templates, key = { it.id }) { template ->
                LayoutThumbnailItem(
                    template = template,
                    isSelected = template.id == selectedTemplateId,
                    thumbWidth = thumbW,
                    thumbHeight = thumbH,
                    onClick = { onSelectTemplate(template) }
                )
            }
        }
    }
}

@Composable
private fun LayoutThumbnailItem(
    template: LayoutTemplate,
    isSelected: Boolean,
    thumbWidth: Dp,
    thumbHeight: Dp,
    onClick: () -> Unit
) {
    val itemWidth = maxOf(68.dp, thumbWidth + 4.dp)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(itemWidth)
    ) {
        Box(
            modifier = Modifier
                .size(width = itemWidth, height = 60.dp)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = StudioSurfaceElevated,
                border = BorderStroke(
                    width = if (isSelected) 2.dp else 1.dp,
                    color = if (isSelected) StudioAccent else Color(0xFF33363E)
                ),
                modifier = Modifier.size(width = thumbWidth, height = thumbHeight)
            ) {
                val cellPaint = remember {
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.FILL
                    }
                }
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(4.dp)
                ) {
                    val resolved = CollageLayoutResolver.resolve(
                        template = template,
                        canvasWidth = size.width,
                        canvasHeight = size.height,
                        style = LayoutStyle(
                            outerMarginFactor = 0.02f,
                            innerGutterFactor = 0.055f,
                            cornerRadiusFactor = 0.05f
                        )
                    )
                    cellPaint.color = if (isSelected) {
                        0xFF8AB4FF.toInt()
                    } else {
                        0xFFC8CDD8.toInt()
                    }
                    drawIntoCanvas { canvas ->
                        for (cell in resolved.cells) {
                            canvas.nativeCanvas.drawPath(cell.shape.toAndroidPath(), cellPaint)
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = template.displayName,
            style = MaterialTheme.typography.labelSmall,
            color = if (isSelected) StudioTextPrimary else StudioTextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
