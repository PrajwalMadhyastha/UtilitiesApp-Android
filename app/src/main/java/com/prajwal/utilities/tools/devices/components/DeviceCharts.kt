package com.prajwal.utilities.tools.devices.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

// Canvas charts, the same approach as the Wealth Tracker's growth chart.

/**
 * Vertical bars from a zero baseline with a dashed max line. Zero buckets draw a faint stub so
 * the time axis still reads as continuous.
 */
@Composable
fun EnergyBarChart(
    values: List<Double>,
    startLabel: String,
    endLabel: String,
    maxLabel: String,
    modifier: Modifier = Modifier,
    barColor: Color = MaterialTheme.colorScheme.primary
) {
    val stubColor = MaterialTheme.colorScheme.outlineVariant
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    Column(modifier) {
        Text(maxLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Canvas(Modifier.fillMaxWidth().height(170.dp).padding(top = 4.dp)) {
            if (values.isEmpty()) return@Canvas
            val max = values.maxOrNull()?.takeIf { it > 0 } ?: 1.0
            val slot = size.width / values.size
            val barWidth = (slot * 0.7f).coerceAtLeast(2f)
            drawLine(
                gridColor, Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 1f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))
            )
            drawLine(gridColor, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1f)
            values.forEachIndexed { i, v ->
                val x = i * slot + (slot - barWidth) / 2
                if (v <= 0.0) {
                    drawRect(stubColor, Offset(x, size.height - 2f), Size(barWidth, 2f))
                } else {
                    val h = (v / max).toFloat() * size.height
                    drawRoundRect(
                        barColor,
                        topLeft = Offset(x, size.height - h),
                        size = Size(barWidth, h),
                        cornerRadius = CornerRadius(barWidth / 4, barWidth / 4)
                    )
                }
            }
        }
        AxisLabels(startLabel, endLabel)
    }
}

/**
 * Power over time. [points] are (x in 0..1, watts). Gaps of more than a few minutes in the
 * samples break the line instead of drawing a misleading straight segment across them.
 */
@Composable
fun PowerLineChart(
    points: List<Pair<Float, Double>>,
    gapThreshold: Float,
    startLabel: String,
    endLabel: String,
    maxLabel: String,
    modifier: Modifier = Modifier,
    lineColor: Color = OnGreen
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    Column(modifier) {
        Text(maxLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Canvas(Modifier.fillMaxWidth().height(150.dp).padding(top = 4.dp)) {
            drawLine(
                gridColor, Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 1f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))
            )
            drawLine(gridColor, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1f)
            if (points.isEmpty()) return@Canvas
            val max = points.maxOf { it.second }.takeIf { it > 0 } ?: 1.0
            fun xOf(f: Float) = f * size.width
            fun yOf(w: Double) = size.height - (w / max).toFloat() * size.height * 0.95f

            val line = Path()
            val fill = Path()
            var segStartX = 0f
            var prev: Pair<Float, Double>? = null
            fun closeFill(lastX: Float) {
                fill.lineTo(lastX, size.height)
                fill.lineTo(segStartX, size.height)
                fill.close()
            }
            points.forEach { p ->
                val x = xOf(p.first)
                val y = yOf(p.second)
                val previous = prev
                if (previous == null || p.first - previous.first > gapThreshold) {
                    if (previous != null) closeFill(xOf(previous.first))
                    line.moveTo(x, y)
                    fill.moveTo(x, size.height)
                    fill.lineTo(x, y)
                    segStartX = x
                } else {
                    line.lineTo(x, y)
                    fill.lineTo(x, y)
                }
                prev = p
            }
            prev?.let { closeFill(xOf(it.first)) }

            drawPath(fill, Brush.verticalGradient(listOf(lineColor.copy(alpha = 0.25f), Color.Transparent)))
            drawPath(line, lineColor, style = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        AxisLabels(startLabel, endLabel)
    }
}

@Composable
private fun AxisLabels(start: String, end: String) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(start, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(end, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
