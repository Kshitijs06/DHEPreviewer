package com.example.dhepreviewer.model

import androidx.compose.ui.graphics.Color

enum class StitchType {
    STITCH,
    JUMP,
    COLOR_CHANGE,
    SEQUIN
}

enum class DesignFormat(val extension: String) {
    DHE("dhe"),
    DHA("dha"),
    DHP("dhp")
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

/** Verification outcome reported after decoding a `.dhe` file. */
sealed interface DecodeConfidence {
    data object Verified : DecodeConfidence
    data class LowConfidence(val reasons: List<String>) : DecodeConfidence
    data class Unrecognized(val stage: String, val reason: String) : DecodeConfidence
}

/** Diagnostic metrics produced by the `.dhe` decoder stages A–F. */
data class DecodeReport(
    val streamStartOffset: Int,
    val hasEndRun: Boolean,
    val biasPhaseChecksumPassed: Boolean?,
    val alternationRate: Float,
    val coordsOutsideAlphabetShare: Float,
    val longStitchesOver12_1MmShare: Float,
    val directionMargin: Float,
    val longOffsetsCalibrated: Boolean,
    val longSubA: Int?,
    val longSubB: Int?,
    val recordsDecoded: Int,
    val totalRecords: Int,
    val confidence: DecodeConfidence,
    val formatMetrics: Map<String, String> = emptyMap()
)

/** Thrown when a file fails structural or statistical validation at a pipeline stage. */
class UnrecognizedDheException(
    val stage: String,
    val reason: String,
    val report: DecodeReport? = null,
    cause: Throwable? = null
) : IllegalArgumentException(reason, cause)

data class DheDesign(
    val fileName: String,
    val stitches: List<StitchPoint>,
    val palette: List<Color>,
    val paletteIndices: List<Int> = palette.indices.toList(),
    val format: DesignFormat = DesignFormat.DHE,
    val bounds: DesignBounds,
    val normalStitchCount: Int,
    val jumpCount: Int,
    val specialCount: Int,
    val colorChangeCount: Int = 0,
    val colorCount: Int = palette.size,
    val streamStartOffset: Int = 0,
    val streamByteLength: Int = 0,
    val isCoordinateDecoderReady: Boolean = stitches.isNotEmpty(),
    val report: DecodeReport = DecodeReport(
        streamStartOffset = streamStartOffset,
        hasEndRun = true,
        biasPhaseChecksumPassed = true,
        alternationRate = 1f,
        coordsOutsideAlphabetShare = 0f,
        longStitchesOver12_1MmShare = 0f,
        directionMargin = 2f,
        longOffsetsCalibrated = true,
        longSubA = null,
        longSubB = null,
        recordsDecoded = normalStitchCount + jumpCount + specialCount + colorChangeCount,
        totalRecords = normalStitchCount + jumpCount + specialCount + colorChangeCount,
        confidence = DecodeConfidence.Verified
    )
) {
    val calibrationWarning: String?
        get() = when (val conf = report.confidence) {
            is DecodeConfidence.LowConfidence -> conf.reasons.joinToString(" • ")
            is DecodeConfidence.Unrecognized -> "${conf.stage}: ${conf.reason}"
            DecodeConfidence.Verified -> null
        }
}
