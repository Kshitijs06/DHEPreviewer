package com.example.dhepreviewer.encoder

import com.example.dhepreviewer.parser.DheFormat
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.min
import kotlin.random.Random

/**
 * Platform-neutral `.dhe` stitch stream encoder implementing the exact inverse of `DheParser`
 * (`F1`–`F13`) parameterized purely by a [DheWriteProfile].
 *
 * Contains NO per-sample constants and NO UI framework dependencies.
 */
object DheEncoder {

    private const val TAIL_ZERO_PADDING_BYTES = 8
    private const val TAIL_ALIGN_MODULUS = 16
    private const val TAIL_ALIGN_TARGET_REM = 8

    fun encode(program: StitchProgram, profile: DheWriteProfile): ByteArray {
        val header = buildHeader(program, profile)
        val out = ByteArrayOutputStream(header.size + program.commands.size * DheFormat.RECORD_SIZE + 32)
        out.write(header)

        val rng = Random(profile.rngSeed)
        val by = profile.biasY
        val bx = profile.biasX

        // First record: neutral ++ jump [anchorOpcode, biasY, biasX]
        out.write(profile.anchorOpcode)
        out.write(by)
        out.write(bx)

        // Anchor's two short bytes flip curBias twice: by -> bx -> by
        var curBias = by
        // Track bipartite alternation across (++, +-, -+) stitches AND jumps
        var nextHalfIsB = when (profile.anchorOpcode) {
            profile.ppJump.first -> true
            profile.ppJump.second -> false
            else -> false
        }

        var curX = 0
        var curY = 0
        var seqIdx = 0
        var ccIdx = 0

        fun flipBias(b: Int): Int = if (b == by) bx else by

        fun pickMoveOpcode(dxSign: Int, dySign: Int, isJump: Boolean): Int {
            if (dxSign < 0 && dySign < 0) {
                val pair = if (isJump) profile.mmJump else profile.mmStitch
                return if (rng.nextBoolean()) pair.first else pair.second
            }
            val pair = when {
                isJump && dxSign > 0 && dySign > 0 -> profile.ppJump
                isJump && dxSign > 0 && dySign < 0 -> profile.pmJump
                isJump -> profile.mpJump
                dxSign > 0 && dySign > 0 -> profile.ppStitch
                dxSign > 0 && dySign < 0 -> profile.pmStitch
                else -> profile.mpStitch
            }
            val op = if (nextHalfIsB) pair.second else pair.first
            nextHalfIsB = !nextHalfIsB
            return op
        }

        fun maxDirectStepMag(remMag: Int, isY: Boolean, bias: Int): Int {
            if (remMag == 0) return 0
            val cap = profile.maxStepUnits
            val maxShort = min(DheFormat.COORD_MODULUS - 1, cap)
            if (remMag <= maxShort) return remMag

            val subA = profile.longSubA
            val subB = profile.longSubB
            if (cap >= DheFormat.COORD_MODULUS && subA != null && subB != null) {
                val isRoleA = if (isY) bias == by else bias == bx
                val longSub = if (isRoleA) subA else subB
                val maxCodableLong = min(cap, DheFormat.LONG_WRAP_MAX_BYTE - longSub)
                if (remMag in DheFormat.COORD_MODULUS..maxCodableLong &&
                    (remMag + longSub) in DheFormat.COORD_MODULUS..DheFormat.LONG_WRAP_MAX_BYTE
                ) {
                    return remMag
                }
            }
            // When a single move exceeds maxCodable, split evenly into <= maxShort chunks
            // so we avoid emitting tiny short remnants right next to a long step.
            val chunkCount = (remMag + maxShort - 1) / maxShort
            return (remMag + chunkCount - 1) / chunkCount
        }

        fun encodeAxisByte(mag: Int, isY: Boolean, bias: Int): Pair<Int, Int> {
            return if (mag >= DheFormat.COORD_MODULUS) {
                val subA = requireNotNull(profile.longSubA) { "longSubA required for long step $mag" }
                val subB = requireNotNull(profile.longSubB) { "longSubB required for long step $mag" }
                val isRoleA = if (isY) bias == by else bias == bx
                val longSub = if (isRoleA) subA else subB
                val encoded = mag + longSub
                require(encoded in DheFormat.COORD_MODULUS..DheFormat.LONG_WRAP_MAX_BYTE) {
                    "Encoded long byte $encoded out of 61..109 (mag=$mag, sub=$longSub)"
                }
                encoded to bias
            } else {
                val encoded = (mag + bias) % DheFormat.COORD_MODULUS
                encoded to flipBias(bias)
            }
        }

        fun isNullCollision(b1: Int, b2: Int): Boolean =
            (b1 == by && b2 == bx) || (b1 == bx && b2 == by)

        fun emitMove(dxStream: Int, dyStream: Int, isJump: Boolean) {
            var remDx = dxStream
            var remDy = dyStream
            while (remDx != 0 || remDy != 0) {
                val stepYMag = maxDirectStepMag(abs(remDy), isY = true, curBias)
                val (b1, biasAfterY) = encodeAxisByte(stepYMag, isY = true, curBias)

                var stepXMag = maxDirectStepMag(abs(remDx), isY = false, biasAfterY)
                var (b2, biasAfterX) = encodeAxisByte(stepXMag, isY = false, biasAfterY)

                if (isNullCollision(b1, b2)) {
                    // Since biases are < 61 and distinct, a collision implies both b1 < 61 and b2 < 61
                    // and both stepXMag > 0 and stepYMag > 0 (since zero-length moves are skipped).
                    stepXMag = if (stepXMag > 0) stepXMag - 1 else 0
                    val adjusted = encodeAxisByte(stepXMag, isY = false, biasAfterY)
                    b2 = adjusted.first
                    biasAfterX = adjusted.second
                    check(!isNullCollision(b1, b2)) {
                        "Unresolvable null-payload collision at ($b1, $b2)"
                    }
                }

                val stepDx = if (remDx >= 0) stepXMag else -stepXMag
                val stepDy = if (remDy >= 0) stepYMag else -stepYMag
                // Zero components may use either sign; default 0 -> +1.
                val sx = if (stepDx >= 0) 1 else -1
                val sy = if (stepDy >= 0) 1 else -1

                val op = pickMoveOpcode(sx, sy, isJump)
                out.write(op)
                out.write(b1)
                out.write(b2)

                curBias = biasAfterX
                remDx -= stepDx
                remDy -= stepDy
            }
        }

        loop@ for (cmd in program.commands) {
            when (cmd) {
                is Command.Stitch -> {
                    val dxStream = cmd.x - curX
                    val dyStream = curY - cmd.y // Parser does y -= dySign * absDy * 0.1
                    curX = cmd.x
                    curY = cmd.y
                    if (dxStream != 0 || dyStream != 0) {
                        emitMove(dxStream, dyStream, isJump = false)
                    }
                }
                is Command.Jump -> {
                    val dxStream = cmd.x - curX
                    val dyStream = curY - cmd.y
                    curX = cmd.x
                    curY = cmd.y
                    if (dxStream != 0 || dyStream != 0) {
                        emitMove(dxStream, dyStream, isJump = true)
                    }
                }
                Command.ColorChange -> {
                    require(profile.colorChangeOpcodes.isNotEmpty()) {
                        "Profile has no colorChangeOpcodes to encode Command.ColorChange"
                    }
                    val op = profile.colorChangeOpcodes[ccIdx % profile.colorChangeOpcodes.size]
                    ccIdx++
                    val nextBias = flipBias(curBias)
                    out.write(op)
                    out.write(curBias)
                    out.write(nextBias)
                    // Two short bytes flip bias twice -> curBias unchanged; alternation toggle unchanged.
                }
                Command.Sequin -> {
                    require(profile.sequinOpcodes.isNotEmpty()) {
                        "Profile has no sequinOpcodes to encode Command.Sequin"
                    }
                    val op = profile.sequinOpcodes[seqIdx % profile.sequinOpcodes.size]
                    seqIdx++
                    val nextBias = flipBias(curBias)
                    out.write(op)
                    out.write(curBias)
                    out.write(nextBias)
                }
                Command.End -> break@loop
            }
        }

        // End run: eofOpcode + alternating bias bytes starting on curBias, aligned to 16-byte boundary minus 8 zero bytes.
        val eofOffset = out.size()
        out.write(profile.eofOpcode)
        val firstBias = curBias
        val secondBias = flipBias(curBias)
        var biasRunLen = DheFormat.MIN_END_RUN_PAIRS * 2
        while ((eofOffset + 1 + biasRunLen) % TAIL_ALIGN_MODULUS != TAIL_ALIGN_TARGET_REM) {
            biasRunLen++
        }
        for (k in 0 until biasRunLen) {
            out.write(if (k % 2 == 0) firstBias else secondBias)
        }
        repeat(TAIL_ZERO_PADDING_BYTES) {
            out.write(0)
        }

        return out.toByteArray()
    }

