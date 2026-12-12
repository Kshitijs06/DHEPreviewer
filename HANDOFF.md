# DHE Studio — Technical Handoff (Preview-Only)

**Last Updated:** 2026-12-12  
**Gradle / Android Studio Project Root:** `DHEPreviewer/`  
**App Package / ID:** `com.example.dhepreviewer`  
**Build Stack:** AGP `8.3.0`, Kotlin `1.9.22`, Gradle `8.6`, Compose BOM `2024.02.00`, Material 3, `minSdk 24`, `targetSdk 34`, `compileSdk 34`, JVM target `17` (requires JDK 17–21)  
**Verified Designs:** `samples/6-PATTA ++/6-PATTA ++.DHE` (723,264 bytes), `154_TOP++++.DHE`, `130_TOP+HALKI.DHE`, `8-CENTER.DHE`, `9.DHE`, `12.DHE`, `16.DHE`, `17.DHE`

---

## 1. What the Application Does

**DHE Studio** is a native Android app (Kotlin + Jetpack Compose, Material 3) that opens, parses, and interactively previews proprietary `.dhe` embroidery files on-device.

### Current Capabilities
- **Home & Recents (`HomeScreen.kt`, `StudioPreferences.kt`):**
  - Launches into a Home screen with an **Open .dhe file** action and a **Recents** list persisted in `SharedPreferences` (up to 15 entries storing URI, filename, dimensions in mm, stitch count, color count, and last-opened timestamp).
  - Takes persistable read URI grants (`takePersistableUriPermission`) for files opened via the system document picker so recent items reopen cleanly across app restarts; handles expired temporary external URI grants gracefully.
  - Supports deleting individual recent entries or clearing all recents.
- **External Intent & In-App File Opening (`MainActivity.kt`, `AndroidManifest.xml`):**
  - `MainActivity` is `singleTask` with `ACTION_VIEW` filters for `content://` URIs (WhatsApp, Downloads, Drive, file managers) and `file://` `*.dhe` / `*.DHE` URIs.
  - `onNewIntent` updates `incomingUri` and increments `reloadToken` so opening a new file while the app is running reloads cleanly.
  - In-app picker uses `ActivityResultContracts.OpenDocument()` and parses bytes off the main thread on `Dispatchers.IO`.
- **Full-Screen Interactive Stitch Canvas (`DheCanvas.kt`):**
  - Occupies the full viewport below the top bar (`fillMaxSize()`, `clipToBounds()`).
  - Supports **centroid-anchored pinch-to-zoom** (`0.5×..40×`) and **drag panning** so zooming stays locked under the pinch midpoint.
  - Caches `DesignRenderCache` (`remember(design, maxIdx)`) off the draw frame by batching contiguous same-color `STITCH` segments into `Path` objects, plus optional `jumpPath` and `sequinCenters`.
  - Uses adaptive thread stroke widths (`maxOf(0.35f, 0.55f / effectiveScale)` mm, butt/bevel joins when zoomed out, round caps/joins when zoomed in) and a `94%` initial fit margin.
- **App Options Drawer & Insights Bottom Sheet (`DheViewerScreen.kt`, `DheControlPanel.kt`, `StudioIcons.kt`):**
  - **Left three-line menu (`☰`):** Opens a `ModalNavigationDrawer` (`gesturesEnabled = design == null` so canvas panning does not trigger the drawer) with **Home & Recents**, **Open .dhe file**, **App Theme** (`System` / `Light` / `Dark`), **Canvas Background** (`Auto` / `Dark` / `Light`), quick-switch recent files (top 5), and **Clear**.
  - **Right top-bar actions:**
    - **Contrast toggle (`ContrastModeIcon`):** 1-tap toggle between Dark and Light canvas background while viewing a design (or Dark/Light app theme on Home).
    - **Insights button (`InsightsIcon`):** Visible when a design is loaded; opens a `ModalBottomSheet` containing `DheControlPanel`:
      - Header extents, header color count, payload byte length, plus a wrapping `FlowRow` for decoded bounds (`mm`), stitch, jump, sequin, and color-change counts (prevents narrow-screen clipping).
      - Interactive horizontal palette strip (`#1..N` with RGB hex readout).
      - **Jumps** toggle (default `false`), **Sequins** toggle (default `false`), **Reset View**, and **0..100% stitch playback slider**.
  - **System Back (`BackHandler`):** Closes an open Insights sheet or navigation drawer first, and returns from the viewer to **Home & Recents** instead of exiting the app.
