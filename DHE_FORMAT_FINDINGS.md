# DHE format: what is verified, what is not

Evidence base: 6 real files (6-PATTA, 154_TOP, 130_TOP_HALKI, 9, 12, 17), reference-viewer exports for 3 of them
(CSV + statistics), and 16 controlled "probe" files run through the reference viewer (packs 1-3).
"Verified" means it held on every file listed. Anything else is marked as a hypothesis.

## 1. Facts that held on all six files (format-level, may be coded as constants)

| #   | Fact                                                                                                                                                                                                       | Evidence                                                         |
| --- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------- |
| F1  | Colour count is a uint16 at 0x10; palette is `count` RGB triples from 0x1C                                                                                                                                 | 6/6, palette matches the reference legend                        |
| F2  | Header bytes 0-3 (2562 / 7070) and the colour count (20) are identical in all files. They are NOT the design size                                                                                          | 6/6                                                              |
| F3  | The stream starts at 0x538 and is made of 3-byte records `[opcode, b1, b2]`                                                                                                                                | 6/6                                                              |
| F4  | The first record is a zero-length "++ jump": `opcode` = anchor, `b1`/`b2` = the two bias numbers (Y bias first), both < 61 and different                                                                   | 6/6; the reference viewer reads biases from here (probes P6, Q5) |
| F5  | Short coordinate bytes (< 61) decode as `(byte - bias) mod 61`; the bias flips between the two values after each short byte                                                                                | 6/6, 0 mismatches vs 3 reference CSVs                            |
| F6  | Bias-phase checksum: flipping only on short bytes lands exactly on the end-of-file record's phase                                                                                                          | 6/6                                                              |
| F7  | Long bytes (>= 61) use `byte - longSub`; the offset depends on axis and bias phase (two values per file). Chains of jumps over 7.0 mm wrap modulo 49 into 61..109                                          | 6/6                                                              |
| F8  | Coordinate alphabet is 0..109. One stray byte (169) in one file                                                                                                                                            | 5/6 clean                                                        |
| F9  | Records whose (b1,b2) equal the bias pair in either phase are zero-delta (null) records: colour change, sequin, null jump, end-of-file. A move opcode carrying that payload is padding and must be skipped | 6/6 (56 in the first file)                                       |
| F10 | Each direction has two opcodes. Across the three directions other than "left-down", the two codes alternate 99.88-99.98% of the time. The fourth direction is random                                       | 6/6                                                              |
| F11 | A jump opcode is usually its stitch opcode + 1 (the +- direction's jump is the exception)                                                                                                                  | 6/6                                                              |
| F12 | With the anchor fixing "++", the correct direction assignment is the unique most compact (smallest bounding area) of the 6 possibilities. Margin 2x to 54x                                                 | 6/6                                                              |
| F13 | Colour index goes up by 1 per colour change; colours beyond the file's palette use a 15-colour repeating fallback list                                                                                     | confirmed by the reference app's 48-colour legend                |
| F14 | Reference "Stitches" counts the start point plus every stitch, jump and colour change                                                                                                                      | 229,571 / 59,029 / 42,252 exact                                  |

## 2. Per-file settings (these differ per file: NEVER hardcode)

| File          | Bias (Y,X) | Anchor opcode                    | Long offsets (A,B)                                                    | Reference / decoded result                                           |
| ------------- | ---------- | -------------------------------- | --------------------------------------------------------------------- | -------------------------------------------------------------------- |
| 6-PATTA       | 41, 35     | 0x7A                             | 37, 38                                                                | Ref: 414.2 x 1123.8 mm, 1,217 jumps, 47 colour changes               |
| 154_TOP       | 48, 39     | 0x7F                             | 39, 30                                                                | Ref: 702.2 x 1197.4 mm, 878 jumps, 0                                 |
| 130_TOP_HALKI | 7, 59      | 0x71                             | 14, 37                                                                | Ref: 818.3 x 1079.9 mm, 1,063 jumps, 1 (v5: 833.5 x 1078.7, 1,061 j) |
| 9             | 2, 60      | 0x7F                             | 35, 44 (22 mixed `60<->long` crossovers; previously estimated 30, 39) | No reference export (v5 decoded: 752.7 x 734.6 mm, 869 jumps, 15 cc) |
| 12            | 60, 37     | 0x72                             | 46, 27                                                                | No reference export (v5 decoded: 742.2 x 733.9 mm, 768 jumps, 15 cc) |
| 17            | 59, 49     | 0xB6 (the higher "++ jump" code) | 43, 46                                                                | No reference export (v5 decoded: 727.1 x 739.2 mm, 1,252 jumps, 15 cc) |

## 3. What the reference viewer does (from probes; it is NOT a spec)

| Probe                                                                                       | Result                                                       | Meaning                                                                                 |
| ------------------------------------------------------------------------------------------- | ------------------------------------------------------------ | --------------------------------------------------------------------------------------- |
| Key block 0x128 zeroed or swapped (P1-P3)                                                   | identical                                                    | not used                                                                                |
| Tail wiped (P4)                                                                             | identical                                                    | end marker not needed                                                                   |
| First 40% of stream, no tail (P5)                                                           | opens a prefix; 13 of 23,502 rows differ, all long-byte rows | no end marker needed; it also calibrates long offsets from jumps (this prefix had none) |
| First record bias byte changed (P6, Q5)                                                     | garbage, 10 m wide                                           | biases read from the first record; it does no validation                                |
| First record opcode changed to a non-++ role (Q4)                                           | garbage, same counts and thread length                       | opcode roles are derived from the anchor                                                |
| Preamble 0x140-0x527, bytes before the stream, constant block zeroed or swapped (Q1-Q3, Q6) | identical                                                    | not used                                                                                |
| Every opcode shifted by a constant (R1-R3)                                                  | identical                                                    | works from relative differences                                                         |
| First opcode switched to the other "++ jump" code (R4)                                      | identical                                                    | either code works as anchor                                                             |

Conclusion: its decoder needs only the first record plus the stream. It has NO sanity checks, so "it opens everything"
does not mean "it decodes everything correctly". Do not copy that behaviour.

## 4. Known open items (do not fake these)

1. Exact rule that generates each file's opcode table (offsets of +0x20 / +0x33 appear but no full formula).
2. Why the "left-down" direction's two opcodes look random.
3. 130_TOP_HALKI: 6 jump rows differ by 0.1 mm in Y (explains its 1.2 mm height gap), and the reference adds a colour change
   and two jumps after the last record. Files 130 and 17 both have a non-zero trailer; this may be related (unproven).
4. DHA and DHP formats (the reference app lists them as supported).
5. Long-offset calibration is statistical; with no jumps in a file it cannot be calibrated (`longOffsetsCalibrated = false` lowers confidence to `LowConfidence`).
6. Sequin opcodes in the 6 real files carry tiny non-zero 2–3 byte payloads (`<= 20` unique payloads, 0 longs) at high repeat counts (`>= 4,117` in real samples; solver minimum `SEQUIN_MIN_COUNT = 20`); synthetic test streams may also use `>= 99%` null-payload high-frequency opcodes. Both are supported cleanly without hardcoded sequin opcodes.