    private fun buildHeader(program: StitchProgram, profile: DheWriteProfile): ByteArray {
        val header = profile.headerTemplate.copyOf()
        val palette = if (program.palette.isNotEmpty()) program.palette else profile.defaultPalette
        val maxEntriesInHeader = (DheFormat.HEADER_SIZE - DheFormat.PALETTE_START_OFFSET) / 3
        val writtenCount = min(palette.size, maxEntriesInHeader)

        header[DheFormat.PALETTE_COUNT_OFFSET] = (writtenCount and 0xFF).toByte()
        header[DheFormat.PALETTE_COUNT_OFFSET + 1] = ((writtenCount ushr 8) and 0xFF).toByte()

        for (i in 0 until maxEntriesInHeader) {
            val offset = DheFormat.PALETTE_START_OFFSET + i * 3
            if (i < writtenCount) {
                val rgb = palette[i]
                header[offset] = rgb.r.toByte()
                header[offset + 1] = rgb.g.toByte()
                header[offset + 2] = rgb.b.toByte()
            } else {
                header[offset] = 0
                header[offset + 1] = 0
                header[offset + 2] = 0
            }
        }
        // Zero any remaining bytes up to 0xFF after the palette entries, leaving 0x100..0x537 untouched.
        val paletteEnd = DheFormat.PALETTE_START_OFFSET + maxEntriesInHeader * 3
        for (i in paletteEnd until DheFormat.HEADER_SIZE) {
            header[i] = 0
        }
        return header
    }
}
