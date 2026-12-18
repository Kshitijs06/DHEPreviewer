package com.example.dhepreviewer.encoder

import com.example.dhepreviewer.model.DecodeConfidence
import com.example.dhepreviewer.model.DheDesign
import com.example.dhepreviewer.model.UnrecognizedDheException
import com.example.dhepreviewer.parser.DheParser
import java.io.File

/**
 * JVM CLI (`generate-dhe-testfiles`) that produces the spike verification `.dhe` files
 * in `generated/` using [DheEncoder] and prints decoder self-consistency checks.
 */
object GenerateDheTestFiles {

    data class GeneratedEntry(
        val fileName: String,
        val purpose: String,
        val byteSize: Int,
        val decodeSummary: String
    )

    fun generateAll(samplesDir: File, outDir: File): List<GeneratedEntry> {
        require(samplesDir.isDirectory) { "Samples directory not found: ${samplesDir.absolutePath}" }
        outDir.mkdirs()

        val sample154File = File(samplesDir, "154 TOP__/154_TOP____.DHE")
        val sample9File = File(samplesDir, "9/9.DHE")
        val sample6PattaFile = File(samplesDir, "6-PATTA ++/6-PATTA ++.DHE")
        require(sample154File.isFile) { "Missing sample: ${sample154File.absolutePath}" }
        require(sample9File.isFile) { "Missing sample: ${sample9File.absolutePath}" }
        require(sample6PattaFile.isFile) { "Missing sample: ${sample6PattaFile.absolutePath}" }

        val design154 = DheParser.parseWithReport(sample154File.name, sample154File.readBytes())
        val design9 = DheParser.parseWithReport(sample9File.name, sample9File.readBytes())
        val design6Patta = DheParser.parseWithReport(sample6PattaFile.name, sample6PattaFile.readBytes())

        val profile154 = DheWriteProfile.fromParsed(design154, maxStepUnits = 109)
        val profile9 = DheWriteProfile.fromParsed(design9, maxStepUnits = 109)
        val profile9Short = DheWriteProfile.fromParsed(design9, maxStepUnits = DheWriteProfile.DEFAULT_MAX_STEP_UNITS)
        val profile6PattaShifted = DheWriteProfile.fromParsed(design6Patta, maxStepUnits = 109).shiftOpcodes(+1)

        val entries = ArrayList<GeneratedEntry>()

        fun emit(fileName: String, purpose: String, program: StitchProgram, profile: DheWriteProfile) {
            val bytes = DheEncoder.encode(program, profile)
            val target = File(outDir, fileName)
            target.writeBytes(bytes)
            val summary = summarizeDecode(fileName, bytes)
            entries.add(GeneratedEntry(fileName, purpose, bytes.size, summary))
        }

        // 1. probe_all_features.dhe
        emit(
            fileName = "probe_all_features.dhe",
            purpose = "Exercises all 4 direction quadrants, short and long steps, split jump chain, color changes, sequins, and aligned EOF run.",
            program = buildProbeAllFeaturesProgram(),
            profile = profile9
        )

        // 2. reencode_154.dhe
        emit(
            fileName = "reencode_154.dhe",
            purpose = "Round-trip re-encoding of 154_TOP using its own extracted DheWriteProfile (long coding enabled up to alphabet 109).",
            program = StitchProgram.fromDecoded(design154),
            profile = profile154
        )

        // 3. reencode_9.dhe
        emit(
            fileName = "reencode_9.dhe",
            purpose = "Round-trip re-encoding of sample 9 using its own extracted DheWriteProfile (long coding enabled up to alphabet 109).",
            program = StitchProgram.fromDecoded(design9),
            profile = profile9
        )

        // 4. reencode_9_variant.dhe
        emit(
            fileName = "reencode_9_variant.dhe",
            purpose = "Sample 9 geometry encoded with a borrowed 6-PATTA profile whose opcodes are shifted by +1.",
            program = StitchProgram.fromDecoded(design9),
            profile = profile6PattaShifted
        )

        // 5. tiny_5_stitches.dhe
        emit(
            fileName = "tiny_5_stitches.dhe",
            purpose = "Minimal 5-stitch test design probing small-file decoder calibration behavior.",
            program = buildSmallStitchProgram(5),
            profile = profile9Short
        )

        // 6. tiny_50_stitches.dhe
        emit(
            fileName = "tiny_50_stitches.dhe",
            purpose = "Compact 50-stitch 4-quadrant test design probing small-file decoder calibration behavior.",
            program = buildSmallStitchProgram(50),
            profile = profile9Short
        )

        // 7. badge_demo.dhe
        emit(
            fileName = "badge_demo.dhe",
            purpose = "Hand-crafted ~30 x 30 mm flat badge design with 2 colors, fill-like rows, perimeter outline, and sequins.",
            program = buildBadgeDemoProgram(),
            profile = profile9Short
        )

        return entries
    }

