package com.example.dhepreviewer.parser

import com.example.dhepreviewer.model.DecodeConfidence
import com.example.dhepreviewer.model.DesignFormat
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DhaParserTest {
    private fun sample(name: String): File {
        val found = listOf(
            File("../../samples/DHA/$name"),
            File("../samples/DHA/$name"),
            File("samples/DHA/$name")
        ).firstOrNull { it.isFile }
        return requireNotNull(found) { "Missing required DHA sample: $name" }
    }

    @Test
    fun `DHA 9 decodes provisionally with derived offsets`() = verify(
        name = "9.DHA",
        normal = 91742,
        jumps = 4138,
        sequins = 5668,
        colorChanges = 12,
        width = 747.7f,
        height = 881.5f,
        subA = 42,
        subB = 11
    )

    @Test
    fun `DHA 17 decodes provisionally with sparse calibration warning`() = verify(
        name = "17.DHA",
        normal = 98365,
        jumps = 4359,
        sequins = 8485,
        colorChanges = 15,
        width = 739.1f,
        height = 775.7f,
        subA = 37,
        subB = 10
    )

    @Test
    fun `DHA 130 excludes frequent null anchor pair from primary stitches`() = verify(
        name = "130 TOP+HALKI.DHA",
        normal = 26366,
        jumps = 15882,
        sequins = 2001,
        colorChanges = 0,
        width = 830.2f,
        height = 1084.6f,
        subA = 20,
        subB = 35
    )

    private fun verify(
        name: String,
        normal: Int,
        jumps: Int,
        sequins: Int,
        colorChanges: Int,
        width: Float,
        height: Float,
        subA: Int,
        subB: Int
    ) {
        val design = DhaParser.parseWithReport(name, sample(name).readBytes())
        assertEquals(DesignFormat.DHA, design.format)
        assertEquals(normal, design.normalStitchCount)
        assertEquals(jumps, design.jumpCount)
        assertEquals(sequins, design.specialCount)
        assertEquals(colorChanges, design.colorChangeCount)
        assertEquals(width, design.bounds.widthMm, 0.2f)
        assertEquals(height, design.bounds.heightMm, 0.2f)
        assertEquals(subA, design.report.longSubA)
        assertEquals(subB, design.report.longSubB)
        assertTrue(design.report.confidence is DecodeConfidence.LowConfidence)
        assertTrue(design.calibrationWarning!!.contains("provisional"))
    }
}
