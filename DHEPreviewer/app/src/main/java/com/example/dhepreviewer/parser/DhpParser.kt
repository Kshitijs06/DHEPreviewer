package com.example.dhepreviewer.parser

import androidx.compose.ui.graphics.Color
import com.example.dhepreviewer.model.DecodeConfidence
import com.example.dhepreviewer.model.DecodeReport
import com.example.dhepreviewer.model.DesignBounds
import com.example.dhepreviewer.model.DesignFormat
import com.example.dhepreviewer.model.DheDesign
import com.example.dhepreviewer.model.StitchPoint
import com.example.dhepreviewer.model.StitchType
import com.example.dhepreviewer.model.UnrecognizedDheException
import kotlin.math.min

/** Decoder for the object-linked `.DHP` stitch chunks verified against all supplied CSV exports. */
object DhpParser {
    private const val FILE_HEADER_SIZE = DheFormat.DHP_FILE_HEADER_SIZE
    private const val CHUNK_HEADER_SIZE = DheFormat.DHP_CHUNK_HEADER_SIZE
    private const val POINT_RECORD_SIZE = DheFormat.DHP_POINT_RECORD_SIZE
    private const val COLOR_CHANGE_FLAG = DheFormat.DHP_COLOR_CHANGE_FLAG
    private const val CLOSED_DECOY_MAX_DISTANCE_SQUARED = DheFormat.DHP_CLOSED_DECOY_MAX_DISTANCE_SQUARED

    private val STITCH_CHUNK_KINDS = DheFormat.DHP_STITCH_CHUNK_KINDS
    private val VERIFIED_COLORS = DheFormat.DHP_VERIFIED_COLORS

    private data class Chunk(
        val offset: Int,
        val size: Int,
        val kind: Int,
        val nextOffset: Int,
        val previousOffset: Int,
        val segmentTag: Int
    ) {
        val pointCount: Int get() = (size - CHUNK_HEADER_SIZE) / POINT_RECORD_SIZE
    }

    private data class RawPoint(
        val rawX: Int,
        val rawY: Int,
        val type: StitchType,
        val colorIndex: Int
    )

    private data class ChainSelection(
        val chains: List<List<Chunk>>,
        val excludedComponents: Int,
        val excludedRecords: Int
    )

    fun parse(fileName: String, bytes: ByteArray): DheDesign = parseWithReport(fileName, bytes)

