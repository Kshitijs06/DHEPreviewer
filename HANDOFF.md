# DHE Studio — Complete Engineering Handoff & Rulebook

**Repository Branch:** `dhepreviewer-v6-writer` (branched from `dhepreviewer-v5` `186c0dd`)  
**Last Updated:** 2026-12-18  
**Gradle / Android Studio Project Root:** [DHEPreviewer/](DHEPreviewer/)  
**App Package / ID:** `com.example.dhepreviewer`  
**Build Stack:** AGP `8.3.0`, Kotlin `1.9.22`, Gradle `8.6`, Compose BOM `2024.02.00`, Material 3, `minSdk 24`, `targetSdk 34`, `compileSdk 34`, JVM target `17` (requires JDK 17–21)

---

## 1. Purpose & Strict Scope

**DHE Studio** is a native Android preview-only viewer for proprietary `.dhe` computerized embroidery files. It parses `.dhe` binaries locally on-device using statistical/structural format invariants, validates decoding integrity before displaying anything, and renders interactive multi-color stitch paths with zoom/pan, jump/sequin overlays, palette inspection, and decoding diagnostics.

### Scope Boundaries
- **IN SCOPE:**
  - Opening, validating, decoding, and previewing `.dhe` embroidery designs (`Verified`, `LowConfidence`, or rejected `Unrecognized` with shareable diagnostic metadata).
  - **`.dhe` Writer Spike (`v6`):** Platform-neutral `StitchProgram` IR, `DheWriteProfile`, and `DheEncoder` emitting `.dhe` binaries from arbitrary stitch programs or decoded designs, plus `GenerateDheTestFiles` generating 7 external verification files in [generated/](generated/).
- **OUT OF SCOPE (CURRENTLY):**
  - No conversion or export to `.dst` or any other machine format.
  - No `.dha` or `.dhp` support.
  - No in-app PNG/SVG-to-stitch auto-digitizing yet (planned *after* `generated/*.dhe` pass external viewer, emCAD, and hardware checks).
  - No whole-file export inside diagnostic reports (diagnostic shares include only metadata + first 96 bytes from `0x0538` in hex).

---

## 2. Project Rules for Future Agents & Developers

Every developer or AI agent working on this codebase **must** obey these rules:

### MUST DO (Required Approach)
1. **Read [DHE_FORMAT_FINDINGS.md](DHE_FORMAT_FINDINGS.md) and [docs/SCOREBOARD.md](docs/SCOREBOARD.md) before modifying parser logic.**
2. **Treat files in [samples/](samples/) and [samples/manifest.json](samples/manifest.json) as ground truth.** Never loosen test tolerances or change expected test values to match buggy parser output. If parser and CSV disagree, fix the parser or document an empirical known difference.
3. **Derive every per-file decoding parameter mathematically from the file itself** (head record biases, stream start/end, opcode tables, direction signs, long-byte subtraction offsets, wraps).
4. **Keep ALL format-level constants in one single object: [DheFormat.kt](DHEPreviewer/app/src/main/java/com/example/dhepreviewer/parser/DheFormat.kt).** Every constant must cite its finding (`F1`–`F14`) or the samples justifying its verification threshold.
5. **Preserve the fail-loud verification model (`DecodeConfidence`):** Never display a broken decode as valid. Return `DecodeConfidence.Verified`, `DecodeConfidence.LowConfidence(reasons)`, or throw `UnrecognizedDheException(stage, reason, report)`.
6. **Follow the Scoreboard workflow on every new real `.dhe` file:**
   - First run the **unmodified** current decoder on the new file and record pass/fail in [docs/SCOREBOARD.md](docs/SCOREBOARD.md).
   - If it fails, investigate the underlying binary invariant, document it in [DHE_FORMAT_FINDINGS.md](DHE_FORMAT_FINDINGS.md), and fix only with a general rule—never a special case.
7. **Keep the test suite real and non-skipping:** Tests must fail loudly if any manifest file is missing (never `?: return`), must keep all mutation probes (`>= 9`), the `220`-seed randomized synthetic round-trip test, and the source-text guard test passing, and must verify all `./gradlew testDebugUnitTest assembleDebug` output verbatim after edits.

### CAN DO
- Adjust `DheFormat` verification thresholds only when newly captured real samples empirically require refinement, with comments explaining exact metrics across all samples.
- Improve UI ergonomics, rendering speed, Compose accessibility, or diagnostic telemetry without reintroducing header-extent lies or bypassing `DecodeReport`.
- Add new real `.dhe` samples (plus CSV/PDF references if available) to `samples/manifest.json` and [docs/SCOREBOARD.md](docs/SCOREBOARD.md).

