package com.example.collagemaker.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.collagemaker.layout.LayoutStyle
import com.example.collagemaker.ui.theme.StudioTextPrimary
import com.example.collagemaker.ui.theme.StudioTextSecondary
import kotlin.math.roundToInt

@Composable
fun BorderControlsPanel(
    style: LayoutStyle,
    onBeginChange: () -> Unit,
    onOuterMarginChange: (Float) -> Unit,
    onInnerGutterChange: (Float) -> Unit,
    onCornerRadiusChange: (Float) -> Unit,
    onCommitChange: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        StyleSliderRow(
            label = "Outer Margin",
            value = style.outerMarginFactor,
            maxValue = LayoutStyle.MAX_OUTER_MARGIN_FACTOR,
            onBeginChange = onBeginChange,
            onValueChange = onOuterMarginChange,
            onCommitChange = onCommitChange
        )
        StyleSliderRow(
            label = "Spacing",
            value = style.innerGutterFactor,
            maxValue = LayoutStyle.MAX_INNER_GUTTER_FACTOR,
            onBeginChange = onBeginChange,
            onValueChange = onInnerGutterChange,
            onCommitChange = onCommitChange
        )
        StyleSliderRow(
            label = "Corners",
            value = style.cornerRadiusFactor,
            maxValue = LayoutStyle.MAX_CORNER_RADIUS_FACTOR,
            onBeginChange = onBeginChange,
            onValueChange = onCornerRadiusChange,
            onCommitChange = onCommitChange
        )
    }
}

@Composable
private fun StyleSliderRow(
    label: String,
    value: Float,
    maxValue: Float,
    onBeginChange: () -> Unit,
    onValueChange: (Float) -> Unit,
    onCommitChange: () -> Unit
) {
    var inDrag by remember { mutableStateOf(false) }
    val percent = ((value / maxValue) * 100f).roundToInt().coerceIn(0, 100)

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = StudioTextPrimary
            )
            Text(
                text = "$percent%",
                style = MaterialTheme.typography.labelSmall,
                color = StudioTextSecondary
            )
        }
        Slider(
            value = value.coerceIn(0f, maxValue),
            onValueChange = { newValue ->
                if (!inDrag) {
                    inDrag = true
                    onBeginChange()
                }
                onValueChange(newValue)
            },
            onValueChangeFinished = {
                if (inDrag) {
                    inDrag = false
                    onCommitChange()
                }
            },
            valueRange = 0f..maxValue
        )
    }
}
