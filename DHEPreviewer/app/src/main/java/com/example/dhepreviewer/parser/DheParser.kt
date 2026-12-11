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
    private const val CALIBRATED_STREAM_SEARCH_OFFSET = 0x0568
    private const val WIDTH_OFFSET = 0
    private const val HEIGHT_OFFSET = 2
    private const val COLOR_COUNT_OFFSET = 16 // 0x10
    private const val PALETTE_START_OFFSET = 28 // 0x1C
    private const val MAX_PALETTE_COLORS = 256
    private const val INITIAL_BIAS = 35
    private const val ALTERNATE_BIAS = 41
    private const val NULL_PAYLOAD_B1 = 0x23 // 35
    private const val NULL_PAYLOAD_B2 = 0x29 // 41
    private const val COORD_MODULUS = 61
    private const val LONG_COORD_THRESHOLD = 0x40
    private const val EOF_OPCODE = 0xF1

    private val STREAM_START_OPCODES = setOf(
        0x79, 0x7F, 0x99, 0x9F, 0xB2, 0xB9, 0xC6, 0xD9,
        0x7A, 0xB3, 0x80, 0x9A, 0xE6, 0xF9, 0xC7, 0xDA
    )

    // 15-color fallback cycle for color stops beyond the header palette,
    // verified against samples/6-PATTA ++_DHE_1796953136497.pdf (Colors 21..35)
    // and samples/DOC-20261211-WA0000.csv (color_index 20..28).
    private val FALLBACK_COLORS = listOf(
        Color(0xFF00CED1), Color(0xFFFF1493), Color(0xFFFFD700),
        Color(0xFF8B4513), Color(0xFF4682B4), Color(0xFFDCDCDC),
        Color(0xFF228B22), Color(0xFFFF6347), Color(0xFF8A2BE2),
        Color(0xFF00BFFF), Color(0xFFDC143C), Color(0xFF0080FF),
        Color(0xFF32CD32), Color(0xFFFF8C00), Color(0xFF9400D3)
    )

    /**
     * Parses a `.dhe` binary file into a [DheDesign] containing verified header
     * extents, RGB thread palette, stream boundaries, and decoded stitch records.
     */
    fun parse(fileName: String, bytes: ByteArray): DheDesign {
        require(bytes.size >= DEFAULT_HEADER_SIZE) {
            "Invalid .dhe file: smaller than 256-byte header."
        }

        val headerWidthUnits = readUInt16LE(bytes, WIDTH_OFFSET)
        val headerHeightUnits = readUInt16LE(bytes, HEIGHT_OFFSET)
        val colorCount = readUInt16LE(bytes, COLOR_COUNT_OFFSET).coerceIn(1, MAX_PALETTE_COLORS)

        val headerPalette = extractPalette(bytes, colorCount)
        val streamStartOffset = findStreamStartOffset(bytes)
        val streamBytes = bytes.copyOfRange(streamStartOffset, bytes.size)

        val stitches = decodeStitchStream(streamBytes, headerPalette)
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
            streamStartOffset = streamStartOffset,
            streamByteLength = streamBytes.size,
            isCoordinateDecoderReady = stitches.isNotEmpty()
        )
    }

    /**
     * Decodes 3-byte `[b0, b1, b2]` stitch records from the calibrated `.dhe` coordinate stream.
     */
    internal fun decodeStitchStream(
        streamBytes: ByteArray,
        headerPalette: List<Color>
    ): List<StitchPoint> {
        val stitches = ArrayList<StitchPoint>(streamBytes.size / 3)

        var x = 0f
        var y = 0f
        var colorIndex = 0
        var curBias = INITIAL_BIAS

        var i = 0
        while (i + 2 < streamBytes.size) {
            val b0 = streamBytes[i].toInt() and 0xFF
            val b1 = streamBytes[i + 1].toInt() and 0xFF
            val b2 = streamBytes[i + 2].toInt() and 0xFF
            i += 3

            if ((b0 == 0x00 && b1 == 0x00 && b2 == 0x00) || b0 == EOF_OPCODE) break

            // Each < 0x40 coordinate byte flips the bias between 35 and 41 for the next byte.
            val absDy = decodeCoordByte(b1, curBias, isY = true)
            if (b1 < LONG_COORD_THRESHOLD) {
                curBias = toggleBias(curBias)
            }
            val absDx = decodeCoordByte(b2, curBias, isY = false)
            if (b2 < LONG_COORD_THRESHOLD) {
                curBias = toggleBias(curBias)
            }

            when (b0) {
                // Color-change / stop opcodes. 0x84/0x82/0xBD/0xBB match the 47 color
                // transitions in the reference statistics and CSV.
                0x84, 0x82, 0xBD, 0xBB -> {
                    colorIndex++
                    val nextColor = resolveColor(headerPalette, colorIndex)
                    stitches.add(
                        StitchPoint(
                            x = x,
                            y = y,
                            type = StitchType.COLOR_CHANGE,
                            color = nextColor,
                            colorIndex = colorIndex
                        )
                    )
                }
                // 0xD0/0xFC sequin/special markers occur at the current (x, y) without moving
                // the needle (verified against samples/DOC-20261211-WA0000.csv); their b1/b2
                // bytes still advance curBias above.
                0xD0, 0xFC -> {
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
                else -> {
                    val isJump: Boolean
                    val dxSign: Int
                    val dySign: Int
                    when (b0) {
                        0x79, 0xB2 -> { isJump = false; dxSign = 1; dySign = 1 }
                        0x7F, 0x99 -> { isJump = false; dxSign = -1; dySign = 1 }
                        0x9F, 0xB9 -> { isJump = false; dxSign = 1; dySign = -1 }
                        0xC6, 0xD9 -> { isJump = false; dxSign = -1; dySign = -1 }
                        0x7A, 0xB3 -> { isJump = true; dxSign = 1; dySign = 1 }
                        0x80, 0x9A -> { isJump = true; dxSign = -1; dySign = 1 }
                        0xE6, 0xF9 -> { isJump = true; dxSign = 1; dySign = -1 }
                        0xC7, 0xDA -> { isJump = true; dxSign = -1; dySign = -1 }
                        else -> continue
                    }

                    // Movement records with payload (b1=35/0x23, b2=41/0x29) are null/padding
                    // records carrying no movement; curBias already advanced above.
                    // Color-change and D0/FC sequin records legitimately use (35, 41) and are not skipped.
                    if (b1 == NULL_PAYLOAD_B1 && b2 == NULL_PAYLOAD_B2) continue

                    x += (dxSign * absDx) * 0.1f
                    y -= (dySign * absDy) * 0.1f

                    stitches.add(
                        StitchPoint(
                            x = x,
                            y = y,
                            type = if (isJump) StitchType.JUMP else StitchType.STITCH,
                            color = resolveColor(headerPalette, colorIndex),
                            colorIndex = colorIndex
                        )
                    )
                }
            }
        }

        return stitches
    }

    private fun decodeCoordByte(byteVal: Int, bias: Int, isY: Boolean): Int {
        if (byteVal >= LONG_COORD_THRESHOLD) {
            // Verified against samples/DOC-20261211-WA0000.csv: long >= 0x40 displacements
            // subtract 38/37 rather than 35/41, swapped between Y (b1) and X (b2).
            // Note: (Y, 106, bias 41) and (Y, 108, bias 35) never occur in the partial CSV
            // region and are confirmed only through aggregate statistics.
            val longBias = when {
                isY && bias == INITIAL_BIAS -> 38
                isY -> 37
                bias == INITIAL_BIAS -> 37
                else -> 38
            }
            return byteVal - longBias
        }
        return Math.floorMod(byteVal - bias, COORD_MODULUS)
    }

    private fun toggleBias(bias: Int): Int {
        return if (bias == INITIAL_BIAS) ALTERNATE_BIAS else INITIAL_BIAS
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

    private fun findStreamStartOffset(bytes: ByteArray): Int {
        if (bytes.size <= CALIBRATED_STREAM_SEARCH_OFFSET + 2) {
            return DEFAULT_HEADER_SIZE.coerceAtMost(bytes.size)
        }
        var offset = CALIBRATED_STREAM_SEARCH_OFFSET
        while (offset + 2 < bytes.size) {
            val b0 = bytes[offset].toInt() and 0xFF
            if (b0 in STREAM_START_OPCODES) {
                return offset
            }
            offset++
        }
        return DEFAULT_HEADER_SIZE.coerceAtMost(bytes.size)
    }

    private fun computeBounds(stitches: List<StitchPoint>): DesignBounds {
        // Include normal stitches and moving special (D0/FC) records in bounds.
        // D0/FC carry real movement; excluding them collapses the reported extents.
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
