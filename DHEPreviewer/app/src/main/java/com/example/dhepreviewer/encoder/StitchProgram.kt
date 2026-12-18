package com.example.dhepreviewer.encoder

import com.example.dhepreviewer.model.DheDesign
import com.example.dhepreviewer.model.StitchType
import kotlin.math.roundToInt

/**
 * Platform-neutral 24-bit RGB color type for the DHE writer API (no Compose dependency).
 */
data class Rgb(val r: Int, val g: Int, val b: Int) {
    init {
        require(r in 0..255 && g in 0..255 && b in 0..255) {
            "RGB channels must be in 0..255, got ($r, $g, $b)"
        }
    }

    fun toArgb(): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    fun toRgbInt(): Int = (r shl 16) or (g shl 8) or b

    companion object {
        fun fromArgb(argb: Int): Rgb = Rgb(
            r = (argb ushr 16) and 0xFF,
            g = (argb ushr 8) and 0xFF,
            b = argb and 0xFF
        )
    }
}

/**
 * Neutral stitch command IR in decoder screen coordinates:
 * `x`, `y` are absolute integers in `0.1 mm` units (`+x` right, `+y` down, matching `DheParser`).
 * `ColorChange` and `Sequin` act at the current needle position.
 */
sealed interface Command {
    data class Stitch(val x: Int, val y: Int) : Command
    data class Jump(val x: Int, val y: Int) : Command
    data object ColorChange : Command
    data object Sequin : Command
    data object End : Command
}

/**
 * Platform-neutral embroidery program representation for `.dhe` encoding and round-trip testing.
 */
data class StitchProgram(
    val palette: List<Rgb>,
    val commands: List<Command>
) {
    companion object {
        /**
         * Converts a decoded [DheDesign] into [StitchProgram] using exact decoder screen convention
         * (`0.1 mm` integer coordinates, `x` right-positive, `y` down-positive).
         */
        fun fromDecoded(design: DheDesign): StitchProgram {
            val rgbPalette = design.paletteRgb.map { Rgb.fromArgb(it) }
            val commands = ArrayList<Command>(design.stitches.size + 1)
            for (pt in design.stitches) {
                val xi = (pt.x * 10f).roundToInt()
                val yi = (pt.y * 10f).roundToInt()
                when (pt.type) {
                    StitchType.STITCH -> commands.add(Command.Stitch(xi, yi))
                    StitchType.JUMP -> commands.add(Command.Jump(xi, yi))
                    StitchType.COLOR_CHANGE -> commands.add(Command.ColorChange)
                    StitchType.SEQUIN -> commands.add(Command.Sequin)
                }
            }
            commands.add(Command.End)
            return StitchProgram(palette = rgbPalette, commands = commands)
        }
    }
}
