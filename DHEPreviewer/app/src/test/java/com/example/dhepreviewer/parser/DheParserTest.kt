package com.example.dhepreviewer.parser

import androidx.compose.ui.graphics.Color
import com.example.dhepreviewer.model.DecodeConfidence
import com.example.dhepreviewer.model.DheDesign
import com.example.dhepreviewer.model.StitchType
import com.example.dhepreviewer.model.UnrecognizedDheException
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DheParserTest {

    private fun requireSampleFile(relativePath: String): File {
        val found = listOf(
            File("../../samples/$relativePath"),
            File("../samples/$relativePath"),
            File("samples/$relativePath")
        ).firstOrNull { it.isFile }
        return requireNotNull(found) { "Missing required sample file: samples/$relativePath" }
    }

    private fun findDheParserSourceFile(): File {
        val rel = "app/src/main/java/com/example/dhepreviewer/parser/DheParser.kt"
        val found = listOf(
            File(rel),
            File("../$rel"),
            File("DHEPreviewer/$rel"),
            File("src/main/java/com/example/dhepreviewer/parser/DheParser.kt")
        ).firstOrNull { it.isFile }
        return requireNotNull(found) { "Could not locate DheParser.kt source file for guard test." }
    }

    private fun createHeader(
        colors: List<Color>,
        padByte: Byte = 0x20
    ): ByteArray {
        val header = ByteArray(DheFormat.HEADER_SIZE) { padByte }
        header[DheFormat.PALETTE_COUNT_OFFSET] = (colors.size and 0xFF).toByte()
        header[DheFormat.PALETTE_COUNT_OFFSET + 1] = ((colors.size ushr 8) and 0xFF).toByte()
        colors.forEachIndexed { idx, color ->
            val offset = DheFormat.PALETTE_START_OFFSET + idx * 3
            if (offset + 2 < header.size) {
                header[offset] = (color.red * 255f + 0.5f).toInt().toByte()
                header[offset + 1] = (color.green * 255f + 0.5f).toInt().toByte()
                header[offset + 2] = (color.blue * 255f + 0.5f).toInt().toByte()
            }
        }
        return header
    }

    private data class OpcodeTable(
        val ppStitch: Pair<Int, Int>,
        val pmStitch: Pair<Int, Int>,
        val mpStitch: Pair<Int, Int>,
        val mmStitch: Pair<Int, Int>,
        val ppJump: Pair<Int, Int>,
        val pmJump: Pair<Int, Int>,
        val mpJump: Pair<Int, Int>,
        val mmJump: Pair<Int, Int>,
        val sequins: Pair<Int, Int>,
        val colorChange: Int,
        val eofOp: Int
    ) {
        val anchor: Int get() = ppJump.first
    }

    private val standardTestTable = OpcodeTable(
        ppStitch = 0x7E to 0xA6,
        pmStitch = 0xBE to 0x93,
        mpStitch = 0x9E to 0x73,
        mmStitch = 0xD3 to 0xFD,
        ppJump = 0x7F to 0xA7,
        pmJump = 0xDE to 0xF3,
        mpJump = 0x9F to 0x74,
        mmJump = 0xFE to 0xD4,
        sequins = 0xCA to 0xF4,
        colorChange = 0x82,
        eofOp = 0xD6
    )

    private data class ExpectedStep(val dx: Int, val dy: Int, val type: StitchType, val colorIndex: Int)

    /**
     * Encodes realistic `.dhe` stitch streams obeying F3–F13 using given biases, opcode table, and long offsets.
     * Supports arbitrary coordinates (dy/dx sign + magnitude), null padding, sequins, color changes, and EOF tail.
     */
    private inner class StreamEncoder(
        val table: OpcodeTable,
        val biasY: Int,
        val biasX: Int,
        val subA: Int,
        val subB: Int,
        streamStart: Int = DheFormat.PREFERRED_STREAM_START,
        colors: List<Color> = listOf(Color(0x00, 0x99, 0x00), Color(0x00, 0x00, 0xFF))
    ) {
        val prefix: ByteArray = createHeader(colors) + ByteArray(streamStart - DheFormat.HEADER_SIZE) { 0x06 }
        private val out = ArrayList<Byte>()
        private var cb = biasY
        private var phaseRoleA = false // toggles per pair-mate alternation to ensure bipartite graph
        private val roleIndex = HashMap<Int, Int>()
        val expected = ArrayList<ExpectedStep>()
        private var colorIndex = 0
        private var hasStitchesBefore = false

        init {
            // Head record at streamStart: [anchor, biasY, biasX] (neutral null jump)
            out.add(table.anchor.toByte())
            out.add(biasY.toByte())
            out.add(biasX.toByte())
            cb = biasY
            cb = if (biasY < DheFormat.COORD_MODULUS) (if (cb == biasY) biasX else biasY) else cb
            cb = if (biasX < DheFormat.COORD_MODULUS) (if (cb == biasY) biasX else biasY) else cb
            // Start with 0 -> flip phase helper
            roleIndex[0] = 0
        }

        private fun pickOp(pair: Pair<Int, Int>, key: Int): Int {
            val useSecond = if (key == 3) {
                // F10: `--` class permits occasional consecutive same-op transitions (self-loops)
                val step = (roleIndex[key] ?: 0) + 1
                roleIndex[key] = step
                (step % 3) != 0
            } else {
                phaseRoleA = !phaseRoleA
                phaseRoleA
            }
            return if (useSecond) pair.second else pair.first
        }

        private fun encodeAxis(absMag: Int, isY: Boolean): Int {
            val bias = cb
            val isRoleA = if (isY) bias == biasY else bias == biasX
            val byteVal = if (absMag >= DheFormat.COORD_MODULUS) {
                val sub = if (isRoleA) subA else subB
                var raw = absMag + sub
                if (raw > DheFormat.LONG_WRAP_MAX_BYTE) raw -= DheFormat.LONG_WRAP_MODULUS
                require(raw in DheFormat.COORD_MODULUS..DheFormat.LONG_WRAP_MAX_BYTE) {
                    "Long mag $absMag with sub=$sub fell out of 61..109 ($raw)"
                }
                raw
            } else {
                val raw = (bias + absMag) % DheFormat.COORD_MODULUS
                cb = if (cb == biasY) biasX else biasY
                raw
            }
            return byteVal
        }

        fun addMove(dxSigned: Int, dySigned: Int, isJump: Boolean) {
            val sx = if (dxSigned >= 0) 1 else -1
            val sy = if (dySigned >= 0) 1 else -1
            val key = when (sx to sy) {
                1 to 1 -> 0
                1 to -1 -> 1
                -1 to 1 -> 2
                else -> 3
            }
            val pair = when {
                isJump && key == 0 -> table.ppJump
                isJump && key == 1 -> table.pmJump
                isJump && key == 2 -> table.mpJump
                isJump -> table.mmJump
                key == 0 -> table.ppStitch
                key == 1 -> table.pmStitch
                key == 2 -> table.mpStitch
                else -> table.mmStitch
            }
            val op = pickOp(pair, key)
            val b1 = encodeAxis(abs(dySigned), isY = true)
            val b2 = encodeAxis(abs(dxSigned), isY = false)
            val isNullPayload = (b1 == biasY && b2 == biasX) || (b1 == biasX && b2 == biasY)
            out.add(op.toByte())
            out.add(b1.toByte())
            out.add(b2.toByte())
            if (!isNullPayload) {
                if (!isJump) hasStitchesBefore = true
                if (hasStitchesBefore || !isJump) {
                    expected.add(ExpectedStep(dxSigned, dySigned, if (isJump) StitchType.JUMP else StitchType.STITCH, colorIndex))
                }
            }
        }

        fun addNullMove(isJump: Boolean = false) {
            val op = if (isJump) table.ppJump.first else table.ppStitch.first
            val b1 = biasY
            val b2 = biasX
            cb = if (cb == biasY) biasX else biasY
            cb = if (cb == biasY) biasX else biasY
            out.add(op.toByte())
            out.add(b1.toByte())
            out.add(b2.toByte())
        }

        fun addSequin(indexMod: Int) {
            val op = if (indexMod % 2 == 0) table.sequins.first else table.sequins.second
            val cur = cb
            val next = if (cur == biasY) biasX else biasY
            cb = cur // two short flips preserve cb
            out.add(op.toByte())
            out.add(cur.toByte())
            out.add(next.toByte())
            if (hasStitchesBefore) {
                expected.add(ExpectedStep(0, 0, StitchType.SEQUIN, colorIndex))
            }
        }

        fun addColorChange() {
            val cur = cb
            val next = if (cur == biasY) biasX else biasY
            cb = cur // two short flips preserve cb
            out.add(table.colorChange.toByte())
            out.add(cur.toByte())
            out.add(next.toByte())
            if (hasStitchesBefore) {
                colorIndex++
                expected.add(ExpectedStep(0, 0, StitchType.COLOR_CHANGE, colorIndex))
            }
        }

        fun finish(withEndRun: Boolean = true, trailerBytes: Int = 0): ByteArray {
            if (withEndRun) {
                out.add(table.eofOp.toByte())
                val first = cb
                val second = if (first == biasY) biasX else biasY
                repeat(4) {
                    out.add(first.toByte())
                    out.add(second.toByte())
                }
            }
            if (trailerBytes > 0) {
                repeat(trailerBytes) { idx -> out.add((0x41 + (idx % 20)).toByte()) }
            }
            return prefix + out.toByteArray()
        }
    }

    /** Populates asymmetric 4-quadrant motif + cancelling jump pairs so Stage D & Stage E calibrate with >2x margin. */
    private fun populateCalibrationBaseline(enc: StreamEncoder, includeColorChange: Boolean = true, sequins: Int = 60) {
        repeat(8) { round ->
            val d = 3 + (round % 5)
            enc.addMove(+12 + d, +4, isJump = false)
            enc.addMove(+12 + d, +4, isJump = false)
            enc.addMove(+6, -10 - d, isJump = false)
            enc.addMove(+6, -10 - d, isJump = false)
            enc.addMove(-9 - d, +8 + d, isJump = false)
            enc.addMove(-9 - d, +8 + d, isJump = false)
            enc.addMove(-9 - d, -2, isJump = false)
            enc.addMove(-9 - d, -2, isJump = false)
        }
        if (includeColorChange) enc.addColorChange()
        repeat(sequins) { i -> enc.addSequin(i) }

        // Paired cancelling jumps (++ <-> -- and +- <-> -+) with mixed 60 <-> 61 crossover + long-long pairs
        for ((sx, sy) in listOf(1 to 1, -1 to -1, 1 to -1, -1 to 1)) {
            enc.addMove(sx * 60, sy * 2, isJump = true)
            enc.addMove(sx * 61, sy * 2, isJump = true)
            enc.addMove(sx * 65, sy * 2, isJump = true)
            enc.addMove(sx * 65, sy * 2, isJump = true)
        }
    }

    // -------------------------------------------------------------------------
    // Minimal JSON reader for samples/manifest.json (zero external test dependencies)
    // -------------------------------------------------------------------------
    private class JsonParser(private val s: String) {
        private var pos = 0

        fun parseValue(): Any? {
            skipWs()
            return when (val ch = peek()) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't', 'f' -> parseBoolean()
                'n' -> parseNull()
                '-', in '0'..'9' -> parseNumber()
                else -> error("Unexpected JSON char '$ch' at $pos")
            }
        }

        @Suppress("UNCHECKED_CAST")
        fun parseObject(): Map<String, Any?> {
            expect('{')
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (peek() == '}') {
                pos++; return map
            }
            while (true) {
                skipWs()
                val k = parseString()
                skipWs(); expect(':')
                val v = parseValue()
                map[k] = v
                skipWs()
                when (peek()) {
                    ',' -> pos++
                    '}' -> { pos++; return map }
                    else -> error("Expected ',' or '}' at $pos")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            val list = ArrayList<Any?>()
            skipWs()
            if (peek() == ']') {
                pos++; return list
            }
            while (true) {
                list.add(parseValue())
                skipWs()
                when (peek()) {
                    ',' -> pos++
                    ']' -> { pos++; return list }
                    else -> error("Expected ',' or ']' at $pos")
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                if (c == '"') return sb.toString()
                if (c == '\\') sb.append(s[pos++]) else sb.append(c)
            }
            error("Unterminated JSON string")
        }

        private fun parseBoolean(): Boolean = if (s.startsWith("true", pos)) {
            pos += 4; true
        } else {
            pos += 5; false
        }

        private fun parseNull(): Any? {
            pos += 4; return null
        }

        private fun parseNumber(): Number {
            val start = pos
            if (s[pos] == '-') pos++
            while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
            val raw = s.substring(start, pos)
            return if ('.' in raw) raw.toDouble() else raw.toLong()
        }

        private fun skipWs() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        private fun peek(): Char = s[pos]
        private fun expect(ch: Char) {
            require(s[pos] == ch) { "Expected '$ch' got '${s[pos]}' at $pos" }
            pos++
        }
    }

    // -------------------------------------------------------------------------
    // 1. Rejection & Guard tests
    // -------------------------------------------------------------------------

    @Test(expected = UnrecognizedDheException::class)
    fun `rejects file smaller than minimum valid DHE length`() {
        DheParser.parse("short.dhe", ByteArray(100))
    }

    @Test
    fun `guard test ensures DheParser contains zero sample fallback constants`() {
        val src = findDheParserSourceFile().readText()
        val forbidden = listOf(
            "DEFAULT_MOVE_SPECS",
            "DEFAULT_INITIAL_BIAS",
            "fallbackProfile",
            "parseWithLegacyFallback"
        )
        for (token in forbidden) {
            assertFalse("Forbidden token '$token' found in DheParser.kt", src.contains(token))
        }
    }

    // -------------------------------------------------------------------------
    // 2. Manifest-driven real samples + complete CSV row verification
    // -------------------------------------------------------------------------

    @Test
    @Suppress("UNCHECKED_CAST")
    fun `manifest real samples decode with Verified confidence and match reference CSVs`() {
        val manifestFile = requireSampleFile("manifest.json")
        val root = JsonParser(manifestFile.readText()).parseObject()
        val samples = root["samples"] as List<Map<String, Any?>>
        assertEquals(6, samples.size)

        for (entry in samples) {
            val id = entry["id"] as String
            val relFile = entry["file"] as String
            val file = requireSampleFile(relFile)
            val design = DheParser.parseWithReport(file.name, file.readBytes())

            val expectedCounts = entry["expectedCounts"] as Map<String, Any?>
            assertEquals("$id normalStitchCount", (expectedCounts["normalStitches"] as Number).toInt(), design.normalStitchCount)
            assertEquals("$id jumpCount", (expectedCounts["jumps"] as Number).toInt(), design.jumpCount)
            assertEquals("$id specialCount", (expectedCounts["sequins"] as Number).toInt(), design.specialCount)
            assertEquals("$id colorChangeCount", (expectedCounts["colorChanges"] as Number).toInt(), design.colorChangeCount)

            val expectedBounds = entry["expectedBoundsMm"] as Map<String, Any?>
            assertEquals("$id widthMm", (expectedBounds["width"] as Number).toFloat(), design.bounds.widthMm, 0.2f)
            assertEquals("$id heightMm", (expectedBounds["height"] as Number).toFloat(), design.bounds.heightMm, 0.2f)

            val expectedOffsets = entry["expectedOffsets"] as Map<String, Any?>
            val report = design.report
            assertEquals("$id confidence", DecodeConfidence.Verified, report.confidence)
            assertTrue("$id longOffsetsCalibrated", report.longOffsetsCalibrated)
            assertEquals("$id longSubA", (expectedOffsets["longSubA"] as Number).toInt(), report.longSubA)
            assertEquals("$id longSubB", (expectedOffsets["longSubB"] as Number).toInt(), report.longSubB)
            assertTrue("$id hasEndRun", report.hasEndRun)
            assertEquals("$id phaseChecksum", true, report.biasPhaseChecksumPassed)
            assertTrue("$id alternation >= 0.99", report.alternationRate >= 0.99f)
            assertTrue("$id directionMargin >= 1.35x", report.directionMargin >= 1.35f)

            val relCsv = entry["referenceCsv"] as String?
            if (relCsv != null) {
                val csvFile = requireSampleFile(relCsv)
                val csvLines = csvFile.readLines().drop(1)
                assertEquals("$id csvRows", (entry["csvRows"] as Number).toInt(), csvLines.size)

                val knownDiffs = entry["knownCsvDifferences"] as Map<String, Any?>?
                val expectedTrailingExtra = (knownDiffs?.get("extraTrailingCsvRows") as Number?)?.toInt() ?: 0
                val expectedYDiffRows = (knownDiffs?.get("yUnitDiffRows") as Number?)?.toInt() ?: 0

                val nonSequin = design.stitches.filter { it.type != StitchType.SEQUIN }
                val startX = csvLines[0].split(',')[1].toFloat()
                val startY = csvLines[0].split(',')[2].toFloat()
                val rowsToCompare = csvLines.size - 1 - expectedTrailingExtra
                if (expectedTrailingExtra > 0) {
                    assertEquals("$id nonSequin count matches trimmed CSV", rowsToCompare, nonSequin.size)
                }

                var yUnitDiffCount = 0
                for (i in 1..rowsToCompare) {
                    val cols = csvLines[i].split(',')
                    val prevCols = csvLines[i - 1].split(',')
                    val cDx = cols[1].toFloat() - prevCols[1].toFloat()
                    val cDy = -(cols[2].toFloat() - prevCols[2].toFloat())
                    val cType = cols[3]
                    val cColorIdx = cols[4].toInt()
                    val pt = nonSequin[i - 1]
                    val pDx = if (i == 1) pt.x else pt.x - nonSequin[i - 2].x
                    val pDy = if (i == 1) pt.y else pt.y - nonSequin[i - 2].y
                    val expectedType = when (cType) {
                        "normal" -> StitchType.STITCH
                        "jump" -> StitchType.JUMP
                        "colorChange" -> StitchType.COLOR_CHANGE
                        else -> error("Unexpected CSV type $cType")
                    }

                    assertEquals("$id Type mismatch at CSV row $i", expectedType, pt.type)
                    assertEquals("$id Color index mismatch at CSV row $i", cColorIdx, pt.colorIndex)
                    assertEquals("$id dX mismatch at CSV row $i", cDx, pDx, 0.05f)
                    if (abs(cDy - pDy) > 0.05f) {
                        if (expectedYDiffRows > 0 && abs(abs(cDy - pDy) - 0.2f) < 0.05f) {
                            yUnitDiffCount++
                        } else {
                            fail("$id dY mismatch at CSV row $i: expected=$cDy actual=$pDy")
                        }
                    }
                    // Also check cumulative X/Y when no prior known Y diff shifts total
                    if (expectedYDiffRows == 0) {
                        assertEquals("$id X mismatch at CSV row $i", cols[1].toFloat() - startX, pt.x, 0.15f)
                        assertEquals("$id Y mismatch at CSV row $i", -(cols[2].toFloat() - startY), pt.y, 0.15f)
                    }
                }
                assertEquals("$id known 0.1mm Y-diff rows", expectedYDiffRows, yUnitDiffCount)
            }
        }
    }

    @Test
    fun `6-PATTA matches path lengths, palette fallback cycle, and PDF #0080FF color`() {
        val sampleFile = requireSampleFile("6-PATTA ++/6-PATTA ++.DHE")
        val design = DheParser.parse(sampleFile.name, sampleFile.readBytes())
        val nonSequin = design.stitches.filter { it.type != StitchType.SEQUIN }

        var prevX = 0f; var prevY = 0f
        var totalJumpMm = 0.0; var longestJumpMm = 0f; var totalStitchMm = 0.0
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
            prevX = pt.x; prevY = pt.y
        }
        assertEquals(815.3f, (totalJumpMm / 10.0).toFloat(), 0.1f)
        assertEquals(7.0f, longestJumpMm, 0.1f)
        assertEquals(695.1f, (totalStitchMm / 1000.0).toFloat(), 0.1f)

        val colorChanges = nonSequin.filter { it.type == StitchType.COLOR_CHANGE }
        assertEquals(47, colorChanges.size)
        assertEquals(Color(0x00, 0xCE, 0xD1), colorChanges[19].color)
        assertEquals(Color(0x00, 0x80, 0xFF), colorChanges[30].color)
        assertEquals(Color(0x00, 0xCE, 0xD1), colorChanges[34].color)
    }

    // -------------------------------------------------------------------------
    // 3. Synthetic pipeline tests (no legacy fallback!)
    // -------------------------------------------------------------------------

    @Test
    fun `synthetic null movement payload emits no point while color change does`() {
        val black = Color(0x00, 0x00, 0x00)
        val red = Color(0xFF, 0x00, 0x00)
        val enc = StreamEncoder(standardTestTable, biasY = 35, biasX = 41, subA = 37, subB = 38, colors = listOf(black, red))
        populateCalibrationBaseline(enc, includeColorChange = false)

        val beforeCC = enc.expected.count { it.type == StitchType.STITCH }
        enc.addNullMove(isJump = false) // must emit 0 points
        enc.addNullMove(isJump = true)  // must emit 0 points
        enc.addColorChange()            // must emit 1 COLOR_CHANGE
        enc.addMove(2, 3, isJump = false)
        enc.addMove(-1, 2, isJump = false)

        val design = DheParser.parse("null_synthetic.dhe", enc.finish())
        assertEquals(beforeCC + 2, design.normalStitchCount)
        assertEquals(1, design.colorChangeCount)
        val cc = design.stitches.first { it.type == StitchType.COLOR_CHANGE }
        assertEquals(1, cc.colorIndex)
        assertEquals(red, cc.color)
    }

    @Test
    fun `locates stream when shifted away from 0x0538 via Stage A upward scan`() {
        val enc = StreamEncoder(
            standardTestTable,
            biasY = 48,
            biasX = 39,
            subA = 39,
            subB = 30,
            streamStart = 0x0568
        )
        populateCalibrationBaseline(enc)
        val bytes = enc.finish()

        val design = DheParser.parse("shifted_start.dhe", bytes)
        assertEquals(0x0568, design.streamStartOffset)
        assertEquals(DecodeConfidence.Verified, design.report.confidence)
        assertEquals(enc.expected.count { it.type == StitchType.STITCH }, design.normalStitchCount)
    }

    // -------------------------------------------------------------------------
    // 4. All 9 Mutation Tests (applied in memory to 154_TOP and 130_TOP)
    // -------------------------------------------------------------------------

    @Test
    fun `mutation header gap wipe or swap 0x100-0x537 produces identical output`() {
        for (rel in listOf("154 TOP__/154_TOP____.DHE", "130 TOP_HALKI/130_TOP_HALKI.DHE")) {
            val origBytes = requireSampleFile(rel).readBytes()
            val baseline = DheParser.parseWithReport(rel, origBytes)

            val zeroed = origBytes.copyOf()
            for (i in 0x100..0x527) zeroed[i] = 0
            for (i in 0x528..0x537) zeroed[i] = 0xAA.toByte()
            val mutatedZero = DheParser.parseWithReport("mut_zero_$rel", zeroed)
            assertDesignsEqual(baseline, mutatedZero)

            val swapped = origBytes.copyOf()
            for (i in 0x100 until 0x537 step 2) {
                val t = swapped[i]; swapped[i] = swapped[i + 1]; swapped[i + 1] = t
            }
            val mutatedSwap = DheParser.parseWithReport("mut_swap_$rel", swapped)
            assertDesignsEqual(baseline, mutatedSwap)
        }
    }

    @Test
    fun `mutation tail wiped decodes identically to baseline`() {
        for ((rel, tailBytes) in listOf(
            "154 TOP__/154_TOP____.DHE" to 24,
            "130 TOP_HALKI/130_TOP_HALKI.DHE" to 16
        )) {
            val origBytes = requireSampleFile(rel).readBytes()
            val baseline = DheParser.parseWithReport(rel, origBytes)

            val wiped = origBytes.copyOf()
            for (i in (wiped.size - tailBytes) until wiped.size) wiped[i] = 0
            val mutated = DheParser.parseWithReport("mut_notail_$rel", wiped)

            assertEquals(baseline.normalStitchCount, mutated.normalStitchCount)
            assertEquals(baseline.jumpCount, mutated.jumpCount)
            assertEquals(baseline.specialCount, mutated.specialCount)
            assertEquals(baseline.bounds.widthMm, mutated.bounds.widthMm, 0.05f)
            assertEquals(baseline.bounds.heightMm, mutated.bounds.heightMm, 0.05f)
        }
    }

    @Test
    fun `mutation 40 percent prefix cut with no tail matches baseline prefix geometry`() {
        for (rel in listOf("154 TOP__/154_TOP____.DHE", "130 TOP_HALKI/130_TOP_HALKI.DHE")) {
            val origBytes = requireSampleFile(rel).readBytes()
            val baseline = DheParser.parseWithReport(rel, origBytes)
            val streamLen = origBytes.size - DheFormat.PREFERRED_STREAM_START
            val cutSize = DheFormat.PREFERRED_STREAM_START + ((streamLen * 40) / 100 / 3) * 3
            val prefixBytes = origBytes.copyOf(cutSize)

            val prefixDesign = DheParser.parseWithReport("mut_40pct_$rel", prefixBytes)
            assertTrue(prefixDesign.stitches.size > 1000)
            // When 40% cut lacks long jumps (or calibrates), geometry of short/calibrated prefix matches baseline
            assertFalse(prefixDesign.report.confidence is DecodeConfidence.Unrecognized)
            val checkCount = minOf(prefixDesign.stitches.size, baseline.stitches.size) - 5
            for (k in 0 until checkCount) {
                assertEquals(baseline.stitches[k].type, prefixDesign.stitches[k].type)
                if (prefixDesign.report.longOffsetsCalibrated && prefixDesign.report.longSubA == baseline.report.longSubA) {
                    assertEquals("X at $k ($rel)", baseline.stitches[k].x, prefixDesign.stitches[k].x, 0.05f)
                    assertEquals("Y at $k ($rel)", baseline.stitches[k].y, prefixDesign.stitches[k].y, 0.05f)
                }
            }
        }
    }

    @Test
    fun `mutation constant opcode shift -3 and +1 produces identical output`() {
        // Check opcode shift across 154_TOP (min op 0x73, max op 0xFE -> -3/+1 stay inside 0x70..0xFF)
        val orig154 = requireSampleFile("154 TOP__/154_TOP____.DHE").readBytes()
        val baseline = DheParser.parseWithReport("154_base", orig154)
        for (delta in listOf(-3, +1)) {
            val shifted = shiftAllOpcodes(orig154, delta)
            val decoded = DheParser.parseWithReport("154_shift_$delta", shifted)
            assertDesignsEqual(baseline, decoded)
        }
        // Check 130_TOP (min op 0x70, max op 0xFE -> delta +1 stays inside 0x71..0xFF; use -2 only if >= 0x70)
        val orig130 = requireSampleFile("130 TOP_HALKI/130_TOP_HALKI.DHE").readBytes()
        val base130 = DheParser.parseWithReport("130_base", orig130)
        val shifted130 = shiftAllOpcodes(orig130, +1)
        assertDesignsEqual(base130, DheParser.parseWithReport("130_shift_+1", shifted130))
    }

    private fun shiftAllOpcodes(bytes: ByteArray, delta: Int): ByteArray {
        val copy = bytes.copyOf()
        val by = copy[DheFormat.PREFERRED_STREAM_START + 1].toInt() and 0xFF
        val bx = copy[DheFormat.PREFERRED_STREAM_START + 2].toInt() and 0xFF
        var i = DheFormat.PREFERRED_STREAM_START
        while (i + 2 < copy.size) {
            val op = copy[i].toInt() and 0xFF
            val b1 = copy[i + 1].toInt() and 0xFF
            val b2 = copy[i + 2].toInt() and 0xFF
            if (op == 0 && b1 == 0 && b2 == 0) break
            copy[i] = ((op + delta).coerceIn(DheFormat.HEAD_MIN_OPCODE, 0xFF)).toByte()
            // Do not shift alternating bias bytes inside the end-of-file run or trailer
            if (op >= DheFormat.HEAD_MIN_OPCODE && i + 6 < copy.size &&
                (b1 == by || b1 == bx) && (b2 == by || b2 == bx) && b1 != b2 &&
                (copy[i + 3].toInt() and 0xFF) == b1 && (copy[i + 4].toInt() and 0xFF) == b2
            ) {
                break
            }
            i += 3
        }
        return copy
    }

    @Test
    fun `mutation alternate ++ jump as first record decodes identically to baseline`() {
        val cases = listOf(
            "154 TOP__/154_TOP____.DHE" to 0xA7,
            "130 TOP_HALKI/130_TOP_HALKI.DHE" to 0xB3
        )
        for ((rel, altJump) in cases) {
            val origBytes = requireSampleFile(rel).readBytes()
            val baseline = DheParser.parseWithReport(rel, origBytes)
            val mut = origBytes.copyOf()
            mut[DheFormat.PREFERRED_STREAM_START] = altJump.toByte()
            assertDesignsEqual(baseline, DheParser.parseWithReport("alt_anch_$rel", mut))
        }
    }

    @Test
    fun `mutation corrupted head bias byte is never Verified with wrong render`() {
        for (rel in listOf("154 TOP__/154_TOP____.DHE", "130 TOP_HALKI/130_TOP_HALKI.DHE")) {
            val origBytes = requireSampleFile(rel).readBytes()
            val mut = origBytes.copyOf()
            val by = mut[DheFormat.PREFERRED_STREAM_START + 1].toInt() and 0xFF
            val bx = mut[DheFormat.PREFERRED_STREAM_START + 2].toInt() and 0xFF
            var corrupt = (by + 1) % DheFormat.COORD_MODULUS
            if (corrupt == bx) corrupt = (corrupt + 1) % DheFormat.COORD_MODULUS
            mut[DheFormat.PREFERRED_STREAM_START + 1] = corrupt.toByte()

            try {
                val res = DheParser.parseWithReport("mut_bias_$rel", mut)
                assertTrue(
                    "Expected LowConfidence when head bias corrupted ($rel), got ${res.report.confidence}",
                    res.report.confidence is DecodeConfidence.LowConfidence
                )
            } catch (_: UnrecognizedDheException) {
                // Rejecting as Unrecognized is also acceptable.
            }
        }
    }

    @Test
    fun `mutation non-++ opcode in first record never produces Verified wrong render`() {
        val cases = listOf(
            "154 TOP__/154_TOP____.DHE" to 0x9E, // -+ stitch
            "130 TOP_HALKI/130_TOP_HALKI.DHE" to 0xD3 // -- stitch
        )
        for ((rel, badOp) in cases) {
            val origBytes = requireSampleFile(rel).readBytes()
            val baseline = DheParser.parseWithReport(rel, origBytes)
            val mut = origBytes.copyOf()
            mut[DheFormat.PREFERRED_STREAM_START] = badOp.toByte()
            try {
                val res = DheParser.parseWithReport("mut_badop_$rel", mut)
                val identicalBounds = abs(res.bounds.widthMm - baseline.bounds.widthMm) < 0.2f &&
                    abs(res.bounds.heightMm - baseline.bounds.heightMm) < 0.2f
                assertTrue(
                    "Expected LowConfidence or identical bounds on non-++ head opcode",
                    res.report.confidence is DecodeConfidence.LowConfidence || identicalBounds
                )
            } catch (_: UnrecognizedDheException) {
                // Acceptable
            }
        }
    }

    @Test
    fun `mutation 30 random bytes injected in stream triggers LowConfidence without crash`() {
        val rng = Random(42)
        for (rel in listOf("154 TOP__/154_TOP____.DHE", "130 TOP_HALKI/130_TOP_HALKI.DHE")) {
            val mut = requireSampleFile(rel).readBytes().copyOf()
            val start = DheFormat.PREFERRED_STREAM_START + 300 * 3
            for (k in 0 until 30) {
                mut[start + k] = rng.nextInt(0x01, 0xFF).toByte()
            }
            val res = DheParser.parseWithReport("mut_30noise_$rel", mut)
            assertTrue(
                "Expected LowConfidence after 30 random bytes ($rel), got ${res.report.confidence}",
                res.report.confidence is DecodeConfidence.LowConfidence
            )
            assertTrue(res.stitches.isNotEmpty())
        }
    }

    @Test
    fun `rejects DST file renamed to dhe, random bytes, empty, and tiny inputs`() {
        // Minimal Tajima .dst fixture (512-byte ASCII header starting with "LA:" + DST stitch triplets)
        val dst = ByteArray(2048) { 0x20 }
        "LA:TESTDST         \rST:   500\rCO:  0\r".encodeToByteArray().copyInto(dst, 0)
        for (i in 512 until dst.size step 3) {
            dst[i] = 0x05; dst[i + 1] = 0x0A; dst[i + 2] = 0x03
        }
        val rng = Random(99)
        val noise = ByteArray(4096) { rng.nextInt(0, 256).toByte() }

        for ((label, payload) in listOf(
            "fake.dst.dhe" to dst,
            "random.dhe" to noise,
            "empty.dhe" to ByteArray(0),
            "tiny.dhe" to ByteArray(32) { 0x7A }
        )) {
            try {
                DheParser.parseWithReport(label, payload)
                fail("Expected UnrecognizedDheException for $label")
            } catch (_: UnrecognizedDheException) {
                // expected
            }
        }
    }

    // -------------------------------------------------------------------------
    // 5. Randomized Synthetic Round-Trip (>= 220 seeds)
    // -------------------------------------------------------------------------

    @Test
    fun `randomized synthetic round-trip passes across 220 diverse seeds`() {
        for (seed in 1..220) {
            val rng = Random(seed * 7919)
            val biasY = rng.nextInt(1, 59)
            var biasX = rng.nextInt(1, 59)
            if (biasX == biasY) biasX = (biasY % 58) + 2

            val subA = rng.nextInt(12, 47)
            var subB = rng.nextInt(12, 47)
            if (abs(subA - subB) > 20) subB = subA + rng.nextInt(-8, 9)

            // Allocate distinct opcodes obeying F10/F11 + random shuffle of slots >= 0x62
            val pool = (0x64..0xFA step 2).shuffled(rng).iterator()
            val pp0 = pool.next(); val pp1 = pool.next()
            val pm0 = pool.next(); val pm1 = pool.next()
            val mp0 = pool.next(); val mp1 = pool.next()
            val mm0 = pool.next(); val mm1 = pool.next()
            val detJ0 = pool.next(); val detJ1 = pool.next()
            val seq0 = pool.next(); val seq1 = pool.next()
            val ccOp = pool.next()
            val eofOp = pool.next()

            val table = OpcodeTable(
                ppStitch = pp0 to pp1,
                pmStitch = pm0 to pm1,
                mpStitch = mp0 to mp1,
                mmStitch = mm0 to mm1,
                ppJump = (pp0 + 1) to (pp1 + 1),
                pmJump = detJ0 to detJ1, // detached +- jump pair (F11)
                mpJump = (mp0 + 1) to (mp1 + 1),
                mmJump = (mm0 + 1) to (mm1 + 1),
                sequins = seq0 to seq1,
                colorChange = ccOp,
                eofOp = eofOp
            )

            val enc = StreamEncoder(
                table = table,
                biasY = biasY,
                biasX = biasX,
                subA = subA,
                subB = subB
            )

            // Balanced 4-quadrant motif with F10 `--` self-loops & clean >2x area minimum
            repeat(8 + (seed % 5)) { step ->
                val d = rng.nextInt(3, 8)
                enc.addMove(+12 + d, +4, isJump = false)
                enc.addMove(+12 + d, +4, isJump = false)
                enc.addMove(+6, -10 - d, isJump = false)
                enc.addMove(+6, -10 - d, isJump = false)
                enc.addMove(-9 - d, +8 + d, isJump = false)
                enc.addMove(-9 - d, +8 + d, isJump = false)
                enc.addMove(-9 - d, -2, isJump = false)
                enc.addMove(-9 - d, -2, isJump = false)
                if (rng.nextInt(4) == 0 && step > 0) enc.addNullMove()
            }
            repeat(52 + (seed % 15)) { idx -> enc.addSequin(idx) }
            if (seed % 3 != 0) enc.addColorChange()

            // Paired cancelling jumps (++ <-> -- and +- <-> -+), mixed 60 <-> 61 crossover, and consecutive pairs
            for ((sx, sy) in listOf(1 to 1, -1 to -1, 1 to -1, -1 to 1)) {
                val j1 = rng.nextInt(62, 68)
                enc.addMove(sx * 60, sy * 2, isJump = true)
                enc.addMove(sx * 61, sy * 2, isJump = true)
                enc.addMove(sx * j1, sy * 2, isJump = true)
                enc.addMove(sx * j1, sy * 2, isJump = true)
            }

            val withEndRun = seed % 5 != 0
            val trailerLen = if (withEndRun && seed % 2 == 0) 21 else 0
            val bytes = enc.finish(withEndRun = withEndRun, trailerBytes = trailerLen)

            val design = DheParser.parseWithReport("synth_seed_$seed.dhe", bytes)
            assertFalse("Seed $seed Unrecognized: ${design.report}", design.report.confidence is DecodeConfidence.Unrecognized)
            assertEquals("Seed $seed stitch size", enc.expected.size, design.stitches.size)

            var expX = 0f; var expY = 0f
            for (k in enc.expected.indices) {
                val exp = enc.expected[k]
                val act = design.stitches[k]
                assertEquals("Seed $seed type[$k]", exp.type, act.type)
                assertEquals("Seed $seed color[$k]", exp.colorIndex, act.colorIndex)
                expX += exp.dx * 0.1f
                expY -= exp.dy * 0.1f
                assertEquals("Seed $seed x[$k]", expX, act.x, 0.05f)
                assertEquals("Seed $seed y[$k]", expY, act.y, 0.05f)
            }
        }
    }

    private fun assertDesignsEqual(a: DheDesign, b: DheDesign) {
        assertEquals(a.normalStitchCount, b.normalStitchCount)
        assertEquals(a.jumpCount, b.jumpCount)
        assertEquals(a.specialCount, b.specialCount)
        assertEquals(a.colorChangeCount, b.colorChangeCount)
        assertEquals(a.bounds.widthMm, b.bounds.widthMm, 0.01f)
        assertEquals(a.bounds.heightMm, b.bounds.heightMm, 0.01f)
        assertEquals(a.stitches.size, b.stitches.size)
        for (i in a.stitches.indices) {
            assertEquals(a.stitches[i].type, b.stitches[i].type)
            assertEquals(a.stitches[i].colorIndex, b.stitches[i].colorIndex)
            assertEquals(a.stitches[i].x, b.stitches[i].x, 0.01f)
            assertEquals(a.stitches[i].y, b.stitches[i].y, 0.01f)
        }
    }
}
