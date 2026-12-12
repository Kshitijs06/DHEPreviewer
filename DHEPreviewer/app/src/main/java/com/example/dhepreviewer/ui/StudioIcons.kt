package com.example.dhepreviewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
internal fun HamburgerMenuIcon(tint: Color, iconSize: Dp = 22.dp) {
    Canvas(modifier = Modifier.size(iconSize)) {
        val stroke = 2.2.dp.toPx()
        val xStart = size.width * 0.12f
        val xEnd = size.width * 0.88f
        for (fraction in floatArrayOf(0.24f, 0.5f, 0.76f)) {
            val y = size.height * fraction
            drawLine(
                color = tint,
                start = Offset(xStart, y),
                end = Offset(xEnd, y),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
internal fun InsightsIcon(tint: Color, iconSize: Dp = 22.dp) {
    Canvas(modifier = Modifier.size(iconSize)) {
        val stroke = 1.9.dp.toPx()
        val corner = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())
        drawRoundRect(
            color = tint,
            topLeft = Offset(size.width * 0.12f, size.height * 0.12f),
            size = Size(size.width * 0.76f, size.height * 0.76f),
            cornerRadius = corner,
            style = Stroke(width = stroke)
        )
        val barWidth = 2.2.dp.toPx()
        val baseY = size.height * 0.72f
        drawLine(
            color = tint,
            start = Offset(size.width * 0.34f, baseY),
            end = Offset(size.width * 0.34f, size.height * 0.50f),
            strokeWidth = barWidth,
            cap = StrokeCap.Round
        )
        drawLine(
            color = tint,
            start = Offset(size.width * 0.50f, baseY),
            end = Offset(size.width * 0.50f, size.height * 0.32f),
            strokeWidth = barWidth,
            cap = StrokeCap.Round
        )
        drawLine(
            color = tint,
            start = Offset(size.width * 0.66f, baseY),
            end = Offset(size.width * 0.66f, size.height * 0.42f),
            strokeWidth = barWidth,
            cap = StrokeCap.Round
        )
    }
}

@Composable
internal fun ContrastModeIcon(isDark: Boolean, tint: Color, iconSize: Dp = 21.dp) {
    Canvas(modifier = Modifier.size(iconSize)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val stroke = 1.8.dp.toPx()
        if (isDark) {
            // Sun icon when currently dark (tap to switch to light)
            val r = size.minDimension * 0.21f
            drawCircle(color = tint, radius = r, center = center, style = Stroke(width = stroke))
            val innerR = size.minDimension * 0.33f
            val outerR = size.minDimension * 0.44f
            for (deg in 0 until 360 step 45) {
                val rad = Math.toRadians(deg.toDouble())
                val cos = kotlin.math.cos(rad).toFloat()
                val sin = kotlin.math.sin(rad).toFloat()
                drawLine(
                    color = tint,
                    start = Offset(center.x + innerR * cos, center.y + innerR * sin),
                    end = Offset(center.x + outerR * cos, center.y + outerR * sin),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
            }
        } else {
            // Crescent moon icon when currently light (tap to switch to dark)
            val r = size.minDimension * 0.34f
            drawCircle(
                color = tint,
                radius = r,
                center = center,
                style = Stroke(width = stroke)
            )
            drawArc(
                color = tint,
                startAngle = -90f,
                sweepAngle = 180f,
                useCenter = true,
                topLeft = Offset(center.x - r, center.y - r),
                size = Size(r * 2f, r * 2f)
            )
        }
    }
}

@Composable
internal fun HomeNavIcon(tint: Color, iconSize: Dp = 20.dp) {
    Canvas(modifier = Modifier.size(iconSize)) {
        val stroke = 1.8.dp.toPx()
        val path = Path().apply {
            moveTo(size.width * 0.14f, size.height * 0.48f)
            lineTo(size.width * 0.50f, size.height * 0.16f)
            lineTo(size.width * 0.86f, size.height * 0.48f)
            moveTo(size.width * 0.24f, size.height * 0.42f)
            lineTo(size.width * 0.24f, size.height * 0.84f)
            lineTo(size.width * 0.76f, size.height * 0.84f)
            lineTo(size.width * 0.76f, size.height * 0.42f)
        }
        drawPath(
            path = path,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
internal fun OpenFileIcon(tint: Color, iconSize: Dp = 20.dp) {
    Canvas(modifier = Modifier.size(iconSize)) {
        val stroke = 1.8.dp.toPx()
        val path = Path().apply {
            moveTo(size.width * 0.14f, size.height * 0.24f)
            lineTo(size.width * 0.42f, size.height * 0.24f)
            lineTo(size.width * 0.50f, size.height * 0.34f)
            lineTo(size.width * 0.86f, size.height * 0.34f)
            lineTo(size.width * 0.86f, size.height * 0.78f)
            lineTo(size.width * 0.14f, size.height * 0.78f)
            close()
        }
        drawPath(
            path = path,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
internal fun CloseSmallIcon(tint: Color, iconSize: Dp = 16.dp) {
    Canvas(modifier = Modifier.size(iconSize)) {
        val stroke = 1.7.dp.toPx()
        val p1 = size.width * 0.24f
        val p2 = size.width * 0.76f
        drawLine(tint, Offset(p1, p1), Offset(p2, p2), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(p2, p1), Offset(p1, p2), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}