### CANNOT DO (Strictly Forbidden)
1. **NO per-file or per-sample hardcoding anywhere in `src/main/`.** Zero hardcoded bias pairs (`35/41`, `48/39`, etc.), zero opcode lookup tables (`0x79, 0xB2, ...`), zero fixed long offsets (`37/38`, `39/30`), zero fixed EOF bytes (`0xF1`, `0xD6`), zero fixed `+0x20/+0x40/+0x33` opcode spacing rules as sole logic.
2. **NO silent fallback decoders.** Never reintroduce `fallbackProfile`, `parseWithLegacyFallback`, `DEFAULT_INITIAL_BIAS`, `DEFAULT_MOVE_SPECS`, etc. (enforced automatically by the guard test in [DheParserTest.kt](DHEPreviewer/app/src/test/java/com/example/dhepreviewer/parser/DheParserTest.kt)).
3. **NO tail-dependent decoding.** A file with a wiped tail, an unexpected non-zero trailer, or a 40% truncated prefix must decode cleanly forward from the stream head.
4. **NO trusting header bytes `0x00..0x03` as physical extents** (they are `2562 × 7070` identically across different designs) and never label the header/palette `"Header Extents"` or `"Header & Palette Verified"` in UI.
5. **NO faking or skipping test assertions.** Never relax `0.15f`/`0.2f` tolerances to mask decoder errors.

---

## 3. Version Evolution & Why the App Is Designed This Way

Understanding why previous versions failed prevents future regressions:

- **`v1`–`v3` (Single-Sample Hardcoded Parser):**
  - Hardcoded `6-PATTA ++.DHE`'s opcode table, biases `(35, 41)`, long offsets `(37, 38)`, EOF `0xF1`, and assumed header bytes `0..3` represented extents. Initially misread bias-pair `(35, 41)` null-payload movement records as real `±(0.6, 5.5) mm` moves (`56` spurious points) and used wrong fallback swatch `#007FFF` instead of `#0080FF`.
  - **Result:** Failed immediately on `154_TOP____.DHE` and `130_TOP_HALKI.DHE` because every file rotates its opcode set, picks new biases, and shifts long-byte offsets.
- **`v4` (Tail-Driven & Triad/Graph Heuristic Auto-Calibration with Legacy Fallback):**
  - Replaced hardcoded `6-PATTA` assumptions with tail scanning (`detectTailEofAndBiases` looking in the last `96` bytes), `+0x20/+0x40` & `+0x20/+0x33` triad matching, jump-graph fallback (`17.DHE`), and a mod-49 dense-cluster guess assuming the longest jump is `7.0 mm` (`109 - 70`).
  - **Why `v4` had critical flaws:**
    1. **Tail dependence:** Wiping the tail or cutting a file to its first 40% caused `detectTailEofAndBiases` to reject valid stitch data even though the third-party reference viewer decoded both from the head record.
    2. **Silent wrong renders (`fallbackProfile`):** When calibration failed (or on corrupted/30-random-byte inputs), `v4` silently fell back to `6-PATTA` constants or decoded garbage (`7489 × 5331 mm`) without strong confidence rejection.
    3. **Wrong assumption on `9.DHE` (`sub = 30, 39` vs true `35, 44`):** `v4` assumed the max long jump cluster hit `7.0 mm`, whereas `9.DHE`'s longest jumps are `6.5 mm`. `9.DHE` actually proves `sub = (35, 44)` via `22` consecutive `60 <-> long` crossovers (`96 - 61 = 35`, `105 - 61 = 44`), fixing neckline/sleeve alignment.
    4. **Fragile triad spacing heuristics:** Relied on `+0x20/+0x40` spacings observed only in early samples.
- **`v5` (Pure Format Invariants, Stages A–G & `DecodeReport`):**
  - Built solely from format invariants `F1`–`F14` empirically verified across all 6 files (`6-PATTA ++`, `154_TOP`, `130_TOP_HALKI`, `9`, `12`, `17`) and 16 controlled reference-viewer probes.
  - Zero tail requirement, zero legacy fallback, graph-based bipartite stitch decomposition (`F10`), mutual jump pairing (`F11`), area minimization (`F12`), short/long crossover offset solving (`F7`/`F13`), `< 55` universal jump mod-49 wrap, and explicit 3-tier `DecodeConfidence` reporting.
- **`v6` (Current Branch `dhepreviewer-v6-writer` — `.dhe` Writer Spike & Verification Harness):**
  - Added `ExtractedDheProfile` and `DheDesign.paletteRgb` to [DheModels.kt](DHEPreviewer/app/src/main/java/com/example/dhepreviewer/model/DheModels.kt) and populated them in [DheParser.kt](DHEPreviewer/app/src/main/java/com/example/dhepreviewer/parser/DheParser.kt) (with bipartite orientation capture, sparse/odd jump pairing fixes, and `mixed` crossover restriction `shortDelta >= 58`).
  - Added pure-Kotlin encoder module (`encoder/StitchProgram.kt`, `encoder/DheWriteProfile.kt`, `encoder/DheEncoder.kt`, `encoder/GenerateDheTestFiles.kt`) with zero `androidx.compose` dependencies and zero hardcoded per-sample tables.
  - Generated 7 `.dhe` test files in [generated/](generated/) and documented initial self-consistency tests + preliminary external web viewer checks in [docs/WRITER_FINDINGS.md](docs/WRITER_FINDINGS.md) and [generated/MACHINE_TEST_PROTOCOL.md](generated/MACHINE_TEST_PROTOCOL.md).

