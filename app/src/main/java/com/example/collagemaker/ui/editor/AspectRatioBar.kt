package com.example.collagemaker.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.collagemaker.layout.CollageAspectRatio
import com.example.collagemaker.ui.theme.StudioAccent
import com.example.collagemaker.ui.theme.StudioAccentContainer
import com.example.collagemaker.ui.theme.StudioSurfaceElevated
import com.example.collagemaker.ui.theme.StudioTextPrimary
import com.example.collagemaker.ui.theme.StudioTextSecondary

@Composable
fun AspectRatioBar(
    selectedRatio: CollageAspectRatio,
    onSelectRatio: (CollageAspectRatio) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(items = CollageAspectRatio.entries, key = { it.name }) { aspect ->
            val isSelected = aspect == selectedRatio
            val (boxW, boxH) = aspect.dimensionsForLongEdge(30)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .width(56.dp)
                    .clickable { onSelectRatio(aspect) }
            ) {
                Box(
                    modifier = Modifier.size(36.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier.size(width = boxW.dp, height = boxH.dp),
                        shape = RoundedCornerShape(4.dp),
                        color = if (isSelected) StudioAccentContainer else StudioSurfaceElevated,
                        border = BorderStroke(
                            width = if (isSelected) 2.dp else 1.dp,
                            color = if (isSelected) StudioAccent else Color(0xFF565B66)
                        )
                    ) {}
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = aspect.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isSelected) StudioTextPrimary else StudioTextSecondary
                )
            }
        }
    }
}
