package com.example.dhepreviewer.parser

import com.example.dhepreviewer.model.DheDesign
import com.example.dhepreviewer.model.StitchType
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Converts a parsed [DheDesign] into a Tajima `.dst` binary byte array.
 */
object DstExporter {
    private const val HEADER_SIZE = 512
    private const val MAX_STEP_UNITS = 121 // 12.1 mm in 0.1 mm Tajima units

    fun export(design: DheDesign): ByteArray {
        val body = ByteArrayOutputStream(design.stitches.size * 3 + 3)

        var curX = 0
        var curY = 0
        var minX = 0
        var maxX = 0
        var minY = 0
        var maxY = 0

        var recordCount = 0
        var colorChangeCount = 0

        fun updateBounds(x: Int, y: Int) {
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }

        fun writeStep(dx: Int, dy: Int, isJump: Boolean) {
            val encoded = encodeTajimaRecord(dx, dy, isJump)
            body.write(encoded)
            recordCount++
        }

        for (stitch in design.stitches) {
            when (stitch.type) {
                StitchType.COLOR_CHANGE -> {
                    body.write(0x00)
                    body.write(0x00)
                    body.write(0xC3)
                    recordCount++
                    colorChangeCount++
                }
                StitchType.SEQUIN -> Unit
                StitchType.STITCH, StitchType.JUMP -> {
                    // DheParser stores screen Y-down (y -= dy); Tajima .dst uses Y-up.
                    val targetX = (stitch.x * 10f).roundToInt()
                    val targetY = (-stitch.y * 10f).roundToInt()

                    var remX = targetX - curX
                    var remY = targetY - curY

                    while (abs(remX) > MAX_STEP_UNITS || abs(remY) > MAX_STEP_UNITS) {
                        val stepX = remX.coerceIn(-MAX_STEP_UNITS, MAX_STEP_UNITS)
                        val stepY = remY.coerceIn(-MAX_STEP_UNITS, MAX_STEP_UNITS)
                        writeStep(stepX, stepY, isJump = true)
                        curX += stepX
                        curY += stepY
                        updateBounds(curX, curY)
                        remX -= stepX
                        remY -= stepY
                    }

                    writeStep(remX, remY, isJump = (stitch.type == StitchType.JUMP))
                    curX += remX
                    curY += remY
                    updateBounds(curX, curY)
                }
            }
        }

        // Standard Tajima .dst end-of-file record
        body.write(0x00)
        body.write(0x00)
        body.write(0xF3)

        val header = buildHeader(
            fileName = design.fileName,
            recordCount = recordCount,
            colorChangeCount = colorChangeCount,
            posX = max(0, maxX),
            negX = max(0, -minX),
            posY = max(0, maxY),
            negY = max(0, -minY)
        )

        val bodyBytes = body.toByteArray()
        return ByteArray(HEADER_SIZE + bodyBytes.size).apply {
            header.copyInto(this, destinationOffset = 0)
            bodyBytes.copyInto(this, destinationOffset = HEADER_SIZE)
        }
    }

    private fun buildHeader(
        fileName: String,
        recordCount: Int,
        colorChangeCount: Int,
        posX: Int,
        negX: Int,
        posY: Int,
        negY: Int
    ): ByteArray {
        val baseName = fileName
            .substringBeforeLast('.')
            .map { ch -> if (ch.code in 0x20..0x7E) ch else '_' }
            .joinToString("")
            .take(16)
            .padEnd(16, ' ')

        val headerText = buildString {
            append("LA:").append(baseName).append('\r')
            append(String.format(Locale.US, "ST:%7d\r", recordCount))
            append(String.format(Locale.US, "CO:%3d\r", colorChangeCount))
            append(String.format(Locale.US, "+X:%5d\r", posX))
            append(String.format(Locale.US, "-X:%5d\r", negX))
            append(String.format(Locale.US, "+Y:%5d\r", posY))
            append(String.format(Locale.US, "-Y:%5d\r", negY))
            append("AX:+    0\r")
            append("AY:+    0\r")
            append("MX:+    0\r")
            append("MY:+    0\r")
            append("PD:******\r")
            append('\u001A')
        }

        val headerBytes = ByteArray(HEADER_SIZE) { 0x20 }
        val ascii = headerText.toByteArray(StandardCharsets.US_ASCII)
        ascii.copyInto(headerBytes, destinationOffset = 0, endIndex = minOf(ascii.size, HEADER_SIZE))
        return headerBytes
    }

    private fun encodeTajimaRecord(dxInput: Int, dyInput: Int, isJump: Boolean): ByteArray {
        var x = dxInput
        var y = dyInput
        var b0 = 0
        var b1 = 0
        var b2 = 0x03 or if (isJump) 0x80 else 0x00

        if (x >= 41) {
            b2 = b2 or 0x04
            x -= 81
        } else if (x <= -41) {
            b2 = b2 or 0x08
            x += 81
        }
        if (x >= 14) {
            b1 = b1 or 0x04
            x -= 27
        } else if (x <= -14) {
            b1 = b1 or 0x08
            x += 27
        }
        if (x >= 5) {
            b0 = b0 or 0x04
            x -= 9
        } else if (x <= -5) {
            b0 = b0 or 0x08
            x += 9
        }
        if (x >= 2) {
            b1 = b1 or 0x01
            x -= 3
        } else if (x <= -2) {
            b1 = b1 or 0x02
            x += 3
        }
        if (x == 1) {
            b0 = b0 or 0x01
        } else if (x == -1) {
            b0 = b0 or 0x02
        }

        if (y >= 41) {
            b2 = b2 or 0x20
            y -= 81
        } else if (y <= -41) {
            b2 = b2 or 0x10
            y += 81
        }
        if (y >= 14) {
            b1 = b1 or 0x20
            y -= 27
        } else if (y <= -14) {
            b1 = b1 or 0x10
            y += 27
        }
        if (y >= 5) {
            b0 = b0 or 0x20
            y -= 9
        } else if (y <= -5) {
            b0 = b0 or 0x10
            y += 9
        }
        if (y >= 2) {
            b1 = b1 or 0x80
            y -= 3
        } else if (y <= -2) {
            b1 = b1 or 0x40
            y += 3
        }
        if (y == 1) {
            b0 = b0 or 0x80
        } else if (y == -1) {
            b0 = b0 or 0x40
        }

        return byteArrayOf(b0.toByte(), b1.toByte(), b2.toByte())
    }
}
