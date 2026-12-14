package com.example.dhepreviewer.parser

import androidx.compose.ui.graphics.Color

/**
 * Format-level invariants (`F1`–`F14` in `DHE_FORMAT_FINDINGS.md`) and sample-justified
 * verification thresholds for decoding `.dhe` stitch streams.
 *
 * Contains NO per-sample constants (no fixed bias pair, opcode tables, long offsets, or EOF bytes).
 */
object DheFormat {
    /** F1: 256-byte (`0x000..0x0FF`) fixed metadata & RGB palette header block. */
    const val HEADER_SIZE = 0x100
    const val EXTENTS_OFFSET = 0
    const val PALETTE_COUNT_OFFSET = 16
    const val PALETTE_START_OFFSET = 28

    /** F3: Stitch stream starts at `0x0538` across 6/6 studied `.dhe` files. */
    const val PREFERRED_STREAM_START = 0x0538

    /** F1, F3: Fallback scan floor when `0x0538` does not pass head validation. */
    const val MIN_SCAN_START = 0x0100
    const val MAX_STREAM_SCAN_BYTES = 0x0800

    /** F4: Fixed 3-byte `[opcode, byte1, byte2]` stream record stride and 0.1 mm coordinate scale. */
    const val RECORD_SIZE = 3
    const val MM_PER_UNIT = 0.1f

    /** F3, F4: Minimum plausible `.dhe` size (preferred header/gap + at least 4 records). */
    const val MIN_VALID_FILE_BYTES = HEADER_SIZE + RECORD_SIZE * 4

    /** F5, F6: Head anchor opcodes and EOF opcodes are `>= 0x60`. */
    const val HEAD_MIN_OPCODE = 0x60

    /** F8, F9, F13: Short displacements occupy `0..60` (mod 61); `>= 61` signals long displacements. */
    const val COORD_MODULUS = 61

    /** F9, F13: Long byte alphabet spans `61..109` with period `49` (`109 - 61 + 1`). */
    const val LONG_WRAP_MAX_BYTE = 109
    const val LONG_WRAP_MODULUS = 49

    /** F13: Observed baseline max single-step jump delta (`7.0 mm`) used when no mixed/wrap anchor is present. */
    const val JUMP_CLUSTER_DEFAULT_MAX_DELTA = 70

    /** F13: Observed unwrapped ceiling for wrapped jump chains (`10.1 mm`) and trailing stitches (`9.9 mm`). */
    const val WRAP_JUMP_UNWRAP_MAX_DELTA = 101
    const val WRAP_STITCH_UNWRAP_MAX_DELTA = 121
    const val TRAILING_STITCH_UNWRAP_MAX_DELTA = 99
    const val JUMP_CHAIN_MIN_DELTA = 78

    /** F13: Byte windows for detecting wrap-around on long stitch and long jump histograms. */
    const val JUMP_CLUSTER_MIN_BYTE = 75
    const val STITCH_WRAP_HI_START_BYTE = 107
    const val STITCH_WRAP_LO_END_BYTE = 77
    const val JUMP_WRAP_LO_END_BYTE = 71

    /** F6: Stream end run starts at `>= 0x60` opcode followed by `>= 3` aligned `[b1, b2]` bias pairs. */
    const val MIN_END_RUN_PAIRS = 3

    /** F10, F12: Prefix record window for bipartite opcode graph and direction-area search. */
    const val ANALYSIS_PREFIX_RECORDS = 25_000

    /** Stage D.2: Classification heuristics for rare zero-delta color changes vs frequent sequins. */
    const val COLOR_CHANGE_MIN_RARE_FLOOR = 5
    const val COLOR_CHANGE_RARE_DIVISOR = 100
    const val SEQUIN_MIN_COUNT = 20
    const val SEQUIN_MAX_UNIQUE_PAYLOADS = 20
    const val SEQUIN_REPEAT_RATIO = 50
    const val SEQUIN_MIN_NULL_PERCENT = 99

    /** F5: Diagnostic preview slice from stream start (shared reports never include the whole file). */
    const val DIAGNOSTIC_HEAD_HEX_BYTES = 96

