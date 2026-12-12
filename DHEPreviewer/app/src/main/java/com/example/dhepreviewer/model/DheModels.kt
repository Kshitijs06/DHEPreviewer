package com.example.dhepreviewer.model

import androidx.compose.ui.graphics.Color

enum class StitchType {
    STITCH,
    JUMP,
    COLOR_CHANGE,
    SEQUIN
}

data class StitchPoint(
    val x: Float,
    val y: Float,
    val type: StitchType,
    val color: Color,
    val colorIndex: Int
)

data class DesignBounds(
    val minX: Float,
    val maxX: Float,
    val minY: Float,
    val maxY: Float
) {
    val widthMm: Float get() = maxX - minX
    val heightMm: Float get() = maxY - minY
    val centerX: Float get() = (minX + maxX) / 2f
    val centerY: Float get() = (minY + maxY) / 2f
}

data class DheDesign(
    val fileName: String,
    val stitches: List<StitchPoint>,
    val palette: List<Color>,
    val bounds: DesignBounds,
    val normalStitchCount: Int,
    val jumpCount: Int,
    val specialCount: Int,
    val colorChangeCount: Int = 0,
    val headerWidthUnits: Int = 0,
    val headerHeightUnits: Int = 0,
    val colorCount: Int = palette.size,
    val streamStartOffset: Int = 0,
    val streamByteLength: Int = 0,
    val isCoordinateDecoderReady: Boolean = stitches.isNotEmpty(),
    val calibrationWarning: String? = null
)