---

## 4. The `.dhe` Binary Format (Invariants & Mechanics)

See [DHE_FORMAT_FINDINGS.md](DHE_FORMAT_FINDINGS.md) for the compact evidence table (`F1`–`F14`). Here is how every piece works mechanically:

### 4.1 Container Header (`0x000..0x0FF` + Padding)
- **Header Extents (`0x00..0x03`)**: Identical `2562 / 7070` constants across distinct designs (`F2`). Ignored for physical size.
- **Color Count (`0x10`, UInt16 LE)**: Typically `20` (`F1`).
- **RGB Palette (`0x1C`, 3 bytes per color)**: `[R, G, B]` header colors. Indices `>= palette.size` cycle indefinitely through the 15-color fallback table (`DheFormat.FALLBACK_COLORS`, matching PDF legend `#0080FF` at fallback index `11`) without modulo on `headerPalette` (`F13`).
- **Stream Offset (`0x0538` nominal)**: In `6/6` real samples, padding fills `0x0100..0x0537` (which the third-party viewer ignores completely per probes `P1–P3, Q1–Q3, Q6`) and the stitch stream starts at `0x0538` (`F3`).

### 4.2 3-Byte Record Structure & Bias State Machine (`F4`–`F9`)
Every record is `[b0, b1, b2]`:
- **`b0`** = Opcode byte (`>= 0x60` for moves, sequins, color changes, and EOF marker).
- **`b1`** = Encoded Y displacement magnitude.
- **`b2`** = Encoded X displacement magnitude.

**Crucial Bias Rule (`F4`–`F7`):**
1. The first record at `streamStart` is `[anchorOpcode, biasY, biasX]` (`anchor >= 0x60`, `biasY < 61`, `biasX < 61`, `biasY != biasX`), typically with null movement.
2. Decoder maintains a rolling phase bias `curBias`, initialized to `biasY`.
3. For each axis in order (**Y first (`b1`), then X (`b2`)**):
   - **Short coordinate (`byte < 61`):**
     - `absMag = floorMod(byte - curBias, 61)` (in `0..60`, representing `0.0..6.0 mm`).
     - **`curBias` flips `biasY ↔ biasX` after reading the short byte.**
   - **Long coordinate (`byte >= 61`):**
     - `curBias` **does NOT flip** on a long byte (`61..109`).
     - Phase role before reading Y is `isRoleA = (curBiasY == biasY)`; before X is `isRoleA = (curBiasX == biasX)`.
     - Subtraction offset swaps between two per-file constants: `longSubA` (for `roleA`) vs `longSubB` (for `roleB`), so `absMag = byte - (isRoleA ? longSubA : longSubB)`.
     - Wait: notice why on `6-PATTA` (`biasY=41, biasX=35, subA=37, subB=38`), when `curBiasY == 41` (`roleA`), Y subtracts `37`; if Y was short, `curBias` flips to `35` (`== biasX -> roleA`), so X ALSO subtracts `37`! Conversely when Y sees `35`, Y subtracts `38` and X (seeing `41 != biasX`) ALSO subtracts `38`—meaning axis+bias symmetry is purely `curBiasY == biasY` / `curBiasX == biasX` (`roleA` vs `roleB`).
4. **End-of-File (`F6`) & Phase Checksum:**
   - Stream ends at `00 00 00` OR an aligned EOF opcode `>= 0x60` followed by `>= 6` bytes alternating strictly `[p0, p1, p0, p1, p0, p1]` where `{p0, p1} == {biasY, biasX}`. Anything afterward (e.g., `130_TOP` and `17` non-zero trailers) is ignored.
   - Across `6/6` real samples, short-only bias toggling lands **on the exact byte value `curBias == p0`** right at EOF (`biasPhaseChecksumPassed = true`).
5. **Null / Padding Payloads (`F9`):**
   - Any movement record carrying `(biasY, biasX)` or `(biasX, biasY)` still updates `curBias` for `b1` and `b2` (`2` short flips), then **skips emitting a `StitchPoint`** (prevents `56` phantom zig-zags in `6-PATTA` while matching CSV `0/131,448`).
   - Color-change and sequin records with `(biasY, biasX)` payload are **never** skipped.

