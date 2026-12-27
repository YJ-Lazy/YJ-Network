package io.nekohasekai.sfa.compose

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.max

@Composable
fun LineChart(
    data: List<Float>,
    modifier: Modifier = Modifier,
    lineColor: Color = MaterialTheme.colorScheme.primary,
    gridColor: Color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
    animate: Boolean = true,
    smooth: Boolean = false,
) {
    val animationProgress = remember { Animatable(if (animate) 0f else 1f) }

    LaunchedEffect(data) {
        if (animate) {
            animationProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 300),
            )
        }
    }

    Canvas(
        modifier =
        modifier
            .fillMaxWidth()
            .height(80.dp),
    ) {
        val width = size.width
        val height = size.height
        val maxValue = max(data.maxOrNull() ?: 1f, 1f) * 1.2f // Add 20% padding
        val pointCount = data.size

        // Draw horizontal grid lines
        if (gridColor != Color.Transparent) {
            val gridLineCount = 3
            for (i in 0..gridLineCount) {
                val y = height * i / gridLineCount
                drawLine(
                    color = gridColor,
                    start = Offset(0f, y),
                    end = Offset(width, y),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f), 0f),
                )
            }
        }

        if (pointCount > 1) {
            val path = Path()
            val spacing = width / (pointCount - 1).toFloat()

            // Calculate points
            val points =
                data.mapIndexed { index, value ->
                    val x = index * spacing
                    val normalizedValue = (value / maxValue).coerceIn(0f, 1f)
                    val y = height * (1 - normalizedValue)
                    Offset(x, y)
                }

            // Build the path
            path.moveTo(points[0].x, points[0].y)
            val progressIndex = ((points.size - 1) * animationProgress.value).toInt().coerceIn(0, points.lastIndex)
            for (i in 1..progressIndex) {
                val prev = points[i - 1]
                val current = points[i]
                if (smooth) {
                    val middle = (prev.x + current.x) / 2f
                    path.cubicTo(middle, prev.y, middle, current.y, current.x, current.y)
                } else {
                    path.lineTo(current.x, current.y)
                }
            }

            // Draw the line
            drawPath(
                path = path,
                color = lineColor,
                style =
                Stroke(
                    width = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )

            // Draw gradient fill under the line
            val fillPath = Path()
            fillPath.addPath(path)

            fillPath.lineTo(points[progressIndex].x, height)
            fillPath.lineTo(0f, height)
            fillPath.close()
            drawPath(path = fillPath, color = lineColor.copy(alpha = 0.12f))
        }
    }
}
