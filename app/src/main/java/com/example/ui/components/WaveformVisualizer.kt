package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.R

@Composable
fun WaveformVisualizer(
    samples: List<Float>,
    isActive: Boolean,
    modifier: Modifier = Modifier,
) {
    val activeColor = MaterialTheme.colorScheme.onBackground
    val idleColor = MaterialTheme.colorScheme.outline
    val cdText = stringResource(R.string.cd_mic_level)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .semantics { contentDescription = cdText },
    ) {
        val count = samples.size.coerceAtLeast(1)
        val slotWidth = size.width / count
        val barWidth = (slotWidth * 0.42f).coerceIn(2.dp.toPx(), 4.dp.toPx())
        val centerY = size.height / 2f
        val maxBarHeight = size.height * 0.86f
        val minBarHeight = if (isActive) 4.dp.toPx() else 2.dp.toPx()

        // Subtle centerline when inactive
        if (!isActive) {
            drawLine(
                color = idleColor.copy(alpha = 0.5f),
                start = Offset(0f, centerY),
                end = Offset(size.width, centerY),
                strokeWidth = 1.dp.toPx(),
            )
        }

        samples.forEachIndexed { index, rawLevel ->
            val level = if (isActive) rawLevel.coerceIn(0f, 1f) else 0f
            val barHeight = (minBarHeight + level * (maxBarHeight - minBarHeight))
                .coerceAtMost(maxBarHeight)
            val x = index * slotWidth + (slotWidth - barWidth) / 2f
            val y = centerY - barHeight / 2f
            val alpha = if (isActive) (0.32f + level * 0.68f) else 0.45f

            drawRoundRect(
                color = (if (isActive) activeColor else idleColor).copy(alpha = alpha),
                topLeft = Offset(x, y),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}