### 4.3 Opcode Classes (`F10`–`F12`)
Every real file has:
- **`0..6` rare Color Change opcodes**: `100%` `{biasY, biasX}` payloads (`b1 in {by, bx} && b2 in {by, bx}`), frequency `< max(5, N / 100)`. Increments `colorIndex` by `1` per record without modulo.
- **`2` Sequin opcodes**: Zero long bytes (`>= 61`), frequent (`count >= 20`), and either low-cardinality tiny short payloads (`uniquePayloads <= 20` and `uniquePayloads * 50 < count`, e.g., `4,117..8,565` in real samples) OR `>= 99%` bias-pair payloads (for synthetic tests). Emits `StitchType.SEQUIN` without advancing `(x, y)` (skipped by reference CSV exports).
- **`16` Coordinate opcodes** (`> 98%` bytes in `0..109`):
  - **Top 8 by frequency** = Primary Stitches (`4` direction quadrants × `2` alternating role opcodes):
    - By **F10**, the `8` stitch opcodes always split into **`1` non-bipartite `(-, -)` pair** (permits consecutive same-op self-loops and cross-connects both halves) plus **`6` opcodes forming a near-perfect `3 + 3` bipartite graph** (`(+, +)`, `(+, -)`, `(-, +)` alternate `99.88%–99.98%+` cleanly across the two parts).
  - **Remaining 8** = Jumps (`4` direction quadrants × `2` alternating role opcodes):
    - Optimally paired via mutual adjacent-transition strength (`adjAll`).
    - By **F11**, jump pairs align with `(stitchOp + 1)` on 3 quadrants (and non-splitting pairs attach cleanly, leaving the `4th` detached pair like `(0xE6, 0xF9)` or `(0xDE, 0xF3)` matched bijectively to the remaining stitch class).
  - **Direction signs (`F12`):** `anchor` (`head[0]`) is in `(+, +)`. Enumerating valid class-pair matchings and assignments while computing bounding-box area (`(maxX - minX) * (maxY - minY)`) finds the unique compact minimum (`margin = 1.49x..39.51x` across all 6 samples).

### 4.4 Long Coordinates & Mod-49 Unwrapping (`F7`, `F13`)
- Valid byte alphabet is `0..109` (`1` single stray byte `169` in `130_TOP` = `0.0017%` of stream).
- Long displacements span `61..109` (`49` values):
  - When a jump delta + `sub` exceeds `109`, it wraps modulo `49` into `61..109`!
  - Because jumps `<= 60` (`6.0 mm`) always encode natively as short bytes (`< 61`), **100% of calibrated long jump bytes decoding `< 55` across all 6 real samples (`1,052 / 1,052` occurrences) are mod-49 ceiling wraps and unwrap via `+49` unconditionally** (before multi-step chain unwrapping).
  - **Multi-step jump chains (`unwrapJumpChainLongDeltas`):** Trim leading non-stitch entries (`firstStitch`) **before** unwrapping so trimmed leading jumps cannot leak `+49` onto the first stitch (`fixes 130_TOP row 1 X = -42 vs -91`). Then consecutive same-sign jumps extend wrapped steps `+49` (capped at `101` when `hasJumpWrap` else `109`; trailing stitches capped at `99` and overall stitch cap `121` = `12.1 mm`).

---

## 5. Production Architecture Deep-Dive

### 5.1 Parser Pipeline ([DheFormat.kt](DHEPreviewer/app/src/main/java/com/example/dhepreviewer/parser/DheFormat.kt), [DheModels.kt](DHEPreviewer/app/src/main/java/com/example/dhepreviewer/model/DheModels.kt), [DheParser.kt](DHEPreviewer/app/src/main/java/com/example/dhepreviewer/parser/DheParser.kt))

`DheParser.parse(fileName, bytes)` calls `parseWithReport(fileName, bytes)`, running Stages A–G cleanly:
1. **Preflight:** Reject `< MIN_VALID_FILE_BYTES (268)` or Tajima `.dst` headers (`"LA:"` ASCII prefix in 512B header) immediately with `UnrecognizedDheException("Stage A", ...)`.
2. **Header Palette:** `readUInt16LE(bytes, 0x10)` + `extractPalette(bytes, colorCount)`.
3. **Stage A (`locateStream`):** Checks `0x0538` first for valid `[b0 >= 0x60, b1 < 61, b2 < 61, b1 != b2]`. On failure, scans upward from `max(0x100, 0x1C + 3 * colorCount)` up to `+0x800` bytes (`scoreCandidateStreamStart` on first `600` records requiring `>= 85%` valid opcodes & `>= 90%` bytes in `0..109`).
4. **Stage B (`readHead`):** Parses `StreamHead(streamStartOffset, anchorOpcode, biasY, biasX)`.
5. **Stage C (`scanStream`):** Allocates primitive `IntArray` buffers (`opcodes, b1s, b2s, curBiasYs, curBiasXs`), scans forward to `00 00 00` or alternating tail run, checks `biasPhaseChecksumPassed`, catches mismatched-bias tail runs (`mismatchedTailBiases`, catching mutated head biases), and counts bytes `> 109`.
6. **Stage D (`solveOpcodes`):**
   - Classifies color-change & sequin opcodes without hardcoded lists.
   - `solveStandard8StitchAndJumps` (`>= 8` coordOps): enumerates all `C(8,2) = 28` `mm` candidates × `C(5,2) = 10` `3+3` bipartitions maximizing `-intra` edges (tie-breaking on cross edges + `mm` self-loops), computes `alternationRate`, pairs remaining jump ops (`optimalJumpPairs`), filters non-split `+1` jump attachments, evaluates candidate bounding areas (`36` combinations, or `6` additional rotations when a synthetic file lacks `mm` self-loops), pins `anchor` to `(+, +)` per `F12`, and detects if global unconstrained area is `>= 15%` smaller (`anchorMatchesPlusPlus = false`, catching non-`++` mutated anchors while recovering true geometry).
   - `solveCompactCoordSet`: handles minimal synthetic motifs (`4..7` coord ops).
