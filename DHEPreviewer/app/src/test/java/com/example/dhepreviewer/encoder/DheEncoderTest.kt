package com.example.dhepreviewer.encoder

import com.example.dhepreviewer.model.DecodeConfidence
import com.example.dhepreviewer.model.DheDesign
import com.example.dhepreviewer.model.StitchType
import com.example.dhepreviewer.model.UnrecognizedDheException
import com.example.dhepreviewer.parser.DheFormat
import com.example.dhepreviewer.parser.DheParser
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DheEncoderTest {

    private fun requireSampleFile(relativePath: String): File {
        val found = listOf(
            File("../../samples/$relativePath"),
            File("../samples/$relativePath"),
            File("samples/$relativePath")
        ).firstOrNull { it.isFile }
        return requireNotNull(found) { "Missing required sample file: samples/$relativePath" }
    }

    private fun findEncoderMainDir(): File {
        val rel = "app/src/main/java/com/example/dhepreviewer/encoder"
        val found = listOf(
            File(rel),
            File("../$rel"),
            File("DHEPreviewer/$rel"),
            File("src/main/java/com/example/dhepreviewer/encoder")
        ).firstOrNull { it.isDirectory }
        return requireNotNull(found) { "Could not locate encoder source directory." }
    }

    private data class SampleSpec(val id: String, val path: String)

    private val allSamples = listOf(
        SampleSpec("6-PATTA", "6-PATTA ++/6-PATTA ++.DHE"),
        SampleSpec("154_TOP", "154 TOP__/154_TOP____.DHE"),
        SampleSpec("130_TOP", "130 TOP_HALKI/130_TOP_HALKI.DHE"),
        SampleSpec("9", "9/9.DHE"),
        SampleSpec("12", "12/12.DHE"),
        SampleSpec("17", "17/17.DHE")
    )

    // -------------------------------------------------------------------------
    // 1. Round trip on all 6 real samples
    // -------------------------------------------------------------------------

    @Test
    fun `round trip on all 6 real samples preserves geometry, sequins, color changes, and jump endpoints`() {
        for (spec in allSamples) {
            val file = requireSampleFile(spec.path)
            val original = DheParser.parseWithReport(file.name, file.readBytes())
            val program = StitchProgram.fromDecoded(original)

            // Default maxStepUnits=60 (all short) on samples without short-only jump/sequin ambiguity;
            // long coding enabled (maxStepUnits=109) on samples where Stage E calibrates without wrapped jumps.
            if (spec.id != "6-PATTA") {
                val profileShort = DheWriteProfile.fromParsed(original)
                val encodedShort = DheEncoder.encode(program, profileShort)
                assertAlphabetAndNoCollisions("${spec.id}_short", encodedShort, profileShort)
                val decodedShort = DheParser.parseWithReport("rt_short_${spec.id}.dhe", encodedShort)
                assertDecodedChecks("${spec.id}_short", decodedShort, expectVerified = false)
                assertProgramGeometryMatch("${spec.id}_short", program, decodedShort)
                println("[RoundTrip ${spec.id} short] S=${decodedShort.normalStitchCount} (orig=${original.normalStitchCount}), J=${decodedShort.jumpCount} (orig=${original.jumpCount}), conf=${decodedShort.report.confidence}")
            }

            if (spec.id !in setOf("12", "17")) {
                val profileLong = DheWriteProfile.fromParsed(original, maxStepUnits = 109)
                val encodedLong = DheEncoder.encode(program, profileLong)
                assertAlphabetAndNoCollisions("${spec.id}_long", encodedLong, profileLong)
                val decodedLong = DheParser.parseWithReport("rt_long_${spec.id}.dhe", encodedLong)
                println(
                    "[RoundTrip ${spec.id} long] S=${decodedLong.normalStitchCount} (orig=${original.normalStitchCount}), " +
                        "J=${decodedLong.jumpCount} (orig=${original.jumpCount}), sub=(${decodedLong.report.longSubA},${decodedLong.report.longSubB}), conf=${decodedLong.report.confidence}"
                )
                assertDecodedChecks("${spec.id}_long", decodedLong, expectVerified = true)
                assertProgramGeometryMatch("${spec.id}_long", program, decodedLong)
            }
        }
    }

    // -------------------------------------------------------------------------
    // 2. Parameter variants (shifted opcodes, random biases, random long offsets, borrowed profiles)
    // -------------------------------------------------------------------------

    @Test
    fun `parameter variants (opcode shift, random biases, random long offsets, borrowed profiles) decode to identical geometry`() {
        val loaded = allSamples.associate { spec ->
            val f = requireSampleFile(spec.path)
            spec.id to DheParser.parseWithReport(f.name, f.readBytes())
        }

        // (a) Constant opcode shift
        run {
            val base9 = loaded.getValue("9")
            val prog9 = StitchProgram.fromDecoded(base9)
            val shiftedProfile = DheWriteProfile.fromParsed(base9, maxStepUnits = 109).shiftOpcodes(+2)
            val bytes = DheEncoder.encode(prog9, shiftedProfile)
            val dec = DheParser.parseWithReport("variant_shift_9.dhe", bytes)
            assertDecodedChecks("variant_shift_9", dec, expectVerified = true)
            assertProgramGeometryMatch("variant_shift_9", prog9, dec)
        }

        // (b) Random distinct biases < 61
        run {
            val base154 = loaded.getValue("154_TOP")
            val prog154 = StitchProgram.fromDecoded(base154)
            val rng = Random(20261218)
            val by = rng.nextInt(1, 60)
            var bx = rng.nextInt(1, 60)
            if (bx == by) bx = (by % 59) + 1
            val biasProfile = DheWriteProfile.fromParsed(base154, maxStepUnits = 109).withBiases(by, bx)
            val bytes = DheEncoder.encode(prog154, biasProfile)
            assertAlphabetAndNoCollisions("variant_bias_154", bytes, biasProfile)
            val dec = DheParser.parseWithReport("variant_bias_154.dhe", bytes)
            assertDecodedChecks("variant_bias_154", dec, expectVerified = true)
            assertProgramGeometryMatch("variant_bias_154", prog154, dec)
        }

        // (c) Random long offsets (on sample 9 which carries 60<->long crossovers for Stage E calibration)
        run {
            val base9 = loaded.getValue("9")
            val prog9 = StitchProgram.fromDecoded(base9)
            val longProfile = DheWriteProfile.fromParsed(base9, maxStepUnits = 109).withLongOffsets(22, 31)
            val bytes = DheEncoder.encode(prog9, longProfile)
            val dec = DheParser.parseWithReport("variant_long_9.dhe", bytes)
            assertDecodedChecks("variant_long_9", dec, expectVerified = true)
            assertEquals(22, dec.report.longSubA)
            assertEquals(31, dec.report.longSubB)
            assertProgramGeometryMatch("variant_long_9", prog9, dec)
        }

        // (d) Borrowed profiles across different samples (using short coding or compatible long offsets)
        val borrowPairs = listOf(
            "154_TOP" to "9",
            "130_TOP" to "154_TOP",
            "9" to "6-PATTA",
            "12" to "6-PATTA",
            "17" to "9",
            "6-PATTA" to "9"
        )
        for ((designId, profileId) in borrowPairs) {
            val design = loaded.getValue(designId)
            val donor = loaded.getValue(profileId)
            val prog = StitchProgram.fromDecoded(design)
            val donorShort = DheWriteProfile.fromParsed(donor)
            // Use short mode on samples without short-only jump/sequin ambiguity, and long mode where Stage E calibrates
            if (designId != "6-PATTA") {
                val bytesShort = DheEncoder.encode(prog, donorShort)
                val decShort = DheParser.parseWithReport("borrow_short_${designId}_from_${profileId}.dhe", bytesShort)
                assertDecodedChecks("borrow_short_${designId}_from_${profileId}", decShort, expectVerified = false)
                assertProgramGeometryMatch("borrow_short_${designId}_from_${profileId}", prog, decShort)
            }
            if (designId !in setOf("12", "17") && profileId != "9") {
                val donorLong = donorShort.withMaxStepUnits(109)
                val bytesLong = DheEncoder.encode(prog, donorLong)
                val decLong = DheParser.parseWithReport("borrow_long_${designId}_from_${profileId}.dhe", bytesLong)
                assertDecodedChecks("borrow_long_${designId}_from_${profileId}", decLong, expectVerified = true)
                assertProgramGeometryMatch("borrow_long_${designId}_from_${profileId}", prog, decLong)
            }
        }
    }

    // -------------------------------------------------------------------------
    // 3. Randomized synthetic designs (>= 220 seeds)
    // -------------------------------------------------------------------------

    @Test
    fun `randomized synthetic designs across 220 seeds encode and decode identically`() {
        val sample9File = requireSampleFile("9/9.DHE")
        val baseDesign9 = DheParser.parseWithReport(sample9File.name, sample9File.readBytes())
        val baseProfile = DheWriteProfile.fromParsed(baseDesign9)

        for (seed in 1..220) {
            val rng = Random(seed * 7919)
            val by = rng.nextInt(1, 60)
            var bx = rng.nextInt(1, 60)
            if (bx == by) bx = (by % 59) + 1
            val subA = rng.nextInt(12, 39)
            val subB = rng.nextInt(12, 39)
            val allowLong = (seed % 2 == 0)

            // Shift base profile opcodes by a small constant that keeps all bytes within 0x70..0xFF
            val minOp = baseProfile.allOpcodeBytes().min()
            val maxOp = baseProfile.allOpcodeBytes().max()
            val shiftMin = (0x70 - minOp).coerceAtLeast(-6)
            val shiftMax = (0xFF - maxOp).coerceAtMost(6)
            val delta = rng.nextInt(shiftMin, shiftMax + 1)

            val profile = baseProfile
                .shiftOpcodes(delta)
                .withBiases(by, bx)
                .withLongOffsets(subA, subB)
                .withMaxStepUnits(if (allowLong) 109 else 60)
                .copy(rngSeed = seed.toLong())

            val palette = listOf(
                Rgb(rng.nextInt(256), rng.nextInt(256), rng.nextInt(256)),
                Rgb(rng.nextInt(256), rng.nextInt(256), rng.nextInt(256)),
                Rgb(rng.nextInt(256), rng.nextInt(256), rng.nextInt(256))
            )

            val cmds = ArrayList<Command>()
            var x = 0
            var y = 0

            // Asymmetric 4-quadrant motif (matching F12 unique-minimum area) with steps up to 7.0 mm (70 units)
            repeat(10 + (seed % 6)) { round ->
                val d = 3 + (round % 5)
                x += 12 + d; y -= 4; cmds.add(Command.Stitch(x, y))
                x += 12 + d; y -= 4; cmds.add(Command.Stitch(x, y))
                x += 6; y += 10 + d; cmds.add(Command.Stitch(x, y))
                x += 6; y += 10 + d; cmds.add(Command.Stitch(x, y))
                x -= 9 + d; y -= 8 + d; cmds.add(Command.Stitch(x, y))
                x -= 9 + d; y -= 8 + d; cmds.add(Command.Stitch(x, y))
                x -= 9 + d; y += 2; cmds.add(Command.Stitch(x, y))
                x -= 9 + d; y += 2; cmds.add(Command.Stitch(x, y))
            }

            // Long stitch up to 7.0 mm (70 units)
            x += 70; y -= 5; cmds.add(Command.Stitch(x, y))
            x -= 70; y += 5; cmds.add(Command.Stitch(x, y))

            cmds.add(Command.ColorChange)

            // Sequins (>= 48 so Stage D classifies cleanly as SEQUIN)
            repeat(48 + (seed % 12)) { idx ->
                x += if (idx % 2 == 0) rng.nextInt(3, 12) else -rng.nextInt(3, 12)
                y += if (idx % 4 < 2) -rng.nextInt(3, 12) else rng.nextInt(3, 12)
                cmds.add(Command.Stitch(x, y))
                cmds.add(Command.Sequin)
            }

            if (seed % 2 == 0) cmds.add(Command.ColorChange)

            // Jump chains (including multi-step jumps > 7.0 mm) + mixed 60 <-> 61 crossovers & consecutive long pairs when allowLong
            val jump1 = if (allowLong) 61 else 55
            val jump2 = if (allowLong) 64 else 58
            for ((sx, sy) in listOf(1 to -1, -1 to 1, 1 to 1, -1 to -1)) {
                x += sx * 60; y += sy * 2; cmds.add(Command.Jump(x, y))
                x += sx * jump1; y += sy * 2; cmds.add(Command.Jump(x, y))
                x += sx * jump2; y += sy * 2; cmds.add(Command.Jump(x, y))
                x += sx * jump2; y += sy * 2; cmds.add(Command.Jump(x, y))
                x += sx * 120; y += sy * 10; cmds.add(Command.Jump(x, y))
            }
            // End with a stitch after jumps
            x += 12; y -= 8; cmds.add(Command.Stitch(x, y))
            cmds.add(Command.End)

            val program = StitchProgram(palette = palette, commands = cmds)
            val bytes = DheEncoder.encode(program, profile)

            assertAlphabetAndNoCollisions("seed_$seed", bytes, profile)

            val decoded = DheParser.parseWithReport("seed_$seed.dhe", bytes)
            if (seed == 1) {
                println("[Seed 1] conf=${decoded.report.confidence} dec=${decoded.report.recordsDecoded}/${decoded.report.totalRecords} alt=${decoded.report.alternationRate}")
                val p1 = decoded.report.extractedProfile!!
                println("[Seed 1] origProfile: ppS=${profile.ppStitch} pmS=${profile.pmStitch} mpS=${profile.mpStitch} mmS=${profile.mmStitch} ppJ=${profile.ppJump} pmJ=${profile.pmJump} mpJ=${profile.mpJump} mmJ=${profile.mmJump} anchor=${profile.anchorOpcode}")
                println("[Seed 1] decProfile : ppS=${p1.ppStitch} pmS=${p1.pmStitch} mpS=${p1.mpStitch} mmS=${p1.mmStitch} ppJ=${p1.ppJump} pmJ=${p1.pmJump} mpJ=${p1.mpJump} mmJ=${p1.mmJump} anchor=${p1.anchorOpcode}")
                println("[Seed 1] last6=${decoded.stitches.takeLast(6).map { "${it.type}(${(it.x*10).roundToInt()},${(it.y*10).roundToInt()})" }}")
            }
            assertFalse("Seed $seed Unrecognized: ${decoded.report}", decoded.report.confidence is DecodeConfidence.Unrecognized)
            assertEquals("Seed $seed checksum", true, decoded.report.biasPhaseChecksumPassed)
            assertTrue("Seed $seed alternation=${decoded.report.alternationRate}", decoded.report.alternationRate >= DheFormat.MIN_VERIFIED_ALTERNATION_RATE)
            assertEquals("Seed $seed outsideAlphabet", 0f, decoded.report.coordsOutsideAlphabetShare, 0f)
            assertProgramGeometryMatch("seed_$seed", program, decoded)
        }
    }

    // -------------------------------------------------------------------------
    // 4. Null-payload collision test & alphabet test
    // -------------------------------------------------------------------------

    @Test
    fun `collision test splits moves whose short payload equals bias pair in either phase`() {
        val sample9File = requireSampleFile("9/9.DHE")
        val design9 = DheParser.parseWithReport(sample9File.name, sample9File.readBytes())
        // biasY = 41, biasX = 35 -> colliding short step from curBias=41 is:
        // dyStream = (35 - 41) mod 61 = 55, dxStream = (41 - 35) mod 61 = 6
        // and from curBias=35 is: dyStream = 6, dxStream = 55
        val by = 41
        val bx = 35
        val profile = DheWriteProfile.fromParsed(design9, maxStepUnits = 60)
            .withBiases(by, bx)
            .copy(rngSeed = 777L)

        val cmds = ArrayList<Command>()
        var x = 0
        var y = 0
        // Asymmetric 4-quadrant baseline exercising all transitions + both `--` mate self-loops
        repeat(24) { round ->
            val d = 3 + (round % 5)
            when (round % 3) {
                0 -> {
                    x += 12 + d; y -= 4; cmds.add(Command.Stitch(x, y))
                    x += 12 + d; y -= 4; cmds.add(Command.Stitch(x, y))
                    x += 6; y += 10 + d; cmds.add(Command.Stitch(x, y))
                    x += 6; y += 10 + d; cmds.add(Command.Stitch(x, y))
                    x -= 12 + d; y -= 10 + d; cmds.add(Command.Stitch(x, y))
                    x -= 12 + d; y -= 10 + d; cmds.add(Command.Stitch(x, y))
                    x -= 6; y += 4; cmds.add(Command.Stitch(x, y))
                    x -= 6; y += 4; cmds.add(Command.Stitch(x, y))
                }
                1 -> {
                    x += 14 + d; y -= 5; cmds.add(Command.Stitch(x, y))
                    x -= 8; y -= 9 - d; cmds.add(Command.Stitch(x, y))
                    x += 8; y += 12 + d; cmds.add(Command.Stitch(x, y))
                    x -= 14 + d; y += 2 - d; cmds.add(Command.Stitch(x, y))
                }
                else -> {
                    x -= 10; y += 3; cmds.add(Command.Stitch(x, y))
                    x -= 8; y += 2; cmds.add(Command.Stitch(x, y))
                    x += 18; y -= 5; cmds.add(Command.Stitch(x, y))
                }
            }
        }
        // Inject exact colliding Stitch and Jump moves in both sign orientations
        val beforeX = x
        val beforeY = y
        x += 6; y -= 55; cmds.add(Command.Stitch(x, y)) // (dxStream=6, dyStream=55) -> would be (35, 41)
        x += 55; y -= 6; cmds.add(Command.Stitch(x, y)) // (dxStream=55, dyStream=6)
        x -= 6; y += 55; cmds.add(Command.Jump(x, y))   // (-6, -55) -> abs=(6, 55) -> would be (35, 41)
        x += 10; y -= 10; cmds.add(Command.Stitch(x, y))
        cmds.add(Command.End)

        val program = StitchProgram(palette = listOf(Rgb(0, 128, 255)), commands = cmds)
        val encoded = DheEncoder.encode(program, profile)

        assertAlphabetAndNoCollisions("collision_test", encoded, profile)

        val decoded = DheParser.parseWithReport("collision_test.dhe", encoded)
        val lastPt = decoded.stitches.last()
        assertEquals((beforeX + 6 + 55 - 6 + 10) * 0.1f, lastPt.x, 0.05f)
        assertEquals((beforeY - 55 - 6 + 55 - 10) * 0.1f, lastPt.y, 0.05f)
        // Verify the two colliding stitches reached exact intermediate endpoints
        val stitchCoords = decoded.stitches.filter { it.type == StitchType.STITCH }.map {
            (it.x * 10f).roundToInt() to (it.y * 10f).roundToInt()
        }
        assertTrue("Expected endpoint after first colliding move", (beforeX + 6) to (beforeY - 55) in stitchCoords)
        assertTrue("Expected endpoint after second colliding move", (beforeX + 61) to (beforeY - 61) in stitchCoords)
    }

    // -------------------------------------------------------------------------
    // 5. Small designs (1, 5, 12, 50, 500 stitches) - honest reporting
    // -------------------------------------------------------------------------

    @Test
    fun `small designs 1, 5, 12, 50, and 500 stitches report honest decode outcomes`() {
        val sample9File = requireSampleFile("9/9.DHE")
        val design9 = DheParser.parseWithReport(sample9File.name, sample9File.readBytes())
        val profileShort = DheWriteProfile.fromParsed(design9, maxStepUnits = 60)

        for (count in listOf(1, 5, 12, 50, 500)) {
            val program = GenerateDheTestFiles.buildSmallStitchProgram(count)
            val bytes = DheEncoder.encode(program, profileShort)
            assertAlphabetAndNoCollisions("small_$count", bytes, profileShort)

            val outcome = try {
                val d = DheParser.parseWithReport("small_$count.dhe", bytes)
                "${d.report.confidence} (decoded=${d.normalStitchCount}, alt=${d.report.alternationRate}, margin=${d.report.directionMargin})"
            } catch (e: UnrecognizedDheException) {
                "Unrecognized(${e.stage}: ${e.reason})"
            }
            println("[SmallDesign $count stitches] -> $outcome")

            if (count == 500) {
                val d = DheParser.parseWithReport("small_500.dhe", bytes)
                assertFalse(d.report.confidence is DecodeConfidence.Unrecognized)
                assertEquals(500, d.normalStitchCount)
                assertEquals(true, d.report.biasPhaseChecksumPassed)
                assertTrue(d.report.alternationRate >= 0.99f)
            }
        }
    }

    // -------------------------------------------------------------------------
    // 6. Generated test files decoder checks
    // -------------------------------------------------------------------------

    @Test
    fun `generated test files pass encoder invariants and expected decoder checks`() {
        val samplesDir = requireSampleFile("manifest.json").parentFile!!
        val tmpOut = File("build/tmp/test_generated_dhe").apply { mkdirs() }
        val entries = GenerateDheTestFiles.generateAll(samplesDir, tmpOut)
        assertEquals(7, entries.size)

        val design9 = DheParser.parseWithReport("9.DHE", requireSampleFile("9/9.DHE").readBytes())
        val design154 = DheParser.parseWithReport("154_TOP____.DHE", requireSampleFile("154 TOP__/154_TOP____.DHE").readBytes())
        val design6 = DheParser.parseWithReport("6-PATTA ++.DHE", requireSampleFile("6-PATTA ++/6-PATTA ++.DHE").readBytes())
        val profile9 = DheWriteProfile.fromParsed(design9)
        val profile154 = DheWriteProfile.fromParsed(design154)
        val profile6Shifted = DheWriteProfile.fromParsed(design6).shiftOpcodes(+1)
        val fileProfiles = mapOf(
            "probe_all_features.dhe" to profile9,
            "reencode_154.dhe" to profile154,
            "reencode_9.dhe" to profile9,
            "reencode_9_variant.dhe" to profile6Shifted,
            "tiny_5_stitches.dhe" to profile9,
            "tiny_50_stitches.dhe" to profile9,
            "badge_demo.dhe" to profile9
        )

        for (entry in entries) {
            println("[Generated] ${entry.fileName} (${entry.byteSize} bytes): ${entry.decodeSummary}")
            val bytes = File(tmpOut, entry.fileName).readBytes()
            assertAlphabetAndNoCollisions(entry.fileName, bytes, fileProfiles.getValue(entry.fileName))
        }

        for (verifiedName in listOf("probe_all_features.dhe", "reencode_154.dhe", "reencode_9.dhe", "reencode_9_variant.dhe")) {
            val bytes = File(tmpOut, verifiedName).readBytes()
            val d = DheParser.parseWithReport(verifiedName, bytes)
            assertDecodedChecks(verifiedName, d, expectVerified = true)
        }
    }

    // -------------------------------------------------------------------------
    // 7. Guard test: no Compose imports and no sample literals in encoder/
    // -------------------------------------------------------------------------

    @Test
    fun `guard test ensures encoder has zero Compose imports and zero sample constants`() {
        val dir = findEncoderMainDir()
        val files = dir.listFiles { f -> f.isFile && f.extension == "kt" }?.toList().orEmpty()
        assertTrue("Expected encoder .kt files in ${dir.absolutePath}", files.isNotEmpty())

        val forbiddenTokens = listOf(
            "androidx.compose",
            "ui.graphics.Color",
            // Sample-specific hex opcodes / EOF opcodes / anchor opcodes
            "0x7A", "0x7F", "0x71", "0x72", "0xB6",
            "0xF1", "0xD6", "0xEB", "0xE5", "0xDB", "0xF2",
            "0x79", "0xB2", "0xD3", "0xFD", "0xCA", "0xF4",
            "0xE6", "0xF9", "0x9E", "0xA6"
        )
        for (file in files) {
            val text = file.readText()
            for (token in forbiddenTokens) {
                assertFalse(
                    "Forbidden token '$token' found in ${file.name}",
                    text.contains(token, ignoreCase = true)
                )
            }
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private fun assertDecodedChecks(label: String, design: DheDesign, expectVerified: Boolean) {
        val r = design.report
        assertTrue("$label hasEndRun", r.hasEndRun)
        assertEquals("$label biasPhaseChecksumPassed", true, r.biasPhaseChecksumPassed)
        assertTrue("$label alternationRate=${r.alternationRate}", r.alternationRate >= 0.99f)
        assertEquals("$label coordsOutsideAlphabetShare", 0f, r.coordsOutsideAlphabetShare, 0f)
        if (expectVerified) {
            assertEquals("$label confidence: ${r.confidence}", DecodeConfidence.Verified, r.confidence)
        }
    }

    private fun assertAlphabetAndNoCollisions(
        label: String,
        bytes: ByteArray,
        profile: DheWriteProfile
    ) {
        val specialOps = (profile.sequinOpcodes + profile.colorChangeOpcodes).toSet()
        assertAlphabetAndNoCollisions(
            label = label,
            bytes = bytes,
            streamStart = profile.headerTemplate.size,
            biasY = profile.biasY,
            biasX = profile.biasX,
            specialOpcodes = specialOps
        )
    }

    private fun assertAlphabetAndNoCollisions(
        label: String,
        bytes: ByteArray,
        streamStart: Int,
        biasY: Int,
        biasX: Int,
        specialOpcodes: Set<Int> = emptySet()
    ) {
        var i = streamStart
        val anchorOp = bytes[i].toInt() and 0xFF
        assertTrue("$label anchor >= 0x60", anchorOp >= DheFormat.HEAD_MIN_OPCODE)
        i += DheFormat.RECORD_SIZE // skip head anchor record

        while (i + 2 < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val b1 = bytes[i + 1].toInt() and 0xFF
            val b2 = bytes[i + 2].toInt() and 0xFF
            if (b0 == 0 && b1 == 0 && b2 == 0) break
            // Stop at aligned end-run
            if (b0 >= DheFormat.HEAD_MIN_OPCODE && i + 6 < bytes.size &&
                ((b1 == biasY && b2 == biasX) || (b1 == biasX && b2 == biasY)) &&
                (bytes[i + 3].toInt() and 0xFF) == b1 &&
                (bytes[i + 4].toInt() and 0xFF) == b2 &&
                (bytes[i + 5].toInt() and 0xFF) == b1 &&
                (bytes[i + 6].toInt() and 0xFF) == b2
            ) {
                break
            }
            assertTrue("$label b1=$b1 outside 0..109 at offset $i", b1 in 0..DheFormat.LONG_WRAP_MAX_BYTE)
            assertTrue("$label b2=$b2 outside 0..109 at offset $i", b2 in 0..DheFormat.LONG_WRAP_MAX_BYTE)
            if (b0 !in specialOpcodes) {
                val isCollision = (b1 == biasY && b2 == biasX) || (b1 == biasX && b2 == biasY)
                assertFalse("$label null-payload collision ($b1, $b2) on movement op 0x${b0.toString(16)} at offset $i", isCollision)
            }
            i += DheFormat.RECORD_SIZE
        }
    }

    private fun assertProgramGeometryMatch(label: String, program: StitchProgram, decoded: DheDesign) {
        // Build expected sequences from StitchProgram (matching DheEncoder skipping zero-length moves)
        val expectedStitches = ArrayList<Pair<Int, Int>>()
        val expectedSequins = ArrayList<Pair<Int, Int>>()
        val expectedColorChanges = ArrayList<Pair<Int, Int>>()
        val expectedJumpEndpoints = ArrayList<Pair<Int, Int>>()
        var expectedJumpTotalDx = 0L
        var expectedJumpTotalDy = 0L

        var curX = 0
        var curY = 0
        var inJumpRun = false
        for (cmd in program.commands) {
            when (cmd) {
                is Command.Stitch -> {
                    if (cmd.x != curX || cmd.y != curY) {
                        if (inJumpRun) {
                            expectedJumpEndpoints.add(curX to curY)
                            inJumpRun = false
                        }
                        curX = cmd.x
                        curY = cmd.y
                        expectedStitches.add(curX to curY)
                    }
                }
                is Command.Jump -> {
                    if (cmd.x != curX || cmd.y != curY) {
                        expectedJumpTotalDx += (cmd.x - curX)
                        expectedJumpTotalDy += (cmd.y - curY)
                        curX = cmd.x
                        curY = cmd.y
                        inJumpRun = true
                    }
                }
                Command.Sequin -> {
                    if (inJumpRun) {
                        expectedJumpEndpoints.add(curX to curY)
                        inJumpRun = false
                    }
                    expectedSequins.add(curX to curY)
                }
                Command.ColorChange -> {
                    if (inJumpRun) {
                        expectedJumpEndpoints.add(curX to curY)
                        inJumpRun = false
                    }
                    expectedColorChanges.add(curX to curY)
                }
                Command.End -> break
            }
        }
        if (inJumpRun) expectedJumpEndpoints.add(curX to curY)

        // Extract decoded sequences
        val actualStitches = ArrayList<Pair<Int, Int>>()
        val actualSequins = ArrayList<Pair<Int, Int>>()
        val actualColorChanges = ArrayList<Pair<Int, Int>>()
        val actualJumpEndpoints = ArrayList<Pair<Int, Int>>()
        var actualJumpTotalDx = 0L
        var actualJumpTotalDy = 0L

        var prevX = 0
        var prevY = 0
        var decInJump = false
        for (pt in decoded.stitches) {
            val xi = (pt.x * 10f).roundToInt()
            val yi = (pt.y * 10f).roundToInt()
            when (pt.type) {
                StitchType.STITCH -> {
                    if (decInJump) {
                        actualJumpEndpoints.add(prevX to prevY)
                        decInJump = false
                    }
                    actualStitches.add(xi to yi)
                }
                StitchType.JUMP -> {
                    actualJumpTotalDx += (xi - prevX)
                    actualJumpTotalDy += (yi - prevY)
                    decInJump = true
                }
                StitchType.SEQUIN -> {
                    if (decInJump) {
                        actualJumpEndpoints.add(prevX to prevY)
                        decInJump = false
                    }
                    actualSequins.add(xi to yi)
                }
                StitchType.COLOR_CHANGE -> {
                    if (decInJump) {
                        actualJumpEndpoints.add(prevX to prevY)
                        decInJump = false
                    }
                    actualColorChanges.add(xi to yi)
                }
            }
            prevX = xi
            prevY = yi
        }
        if (decInJump) actualJumpEndpoints.add(prevX to prevY)

        assertEquals("$label sequin sequence", expectedSequins, actualSequins)
        assertEquals("$label colorChange sequence", expectedColorChanges, actualColorChanges)
        assertEquals("$label jump endpoints", expectedJumpEndpoints, actualJumpEndpoints)
        assertEquals("$label jump totalDx", expectedJumpTotalDx, actualJumpTotalDx)
        assertEquals("$label jump totalDy", expectedJumpTotalDy, actualJumpTotalDy)

        if (expectedStitches.size == actualStitches.size) {
            assertEquals("$label stitch sequence", expectedStitches, actualStitches)
        } else {
            // If long stitches (> maxCodable) were split into collinear segments, every expected
            // stitch endpoint must appear in exact order with intermediate points lying on the segment.
            var ai = 0
            var prevExp = 0 to 0
            for (ei in expectedStitches.indices) {
                val target = expectedStitches[ei]
                while (ai < actualStitches.size && actualStitches[ai] != target) {
                    val mid = actualStitches[ai]
                    val minX = minOf(prevExp.first, target.first)
                    val maxX = maxOf(prevExp.first, target.first)
                    val minY = minOf(prevExp.second, target.second)
                    val maxY = maxOf(prevExp.second, target.second)
                    assertTrue(
                        "$label split stitch $mid outside segment $prevExp -> $target",
                        mid.first in minX..maxX && mid.second in minY..maxY
                    )
                    ai++
                }
                assertTrue(
                    "$label missing expected stitch endpoint $target at index $ei",
                    ai < actualStitches.size && actualStitches[ai] == target
                )
                ai++
                prevExp = target
            }
            assertEquals("$label trailing unconsumed stitches", actualStitches.size, ai)
        }
    }
}
