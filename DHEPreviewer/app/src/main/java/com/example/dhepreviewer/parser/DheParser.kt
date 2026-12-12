package com.example.dhepreviewer.parser

import androidx.compose.ui.graphics.Color
import com.example.dhepreviewer.model.DesignBounds
import com.example.dhepreviewer.model.DheDesign
import com.example.dhepreviewer.model.StitchPoint
import com.example.dhepreviewer.model.StitchType
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object DheParser {
    private const val DEFAULT_HEADER_SIZE = 0x0100 // 256 bytes
    private const val CALIBRATED_STREAM_START = 0x0538
    private const val LEGACY_STREAM_SEARCH_OFFSET = 0x0568
    private const val WIDTH_OFFSET = 0
    private const val HEIGHT_OFFSET = 2
    private const val COLOR_COUNT_OFFSET = 16 // 0x10
    private const val PALETTE_START_OFFSET = 28 // 0x1C
    private const val MAX_PALETTE_COLORS = 256

    private const val COORD_MODULUS = 61
    private const val MIN_VALID_OPCODE = 0x60
    private const val LONG_WRAP_MAX_BYTE = 109
    private const val LONG_WRAP_MODULUS = 49
    private const val WRAP_UNWRAP_MAX_DELTA = 80
    private const val JUMP_CHAIN_MIN_DELTA = 70
    private const val TRAILING_STITCH_UNWRAP_MAX = 78
    private const val JUMP_CLUSTER_MIN_BYTE = 90
    private const val JUMP_CLUSTER_REF_DELTA = 70
    private const val WRAP_LO_END_BYTE = 77
    private const val WRAP_HI_START_BYTE = 107
    private const val WRAP_FULL_JUMP_END_BYTE = 79
    private const val WRAP_JUMP_UNWRAP_MAX_DELTA = 76

    private const val DEFAULT_INITIAL_BIAS = 35
    private const val DEFAULT_ALTERNATE_BIAS = 41
    private const val DEFAULT_LONG_SUB_A = 38
    private const val DEFAULT_LONG_SUB_B = 37
    private const val DEFAULT_EOF_OPCODE = 0xF1
    private const val MIN_FALLBACK_RECOGNIZED_PERCENT = 35
    private const val UNVERIFIED_LAYOUT_WARNING =
        "Unverified DHE layout — preview may be approximate"

    private data class DecodeOutcome(
        val stitches: List<StitchPoint>,
        val recognizedRecords: Int,
        val totalRecords: Int
    )

    private data class MoveSpec(
        val isJump: Boolean,
        val dxSign: Int,
        val dySign: Int
    )

    private data class StreamProfile(
        val streamStartOffset: Int,
        val eofOffset: Int,
        val eofOpcode: Int,
        val initialBias: Int,
        val alternateBias: Int,
        val longSubA: Int, // Y at initialBias, X at alternateBias
        val longSubB: Int, // Y at alternateBias, X at initialBias
        val moveSpecs: Map<Int, MoveSpec>,
        val sequinOpcodes: Set<Int>,
        val colorChangeOpcodes: Set<Int>,
        val isAutoCalibrated: Boolean,
        val wrapStitchRoleA: Boolean = false,
        val wrapStitchRoleB: Boolean = false,
        val hasJumpWrap: Boolean = false,
        val wrapJumpRoleA: Boolean = false,
        val wrapJumpRoleB: Boolean = false
    )

    private data class RawEntry(
        val type: StitchType,
        val dxSign: Int = 0,
        val dySign: Int = 0,
        var absDx: Int = 0,
        val xIsLong: Boolean = false,
        var absDy: Int = 0,
        val yIsLong: Boolean = false
    )

    private val DEFAULT_MOVE_SPECS = mapOf(
        0x79 to MoveSpec(isJump = false, dxSign = 1, dySign = 1),
        0xB2 to MoveSpec(isJump = false, dxSign = 1, dySign = 1),
        0x7F to MoveSpec(isJump = false, dxSign = -1, dySign = 1),
        0x99 to MoveSpec(isJump = false, dxSign = -1, dySign = 1),
        0x9F to MoveSpec(isJump = false, dxSign = 1, dySign = -1),
        0xB9 to MoveSpec(isJump = false, dxSign = 1, dySign = -1),
        0xC6 to MoveSpec(isJump = false, dxSign = -1, dySign = -1),
        0xD9 to MoveSpec(isJump = false, dxSign = -1, dySign = -1),
        0x7A to MoveSpec(isJump = true, dxSign = 1, dySign = 1),
        0xB3 to MoveSpec(isJump = true, dxSign = 1, dySign = 1),
        0x80 to MoveSpec(isJump = true, dxSign = -1, dySign = 1),
        0x9A to MoveSpec(isJump = true, dxSign = -1, dySign = 1),
        0xE6 to MoveSpec(isJump = true, dxSign = 1, dySign = -1),
        0xF9 to MoveSpec(isJump = true, dxSign = 1, dySign = -1),
        0xC7 to MoveSpec(isJump = true, dxSign = -1, dySign = -1),
        0xDA to MoveSpec(isJump = true, dxSign = -1, dySign = -1)
    )

    private val DEFAULT_SEQUIN_OPCODES = setOf(0xD0, 0xFC)
    private val DEFAULT_COLOR_CHANGE_OPCODES = setOf(0x84, 0x82, 0xBD, 0xBB)

    // 15-color fallback cycle for color stops beyond the header palette,
    // verified against samples/6-PATTA ++/6-PATTA ++_DHE_1796953136497.pdf (Colors 21..35)
    // and samples/6-PATTA ++/DOC-20261211-WA0000.csv (color_index 20..28).
    private val FALLBACK_COLORS = listOf(
        Color(0xFF00CED1), Color(0xFFFF1493), Color(0xFFFFD700),
        Color(0xFF8B4513), Color(0xFF4682B4), Color(0xFFDCDCDC),
        Color(0xFF228B22), Color(0xFFFF6347), Color(0xFF8A2BE2),
        Color(0xFF00BFFF), Color(0xFFDC143C), Color(0xFF0080FF),
        Color(0xFF32CD32), Color(0xFFFF8C00), Color(0xFF9400D3)
    )

    /**
     * Parses a `.dhe` binary file into a [DheDesign] containing header extents,
     * RGB thread palette, auto-calibrated stream boundaries, and decoded stitch records.
     */
    fun parse(fileName: String, bytes: ByteArray): DheDesign =
        parseInternal(fileName, bytes, allowLegacyFallback = false)

    /**
     * Test-only entry point allowing small synthetic inputs without tail padding to use
     * the calibrated default profile.
     */
    internal fun parseWithLegacyFallback(fileName: String, bytes: ByteArray): DheDesign =
        parseInternal(fileName, bytes, allowLegacyFallback = true)

    private fun parseInternal(
        fileName: String,
        bytes: ByteArray,
        allowLegacyFallback: Boolean
    ): DheDesign {
        require(bytes.size >= DEFAULT_HEADER_SIZE) {
            "Invalid .dhe file: smaller than 256-byte header."
        }

        val headerWidthUnits = readUInt16LE(bytes, WIDTH_OFFSET)
        val headerHeightUnits = readUInt16LE(bytes, HEIGHT_OFFSET)
        val rawColorCount = readUInt16LE(bytes, COLOR_COUNT_OFFSET)
        require(
            headerWidthUnits > 0 &&
                headerHeightUnits > 0 &&
                rawColorCount in 1..MAX_PALETTE_COLORS &&
                PALETTE_START_OFFSET + rawColorCount * 3 <= bytes.size
        ) {
            "Unrecognized DHE variant: invalid header metadata."
        }

        val headerPalette = extractPalette(bytes, rawColorCount)
        val detectedProfile = detectStreamProfile(bytes, rawColorCount)
        val profile = detectedProfile ?: fallbackProfile(bytes)
        val calibrationWarning = if (detectedProfile == null && !allowLegacyFallback) {
            UNVERIFIED_LAYOUT_WARNING
        } else {
            null
        }

        val outcome = decodeStitchStreamWithStats(bytes, headerPalette, profile)
        val stitches = outcome.stitches
        if (!profile.isAutoCalibrated && !allowLegacyFallback) {
            require(
                outcome.totalRecords > 0 &&
                    outcome.recognizedRecords * 100 >= outcome.totalRecords * MIN_FALLBACK_RECOGNIZED_PERCENT
            ) {
                "Unrecognized DHE variant: unable to decode stitch stream."
            }
        }
        require(stitches.any { it.type == StitchType.STITCH }) {
            "Unrecognized DHE variant: no valid stitches decoded."
        }
        val bounds = computeBounds(stitches)

        var normalCount = 0
        var jumpCount = 0
        var specialCount = 0
        var colorChangeCount = 0
        for (stitch in stitches) {
            when (stitch.type) {
                StitchType.STITCH -> normalCount++
                StitchType.JUMP -> jumpCount++
                StitchType.SEQUIN -> specialCount++
                StitchType.COLOR_CHANGE -> colorChangeCount++
            }
        }

        val reportedStart = if (profile.isAutoCalibrated) {
            findFirstNormalRecordOffset(bytes, profile)
        } else {
            profile.streamStartOffset
        }

        return DheDesign(
            fileName = fileName,
            stitches = stitches,
            palette = headerPalette,
            bounds = bounds,
            normalStitchCount = normalCount,
            jumpCount = jumpCount,
            specialCount = specialCount,
            colorChangeCount = colorChangeCount,
            headerWidthUnits = headerWidthUnits,
            headerHeightUnits = headerHeightUnits,
            colorCount = rawColorCount,
            streamStartOffset = reportedStart,
            streamByteLength = (bytes.size - reportedStart).coerceAtLeast(0),
            isCoordinateDecoderReady = stitches.isNotEmpty(),
            calibrationWarning = calibrationWarning
        )
    }

    /**
     * Compatibility overload used by synthetic unit tests targeting legacy stream offsets.
     */
    internal fun decodeStitchStream(
        streamBytes: ByteArray,
        headerPalette: List<Color>
    ): List<StitchPoint> {
        val profile = StreamProfile(
            streamStartOffset = 0,
            eofOffset = streamBytes.size,
            eofOpcode = DEFAULT_EOF_OPCODE,
            initialBias = DEFAULT_INITIAL_BIAS,
            alternateBias = DEFAULT_ALTERNATE_BIAS,
            longSubA = DEFAULT_LONG_SUB_A,
            longSubB = DEFAULT_LONG_SUB_B,
            moveSpecs = DEFAULT_MOVE_SPECS,
            sequinOpcodes = DEFAULT_SEQUIN_OPCODES,
            colorChangeOpcodes = DEFAULT_COLOR_CHANGE_OPCODES,
            isAutoCalibrated = false
        )
        return decodeStitchStreamWithStats(streamBytes, headerPalette, profile).stitches
    }

    /**
     * Decodes 3-byte `[b0, b1, b2]` stitch records using the resolved [StreamProfile].
     */
    private fun decodeStitchStreamWithStats(
        bytes: ByteArray,
        headerPalette: List<Color>,
        profile: StreamProfile
    ): DecodeOutcome {
        val rawEntries = ArrayList<RawEntry>((profile.eofOffset - profile.streamStartOffset).coerceAtLeast(0) / 3)
        var curBias = profile.initialBias
        var totalRecords = 0
        var recognizedRecords = 0

        var i = profile.streamStartOffset
        while (i + 2 < profile.eofOffset) {
            val b0 = bytes[i].toInt() and 0xFF
            val b1 = bytes[i + 1].toInt() and 0xFF
            val b2 = bytes[i + 2].toInt() and 0xFF
            i += 3

            if ((b0 == 0x00 && b1 == 0x00 && b2 == 0x00) || b0 == profile.eofOpcode) break
            totalRecords++

            val isRoleAY = curBias == profile.initialBias
            val yIsLong = b1 >= COORD_MODULUS
            var absDy = decodeCoordByte(b1, curBias, isY = true, profile = profile)
            if (!yIsLong) {
                curBias = toggleBias(curBias, profile)
            }

            val isRoleAX = curBias == profile.alternateBias
            val xIsLong = b2 >= COORD_MODULUS
            var absDx = decodeCoordByte(b2, curBias, isY = false, profile = profile)
            if (!xIsLong) {
                curBias = toggleBias(curBias, profile)
            }

            when (b0) {
                in profile.colorChangeOpcodes -> {
                    recognizedRecords++
                    rawEntries.add(RawEntry(type = StitchType.COLOR_CHANGE))
                }
                in profile.sequinOpcodes -> {
                    recognizedRecords++
                    rawEntries.add(RawEntry(type = StitchType.SEQUIN))
                }
                else -> {
                    val spec = profile.moveSpecs[b0] ?: continue
                    recognizedRecords++
                    // Movement records carrying the bias pair as (b1, b2) are null/padding records
                    // with no needle movement; curBias already advanced above.
                    val isNullPayload = (b1 == profile.initialBias && b2 == profile.alternateBias) ||
                        (b1 == profile.alternateBias && b2 == profile.initialBias)
                    if (isNullPayload) continue

                    if (spec.isJump) {
                        val wrapJumpX = if (isRoleAX) profile.wrapJumpRoleA else profile.wrapJumpRoleB
                        if (xIsLong && wrapJumpX && absDx < COORD_MODULUS && absDx + LONG_WRAP_MODULUS <= WRAP_JUMP_UNWRAP_MAX_DELTA) {
                            absDx += LONG_WRAP_MODULUS
                        }
                        val wrapJumpY = if (isRoleAY) profile.wrapJumpRoleA else profile.wrapJumpRoleB
                        if (yIsLong && wrapJumpY && absDy < COORD_MODULUS && absDy + LONG_WRAP_MODULUS <= WRAP_JUMP_UNWRAP_MAX_DELTA) {
                            absDy += LONG_WRAP_MODULUS
                        }
                    } else {
                        val wrapX = if (isRoleAX) profile.wrapStitchRoleA else profile.wrapStitchRoleB
                        if (xIsLong && wrapX && absDx < COORD_MODULUS && absDx + LONG_WRAP_MODULUS <= WRAP_UNWRAP_MAX_DELTA) {
                            absDx += LONG_WRAP_MODULUS
                        }
                        val wrapY = if (isRoleAY) profile.wrapStitchRoleA else profile.wrapStitchRoleB
                        if (yIsLong && wrapY && absDy < COORD_MODULUS && absDy + LONG_WRAP_MODULUS <= WRAP_UNWRAP_MAX_DELTA) {
                            absDy += LONG_WRAP_MODULUS
                        }
                    }

                    rawEntries.add(
                        RawEntry(
                            type = if (spec.isJump) StitchType.JUMP else StitchType.STITCH,
                            dxSign = spec.dxSign,
                            dySign = spec.dySign,
                            absDx = absDx,
                            xIsLong = xIsLong,
                            absDy = absDy,
                            yIsLong = yIsLong
                        )
                    )
                }
            }
        }

        unwrapJumpChainLongDeltas(rawEntries, profile.hasJumpWrap)

        val startIdx = if (profile.isAutoCalibrated) {
            val firstStitch = rawEntries.indexOfFirst { it.type == StitchType.STITCH }
            if (firstStitch > 0) firstStitch else 0
        } else {
            0
        }

        val stitches = ArrayList<StitchPoint>((rawEntries.size - startIdx).coerceAtLeast(0))
        var x = 0f
        var y = 0f
        var colorIndex = 0

        for (idx in startIdx until rawEntries.size) {
            val entry = rawEntries[idx]
            when (entry.type) {
                StitchType.COLOR_CHANGE -> {
                    colorIndex++
                    stitches.add(
                        StitchPoint(
                            x = x,
                            y = y,
                            type = StitchType.COLOR_CHANGE,
                            color = resolveColor(headerPalette, colorIndex),
                            colorIndex = colorIndex
                        )
                    )
                }
                StitchType.SEQUIN -> {
                    stitches.add(
                        StitchPoint(
                            x = x,
                            y = y,
                            type = StitchType.SEQUIN,
                            color = resolveColor(headerPalette, colorIndex),
                            colorIndex = colorIndex
                        )
                    )
                }
                StitchType.STITCH, StitchType.JUMP -> {
                    x += (entry.dxSign * entry.absDx) * 0.1f
                    y -= (entry.dySign * entry.absDy) * 0.1f
                    stitches.add(
                        StitchPoint(
                            x = x,
                            y = y,
                            type = entry.type,
                            color = resolveColor(headerPalette, colorIndex),
                            colorIndex = colorIndex
                        )
                    )
                }
            }
        }

        return DecodeOutcome(
            stitches = stitches,
            recognizedRecords = recognizedRecords,
            totalRecords = totalRecords
        )
    }

    /**
     * Resolves mod-49 wraparounds on multi-step jump chains (`> 7.0 mm` steps wrapped into `61..109`).
     * Uses an immutable snapshot of unwrapped deltas so adjustments do not cascade artificially.
     */
    private fun unwrapJumpChainLongDeltas(entries: List<RawEntry>, hasJumpWrap: Boolean) {
        if (entries.size < 2) return
        val minChainDelta = if (hasJumpWrap) COORD_MODULUS else JUMP_CHAIN_MIN_DELTA
        val maxUnwrapped = if (hasJumpWrap) WRAP_UNWRAP_MAX_DELTA else LONG_WRAP_MAX_BYTE
        val origIsJump = BooleanArray(entries.size)
        val origDxSign = IntArray(entries.size)
        val origDySign = IntArray(entries.size)
        val origDx = IntArray(entries.size)
        val origDy = IntArray(entries.size)
        for (idx in entries.indices) {
            val e = entries[idx]
            origIsJump[idx] = e.type == StitchType.JUMP
            origDxSign[idx] = e.dxSign
            origDySign[idx] = e.dySign
            origDx[idx] = e.absDx
            origDy[idx] = e.absDy
        }

        for (idx in entries.indices) {
            val entry = entries[idx]
            if (entry.type != StitchType.JUMP && entry.type != StitchType.STITCH) continue
            val isJump = origIsJump[idx]
            val prevIsJump = idx > 0 && origIsJump[idx - 1]
            if (!isJump && !prevIsJump) continue

            if (entry.xIsLong && entry.absDx + LONG_WRAP_MODULUS <= maxUnwrapped) {
                val prevMatches = prevIsJump &&
                    origDxSign[idx - 1] == entry.dxSign &&
                    origDx[idx - 1] >= minChainDelta
                val nextMatches = isJump &&
                    idx + 1 < entries.size &&
                    origIsJump[idx + 1] &&
                    origDxSign[idx + 1] == entry.dxSign &&
                    origDx[idx + 1] >= minChainDelta
                if ((prevMatches || nextMatches) && (isJump || entry.absDx + LONG_WRAP_MODULUS <= TRAILING_STITCH_UNWRAP_MAX)) {
                    entry.absDx += LONG_WRAP_MODULUS
                }
            }

            if (entry.yIsLong && entry.absDy + LONG_WRAP_MODULUS <= maxUnwrapped) {
                val prevMatches = prevIsJump &&
                    origDySign[idx - 1] == entry.dySign &&
                    origDy[idx - 1] >= minChainDelta
                val nextMatches = isJump &&
                    idx + 1 < entries.size &&
                    origIsJump[idx + 1] &&
                    origDySign[idx + 1] == entry.dySign &&
                    origDy[idx + 1] >= minChainDelta
                if ((prevMatches || nextMatches) && (isJump || entry.absDy + LONG_WRAP_MODULUS <= TRAILING_STITCH_UNWRAP_MAX)) {
                    entry.absDy += LONG_WRAP_MODULUS
                }
            }
        }
    }

    /**
     * Auto-discovers EOF, bias pair, opcode tables, and long-byte offsets from the `.dhe` file.
     * Returns null if calibration fails so unrecognized or corrupt inputs can be rejected.
     */
    private fun detectStreamProfile(bytes: ByteArray, colorCount: Int): StreamProfile? {
        val tail = detectTailEofAndBiases(bytes) ?: return null
        val eofOffset = tail.eofOffset
        val streamStart = resolveStreamStart(bytes, eofOffset, tail.biasX, tail.biasY, colorCount)
            ?: return null

        val initialBias = bytes[streamStart + 1].toInt() and 0xFF
        val alternateBias = bytes[streamStart + 2].toInt() and 0xFF
        if (setOf(initialBias, alternateBias) != setOf(tail.biasX, tail.biasY)) {
            return null
        }

        val opcodes = solveOpcodes(bytes, streamStart, eofOffset, tail.eofOpcode, initialBias, alternateBias)
            ?: return null

        val cal = calibrateLongOffsets(
            bytes = bytes,
            streamStart = streamStart,
            eofOffset = eofOffset,
            initialBias = initialBias,
            alternateBias = alternateBias,
            moveSpecs = opcodes.moveSpecs
        )

        return StreamProfile(
            streamStartOffset = streamStart,
            eofOffset = eofOffset,
            eofOpcode = tail.eofOpcode,
            initialBias = initialBias,
            alternateBias = alternateBias,
            longSubA = cal.longSubA,
            longSubB = cal.longSubB,
            moveSpecs = opcodes.moveSpecs,
            sequinOpcodes = opcodes.sequinOpcodes,
            colorChangeOpcodes = opcodes.colorChangeOpcodes,
            isAutoCalibrated = true,
            wrapStitchRoleA = cal.wrapStitchRoleA,
            wrapStitchRoleB = cal.wrapStitchRoleB,
            hasJumpWrap = cal.hasJumpWrap,
            wrapJumpRoleA = cal.wrapJumpRoleA,
            wrapJumpRoleB = cal.wrapJumpRoleB
        )
    }

    private data class TailInfo(val eofOffset: Int, val eofOpcode: Int, val biasX: Int, val biasY: Int)

    private fun detectTailEofAndBiases(bytes: ByteArray): TailInfo? {
        if (bytes.size <= CALIBRATED_STREAM_START + 12) return null

        var bestLen = 0
        var bestStart = -1
        var bestX = 0
        var bestY = 0
        val minEnd = max(CALIBRATED_STREAM_START + 6, bytes.size - 96)

        for (end in bytes.size downTo minEnd) {
            val x = bytes[end - 2].toInt() and 0xFF
            val y = bytes[end - 1].toInt() and 0xFF
            if (x == y || x >= COORD_MODULUS || y >= COORD_MODULUS) continue

            var k = end - 2
            while (k >= CALIBRATED_STREAM_START) {
                val expected = if ((end - k) % 2 == 0) x else y
                if ((bytes[k].toInt() and 0xFF) != expected) break
                k--
            }
            val runStart = k + 1
            val runLen = end - runStart
            if (runLen >= 6 && runLen > bestLen) {
                bestLen = runLen
                bestStart = runStart
                bestX = x
                bestY = y
            }
        }

        if (bestStart <= CALIBRATED_STREAM_START) return null
        val eofOffset = bestStart - 1
        val eofOpcode = bytes[eofOffset].toInt() and 0xFF
        if (eofOpcode < COORD_MODULUS) return null
        return TailInfo(eofOffset, eofOpcode, bestX, bestY)
    }

    private fun resolveStreamStart(
        bytes: ByteArray,
        eofOffset: Int,
        biasX: Int,
        biasY: Int,
        colorCount: Int
    ): Int? {
        if (eofOffset > CALIBRATED_STREAM_START && (eofOffset - CALIBRATED_STREAM_START) % 3 == 0) {
            val b1 = bytes[CALIBRATED_STREAM_START + 1].toInt() and 0xFF
            val b2 = bytes[CALIBRATED_STREAM_START + 2].toInt() and 0xFF
            if ((b1 == biasX && b2 == biasY) || (b1 == biasY && b2 == biasX)) {
                return CALIBRATED_STREAM_START
            }
        }
        val minStart = max(DEFAULT_HEADER_SIZE, PALETTE_START_OFFSET + colorCount * 3)
        val searchLimit = min(eofOffset - 3, minStart + 0x0600)
        var offset = minStart
        while (offset < searchLimit) {
            if ((eofOffset - offset) % 3 == 0) {
                val b0 = bytes[offset].toInt() and 0xFF
                val b1 = bytes[offset + 1].toInt() and 0xFF
                val b2 = bytes[offset + 2].toInt() and 0xFF
                if (b0 >= MIN_VALID_OPCODE && ((b1 == biasX && b2 == biasY) || (b1 == biasY && b2 == biasX))) {
                    return offset
                }
            }
            offset++
        }
        return null
    }

    private data class SolvedOpcodes(
        val moveSpecs: Map<Int, MoveSpec>,
        val sequinOpcodes: Set<Int>,
        val colorChangeOpcodes: Set<Int>
    )

    private fun solveOpcodes(
        bytes: ByteArray,
        streamStart: Int,
        eofOffset: Int,
        eofOpcode: Int,
        initialBias: Int,
        alternateBias: Int
    ): SolvedOpcodes? {
        val counts = IntArray(256)
        var totalRecords = 0
        var i = streamStart
        while (i + 2 < eofOffset) {
            val b0 = bytes[i].toInt() and 0xFF
            counts[b0]++
            totalRecords++
            i += 3
        }
        if (totalRecords < 4) return null

        val highThreshold = if (totalRecords < 250) {
            max(2, totalRecords / 30)
        } else {
            max(5, totalRecords / 55)
        }
        val candidates = ArrayList<Int>()
        for (op in 0x01..0xFF) {
            if (op != eofOpcode && counts[op] >= highThreshold) {
                candidates.add(op)
            }
        }
        val highOps = if (candidates.size > 10) {
            candidates.sortedByDescending { counts[it] }.take(10).sorted()
        } else {
            candidates
        }
        if (highOps.size < 3) return null
        val highSet = highOps.toHashSet()

        // Prefer structured T1/T2 triad solver when spacing matches, otherwise solve via
        // alternating jump pairs and satin-stitch cancellation for arbitrary opcode layouts.
        val triadResult = solveTriadOpcodes(
            bytes = bytes,
            streamStart = streamStart,
            eofOffset = eofOffset,
            eofOpcode = eofOpcode,
            initialBias = initialBias,
            alternateBias = alternateBias,
            counts = counts,
            highOps = highOps,
            highSet = highSet
        )
        if (triadResult != null) return triadResult

        return solveOpcodesViaJumpGraph(
            bytes = bytes,
            streamStart = streamStart,
            eofOffset = eofOffset,
            eofOpcode = eofOpcode,
            initialBias = initialBias,
            alternateBias = alternateBias,
            counts = counts,
            highOps = highOps,
            highSet = highSet
        )
    }

    private fun solveTriadOpcodes(
        bytes: ByteArray,
        streamStart: Int,
        eofOffset: Int,
        eofOpcode: Int,
        initialBias: Int,
        alternateBias: Int,
        counts: IntArray,
        highOps: List<Int>,
        highSet: HashSet<Int>
    ): SolvedOpcodes? {
        val hasPlus1 = highOps.filter { op ->
            op + 1 <= 0xFF && op + 1 != eofOpcode && counts[op + 1] >= 1 && (op + 1) !in highSet
        }.toHashSet()
        val noPlus1 = highOps.filter { it !in hasPlus1 }.toHashSet()

        // T1: (n1++, n1-+, n1+-) spaced by (+0x20, +0x40) with n1+- lacking a +1 jump
        val t1Base = highOps.firstOrNull { op ->
            op in hasPlus1 && (op + 0x20) in hasPlus1 && (op + 0x40) in noPlus1
        } ?: highOps.firstOrNull { op ->
            op in highSet && (op + 0x20) in highSet && (op + 0x40) in noPlus1
        } ?: return null

        val n1PP = t1Base
        val n1MP = t1Base + 0x20
        val n1PM = t1Base + 0x40

        // T2 supports both (+0x20, +0x33) and alternate (+0x13, +0x33) layouts,
        // while small/simple T1-only designs (<= 6 high-frequency opcodes) need not have T2.
        val t2Std = highOps.firstOrNull { op ->
            op in hasPlus1 && (op + 0x20) in noPlus1 && (op + 0x33) in hasPlus1
        } ?: highOps.firstOrNull { op ->
            op in highSet && (op + 0x20) in noPlus1 && (op + 0x33) in highSet
        }
        val n2MP: Int?
        val n2PM: Int?
        val n2PP: Int?
        if (t2Std != null) {
            n2MP = t2Std
            n2PM = t2Std + 0x20
            n2PP = t2Std + 0x33
        } else {
            val t2Alt = highOps.firstOrNull { op ->
                op in highSet && (op + 0x13) in hasPlus1 && (op + 0x33) in highSet
            }
            if (t2Alt != null) {
                n2PP = t2Alt + 0x13
                val resolved = resolveAltT2Directions(
                    bytes = bytes,
                    streamStart = streamStart,
                    eofOffset = eofOffset,
                    initialBias = initialBias,
                    alternateBias = alternateBias,
                    candA = t2Alt,
                    candB = t2Alt + 0x33,
                    n1MP = n1MP,
                    n1PM = n1PM
                )
                n2MP = resolved.first
                n2PM = resolved.second
            } else {
                if (highOps.size > 6) return null
                n2MP = null
                n2PM = null
                n2PP = null
            }
        }

        val assigned = setOfNotNull(n1PP, n1MP, n1PM, n2MP, n2PM, n2PP)
        val remMM = hasPlus1.filter { it !in assigned }
        if (n2PP != null && (remMM.isEmpty() || remMM.size > 2)) return null

        val sequinOps = noPlus1.filter { it !in assigned }.toSet()

        val moveSpecs = HashMap<Int, MoveSpec>(20)
        moveSpecs[n1PP] = MoveSpec(isJump = false, dxSign = 1, dySign = 1)
        moveSpecs[n1MP] = MoveSpec(isJump = false, dxSign = -1, dySign = 1)
        moveSpecs[n1PM] = MoveSpec(isJump = false, dxSign = 1, dySign = -1)
        if (n2PP != null) moveSpecs[n2PP] = MoveSpec(isJump = false, dxSign = 1, dySign = 1)
        if (n2MP != null) moveSpecs[n2MP] = MoveSpec(isJump = false, dxSign = -1, dySign = 1)
        if (n2PM != null) moveSpecs[n2PM] = MoveSpec(isJump = false, dxSign = 1, dySign = -1)
        for (mm in remMM) {
            moveSpecs[mm] = MoveSpec(isJump = false, dxSign = -1, dySign = -1)
            moveSpecs[mm + 1] = MoveSpec(isJump = true, dxSign = -1, dySign = -1)
        }
        val plusJumpBases = listOfNotNull(
            n1PP to 1,
            n2PP?.let { it to 1 },
            n1MP to -1,
            n2MP?.let { it to -1 }
        )
        for (base in plusJumpBases) {
            val jOp = base.first + 1
            if (jOp <= 0xFF && jOp !in highSet && counts[jOp] > 0) {
                moveSpecs[jOp] = MoveSpec(isJump = true, dxSign = base.second, dySign = 1)
            }
        }
        // When n2-+ does not place its jump at n2-+ + 1, resolve the jump that directly alternates with n1-+ + 1.
        val j1MP = n1MP + 1
        if (n2MP != null && (n2MP + 1) !in moveSpecs && j1MP in moveSpecs) {
            val altJ2MP = findAlternatingJump(bytes, streamStart, eofOffset, eofOpcode, j1MP, highSet, moveSpecs)
            if (altJ2MP != null) {
                moveSpecs[altJ2MP] = MoveSpec(isJump = true, dxSign = -1, dySign = 1)
            }
        }

        val (remainingOps, zeroHits, totalHits) = scanRemainingZeroHits(
            bytes = bytes,
            streamStart = streamStart,
            eofOffset = eofOffset,
            eofOpcode = eofOpcode,
            initialBias = initialBias,
            alternateBias = alternateBias,
            moveSpecs = moveSpecs,
            sequinOps = sequinOps
        )

        // Detached (+1, -1) jump opcodes: typically n-- + 0x20 or n1+- + 0x20, with non-zero movement
        val jPmOps = LinkedHashSet<Int>()
        for (base in remMM + n1PM) {
            val cand = base + 0x20
            if (cand in remainingOps && zeroHits[cand] < totalHits[cand]) {
                jPmOps.add(cand)
            }
        }
        if (jPmOps.size == 1) {
            val refCount = counts[jPmOps.first()]
            for (op in remainingOps) {
                if (op !in jPmOps && counts[op] >= max(5, refCount / 3) && zeroHits[op] < totalHits[op]) {
                    jPmOps.add(op)
                }
            }
        }
        for (op in jPmOps) {
            moveSpecs[op] = MoveSpec(isJump = true, dxSign = 1, dySign = -1)
            remainingOps.remove(op)
        }

        val colorChangeOps = remainingOps.filter { op ->
            totalHits[op] > 0 && zeroHits[op] == totalHits[op]
        }.toSet()

        return SolvedOpcodes(moveSpecs, sequinOps, colorChangeOps)
    }

    /**
     * General fallback opcode solver for files whose opcode spacing differs from fixed T1/T2 patterns.
     * Pairs jumps by alternation, attaches normal opcodes via `+1` and satin-stitch cancellations,
     * separates sequins by low unique `(dy, dx)` count, and resolves quadrants.
     */
    private fun solveOpcodesViaJumpGraph(
        bytes: ByteArray,
        streamStart: Int,
        eofOffset: Int,
        eofOpcode: Int,
        initialBias: Int,
        alternateBias: Int,
        counts: IntArray,
        highOps: List<Int>,
        highSet: HashSet<Int>
    ): SolvedOpcodes? {
        if (highOps.size < 8) return null

        val uniqDeltas = Array(256) { HashSet<Int>() }
        val zeroHits = IntArray(256)
        val totalHits = IntArray(256)
        val satinScores = IntArray(256 * 256)
        val adjTransitions = IntArray(256 * 256)

        var cb = initialBias
        var prevOp = -1
        var prevDy = -1
        var prevDx = -1

        var i = streamStart
        while (i + 2 < eofOffset) {
            val b0 = bytes[i].toInt() and 0xFF
            val b1 = bytes[i + 1].toInt() and 0xFF
            val b2 = bytes[i + 2].toInt() and 0xFF
            i += 3

            val by = cb
            val dy = if (b1 < COORD_MODULUS) Math.floorMod(b1 - cb, COORD_MODULUS) else -1
            if (b1 < COORD_MODULUS) cb = if (cb == initialBias) alternateBias else initialBias
            val bx = cb
            val dx = if (b2 < COORD_MODULUS) Math.floorMod(b2 - cb, COORD_MODULUS) else -1
            if (b2 < COORD_MODULUS) cb = if (cb == initialBias) alternateBias else initialBias

            totalHits[b0]++
            if (b1 == by && b2 == bx) zeroHits[b0]++
            if (b0 in highSet && dy >= 0 && dx >= 0) {
                uniqDeltas[b0].add((dy shl 6) or dx)
            }
            if (prevOp >= 0 && prevOp != b0) {
                adjTransitions[prevOp * 256 + b0]++
                if (prevOp in highSet && b0 in highSet &&
                    dy in 0 until 25 && dx in 0 until 25 &&
                    prevDy in 0 until 25 && prevDx in 0 until 25 &&
                    abs(dy - prevDy) <= 2 && abs(dx - prevDx) <= 2
                ) {
                    satinScores[prevOp * 256 + b0]++
                    satinScores[b0 * 256 + prevOp]++
                }
            }
            prevOp = b0
            prevDy = dy
            prevDx = dx
        }

        val normals = highOps.filter { uniqDeltas[it].size > 25 }.let { list ->
            if (list.size > 8) list.sortedByDescending { counts[it] }.take(8).sorted() else list
        }
        if (normals.size != 8) return null
        val normalSet = normals.toHashSet()
        val sequinOps = highOps.filter { it !in normalSet }.toSet()

        val jumpCands = (0x01..0xFF).filter { op ->
            op != eofOpcode && op !in highSet && counts[op] >= 4 && zeroHits[op] < totalHits[op]
        }
        val candPairs = ArrayList<Triple<Int, Int, Int>>()
        for (aIdx in jumpCands.indices) {
            val j1 = jumpCands[aIdx]
            for (bIdx in aIdx + 1 until jumpCands.size) {
                val j2 = jumpCands[bIdx]
                val score = adjTransitions[j1 * 256 + j2] + adjTransitions[j2 * 256 + j1]
                if (score > 0) candPairs.add(Triple(j1, j2, score))
            }
        }
        candPairs.sortByDescending { it.third }

        val usedJ = HashSet<Int>()
        val jPairs = ArrayList<Pair<Int, Int>>(4)
        for ((j1, j2, _) in candPairs) {
            if (j1 !in usedJ && j2 !in usedJ) {
                usedJ.add(j1)
                usedJ.add(j2)
                jPairs.add(j1 to j2)
                if (jPairs.size == 4) break
            }
        }
        if (jPairs.size != 4) return null

        val groups = ArrayList<Pair<Pair<Int, Int>, Pair<Int, Int>>>(3)
        val attachedNormals = HashSet<Int>()
        val remJPairs = ArrayList<Pair<Int, Int>>(2)
        for ((j1, j2) in jPairs) {
            val n1 = if ((j1 - 1) in normalSet) j1 - 1 else null
            val n2 = if ((j2 - 1) in normalSet) j2 - 1 else null
            if (n1 != null && n2 != null) {
                groups.add((n1 to n2) to (j1 to j2))
                attachedNormals.add(n1)
                attachedNormals.add(n2)
            } else {
                remJPairs.add(j1 to j2)
            }
        }

        val remNormals = normals.filter { it !in attachedNormals }.toMutableList()
        val unattachedJPairs = ArrayList<Pair<Int, Int>>(1)
        for ((j1, j2) in remJPairs) {
            val n1 = if ((j1 - 1) in remNormals) j1 - 1 else null
            val n2 = if ((j2 - 1) in remNormals) j2 - 1 else null
            val known = when {
                n1 != null && n2 == null -> n1
                n2 != null && n1 == null -> n2
                else -> null
            }
            if (known != null) {
                remNormals.remove(known)
                val twin = remNormals.maxByOrNull { cand ->
                    var shared = 0
                    for (other in normals) {
                        if (other != cand && other != known) {
                            shared += min(satinScores[cand * 256 + other], satinScores[known * 256 + other])
                        }
                    }
                    shared - satinScores[cand * 256 + known]
                } ?: return null
                remNormals.remove(twin)
                groups.add((known to twin) to (j1 to j2))
            } else {
                unattachedJPairs.add(j1 to j2)
            }
        }

        if (groups.size != 3 || unattachedJPairs.size != 1 || remNormals.size != 2) return null
        val pmNormals = remNormals[0] to remNormals[1]
        val pmJumps = unattachedJPairs[0]

        val mpIdx = groups.indices.maxByOrNull { idx ->
            val (na, nb) = groups[idx].first
            satinScores[na * 256 + pmNormals.first] +
                satinScores[na * 256 + pmNormals.second] +
                satinScores[nb * 256 + pmNormals.first] +
                satinScores[nb * 256 + pmNormals.second]
        } ?: return null
        val mpGroup = groups.removeAt(mpIdx)

        val g0 = groups[0]
        val g1 = groups[1]
        val (ppGroup, mmGroup) = if (min(g0.first.first, g0.first.second) < min(g1.first.first, g1.first.second)) {
            g0 to g1
        } else {
            g1 to g0
        }

        val moveSpecs = HashMap<Int, MoveSpec>(16)
        fun putQuad(norms: Pair<Int, Int>, jumps: Pair<Int, Int>, dxSign: Int, dySign: Int) {
            moveSpecs[norms.first] = MoveSpec(isJump = false, dxSign = dxSign, dySign = dySign)
            moveSpecs[norms.second] = MoveSpec(isJump = false, dxSign = dxSign, dySign = dySign)
            moveSpecs[jumps.first] = MoveSpec(isJump = true, dxSign = dxSign, dySign = dySign)
            moveSpecs[jumps.second] = MoveSpec(isJump = true, dxSign = dxSign, dySign = dySign)
        }
        putQuad(ppGroup.first, ppGroup.second, dxSign = 1, dySign = 1)
        putQuad(mpGroup.first, mpGroup.second, dxSign = -1, dySign = 1)
        putQuad(pmNormals, pmJumps, dxSign = 1, dySign = -1)
        putQuad(mmGroup.first, mmGroup.second, dxSign = -1, dySign = -1)

        val (remainingOps, remZeroHits, remTotalHits) = scanRemainingZeroHits(
            bytes = bytes,
            streamStart = streamStart,
            eofOffset = eofOffset,
            eofOpcode = eofOpcode,
            initialBias = initialBias,
            alternateBias = alternateBias,
            moveSpecs = moveSpecs,
            sequinOps = sequinOps
        )
        val colorChangeOps = remainingOps.filter { op ->
            remTotalHits[op] > 0 && remZeroHits[op] == remTotalHits[op]
        }.toSet()
        return SolvedOpcodes(moveSpecs, sequinOps, colorChangeOps)
    }

    private data class RemainingHits(
        val remainingOps: MutableList<Int>,
        val zeroHits: IntArray,
        val totalHits: IntArray
    )

    private fun scanRemainingZeroHits(
        bytes: ByteArray,
        streamStart: Int,
        eofOffset: Int,
        eofOpcode: Int,
        initialBias: Int,
        alternateBias: Int,
        moveSpecs: Map<Int, MoveSpec>,
        sequinOps: Set<Int>
    ): RemainingHits {
        val remainingOps = ArrayList<Int>()
        val zeroHits = IntArray(256)
        val totalHits = IntArray(256)
        var cb = initialBias
        var i = streamStart
        while (i + 2 < eofOffset) {
            val b0 = bytes[i].toInt() and 0xFF
            val b1 = bytes[i + 1].toInt() and 0xFF
            val b2 = bytes[i + 2].toInt() and 0xFF
            i += 3
            val by = cb
            if (b1 < COORD_MODULUS) cb = if (cb == initialBias) alternateBias else initialBias
            val bx = cb
            if (b2 < COORD_MODULUS) cb = if (cb == initialBias) alternateBias else initialBias

            if (b0 !in moveSpecs && b0 !in sequinOps && b0 != eofOpcode) {
                totalHits[b0]++
                if (b1 == by && b2 == bx) {
                    zeroHits[b0]++
                }
            }
        }
        for (op in 0x01..0xFF) {
            if (op != eofOpcode && totalHits[op] > 0 && op !in moveSpecs && op !in sequinOps) {
                remainingOps.add(op)
            }
        }
        return RemainingHits(remainingOps, zeroHits, totalHits)
    }

    /**
     * Disambiguates `(n2-+, n2+-)` for alternate `(+0x13, +0x33)` T2 triads using back-and-forth
     * satin-stitch cancellation against `n1-+` and `n1+-`. Returns `(n2MP, n2PM)`.
     */
    private fun resolveAltT2Directions(
        bytes: ByteArray,
        streamStart: Int,
        eofOffset: Int,
        initialBias: Int,
        alternateBias: Int,
        candA: Int,
        candB: Int,
        n1MP: Int,
        n1PM: Int
    ): Pair<Int, Int> {
        var cb = initialBias
        var prevOp = -1
        var prevDy = -1
        var prevDx = -1
        var aMatchesN1MP = 0
        var aMatchesN1PM = 0
        var bMatchesN1MP = 0
        var bMatchesN1PM = 0

        var i = streamStart
        while (i + 2 < eofOffset) {
            val b0 = bytes[i].toInt() and 0xFF
            val b1 = bytes[i + 1].toInt() and 0xFF
            val b2 = bytes[i + 2].toInt() and 0xFF
            i += 3

            val dy = if (b1 < COORD_MODULUS) Math.floorMod(b1 - cb, COORD_MODULUS) else -1
            if (b1 < COORD_MODULUS) cb = if (cb == initialBias) alternateBias else initialBias
            val dx = if (b2 < COORD_MODULUS) Math.floorMod(b2 - cb, COORD_MODULUS) else -1
            if (b2 < COORD_MODULUS) cb = if (cb == initialBias) alternateBias else initialBias

            if (dy >= 0 && dx >= 0 && prevDy >= 0 && prevDx >= 0 &&
                abs(dy - prevDy) <= 3 && abs(dx - prevDx) <= 3
            ) {
                when {
                    prevOp == candA && b0 == n1MP -> aMatchesN1MP++
                    b0 == candA && prevOp == n1MP -> aMatchesN1MP++
                    prevOp == candA && b0 == n1PM -> aMatchesN1PM++
                    b0 == candA && prevOp == n1PM -> aMatchesN1PM++
                    prevOp == candB && b0 == n1MP -> bMatchesN1MP++
                    b0 == candB && prevOp == n1MP -> bMatchesN1MP++
                    prevOp == candB && b0 == n1PM -> bMatchesN1PM++
                    b0 == candB && prevOp == n1PM -> bMatchesN1PM++
                }
            }
            prevOp = b0
            prevDy = dy
            prevDx = dx
        }

        val scoreAIsPM = aMatchesN1MP + bMatchesN1PM
        val scoreBIsPM = bMatchesN1MP + aMatchesN1PM
        return if (scoreAIsPM >= scoreBIsPM) candB to candA else candA to candB
    }

    private fun findAlternatingJump(
        bytes: ByteArray,
        streamStart: Int,
        eofOffset: Int,
        eofOpcode: Int,
        partnerJumpOp: Int,
        highSet: Set<Int>,
        moveSpecs: Map<Int, MoveSpec>
    ): Int? {
        val votes = IntArray(256)
        var i = streamStart
        while (i + 5 < eofOffset) {
            val o0 = bytes[i].toInt() and 0xFF
            val o1 = bytes[i + 3].toInt() and 0xFF
            i += 3
            if (o0 == partnerJumpOp && o1 != eofOpcode && o1 !in highSet && o1 !in moveSpecs) {
                votes[o1]++
            } else if (o1 == partnerJumpOp && o0 != eofOpcode && o0 !in highSet && o0 !in moveSpecs) {
                votes[o0]++
            }
        }
        var bestOp: Int? = null
        var bestCount = 0
        for (op in 1..0xFF) {
            if (votes[op] > bestCount) {
                bestCount = votes[op]
                bestOp = op
            }
        }
        return bestOp
    }

    private data class LongOffsetCalibration(
        val longSubA: Int,
        val longSubB: Int,
        val wrapStitchRoleA: Boolean,
        val wrapStitchRoleB: Boolean,
        val hasJumpWrap: Boolean,
        val wrapJumpRoleA: Boolean = false,
        val wrapJumpRoleB: Boolean = false
    )

    private fun calibrateLongOffsets(
        bytes: ByteArray,
        streamStart: Int,
        eofOffset: Int,
        initialBias: Int,
        alternateBias: Int,
        moveSpecs: Map<Int, MoveSpec>
    ): LongOffsetCalibration {
        val diffVotes = HashMap<Int, Int>()
        val roleAJumps = IntArray(256)
        val roleBJumps = IntArray(256)
        val roleAStitches = IntArray(256)
        val roleBStitches = IntArray(256)

        var cb = initialBias
        var prevJump = false
        var prevB1 = 0
        var prevB2 = 0
        var prevBy = 0
        var prevBx = 0

        var i = streamStart
        while (i + 2 < eofOffset) {
            val b0 = bytes[i].toInt() and 0xFF
            val b1 = bytes[i + 1].toInt() and 0xFF
            val b2 = bytes[i + 2].toInt() and 0xFF
            i += 3

            val by = cb
            if (b1 < COORD_MODULUS) cb = if (cb == initialBias) alternateBias else initialBias
            val bx = cb
            if (b2 < COORD_MODULUS) cb = if (cb == initialBias) alternateBias else initialBias

            val spec = moveSpecs[b0]
            val isNullPayload = (b1 == initialBias && b2 == alternateBias) ||
                (b1 == alternateBias && b2 == initialBias)
            if (spec == null || isNullPayload) {
                prevJump = false
                continue
            }
            if (spec.isJump) {
                if (b1 >= COORD_MODULUS) {
                    if (by == initialBias) roleAJumps[b1]++ else roleBJumps[b1]++
                }
                if (b2 >= COORD_MODULUS) {
                    if (bx == alternateBias) roleAJumps[b2]++ else roleBJumps[b2]++
                }
                if (prevJump) {
                    if (b1 >= COORD_MODULUS && prevB1 >= COORD_MODULUS && by != prevBy) {
                        val rawDiff = if (prevBy == initialBias) prevB1 - b1 else b1 - prevB1
                        val diff = canonicalSubDiff(rawDiff)
                        diffVotes[diff] = (diffVotes[diff] ?: 0) + 1
                    }
                    if (b2 >= COORD_MODULUS && prevB2 >= COORD_MODULUS && bx != prevBx) {
                        val rawDiff = if (bx == alternateBias) b2 - prevB2 else prevB2 - b2
                        val diff = canonicalSubDiff(rawDiff)
                        diffVotes[diff] = (diffVotes[diff] ?: 0) + 1
                    }
                }
                prevJump = true
                prevB1 = b1
                prevB2 = b2
                prevBy = by
                prevBx = bx
            } else {
                prevJump = false
                if (b1 >= COORD_MODULUS) {
                    if (by == initialBias) roleAStitches[b1]++ else roleBStitches[b1]++
                }
                if (b2 >= COORD_MODULUS) {
                    if (bx == alternateBias) roleAStitches[b2]++ else roleBStitches[b2]++
                }
            }
        }

        val subDiff = diffVotes.maxByOrNull { it.value }?.key ?: 0
        val maxDenseA = findMaxDenseClusterByte(roleAJumps)
        val maxDenseB = findMaxDenseClusterByte(roleBJumps)
        val fullWrapJumpA = hasFullWrapJumpCeiling(roleAJumps)
        val fullWrapJumpB = hasFullWrapJumpCeiling(roleBJumps)

        val subA: Int
        val subB: Int
        when {
            fullWrapJumpA && fullWrapJumpB -> {
                if (subDiff < 0) {
                    val wrappedB = findMaxDenseClusterByte(roleBJumps, COORD_MODULUS, WRAP_FULL_JUMP_END_BYTE)
                    subB = (wrappedB ?: LONG_WRAP_MAX_BYTE) + LONG_WRAP_MODULUS - JUMP_CLUSTER_REF_DELTA
                    subA = subB + subDiff
                } else {
                    val wrappedA = findMaxDenseClusterByte(roleAJumps, COORD_MODULUS, WRAP_FULL_JUMP_END_BYTE)
                    subA = (wrappedA ?: LONG_WRAP_MAX_BYTE) + LONG_WRAP_MODULUS - JUMP_CLUSTER_REF_DELTA
                    subB = subA - subDiff
                }
            }
            subDiff >= 0 && hasCeilingStitchWrap(roleAJumps, roleAStitches) && maxDenseB != null -> {
                subB = maxDenseB - JUMP_CLUSTER_REF_DELTA
                subA = subB + subDiff
            }
            subDiff < 0 && hasCeilingStitchWrap(roleBJumps, roleBStitches) && maxDenseA != null -> {
                subA = maxDenseA - JUMP_CLUSTER_REF_DELTA
                subB = subA - subDiff
            }
            subDiff >= 0 && maxDenseA != null -> {
                subA = maxDenseA - JUMP_CLUSTER_REF_DELTA
                subB = subA - subDiff
            }
            subDiff < 0 && maxDenseB != null -> {
                subB = maxDenseB - JUMP_CLUSTER_REF_DELTA
                subA = subB + subDiff
            }
            maxDenseA != null -> {
                subA = maxDenseA - JUMP_CLUSTER_REF_DELTA
                subB = subA - subDiff
            }
            maxDenseB != null -> {
                subB = maxDenseB - JUMP_CLUSTER_REF_DELTA
                subA = subB + subDiff
            }
            else -> {
                subA = DEFAULT_LONG_SUB_A
                subB = DEFAULT_LONG_SUB_B
            }
        }

        return LongOffsetCalibration(
            longSubA = subA,
            longSubB = subB,
            wrapStitchRoleA = hasWrappedStitchBand(roleAStitches),
            wrapStitchRoleB = hasWrappedStitchBand(roleBStitches),
            hasJumpWrap = hasJumpCeilingWrap(roleAJumps) || hasJumpCeilingWrap(roleBJumps),
            wrapJumpRoleA = fullWrapJumpA,
            wrapJumpRoleB = fullWrapJumpB
        )
    }

    private fun hasCeilingStitchWrap(jumpHist: IntArray, stitchHist: IntArray): Boolean {
        val totStitches = sumHistogram(stitchHist, COORD_MODULUS, 255)
        if (totStitches == 0) return false
        val wallHi = sumHistogram(stitchHist, WRAP_HI_START_BYTE, LONG_WRAP_MAX_BYTE)
        val wallLo = sumHistogram(stitchHist, COORD_MODULUS, WRAP_LO_END_BYTE)
        val totJumps = sumHistogram(jumpHist, COORD_MODULUS, 255)
        var earlyPeak = 0
        for (b in 95 until WRAP_HI_START_BYTE) {
            if (jumpHist[b] > earlyPeak) earlyPeak = jumpHist[b]
        }
        return wallHi * 6 >= totStitches &&
            wallLo * 6 >= totStitches &&
            (totJumps == 0 || earlyPeak * 4 < totJumps)
    }

    private fun hasWrappedStitchBand(stitchHist: IntArray): Boolean {
        val tot = sumHistogram(stitchHist, COORD_MODULUS, 255)
        if (tot < 10) return false
        val wallHi = sumHistogram(stitchHist, WRAP_HI_START_BYTE, LONG_WRAP_MAX_BYTE)
        val wallLo = sumHistogram(stitchHist, COORD_MODULUS, WRAP_LO_END_BYTE)
        return wallHi * 8 >= tot && wallLo * 8 >= tot
    }

    private fun hasJumpCeilingWrap(jumpHist: IntArray): Boolean {
        val hiCount = sumHistogram(jumpHist, LONG_WRAP_MAX_BYTE - 1, LONG_WRAP_MAX_BYTE)
        val loCount = sumHistogram(jumpHist, COORD_MODULUS, JUMP_CLUSTER_REF_DELTA - 1)
        return hiCount >= 5 && loCount >= 5
    }

    private fun hasFullWrapJumpCeiling(jumpHist: IntArray): Boolean {
        val loCount = sumHistogram(jumpHist, COORD_MODULUS, WRAP_FULL_JUMP_END_BYTE)
        val hiCount = sumHistogram(jumpHist, JUMP_CLUSTER_MIN_BYTE, LONG_WRAP_MAX_BYTE)
        return loCount > hiCount &&
            sumHistogram(jumpHist, LONG_WRAP_MAX_BYTE - 1, LONG_WRAP_MAX_BYTE) >= 5 &&
            findMaxDenseClusterByte(jumpHist, COORD_MODULUS, WRAP_FULL_JUMP_END_BYTE) != null
    }

    private fun sumHistogram(hist: IntArray, from: Int, toInclusive: Int): Int {
        var total = 0
        for (b in from..toInclusive) {
            total += hist[b]
        }
        return total
    }

    /**
     * Maps raw bias-pair diff onto signed modulo [LONG_WRAP_MODULUS] (`-24..+24`) so
     * mod-49 wrapped jump bytes unify with unwrapped diffs (e.g. `+40` -> `-9`).
     */
    private fun canonicalSubDiff(rawDiff: Int): Int {
        val half = LONG_WRAP_MODULUS / 2
        return Math.floorMod(rawDiff + half, LONG_WRAP_MODULUS) - half
    }

    private fun findMaxDenseClusterByte(
        histogram: IntArray,
        minByte: Int = JUMP_CLUSTER_MIN_BYTE,
        maxByte: Int = LONG_WRAP_MAX_BYTE
    ): Int? {
        for (minCount in intArrayOf(5, 2, 1)) {
            for (b in maxByte downTo minByte) {
                if (histogram[b] >= minCount) return b
            }
        }
        return null
    }

    private fun fallbackProfile(bytes: ByteArray): StreamProfile {
        val streamStart = findDefaultStreamStartOffset(bytes)
        return StreamProfile(
            streamStartOffset = streamStart,
            eofOffset = bytes.size,
            eofOpcode = DEFAULT_EOF_OPCODE,
            initialBias = DEFAULT_INITIAL_BIAS,
            alternateBias = DEFAULT_ALTERNATE_BIAS,
            longSubA = DEFAULT_LONG_SUB_A,
            longSubB = DEFAULT_LONG_SUB_B,
            moveSpecs = DEFAULT_MOVE_SPECS,
            sequinOpcodes = DEFAULT_SEQUIN_OPCODES,
            colorChangeOpcodes = DEFAULT_COLOR_CHANGE_OPCODES,
            isAutoCalibrated = false
        )
    }

    private fun findFirstNormalRecordOffset(bytes: ByteArray, profile: StreamProfile): Int {
        var i = profile.streamStartOffset
        while (i + 2 < profile.eofOffset) {
            val b0 = bytes[i].toInt() and 0xFF
            val spec = profile.moveSpecs[b0]
            if (spec != null && !spec.isJump) {
                return i
            }
            i += 3
        }
        return profile.streamStartOffset
    }

    private fun decodeCoordByte(
        byteVal: Int,
        bias: Int,
        isY: Boolean,
        profile: StreamProfile
    ): Int {
        if (byteVal >= COORD_MODULUS) {
            // Long >= 61 displacements subtract longSubA/longSubB swapped between Y (b1) and X (b2).
            val longBias = if (isY) {
                if (bias == profile.initialBias) profile.longSubA else profile.longSubB
            } else {
                if (bias == profile.initialBias) profile.longSubB else profile.longSubA
            }
            return byteVal - longBias
        }
        return Math.floorMod(byteVal - bias, COORD_MODULUS)
    }

    private fun toggleBias(bias: Int, profile: StreamProfile): Int {
        return if (bias == profile.initialBias) profile.alternateBias else profile.initialBias
    }

    private fun resolveColor(headerPalette: List<Color>, colorIndex: Int): Color {
        if (headerPalette.isEmpty()) {
            return FALLBACK_COLORS[colorIndex % FALLBACK_COLORS.size]
        }
        return if (colorIndex < headerPalette.size) {
            headerPalette[colorIndex]
        } else {
            FALLBACK_COLORS[(colorIndex - headerPalette.size) % FALLBACK_COLORS.size]
        }
    }

    private fun readUInt16LE(bytes: ByteArray, offset: Int): Int {
        val lo = bytes[offset].toInt() and 0xFF
        val hi = bytes[offset + 1].toInt() and 0xFF
        return lo or (hi shl 8)
    }

    private fun extractPalette(bytes: ByteArray, colorCount: Int): List<Color> {
        val maxEntriesInFile = ((bytes.size - PALETTE_START_OFFSET) / 3).coerceAtLeast(0)
        val entryCount = min(colorCount, maxEntriesInFile)
        return List(entryCount) { index ->
            val offset = PALETTE_START_OFFSET + index * 3
            val r = bytes[offset].toInt() and 0xFF
            val g = bytes[offset + 1].toInt() and 0xFF
            val b = bytes[offset + 2].toInt() and 0xFF
            Color(r, g, b)
        }
    }

    private fun findDefaultStreamStartOffset(bytes: ByteArray): Int {
        if (bytes.size <= LEGACY_STREAM_SEARCH_OFFSET + 2) {
            return DEFAULT_HEADER_SIZE.coerceAtMost(bytes.size)
        }
        var offset = LEGACY_STREAM_SEARCH_OFFSET
        while (offset + 2 < bytes.size) {
            val b0 = bytes[offset].toInt() and 0xFF
            if (b0 in DEFAULT_MOVE_SPECS) {
                return offset
            }
            offset++
        }
        return DEFAULT_HEADER_SIZE.coerceAtMost(bytes.size)
    }

    private fun computeBounds(stitches: List<StitchPoint>): DesignBounds {
        var minX = 0f
        var maxX = 0f
        var minY = 0f
        var maxY = 0f
        var hasPoint = false
        for (stitch in stitches) {
            if (stitch.type == StitchType.STITCH || stitch.type == StitchType.SEQUIN) {
                if (!hasPoint) {
                    minX = stitch.x
                    maxX = stitch.x
                    minY = stitch.y
                    maxY = stitch.y
                    hasPoint = true
                } else {
                    minX = min(minX, stitch.x)
                    maxX = max(maxX, stitch.x)
                    minY = min(minY, stitch.y)
                    maxY = max(maxY, stitch.y)
                }
            }
        }
        return DesignBounds(minX, maxX, minY, maxY)
    }
}