7. **Stage E (`calibrateLongOffsets`):**
   - Collects mod-49 `canonicalDiff` (`subA - subB`) across consecutive same-sign long jumps on opposite roles.
   - Detects `mixed` (`short <-> long` consecutive same-sign jump transitions -> exact `(longByte - (shortDelta + 1)) mod 49`), falling back to `hasFullWrapJumpCeiling` / `findMaxDenseClusterByte` (`max - 70`) / `[55..101]` range fit when no `mixed` exists.
   - Sets `longOffsetsCalibrated = false` (instead of guessing) when `totalJumpLongs == 0`, allowing short coordinates to render with `LowConfidence`.
8. **Stage F (`verifyAndBuildReport`):**
   - Evaluates against `DheFormat` thresholds:
     - **Fatal (`Unrecognized`):** `< 4` records or `0` points, `outsideAlphabetShare > 25%`, `recognizedShare < 70%`, or `alternationRate < 0.75`.
     - **Warnings (`LowConfidence`):** `mismatchedTailBiases != null`, `biasPhaseChecksumPassed == false`, `!anchorMatchesPlusPlus`, `recognizedRecords < totalRecords`, `outsideAlphabetShare > 0.5%`, `over12_1MmShare > 0.5%`, `alternationRate < 0.98`, `directionMargin < 1.35x`, or `!longOffsetsCalibrated`.
9. **Stage G (`parseWithReport` / `parse`):** Returns `DheDesign(..., report)` or throws `UnrecognizedDheException(stage, reason, report)`. Also provides `formatDiagnosticHeadHex(bytes, 0x538)` (first 96 bytes as hex).

### 5.2 `.dhe` Writer Pipeline ([StitchProgram.kt](DHEPreviewer/app/src/main/java/com/example/dhepreviewer/encoder/StitchProgram.kt), [DheWriteProfile.kt](DHEPreviewer/app/src/main/java/com/example/dhepreviewer/encoder/DheWriteProfile.kt), [DheEncoder.kt](DHEPreviewer/app/src/main/java/com/example/dhepreviewer/encoder/DheEncoder.kt), [GenerateDheTestFiles.kt](DHEPreviewer/app/src/main/java/com/example/dhepreviewer/encoder/GenerateDheTestFiles.kt))
- **`StitchProgram` IR:** Platform-neutral representation (`Rgb`, `Command.{Stitch, Jump, ColorChange, Sequin}`, `palette`, `commands`) plus `StitchProgram.fromDecoded(DheDesign)` for re-encoding parsed designs.
- **`DheWriteProfile`:** Data-driven write parameters built via `DheWriteProfile.fromParsed(ExtractedDheProfile, headerTemplate)` — carries `headerTemplate` (`0x000..streamStart - 1`), `biasY`, `biasX`, `anchorOpcode`, `pp/pm/mp/mm` stitch & jump opcodes, `colorChangeOpcodes`, `sequinOpcodes`, `eofOpcode`, optional `(longSubA, longSubB)`, and `maxStepUnits` (default `60`, overrideable up to `109`), plus transform helpers (`shiftOpcodes`, `withBiases`, `withLongOffsets`, `withMaxStepUnits`).
- **`DheEncoder`:**
  - Clones `headerTemplate` (preserving `0x00..0x03` and `0x100..0x537`), writes palette count at `0x10` and `[R, G, B]` triples at `0x1C..0xFF`.
  - Maintains shared stitch+jump alternating track (`nextHalfIsB`) across `++`, `+-`, `-+` and seeded random selection across `--`, matching `F4`–`F11`.
  - Encodes short (`0..60`) and optional unwrapped long (`61..109`) steps, balances oversized axes evenly into `<= 60` short chunks (never emitting mod-49 wraps), splits `(biasY, biasX)` / `(biasX, biasY)` null-payload collisions (`stepXMag - 1`), and emits a 16-byte-aligned EOF alternating run + `8` zero bytes (`WRITER_FINDINGS.md`).
