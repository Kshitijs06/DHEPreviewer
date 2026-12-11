package com.example.dhepreviewer.parser

import androidx.compose.ui.graphics.Color
import com.example.dhepreviewer.model.StitchType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DheParserTest {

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

        // Smaller than 0x0568 -> falls back to stream start 0x0100.
        // absDy = floorMod(b1 - 35, 61), absDx = floorMod(b2 - 41, 61)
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

        val design = DheParser.parse("test.dhe", header + records)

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

        val design = DheParser.parse("offset.dhe", header + preFiller + positioning + stitch + eof)

        assertEquals(0x0568 + 3, design.streamStartOffset)
        assertEquals(1, design.normalStitchCount)
        assertEquals(0.1f, design.stitches[0].x, 0.001f)
        assertEquals(-0.1f, design.stitches[0].y, 0.001f)
    }

    @Test
    fun `parses real sample 6-PATTA header, 20-color palette, and stitch stream when available`() {
        val sampleFile = listOf(
            File("../../samples/6-PATTA ++.DHE"),
            File("../samples/6-PATTA ++.DHE"),
            File("samples/6-PATTA ++.DHE")
        ).firstOrNull { it.isFile } ?: return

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
        // 228362 normal stitch-opcode records; 10992 D0/FC records are zero-movement markers.
        assertEquals(228362, design.normalStitchCount)
        assertEquals(1217, design.jumpCount)
        assertEquals(10992, design.specialCount)
        // 15 explicit (0x84/0x82) + 32 control (0xBD/0xBB) = 47, matching reference.
        val colorChanges = design.stitches.filter { it.type == StitchType.COLOR_CHANGE }
        assertEquals(47, colorChanges.size)
        // Bounds verified against samples/DOC-20261211-WA0000.csv (409.4 mm width, 1079.8 mm full height).
        assertEquals(409.4f, design.bounds.widthMm, 0.2f)
        assertEquals(1079.8f, design.bounds.heightMm, 0.2f)

        // Verify fallback palette beyond 20 header colors matches PDF/CSV (Color 21..35 cycle).
        assertEquals(Color(0x00, 0xCE, 0xD1), colorChanges[19].color) // Color 21 (index 20)
        assertEquals(Color(0x00, 0xCE, 0xD1), colorChanges[34].color) // Color 36 (index 35)
    }

    @Test
    fun `matches reference CSV deltas and color changes across aligned prefix when available`() {
        val sampleFile = listOf(
            File("../../samples/6-PATTA ++.DHE"),
            File("../samples/6-PATTA ++.DHE"),
            File("samples/6-PATTA ++.DHE")
        ).firstOrNull { it.isFile } ?: return
        val csvFile = listOf(
            File("../../samples/DOC-20261211-WA0000.csv"),
            File("../samples/DOC-20261211-WA0000.csv"),
            File("samples/DOC-20261211-WA0000.csv")
        ).firstOrNull { it.isFile } ?: return

        val design = DheParser.parse(sampleFile.name, sampleFile.readBytes())
        val nonSequin = design.stitches.filter { it.type != StitchType.SEQUIN }

        val csvLines = csvFile.readLines().drop(1) // skip header
        var startX = 0f
        var startY = 0f
        // Check first 94,235 aligned rows (prior to CSV skipping 0x23/0x29 zero-recs at 94,236).
        for (i in 0 until 94235) {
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
    fun `decodes bias lock on long jumps, zero-movement D0 FC, and 0xF1 EOF`() {
        val header = createHeader(widthUnits = 100, heightUnits = 100, colors = listOf(Color.Green))
        val records = byteArrayOf(
            // 0x7A jump (+dx, +dy): b1=0x65 (101>=0x40, bias 35 -> dy=101-38=63, bias stays 35), b2=36 (dx=1, flips->41)
            0x7A, 0x65, 36,
            // 0x79 stitch (+dx, +dy): b1=42 (bias 41 -> dy=1, flips->35), b2=37 (bias 35 -> dx=2, flips->41)
            0x79, 42, 37,
            // 0xC7 jump (-dx, -dy): b1=41 (bias 41 -> dy=0, flips->35), b2=0x60 (96>=0x40, bias 35 -> dx=96-37=59, stays 35)
            0xC7.toByte(), 41, 0x60,
            // 0xFC and 0xD0 with non-zero b1/b2 must keep (x, y) unchanged at (-5.6, -6.4)
            0xFC.toByte(), 0x2F, 0x24,
            0xD0.toByte(), 0x2F, 0x25,
            // 0xF1 EOF marker -> stop before trailing stitch
            0xF1.toByte(), 35, 41,
            0x79, 45, 46
        )

        val design = DheParser.parse("jumps_sequins.dhe", header + records)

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

        // D0/FC stay at the current coordinate without moving the needle.
        assertEquals(StitchType.SEQUIN, design.stitches[3].type)
        assertEquals(-5.6f, design.stitches[3].x, 0.001f)
        assertEquals(-6.4f, design.stitches[3].y, 0.001f)

        assertEquals(StitchType.SEQUIN, design.stitches[4].type)
        assertEquals(-5.6f, design.stitches[4].x, 0.001f)
        assertEquals(-6.4f, design.stitches[4].y, 0.001f)
    }
}