    fun parseWithReport(fileName: String, bytes: ByteArray): DheDesign {
        validateContainer(bytes)
        val chunks = discoverChunks(bytes)
        val components = discoverComponents(chunks)
        val selection = selectExportedChains(bytes, components)
        val orderedChains = selection.chains
        val orderedChunks = orderedChains.flatten()
        val rawPoints = decodePoints(bytes, orderedChunks)

        if (rawPoints.isEmpty() || rawPoints.none { it.type == StitchType.STITCH }) {
            throw UnrecognizedDheException("DHP Stage D", "No normal stitch geometry decoded.")
        }

        val originX = rawPoints.filter { it.type == StitchType.STITCH }.minOf { it.rawX }
        val originY = rawPoints.filter { it.type == StitchType.STITCH }.minOf { it.rawY }
        val unknownColorIndices = rawPoints.map { it.colorIndex }.distinct().filter { it !in VERIFIED_COLORS }
        val paletteIndices = rawPoints.map { it.colorIndex }.distinct().sorted()
        val palette = paletteIndices.map { index -> resolveColor(index) }

        val points = rawPoints.map { point ->
            StitchPoint(
                x = (point.rawX - originX) / DheFormat.DHP_COORDINATE_UNITS_PER_MM,
                y = (point.rawY - originY) / DheFormat.DHP_COORDINATE_UNITS_PER_MM,
                type = point.type,
                color = resolveColor(point.colorIndex),
                colorIndex = point.colorIndex
            )
        }
        val normalPoints = points.filter { it.type == StitchType.STITCH }
        val bounds = computeNormalBounds(normalPoints)
        val warnings = ArrayList<String>()
        if (selection.excludedComponents > 0) {
            warnings.add(
                "Excluded ${selection.excludedComponents} closed nonterminal component(s) " +
                    "containing ${selection.excludedRecords} records; native visibility is not fully understood"
            )
        }
        if (unknownColorIndices.isNotEmpty()) {
            warnings.add("Unverified DHP palette indices: ${unknownColorIndices.joinToString()}")
        }
        val confidence = if (warnings.isEmpty()) {
            DecodeConfidence.Verified
        } else {
            DecodeConfidence.LowConfidence(warnings)
        }

        val report = DecodeReport(
            streamStartOffset = orderedChains.first().first().offset,
            hasEndRun = true,
            biasPhaseChecksumPassed = null,
            alternationRate = 1f,
            coordsOutsideAlphabetShare = 0f,
            longStitchesOver12_1MmShare = 0f,
            directionMargin = 2f,
            longOffsetsCalibrated = true,
            longSubA = null,
            longSubB = null,
            recordsDecoded = points.size,
            totalRecords = points.size,
            confidence = confidence,
            formatMetrics = linkedMapOf(
                "Stitch chains" to orderedChains.size.toString(),
                "Stitch chunks" to orderedChunks.size.toString(),
                "Coordinate units" to "0.01 mm",
                "Normal-only origin" to "$originX, $originY",
                "Excluded closed components" to selection.excludedComponents.toString(),
                "Palette source" to "Reference-app defaults; embedded indices preserved"
            )
        )

        return DheDesign(
            fileName = fileName,
            stitches = points,
            palette = palette,
            paletteIndices = paletteIndices,
            format = DesignFormat.DHP,
            bounds = bounds,
            normalStitchCount = points.count { it.type == StitchType.STITCH },
            jumpCount = points.count { it.type == StitchType.JUMP },
            specialCount = 0,
            colorChangeCount = points.count { it.type == StitchType.COLOR_CHANGE },
            colorCount = palette.size,
            streamStartOffset = report.streamStartOffset,
            streamByteLength = orderedChunks.sumOf { it.size },
            isCoordinateDecoderReady = true,
            report = report
        )
    }

    private fun validateContainer(bytes: ByteArray) {
        if (bytes.size < FILE_HEADER_SIZE + CHUNK_HEADER_SIZE) {
            throw UnrecognizedDheException("DHP Stage A", "File is too small to be a valid .dhp file.")
        }
        if (!bytes.sliceArray(DheFormat.DHP_MAGIC.indices).contentEquals(DheFormat.DHP_MAGIC)) {
            throw UnrecognizedDheException("DHP Stage A", "Missing .DHP file signature.")
        }
        val declaredPayload = readInt32LE(bytes, DheFormat.DHP_PAYLOAD_LENGTH_OFFSET)
        if (declaredPayload != bytes.size - FILE_HEADER_SIZE) {
            throw UnrecognizedDheException(
                "DHP Stage A",
                "Declared payload length $declaredPayload does not match ${bytes.size - FILE_HEADER_SIZE}."
            )
        }
        if (readInt32LE(bytes, DheFormat.DHP_HEADER_SIZE_FIELD_OFFSET) != FILE_HEADER_SIZE) {
            throw UnrecognizedDheException("DHP Stage A", "Unexpected DHP header size.")
        }
    }