- **CLI Generator:** `./gradlew generate-dhe-testfiles` invokes `GenerateDheTestFiles` and writes the `7` `.dhe` fixtures in [generated/](generated/).

### 5.3 Android UI, Intent Routing, Storage & Canvas
- **[AndroidManifest.xml](DHEPreviewer/app/src/main/AndroidManifest.xml) & [MainActivity.kt](DHEPreviewer/app/src/main/java/com/example/dhepreviewer/MainActivity.kt):** `singleTask` launcher handling `ACTION_VIEW` for `content://` (`*/*` / typeless) and `file://` (`*.dhe`, `*.DHE`), tracking `incomingUri` and `uriVersion`.
- **[StudioPreferences.kt](DHEPreviewer/app/src/main/java/com/example/dhepreviewer/data/StudioPreferences.kt):** Stores `theme_mode` (`SYSTEM` / `LIGHT` / `DARK`), `canvas_bg_mode` (`AUTO` / `DARK` / `LIGHT`), and up to `15` `RecentDesignEntry` JSON records in `SharedPreferences("dhe_studio_prefs")`.
- **[DheViewerScreen.kt](DHEPreviewer/app/src/main/java/com/example/dhepreviewer/ui/DheViewerScreen.kt):** Coordinates file loading on `Dispatchers.IO`, `takePersistableUriPermission`, `ModalNavigationDrawer` (theme, canvas bg, recents quick-switch), `TopAppBar`, `BackHandler`, **LowConfidence warning banner** (showing reasons + `"Decode details"` button), **`DecodeDetailsSheetContent` bottom sheet**, **`DheControlPanel` Insights bottom sheet**, and **`UnrecognizedDheException` diagnostic formatter** (`ACTION_SEND` chooser via [HomeScreen.kt](DHEPreviewer/app/src/main/java/com/example/dhepreviewer/ui/HomeScreen.kt)).
- **[DheCanvas.kt](DHEPreviewer/app/src/main/java/com/example/dhepreviewer/ui/DheCanvas.kt):** Full-screen `Canvas` with centroid-anchored pinch zoom (`0.5×..40×`) and pan (`detectTransformGestures`), `remember(design, maxIdx)` `buildRenderCache` batching contiguous same-color `STITCH` segments into `Path`s, dashed jump strokes (`0.2 mm`), gold sequin circles, adaptive stroke widths (`maxOf(0.35f, 0.55f / effectiveScale)`), `94%` fit margin, and decoded-size empty-stitch notice.
- **[DheControlPanel.kt](DHEPreviewer/app/src/main/java/com/example/dhepreviewer/ui/DheControlPanel.kt):** Top summary row (`Size` from `bounds.widthMm × bounds.heightMm`, `Colors`, `Payload`), wrapping `FlowRow` stats (`Bounds`, `Stitches`, `Jumps`, `Sequins`, `C.Changes`), horizontal RGB palette strip (`#1..N`), `Jumps` / `Sequins` `FilterChip`s, `Reset View`, **`Decode details`**, and 0–100% playback slider.
- **[Theme.kt](DHEPreviewer/app/src/main/java/com/example/dhepreviewer/ui/theme/Theme.kt):** `DarkPalette` / `LightPalette` Material 3 themes (`LocalDhePalette`) with edge-to-edge status/nav bar contrast updates.

---

## 6. Verified Ground Truth, Manifest & Scoreboard

Full details live in [samples/manifest.json](samples/manifest.json) and [docs/SCOREBOARD.md](docs/SCOREBOARD.md):

| Sample ID | Normal Stitches | Jumps | Sequins | Color Changes | Bounds (`mm`) | Biases `(Y, X)` | Long Offsets `(A, B)` | Validation & Confidence |
|---|---|---|---|---|---|---|---|---|
| `6-PATTA` | `228,306` | `1,217` | `10,992` | `47` | `414.2 × 1123.8` | `(41, 35)` | `(37, 38)` | `Verified`; `0` diffs across all `131,449` partial CSV rows; `815.3 cm` jump, `7.0 mm` max jump, `695.1 m` stitch; PDF `#0080FF` verified |
| `154_TOP` | `58,150` | `878` | `14,378` | `0` | `702.2 × 1197.4` | `(48, 39)` | `(39, 30)` | `Verified`; `0` diffs across all `59,029` CSV rows |
| `130_TOP` | `41,187` | `1,061` | `16,822` | `0` | `833.5 × 1078.7` | `(7, 59)` | `(14, 37)` | `Verified`; `42,252` CSV rows match with exact asserted `6` `0.1 mm` Y-unit jump diffs + `3` extra trailing rows |
| `9` | `95,145` | `869` | `8,937` | `15` | `752.7 × 734.6` | `(2, 60)` | `(35, 44)` | `Verified`; manifest counts & bounds pass |
| `12` | `99,148` | `768` | `8,304` | `15` | `742.2 × 733.9` | `(60, 37)` | `(46, 27)` | `Verified`; manifest counts & bounds pass |
| `17` | `101,493` | `1,252` | `11,597` | `15` | `727.1 × 739.2` | `(59, 49)` | `(43, 46)` | `Verified`; manifest counts & bounds pass |

