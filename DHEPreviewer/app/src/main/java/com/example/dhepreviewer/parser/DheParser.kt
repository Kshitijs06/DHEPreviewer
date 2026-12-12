package com.example.dhepreviewer.parser

import androidx.compose.ui.graphics.Color
import com.example.dhepreviewer.model.DesignBounds
import com.example.dhepreviewer.model.DheDesign
import com.example.dhepreviewer.model.StitchPoint
import com.example.dhepreviewer.model.StitchType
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
    private const val LONG_WRAP_MAX_BYTE = 109
    private const val LONG_WRAP_MODULUS = 49
    private const val JUMP_CHAIN_MIN_DELTA = 70
    private const val TRAILING_STITCH_UNWRAP_MAX = 78
    private const val JUMP_CLUSTER_MIN_BYTE = 90
    private const val JUMP_CLUSTER_REF_DELTA = 70

    private const val DEFAULT_INITIAL_BIAS = 35
    private const val DEFAULT_ALTERNATE_BIAS = 41
    private const val DEFAULT_LONG_SUB_A = 38
    private const val DEFAULT_LONG_SUB_B = 37
    private const val DEFAULT_EOF_OPCODE = 0xF1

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
        val isAutoCalibrated: Boolean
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
    fun parse(fileName: String, bytes: ByteArray): DheDesign {
        require(bytes.size >= DEFAULT_HEADER_SIZE) {
            "Invalid .dhe file: smaller than 256-byte header."
        }

        val headerWidthUnits = readUInt16LE(bytes, WIDTH_OFFSET)
        val headerHeightUnits = readUInt16LE(bytes, HEIGHT_OFFSET)
        val colorCount = readUInt16LE(bytes, COLOR_COUNT_OFFSET).coerceIn(1, MAX_PALETTE_COLORS)

        val headerPalette = extractPalette(bytes, colorCount)
        val profile = detectStreamProfile(bytes, colorCount)

        val stitches = decodeStitchStream(bytes, headerPalette, profile)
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
            colorCount = colorCount,
            streamStartOffset = reportedStart,
            streamByteLength = (bytes.size - reportedStart).coerceAtLeast(0),
            isCoordinateDecoderReady = stitches.isNotEmpty()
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
        return decodeStitchStream(streamBytes, headerPalette, profile)
    }

    /**
     * Decodes 3-byte `[b0, b1, b2]` stitch records using the resolved [StreamProfile].
     */
    private fun decodeStitchStream(
        bytes: ByteArray,
        headerPalette: List<Color>,
        profile: StreamProfile
    ): List<StitchPoint> {
        val rawEntries = ArrayList<RawEntry>((profile.eofOffset - profile.streamStartOffset).coerceAtLeast(0) / 3)
        var curBias = profile.initialBias

        var i = profile.streamStartOffset
        while (i + 2 < profile.eofOffset) {
            val b0 = bytes[i].toInt() and 0xFF
            val b1 = bytes[i + 1].toInt() and 0xFF
            val b2 = bytes[i + 2].toInt() and 0xFF
            i += 3

            if ((b0 == 0x00 && b1 == 0x00 && b2 == 0x00) || b0 == profile.eofOpcode) break

            val yIsLong = b1 >= COORD_MODULUS
            val absDy = decodeCoordByte(b1, curBias, isY = true, profile = profile)
            if (!yIsLong) {
                curBias = toggleBias(curBias, profile)
            }

            val xIsLong = b2 >= COORD_MODULUS
            val absDx = decodeCoordByte(b2, curBias, isY = false, profile = profile)
            if (!xIsLong) {
                curBias = toggleBias(curBias, profile)
            }

            when (b0) {
                in profile.colorChangeOpcodes -> {
                    rawEntries.add(RawEntry(type = StitchType.COLOR_CHANGE))
                }
                in profile.sequinOpcodes -> {
                    rawEntries.add(RawEntry(type = StitchType.SEQUIN))
                }
                else -> {
                    val spec = profile.moveSpecs[b0] ?: continue
                    // Movement records carrying the bias pair as (b1, b2) are null/padding records
                    // with no needle movement; curBias already advanced above.
                    val isNullPayload = (b1 == profile.initialBias && b2 == profile.alternateBias) ||
                        (b1 == profile.alternateBias && b2 == profile.initialBias)
                    if (isNullPayload) continue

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

        unwrapJumpChainLongDeltas(rawEntries)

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

        return stitches
    }

    /**
     * Resolves mod-49 wraparounds on multi-step jump chains (`> 7.0 mm` steps wrapped into `61..109`).
     * Uses an immutable snapshot of unwrapped deltas so adjustments do not cascade artificially.
     */
    private fun unwrapJumpChainLongDeltas(entries: List<RawEntry>) {
        if (entries.size < 2) return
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

            if (entry.xIsLong && entry.absDx + LONG_WRAP_MODULUS <= LONG_WRAP_MAX_BYTE) {
                val prevMatches = prevIsJump &&
                    origDxSign[idx - 1] == entry.dxSign &&
                    origDx[idx - 1] >= JUMP_CHAIN_MIN_DELTA
                val nextMatches = isJump &&
                    idx + 1 < entries.size &&
                    origIsJump[idx + 1] &&
                    origDxSign[idx + 1] == entry.dxSign &&
                    origDx[idx + 1] >= JUMP_CHAIN_MIN_DELTA
                if ((prevMatches || nextMatches) && (isJump || entry.absDx + LONG_WRAP_MODULUS <= TRAILING_STITCH_UNWRAP_MAX)) {
                    entry.absDx += LONG_WRAP_MODULUS
                }
            }

            if (entry.yIsLong && entry.absDy + LONG_WRAP_MODULUS <= LONG_WRAP_MAX_BYTE) {
                val prevMatches = prevIsJump &&
                    origDySign[idx - 1] == entry.dySign &&
                    origDy[idx - 1] >= JUMP_CHAIN_MIN_DELTA
                val nextMatches = isJump &&
                    idx + 1 < entries.size &&
                    origIsJump[idx + 1] &&
                    origDySign[idx + 1] == entry.dySign &&
                    origDy[idx + 1] >= JUMP_CHAIN_MIN_DELTA
                if ((prevMatches || nextMatches) && (isJump || entry.absDy + LONG_WRAP_MODULUS <= TRAILING_STITCH_UNWRAP_MAX)) {
                    entry.absDy += LONG_WRAP_MODULUS
                }
            }
        }
    }

    /**
     * Auto-discovers EOF, bias pair, opcode tables, and long-byte offsets from the `.dhe` file.
     * Falls back to the calibrated default profile on small synthetic test inputs without tail padding.
     */
    private fun detectStreamProfile(bytes: ByteArray, colorCount: Int): StreamProfile {
        val tail = detectTailEofAndBiases(bytes) ?: return fallbackProfile(bytes)
        val eofOffset = tail.eofOffset
        val streamStart = resolveStreamStart(bytes, eofOffset, tail.biasX, tail.biasY, colorCount)
            ?: return fallbackProfile(bytes)

        val initialBias = bytes[streamStart + 1].toInt() and 0xFF
        val alternateBias = bytes[streamStart + 2].toInt() and 0xFF
        if (setOf(initialBias, alternateBias) != setOf(tail.biasX, tail.biasY)) {
            return fallbackProfile(bytes)
        }

        val opcodes = solveOpcodes(bytes, streamStart, eofOffset, tail.eofOpcode, initialBias, alternateBias)
            ?: return fallbackProfile(bytes)

        val (longSubA, longSubB) = calibrateLongOffsets(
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
            longSubA = longSubA,
            longSubB = longSubB,
            moveSpecs = opcodes.moveSpecs,
            sequinOpcodes = opcodes.sequinOpcodes,
            colorChangeOpcodes = opcodes.colorChangeOpcodes,
            isAutoCalibrated = true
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
                if (b0 >= 0x70 && ((b1 == biasX && b2 == biasY) || (b1 == biasY && b2 == biasX))) {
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
        if (totalRecords < 12) return null

        val highThreshold = max(5, totalRecords / 55)
        val candidates = ArrayList<Int>()
        for (op in 0x70..0xFF) {
            if (op != eofOpcode && counts[op] >= highThreshold) {
                candidates.add(op)
            }
        }
        val highOps = if (candidates.size > 10) {
            candidates.sortedByDescending { counts[it] }.take(10).sorted()
        } else {
            candidates
        }
        if (highOps.size < 8) return null
        val highSet = highOps.toHashSet()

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

        // T2: (n2-+, n2+-, n2++) spaced by (+0x20, +0x33) with n2+- lacking a +1 jump
        val t2Base = highOps.firstOrNull { op ->
            op in hasPlus1 && (op + 0x20) in noPlus1 && (op + 0x33) in hasPlus1
        } ?: highOps.firstOrNull { op ->
            op in highSet && (op + 0x20) in noPlus1 && (op + 0x33) in highSet
        } ?: return null

        val n1PP = t1Base
        val n1MP = t1Base + 0x20
        val n1PM = t1Base + 0x40
        val n2MP = t2Base
        val n2PM = t2Base + 0x20
        val n2PP = t2Base + 0x33

        val assigned = setOf(n1PP, n1MP, n1PM, n2MP, n2PM, n2PP)
        val remMM = hasPlus1.filter { it !in assigned }
        if (remMM.isEmpty() || remMM.size > 2) return null

        val sequinOps = noPlus1.filter { it !in assigned }.toSet()

        val moveSpecs = HashMap<Int, MoveSpec>(20)
        moveSpecs[n1PP] = MoveSpec(isJump = false, dxSign = 1, dySign = 1)
        moveSpecs[n2PP] = MoveSpec(isJump = false, dxSign = 1, dySign = 1)
        moveSpecs[n1MP] = MoveSpec(isJump = false, dxSign = -1, dySign = 1)
        moveSpecs[n2MP] = MoveSpec(isJump = false, dxSign = -1, dySign = 1)
        moveSpecs[n1PM] = MoveSpec(isJump = false, dxSign = 1, dySign = -1)
        moveSpecs[n2PM] = MoveSpec(isJump = false, dxSign = 1, dySign = -1)
        for (mm in remMM) {
            moveSpecs[mm] = MoveSpec(isJump = false, dxSign = -1, dySign = -1)
            moveSpecs[mm + 1] = MoveSpec(isJump = true, dxSign = -1, dySign = -1)
        }
        for (base in listOf(n1PP to 1, n2PP to 1, n1MP to -1, n2MP to -1)) {
            val jOp = base.first + 1
            if (jOp <= 0xFF && jOp !in highSet && counts[jOp] > 0) {
                moveSpecs[jOp] = MoveSpec(isJump = true, dxSign = base.second, dySign = 1)
            }
        }

        // Track remaining opcodes for detached (+1, -1) jumps and zero-delta color changes
        val remainingOps = (0x01..0xFF).filter { op ->
            op != eofOpcode && counts[op] > 0 && op !in moveSpecs && op !in sequinOps
        }.toMutableList()

        val zeroHits = IntArray(256)
        val totalHits = IntArray(256)
        var cb = initialBias
        i = streamStart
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

    private fun calibrateLongOffsets(
        bytes: ByteArray,
        streamStart: Int,
        eofOffset: Int,
        initialBias: Int,
        alternateBias: Int,
        moveSpecs: Map<Int, MoveSpec>
    ): Pair<Int, Int> {
        val diffVotes = HashMap<Int, Int>()
        val roleALongs = IntArray(256)
        val roleBLongs = IntArray(256)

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

            val isJump = moveSpecs[b0]?.isJump == true
            if (isJump) {
                if (b1 >= COORD_MODULUS) {
                    if (by == initialBias) roleALongs[b1]++ else roleBLongs[b1]++
                }
                if (b2 >= COORD_MODULUS) {
                    if (bx == alternateBias) roleALongs[b2]++ else roleBLongs[b2]++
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
            }
        }

        val subDiff = diffVotes.maxByOrNull { it.value }?.key ?: 0
        val maxDenseA = findMaxDenseClusterByte(roleALongs)
        val maxDenseB = findMaxDenseClusterByte(roleBLongs)

        val subA = when {
            subDiff >= 0 && maxDenseA != null -> maxDenseA - JUMP_CLUSTER_REF_DELTA
            subDiff < 0 && maxDenseB != null -> (maxDenseB - JUMP_CLUSTER_REF_DELTA) + subDiff
            maxDenseA != null -> maxDenseA - JUMP_CLUSTER_REF_DELTA
            maxDenseB != null -> (maxDenseB - JUMP_CLUSTER_REF_DELTA) + subDiff
            else -> DEFAULT_LONG_SUB_A
        }
        val subB = subA - subDiff
        return subA to subB
    }

    /**
     * Maps raw bias-pair diff onto signed modulo [LONG_WRAP_MODULUS] (`-24..+24`) so
     * mod-49 wrapped jump bytes unify with unwrapped diffs (e.g. `+40` -> `-9`).
     */
    private fun canonicalSubDiff(rawDiff: Int): Int {
        val half = LONG_WRAP_MODULUS / 2
        return Math.floorMod(rawDiff + half, LONG_WRAP_MODULUS) - half
    }

    private fun findMaxDenseClusterByte(histogram: IntArray): Int? {
        for (minCount in intArrayOf(5, 2, 1)) {
            for (b in LONG_WRAP_MAX_BYTE downTo JUMP_CLUSTER_MIN_BYTE) {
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
