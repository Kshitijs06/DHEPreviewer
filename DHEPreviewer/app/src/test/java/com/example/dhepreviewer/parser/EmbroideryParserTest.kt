package com.example.dhepreviewer.parser

import com.example.dhepreviewer.model.DesignFormat
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbroideryParserTest {
    private fun sample(relativePath: String): File {
        val found = listOf(
            File("../../samples/$relativePath"),
            File("../samples/$relativePath"),
            File("samples/$relativePath")
        ).firstOrNull { it.isFile }
        return requireNotNull(found) { "Missing sample: $relativePath" }
    }

    @Test
    fun `router selects DHE DHA and DHP by content and extension`() {
        val dheBytes = sample("9/9.DHE").readBytes()
        val dhaBytes = sample("DHA/9.DHA").readBytes()
        val dhpBytes = sample("DHP/9.DHP").readBytes()

        assertEquals(DesignFormat.DHE, EmbroideryParser.parseWithReport("9.DHE", dheBytes).format)
        assertEquals(DesignFormat.DHA, EmbroideryParser.parseWithReport("9.DHA", dhaBytes).format)
        assertEquals(DesignFormat.DHP, EmbroideryParser.parseWithReport("9.DHP", dhpBytes).format)
        assertEquals(DesignFormat.DHP, EmbroideryParser.parseWithReport("downloaded-file", dhpBytes).format)
        assertEquals(DesignFormat.DHA, EmbroideryParser.parseWithReport("downloaded-file", dhaBytes).format)
    }

    @Test
    fun `diagnostic preview uses DHP signature instead of DHE stream offset`() {
        val bytes = sample("DHP/9.DHP").readBytes()
        val hex = EmbroideryParser.formatDiagnosticHeadHex("9.DHP", bytes)
        assertTrue(hex.startsWith("2e 44 48 50"))
        assertEquals(96, hex.split(' ').size)
    }
}
