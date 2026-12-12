package com.example.dhepreviewer.parser

import androidx.compose.ui.graphics.Color
import com.example.dhepreviewer.model.StitchType
import java.io.File
import kotlin.math.hypot
import kotlin.math.max
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DheParserTest {

    private fun findSampleFile(relativePath: String): File? = listOf(
        File("../../samples/$relativePath"),
        File("../samples/$relativePath"),
        File("samples/$relativePath")
    ).firstOrNull { it.isFile }

    private fun createHeader(
        widthUnits: Int,
        heightUnits: Int,
        colors: List<Color>,
        padByte: Byte = 0x20
    ): ByteArray {
        val header = ByteArray(0x100) { padByte }
        header[0] = (widthUnits and 0xFF).toByte()
        header[1] = ((widthUnits ushr 8) and 0xFF).toByte()
        header[2] = (heightUnits and 0xFF).toByte()
        header[3] = ((heightUnits ushr 8) and 0xFF).toByte()

        header[16] = (colors.size and 0xFF).toByte()
        header[17] = ((colors.size ushr 8) and 0xFF).toByte()

        colors.forEachIndexed { idx, color ->
            val offset = 28 + idx * 3
            header[offset] = (color.red * 255f + 0.5f).toInt().toByte()
            header[offset + 1] = (color.green * 255f + 0.5f).toInt().toByte()
            header[offset + 2] = (color.blue * 255f + 0.5f).toInt().toByte()
        }
        return header
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects file smaller than 256-byte header`() {
        DheParser.parse("short.dhe", ByteArray(100))
    }

    @Test
    fun `decodes quadrants, modular wrap, color change fallback, and bounds on small file`() {
        val black = Color(0x00, 0x00, 0x00)
        val white = Color(0xFF, 0xFF, 0xFF)
        val header = createHeader(widthUnits = 100, heightUnits = 200, colors = listOf(black, white))

        // Smaller than 0x0538 -> falls back to stream start 0x0100 with default (35, 41) biases.
        val records = byteArrayOf(
            // 0x79 (+dx, +dy): b1=45 (absDy=10 -> y-=1.0), b2=46 (absDx=5 -> x+=0.5)
            0x79, 45, 46,
            // 0x99 (-dx, +dy): b1=30 (absDy=56 -> y-=5.6), b2=41 (absDx=0 -> x+=0)
            0x99.toByte(), 30, 41,
            // 0x84 color change #1 -> white (index 1, no coordinate change)
            0x84.toByte(), 35, 41,
            // 0x84 color change #2 -> fallback color index 2 (exceeds 2-color header)
            0x84.toByte(), 35, 41,
            // 0x9F (+dx, -dy): b1=40 (absDy=5 -> y-=-0.5), b2=51 (absDx=10 -> x+=1.0)
            0x9F.toByte(), 40, 51,
            // 0xC6 (-dx, -dy): b1=45 (absDy=10 -> y-=-1.0), b2=46 (absDx=5 -> x-=0.5)
            0xC6.toByte(), 45, 46,
            // EOF 0x00 padding
            0x00, 0x00, 0x00,
            // Trailing data after EOF must be ignored
            0x79, 50, 50
        )

        val design = DheParser.parseWithLegacyFallback("test.dhe", header + records)

        assertEquals(100, design.headerWidthUnits)
        assertEquals(200, design.headerHeightUnits)
        assertEquals(2, design.colorCount)
        assertEquals(listOf(black, white), design.palette)
        assertEquals(0x0100, design.streamStartOffset)
        assertTrue(design.isCoordinateDecoderReady)
        assertEquals(4, design.normalStitchCount)
        assertEquals(6, design.stitches.size)

        assertEquals(0.5f, design.stitches[0].x, 0.001f)
        assertEquals(-1.0f, design.stitches[0].y, 0.001f)
        assertEquals(black, design.stitches[0].color)

        assertEquals(0.5f, design.stitches[1].x, 0.001f)
        assertEquals(-6.6f, design.stitches[1].y, 0.001f)

        assertEquals(StitchType.COLOR_CHANGE, design.stitches[2].type)
        assertEquals(1, design.stitches[2].colorIndex)
        assertEquals(white, design.stitches[2].color)

        assertEquals(StitchType.COLOR_CHANGE, design.stitches[3].type)
        assertEquals(2, design.stitches[3].colorIndex)

        assertEquals(1.5f, design.stitches[4].x, 0.001f)
        assertEquals(-6.1f, design.stitches[4].y, 0.001f)

        assertEquals(1.0f, design.stitches[5].x, 0.001f)
        assertEquals(-5.1f, design.stitches[5].y, 0.001f)

        assertEquals(0.5f, design.bounds.minX, 0.001f)
        assertEquals(1.5f, design.bounds.maxX, 0.001f)
        assertEquals(-6.6f, design.bounds.minY, 0.001f)
        assertEquals(-1.0f, design.bounds.maxY, 0.001f)
    }

    @Test
    fun `skips filler region and locates first valid opcode at or after 0x0568`() {
        val header = createHeader(widthUnits = 50, heightUnits = 50, colors = listOf(Color.Red))
        val preFiller = ByteArray(0x0568 - 0x0100) { 0x08 }
        val positioning = byteArrayOf(0x01, 0x02, 0x03) // not valid opcodes -> skipped until 0xB2
        val stitch = byteArrayOf(0xB2.toByte(), 36, 42) // dx=+1, dy=+1 -> x=0.1, y=-0.1
        val eof = byteArrayOf(0x00, 0x00, 0x00)

        val design = DheParser.parseWithLegacyFallback("offset.dhe", header + preFiller + positioning + stitch + eof)

        assertEquals(0x0568 + 3, design.streamStartOffset)
        assertEquals(1, design.normalStitchCount)
        assertEquals(0.1f, design.stitches[0].x, 0.001f)
        assertEquals(-0.1f, design.stitches[0].y, 0.001f)
    }

    @Test
    fun `parses real sample 6-PATTA header, 20-color palette, and stitch stream when available`() {
        val sampleFile = findSampleFile("6-PATTA ++/6-PATTA ++.DHE")
            ?: findSampleFile("6-PATTA ++.DHE")
            ?: return

        val design = DheParser.parse(sampleFile.name, sampleFile.readBytes())

        assertEquals(2562, design.headerWidthUnits)
        assertEquals(7070, design.headerHeightUnits)
        assertEquals(20, design.colorCount)
        assertEquals(20, design.palette.size)
        assertEquals(Color(0x00, 0x99, 0x00), design.palette[0])
        assertEquals(Color(0xFF, 0xFF, 0xFF), design.palette[12])
        assertEquals(Color(0x00, 0x00, 0x00), design.palette[13])
        assertEquals(Color(0x7E, 0x7E, 0xFF), design.palette[19])
        assertEquals(0x0568, design.streamStartOffset)
        assertTrue(design.isCoordinateDecoderReady)
        assertEquals(228306, design.normalStitchCount)
        assertEquals(1217, design.jumpCount)
        assertEquals(10992, design.specialCount)
        val colorChanges = design.stitches.filter { it.type == StitchType.COLOR_CHANGE }
        assertEquals(47, colorChanges.size)
        val nonSequin = design.stitches.filter { it.type != StitchType.SEQUIN }
        assertEquals(229571, nonSequin.size + 1)
        assertEquals(414.2f, design.bounds.widthMm, 0.2f)
        assertEquals(1123.8f, design.bounds.heightMm, 0.2f)

        var prevX = 0f
        var prevY = 0f
        var totalJumpMm = 0.0
        var longestJumpMm = 0f
        var totalStitchMm = 0.0
        for (pt in nonSequin) {
            val dist = hypot((pt.x - prevX).toDouble(), (pt.y - prevY).toDouble())
            when (pt.type) {
                StitchType.JUMP -> {
                    totalJumpMm += dist
                    longestJumpMm = max(longestJumpMm, dist.toFloat())
                }
                StitchType.STITCH -> totalStitchMm += dist
                else -> Unit
            }
            prevX = pt.x
            prevY = pt.y
        }
        assertEquals(815.3f, (totalJumpMm / 10.0).toFloat(), 0.1f)
        assertEquals(7.0f, longestJumpMm, 0.1f)
        assertEquals(695.1f, (totalStitchMm / 1000.0).toFloat(), 0.1f)

        // Fallback palette beyond 20 header colors matches PDF/CSV (Color 21..35 cycle).
        assertEquals(Color(0x00, 0xCE, 0xD1), colorChanges[19].color) // Color 21 (index 20)
        assertEquals(Color(0x00, 0x80, 0xFF), colorChanges[30].color) // Color 32 (index 31)
        assertEquals(Color(0x00, 0xCE, 0xD1), colorChanges[34].color) // Color 36 (index 35)
    }

    @Test
    fun `matches reference CSV deltas and color changes across all CSV rows when available`() {
        val sampleFile = findSampleFile("6-PATTA ++/6-PATTA ++.DHE")
            ?: findSampleFile("6-PATTA ++.DHE")
            ?: return
        val csvFile = findSampleFile("6-PATTA ++/DOC-20261211-WA0000.csv")
            ?: findSampleFile("DOC-20261211-WA0000.csv")
            ?: return

        val design = DheParser.parse(sampleFile.name, sampleFile.readBytes())
        val nonSequin = design.stitches.filter { it.type != StitchType.SEQUIN }

        val csvLines = csvFile.readLines().drop(1) // skip header
        assertEquals(131449, csvLines.size)
        var startX = 0f
        var startY = 0f
        for (i in csvLines.indices) {
            val cols = csvLines[i].split(',')
            val cx = cols[1].toFloat()
            val cy = cols[2].toFloat()
            val cType = cols[3]
            val cColorIdx = cols[4].toInt()
            if (i == 0) {
                startX = cx
                startY = cy
                continue
            }
            val pt = nonSequin[i - 1]
            val expectedType = when (cType) {
                "normal" -> StitchType.STITCH
                "jump" -> StitchType.JUMP
                "colorChange" -> StitchType.COLOR_CHANGE
                else -> error("Unexpected CSV type: $cType")
            }
            assertEquals("Type mismatch at CSV index $i", expectedType, pt.type)
            assertEquals("Color index mismatch at CSV index $i", cColorIdx, pt.colorIndex)
            // CSV uses +Y upward; DheParser uses -Y upward (screen coordinates).
            assertEquals("X mismatch at CSV index $i", cx - startX, pt.x, 0.15f)
            assertEquals("Y mismatch at CSV index $i", -(cy - startY), pt.y, 0.15f)
        }
    }

    @Test
    fun `parses 154_TOP rotated opcodes and matches reference CSV when available`() {
        val sampleFile = findSampleFile("154 TOP__/154_TOP++++.DHE") ?: return
        val csvFile = findSampleFile("154 TOP__/154 TOP____.csv") ?: return

        val design = DheParser.parse(sampleFile.name, sampleFile.readBytes())
        val nonSequin = design.stitches.filter { it.type != StitchType.SEQUIN }

        assertEquals(58150, design.normalStitchCount)
        assertEquals(878, design.jumpCount)
        assertEquals(14378, design.specialCount)
        assertEquals(0, design.colorChangeCount)
        assertEquals(702.2f, design.bounds.widthMm, 0.2f)
        assertEquals(1197.4f, design.bounds.heightMm, 0.2f)

        val csvLines = csvFile.readLines().drop(1)
        assertEquals(59029, csvLines.size)
        var startX = 0f
        var startY = 0f
        for (i in csvLines.indices) {
            val cols = csvLines[i].split(',')
            val cx = cols[1].toFloat()
            val cy = cols[2].toFloat()
            val cType = cols[3]
            if (i == 0) {
                startX = cx
                startY = cy
                continue
            }
            val pt = nonSequin[i - 1]
            val expectedType = when (cType) {
                "normal" -> StitchType.STITCH
                "jump" -> StitchType.JUMP
                else -> error("Unexpected CSV type: $cType")
            }
            assertEquals("Type mismatch at 154 CSV index $i", expectedType, pt.type)
            assertEquals("X mismatch at 154 CSV index $i", cx - startX, pt.x, 0.15f)
            assertEquals("Y mismatch at 154 CSV index $i", -(cy - startY), pt.y, 0.15f)
        }
    }

    @Test
    fun `decodes bias lock on long jumps, zero-movement D0 FC, and 0xF1 EOF`() {
        val header = createHeader(widthUnits = 100, heightUnits = 100, colors = listOf(Color.Green))
        val records = byteArrayOf(
            // 0x7A jump (+dx, +dy): b1=0x65 (101>=61, bias 35 -> dy=101-38=63, bias stays 35), b2=36 (dx=1, flips->41)
            0x7A, 0x65, 36,
            // 0x79 stitch (+dx, +dy): b1=42 (bias 41 -> dy=1, flips->35), b2=37 (bias 35 -> dx=2, flips->41)
            0x79, 42, 37,
            // 0xC7 jump (-dx, -dy): b1=41 (bias 41 -> dy=0, flips->35), b2=0x60 (96>=61, bias 35 -> dx=96-37=59, stays 35)
            0xC7.toByte(), 41, 0x60,
            // 0xFC and 0xD0 with non-zero b1/b2 must keep (x, y) unchanged at (-5.6, -6.4)
            0xFC.toByte(), 0x2F, 0x24,
            0xD0.toByte(), 0x2F, 0x25,
            // 0xF1 EOF marker -> stop before trailing stitch
            0xF1.toByte(), 35, 41,
            0x79, 45, 46
        )

        val design = DheParser.parseWithLegacyFallback("jumps_sequins.dhe", header + records)

        assertEquals(5, design.stitches.size)
        assertEquals(1, design.normalStitchCount)
        assertEquals(2, design.jumpCount)
        assertEquals(2, design.specialCount)

        assertEquals(StitchType.JUMP, design.stitches[0].type)
        assertEquals(0.1f, design.stitches[0].x, 0.001f)
        assertEquals(-6.3f, design.stitches[0].y, 0.001f)

        assertEquals(StitchType.STITCH, design.stitches[1].type)
        assertEquals(0.3f, design.stitches[1].x, 0.001f)
        assertEquals(-6.4f, design.stitches[1].y, 0.001f)

        assertEquals(StitchType.JUMP, design.stitches[2].type)
        assertEquals(-5.6f, design.stitches[2].x, 0.001f)
        assertEquals(-6.4f, design.stitches[2].y, 0.001f)

        assertEquals(StitchType.SEQUIN, design.stitches[3].type)
        assertEquals(-5.6f, design.stitches[3].x, 0.001f)
        assertEquals(-6.4f, design.stitches[3].y, 0.001f)

        assertEquals(StitchType.SEQUIN, design.stitches[4].type)
        assertEquals(-5.6f, design.stitches[4].x, 0.001f)
        assertEquals(-6.4f, design.stitches[4].y, 0.001f)
    }

    @Test
    fun `movement opcode with payload 35 41 emits no point while color change with same payload does`() {
        val black = Color(0x00, 0x00, 0x00)
        val red = Color(0xFF, 0x00, 0x00)
        val header = createHeader(widthUnits = 100, heightUnits = 100, colors = listOf(black, red))

        val records = byteArrayOf(
            // Initial stitch (+dx=5, +dy=10): curBias starts 35 -> b1=45 (dy=10, flips->41), b2=46 (dx=5, flips->35)
            0x79, 45, 46,
            // Movement stitch opcode with null payload (35, 41): emits NO point, no move, flips bias twice (35->41->35)
            0x79, 35, 41,
            // Movement jump opcode with null payload (35, 41): emits NO point, no move, flips bias twice (35->41->35)
            0x7A, 35, 41,
            // Color-change opcode with payload (35, 41): MUST still emit COLOR_CHANGE and advance colorIndex
            0x84.toByte(), 35, 41,
            // Subsequent stitch (+dx=2, +dy=3) at curBias=35 -> b1=38 (dy=3), b2=43 (dx=2)
            0x79, 38, 43,
            // EOF
            0x00, 0x00, 0x00
        )

        val design = DheParser.parseWithLegacyFallback("null_payload.dhe", header + records)

        assertEquals(3, design.stitches.size)
        assertEquals(2, design.normalStitchCount)
        assertEquals(0, design.jumpCount)
        assertEquals(1, design.colorChangeCount)

        assertEquals(StitchType.STITCH, design.stitches[0].type)
        assertEquals(0.5f, design.stitches[0].x, 0.001f)
        assertEquals(-1.0f, design.stitches[0].y, 0.001f)
        assertEquals(0, design.stitches[0].colorIndex)

        assertEquals(StitchType.COLOR_CHANGE, design.stitches[1].type)
        assertEquals(0.5f, design.stitches[1].x, 0.001f)
        assertEquals(-1.0f, design.stitches[1].y, 0.001f)
        assertEquals(1, design.stitches[1].colorIndex)
        assertEquals(red, design.stitches[1].color)

        assertEquals(StitchType.STITCH, design.stitches[2].type)
        assertEquals(0.7f, design.stitches[2].x, 0.001f)
        assertEquals(-1.3f, design.stitches[2].y, 0.001f)
        assertEquals(1, design.stitches[2].colorIndex)
    }

    @Test
    fun `auto-calibrates rotated opcodes, custom biases (48, 39), threshold 61, and +49 jump wrap`() {
        val green = Color(0x00, 0x99, 0x00)
        val blue = Color(0x00, 0x00, 0xFF)
        val header = createHeader(widthUnits = 200, heightUnits = 300, colors = listOf(green, blue))
        val filler = ByteArray(0x0538 - 0x0100) { 0x06 }

        // Rotated opcode set (biases 48, 39; longSub 39, 30; EOF 0xD6):
        // T1: 0x7E (++), 0x9E (-+), 0xBE (+-), 0xFD (--)  | jumps: 0x7F, 0x9F, 0xDE, 0xFE
        // T2: 0x73 (-+), 0x93 (+-), 0xA6 (++), 0xD3 (--)  | jumps: 0x74, 0xF3, 0xA7, 0xD4
        // Sequins: 0xCA, 0xF4 | Color change: 0x82
        val stream = ArrayList<Byte>()
        fun addRec(b0: Int, b1: Int, b2: Int) {
            stream.add(b0.toByte())
            stream.add(b1.toByte())
            stream.add(b2.toByte())
        }

        // 0x0538: initial null jump with (initialBias=48, alternateBias=39)
        addRec(0x7F, 48, 39)
        // Leading jump before first stitch (trimmed during auto-calibration)
        addRec(0x7F, 49, 40)

        // 8x of each of the 8 stitch opcodes with (dy=1, dx=1) at curBias=48 -> (49, 40)
        val stitchOps = listOf(0x7E, 0xA6, 0x73, 0x9E, 0x93, 0xBE, 0xD3, 0xFD)
        repeat(8) {
            for (op in stitchOps) addRec(op, 49, 40)
        }
        // 8x of each sequin opcode with zero-movement (48, 39)
        repeat(8) {
            addRec(0xCA, 48, 39)
            addRec(0xF4, 48, 39)
        }
        // Null movement records in both bias phases (48, 39) and (39, 48) -> must be skipped
        addRec(0x7E, 48, 39)
        addRec(0x7E, 39, 48)
        // Zero-delta color change with (48, 39) -> must NOT be skipped
        addRec(0x82, 48, 39)

        // 1x jump in each remaining +1 / detached quadrant so all 6 +1 pairs & j+- are visible
        addRec(0x74, 49, 40) // j2-+
        addRec(0x9F, 49, 40) // j1-+
        addRec(0xD4, 49, 40) // j2--
        addRec(0xFE, 49, 40) // j1--
        addRec(0xDE, 49, 40) // j1+-
        addRec(0xF3, 49, 40) // j2+-

        // 3 alternating long jumps establishing diff = 9 (109 - 100) and cluster max 109 (longSubA=39, longSubB=30),
        // followed by a +49 wrapped jump (b2=62 at bx=39 -> 62 - 39 + 49 = 72 = 7.2mm):
        addRec(0x7F, 48, 109) // by=48->0 (39), bx=39 (roleA)->109-39=70, stays 39
        addRec(0xA7, 39, 100) // by=39->0 (48), bx=48 (roleB)->100-30=70, stays 48
        addRec(0x7F, 48, 109) // by=48->0 (39), bx=39 (roleA)->70, stays 39
        addRec(0xA7, 39, 100) // by=39->0 (48), bx=48 (roleB)->70, stays 48
        addRec(0x7F, 48, 62)  // by=48->0 (39), bx=39 (roleA)->62-39=23 + 49 = 72, stays 39
        // Reset bias back to 48 via single short byte: b1=39 (<61->48), b2=48 (<61->39), wait: 1 short + 1 long keeps 48!
        // Use b1=39 (dy=0, ->48), b2=61 (bx=48 roleB -> dx=61-30=31, stays 48)
        addRec(0x7E, 39, 61)

        // Stitch with b1=62 (>= 61 threshold, < 0x40!): curBias=48 -> dy=62-39=23, bias STAYS 48!
        // b2=48 (<61) -> dx=0, bias flips 48->39!
        addRec(0x7E, 62, 48)
        // Next stitch at curBias=39: b1=40 (dy=1, ->48), b2=49 (dx=1, ->39)
        addRec(0x7E, 40, 49)

        // EOF 0xD6 + alternating (39, 48) tail
        stream.add(0xD6.toByte())
        repeat(4) {
            stream.add(39.toByte())
            stream.add(48.toByte())
        }

        val design = DheParser.parse("rotated_synthetic.dhe", header + filler + stream.toByteArray())

        // 64 (initial 8*8 stitches) + 1 (0x7E 39,61) + 2 (62-byte + following stitch) = 67 normal stitches
        assertEquals(67, design.normalStitchCount)
        // 6 single jumps + 5 chain jumps (leading jump was trimmed) = 11 jumps
        assertEquals(11, design.jumpCount)
        assertEquals(16, design.specialCount)
        assertEquals(1, design.colorChangeCount)

        // Check color change preserved and switched color to blue
        val cc = design.stitches.first { it.type == StitchType.COLOR_CHANGE }
        assertEquals(1, cc.colorIndex)
        assertEquals(blue, cc.color)

        // Check wrapped jump (+7.2mm) and threshold-62 stitch (+0.1, -2.3) + following (+0.1, -0.1)
        val jumps = design.stitches.filter { it.type == StitchType.JUMP }
        val wrappedJump = jumps.last()
        val prevJump = jumps[jumps.size - 2]
        assertEquals(7.2f, wrappedJump.x - prevJump.x, 0.01f)

        val lastStitch = design.stitches.last()
        val before62 = design.stitches[design.stitches.size - 3]
        assertEquals(0.1f, lastStitch.x - before62.x, 0.01f)
        assertEquals(-2.4f, lastStitch.y - before62.y, 0.01f)
    }

    @Test
    fun `canonicalizes wrapped mod-49 jump offset diffs during auto-calibration`() {
        val header = createHeader(widthUnits = 200, heightUnits = 300, colors = listOf(Color.Green, Color.Blue))
        val filler = ByteArray(0x0538 - 0x0100) { 0x06 }

        // Biases (2, 60), true longSubA = 30, longSubB = 39 (subDiff = -9), EOF = 0xE5
        val stream = ArrayList<Byte>()
        fun addRec(b0: Int, b1: Int, b2: Int) {
            stream.add(b0.toByte())
            stream.add(b1.toByte())
            stream.add(b2.toByte())
        }

        // Default-like rotated opcodes: T1 (0x7E, 0x9E, 0xBE), T2 (0x70, 0x90, 0xA3), mm (0xCD, 0xD5)
        addRec(0x7F, 2, 60)
        val stitchOps = listOf(0x7E, 0xA3, 0x70, 0x9E, 0x90, 0xBE, 0xCD, 0xD5)
        repeat(8) {
            for (op in stitchOps) addRec(op, 3, 1) // curBias=2 -> dy=1, dx=1
        }
        repeat(8) {
            addRec(0xC4, 2, 60)
            addRec(0xCC, 2, 60)
        }
        // Populate required +1 / detached jump opcodes
        for (jOp in listOf(0x71, 0x9F, 0xCE, 0xD6, 0xED, 0xF5)) {
            addRec(jOp, 3, 1)
        }
        // 5 consecutive long jumps alternating roleA=102..103 (dx=72..73) and WRAPPED roleB=63..64 (+49 -> 112..113, dx=73..74).
        // Raw diff is +40 (`103 - 63`), which without mod-49 canonicalization beats `-9` and corrupts subB to `-5`.
        // One cluster anchor at roleB=109 (70 + 39) gives maxDenseB = 109.
        addRec(0xA4, 60, 109) // by=60->0(2), bx=2 (roleB)->109-39=70, stays 2
        addRec(0x7F, 2, 102)  // by=2->0(60), bx=60 (roleA)->102-30=72, stays 60
        repeat(4) {
            addRec(0xA4, 60, 63)  // bx=2 (roleB)->wrapped 63+49-39=73
            addRec(0x7F, 2, 103)  // bx=60 (roleA)->103-30=73
        }
        addRec(0x7E, 60, 2) // reset bias: by=60->0(2), bx=2->0(60)
        // Return curBias=2 via short+long pair: b1=2 (dy=0, ->60), wait currently cb=2? No, above ended cb=60!
        // Reset cb=60 -> b1=60 (dy=0, ->2), b2=3 (dx=1, ->60)... use two shorts to keep 2:
        addRec(0x7E, 60, 2) // cb=60->b1=60(->2), b2=2(->60)
        addRec(0x7E, 60, 61) // cb=60->b1=60(->2), b2=61(long, dx=61-39=22, cb stays 2)

        stream.add(0xE5.toByte())
        repeat(4) {
            stream.add(60.toByte())
            stream.add(2.toByte())
        }

        val design = DheParser.parse("wrapped_diff.dhe", header + filler + stream.toByteArray())
        val jumps = design.stitches.filter { it.type == StitchType.JUMP }
        // First 6 single jumps + 10 chain jumps = 16 jumps; the wrapped `63` step must unwrap to 7.3mm (`112 - 39`), not `68`.
        assertEquals(16, jumps.size)
        val wrappedStep = jumps[8]
        val beforeWrapped = jumps[7]
        assertEquals(7.3f, wrappedStep.x - beforeWrapped.x, 0.01f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects file with invalid header color count`() {
        val header = createHeader(widthUnits = 100, heightUnits = 200, colors = emptyList())
        DheParser.parse("zero_colors.dhe", header + ByteArray(2000))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects unrecognized binary stream instead of falling back silently`() {
        val header = createHeader(widthUnits = 100, heightUnits = 200, colors = listOf(Color.Red))
        val randomBytes = ByteArray(2048) { ((it * 37 + 13) and 0xFF).toByte() }
        DheParser.parse("garbage.dhe", header + randomBytes)
    }

    @Test
    fun `solves alternate (+0x13, +0x33) T2 layout, alternating below-0x70 jump, and wrapped (46, 27) stitches`() {
        val header = createHeader(widthUnits = 200, heightUnits = 300, colors = listOf(Color.Green, Color.Blue))
        val filler = ByteArray(0x0538 - 0x0100) { 0x06 }

        // Biases (60, 37), longSubA = 46, longSubB = 27 (subDiff = +19), EOF = 0xDB
        // T1: 0x71 (++), 0x91 (-+), 0xb1 (+-) | jumps: 0x72, 0x92
        // T2 (+0x13, +0x33): 0x8d (+-), 0xa0 (++), 0xc0 (-+) | jumps: 0xa1, 0x6e (<0x70 alternating with 0x92)
        // mm: 0xc3, 0xd7 | j--: 0xc4, 0xd8 | j+-: 0xe3, 0xf7 | sequins: 0xce, 0xf9 | cc: 0x7f
        val stream = ArrayList<Byte>()
        fun addRec(b0: Int, b1: Int, b2: Int) {
            stream.add(b0.toByte())
            stream.add(b1.toByte())
            stream.add(b2.toByte())
        }

        // 0x0538 null record with (60, 37)
        addRec(0x72, 60, 37)
        // Alternating (-+, +-) satin stitches so 0x8d disambiguates against 0x91 (-+) and 0xc0 against 0xb1 (+-)
        repeat(20) {
            addRec(0x91, 47, 47) // cb=60: dy=48? Use (37->48=11? 60->b1=10=>dy=11, bx=37->b2=47=>dx=10)
            addRec(0x8d, 10, 47) // cancels back-and-forth with 0x91!
            addRec(0xb1, 10, 47)
            addRec(0xc0, 10, 47)
            addRec(0x71, 1, 38)
            addRec(0xa0, 1, 38)
            addRec(0xc3, 1, 38)
            addRec(0xd7, 1, 38)
            addRec(0xce, 60, 37)
            addRec(0xf9, 60, 37)
        }
        // Populate paired jumps + alternating 0x6e <-> 0x92 jumps (cb flips twice per short record -> stays 60)
        addRec(0x72, 1, 38)
        addRec(0xa1, 1, 38)
        addRec(0xc4, 1, 38)
        addRec(0xd8, 1, 38)
        addRec(0xe3, 1, 38)
        addRec(0xf7, 1, 38)
        repeat(4) {
            addRec(0x92, 1, 38)
            addRec(0x6e, 1, 38)
        }
        // Color change with (60, 37)
        addRec(0x7f, 60, 37)

        // Heavy normal long stitch wall on roleA (107..109 and wrapped 61..66 -> 61..68) + roleB (88..100 -> 61..73)
        repeat(20) {
            addRec(0x71, 37, 107) // by=60->0(37), bx=37(roleA)->107-46=61, stays 37
            addRec(0xc3, 60, 88)  // by=37->23? No: b1=37 (<61->60) or use b1=60 (<61->60 if cb=37 -> dy=23)
        }
        // Restore cb=60 cleanly: above ended cb=60! Verify: 10* (37->37, 60->60):
        // Iteration 0 started cb=60: b1=37->cb=37, b2=107>=61->cb=37; next b1=60->cb=60, b2=88>=61->cb=60! Exact!
        // Add wrapped roleA stitches (b2=66 -> 66+49-46 = 69 = 6.9mm) and normal roleB (b2=89 -> 89-27 = 62)
        repeat(20) {
            addRec(0x71, 37, 66) // cb=60: by=60(37->37), bx=37(roleA): 66+49-46=69, stays 37
            addRec(0x71, 60, 89) // cb=37: by=37(60->60), bx=60(roleB): 89-27=62, stays 60
        }
        // Long jump chain establishing subDiff = +19, hasJumpWrap = true, maxDenseB = 97 (27+70), wrapped roleA = 65/66:
        repeat(5) {
            addRec(0x72, 37, 108) // bx=37 (roleA) -> 108-46 = 62, stays 37
            addRec(0xa1, 60, 89)  // bx=60 (roleB) -> 89-27 = 62, stays 60
        }
        repeat(5) {
            addRec(0x72, 37, 65)  // bx=37 (roleA) -> 65+49-46 = 68, stays 37
            addRec(0xa1, 60, 95)  // bx=60 (roleB) -> 95-27 = 68, stays 60
        }
        repeat(5) {
            addRec(0x72, 37, 67)  // bx=37 (roleA) -> 67+49-46 = 70, stays 37
            addRec(0xa1, 60, 97)  // bx=60 (roleB) -> 97-27 = 70, stays 60
        }
        addRec(0x72, 37, 65) // bx=37 (roleA) -> 68, stays 37
        addRec(0xa1, 60, 97) // bx=60 (roleB) -> 70, stays 60
        addRec(0x72, 37, 66) // bx=37 (roleA) -> 66+49-46 = 69, stays 37

        // Return cb=60 via short Y + long: already stays 37 -> flip once:
        addRec(0x71, 60, 108) // cb=37->b1=60(cb->60), b2=108(long, cb stays 60)

        stream.add(0xDB.toByte())
        repeat(4) {
            stream.add(37.toByte())
            stream.add(60.toByte())
        }

        val design = DheParser.parse("alt_t2_wrapped.dhe", header + filler + stream.toByteArray())
        assertEquals(241, design.normalStitchCount)
        assertEquals(47, design.jumpCount)
        assertEquals(40, design.specialCount)
        assertEquals(1, design.colorChangeCount)
        // Last jump (roleA b2=66) must unwrap to +6.9mm instead of +2.0mm:
        val jumps = design.stitches.filter { it.type == StitchType.JUMP }
        assertEquals(6.9f, jumps.last().x - jumps[jumps.size - 2].x, 0.01f)
        assertNull(design.calibrationWarning)
    }

    @Test
    fun `calibrates simple T1-only DHE motif with fewer than 8 high-frequency opcodes`() {
        val header = createHeader(widthUnits = 150, heightUnits = 150, colors = listOf(Color.Green))
        val filler = ByteArray(0x0538 - 0x0100) { 0x06 }
        val stream = ArrayList<Byte>()
        fun addRec(b0: Int, b1: Int, b2: Int) {
            stream.add(b0.toByte())
            stream.add(b1.toByte())
            stream.add(b2.toByte())
        }

        // Start null record at 0x0538 with bias pair (35, 41)
        addRec(0x7A, 35, 41)
        // Simple 4-quadrant motif using only T1 (0x79, 0x99, 0xB9) + mm (0xC6) + 1 jump (0xC7)
        repeat(10) {
            addRec(0x79, 38, 43) // curBias 35 -> dy=3(->41), dx=2(->35)
            addRec(0x99, 38, 43)
            addRec(0xB9, 38, 43)
            addRec(0xC6, 38, 43)
        }
        addRec(0xC7, 38, 43)
        stream.add(0xF1.toByte())
        repeat(3) {
            stream.add(35.toByte())
            stream.add(41.toByte())
        }

        val design = DheParser.parse("t1_only.dhe", header + filler + stream.toByteArray())
        assertNull(design.calibrationWarning)
        assertEquals(40, design.normalStitchCount)
        assertEquals(1, design.jumpCount)
    }

    @Test
    fun `falls back with warning instead of rejecting valid-opcode DHE missing tail EOF padding`() {
        val header = createHeader(widthUnits = 150, heightUnits = 150, colors = listOf(Color.Blue))
        val filler = ByteArray(0x0568 - 0x0100) { 0x06 }
        val stream = ArrayList<Byte>()
        fun addRec(b0: Int, b1: Int, b2: Int) {
            stream.add(b0.toByte())
            stream.add(b1.toByte())
            stream.add(b2.toByte())
        }

        repeat(10) {
            addRec(0x79, 38, 43)
            addRec(0x99, 38, 43)
            addRec(0xB9, 38, 43)
            addRec(0xC6, 38, 43)
        }
        // Ends cleanly with 00 00 00 instead of 6+ byte alternating bias tail
        addRec(0x00, 0x00, 0x00)

        val design = DheParser.parse("no_tail_valid.dhe", header + filler + stream.toByteArray())
        assertNotNull(design.calibrationWarning)
        assertEquals(40, design.normalStitchCount)
    }

    @Test
    fun `solves non-triad opcode layout and dual full-wrap jumps via jump graph solver`() {
        val header = createHeader(widthUnits = 200, heightUnits = 300, colors = listOf(Color.Green, Color.Blue))
        val filler = ByteArray(0x0538 - 0x0100) { 0x06 }
        val stream = ArrayList<Byte>()
        fun addRec(b0: Int, b1: Int, b2: Int) {
            stream.add(b0.toByte())
            stream.add(b1.toByte())
            stream.add(b2.toByte())
        }

        // Biases (59, 49), longSubA = 43, longSubB = 46 (subDiff = -3), EOF = 0xF2
        // Arbitrary non-triad layout:
        // (++): 0xa6, 0xb5 (jumps 0xa7, 0xb6) | (-+): 0x73, 0x82 (jumps 0x74, 0x83)
        // (+-): 0x93, 0xa2 (jumps 0xee, 0xfa) | (--): 0xce, 0xda (jumps 0xcf, 0xdb)
        // sequins: 0xc5, 0xd1
        addRec(0xB6, 59, 49)

        // Populate > 25 unique (dy, dx) per normal op + satin cancellations; keep sequins at 1 unique delta
        repeat(30) { idx ->
            val dy = 1 + (idx % 6)
            val dx = 1 + (idx / 6)
            val b1 = (59 + dy) % 61 // cb starts 59 -> flips to 49
            val b2 = (49 + dx) % 61 // cb=49 -> flips back to 59
            addRec(0x73, b1, b2)
            addRec(0x93, b1, b2)
            addRec(0x82, b1, b2)
            addRec(0xA2, b1, b2)
            addRec(0xA6, b1, b2)
            addRec(0xCE, b1, b2)
            addRec(0xB5, b1, b2)
            addRec(0xDA, b1, b2)
            addRec(0xC5, 60, 50)
            addRec(0xD1, 60, 50)
        }

        // 4 alternating jump pairs (12 each)
        repeat(6) { addRec(0x74, 60, 50); addRec(0x83, 60, 50) }
        repeat(6) { addRec(0xA7, 60, 50); addRec(0xB6, 60, 50) }
        repeat(6) { addRec(0xEE, 60, 50); addRec(0xFA, 60, 50) }
        repeat(6) { addRec(0xCF, 60, 50); addRec(0xDB, 60, 50) }

        // Establish both roles wrapping past 109 (subA=43, subB=46 -> wrapped 7.0mm = 64 & 67)
        repeat(5) {
            addRec(0xA7, 109, 49) // roleA[109]=66, b2=49 flips cb->49
            addRec(0xB6, 63, 49)  // roleB[63]=66 (+49), b2=49 flips cb->59
        }
        repeat(5) {
            addRec(0xA7, 49, 106) // roleA[106]=63
            addRec(0xB6, 59, 109) // roleB[109]=63
        }
        repeat(12) {
            addRec(0xA7, 49, 64)  // roleA[64] -> 64+49-43 = 70 (7.0mm)
            addRec(0xB6, 59, 67)  // roleB[67] -> 67+49-46 = 70 (7.0mm)
        }

        stream.add(0xF2.toByte())
        repeat(5) {
            stream.add(49.toByte())
            stream.add(59.toByte())
        }

        val design = DheParser.parse("non_triad_dual_wrap.dhe", header + filler + stream.toByteArray())
        assertNull(design.calibrationWarning)
        assertEquals(240, design.normalStitchCount)
        assertEquals(92, design.jumpCount)
        assertEquals(60, design.specialCount)
        // Last two jumps (roleA=64, roleB=67) must BOTH unwrap to +7.0mm:
        val jumps = design.stitches.filter { it.type == StitchType.JUMP }
        assertEquals(7.0f, jumps[jumps.size - 1].x - jumps[jumps.size - 2].x, 0.01f)
        assertEquals(7.0f, jumps[jumps.size - 2].x - jumps[jumps.size - 3].x, 0.01f)
    }
}
