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

/** Verification outcome reported after decoding a `.dhe` file. */
sealed interface DecodeConfidence {
    data object Verified : DecodeConfidence
    data class LowConfidence(val reasons: List<String>) : DecodeConfidence
    data class Unrecognized(val stage: String, val reason: String) : DecodeConfidence
}

/**
 * Per-file stream parameters extracted during decoding (`F1`–`F13`) so `DheWriteProfile.fromParsed`
 * can construct a writer profile directly from a [DecodeReport] without re-deriving them.
 */
data class ExtractedDheProfile(
    val biasY: Int,
    val biasX: Int,
    val anchorOpcode: Int,
    val eofOpcode: Int?,
    val ppStitch: Pair<Int, Int>?,
    val pmStitch: Pair<Int, Int>?,
    val mpStitch: Pair<Int, Int>?,
    val mmStitch: Pair<Int, Int>?,
    val ppJump: Pair<Int, Int>?,
    val pmJump: Pair<Int, Int>?,
    val mpJump: Pair<Int, Int>?,
    val mmJump: Pair<Int, Int>?,
    val sequinOpcodes: List<Int>,
    val colorChangeOpcodes: List<Int>,
    val longSubA: Int?,
    val longSubB: Int?,
    val headerTemplate: ByteArray,
    val headerPaletteRgb: IntArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ExtractedDheProfile) return false
        return biasY == other.biasY &&
            biasX == other.biasX &&
            anchorOpcode == other.anchorOpcode &&
            eofOpcode == other.eofOpcode &&
            ppStitch == other.ppStitch &&
            pmStitch == other.pmStitch &&
            mpStitch == other.mpStitch &&
            mmStitch == other.mmStitch &&
            ppJump == other.ppJump &&
            pmJump == other.pmJump &&
            mpJump == other.mpJump &&
            mmJump == other.mmJump &&
            sequinOpcodes == other.sequinOpcodes &&
            colorChangeOpcodes == other.colorChangeOpcodes &&
            longSubA == other.longSubA &&
            longSubB == other.longSubB &&
            headerTemplate.contentEquals(other.headerTemplate) &&
            headerPaletteRgb.contentEquals(other.headerPaletteRgb)
    }

    override fun hashCode(): Int {
        var result = biasY
        result = 31 * result + biasX
        result = 31 * result + anchorOpcode
        result = 31 * result + (eofOpcode ?: 0)
        result = 31 * result + (ppStitch?.hashCode() ?: 0)
        result = 31 * result + (pmStitch?.hashCode() ?: 0)
        result = 31 * result + (mpStitch?.hashCode() ?: 0)
        result = 31 * result + (mmStitch?.hashCode() ?: 0)
        result = 31 * result + (ppJump?.hashCode() ?: 0)
        result = 31 * result + (pmJump?.hashCode() ?: 0)
        result = 31 * result + (mpJump?.hashCode() ?: 0)
        result = 31 * result + (mmJump?.hashCode() ?: 0)
        result = 31 * result + sequinOpcodes.hashCode()
        result = 31 * result + colorChangeOpcodes.hashCode()
        result = 31 * result + (longSubA ?: 0)
        result = 31 * result + (longSubB ?: 0)
        result = 31 * result + headerTemplate.contentHashCode()
        result = 31 * result + headerPaletteRgb.contentHashCode()
        return result
    }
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
    val extractedProfile: ExtractedDheProfile? = null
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
    val bounds: DesignBounds,
    val normalStitchCount: Int,
    val jumpCount: Int,
    val specialCount: Int,
    val colorChangeCount: Int = 0,
    val colorCount: Int = palette.size,
    val streamStartOffset: Int = 0,
    val streamByteLength: Int = 0,
    val isCoordinateDecoderReady: Boolean = stitches.isNotEmpty(),
    val paletteRgb: IntArray = IntArray(palette.size) { idx ->
        val c = palette[idx]
        val r = (c.red * 255f + 0.5f).toInt().coerceIn(0, 255)
        val g = (c.green * 255f + 0.5f).toInt().coerceIn(0, 255)
        val b = (c.blue * 255f + 0.5f).toInt().coerceIn(0, 255)
        (r shl 16) or (g shl 8) or b
    },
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