    fun buildProbeAllFeaturesProgram(): StitchProgram {
        val palette = listOf(
            Rgb(29, 78, 216),
            Rgb(220, 38, 38),
            Rgb(22, 163, 74)
        )
        val cmds = ArrayList<Command>()
        var x = 0
        var y = 0

        // Asymmetric 4-quadrant stitch motif (short + long steps <= 65 units; 65+44=109 for profile9)
        repeat(8) { round ->
            val d = 3 + (round % 5)
            x += 18 + d; y -= 6; cmds.add(Command.Stitch(x, y))   // ++ (dx>0, dyStream>0)
            x += 16 + d; y -= 5; cmds.add(Command.Stitch(x, y))   // ++
            x += 8; y += 14 + d; cmds.add(Command.Stitch(x, y))   // +- (dx>0, dyStream<0)
            x += 7; y += 12 + d; cmds.add(Command.Stitch(x, y))   // +-
            x -= 12 + d; y -= 10 + d; cmds.add(Command.Stitch(x, y)) // -+ (dx<0, dyStream>0)
            x -= 10 + d; y -= 9 + d; cmds.add(Command.Stitch(x, y))  // -+
            x -= 12 + d; y += 6; cmds.add(Command.Stitch(x, y))   // -- (dx<0, dyStream<0)
            x -= 15 + d; y += 2; cmds.add(Command.Stitch(x, y))   // --
        }
        // Long stitch steps (within 61..65 for profile9)
        x += 63; y -= 10; cmds.add(Command.Stitch(x, y))
        x -= 63; y += 10; cmds.add(Command.Stitch(x, y))

        cmds.add(Command.ColorChange)

        // Sequins (>= 24 per opcode so DheParser classifies them cleanly as SEQUIN)
        repeat(48) { idx ->
            x += if (idx % 2 == 0) 15 else -15
            y += if (idx % 4 < 2) -10 else 10
            cmds.add(Command.Stitch(x, y))
            cmds.add(Command.Sequin)
        }

        cmds.add(Command.ColorChange)

        // Long split jump chain (14.0 mm = 140 units -> split into multiple jumps) + calibration jumps
        x += 140; y -= 20; cmds.add(Command.Jump(x, y))
        x += 10; y -= 5; cmds.add(Command.Stitch(x, y))
        x -= 150; y += 25; cmds.add(Command.Jump(x, y))
        cmds.add(Command.Stitch(x + 5, y - 5))
        x += 5; y -= 5

        // Mixed 60 <-> long cancelling jump pairs in all 4 directions for Stage E calibration
        for ((sx, sy) in listOf(1 to -1, -1 to 1, 1 to 1, -1 to -1)) {
            x += sx * 60; y += sy * 2; cmds.add(Command.Jump(x, y))
            x += sx * 61; y += sy * 2; cmds.add(Command.Jump(x, y))
            x += sx * 64; y += sy * 2; cmds.add(Command.Jump(x, y))
            x += sx * 64; y += sy * 2; cmds.add(Command.Jump(x, y))
        }
        cmds.add(Command.Stitch(x + 12, y - 12))
        cmds.add(Command.End)
        return StitchProgram(palette = palette, commands = cmds)
    }

    fun buildSmallStitchProgram(stitchCount: Int): StitchProgram {
        val palette = listOf(Rgb(37, 99, 235))
        val cmds = ArrayList<Command>(stitchCount + 1)
        var x = 0
        var y = 0
        // Asymmetric 4-quadrant steps cycling every 4 stitches
        val deltas = listOf(
            18 to -6,
            9 to 14,
            -14 to -11,
            -13 to 3
        )
        for (i in 0 until stitchCount) {
            val (dx, dy) = deltas[i % deltas.size]
            val jitter = (i / 4) % 4
            x += dx + if (dx > 0) jitter else -jitter
            y += dy + if (dy > 0) jitter else -jitter
            cmds.add(Command.Stitch(x, y))
        }
        cmds.add(Command.End)
        return StitchProgram(palette = palette, commands = cmds)
    }

