package com.example.collagemaker.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.collagemaker.export.CollageBackground
import com.example.collagemaker.ui.theme.StudioAccent

@Composable
fun BackgroundControlsPanel(
    selectedBackground: CollageBackground,
    onSelectBackground: (CollageBackground) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(items = CollageBackground.PRESETS) { bg ->
            val isSelected = bg == selectedBackground
            Surface(
                modifier = Modifier
                    .size(44.dp)
                    .clickable { onSelectBackground(bg) },
                shape = CircleShape,
                border = BorderStroke(
                    width = if (isSelected) 3.dp else 1.dp,
                    color = if (isSelected) StudioAccent else Color(0xFF4A4E58)
                )
            ) {
                when (bg) {
                    is CollageBackground.Solid -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(bg.argb.toInt()))
                        )
                    }

                    is CollageBackground.LinearGradient -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.linearGradient(
                                        listOf(
                                            Color(bg.startArgb.toInt()),
                                            Color(bg.endArgb.toInt())
                                        )
                                    )
                                )
                        )
                    }
                }
            }
        }
    }
}