    /**
     * Stage F verification thresholds, calibrated from all 6 samples (`6-PATTA ++`, `154_TOP`,
     * `130_TOP`, `9`, `12`, `17`) and mutated negative fixtures:
     * - Alternation rate across bipartite 6 stitch ops is `>= 0.9993` on all 6 real samples.
     * - Direction bounding-box margin is `1.49x` (`130_TOP`) to `39.51x` (`6-PATTA`); `>= 1.35f` verifies cleanly.
     * - Coordinates outside `0..109` are `0.0%` on 5/6 samples and `0.0017%` (`1` record) on `130_TOP`.
     * - Normal stitches over `12.1 mm` are `<= 0.002%` on all 6 real samples (`F13`).
     * - Severe corruption (random bytes / DST / truncated garbage) breaches the `UNRECOGNIZED_*` bounds.
     */
    const val MIN_VERIFIED_RECOGNIZED_SHARE = 0.98f
    const val MIN_UNRECOGNIZED_RECOGNIZED_SHARE = 0.70f
    const val MAX_VERIFIED_OUTSIDE_ALPHABET_SHARE = 0.005f
    const val MAX_UNRECOGNIZED_OUTSIDE_ALPHABET_SHARE = 0.25f
    const val MAX_VERIFIED_OVER_12_1_MM_SHARE = 0.005f
    const val MIN_VERIFIED_DIRECTION_MARGIN = 1.35f
    const val MIN_VERIFIED_ALTERNATION_RATE = 0.98f
    const val MIN_UNRECOGNIZED_ALTERNATION_RATE = 0.75f
    const val MIN_UNRECOGNIZED_DIRECTION_CLASSES = 3
    const val MIN_COORD_OP_VALID_PERCENT = 98
    const val MIN_UNWRAPPED_JUMP_DELTA = 55

    /** DHA anchor-mate filters calibrated against all 3 DHAs and all 6 DHE samples. */
    const val DHA_ANCHOR_MIN_FREQUENCY_RATIO = 0.75
    const val DHA_ANCHOR_MIN_LONG_HIT_RATIO = 0.50
    const val DHA_ANCHOR_MIN_NULL_PROFILE_RATIO = 0.75
    const val DHA_ANCHOR_MIN_STRENGTH_MARGIN = 2.0
    const val DHA_ANCHOR_NULL_PROFILE_MIN_COUNT = 20
    const val DHA_VERSION_HINT_OFFSET = 6
    const val DHA_VERSION_HINT_VALUE = 0

    /** DHP container/chunk invariants verified against all 4 binaries and 309,948 CSV rows. */
    const val DHP_PAYLOAD_LENGTH_OFFSET = 0x0C
    const val DHP_HEADER_SIZE_FIELD_OFFSET = 0x1C
    const val DHP_FILE_HEADER_SIZE = 0xB8
    const val DHP_CHUNK_HEADER_SIZE = 20
    const val DHP_POINT_RECORD_SIZE = 12
    const val DHP_COLOR_CHANGE_FLAG = 0x17
    const val DHP_COLOR_CHANGE_MASK = 0xFFFF
    const val DHP_TERMINAL_FIRST_FLAGS = 0x15
    const val DHP_TERMINAL_LAST_FLAGS = 0x01
    const val DHP_COORDINATE_UNITS_PER_MM = 100f
    const val DHP_CLOSED_DECOY_MAX_DISTANCE_SQUARED = 25

    /** Reference-app default DHP colors; unknown indices remain placeholders and lower confidence. */
    val DHP_VERIFIED_COLORS = mapOf(
        0 to Color(0xFF009900),
        2 to Color(0xFFFF0000),
        4 to Color(0xFF00FFFF),
        10 to Color(0xFFFF0000),
        11 to Color(0xFFFFFF00),
        14 to Color(0xFF00FF00)
    )
    val DHP_UNKNOWN_COLOR = Color(0xFF808080)
    val DHP_STITCH_CHUNK_KINDS = setOf(0, 1, 2, 7)
    val DHP_MAGIC = byteArrayOf(0x2E, 0x44, 0x48, 0x50)

    /** Default 15-color fallback cycle after header thread palette entries (PDF legend `#0080FF` at index 11). */
    val FALLBACK_COLORS = listOf(
        Color(0xFF00CED1), // 1: #00CED1
        Color(0xFFFF8C00), // 2: #FF8C00
        Color(0xFF9370DB), // 3: #9370DB
        Color(0xFF20B2AA), // 4: #20B2AA
        Color(0xFFFF6347), // 5: #FF6347
        Color(0xFF3CB371), // 6: #3CB371
        Color(0xFFEE82EE), // 7: #EE82EE
        Color(0xFFFFD700), // 8: #FFD700
        Color(0xFF8A2BE2), // 9: #8A2BE2
        Color(0xFF00FA9A), // 10: #00FA9A
        Color(0xFFDC143C), // 11: #DC143C
        Color(0xFF0080FF), // 12: #0080FF
        Color(0xFFFF69B4), // 13: #FF69B4
        Color(0xFF7FFF00), // 14: #7FFF00
        Color(0xFF4682B4)  // 15: #4682B4
    )
}