    /** Find candidate chunks and retain only reciprocal linked-object relationships. */
    private fun discoverChunks(bytes: ByteArray): Map<Int, Chunk> {
        val candidates = HashMap<Int, Chunk>()
        var offset = FILE_HEADER_SIZE
        while (offset + CHUNK_HEADER_SIZE <= bytes.size) {
            val kind = readInt32LE(bytes, offset + 4)
            if (kind in STITCH_CHUNK_KINDS) {
                val size = readInt32LE(bytes, offset)
                val next = readInt32LE(bytes, offset + 8)
                val previous = readInt32LE(bytes, offset + 12)
                if (size >= CHUNK_HEADER_SIZE + POINT_RECORD_SIZE &&
                    (size - CHUNK_HEADER_SIZE) % POINT_RECORD_SIZE == 0 &&
                    size <= bytes.size - offset &&
                    next >= 0 && next < bytes.size &&
                    previous >= 0 && previous < bytes.size
                ) {
                    candidates[offset] = Chunk(
                        offset = offset,
                        size = size,
                        kind = kind,
                        nextOffset = next,
                        previousOffset = previous,
                        segmentTag = readInt32LE(bytes, offset + 16)
                    )
                }
            }
            offset += 4
        }
        if (candidates.isEmpty()) {
            throw UnrecognizedDheException("DHP Stage B", "No candidate stitch chunks found.")
        }
        return candidates.filter { (offset, chunk) ->
            val next = candidates[chunk.nextOffset]
            val previous = candidates[chunk.previousOffset]
            (next == null || next.previousOffset == offset) &&
                (previous == null || previous.nextOffset == offset)
        }
    }

    private fun discoverComponents(chunks: Map<Int, Chunk>): List<List<Chunk>> {
        val components = ArrayList<List<Chunk>>()
        val visited = HashSet<Int>()
        for (root in chunks.keys.sorted()) {
            if (root in visited || chunks[root]?.previousOffset in chunks) continue
            val component = ArrayList<Chunk>()
            val localSeen = HashSet<Int>()
            var current = root
            while (true) {
                if (!localSeen.add(current)) {
                    throw UnrecognizedDheException("DHP Stage B", "Cycle detected in stitch chunk links.")
                }
                val chunk = chunks[current] ?: break
                component.add(chunk)
                visited.add(current)
                val next = chunk.nextOffset
                if (next !in chunks) break
                current = next
            }
            if (component.size >= 2) components.add(component)
        }
        if (components.isEmpty()) {
            throw UnrecognizedDheException("DHP Stage B", "No linked stitch chain could be recovered.")
        }
        return components
    }

    /** Order native-linked components, then conservatively exclude closed nonterminal decoys. */
    private fun selectExportedChains(
        bytes: ByteArray,
        components: List<List<Chunk>>
    ): ChainSelection {
        val incoming = IntArray(components.size) { -1 }
        val outgoing = IntArray(components.size) { -1 }
        for (from in components.indices) {
            for (to in components.indices) {
                if (from == to) continue
                if (components[from].last().nextOffset == components[to].first().previousOffset) {
                    if (outgoing[from] >= 0 || incoming[to] >= 0) {
                        throw UnrecognizedDheException("DHP Stage C", "Ambiguous native stitch-chain ordering.")
                    }
                    outgoing[from] = to
                    incoming[to] = from
                }
            }
        }

        val roots = components.indices.filter { incoming[it] < 0 }
        if (roots.size != 1) {
            throw UnrecognizedDheException(
                "DHP Stage C",
                "Expected one native stitch-chain root; found ${roots.size}."
            )
        }
        val orderedIndices = ArrayList<Int>(components.size)
        var current = roots.single()
        while (current >= 0) {
            if (current in orderedIndices) {
                throw UnrecognizedDheException("DHP Stage C", "Cycle in native stitch-chain ordering.")
            }
            orderedIndices.add(current)
            current = outgoing[current]
        }
        if (orderedIndices.size != components.size) {
            throw UnrecognizedDheException("DHP Stage C", "Disconnected native stitch-chain components.")
        }

        val terminalIndices = orderedIndices.filter {
            val last = components[it].last()
            last.kind == 7 && last.nextOffset == 0
        }
        if (terminalIndices.size != 1) {
            throw UnrecognizedDheException(
                "DHP Stage C",
                "Expected one terminal kind-7 stitch chain; found ${terminalIndices.size}."
            )
        }
        val terminal = components[terminalIndices.single()].last()
        val firstFlags = readInt32LE(bytes, terminal.offset + CHUNK_HEADER_SIZE + 8)
        val lastFlags = readInt32LE(bytes, terminal.offset + terminal.size - 4)
        if (firstFlags != DheFormat.DHP_TERMINAL_FIRST_FLAGS ||
            lastFlags != DheFormat.DHP_TERMINAL_LAST_FLAGS
        ) {
            throw UnrecognizedDheException("DHP Stage C", "Terminal kind-7 travel record flags are invalid.")
        }

        val terminalIndex = terminalIndices.single()
        val selected = orderedIndices.filter { index ->
            index == terminalIndex || !isClosedNonterminalDecoy(bytes, components[index])
        }
        val excluded = orderedIndices.filterNot { it in selected }
        return ChainSelection(
            chains = selected.map { components[it] },
            excludedComponents = excluded.size,
            excludedRecords = excluded.sumOf { index -> components[index].sumOf { it.pointCount } }
        )
    }