    fun buildBadgeDemoProgram(): StitchProgram {
        val palette = listOf(
            Rgb(30, 100, 216), // Color 0: Royal Blue fill
            Rgb(230, 57, 70)   // Color 1: Crimson outline & accent
        )
        val cmds = ArrayList<Command>()

        // ~30 x 30 mm (300 x 300 units) flat badge.
        // Color 0: 4-quadrant chevron/tatami fill inside 20..280 x 20..280 exercising ++, +-, -+, -- evenly
        // with an asymmetric right-side chevron contour so F12 bounding-area uniquely locks orientation.
        var curX = 20
        var curY = 20
        cmds.add(Command.Stitch(curX, curY))

        var row = 0
        while (20 + row * 12 <= 265) {
            val baseY = 20 + row * 12
            // Rightward pass (+x) alternating (+dx, -dy) [++] and (+dx, +dy) [+-]
            var phase = 0
            while (curX < 280) {
                val stepX = minOf(26, 280 - curX)
                curX += stepX
                curY = if (phase % 2 == 0) (baseY - 6).coerceAtLeast(15) else (baseY + 8).coerceAtMost(285)
                cmds.add(Command.Stitch(curX, curY))
                phase++
            }
            // Step down-left (-x, +y) [--]
            curX -= 10
            curY = (baseY + 12).coerceAtMost(275)
            cmds.add(Command.Stitch(curX, curY))

            // Leftward pass (-x) alternating (-dx, +dy) [--] and (-dx, -dy) [-+]
            phase = 0
            while (curX > 20) {
                val stepX = minOf(26, curX - 20)
                curX -= stepX
                curY = if (phase % 2 == 0) (baseY + 18).coerceAtMost(285) else (baseY + 6).coerceAtLeast(15)
                cmds.add(Command.Stitch(curX, curY))
                phase++
            }
            // Step down-right (+x, +y) [+-]
            curX += 10
            curY = (baseY + 24).coerceAtMost(280)
            cmds.add(Command.Stitch(curX, curY))
            row += 2
        }

        // Color 1: jump to outer corner (0, 0) using -- jump, stitch 30 x 30 mm outer border + inner crest + a few sequins
        cmds.add(Command.ColorChange)
        cmds.add(Command.Jump(0, 0))
        cmds.add(Command.Stitch(0, 0))
        for (px in 50..300 step 50) cmds.add(Command.Stitch(px, 0))
        cmds.add(Command.Sequin)
        for (py in 50..300 step 50) cmds.add(Command.Stitch(300, py))
        cmds.add(Command.Sequin)
        for (px in 250 downTo 0 step 50) cmds.add(Command.Stitch(px, 300))
        cmds.add(Command.Sequin)
        for (py in 250 downTo 0 step 50) cmds.add(Command.Stitch(0, py))
        cmds.add(Command.Sequin)

        // Asymmetric inner diamond/crest + a few sequins (jump in ++/-- paired or short stitch)
        cmds.add(Command.Jump(60, 40))
        cmds.add(Command.Stitch(60, 40))
        cmds.add(Command.Sequin)
        cmds.add(Command.Stitch(150, 90))
        cmds.add(Command.Stitch(240, 40))
        cmds.add(Command.Sequin)
        cmds.add(Command.Stitch(250, 170))
        cmds.add(Command.Stitch(150, 260))
        cmds.add(Command.Sequin)
        cmds.add(Command.Stitch(50, 170))
        cmds.add(Command.Stitch(60, 40))
        cmds.add(Command.Sequin)
        cmds.add(Command.End)

        return StitchProgram(palette = palette, commands = cmds)
    }

    private fun summarizeDecode(fileName: String, bytes: ByteArray): String {
        return try {
            val d: DheDesign = DheParser.parseWithReport(fileName, bytes)
            val conf = when (val c = d.report.confidence) {
                DecodeConfidence.Verified -> "Verified"
                is DecodeConfidence.LowConfidence -> "LowConfidence(${c.reasons.joinToString("; ")})"
                is DecodeConfidence.Unrecognized -> "Unrecognized(${c.stage}: ${c.reason})"
            }
            "$conf | stitches=${d.normalStitchCount}, jumps=${d.jumpCount}, sequins=${d.specialCount}, cc=${d.colorChangeCount}, bounds=${"%.1f".format(d.bounds.widthMm)}x${"%.1f".format(d.bounds.heightMm)} mm, checksum=${d.report.biasPhaseChecksumPassed}, alt=${"%.4f".format(d.report.alternationRate)}"
        } catch (e: UnrecognizedDheException) {
            "Unrecognized(${e.stage}: ${e.reason})"
        }
    }
}

fun main(args: Array<String>) {
    val samplesArg = args.firstOrNull { it.startsWith("--samples=") }?.substringAfter('=')
    val outArg = args.firstOrNull { it.startsWith("--out=") }?.substringAfter('=')

    val samplesDir = if (samplesArg != null) {
        File(samplesArg)
    } else {
        listOf(File("samples"), File("../samples"), File("../../samples")).first { it.isDirectory }
    }
    val outDir = if (outArg != null) {
        File(outArg)
    } else {
        File(samplesDir.parentFile, "generated")
    }

    val entries = GenerateDheTestFiles.generateAll(samplesDir, outDir)
    println("Generated ${entries.size} .dhe files in ${outDir.canonicalPath}:")
    for (e in entries) {
        println("  - ${e.fileName} (${e.byteSize} bytes): ${e.decodeSummary}")
    }
}