Also tested earlier in `v4` AVD runs (not bundled in `samples/`, pending re-test on `v5`): `8-CENTER.DHE` (`82,326` stitches, `869` jumps, `774.3 × 793.3 mm`) and `16.DHE` (`95,145` stitches, `869` jumps).

---

## 7. Build, New-PC Setup & Verification Playbook

### New-PC Setup (macOS / Windows / Linux)
1. Install **JDK `17`–`21`** and **Android SDK Platform `34`** (or open `DHEPreviewer/` in Android Studio to install automatically).
2. Clone the repository and check out `dhepreviewer-v6-writer`:
   ```bash
   git clone <repo-url> DHEPreviewer
   cd DHEPreviewer
   git checkout dhepreviewer-v6-writer
   ```
3. Create `DHEPreviewer/local.properties` (git-ignored, machine-specific):
   - macOS: `sdk.dir=/Users/<you>/Library/Android/sdk`
   - Windows: `sdk.dir=C\:\\Users\\<you>\\AppData\\Local\\Android\\Sdk`
   - Linux: `sdk.dir=/home/<you>/Android/Sdk`
4. Run all unit tests (against tracked [samples/](samples/)) and build the debug APK (`DHEPreviewer/app/build/outputs/apk/debug/app-debug.apk`):
   ```bash
   cd DHEPreviewer
   # macOS / Linux:
   ./gradlew testDebugUnitTest assembleDebug --no-daemon
   ./gradlew generate-dhe-testfiles
   ./gradlew installDebug

   # Windows (requires JDK 17–21 in JAVA_HOME):
   gradlew.bat testDebugUnitTest assembleDebug --no-daemon
   gradlew.bat generate-dhe-testfiles
   gradlew.bat installDebug
   ```

### Test Coverage (`23` unit tests total — latest run before docs polish: `23 passed, 0 failed, 0 skipped`)
- **[DheParserTest.kt](DHEPreviewer/app/src/test/java/com/example/dhepreviewer/parser/DheParserTest.kt) (`16` tests):**
  1. Manifest validation across all 6 real `.DHE` binaries + full CSV row-by-row checks (`6-PATTA`, `154_TOP`, `130_TOP`).
  2. `6-PATTA` path lengths (`815.3 cm` jump, `7.0 mm` max, `695.1 m` stitch) & PDF fallback colors (`#00CED1`, `#0080FF`).
  3. Null-payload movement skipping vs preserved color-change points & shifted stream start location (`0x0568`).
  4. `9` Mutation Probes (on `154_TOP` & `130_TOP`): `0x100..0x537` wipe/swap, tail wipe, 40% prefix cut, constant opcode shift (`-3`/`+1`), alternate `++` jump anchor, corrupted head bias byte, non-`++` first opcode, `30` injected random stream bytes (`-> LowConfidence`), and `.dst`/random/empty/tiny rejection (`-> UnrecognizedDheException`).
  5. `220`-seed randomized synthetic round-trip (`StreamEncoder` generating random distinct `< 61` biases, random `F10`/`F11` opcode tables, random `(longSubA, longSubB)`, nulls/sequins/CCs, with/without EOF tail + trailer).
  6. Source-text guard test proving `DheParser.kt` contains none of `DEFAULT_MOVE_SPECS`, `DEFAULT_INITIAL_BIAS`, `fallbackProfile`, `parseWithLegacyFallback`.
- **[DheEncoderTest.kt](DHEPreviewer/app/src/test/java/com/example/dhepreviewer/encoder/DheEncoderTest.kt) (`7` tests):**
  1. All 6 real sample re-encodings decode back with matching geometry, stitch/jump/CC bounds, and aligned `00`-terminated EOF tails.
  2. Parameter variants (borrowed `6-PATTA` profile + shifted opcodes + alternate `(biasY, biasX)` + long offsets disabled) round-trip cleanly.
  3. `220`-seed randomized synthetic `StitchProgram` -> `DheEncoder` -> `DheParser` round-trips, zero null-collision / out-of-alphabet checks, small-design tests (`1/5/12/50/500`), generated file inspection (`generated/`), and no-Android / no-hardcoding guard test.