- **Light & Dark Mode (`ui/theme/Theme.kt`):**
  - Supports `System`, `Light`, and `Dark` app themes via `LocalDhePalette` (`DarkPalette` / `LightPalette`) and `SideEffect` updates to Android's status bar and navigation bar colors/icon contrast.
  - Canvas background can either match the active app theme (`Auto`) or be overridden (`Dark` / `Light`) to inspect light threads (`#FFFFFF`) or dark threads (`#000000`).

### Explicitly Out of Scope (by design)
- **No conversion or export to `.dst`** (or any other embroidery format).
- **No `.dha` support** (only `.dhe`).

---

## 2. Repository & Source Layout

```text
DHEPreviewer/
├── README.md
├── HANDOFF.md
├── .gitignore / .gitattributes
├── samples/
│   ├── 6-PATTA ++/
│   │   ├── 6-PATTA ++.DHE                    # Primary real .dhe sample (723,264 bytes)
│   │   ├── 6-PATTA ++_DHE_1796928379061.jpg  # Reference rendered preview image
│   │   ├── 6-PATTA ++_DHE_1796953136497.pdf  # Reference output PDF (48-color legend)
│   │   ├── DOC-20261211-WA0000.csv           # Partial reference CSV export (first 131,449 rows, ~57% of stream)
│   │   ├── Screenshot_20261211_070725.jpg    # Reference canvas screenshot
│   │   └── Screenshot_20261211_070813.jpg    # Reference statistics screenshot
│   ├── 154 TOP__/
│   │   ├── 154 TOP____.csv                   # Reference CSV export (59,030 lines incl. header)
│   │   └── *.jpg                             # Reference screenshots & stats
│   └── 130 TOP_HALKI/
│       ├── 130 TOP_HALKI.csv                 # Reference CSV export (42,253 lines incl. header)
│       └── *.jpg                             # Reference screenshots & stats
└── DHEPreviewer/                         # Android Studio / Gradle project root
    ├── build.gradle.kts
    ├── gradle.properties
    ├── gradlew / gradlew.bat
    ├── settings.gradle.kts
    ├── gradle/wrapper/gradle-wrapper.properties
    └── app/
        ├── build.gradle.kts
        ├── proguard-rules.pro
        └── src/
            ├── main/
            │   ├── AndroidManifest.xml
            │   ├── java/com/example/dhepreviewer/
            │   │   ├── MainActivity.kt
            │   │   ├── data/StudioPreferences.kt
            │   │   ├── model/DheModels.kt
            │   │   ├── parser/DheParser.kt
            │   │   └── ui/
            │   │       ├── DheCanvas.kt
            │   │       ├── DheControlPanel.kt
            │   │       ├── DheViewerScreen.kt
            │   │       ├── HomeScreen.kt
            │   │       ├── StudioIcons.kt
            │   │       └── theme/Theme.kt
            │   └── res/
            └── test/
                └── java/com/example/dhepreviewer/parser/
                    └── DheParserTest.kt
```

---

## 3. Core Parsing & Decoding Logic (`DheParser.kt` & `DheModels.kt`)

