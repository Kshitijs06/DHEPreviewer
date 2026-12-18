package com.example.dhepreviewer.parser

import androidx.compose.ui.graphics.Color
import com.example.dhepreviewer.model.DecodeConfidence
import com.example.dhepreviewer.model.DecodeReport
import com.example.dhepreviewer.model.DesignBounds
import com.example.dhepreviewer.model.DheDesign
import com.example.dhepreviewer.model.ExtractedDheProfile
import com.example.dhepreviewer.model.StitchPoint
import com.example.dhepreviewer.model.StitchType
import com.example.dhepreviewer.model.UnrecognizedDheException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Self-calibrating `.dhe` stitch stream parser implementing modular stages A–G
 * from `DHE_FORMAT_FINDINGS.md` and [DheFormat].
 */
object DheParser {

    internal data class StreamHead(
        val streamStartOffset: Int,
        val anchorOpcode: Int,
        val biasY: Int,
        val biasX: Int
    )

    internal class ScannedStream(
        val head: StreamHead,
        val count: Int,
        val opcodes: IntArray,
        val b1s: IntArray,
        val b2s: IntArray,
        val curBiasYs: IntArray,
        val curBiasXs: IntArray,
        val outsideAlphabetCount: Int,
        val hasEndRun: Boolean,
        val eofOpcode: Int?,
        val biasPhaseChecksumPassed: Boolean?,
        val mismatchedTailBiases: Pair<Int, Int>?
    )

    internal data class MoveSpec(
        val isJump: Boolean,
        val dxSign: Int,
        val dySign: Int
    )

    internal data class OpcodeTableExtracted(
        val ppStitch: Pair<Int, Int>?,
        val pmStitch: Pair<Int, Int>?,
        val mpStitch: Pair<Int, Int>?,
        val mmStitch: Pair<Int, Int>?,
        val ppJump: Pair<Int, Int>?,
        val pmJump: Pair<Int, Int>?,
        val mpJump: Pair<Int, Int>?,
        val mmJump: Pair<Int, Int>?,
        val sequinOpcodes: List<Int>,
        val colorChangeOpcodes: List<Int>
    )

    internal data class SolvedOpcodes(
        val moveSpecs: Map<Int, MoveSpec>,
        val sequinOpcodes: Set<Int>,
        val colorChangeOpcodes: Set<Int>,
        val alternationRate: Float,
        val directionMargin: Float,
        val anchorMatchesPlusPlus: Boolean,
        val extractedTable: OpcodeTableExtracted
    )

    internal data class LongCalibration(
        val longOffsetsCalibrated: Boolean,
        val longSubA: Int?,
        val longSubB: Int?,
        val wrapStitchRoleA: Boolean,
        val wrapStitchRoleB: Boolean,
        val hasJumpWrap: Boolean,
        val wrapJumpRoleA: Boolean,
        val wrapJumpRoleB: Boolean
    )

    private class RawEntry(
        val type: StitchType,
        val dxSign: Int = 0,
        val dySign: Int = 0,
        var absDx: Int = 0,
        val xIsLong: Boolean = false,
        var absDy: Int = 0,
        val yIsLong: Boolean = false
    )