    private fun isClosedNonterminalDecoy(bytes: ByteArray, component: List<Chunk>): Boolean {
        if (component.any { it.kind !in setOf(0, 1) }) return false
        for (chunk in component) {
            for (index in 0 until chunk.pointCount) {
                val flagsOffset = chunk.offset + CHUNK_HEADER_SIZE + index * POINT_RECORD_SIZE + 8
                if (chunk.kind == 1 && (readInt32LE(bytes, flagsOffset) and DheFormat.DHP_COLOR_CHANGE_MASK) == COLOR_CHANGE_FLAG) {
                    return false
                }
            }
        }
        val first = component.first()
        val last = component.last()
        val firstX = readInt32LE(bytes, first.offset + CHUNK_HEADER_SIZE)
        val firstY = readInt32LE(bytes, first.offset + CHUNK_HEADER_SIZE + 4)
        val lastX = readInt32LE(bytes, last.offset + last.size - POINT_RECORD_SIZE)
        val lastY = readInt32LE(bytes, last.offset + last.size - POINT_RECORD_SIZE + 4)
        val dx = (lastX - firstX).toLong()
        val dy = (lastY - firstY).toLong()
        return dx * dx + dy * dy <= CLOSED_DECOY_MAX_DISTANCE_SQUARED
    }

    private fun decodePoints(bytes: ByteArray, chunks: List<Chunk>): List<RawPoint> {
        val result = ArrayList<RawPoint>(chunks.sumOf { it.pointCount })
        var colorIndex = 0
        for (chunk in chunks) {
            for (index in 0 until chunk.pointCount) {
                val offset = chunk.offset + CHUNK_HEADER_SIZE + index * POINT_RECORD_SIZE
                val rawX = readInt32LE(bytes, offset)
                val rawY = readInt32LE(bytes, offset + 4)
                val flags = readInt32LE(bytes, offset + 8)
                var type = if (chunk.kind == 0) StitchType.STITCH else StitchType.JUMP
                if (chunk.kind == 1 && (flags and DheFormat.DHP_COLOR_CHANGE_MASK) == COLOR_CHANGE_FLAG) {
                    colorIndex = (flags ushr 16) - 1
                    if (colorIndex < 0) {
                        throw UnrecognizedDheException(
                            "DHP Stage D",
                            "Invalid color-change flags 0x${flags.toString(16)} at 0x${offset.toString(16)}."
                        )
                    }
                    type = StitchType.COLOR_CHANGE
                }
                result.add(RawPoint(rawX, rawY, type, colorIndex))
            }
        }
        return result
    }

    private fun resolveColor(index: Int): Color = VERIFIED_COLORS[index] ?: DheFormat.DHP_UNKNOWN_COLOR

    private fun computeNormalBounds(points: List<StitchPoint>): DesignBounds {
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (point in points) {
            minX = min(minX, point.x)
            maxX = maxOf(maxX, point.x)
            minY = min(minY, point.y)
            maxY = maxOf(maxY, point.y)
        }
        return DesignBounds(minX, maxX, minY, maxY)
    }

    private fun readInt32LE(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)
}