### Header & Palette Extraction
- Requires at least `256` bytes (`0x0100`).
- Reads and validates little-endian `uint16` header fields:
  - `0x00`: `headerWidthUnits > 0` (`2562` on the verified dress/border files)
  - `0x02`: `headerHeightUnits > 0` (`7070` on the verified dress/border files)
  - `0x10`: `rawColorCount in 1..256` with `0x1C + rawColorCount * 3 <= bytes.size` (`20` on the verified files); invalid metadata throws `"Unrecognized DHE variant: invalid header metadata."`
- Extracts `colorCount` 3-byte `[R, G, B]` entries starting at `0x1C` (`28`), preserving all colors verbatim (including `#000000` and `#FFFFFF`).
- **Color stops beyond `headerPalette.size`:** `resolveColor(headerPalette, colorIndex)` resolves indices `0 until headerPalette.size` from the header palette, and indices `>= headerPalette.size` by cycling through `FALLBACK_COLORS` (15 colors verified against `samples/6-PATTA ++/6-PATTA ++_DHE_1796953136497.pdf` Colors 21–35 and `samples/6-PATTA ++/DOC-20261211-WA0000.csv` `color_index` 20–28):
  `#00CED1, #FF1493, #FFD700, #8B4513, #4682B4, #DCDCDC, #228B22, #FF6347, #8A2BE2, #00BFFF, #DC143C, #0080FF, #32CD32, #FF8C00, #9400D3`.

