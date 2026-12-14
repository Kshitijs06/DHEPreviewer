package com.example.dhepreviewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.example.dhepreviewer.model.DheDesign
import com.example.dhepreviewer.model.StitchType
import com.example.dhepreviewer.ui.theme.DheTheme
import java.util.Locale

internal data class ColorPathBatch(
    val color: Color,
    val path: Path
)

internal data class DesignRenderCache(
    val stitchBatches: List<ColorPathBatch>,
    val jumpPath: Path,
    val sequinCenters: List<Offset>
)

@Composable
internal fun DheStitchCanvas(
    design: DheDesign?,
    scale: Float,
    panOffset: Offset,
    showJumps: Boolean,
    showSequins: Boolean,
    progress: Float,
    canvasDark: Boolean,
    onTransform: (newScale: Float, newPanOffset: Offset) -> Unit,
    modifier: Modifier = Modifier
) {
    val themeColors = DheTheme.colors
    val bgColor = if (canvasDark) Color(0xFF0D0F12) else Color(0xFFF6F7FA)
    val jumpColor = if (canvasDark) Color.White.copy(alpha = 0.28f) else Color.Black.copy(alpha = 0.26f)
    val sequinColor = if (canvasDark) Color(0xFFFFD166) else Color(0xFFD97706)

    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    val currentScale by rememberUpdatedState(scale)
    val currentPanOffset by rememberUpdatedState(panOffset)
    val currentOnTransform by rememberUpdatedState(onTransform)

    Box(
        modifier = modifier
            .background(bgColor)
            .clipToBounds()
            .onSizeChanged { boxSize = it }
            .pointerInput(Unit) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val nextScale = (currentScale * zoom).coerceIn(0.5f, 40f)
                    val actualZoom = if (currentScale > 0f) nextScale / currentScale else 1f
                    val canvasCenter = Offset(boxSize.width / 2f, boxSize.height / 2f)
                    val nextPan = (centroid - canvasCenter) * (1f - actualZoom) +
                        currentPanOffset * actualZoom + pan
                    currentOnTransform(nextScale, nextPan)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        if (design == null) {
            Text(
                text = "Tap 'Open .dhe' to preview an embroidery file",
                color = themeColors.mutedText
            )
        } else if (!design.isCoordinateDecoderReady || design.stitches.isEmpty()) {
            Surface(
                color = themeColors.panelSurface,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.padding(24.dp)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Design loaded (${design.colorCount} colors) — no stitch coordinates decoded",
                        color = themeColors.primaryText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "Size: %.1f × %.1f mm  •  Payload: %d bytes @ 0x%s",
                            design.bounds.widthMm,
                            design.bounds.heightMm,
                            design.streamByteLength,
                            design.streamStartOffset.toString(16).uppercase()
                        ),
                        color = themeColors.subtitleText,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            val maxIdx = (design.stitches.size * progress)
                .toInt()
                .coerceIn(0, design.stitches.size)

            val renderCache = remember(design, maxIdx) {
                buildRenderCache(design, maxIdx)
            }

            val jumpStroke = remember {
                Stroke(
                    width = 0.2f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.8f, 0.8f))
                )
            }
            val sequinStroke = remember { Stroke(width = 0.25f) }

            Canvas(modifier = Modifier.fillMaxSize()) {
                val canvasCenterX = size.width / 2f
                val canvasCenterY = size.height / 2f

                val w = design.bounds.widthMm.coerceAtLeast(10f)
                val h = design.bounds.heightMm.coerceAtLeast(10f)
                val baseFit = minOf((size.width * 0.94f) / w, (size.height * 0.94f) / h)
                val effectiveScale = baseFit * (scale / 4f)
                val minVisibleWorldWidth = if (effectiveScale > 0f) 0.55f / effectiveScale else 0.35f
                val isZoomedOut = effectiveScale < 1f
                val stitchStroke = Stroke(
                    width = maxOf(0.35f, minVisibleWorldWidth),
                    cap = if (isZoomedOut) StrokeCap.Butt else StrokeCap.Round,
                    join = if (isZoomedOut) StrokeJoin.Bevel else StrokeJoin.Round
                )

                withTransform({
                    translate(
                        left = canvasCenterX + panOffset.x - design.bounds.centerX * effectiveScale,
                        top = canvasCenterY + panOffset.y - design.bounds.centerY * effectiveScale
                    )
                    scale(effectiveScale, effectiveScale, pivot = Offset.Zero)
                }) {
                    for (batch in renderCache.stitchBatches) {
                        drawPath(
                            path = batch.path,
                            color = batch.color,
                            style = stitchStroke
                        )
                    }

                    if (showJumps) {
                        drawPath(
                            path = renderCache.jumpPath,
                            color = jumpColor,
                            style = jumpStroke
                        )
                    }

                    if (showSequins) {
                        val sequinRadius = if (effectiveScale > 0f) maxOf(0.55f, 0.8f / effectiveScale) else 0.6f
                        for (center in renderCache.sequinCenters) {
                            drawCircle(
                                color = sequinColor,
                                radius = sequinRadius,
                                center = center,
                                style = sequinStroke
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun buildRenderCache(design: DheDesign, maxIdx: Int): DesignRenderCache {
    val batches = mutableListOf<ColorPathBatch>()
    val jumpPath = Path()
    val sequinCenters = mutableListOf<Offset>()

    var activeColor: Color? = null
    var activePath: Path? = null
    var cursorX = Float.NaN
    var cursorY = Float.NaN

    var prevX = 0f
    var prevY = 0f

    val stitches = design.stitches
    for (i in 0 until maxIdx) {
        val s = stitches[i]
        when (s.type) {
            StitchType.STITCH -> {
                if (activePath == null || activeColor != s.color) {
                    if (activePath != null && activeColor != null) {
                        batches.add(ColorPathBatch(activeColor, activePath))
                    }
                    activeColor = s.color
                    activePath = Path().apply { moveTo(prevX, prevY) }
                } else if (cursorX != prevX || cursorY != prevY) {
                    activePath.moveTo(prevX, prevY)
                }
                activePath.lineTo(s.x, s.y)
                cursorX = s.x
                cursorY = s.y
            }
            StitchType.JUMP -> {
                jumpPath.moveTo(prevX, prevY)
                jumpPath.lineTo(s.x, s.y)
            }
            StitchType.SEQUIN -> {
                sequinCenters.add(Offset(s.x, s.y))
            }
            StitchType.COLOR_CHANGE -> Unit
        }
        prevX = s.x
        prevY = s.y
    }

    if (activePath != null && activeColor != null) {
        batches.add(ColorPathBatch(activeColor, activePath))
    }

    return DesignRenderCache(
        stitchBatches = batches,
        jumpPath = jumpPath,
        sequinCenters = sequinCenters
    )
}