    /** Parses `.dhe` bytes and attaches the diagnostic [DecodeReport]. Throws [UnrecognizedDheException] on invalid input. */
    fun parseWithReport(fileName: String, bytes: ByteArray): DheDesign {
        if (bytes.size < DheFormat.MIN_VALID_FILE_BYTES) {
            throw UnrecognizedDheException(
                stage = "Stage A",
                reason = "File is too small to be a valid .dhe file (${bytes.size} bytes; minimum ${DheFormat.MIN_VALID_FILE_BYTES})."
            )
        }
        if (isTajimaDstHeader(bytes)) {
            throw UnrecognizedDheException(
                stage = "Stage A",
                reason = "File appears to have a Tajima .dst header rather than a .dhe container."
            )
        }

        val colorCount = readUInt16LE(bytes, DheFormat.PALETTE_COUNT_OFFSET)
        val headerPalette = extractPalette(bytes, colorCount)

        val streamStart = locateStream(bytes, colorCount)
        val head = readHead(bytes, streamStart)
        val scanned = scanStream(bytes, head)
        val solved = solveOpcodes(scanned)
        val calibration = calibrateLongOffsets(scanned, solved)

        val entries = ArrayList<RawEntry>(scanned.count)
        var recognizedRecords = 0
        var over12_1MmStitchCount = 0
        var stitchRecordCount = 0

        val effectiveSubA = calibration.longSubA ?: 0
        val effectiveSubB = calibration.longSubB ?: 0

        for (i in 0 until scanned.count) {
            val b0 = scanned.opcodes[i]
            val b1 = scanned.b1s[i]
            val b2 = scanned.b2s[i]
            val cby = scanned.curBiasYs[i]
            val cbx = scanned.curBiasXs[i]

            when {
                b0 in solved.colorChangeOpcodes -> {
                    recognizedRecords++
                    entries.add(RawEntry(type = StitchType.COLOR_CHANGE))
                }
                b0 in solved.sequinOpcodes -> {
                    recognizedRecords++
                    entries.add(RawEntry(type = StitchType.SEQUIN))
                }
                else -> {
                    val spec = solved.moveSpecs[b0] ?: continue
                    recognizedRecords++
                    // Bias-pair payload carries zero needle movement while preserving phase transitions.
                    val isNullPayload =
                        (b1 == head.biasY && b2 == head.biasX) ||
                            (b1 == head.biasX && b2 == head.biasY)
                    if (isNullPayload) continue

                    val isRoleAY = cby == head.biasY
                    val isRoleAX = cbx == head.biasX
                    val yIsLong = b1 >= DheFormat.COORD_MODULUS
                    val xIsLong = b2 >= DheFormat.COORD_MODULUS

                    var absDy = if (yIsLong) {
                        if (!calibration.longOffsetsCalibrated) {
                            b1 - DheFormat.COORD_MODULUS
                        } else {
                            b1 - if (isRoleAY) effectiveSubA else effectiveSubB
                        }
                    } else {
                        Math.floorMod(b1 - cby, DheFormat.COORD_MODULUS)
                    }

                    var absDx = if (xIsLong) {
                        if (!calibration.longOffsetsCalibrated) {
                            b2 - DheFormat.COORD_MODULUS
                        } else {
                            b2 - if (isRoleAX) effectiveSubA else effectiveSubB
                        }
                    } else {
                        Math.floorMod(b2 - cbx, DheFormat.COORD_MODULUS)
                    }

                    if (calibration.longOffsetsCalibrated) {
                        if (spec.isJump) {
                            // F9, F13: Jumps encode deltas <= 60 natively as short bytes (< 61); calibrated long bytes
                            // decoding below 55 are mod-49 ceiling wraps (`109 -> 61`), independent of tail run count.
                            if (xIsLong && absDx < DheFormat.MIN_UNWRAPPED_JUMP_DELTA &&
                                absDx + DheFormat.LONG_WRAP_MODULUS <= DheFormat.WRAP_JUMP_UNWRAP_MAX_DELTA
                            ) {
                                absDx += DheFormat.LONG_WRAP_MODULUS
                            }
                            if (yIsLong && absDy < DheFormat.MIN_UNWRAPPED_JUMP_DELTA &&
                                absDy + DheFormat.LONG_WRAP_MODULUS <= DheFormat.WRAP_JUMP_UNWRAP_MAX_DELTA
                            ) {
                                absDy += DheFormat.LONG_WRAP_MODULUS
                            }
                        } else {
                            val wrapX = if (isRoleAX) calibration.wrapStitchRoleA else calibration.wrapStitchRoleB
                            if (xIsLong && wrapX && absDx < DheFormat.COORD_MODULUS &&
                                absDx + DheFormat.LONG_WRAP_MODULUS <= DheFormat.WRAP_STITCH_UNWRAP_MAX_DELTA
                            ) {
                                absDx += DheFormat.LONG_WRAP_MODULUS
                            }
                            val wrapY = if (isRoleAY) calibration.wrapStitchRoleA else calibration.wrapStitchRoleB
                            if (yIsLong && wrapY && absDy < DheFormat.COORD_MODULUS &&
                                absDy + DheFormat.LONG_WRAP_MODULUS <= DheFormat.WRAP_STITCH_UNWRAP_MAX_DELTA
                            ) {
                                absDy += DheFormat.LONG_WRAP_MODULUS
                            }
                        }
                    }

                    entries.add(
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

        val firstStitchIdx = entries.indexOfFirst { it.type == StitchType.STITCH }
        val trimmedEntries = if (firstStitchIdx > 0) entries.subList(firstStitchIdx, entries.size) else entries

        if (calibration.longOffsetsCalibrated) {
            unwrapJumpChainLongDeltas(trimmedEntries, calibration.hasJumpWrap)
        }

        for (entry in trimmedEntries) {
            if (entry.type == StitchType.STITCH) {
                stitchRecordCount++
                if (entry.absDx > DheFormat.WRAP_STITCH_UNWRAP_MAX_DELTA ||
                    entry.absDy > DheFormat.WRAP_STITCH_UNWRAP_MAX_DELTA
                ) {
                    over12_1MmStitchCount++
                }
            }
        }

        val stitches = ArrayList<StitchPoint>(trimmedEntries.size)
        var x = 0f
        var y = 0f
        var normalStitchCount = 0
        var jumpCount = 0
        var specialCount = 0
        var colorChangeCount = 0
        var colorIndex = 0

        for (entry in trimmedEntries) {
            when (entry.type) {
                StitchType.COLOR_CHANGE -> {
                    colorChangeCount++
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
                    specialCount++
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
                    x += (entry.dxSign * entry.absDx) * DheFormat.MM_PER_UNIT
                    y -= (entry.dySign * entry.absDy) * DheFormat.MM_PER_UNIT
                    if (entry.type == StitchType.JUMP) jumpCount++ else normalStitchCount++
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

        val report = verifyAndBuildReport(
            bytes = bytes,
            scanned = scanned,
            solved = solved,
            calibration = calibration,
            recognizedRecords = recognizedRecords,
            over12_1MmStitchCount = over12_1MmStitchCount,
            stitchRecordCount = stitchRecordCount,
            emittedPointCount = stitches.size
        )

        if (report.confidence is DecodeConfidence.Unrecognized) {
            throw UnrecognizedDheException(
                stage = report.confidence.stage,
                reason = report.confidence.reason,
                report = report
            )
        }

        return DheDesign(
            fileName = fileName,
            stitches = stitches,
            palette = headerPalette,
            bounds = computeBounds(stitches),
            normalStitchCount = normalStitchCount,
            jumpCount = jumpCount,
            specialCount = specialCount,
            colorChangeCount = colorChangeCount,
            colorCount = colorCount,
            streamStartOffset = streamStart,
            streamByteLength = (bytes.size - streamStart).coerceAtLeast(0),
            isCoordinateDecoderReady = stitches.isNotEmpty(),
            report = report
        )
    }

    /** Public entry point returning a validated [DheDesign] or throwing [UnrecognizedDheException]. */
    fun parse(fileName: String, bytes: ByteArray): DheDesign = parseWithReport(fileName, bytes)

    /**
     * Stage A: Locate stream start offset (`F3`). Validates `0x0538` first; if head signature fails,
     * scans upward from `max(0x100, 0x1C + 3 * colorCount)` up to `+0x800` bytes without reading the tail.
     */
    internal fun locateStream(bytes: ByteArray, colorCount: Int): Int {
        if (bytes.size < DheFormat.MIN_VALID_FILE_BYTES) {
            throw UnrecognizedDheException("Stage A", "File shorter than minimum .dhe length.")
        }
        val preferred = DheFormat.PREFERRED_STREAM_START
        if (preferred + DheFormat.RECORD_SIZE * 4 <= bytes.size && isHeadSignatureValid(bytes, preferred)) {
            return preferred
        }

        val floor = max(DheFormat.MIN_SCAN_START, DheFormat.PALETTE_START_OFFSET + 3 * colorCount)
        val ceiling = min(bytes.size - DheFormat.RECORD_SIZE * 4, floor + DheFormat.MAX_STREAM_SCAN_BYTES)
        var bestOffset = -1
        var bestScore = -1f

        for (offset in floor..ceiling) {
            if (!isHeadSignatureValid(bytes, offset)) continue
            val b1 = bytes[offset + 1].toInt() and 0xFF
            val b2 = bytes[offset + 2].toInt() and 0xFF
            val score = scoreCandidateStreamStart(bytes, offset, b1, b2)
            if (score > bestScore) {
                bestScore = score
                bestOffset = offset
            }
        }

        if (bestOffset < 0 || bestScore < 0.70f) {
            throw UnrecognizedDheException(
                stage = "Stage A",
                reason = "Could not locate a valid stitch stream header at 0x${preferred.toString(16)} or within scan window."
            )
        }
        return bestOffset
    }

    private fun isHeadSignatureValid(bytes: ByteArray, offset: Int): Boolean {
        if (offset + 2 >= bytes.size) return false
        val b0 = bytes[offset].toInt() and 0xFF
        val b1 = bytes[offset + 1].toInt() and 0xFF
        val b2 = bytes[offset + 2].toInt() and 0xFF
        return b0 >= DheFormat.HEAD_MIN_OPCODE &&
            b1 < DheFormat.COORD_MODULUS &&
            b2 < DheFormat.COORD_MODULUS &&
            b1 != b2
    }

    private fun scoreCandidateStreamStart(bytes: ByteArray, start: Int, biasY: Int, biasX: Int): Float {
        val sampleLimit = min(bytes.size, start + 600 * DheFormat.RECORD_SIZE)
        var records = 0
        var validCoords = 0
        var nearBiasShorts = 0
        var validOpcodes = 0
        var i = start
        while (i + 2 < sampleLimit) {
            val b0 = bytes[i].toInt() and 0xFF
            val b1 = bytes[i + 1].toInt() and 0xFF
            val b2 = bytes[i + 2].toInt() and 0xFF
            i += DheFormat.RECORD_SIZE
            if (b0 == 0 && b1 == 0 && b2 == 0) break
            records++
            if (b0 >= DheFormat.HEAD_MIN_OPCODE) validOpcodes++
            if (b1 <= DheFormat.LONG_WRAP_MAX_BYTE && b2 <= DheFormat.LONG_WRAP_MAX_BYTE) validCoords++
            if ((b1 == biasY || b1 == biasX) && (b2 == biasY || b2 == biasX)) nearBiasShorts++
        }
        if (records < 4) return -1f
        val opShare = validOpcodes.toFloat() / records
        val coordShare = validCoords.toFloat() / records
        val nullBonus = if (nearBiasShorts > 0) 0.05f else 0f
        if (opShare < 0.85f || coordShare < 0.90f) return -1f
        return opShare * 0.5f + coordShare * 0.5f + nullBonus
    }

    /** Stage B: Parse head record `[anchor, biasY, biasX]` at [streamStart] (`F5`, `F8`). */
    internal fun readHead(bytes: ByteArray, streamStart: Int): StreamHead {
        if (!isHeadSignatureValid(bytes, streamStart)) {
            throw UnrecognizedDheException(
                stage = "Stage B",
                reason = "Invalid head record at offset 0x${streamStart.toString(16)}."
            )
        }
        return StreamHead(
            streamStartOffset = streamStart,
            anchorOpcode = bytes[streamStart].toInt() and 0xFF,
            biasY = bytes[streamStart + 1].toInt() and 0xFF,
            biasX = bytes[streamStart + 2].toInt() and 0xFF
        )
    }

    /**
     * Stage C: Decode forward from [StreamHead.streamStartOffset] without consulting the tail beforehand.
     * Stops at `00 00 00` or an `>= 0x60` EOF opcode followed by `>= 6` alternating `[biasY, biasX]` bytes (`F6`).
     */
    internal fun scanStream(bytes: ByteArray, head: StreamHead): ScannedStream {
        val by = head.biasY
        val bx = head.biasX
        val maxRecords = ((bytes.size - head.streamStartOffset) / DheFormat.RECORD_SIZE).coerceAtLeast(0)
        val opcodes = IntArray(maxRecords)
        val b1s = IntArray(maxRecords)
        val b2s = IntArray(maxRecords)
        val curBiasYs = IntArray(maxRecords)
        val curBiasXs = IntArray(maxRecords)

        var count = 0
        var cb = by
        var outsideAlphabetCount = 0
        var hasEndRun = false
        var eofOpcode: Int? = null
        var biasPhaseChecksumPassed: Boolean? = null
        var mismatchedTailBiases: Pair<Int, Int>? = null

        var i = head.streamStartOffset
        while (i + 2 < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val b1 = bytes[i + 1].toInt() and 0xFF
            val b2 = bytes[i + 2].toInt() and 0xFF

            if (b0 == 0 && b1 == 0 && b2 == 0) {
                break
            }
            if (isAlignedAlternatingRun(bytes, i, by, bx, exactMatch = true)) {
                hasEndRun = true
                eofOpcode = b0
                biasPhaseChecksumPassed = (cb == b1)
                break
            }
            if (mismatchedTailBiases == null && isAlignedAlternatingRun(bytes, i, by, bx, exactMatch = false)) {
                // Record mismatched alternating tail (e.g. corrupted head bias byte) and stop before trailer.
                mismatchedTailBiases = b1 to b2
                hasEndRun = false
                eofOpcode = b0
                biasPhaseChecksumPassed = false
                break
            }

            opcodes[count] = b0
            b1s[count] = b1
            b2s[count] = b2
            curBiasYs[count] = cb
            if (b1 < DheFormat.COORD_MODULUS) {
                cb = if (cb == by) bx else by
            }
            curBiasXs[count] = cb
            if (b2 < DheFormat.COORD_MODULUS) {
                cb = if (cb == by) bx else by
            }
            if (b1 > DheFormat.LONG_WRAP_MAX_BYTE || b2 > DheFormat.LONG_WRAP_MAX_BYTE) {
                outsideAlphabetCount++
            }
            count++
            i += DheFormat.RECORD_SIZE
        }

        if (count < 4) {
            throw UnrecognizedDheException(
                stage = "Stage C",
                reason = "Stream yielded only $count records after 0x${head.streamStartOffset.toString(16)}."
            )
        }

        return ScannedStream(
            head = head,
            count = count,
            opcodes = opcodes,
            b1s = b1s,
            b2s = b2s,
            curBiasYs = curBiasYs,
            curBiasXs = curBiasXs,
            outsideAlphabetCount = outsideAlphabetCount,
            hasEndRun = hasEndRun,
            eofOpcode = eofOpcode,
            biasPhaseChecksumPassed = biasPhaseChecksumPassed,
            mismatchedTailBiases = mismatchedTailBiases
        )
    }

    private fun isAlignedAlternatingRun(
        bytes: ByteArray,
        opOffset: Int,
        biasY: Int,
        biasX: Int,
        exactMatch: Boolean
    ): Boolean {
        val op = bytes[opOffset].toInt() and 0xFF
        val minBytes = DheFormat.MIN_END_RUN_PAIRS * 2
        if (op < DheFormat.HEAD_MIN_OPCODE || opOffset + 1 + minBytes > bytes.size) return false
        val p0 = bytes[opOffset + 1].toInt() and 0xFF
        val p1 = bytes[opOffset + 2].toInt() and 0xFF
        if (p0 >= DheFormat.COORD_MODULUS || p1 >= DheFormat.COORD_MODULUS || p0 == p1) return false
        val matchesHead = (p0 == biasY && p1 == biasX) || (p0 == biasX && p1 == biasY)
        if (exactMatch && !matchesHead) return false
        if (!exactMatch && matchesHead) return false
        // Require stronger evidence (8 bytes) before flagging a mismatched-bias run mid-stream.
        val checkBytes = if (exactMatch) minBytes else max(minBytes, 8)
        if (opOffset + 1 + checkBytes > bytes.size) return false
        for (k in 0 until checkBytes) {
            val expected = if (k % 2 == 0) p0 else p1
            if ((bytes[opOffset + 1 + k].toInt() and 0xFF) != expected) return false
        }
        return true
    }

    /**
     * Stage D: Solve special opcodes (color change vs sequin), primary stitch bipartite pairs (`F10`),
     * attached jump pairs (`F11`), and directional signs (`F12`) directly from stream structure.
     */
    internal fun solveOpcodes(scanned: ScannedStream): SolvedOpcodes {
        val n = scanned.count
        val by = scanned.head.biasY
        val bx = scanned.head.biasX
        val anchor = scanned.head.anchorOpcode

        val counts = IntArray(256)
        val biasOnlyCounts = IntArray(256)
        val validCoordCounts = IntArray(256)
        val longHits = IntArray(256)
        val uniquePayloads = Array(256) { HashSet<Int>() }

        for (i in 0 until n) {
            val op = scanned.opcodes[i]
            val b1 = scanned.b1s[i]
            val b2 = scanned.b2s[i]
            counts[op]++
            if ((b1 == by || b1 == bx) && (b2 == by || b2 == bx)) biasOnlyCounts[op]++
            if (b1 <= DheFormat.LONG_WRAP_MAX_BYTE && b2 <= DheFormat.LONG_WRAP_MAX_BYTE) validCoordCounts[op]++
            if (b1 >= DheFormat.COORD_MODULUS || b2 >= DheFormat.COORD_MODULUS) longHits[op]++
            if (uniquePayloads[op].size <= DheFormat.SEQUIN_MAX_UNIQUE_PAYLOADS + 1) {
                uniquePayloads[op].add((b1 shl 8) or b2)
            }
        }

        val rareThreshold = max(DheFormat.COLOR_CHANGE_MIN_RARE_FLOOR, n / DheFormat.COLOR_CHANGE_RARE_DIVISOR)
        val ccOps = HashSet<Int>()
        val seqOps = HashSet<Int>()
        val coordOps = ArrayList<Int>()

        for (op in 0..255) {
            val c = counts[op]
            if (c == 0) continue
            val isRareBiasOnly = op != anchor && biasOnlyCounts[op] == c && c < rareThreshold
            if (isRareBiasOnly) {
                ccOps.add(op)
                continue
            }
            val uCount = uniquePayloads[op].size
            val isRealSequin = longHits[op] == 0 &&
                uCount <= DheFormat.SEQUIN_MAX_UNIQUE_PAYLOADS &&
                uCount * DheFormat.SEQUIN_REPEAT_RATIO < c
            val isSyntheticNullSequin = biasOnlyCounts[op] * 100 >= c * DheFormat.SEQUIN_MIN_NULL_PERCENT
            if (op != anchor && c >= DheFormat.SEQUIN_MIN_COUNT && (isRealSequin || isSyntheticNullSequin)) {
                seqOps.add(op)
                continue
            }
            if (validCoordCounts[op] * 100 >= c * DheFormat.MIN_COORD_OP_VALID_PERCENT) {
                coordOps.add(op)
            }
        }

        if (coordOps.size < 4 || anchor !in coordOps) {
            throw UnrecognizedDheException(
                stage = "Stage D",
                reason = "Too few coordinate opcodes (${coordOps.size}) or unrecognized anchor 0x${anchor.toString(16)}."
            )
        }

        coordOps.sortWith(compareByDescending<Int> { counts[it] }.thenBy { it })

        return if (coordOps.size >= 8) {
            solveStandard8StitchAndJumps(scanned, coordOps, ccOps, seqOps)
        } else {
            solveCompactCoordSet(scanned, counts, coordOps, ccOps, seqOps)
        }
    }

    private fun solveStandard8StitchAndJumps(
        scanned: ScannedStream,
        coordOpsSorted: List<Int>,
        ccOps: Set<Int>,
        seqOps: Set<Int>
    ): SolvedOpcodes {
        val top8 = coordOpsSorted.subList(0, 8)
        val top8Set = top8.toHashSet()
        val top8Index = IntArray(256) { -1 }
        for (idx in 0 until 8) top8Index[top8[idx]] = idx

        // F10: Transition graph on prefix window of top-8 primary stitch opcodes.
        val adj8 = Array(8) { IntArray(8) }
        val prefixLimit = min(scanned.count, DheFormat.ANALYSIS_PREFIX_RECORDS)
        var prevTopIdx = -1
        var totalEdges = 0
        for (i in 0 until prefixLimit) {
            val ti = top8Index[scanned.opcodes[i]]
            if (ti < 0) continue
            if (prevTopIdx >= 0) {
                adj8[prevTopIdx][ti]++
                if (prevTopIdx != ti) adj8[ti][prevTopIdx]++
                totalEdges++
            }
            prevTopIdx = ti
        }

        // Enumerate all C(8,2)=28 `--` pairs and all C(5,2)=10 3+3 bipartitions of remaining 6 opcodes.
        var bestIntra = Int.MAX_VALUE
        var bestTieScore = Int.MIN_VALUE
        var bestMmPair = top8[0] to top8[1]
        var bestMmSelf = 0
        var bestA3 = intArrayOf(top8[2], top8[3], top8[4])
        var bestB3 = intArrayOf(top8[5], top8[6], top8[7])

        val remIndices = IntArray(6)
        for (i in 0 until 8) {
            for (j in i + 1 until 8) {
                var rIdx = 0
                for (k in 0 until 8) {
                    if (k != i && k != j) remIndices[rIdx++] = k
                }
                val a0 = remIndices[0]
                for (p1 in 1 until 6) {
                    for (p2 in p1 + 1 until 6) {
                        val bIdx = IntArray(3)
                        var bi = 0
                        for (q in 1 until 6) {
                            if (q != p1 && q != p2) bIdx[bi++] = remIndices[q]
                        }
                        val aIdx = intArrayOf(a0, remIndices[p1], remIndices[p2])

                        var intra = 0
                        for (x in 0 until 3) {
                            for (y in x until 3) {
                                intra += adj8[aIdx[x]][aIdx[y]]
                                intra += adj8[bIdx[x]][bIdx[y]]
                            }
                        }
                        var cross = 0
                        for (x in 0 until 3) {
                            for (y in 0 until 3) {
                                cross += adj8[aIdx[x]][bIdx[y]]
                            }
                        }
                        // Reward `mm` self-loops so the `--` pair wins tie-breaks cleanly on F10 streams.
                        val mmSelf = adj8[i][i] + adj8[j][j]
                        val tie = cross + adj8[i][j] + mmSelf * 4
                        if (intra < bestIntra || (intra == bestIntra && tie > bestTieScore)) {
                            bestIntra = intra
                            bestTieScore = tie
                            bestMmPair = top8[i] to top8[j]
                            bestMmSelf = mmSelf
                            bestA3 = intArrayOf(top8[aIdx[0]], top8[aIdx[1]], top8[aIdx[2]])
                            bestB3 = intArrayOf(top8[bIdx[0]], top8[bIdx[1]], top8[bIdx[2]])
                        }
                    }
                }
            }
        }

        val alternationRate = if (totalEdges > 0) {
            (1f - bestIntra.toFloat() / totalEdges).coerceIn(0f, 1f)
        } else 0f

        // Pair remaining coordinate opcodes (jumps) by mutual alternation strength (`adjAll`).
        val remOps = coordOpsSorted.filter { it !in top8Set }
        val coordSet = coordOpsSorted.toHashSet()
        val adjAll = Array(256) { IntArray(256) }
        var prevCoord = -1
        for (i in 0 until scanned.count) {
            val op = scanned.opcodes[i]
            if (op !in coordSet) continue
            if (prevCoord >= 0) {
                adjAll[prevCoord][op]++
                if (prevCoord != op) adjAll[op][prevCoord]++
            }
            prevCoord = op
        }

        val jumpPairs = optimalJumpPairs(remOps, adjAll)
        val anchor = scanned.head.anchorOpcode

        // Pre-extract non-null records once for fast 36-combination bounding-area evaluation (F12).
        val by = scanned.head.biasY
        val bx = scanned.head.biasX
        var sampleCount = 0
        val sampleOps = IntArray(scanned.count)
        val sampleDxMag = IntArray(scanned.count)
        val sampleDyMag = IntArray(scanned.count)
        for (i in 0 until scanned.count) {
            val op = scanned.opcodes[i]
            if (op !in coordSet) continue
            val b1 = scanned.b1s[i]
            val b2 = scanned.b2s[i]
            if ((b1 == by && b2 == bx) || (b1 == bx && b2 == by)) continue
            sampleOps[sampleCount] = op
            sampleDyMag[sampleCount] = if (b1 < DheFormat.COORD_MODULUS) {
                Math.floorMod(b1 - scanned.curBiasYs[i], DheFormat.COORD_MODULUS)
            } else 65
            sampleDxMag[sampleCount] = if (b2 < DheFormat.COORD_MODULUS) {
                Math.floorMod(b2 - scanned.curBiasXs[i], DheFormat.COORD_MODULUS)
            } else 65
            sampleCount++
        }

        data class AreaCandidate(
            val area: Long,
            val opToClass: IntArray,
            val classSigns: Array<Pair<Int, Int>>,
            val jumpSet: Set<Int>,
            val anchorIsPlusPlus: Boolean,
            val stitchPairs: Array<Pair<Int, Int>>,
            val jumpPairsByClass: Array<Pair<Int, Int>?>
        )

        val jumpSet = remOps.toHashSet()
        // When F10 self-loops are absent (`bestMmSelf == 0`), also allow `bestMmPair` to rotate across the 3 non-pp signs or even be unconstrained if `bestMmSelf == 0`.
        val signPerms: List<Array<Pair<Int, Int>>> = if (bestMmSelf > 0 || bestIntra > 0) {
            listOf(
                arrayOf(1 to 1, 1 to -1, -1 to 1, -1 to -1),
                arrayOf(1 to 1, -1 to 1, 1 to -1, -1 to -1)
            )
        } else {
            listOf(
                arrayOf(1 to 1, 1 to -1, -1 to 1, -1 to -1),
                arrayOf(1 to 1, -1 to 1, 1 to -1, -1 to -1),
                arrayOf(1 to 1, -1 to -1, -1 to 1, 1 to -1),
                arrayOf(1 to 1, -1 to 1, -1 to -1, 1 to -1),
                arrayOf(1 to 1, 1 to -1, -1 to -1, -1 to 1),
                arrayOf(1 to 1, -1 to -1, 1 to -1, -1 to 1)
            )
        }

        fun buildCandidates(allowSplitJumps: Boolean): ArrayList<AreaCandidate> {
            val list = ArrayList<AreaCandidate>(72)
            for (ai in 0 until 3) {
                val aPp = bestA3[ai]
                val ra = IntArray(2)
                var ri = 0
                for (k in 0 until 3) if (k != ai) ra[ri++] = bestA3[k]

                for (bi in 0 until 3) {
                    val bPp = bestB3[bi]
                    val rb = IntArray(2)
                    var rbi = 0
                    for (k in 0 until 3) if (k != bi) rb[rbi++] = bestB3[k]

                    val pp = aPp to bPp
                    val matchings = arrayOf(
                        (ra[0] to rb[0]) to (ra[1] to rb[1]),
                        (ra[0] to rb[1]) to (ra[1] to rb[0])
                    )
                    for ((p1, p2) in matchings) {
                        val classes = arrayOf(pp, p1, p2, bestMmPair)
                        for (signs in signPerms) {

                            val opToClass = IntArray(256) { -1 }
                            for (ci in 0 until 4) {
                                opToClass[classes[ci].first] = ci
                                opToClass[classes[ci].second] = ci
                            }

                            // Attach jump pairs using F11 (`op - 1` into stitch classes, bijective fallback via `adjAll`).
                            val jpAssigned = IntArray(jumpPairs.size) { -1 }
                            val usedClasses = BooleanArray(4)
                            var splitJumpCount = 0
                            for (ji in jumpPairs.indices) {
                                val (u, v) = jumpPairs[ji]
                                val hitU = if (u > 0) opToClass[u - 1] else -1
                                val hitV = if (v > 0) opToClass[v - 1] else -1
                                if (hitU >= 0 && hitV >= 0 && hitU != hitV) splitJumpCount++
                                val chosen = when {
                                    hitU >= 0 && (hitV < 0 || hitU == hitV) && !usedClasses[hitU] -> hitU
                                    hitV >= 0 && hitU < 0 && !usedClasses[hitV] -> hitV
                                    hitU >= 0 && !usedClasses[hitU] -> hitU
                                    hitV >= 0 && !usedClasses[hitV] -> hitV
                                    else -> -1
                                }
                                if (chosen >= 0) {
                                    jpAssigned[ji] = chosen
                                    usedClasses[chosen] = true
                                }
                            }
                            if (splitJumpCount > 0 && !allowSplitJumps) continue
                            for (ji in jumpPairs.indices) {
                                if (jpAssigned[ji] >= 0) continue
                                val (u, v) = jumpPairs[ji]
                                var bestCi = -1
                                var bestAdj = -1
                                for (ci in 0 until 4) {
                                    if (usedClasses[ci]) continue
                                    val cAdj = adjAll[u][classes[ci].first] + adjAll[u][classes[ci].second] +
                                        adjAll[v][classes[ci].first] + adjAll[v][classes[ci].second]
                                    if (cAdj > bestAdj) {
                                        bestAdj = cAdj
                                        bestCi = ci
                                    }
                                }
                                if (bestCi >= 0) {
                                    jpAssigned[ji] = bestCi
                                    usedClasses[bestCi] = true
                                }
                            }
                            val jumpPairsByClass = Array<Pair<Int, Int>?>(4) { null }
                            for (ji in jumpPairs.indices) {
                                val (u, v) = jumpPairs[ji]
                                val hitU = if (u > 0) opToClass[u - 1] else -1
                                val hitV = if (v > 0) opToClass[v - 1] else -1
                                if (allowSplitJumps && hitU >= 0 && hitV >= 0 && hitU != hitV) {
                                    opToClass[u] = hitU
                                    opToClass[v] = hitV
                                } else {
                                    val ci = jpAssigned[ji]
                                    if (ci >= 0) {
                                        opToClass[u] = ci
                                        opToClass[v] = ci
                                        jumpPairsByClass[ci] = jumpPairs[ji]
                                    }
                                }
                            }
                            // Attach any unpaired jump op (e.g. anchor-only or single-mate `--` jump) via F11 (`op - 1`)
                            for (op in remOps) {
                                if (opToClass[op] >= 0) continue
                                val hit = if (op > 0) opToClass[op - 1] else -1
                                if (hit >= 0) {
                                    opToClass[op] = hit
                                }
                            }

                            var x = 0L
                            var y = 0L
                            var minX = 0L
                            var maxX = 0L
                            var minY = 0L
                            var maxY = 0L
                            for (idx in 0 until sampleCount) {
                                val ci = opToClass[sampleOps[idx]]
                                if (ci < 0) continue
                                val s = signs[ci]
                                x += sampleDxMag[idx] * s.first
                                y += sampleDyMag[idx] * s.second
                                if (x < minX) minX = x
                                if (x > maxX) maxX = x
                                if (y < minY) minY = y
                                if (y > maxY) maxY = y
                            }
                            val area = (maxX - minX) * (maxY - minY)
                            list.add(
                                AreaCandidate(
                                    area = area,
                                    opToClass = opToClass,
                                    classSigns = signs,
                                    jumpSet = jumpSet,
                                    anchorIsPlusPlus = opToClass[anchor] == 0,
                                    stitchPairs = classes,
                                    jumpPairsByClass = jumpPairsByClass
                                )
                            )
                        }
                    }
                }
            }
            return list
        }

        val candidates = buildCandidates(allowSplitJumps = false).let {
            if (it.isNotEmpty()) it else buildCandidates(allowSplitJumps = true)
        }

        // F12: Anchor pins (++); compare anchor-pinned min-area against unconstrained global min to detect mutated anchors.
        val pinned = candidates.filter { it.anchorIsPlusPlus }.sortedBy { it.area }
        val globalSorted = candidates.sortedBy { it.area }
        val globalBest = globalSorted[0]
        val anchorConflictWithGlobal = pinned.isEmpty() ||
            (!globalBest.anchorIsPlusPlus && globalBest.area > 0L && globalBest.area * 115L < pinned[0].area * 100L)

        val (winner, runnerUpArea, anchorMatchesPlusPlus) = if (anchorConflictWithGlobal) {
            Triple(globalBest, globalSorted.getOrNull(1)?.area ?: globalBest.area, false)
        } else {
            val w = pinned[0]
            Triple(w, pinned.getOrNull(1)?.area ?: w.area, true)
        }
        val margin = if (winner.area > 0L) runnerUpArea.toFloat() / winner.area.toFloat() else 1f

        val moveSpecs = HashMap<Int, MoveSpec>(coordOpsSorted.size)
        for (op in coordOpsSorted) {
            val ci = winner.opToClass[op]
            if (ci >= 0) {
                val (sx, sy) = winner.classSigns[ci]
                moveSpecs[op] = MoveSpec(isJump = op in winner.jumpSet, dxSign = sx, dySign = sy)
            }
        }

        // Orient jump pairs in bipartite halves (++) / (+-) / (-+) by minimizing intra-half transitions with F11 tie-break.
        val nonMmIndices = (0 until 4).filter { winner.classSigns[it] != (-1 to -1) }
        val nonMmJumpIndices = nonMmIndices.filter { winner.jumpPairsByClass[it] != null }
        val stitchHalfA = nonMmIndices.map { winner.stitchPairs[it].first }
        val stitchHalfB = nonMmIndices.map { winner.stitchPairs[it].second }

        var bestJumpMask = 0
        var bestJumpIntra = Int.MAX_VALUE
        var bestJumpF11 = -1
        val maskLimit = 1 shl nonMmJumpIndices.size
        for (mask in 0 until maskLimit) {
            val halfA = ArrayList<Int>(stitchHalfA.size + nonMmJumpIndices.size)
            val halfB = ArrayList<Int>(stitchHalfB.size + nonMmJumpIndices.size)
            halfA.addAll(stitchHalfA)
            halfB.addAll(stitchHalfB)
            var f11Score = 0
            for (bit in nonMmJumpIndices.indices) {
                val ci = nonMmJumpIndices[bit]
                val jp = winner.jumpPairsByClass[ci]!!
                val flip = ((mask ushr bit) and 1) != 0
                val jA = if (flip) jp.second else jp.first
                val jB = if (flip) jp.first else jp.second
                halfA.add(jA)
                halfB.add(jB)
                if (jA - 1 == winner.stitchPairs[ci].first) f11Score++
                if (jB - 1 == winner.stitchPairs[ci].second) f11Score++
            }
            var intra = 0
            for (a in halfA.indices) {
                for (b in a until halfA.size) {
                    intra += adjAll[halfA[a]][halfA[b]]
                }
            }
            for (a in halfB.indices) {
                for (b in a until halfB.size) {
                    intra += adjAll[halfB[a]][halfB[b]]
                }
            }
            if (intra < bestJumpIntra || (intra == bestJumpIntra && f11Score > bestJumpF11)) {
                bestJumpIntra = intra
                bestJumpF11 = f11Score
                bestJumpMask = mask
            }
        }

        val orientedJumpsByClass = arrayOfNulls<Pair<Int, Int>>(4)
        for (ci in 0 until 4) {
            val rawJp = winner.jumpPairsByClass[ci] ?: continue
            val nonMmBit = nonMmJumpIndices.indexOf(ci)
            orientedJumpsByClass[ci] = if (nonMmBit >= 0) {
                val flip = ((bestJumpMask ushr nonMmBit) and 1) != 0
                if (flip) rawJp.second to rawJp.first else rawJp
            } else {
                // `--` class: orient by F11 if applicable, else keep order
                if (rawJp.second - 1 == winner.stitchPairs[ci].first || rawJp.first - 1 == winner.stitchPairs[ci].second) {
                    rawJp.second to rawJp.first
                } else {
                    rawJp
                }
            }
        }

        fun findClassForSign(sx: Int, sy: Int): Int =
            (0 until 4).firstOrNull { winner.classSigns[it].first == sx && winner.classSigns[it].second == sy } ?: -1

        val ciPp = findClassForSign(1, 1)
        val ciPm = findClassForSign(1, -1)
        val ciMp = findClassForSign(-1, 1)
        val ciMm = findClassForSign(-1, -1)

        val (seqOrder, ccOrder) = collectSpecialOpcodeOrder(scanned, seqOps, ccOps)

        return SolvedOpcodes(
            moveSpecs = moveSpecs,
            sequinOpcodes = seqOps,
            colorChangeOpcodes = ccOps,
            alternationRate = alternationRate,
            directionMargin = margin,
            anchorMatchesPlusPlus = anchorMatchesPlusPlus,
            extractedTable = OpcodeTableExtracted(
                ppStitch = if (ciPp >= 0) winner.stitchPairs[ciPp] else null,
                pmStitch = if (ciPm >= 0) winner.stitchPairs[ciPm] else null,
                mpStitch = if (ciMp >= 0) winner.stitchPairs[ciMp] else null,
                mmStitch = if (ciMm >= 0) winner.stitchPairs[ciMm] else null,
                ppJump = if (ciPp >= 0) orientedJumpsByClass[ciPp] else null,
                pmJump = if (ciPm >= 0) orientedJumpsByClass[ciPm] else null,
                mpJump = if (ciMp >= 0) orientedJumpsByClass[ciMp] else null,
                mmJump = if (ciMm >= 0) orientedJumpsByClass[ciMm] else null,
                sequinOpcodes = seqOrder,
                colorChangeOpcodes = ccOrder
            )
        )
    }

    private fun collectSpecialOpcodeOrder(
        scanned: ScannedStream,
        seqOps: Set<Int>,
        ccOps: Set<Int>
    ): Pair<List<Int>, List<Int>> {
        val seqOrder = LinkedHashSet<Int>()
        val ccOrder = LinkedHashSet<Int>()
        for (i in 0 until scanned.count) {
            val op = scanned.opcodes[i]
            if (op in seqOps) seqOrder.add(op)
            if (op in ccOps) ccOrder.add(op)
        }
        return seqOrder.toList() to ccOrder.toList()
    }

    /** Fallback opcode assignment for minimal motifs (`4..7` coord opcodes, e.g. T1-only streams). */
    private fun solveCompactCoordSet(
        scanned: ScannedStream,
        counts: IntArray,
        coordOpsSorted: List<Int>,
        ccOps: Set<Int>,
        seqOps: Set<Int>
    ): SolvedOpcodes {
        val anchor = scanned.head.anchorOpcode
        val coordSet = coordOpsSorted.toHashSet()
        // Treat frequent coordinate ops (up to 4) as stitches, rare `+1` or high-long ones as jumps.
        val jumpOps = HashSet<Int>()
        val stitchOps = ArrayList<Int>()
        for (op in coordOpsSorted) {
            val hasMinus1 = (op - 1) in coordSet && counts[op] * 3 < counts[op - 1]
            if (hasMinus1 || (stitchOps.size >= 4 && counts[op] * 4 < counts[stitchOps[0]])) {
                jumpOps.add(op)
            } else {
                stitchOps.add(op)
            }
        }
        val primary = stitchOps.take(4)
        if (primary.isEmpty()) {
            throw UnrecognizedDheException("Stage D", "No stitch opcodes discovered.")
        }

        val by = scanned.head.biasY
        val bx = scanned.head.biasX
        val signChoices = listOf(1 to 1, 1 to -1, -1 to 1, -1 to -1)

        // Find permutations of primary classes; pin anchor's stitch if present.
        val anchorPrimary = if (anchor in jumpOps && (anchor - 1) in primary) anchor - 1 else anchor
        val perms = ArrayList<List<Pair<Int, Int>>>()
        fun permute(idx: Int, used: BooleanArray, cur: MutableList<Pair<Int, Int>>) {
            if (idx == primary.size) {
                perms.add(cur.toList())
                return
            }
            for (sIdx in signChoices.indices) {
                if (used[sIdx]) continue
                if (primary[idx] == anchorPrimary && signChoices[sIdx] != (1 to 1)) continue
                used[sIdx] = true
                cur.add(signChoices[sIdx])
                permute(idx + 1, used, cur)
                cur.removeAt(cur.lastIndex)
                used[sIdx] = false
            }
        }
        permute(0, BooleanArray(4), ArrayList())
        if (perms.isEmpty()) {
            // Re-run unpinned if anchor was detached
            fun permuteAll(idx: Int, used: BooleanArray, cur: MutableList<Pair<Int, Int>>) {
                if (idx == primary.size) {
                    perms.add(cur.toList()); return
                }
                for (sIdx in signChoices.indices) {
                    if (used[sIdx]) continue
                    used[sIdx] = true; cur.add(signChoices[sIdx])
                    permuteAll(idx + 1, used, cur)
                    cur.removeAt(cur.lastIndex); used[sIdx] = false
                }
            }
            permuteAll(0, BooleanArray(4), ArrayList())
        }

        var bestArea = Long.MAX_VALUE
        var secondArea = Long.MAX_VALUE
        var bestSpecs: Map<Int, MoveSpec> = emptyMap()

        for (perm in perms) {
            val map = HashMap<Int, MoveSpec>()
            for (i in primary.indices) {
                val (sx, sy) = perm[i]
                map[primary[i]] = MoveSpec(isJump = false, dxSign = sx, dySign = sy)
            }
            for (j in jumpOps) {
                val target = if ((j - 1) in map) map[j - 1]!! else {
                    val nearest = primary.minByOrNull { abs(it - j) }!!
                    map[nearest]!!
                }
                map[j] = MoveSpec(isJump = true, dxSign = target.dxSign, dySign = target.dySign)
            }
            var x = 0L; var y = 0L; var minX = 0L; var maxX = 0L; var minY = 0L; var maxY = 0L
            for (i in 0 until min(scanned.count, DheFormat.ANALYSIS_PREFIX_RECORDS)) {
                val op = scanned.opcodes[i]
                val sp = map[op] ?: continue
                val b1 = scanned.b1s[i]; val b2 = scanned.b2s[i]
                if ((b1 == by && b2 == bx) || (b1 == bx && b2 == by)) continue
                val dx = if (b2 < DheFormat.COORD_MODULUS) Math.floorMod(b2 - scanned.curBiasXs[i], DheFormat.COORD_MODULUS) else 65
                val dy = if (b1 < DheFormat.COORD_MODULUS) Math.floorMod(b1 - scanned.curBiasYs[i], DheFormat.COORD_MODULUS) else 65
                x += dx * sp.dxSign; y += dy * sp.dySign
                minX = min(minX, x); maxX = max(maxX, x)
                minY = min(minY, y); maxY = max(maxY, y)
            }
            val area = (maxX - minX) * (maxY - minY)
            if (area < bestArea) {
                secondArea = bestArea; bestArea = area; bestSpecs = map
            } else if (area < secondArea) {
                secondArea = area
            }
        }

        val margin = if (bestArea > 0L) secondArea.toFloat() / bestArea.toFloat() else 1f
        val anchSpec = bestSpecs[anchor]
        val (seqOrder, ccOrder) = collectSpecialOpcodeOrder(scanned, seqOps, ccOps)
        fun compactPair(isJump: Boolean, sx: Int, sy: Int): Pair<Int, Int>? {
            val matches = bestSpecs.entries
                .filter { it.value.isJump == isJump && it.value.dxSign == sx && it.value.dySign == sy }
                .map { it.key }
                .sorted()
            return if (matches.isEmpty()) null else matches.first() to matches.last()
        }
        return SolvedOpcodes(
            moveSpecs = bestSpecs,
            sequinOpcodes = seqOps,
            colorChangeOpcodes = ccOps,
            alternationRate = 1f,
            directionMargin = margin,
            anchorMatchesPlusPlus = anchSpec != null && anchSpec.dxSign == 1 && anchSpec.dySign == 1,
            extractedTable = OpcodeTableExtracted(
                ppStitch = compactPair(false, 1, 1),
                pmStitch = compactPair(false, 1, -1),
                mpStitch = compactPair(false, -1, 1),
                mmStitch = compactPair(false, -1, -1),
                ppJump = compactPair(true, 1, 1),
                pmJump = compactPair(true, 1, -1),
                mpJump = compactPair(true, -1, 1),
                mmJump = compactPair(true, -1, -1),
                sequinOpcodes = seqOrder,
                colorChangeOpcodes = ccOrder
            )
        )
    }

    private fun optimalJumpPairs(remOps: List<Int>, adjAll: Array<IntArray>): List<Pair<Int, Int>> {
        if (remOps.size <= 1) return emptyList()
        if (remOps.size > 10) {
            // Greedy fallback if more than 10 residual coord opcodes exist
            val used = BooleanArray(remOps.size)
            val result = ArrayList<Pair<Int, Int>>()
            for (i in remOps.indices) {
                if (used[i]) continue
                var bestJ = -1; var bestScore = -1
                for (j in i + 1 until remOps.size) {
                    if (used[j]) continue
                    if (adjAll[remOps[i]][remOps[j]] > bestScore) {
                        bestScore = adjAll[remOps[i]][remOps[j]]; bestJ = j
                    }
                }
                if (bestJ >= 0) {
                    used[i] = true; used[bestJ] = true
                    result.add(remOps[i] to remOps[bestJ])
                }
            }
            return result
        }

        fun solve(ops: List<Int>): Pair<Int, List<Pair<Int, Int>>> {
            if (ops.size < 2) return 0 to emptyList()
            val first = ops[0]
            var bestScore = -1
            var bestList: List<Pair<Int, Int>> = emptyList()
            if (ops.size % 2 == 1) {
                // Odd count: allow leaving `first` unpaired so it does not steal a real mate pair.
                val (skipScore, skipList) = solve(ops.subList(1, ops.size))
                bestScore = skipScore
                bestList = skipList
            }
            for (idx in 1 until ops.size) {
                val mate = ops[idx]
                val rest = ArrayList<Int>(ops.size - 2)
                for (k in 1 until ops.size) if (k != idx) rest.add(ops[k])
                val (subScore, subList) = solve(rest)
                val total = subScore + adjAll[first][mate]
                if (total > bestScore) {
                    bestScore = total
                    bestList = listOf(first to mate) + subList
                }
            }
            return bestScore to bestList
        }
        return solve(remOps).second
    }

    /**
     * Stage E: Search valid mod-49 long subtraction offsets `(subA, subB)` (`F8`, `F9`, `F13`)
     * using consecutive same-sign jump pairs, short-long crossovers, and ceiling wrap detection.
     */
    internal fun calibrateLongOffsets(scanned: ScannedStream, solved: SolvedOpcodes): LongCalibration {
        val by = scanned.head.biasY
        val bx = scanned.head.biasX
        val diffVotes = IntArray(DheFormat.LONG_WRAP_MODULUS) // indexed by canonical + half
        var hasDiffVote = false
        val roleAJumps = IntArray(256)
        val roleBJumps = IntArray(256)
        val roleAStitches = IntArray(256)
        val roleBStitches = IntArray(256)
        var totalJumpLongs = 0

        data class MixedCrossover(val roleIsA: Boolean, val longByte: Int, val shortDelta: Int)
        val mixed = ArrayList<MixedCrossover>()

        var prevJump = false
        var prevSx = 0; var prevSy = 0
        var prevB1 = 0; var prevB2 = 0
        var prevCby = 0; var prevCbx = 0

        for (i in 0 until scanned.count) {
            val op = scanned.opcodes[i]
            val spec = solved.moveSpecs[op]
            val b1 = scanned.b1s[i]
            val b2 = scanned.b2s[i]
            val isNullPayload = (b1 == by && b2 == bx) || (b1 == bx && b2 == by)
            if (spec == null || isNullPayload) {
                prevJump = false
                continue
            }
            val cby = scanned.curBiasYs[i]
            val cbx = scanned.curBiasXs[i]
            val rAY = cby == by
            val rAX = cbx == bx

            if (spec.isJump) {
                if (b1 >= DheFormat.COORD_MODULUS) {
                    totalJumpLongs++
                    if (rAY) roleAJumps[b1]++ else roleBJumps[b1]++
                }
                if (b2 >= DheFormat.COORD_MODULUS) {
                    totalJumpLongs++
                    if (rAX) roleAJumps[b2]++ else roleBJumps[b2]++
                }
                if (prevJump) {
                    val prevRAY = prevCby == by
                    val prevRAX = prevCbx == bx
                    if (spec.dySign == prevSy) {
                        val l1 = b1 >= DheFormat.COORD_MODULUS
                        val pl1 = prevB1 >= DheFormat.COORD_MODULUS
                        if (l1 && pl1 && rAY != prevRAY) {
                            val rawDiff = if (prevRAY) prevB1 - b1 else b1 - prevB1
                            diffVotes[canonicalDiff(rawDiff) + DheFormat.LONG_WRAP_MODULUS / 2]++
                            hasDiffVote = true
                        } else if (l1 != pl1) {
                            if (l1) {
                                val sd = Math.floorMod(prevB1 - prevCby, DheFormat.COORD_MODULUS)
                                if (sd >= 58) mixed.add(MixedCrossover(rAY, b1, sd))
                            } else {
                                val sd = Math.floorMod(b1 - cby, DheFormat.COORD_MODULUS)
                                if (sd >= 58) mixed.add(MixedCrossover(prevRAY, prevB1, sd))
                            }
                        }
                    }
                    if (spec.dxSign == prevSx) {
                        val l2 = b2 >= DheFormat.COORD_MODULUS
                        val pl2 = prevB2 >= DheFormat.COORD_MODULUS
                        if (l2 && pl2 && rAX != prevRAX) {
                            val rawDiff = if (prevRAX) prevB2 - b2 else b2 - prevB2
                            diffVotes[canonicalDiff(rawDiff) + DheFormat.LONG_WRAP_MODULUS / 2]++
                            hasDiffVote = true
                        } else if (l2 != pl2) {
                            if (l2) {
                                val sd = Math.floorMod(prevB2 - prevCbx, DheFormat.COORD_MODULUS)
                                if (sd >= 58) mixed.add(MixedCrossover(rAX, b2, sd))
                            } else {
                                val sd = Math.floorMod(b2 - cbx, DheFormat.COORD_MODULUS)
                                if (sd >= 58) mixed.add(MixedCrossover(prevRAX, prevB2, sd))
                            }
                        }
                    }
                }
                prevJump = true
                prevSx = spec.dxSign; prevSy = spec.dySign
                prevB1 = b1; prevB2 = b2; prevCby = cby; prevCbx = cbx
            } else {
                prevJump = false
                if (b1 >= DheFormat.COORD_MODULUS) {
                    if (rAY) roleAStitches[b1]++ else roleBStitches[b1]++
                }
                if (b2 >= DheFormat.COORD_MODULUS) {
                    if (rAX) roleAStitches[b2]++ else roleBStitches[b2]++
                }
            }
        }

        if (totalJumpLongs == 0) {
            return LongCalibration(
                longOffsetsCalibrated = false,
                longSubA = null,
                longSubB = null,
                wrapStitchRoleA = false,
                wrapStitchRoleB = false,
                hasJumpWrap = false,
                wrapJumpRoleA = false,
                wrapJumpRoleB = false
            )
        }

        val half = DheFormat.LONG_WRAP_MODULUS / 2
        var bestDiffIdx = half
        var bestDiffVotes = -1
        if (hasDiffVote) {
            for (k in diffVotes.indices) {
                if (diffVotes[k] > bestDiffVotes) {
                    bestDiffVotes = diffVotes[k]
                    bestDiffIdx = k
                }
            }
        }
        val subDiff = bestDiffIdx - half

        val fjA = hasFullWrapJumpCeiling(roleAJumps)
        val fjB = hasFullWrapJumpCeiling(roleBJumps)

        val subA: Int
        val subB: Int
        if (mixed.isNotEmpty()) {
            val votesA = IntArray(DheFormat.LONG_WRAP_MODULUS)
            for (mc in mixed) {
                val subRole = Math.floorMod(mc.longByte - (mc.shortDelta + 1), DheFormat.LONG_WRAP_MODULUS)
                val sa = if (mc.roleIsA) subRole else Math.floorMod(subRole + subDiff, DheFormat.LONG_WRAP_MODULUS)
                votesA[sa]++
            }
            var bestSa = 0
            var bestVotes = -1
            for (sa in votesA.indices) {
                if (votesA[sa] > bestVotes) {
                    bestVotes = votesA[sa]
                    bestSa = sa
                }
            }
            subA = bestSa
            subB = Math.floorMod(subA - subDiff, DheFormat.LONG_WRAP_MODULUS)
        } else {
            val maxDenseA = findMaxDenseClusterByte(roleAJumps)
            val maxDenseB = findMaxDenseClusterByte(roleBJumps)
            when {
                fjA && !fjB -> {
                    val wb = findMaxDenseClusterByte(roleAJumps, DheFormat.COORD_MODULUS, DheFormat.JUMP_WRAP_LO_END_BYTE)
                        ?: DheFormat.LONG_WRAP_MAX_BYTE
                    subA = Math.floorMod(wb + DheFormat.LONG_WRAP_MODULUS - DheFormat.JUMP_CLUSTER_DEFAULT_MAX_DELTA, DheFormat.LONG_WRAP_MODULUS)
                    subB = Math.floorMod(subA - subDiff, DheFormat.LONG_WRAP_MODULUS)
                }
                fjB && !fjA -> {
                    val wb = findMaxDenseClusterByte(roleBJumps, DheFormat.COORD_MODULUS, DheFormat.JUMP_WRAP_LO_END_BYTE)
                        ?: DheFormat.LONG_WRAP_MAX_BYTE
                    subB = Math.floorMod(wb + DheFormat.LONG_WRAP_MODULUS - DheFormat.JUMP_CLUSTER_DEFAULT_MAX_DELTA, DheFormat.LONG_WRAP_MODULUS)
                    subA = Math.floorMod(subB + subDiff, DheFormat.LONG_WRAP_MODULUS)
                }
                fjA && fjB -> {
                    if (subDiff < 0) {
                        val wb = findMaxDenseClusterByte(roleBJumps, DheFormat.COORD_MODULUS, DheFormat.JUMP_WRAP_LO_END_BYTE)
                            ?: DheFormat.LONG_WRAP_MAX_BYTE
                        subB = Math.floorMod(wb + DheFormat.LONG_WRAP_MODULUS - DheFormat.JUMP_CLUSTER_DEFAULT_MAX_DELTA, DheFormat.LONG_WRAP_MODULUS)
                        subA = Math.floorMod(subB + subDiff, DheFormat.LONG_WRAP_MODULUS)
                    } else {
                        val wb = findMaxDenseClusterByte(roleAJumps, DheFormat.COORD_MODULUS, DheFormat.JUMP_WRAP_LO_END_BYTE)
                            ?: DheFormat.LONG_WRAP_MAX_BYTE
                        subA = Math.floorMod(wb + DheFormat.LONG_WRAP_MODULUS - DheFormat.JUMP_CLUSTER_DEFAULT_MAX_DELTA, DheFormat.LONG_WRAP_MODULUS)
                        subB = Math.floorMod(subA - subDiff, DheFormat.LONG_WRAP_MODULUS)
                    }
                }
                maxDenseA != null && (subDiff >= 0 || maxDenseB == null) -> {
                    subA = Math.floorMod(maxDenseA - DheFormat.JUMP_CLUSTER_DEFAULT_MAX_DELTA, DheFormat.LONG_WRAP_MODULUS)
                    subB = Math.floorMod(subA - subDiff, DheFormat.LONG_WRAP_MODULUS)
                }
                maxDenseB != null -> {
                    subB = Math.floorMod(maxDenseB - DheFormat.JUMP_CLUSTER_DEFAULT_MAX_DELTA, DheFormat.LONG_WRAP_MODULUS)
                    subA = Math.floorMod(subB + subDiff, DheFormat.LONG_WRAP_MODULUS)
                }
                else -> {
                    // Fallback range fit inside [56..101] when jump bytes fall outside typical 75..109 cluster
                    subA = findBestRangeFitOffset(roleAJumps) ?: 0
                    subB = Math.floorMod(subA - subDiff, DheFormat.LONG_WRAP_MODULUS)
                }
            }
        }

        val hasJumpWrap = hasJumpCeilingWrap(roleAJumps) || hasJumpCeilingWrap(roleBJumps)
        return LongCalibration(
            longOffsetsCalibrated = true,
            longSubA = subA,
            longSubB = subB,
            wrapStitchRoleA = hasWrappedStitchBand(roleAStitches),
            wrapStitchRoleB = hasWrappedStitchBand(roleBStitches),
            hasJumpWrap = hasJumpWrap,
            wrapJumpRoleA = fjA,
            wrapJumpRoleB = fjB
        )
    }

    private fun findBestRangeFitOffset(hist: IntArray): Int? {
        var bestSub: Int? = null
        var bestScore = Int.MIN_VALUE
        for (sub in 0 until DheFormat.LONG_WRAP_MODULUS) {
            var score = 0
            for (b in DheFormat.COORD_MODULUS..DheFormat.LONG_WRAP_MAX_BYTE) {
                val c = hist[b]
                if (c == 0) continue
                val d = b - sub
                if (d in DheFormat.MIN_UNWRAPPED_JUMP_DELTA..DheFormat.WRAP_JUMP_UNWRAP_MAX_DELTA) score += c
                else score -= c * 5
            }
            if (score > bestScore) {
                bestScore = score
                bestSub = sub
            }
        }
        return bestSub
    }

    private fun canonicalDiff(rawDiff: Int): Int {
        val half = DheFormat.LONG_WRAP_MODULUS / 2
        return Math.floorMod(rawDiff + half, DheFormat.LONG_WRAP_MODULUS) - half
    }

    private fun findMaxDenseClusterByte(
        histogram: IntArray,
        minByte: Int = DheFormat.JUMP_CLUSTER_MIN_BYTE,
        maxByte: Int = DheFormat.LONG_WRAP_MAX_BYTE
    ): Int? {
        for (minCount in intArrayOf(5, 2, 1)) {
            for (b in maxByte downTo minByte) {
                if (histogram[b] >= minCount) return b
            }
        }
        return null
    }

    private fun hasWrappedStitchBand(hist: IntArray): Boolean {
        val tot = sumHistogram(hist, DheFormat.COORD_MODULUS, 255)
        if (tot < 10) return false
        val wallHi = sumHistogram(hist, DheFormat.STITCH_WRAP_HI_START_BYTE, DheFormat.LONG_WRAP_MAX_BYTE)
        val wallLo = sumHistogram(hist, DheFormat.COORD_MODULUS, DheFormat.STITCH_WRAP_LO_END_BYTE)
        return wallHi * 8 >= tot && wallLo * 8 >= tot
    }

    private fun hasJumpCeilingWrap(hist: IntArray): Boolean {
        val hiCount = sumHistogram(hist, DheFormat.LONG_WRAP_MAX_BYTE - 1, DheFormat.LONG_WRAP_MAX_BYTE)
        val loCount = sumHistogram(hist, DheFormat.COORD_MODULUS, DheFormat.JUMP_WRAP_LO_END_BYTE - 2)
        return hiCount >= 5 && loCount >= 5
    }

    private fun hasFullWrapJumpCeiling(hist: IntArray): Boolean {
        val loCount = sumHistogram(hist, DheFormat.COORD_MODULUS, DheFormat.JUMP_WRAP_LO_END_BYTE)
        val hiCount = sumHistogram(hist, DheFormat.JUMP_CLUSTER_MIN_BYTE, DheFormat.LONG_WRAP_MAX_BYTE)
        return loCount > hiCount &&
            sumHistogram(hist, DheFormat.STITCH_WRAP_HI_START_BYTE, DheFormat.LONG_WRAP_MAX_BYTE) >= 5 &&
            findMaxDenseClusterByte(hist, DheFormat.COORD_MODULUS, DheFormat.JUMP_WRAP_LO_END_BYTE) != null
    }

    private fun sumHistogram(hist: IntArray, from: Int, toInclusive: Int): Int {
        var total = 0
        for (b in from..toInclusive) total += hist[b]
        return total
    }

    private fun unwrapJumpChainLongDeltas(entries: List<RawEntry>, hasJumpWrap: Boolean) {
        if (entries.size < 2) return
        val minChainDelta = if (hasJumpWrap) DheFormat.COORD_MODULUS else DheFormat.JUMP_CHAIN_MIN_DELTA
        val maxUnwrapped = if (hasJumpWrap) DheFormat.WRAP_JUMP_UNWRAP_MAX_DELTA else DheFormat.LONG_WRAP_MAX_BYTE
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

            if (entry.xIsLong && entry.absDx + DheFormat.LONG_WRAP_MODULUS <= maxUnwrapped) {
                val prevMatches = prevIsJump && origDxSign[idx - 1] == entry.dxSign && origDx[idx - 1] >= minChainDelta
                val nextMatches = isJump && idx + 1 < entries.size && origIsJump[idx + 1] &&
                    origDxSign[idx + 1] == entry.dxSign && origDx[idx + 1] >= minChainDelta
                if ((prevMatches || nextMatches) && (isJump || entry.absDx + DheFormat.LONG_WRAP_MODULUS <= DheFormat.TRAILING_STITCH_UNWRAP_MAX_DELTA)) {
                    entry.absDx += DheFormat.LONG_WRAP_MODULUS
                }
            }

            if (entry.yIsLong && entry.absDy + DheFormat.LONG_WRAP_MODULUS <= maxUnwrapped) {
                val prevMatches = prevIsJump && origDySign[idx - 1] == entry.dySign && origDy[idx - 1] >= minChainDelta
                val nextMatches = isJump && idx + 1 < entries.size && origIsJump[idx + 1] &&
                    origDySign[idx + 1] == entry.dySign && origDy[idx + 1] >= minChainDelta
                if ((prevMatches || nextMatches) && (isJump || entry.absDy + DheFormat.LONG_WRAP_MODULUS <= DheFormat.TRAILING_STITCH_UNWRAP_MAX_DELTA)) {
                    entry.absDy += DheFormat.LONG_WRAP_MODULUS
                }
            }
        }
    }

    /** Stage F: Evaluate verification checks against [DheFormat] thresholds and assign [DecodeConfidence]. */
    internal fun verifyAndBuildReport(
        bytes: ByteArray,
        scanned: ScannedStream,
        solved: SolvedOpcodes,
        calibration: LongCalibration,
        recognizedRecords: Int,
        over12_1MmStitchCount: Int,
        stitchRecordCount: Int,
        emittedPointCount: Int
    ): DecodeReport {
        val totalRecords = scanned.count
        val recognizedShare = if (totalRecords > 0) recognizedRecords.toFloat() / totalRecords else 0f
        val outsideAlphabetShare = if (totalRecords > 0) scanned.outsideAlphabetCount.toFloat() / totalRecords else 1f
        val over12_1Share = if (stitchRecordCount > 0) over12_1MmStitchCount.toFloat() / stitchRecordCount else 0f

        val fatalReason = when {
            emittedPointCount == 0 || totalRecords < 4 ->
                "No stitch geometry decoded ($totalRecords stream records)"
            outsideAlphabetShare > DheFormat.MAX_UNRECOGNIZED_OUTSIDE_ALPHABET_SHARE ->
                "Coordinate bytes outside 0..109 (${"%.1f".format(outsideAlphabetShare * 100f)}%) exceed limit"
            recognizedShare < DheFormat.MIN_UNRECOGNIZED_RECOGNIZED_SHARE ->
                "Recognized opcode coverage (${"%.1f".format(recognizedShare * 100f)}%) is too low"
            solved.alternationRate < DheFormat.MIN_UNRECOGNIZED_ALTERNATION_RATE ->
                "Stitch alternation rate (${"%.3f".format(solved.alternationRate)}) indicates invalid opcode structure"
            else -> null
        }

        val confidence: DecodeConfidence = if (fatalReason != null) {
            DecodeConfidence.Unrecognized(stage = "Stage F", reason = fatalReason)
        } else {
            val reasons = ArrayList<String>()
            if (scanned.mismatchedTailBiases != null) {
                val (ty, tx) = scanned.mismatchedTailBiases
                reasons.add("Head biases (${scanned.head.biasY}, ${scanned.head.biasX}) disagree with stream end run ($ty, $tx)")
            } else if (scanned.biasPhaseChecksumPassed == false) {
                reasons.add("End-run bias phase checksum mismatch at EOF")
            }
            if (!solved.anchorMatchesPlusPlus) {
                reasons.add("Head anchor opcode 0x${scanned.head.anchorOpcode.toString(16).uppercase()} disagrees with minimum-area (++) quadrant")
            }
            if (recognizedRecords < totalRecords) {
                val unknownCount = totalRecords - recognizedRecords
                reasons.add("Unrecognized opcodes in stream ($unknownCount / $totalRecords records)")
            }
            if (outsideAlphabetShare > DheFormat.MAX_VERIFIED_OUTSIDE_ALPHABET_SHARE) {
                reasons.add("Coordinates outside 0..109 (${"%.2f".format(outsideAlphabetShare * 100f)}%)")
            }
            if (over12_1Share > DheFormat.MAX_VERIFIED_OVER_12_1_MM_SHARE) {
                reasons.add("Normal stitches exceed 12.1 mm (${"%.2f".format(over12_1Share * 100f)}%)")
            }
            if (solved.alternationRate < DheFormat.MIN_VERIFIED_ALTERNATION_RATE) {
                reasons.add("Low stitch-pair alternation (${"%.3f".format(solved.alternationRate)})")
            }
            if (solved.directionMargin < DheFormat.MIN_VERIFIED_DIRECTION_MARGIN) {
                reasons.add("Low direction-sign margin (${"%.2f".format(solved.directionMargin)}x)")
            }
            if (!calibration.longOffsetsCalibrated) {
                reasons.add("Long jump offsets could not be calibrated (no multi-byte jump baseline)")
            }

            if (reasons.isEmpty()) DecodeConfidence.Verified else DecodeConfidence.LowConfidence(reasons)
        }

        val colorCount = readUInt16LE(bytes, DheFormat.PALETTE_COUNT_OFFSET)
        val paletteRgb = extractPaletteRgbInts(bytes, colorCount)

        return DecodeReport(
            streamStartOffset = scanned.head.streamStartOffset,
            hasEndRun = scanned.hasEndRun,
            biasPhaseChecksumPassed = scanned.biasPhaseChecksumPassed,
            alternationRate = solved.alternationRate,
            coordsOutsideAlphabetShare = outsideAlphabetShare,
            longStitchesOver12_1MmShare = over12_1Share,
            directionMargin = solved.directionMargin,
            longOffsetsCalibrated = calibration.longOffsetsCalibrated,
            longSubA = calibration.longSubA,
            longSubB = calibration.longSubB,
            recordsDecoded = recognizedRecords,
            totalRecords = totalRecords,
            confidence = confidence,
            extractedProfile = ExtractedDheProfile(
                biasY = scanned.head.biasY,
                biasX = scanned.head.biasX,
                anchorOpcode = scanned.head.anchorOpcode,
                eofOpcode = scanned.eofOpcode,
                ppStitch = solved.extractedTable.ppStitch,
                pmStitch = solved.extractedTable.pmStitch,
                mpStitch = solved.extractedTable.mpStitch,
                mmStitch = solved.extractedTable.mmStitch,
                ppJump = solved.extractedTable.ppJump,
                pmJump = solved.extractedTable.pmJump,
                mpJump = solved.extractedTable.mpJump,
                mmJump = solved.extractedTable.mmJump,
                sequinOpcodes = solved.extractedTable.sequinOpcodes,
                colorChangeOpcodes = solved.extractedTable.colorChangeOpcodes,
                longSubA = calibration.longSubA,
                longSubB = calibration.longSubB,
                headerTemplate = bytes.copyOfRange(0, scanned.head.streamStartOffset),
                headerPaletteRgb = paletteRgb
            )
        )
    }

    private fun extractPaletteRgbInts(bytes: ByteArray, colorCount: Int): IntArray {
        val maxEntriesInFile = ((bytes.size - DheFormat.PALETTE_START_OFFSET) / 3).coerceAtLeast(0)
        val entryCount = min(colorCount, maxEntriesInFile)
        return IntArray(entryCount) { index ->
            val offset = DheFormat.PALETTE_START_OFFSET + index * 3
            val r = bytes[offset].toInt() and 0xFF
            val g = bytes[offset + 1].toInt() and 0xFF
            val b = bytes[offset + 2].toInt() and 0xFF
            (r shl 16) or (g shl 8) or b
        }
    }

    /** Formats up to 96 bytes starting at `0x538` (or offset 0 if smaller) as lowercase hex without attaching the full design. */
    fun formatDiagnosticHeadHex(bytes: ByteArray, offset: Int = DheFormat.PREFERRED_STREAM_START): String {
        if (bytes.isEmpty()) return ""
        val start = if (offset in bytes.indices) offset else 0
        val end = min(bytes.size, start + DheFormat.DIAGNOSTIC_HEAD_HEX_BYTES)
        val sb = StringBuilder((end - start) * 3)
        for (i in start until end) {
            if (i > start) sb.append(' ')
            sb.append("%02x".format(bytes[i].toInt() and 0xFF))
        }
        return sb.toString()
    }

    private fun isTajimaDstHeader(bytes: ByteArray): Boolean {
        if (bytes.size < 512) return false
        return bytes[0] == 'L'.code.toByte() && bytes[1] == 'A'.code.toByte() && bytes[2] == ':'.code.toByte()
    }

    private fun resolveColor(headerPalette: List<Color>, colorIndex: Int): Color {
        if (headerPalette.isEmpty()) {
            return DheFormat.FALLBACK_COLORS[colorIndex % DheFormat.FALLBACK_COLORS.size]
        }
        return if (colorIndex < headerPalette.size) {
            headerPalette[colorIndex]
        } else {
            DheFormat.FALLBACK_COLORS[(colorIndex - headerPalette.size) % DheFormat.FALLBACK_COLORS.size]
        }
    }

    private fun readUInt16LE(bytes: ByteArray, offset: Int): Int {
        val lo = bytes[offset].toInt() and 0xFF
        val hi = bytes[offset + 1].toInt() and 0xFF
        return lo or (hi shl 8)
    }

    private fun extractPalette(bytes: ByteArray, colorCount: Int): List<Color> {
        val maxEntriesInFile = ((bytes.size - DheFormat.PALETTE_START_OFFSET) / 3).coerceAtLeast(0)
        val entryCount = min(colorCount, maxEntriesInFile)
        return List(entryCount) { index ->
            val offset = DheFormat.PALETTE_START_OFFSET + index * 3
            val r = bytes[offset].toInt() and 0xFF
            val g = bytes[offset + 1].toInt() and 0xFF
            val b = bytes[offset + 2].toInt() and 0xFF
            Color(red = r, green = g, blue = b)
        }
    }

    private fun computeBounds(stitches: List<StitchPoint>): DesignBounds {
        if (stitches.isEmpty()) return DesignBounds(0f, 0f, 0f, 0f)
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (pt in stitches) {
            if (pt.x < minX) minX = pt.x
            if (pt.x > maxX) maxX = pt.x
            if (pt.y < minY) minY = pt.y
            if (pt.y > maxY) maxY = pt.y
        }
        return DesignBounds(minX, maxX, minY, maxY)
    }
}
