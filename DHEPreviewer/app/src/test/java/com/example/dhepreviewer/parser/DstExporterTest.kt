package com.example.dhepreviewer.parser

import androidx.compose.ui.graphics.Color
import com.example.dhepreviewer.model.DesignBounds
import com.example.dhepreviewer.model.DheDesign
import com.example.dhepreviewer.model.StitchPoint
import com.example.dhepreviewer.model.StitchType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class DstExporterTest {

    private fun decodeTajimaDelta(b0: Int, b1: Int, b2: Int): Pair<Int, Int> {
        var dx = 0
        var dy = 0
        if (b0 and 0x01 != 0) dx += 1
        if (b0 and 0x02 != 0) dx -= 1
        if (b0 and 0x04 != 0) dx += 9
        if (b0 and 0x08 != 0) dx -= 9
        if (b1 and 0x01 != 0) dx += 3
        if (b1 and 0x02 != 0) dx -= 3
        if (b1 and 0x04 != 0) dx += 27
        if (b1 and 0x08 != 0) dx -= 27
        if (b2 and 0x04 != 0) dx += 81
        if (b2 and 0x08 != 0) dx -= 81

        if (b0 and 0x80 != 0) dy += 1
        if (b0 and 0x40 != 0) dy -= 1
        if (b0 and 0x20 != 0) dy += 9
        if (b0 and 0x10 != 0) dy -= 9
        if (b1 and 0x80 != 0) dy += 3
        if (b1 and 0x40 != 0) dy -= 3
        if (b1 and 0x20 != 0) dy += 27
        if (b1 and 0x10 != 0) dy -= 27
        if (b2 and 0x20 != 0) dy += 81
        if (b2 and 0x10 != 0) dy -= 81

        return dx to dy
    }

    @Test
    fun `writes valid 512-byte header, coordinates, jump splitting, and EOF marker`() {
        val red = Color(255, 0, 0)
        val blue = Color(0, 0, 255)
        val stitches = listOf(
            StitchPoint(2.5f, -4.0f, StitchType.STITCH, red, 0),
            StitchPoint(2.5f, -4.0f, StitchType.COLOR_CHANGE, blue, 1),
            // Step larger than 12.1 mm in X (+25.0 mm = +250 units) -> splits into jumps + final stitch
            StitchPoint(27.5f, 1.0f, StitchType.STITCH, blue, 1)
        )
        val design = DheDesign(
            fileName = "sample_flower.dhe",
            stitches = stitches,
            palette = listOf(red, blue),
            bounds = DesignBounds(0f, 27.5f, -4.0f, 1.0f),
            normalStitchCount = 2,
            jumpCount = 0,
            specialCount = 0
        )

        val dst = DstExporter.export(design)
        assertTrue(dst.size > 512)

        val header = String(dst, 0, 512, StandardCharsets.US_ASCII)
        assertTrue(header.startsWith("LA:sample_flower   \r"))
        assertTrue(header.contains("CO:  1\r"))
        assertTrue(header.contains("+X:  275\r"))
        assertTrue(header.contains("+Y:   40\r"))
        assertTrue(header.contains("-Y:   10\r"))

        // Verify EOF marker
        val n = dst.size
        assertEquals(0x00, dst[n - 3].toInt() and 0xFF)
        assertEquals(0x00, dst[n - 2].toInt() and 0xFF)
        assertEquals(0xF3, dst[n - 1].toInt() and 0xFF)

        // Decode all records before EOF and verify final Tajima coordinate matches (275, -10)
        var totalX = 0
        var totalY = 0
        var colorChanges = 0
        var idx = 512
        while (idx < n - 3) {
            val b0 = dst[idx].toInt() and 0xFF
            val b1 = dst[idx + 1].toInt() and 0xFF
            val b2 = dst[idx + 2].toInt() and 0xFF
            idx += 3

            if (b0 == 0 && b1 == 0 && b2 == 0xC3) {
                colorChanges++
            } else {
                val (dx, dy) = decodeTajimaDelta(b0, b1, b2)
                totalX += dx
                totalY += dy
            }
        }

        assertEquals(1, colorChanges)
        assertEquals(275, totalX)
        assertEquals(-10, totalY)
    }
}
