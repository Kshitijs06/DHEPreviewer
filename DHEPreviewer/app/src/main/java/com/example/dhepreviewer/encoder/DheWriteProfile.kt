package com.example.dhepreviewer.encoder

import com.example.dhepreviewer.model.DecodeReport
import com.example.dhepreviewer.model.DheDesign
import com.example.dhepreviewer.parser.DheFormat

/**
 * Explicit per-file encoding profile (`DATA`, never hardcoded per-sample constants in [DheEncoder]).
 *
 * Pair convention for directional stitch/jump pairs:
 * - For alternating classes (`pp`, `pm`, `mp`): `first` belongs to bipartite half A, `second` to half B.
 * - `pm` corresponds to stream sign `(+dx, -dy)` (which moves `+x, +y` in decoder screen coords).
 * - `mp` corresponds to stream sign `(-dx, +dy)` (which moves `-x, -y` in decoder screen coords).
 * - `mm` corresponds to stream sign `(-dx, -dy)`.
 */
data class DheWriteProfile(
    val biasY: Int,
    val biasX: Int,
    val anchorOpcode: Int,
    val eofOpcode: Int,
    val ppStitch: Pair<Int, Int>,
    val pmStitch: Pair<Int, Int>,
    val mpStitch: Pair<Int, Int>,
    val mmStitch: Pair<Int, Int>,
    val ppJump: Pair<Int, Int>,
    val pmJump: Pair<Int, Int>,
    val mpJump: Pair<Int, Int>,
    val mmJump: Pair<Int, Int>,
    val sequinOpcodes: List<Int>,
    val colorChangeOpcodes: List<Int>,
    val longSubA: Int?,
    val longSubB: Int?,
    val headerTemplate: ByteArray,
    val defaultPalette: List<Rgb> = emptyList(),
    val maxStepUnits: Int = DEFAULT_MAX_STEP_UNITS,
    val rngSeed: Long = 0x5EED1234L
) {
    init {
        require(biasY in 0 until DheFormat.COORD_MODULUS) { "biasY out of 0..60: $biasY" }
        require(biasX in 0 until DheFormat.COORD_MODULUS) { "biasX out of 0..60: $biasX" }
        require(biasY != biasX) { "biasY and biasX must be distinct: $biasY" }
        require(anchorOpcode in DheFormat.HEAD_MIN_OPCODE..0xFF) { "Invalid anchorOpcode: 0x${anchorOpcode.toString(16)}" }
        require(eofOpcode in DheFormat.HEAD_MIN_OPCODE..0xFF) { "Invalid eofOpcode: 0x${eofOpcode.toString(16)}" }
        require(headerTemplate.size >= DheFormat.HEADER_SIZE) {
            "headerTemplate too short: ${headerTemplate.size} bytes"
        }
        require(maxStepUnits >= 1) { "maxStepUnits must be >= 1: $maxStepUnits" }
        val allOps = allOpcodeBytes()
        for (op in allOps) {
            require(op in DheFormat.HEAD_MIN_OPCODE..0xFF) { "Opcode out of 0x60..0xFF: 0x${op.toString(16)}" }
        }
    }

    /** Returns every opcode byte referenced by this profile (for validation and shifting). */
    fun allOpcodeBytes(): List<Int> = buildList {
        add(anchorOpcode)
        add(eofOpcode)
        for (p in listOf(ppStitch, pmStitch, mpStitch, mmStitch, ppJump, pmJump, mpJump, mmJump)) {
            add(p.first)
            add(p.second)
        }
        addAll(sequinOpcodes)
        addAll(colorChangeOpcodes)
    }

    /**
     * Derives a variant profile by adding a constant [delta] to every opcode byte
     * (reference-viewer verified invariant, keeping all opcodes within `0x70..0xFF`).
     */
    fun shiftOpcodes(delta: Int): DheWriteProfile {
        fun shift(op: Int): Int {
            val s = op + delta
            require(s in MIN_SHIFTED_OPCODE..0xFF) {
                "Shifted opcode 0x${op.toString(16)} + $delta = 0x${s.toString(16)} outside 0x70..0xFF"
            }
            return s
        }
        fun shiftPair(p: Pair<Int, Int>): Pair<Int, Int> = shift(p.first) to shift(p.second)
        return copy(
            anchorOpcode = shift(anchorOpcode),
            eofOpcode = shift(eofOpcode),
            ppStitch = shiftPair(ppStitch),
            pmStitch = shiftPair(pmStitch),
            mpStitch = shiftPair(mpStitch),
            mmStitch = shiftPair(mmStitch),
            ppJump = shiftPair(ppJump),
            pmJump = shiftPair(pmJump),
            mpJump = shiftPair(mpJump),
            mmJump = shiftPair(mmJump),
            sequinOpcodes = sequinOpcodes.map(::shift),
            colorChangeOpcodes = colorChangeOpcodes.map(::shift)
        )
    }

    /** Returns a copy with new distinct short bias values `< 61`. */
    fun withBiases(newBiasY: Int, newBiasX: Int): DheWriteProfile =
        copy(biasY = newBiasY, biasX = newBiasX)

    /** Returns a copy with new long-byte subtraction offsets `(subA, subB)`. */
    fun withLongOffsets(newLongSubA: Int?, newLongSubB: Int?): DheWriteProfile =
        copy(longSubA = newLongSubA, longSubB = newLongSubB)

    /** Returns a copy with updated [maxStepUnits]. */
    fun withMaxStepUnits(units: Int): DheWriteProfile =
        copy(maxStepUnits = units)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DheWriteProfile) return false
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
            defaultPalette == other.defaultPalette &&
            maxStepUnits == other.maxStepUnits &&
            rngSeed == other.rngSeed
    }

    override fun hashCode(): Int {
        var result = biasY
        result = 31 * result + biasX
        result = 31 * result + anchorOpcode
        result = 31 * result + eofOpcode
        result = 31 * result + ppStitch.hashCode()
        result = 31 * result + pmStitch.hashCode()
        result = 31 * result + mpStitch.hashCode()
        result = 31 * result + mmStitch.hashCode()
        result = 31 * result + ppJump.hashCode()
        result = 31 * result + pmJump.hashCode()
        result = 31 * result + mpJump.hashCode()
        result = 31 * result + mmJump.hashCode()
        result = 31 * result + sequinOpcodes.hashCode()
        result = 31 * result + colorChangeOpcodes.hashCode()
        result = 31 * result + (longSubA ?: 0)
        result = 31 * result + (longSubB ?: 0)
        result = 31 * result + headerTemplate.contentHashCode()
        result = 31 * result + defaultPalette.hashCode()
        result = 31 * result + maxStepUnits
        result = 31 * result + rngSeed.hashCode()
        return result
    }

    companion object {
        const val DEFAULT_MAX_STEP_UNITS = DheFormat.COORD_MODULUS - 1 // 60
        const val MIN_SHIFTED_OPCODE = 0x70

        /**
         * Extracts a [DheWriteProfile] directly from [DecodeReport.extractedProfile] produced by `DheParser`.
         */
        fun fromParsed(
            report: DecodeReport,
            maxStepUnits: Int = DEFAULT_MAX_STEP_UNITS
        ): DheWriteProfile {
            val extracted = requireNotNull(report.extractedProfile) {
                "DecodeReport does not contain an extractedProfile; parse with DheParser.parseWithReport first."
            }
            val eofOp = requireNotNull(extracted.eofOpcode) {
                "Parsed sample did not expose an EOF opcode (stream had no alternating end run)."
            }
            return DheWriteProfile(
                biasY = extracted.biasY,
                biasX = extracted.biasX,
                anchorOpcode = extracted.anchorOpcode,
                eofOpcode = eofOp,
                ppStitch = requireNotNull(extracted.ppStitch) { "Missing ++ stitch pair in parsed profile." },
                pmStitch = requireNotNull(extracted.pmStitch) { "Missing +- stitch pair in parsed profile." },
                mpStitch = requireNotNull(extracted.mpStitch) { "Missing -+ stitch pair in parsed profile." },
                mmStitch = requireNotNull(extracted.mmStitch) { "Missing -- stitch pair in parsed profile." },
                ppJump = requireNotNull(extracted.ppJump) { "Missing ++ jump pair in parsed profile." },
                pmJump = requireNotNull(extracted.pmJump) { "Missing +- jump pair in parsed profile." },
                mpJump = requireNotNull(extracted.mpJump) { "Missing -+ jump pair in parsed profile." },
                mmJump = requireNotNull(extracted.mmJump) { "Missing -- jump pair in parsed profile." },
                sequinOpcodes = extracted.sequinOpcodes,
                colorChangeOpcodes = extracted.colorChangeOpcodes,
                longSubA = extracted.longSubA,
                longSubB = extracted.longSubB,
                headerTemplate = extracted.headerTemplate.copyOf(),
                defaultPalette = extracted.headerPaletteRgb.map { Rgb.fromArgb(it) },
                maxStepUnits = maxStepUnits
            )
        }

        /** Convenience overload extracting the profile from a parsed [DheDesign]. */
        fun fromParsed(
            design: DheDesign,
            maxStepUnits: Int = DEFAULT_MAX_STEP_UNITS
        ): DheWriteProfile = fromParsed(design.report, maxStepUnits = maxStepUnits)
    }
}
