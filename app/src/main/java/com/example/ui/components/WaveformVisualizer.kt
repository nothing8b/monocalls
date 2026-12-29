package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.R
import kotlin.math.PI
import kotlin.math.sin

@Composable
fun CarrierWaveIndicator(
    isActive: Boolean,
    modifier: Modifier = Modifier,
) {
    val activeColor = MaterialTheme.colorScheme.onBackground
    val idleColor = MaterialTheme.colorScheme.outline
    val cdText = stringResource(R.string.cd_carrier_wave)

    val transition = rememberInfiniteTransition(label = "carrier_wave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "carrier_phase",
    )

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .semantics { contentDescription = cdText },
    ) {
        val midY = size.height / 2f
        if (!isActive) {
            drawLine(
                color = idleColor.copy(alpha = 0.55f),
                start = Offset(0f, midY),
                end = Offset(size.width, midY),
                strokeWidth = 1.dp.toPx(),
            )
            return@Canvas
        }

        val amplitude = size.height * 0.28f
        val steps = 80
        val path = Path()
        for (i in 0..steps) {
            val fraction = i.toFloat() / steps
            val x = fraction * size.width
            // Taper ends cleanly to zero for a crisp laboratory oscilloscope look.
            val envelope = sin(fraction * PI).toFloat()
            val wave = sin(fraction * 4f * PI - phase).toFloat()
            val y = midY + wave * amplitude * envelope
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }

        drawPath(
            path = path,
            color = activeColor,
            style = Stroke(width = 1.75.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}