### Live AVD Verification (`Pixel_4a_API_32_2`, API 32)
- `17.DHE`: `Verified` render, `Size: 727.1×739.2 mm` (Insights), `Decode details`: `Stream start 0x538`, `114423 / 114423`, `End run detected: true`, `Phase checksum: true`, `Alternation rate: 0.9998`, `Direction margin: 55.97x`, `Long offsets calibrated: true (A=43, B=46)`.
- `9_corrupt30.dhe` (30 random stream bytes injected): triggers top `Low confidence:` warning banner listing specific causes and `"Decode details"` action.
- `bad_random.dhe` (Tajima `.dst` header fixture): rejected cleanly on Home (`Stage A`) with `"Share diagnostic report"` opening the Android Sharesheet.

---

## 8. Project Progress, Open Items & What To Do Now

### Completed Through `v6` Writer Spike (2026-12-18)
- `v5` parser/UI validated on `6/6` real `.DHE` samples (`16/16` unit tests) + Pixel 4a API 32 AVD.
- `v6` writer spike implemented (`StitchProgram`, `DheWriteProfile`, `DheEncoder`, `GenerateDheTestFiles`, `DheEncoderTest`), producing `7` `.dhe` test files in [generated/](generated/) with `23/23` unit tests and debug APK build passing in our own decoder (`decodes back to the same geometry in our parser`).
- **Preliminary external check (`https://prithvirajdesigner.com/viewer/`):**
  - Tested `4` small files: `probe_all_features.dhe`, `tiny_50_stitches.dhe`, and `badge_demo.dhe` were accepted (though reported stats/dimensions differed sharply from `DheParser`), while `tiny_5_stitches.dhe` was rejected (`Not a readable Dahao design (no stitch data).`).
  - Large generated files (`reencode_154.dhe`, `reencode_9.dhe`, `reencode_9_variant.dhe`) remain untested there.
- **Emulator `Stitch Viewer` check (`com.stitchviewer.embroidermodder.embroideryviewer.dstfile`):** Attempted on `Medium_Phone_API_37.0`, but the AVD crashed repeatedly under local RAM/GPU pressure before opening the files.

### What To Do Now (Next Immediate Steps)
1. **Verify `generated/*.dhe` externally (Checklist in [generated/MACHINE_TEST_PROTOCOL.md](generated/MACHINE_TEST_PROTOCOL.md)):**
   - **Android phone (`Stitch Viewer`):** Copy `generated/` (+ `154_TOP____.DHE` and `9.DHE`) to phone storage and verify previews, stitch counts, colors, and bounds.
   - **Web viewer (`https://prithvirajdesigner.com/viewer/`):** Manually drag-and-drop `reencode_154.dhe`, `reencode_9.dhe`, `reencode_9_variant.dhe` vs raw `154_TOP____.DHE` and `9.DHE` to check whether large re-encodings match originals and clarify why small synthetic files showed different counts/bounds.
   - **Desktop Reference Viewer, emCAD & Real Hardware:** Run through [generated/MACHINE_TEST_PROTOCOL.md](generated/MACHINE_TEST_PROTOCOL.md) safely with frame/contour trace before any physical stitching, and fill out the results table in `MACHINE_TEST_PROTOCOL.md`.
2. **Decoder follow-up for small / synthetic `.dhe` files (documented in [docs/WRITER_FINDINGS.md](docs/WRITER_FINDINGS.md) §3):**
   - Improve compact-stream handling (`1..7` coord opcodes, `>= 2` records when `hasEndRun && biasPhaseChecksumPassed`) and treat missing long offsets as valid when zero long bytes (`>= 61`) exist in the stream, so small generated designs decode cleanly as `Verified` instead of `LowConfidence`/`Unrecognized`.
3. **Next product phase (after external format verification succeeds):**
   - Add `.dhe` export/save support in the Android app (or server/CLI pipeline) and build vector/image -> `StitchProgram` digitizing (satin/tatami/run fills, trims, color stops) emitting `.dhe` via `DheEncoder`.

### Carry-Over Format & Sample Open Items
1. **External v4-tested samples (`8-CENTER.DHE` & `16.DHE`):** Re-verify on `v5`/`v6` when available and log results in [docs/SCOREBOARD.md](docs/SCOREBOARD.md).
2. **`130_TOP_HALKI` trailing/jump delta:** `6` jump rows differ by `0.1 mm` in Y (`1078.7` vs reference `1079.9 mm`) and the third-party CSV appends `3` trailing rows (`1` CC + `2` jumps) not decoded from the `.dhe` record stream (possibly related to non-zero trailers present on `130_TOP` and `17`).
3. **`6-PATTA` CSV partial coverage:** `DOC-20261211-WA0000.csv` covers only rows `0..131,448` (~57%); remainder is checked via aggregate PDF/screenshot statistics.
4. **Unexplained container & encoding patterns:** Meaning of header bytes `0x100..0x537` (`0x128` key block), algebraic rule generating per-file opcode tables, why `(-, -)` permits non-bipartite random opcodes, and whether hardware/emCAD accepts null-payload sequins or 16-byte-aligned zero-padded EOF tails.