### Dynamic Stream Profiling (`detectStreamProfile`)
Because `.dhe` files rotate opcodes, change spacing layouts, and vary biases/EOF/long-offsets per file (`dhepreviewer-v4` moved away from `v3`'s single-file hardcoded tables), `DheParser` solves each file's parameters dynamically:
1. **`detectTailEofAndBiases(bytes)`:** Scans the last `96` bytes for the longest alternating 2-byte run (`runLen >= 6`, `x != y`, both `< COORD_MODULUS = 61`) to extract `biasX`, `biasY`, `eofOffset`, and `eofOpcode` (`>= 61`).
2. **`resolveStreamStart(bytes, eofOffset, biasX, biasY, colorCount)`:** Checks `CALIBRATED_STREAM_START` (`0x0538`) first when `(eofOffset - 0x0538) % 3 == 0` and `[b1, b2]` matches `{biasX, biasY}`; otherwise scans from `max(0x0100, 0x1C + colorCount * 3)` up to `+0x0600` for a 3-byte aligned record starting with `b0 >= 0x60` (`MIN_VALID_OPCODE`) and `{b1, b2} == {biasX, biasY}`.
3. **`solveOpcodes(...)`:** Scans `0x01..0xFF` (`>= 4` records, adaptive high-frequency threshold, `>= 3` highOps) using two stages:
   - **`solveTriadOpcodes(...)`:** Matches standard `T1: (+0x20, +0x40)` with either standard `T2: (+0x20, +0x33)` or alternate `T2: (+0x13, +0x33)` (`resolveAltT2Directions` satin-stitch cancellation), plus `T1`-only small motifs (`<= 6` highOps) and `findAlternatingJump` for below-`0x70` alternating jumps.
   - **`solveOpcodesViaJumpGraph(...)`:** General fallback for non-triad opcode spacings (such as `17.DHE`): separates the 8 normal opcodes from sequins by unique short `(dy, dx)` delta count (`> 25`), finds the 4 alternating jump pairs, attaches `(n, n + 1)` and 1-sided twins, pins `(-1, +1)` via satin cancellation against `(+1, -1)`, and orders `(+1, +1)` vs `(-1, -1)`.
4. **`calibrateLongOffsets(...)`:** Computes per-file `longSubA` / `longSubB` using `canonicalSubDiff` (mod-`49` jump diff votes) paired with dense histogram clusters in `90..109` (minus `70`), proportional ceiling-wrap detection (`hasCeilingStitchWrap`, `hasWrappedStitchBand`, `hasJumpCeilingWrap`), and `hasFullWrapJumpCeiling` (`61..79` wrapped `7.0 mm` ceiling + `+49` when both roles wrap past `109`, setting `wrapJumpRoleA` / `wrapJumpRoleB`).
5. **Two-Tier Fallback & Validation (`parseInternal` / `parseWithLegacyFallback`):**
   - If a header-valid file fails `detectStreamProfile`, `parse()` attempts `fallbackProfile(bytes)`; if at least `35%` of records (`MIN_FALLBACK_RECOGNIZED_PERCENT`) match known opcodes and `> 0` normal stitches decode, it opens best-effort and displays a canvas warning banner (`DheDesign.calibrationWarning`). Otherwise it rejects (`IllegalArgumentException`). Small legacy unit tests use `internal fun parseWithLegacyFallback(...)`.

### 3-Byte Record, Coordinate State Machine & Jump Unwrapping
Each record is `[b0, b1, b2]`:
- **EOF:** `(b0 == 0x00 && b1 == 0x00 && b2 == 0x00)` or `b0 == profile.eofOpcode`.
- **Alternating bias (`curBias`)**: starts at `profile.initialBias` (bytes at `streamStart + 1` and `streamStart + 2` give `(initialBias, alternateBias)`), toggling `initialBias ↔ alternateBias` after every coordinate byte `< COORD_MODULUS` (`61`). `curBias` advances on **every** non-EOF record (including color changes, sequins, and null/padding movement records).
- **Coordinate decoding (`decodeCoordByte(byteVal, bias, isY, profile)`):**
  - If `byteVal < 61` (`COORD_MODULUS`): `floorMod(byteVal - curBias, 61)`, and `curBias` toggles `initialBias ↔ alternateBias`.
  - If `byteVal >= 61` (long displacement): `curBias` does **not** toggle, and subtraction swaps `profile.longSubA` / `profile.longSubB` between `b1` (Y) and `b2` (X):
    - `b1` (Y): `bias == initialBias -> byteVal - longSubA`, `bias == alternateBias -> byteVal - longSubB`
    - `b2` (X): `bias == initialBias -> byteVal - longSubB`, `bias == alternateBias -> byteVal - longSubA`
- **Multi-step jump unwrapping (`unwrapJumpChainLongDeltas`):**
  - Multi-step jumps exceeding `7.0 mm` (`70`) wrap modulo `49` (`LONG_WRAP_MODULUS`) into `61..109`. On consecutive same-sign jump chains where a neighbor has raw delta `>= 70`, wrapped long displacements (`absDelta + 49 <= 109`) add `49` (trailing normal stitches after a jump cap unwrap at `<= 78`). Uses an immutable snapshot of raw deltas to avoid cascading.
- **Leading non-stitch trimming & null filtering:**
  - Movement records matching `(initialBias, alternateBias)` or `(alternateBias, initialBias)` are null/padding records: `curBias` advances normally, but no movement or `StitchPoint` is emitted. Color-change and sequin records with that payload are **not** skipped.
  - When `profile.isAutoCalibrated` is true, records prior to the first `StitchType.STITCH` are trimmed before accumulating coordinates; `reportedStart` reports `findFirstNormalRecordOffset(bytes, profile)`.
- **Units & Coordinate System:**
  - Raw displacements are in `0.1 mm` units (`* 0.1f`).
  - `x += (dxSign * absDx) * 0.1f`
  - `y -= (dySign * absDy) * 0.1f` (negated for screen Y-down coordinates; CSV uses `+Y` upward).

### Default Profile Opcode Reference (used as fallback & observed on `6-PATTA ++.DHE`)
| Category | Opcodes (`b0`, default profile) | Behavior (auto-calibrated per file on real `.dhe` inputs) |
|---|---|---|
| **Stitch (`STITCH`)** | `0x79, 0xB2` (`+dx, +dy`)<br>`0x7F, 0x99` (`-dx, +dy`)<br>`0x9F, 0xB9` (`+dx, -dy`)<br>`0xC6, 0xD9` (`-dx, -dy`) | Moves `(x, y)` and emits `StitchType.STITCH`. |
| **Jump (`JUMP`)** | `0x7A, 0xB3` (`+dx, +dy`)<br>`0x80, 0x9A` (`-dx, +dy`)<br>`0xE6, 0xF9` (`+dx, -dy`)<br>`0xC7, 0xDA` (`-dx, -dy`) | Moves `(x, y)` and emits `StitchType.JUMP`. |
| **Color Change** | `0x84, 0x82, 0xBD, 0xBB` | Zero-delta opcode; increments `colorIndex`, resolves next color, emits `StitchType.COLOR_CHANGE` at `(x, y)`. |
| **Sequin / Special** | `0xD0, 0xFC` | Zero needle movement; emits `StitchType.SEQUIN` at current `(x, y)` (even when payload is the bias pair). |
| **Null / Padding Payload** | Any solved movement opcode with `(b1, b2) == (initialBias, alternateBias)` or `(alternateBias, initialBias)` | Updates `curBias` from `b1, b2` without moving `(x, y)` or emitting a `StitchPoint`. Color-change and sequin records with that payload are not skipped. |
| **EOF** | `0x00 0x00 0x00` or `profile.eofOpcode` (`0xF1` default) | Stops stream decoding. |

### Bounds Calculation
- `computeBounds` computes `minX..maxX` and `minY..maxY` across `STITCH` and `SEQUIN` points (excluding long out-of-band jump sweeps).

---

## 4. Verification Against Samples & AVD Runs

1. **`samples/6-PATTA ++/6-PATTA ++.DHE`** (verified by `DheParserTest` and AVD):
   - **Decoded counts & dimensions:** `228,306` normal stitches (`56` null/padding `(35, 41)` movement records excluded), `1,217` jumps, `10,992` sequins, `47` color changes (`48` colors), `229,571` total non-sequin points including start (`228,306 + 1,217 + 47 + 1`), bounds `414.2 × 1123.8 mm`.
   - **Aggregate path statistics:** total jump length `815.3 cm`, longest jump `7.0 mm`, total stitch (non-jump) path length `695.1 m`.
   - **Partial CSV ground truth (`samples/6-PATTA ++/DOC-20261211-WA0000.csv`):**
     - `DOC-20261211-WA0000.csv` is a **partial export** from the reference app containing only the first ~57% of the stream (`131,449` rows, color indices `0..28`).
     - `DheParserTest` (`matches reference CSV deltas and color changes across all CSV rows when available`) verifies **all `131,449` CSV rows** match in `type`, `colorIndex`, and `(x, y)` within `0.15 mm` (`0` mismatches).
   - **Reference screenshots & PDF (`Screenshot_20261211_070725.jpg`, `Screenshot_20261211_070813.jpg`, `6-PATTA ++_DHE_1796953136497.pdf`):** exact match on points, 48 thread colors (including `#0080FF`), bounds, jump length, longest jump, and stitch path length.
2. **`154_TOP++++.DHE`** (verified live on `Small_Phone` AVD against `samples/154 TOP__/` reference):
   - **Decoded on AVD:** bounds `702.2 × 1197.4 mm`, `58,150` normal stitches, `878` jumps, `14,378` sequins, `0` color changes (exact match to reference bounds `702.2 × 1197.4 mm` and `878` jumps; clean motif/border render).
3. **`130_TOP+HALKI.DHE`** (verified live on `Small_Phone` AVD against `samples/130 TOP_HALKI/` reference):
   - **Decoded on AVD:** bounds `818.3 × 1078.7 mm`, `41,187` normal stitches, `1,061` jumps, `16,822` sequins, `0` color changes (clean paisley/border render; reference screenshots show `818.3 × 1079.9 mm`, `1,063` jumps, and `1` color change — a ~`1.2 mm` Y / `2` jump / `1` color-change delta).
4. **`8-CENTER.DHE`** (verified live on `Small_Phone` AVD):
   - **Decoded on AVD:** clean 3-panel suit render — bounds `774.3 × 793.3 mm`, `82,326` stitches, `869` jumps, `11,877` sequins, `15` color changes.
5. **`9.DHE` & `16.DHE`** (verified live on `Small_Phone` AVD):
   - **Decoded on AVD:** clean 3-panel dress render — bounds `767.7 × 811.3 mm`, `95,145` stitches, `869` jumps, `8,937` sequins, `15` color changes.
6. **`12.DHE`** (verified live on `Small_Phone` AVD):
   - **Decoded on AVD:** clean 3-panel dress render — bounds `725.8 × 733.9 mm`, `99,148` stitches, `768` jumps, `8,304` sequins, `15` color changes (solved via alternate `(+0x13, +0x33)` `T2` layout, `0x6E`/`0x92` jump alternation, and wrapped `(46, 27)` stitches).
7. **`17.DHE`** (verified live on `Small_Phone` AVD):
   - **Decoded on AVD:** clean 3-panel dress render — bounds `750.6 × 739.2 mm`, `101,493` stitches, `1,252` jumps, `11,597` sequins, `15` color changes (solved via `solveOpcodesViaJumpGraph` and dual `hasFullWrapJumpCeiling` with `subA = 43, subB = 46`).

### Known Limits
- **Eight-sample empirical calibration:** Auto-calibration heuristics (`solveTriadOpcodes`, `solveOpcodesViaJumpGraph`, `COORD_MODULUS = 61`, `LONG_WRAP_MODULUS = 49`) are derived from `6-PATTA ++`, `154_TOP`, `130_TOP`, `8-CENTER`, `9`, `12`, `16`, and `17`. Unseen variants with completely novel header formats or `< 6`-byte EOF bias padding fall back to `fallbackProfile()` (`calibrationWarning` shown if `>= 35%` of records match default opcodes) or throw `"Unrecognized DHE variant"`.
- **`130_TOP+HALKI.DHE` minor delta:** Remains at ~`1.2 mm` Y height (`1078.7` vs `1079.9 mm`), `1061` vs `1063` jumps, and `0` vs `1` color change vs reference.
- **Third-party reference:** Reference screenshots/CSVs come from a third-party viewer, not emCAD itself.
- **Optional `154_TOP` real-file unit test:** `154_TOP++++.DHE` is not checked into `samples/154 TOP__/`, so `parses 154_TOP rotated opcodes and matches reference CSV when available` returns early in `0.001s` during unit runs unless the binary is placed there.
- **Partial row-level coverage on `6-PATTA ++`:** Rows `131,449` onward remain validated by aggregate statistics.

---

## 5. Build, Test, and Run

From `DHEPreviewer/`:
1. Ensure `DHEPreviewer/local.properties` sets `sdk.dir=<path-to-android-sdk>` (e.g. `/Users/user/Library/Android/sdk` on macOS).
2. Ensure `JAVA_HOME` points to JDK 17–21 (e.g. `/usr/local/opt/java/libexec/openjdk.jdk/Contents/Home`).
3. Run tests and build/install:
   ```bash
   cd DHEPreviewer
   ./gradlew testDebugUnitTest assembleDebug
   ./gradlew installDebug
   ```
4. Unit test suite (`app/src/test/java/com/example/dhepreviewer/parser/DheParserTest.kt`): `16` tests run (`0` failures, `0` skipped in XML report), covering `6-PATTA ++.DHE` header/CSV/aggregate checks, invalid-header rejection, fallback-warning vs stream rejection, `T1`-only calibration, rotated/alternate `(+0x13, +0x33)` `T2` layouts, jump-graph non-triad opcode solving, custom biases, mod-`49` `canonicalSubDiff`, and dual full-wrap `+49` jump unwrapping; the optional real-file `154_TOP` test returns early when `154_TOP++++.DHE` is absent from `samples/154 TOP__/`.
