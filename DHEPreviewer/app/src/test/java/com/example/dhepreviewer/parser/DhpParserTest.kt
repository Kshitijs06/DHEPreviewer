package com.example.dhepreviewer.parser

import com.example.dhepreviewer.model.DecodeConfidence
import com.example.dhepreviewer.model.DesignFormat
import com.example.dhepreviewer.model.StitchType
import com.example.dhepreviewer.model.UnrecognizedDheException
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DhpParserTest {
    private fun sample(relativePath: String): File {
        val found = listOf(
            File("../../samples/DHP/$relativePath"),
            File("../samples/DHP/$relativePath"),
            File("samples/DHP/$relativePath")
        ).firstOrNull { it.isFile }
        return requireNotNull(found) { "Missing required DHP sample: $relativePath" }
    }

    @Test
    fun `9 DHP matches every reference CSV row`() = verifySample(
        binary = "9.DHP",
        csv = "9-1.csv",
        normal = 95312,
        jumps = 9430,
        colorChanges = 15,
        width = 741.54f,
        height = 729.29f,
        expectVerified = true
    )

    @Test
    fun `17 DHP matches every reference CSV row`() = verifySample(
        binary = "17.DHP",
        csv = "17.csv",
        normal = 98346,
        jumps = 12228,
        colorChanges = 15,
        width = 721.99f,
        height = 729.22f,
        expectVerified = false
    )

    @Test
    fun `6-PATTA DHP matches every reference CSV row`() = verifySample(
        binary = "6-PATTA ++ (1).DHP",
        csv = "6-PATTA __ _1_.csv",
        normal = 31327,
        jumps = 5439,
        colorChanges = 5,
        width = 409.37f,
        height = 112.73f,
        expectVerified = false
    )

    @Test
    fun `130 DHP fragmented chains match every reference CSV row with explicit warning`() = verifySample(
        binary = "130 TOP+HALKI.DHP",
        csv = "130 TOP_HALKI.csv",
        normal = 42929,
        jumps = 14902,
        colorChanges = 0,
        width = 710.61f,
        height = 1062.85f,
        expectVerified = false
    )

    @Test
    fun `DHP rejects invalid signature and truncated payload`() {
        val valid = sample("9.DHP").readBytes()
        val badMagic = valid.copyOf()
        badMagic[0] = 0
        val truncated = valid.copyOf(valid.size - 1)
        for (bytes in listOf(badMagic, truncated)) {
            try {
                DhpParser.parseWithReport("invalid.dhp", bytes)
                fail("Expected invalid DHP input to be rejected")
            } catch (_: UnrecognizedDheException) {
                // Expected.
            }
        }
    }

    private fun verifySample(
        binary: String,
        csv: String,
        normal: Int,
        jumps: Int,
        colorChanges: Int,
        width: Float,
        height: Float,
        expectVerified: Boolean
    ) {
        val design = DhpParser.parseWithReport(binary, sample(binary).readBytes())
        assertEquals(DesignFormat.DHP, design.format)
        assertEquals(normal, design.normalStitchCount)
        assertEquals(jumps, design.jumpCount)
        assertEquals(colorChanges, design.colorChangeCount)
        assertEquals(0, design.specialCount)
        assertEquals(width, design.bounds.widthMm, 0.005f)
        assertEquals(height, design.bounds.heightMm, 0.005f)
        assertEquals(normal + jumps + colorChanges, design.stitches.size)
        if (expectVerified) {
            assertEquals(DecodeConfidence.Verified, design.report.confidence)
        } else {
            assertTrue(design.report.confidence is DecodeConfidence.LowConfidence)
        }

        val rows = sample(csv).readLines().drop(1)
        assertEquals(rows.size, design.stitches.size)
        for (index in rows.indices) {
            val columns = rows[index].split(',')
            val point = design.stitches[index]
            val expectedType = when (columns[3]) {
                "normal" -> StitchType.STITCH
                "jump" -> StitchType.JUMP
                "colorChange" -> StitchType.COLOR_CHANGE
                else -> error("Unexpected DHP CSV type ${columns[3]}")
            }
            assertEquals("Type at CSV row $index", expectedType, point.type)
            assertEquals("Color at CSV row $index", columns[4].toInt(), point.colorIndex)
            assertTrue(
                "X at CSV row $index: expected ${columns[1]}, actual ${point.x}",
                abs(columns[1].toFloat() - point.x) <= 0.0051f
            )
            assertTrue(
                "Y at CSV row $index: expected ${columns[2]}, actual ${point.y}",
                abs(columns[2].toFloat() - point.y) <= 0.0051f
            )
        }
    }
}
