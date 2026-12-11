# DHE Studio — Technical Handoff (Preview-Only)

**Last Updated:** 2026-12-11  
**Gradle / Android Studio Project Root:** `DHEPreviewer/`  
**App Package / ID:** `com.example.dhepreviewer`  
**Build Stack:** AGP `8.3.0`, Kotlin `1.9.22`, Gradle `8.6`, Compose BOM `2024.02.00`, Material 3, `minSdk 24`, `targetSdk 34`, `compileSdk 34`, JVM target `17` (requires JDK 17–21)  
**Primary Sample:** `samples/6-PATTA ++.DHE` (723,264 bytes)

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
      - Header extents, header color count, payload byte length, decoded bounds (`mm`), stitch / jump / sequin / color-change counts.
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
│   ├── 6-PATTA ++.DHE                    # Primary real .dhe sample (723,264 bytes)
│   ├── 6-PATTA ++_DHE_1796928379061.jpg  # Reference rendered preview image
│   ├── 6-PATTA ++_DHE_1796953136497.pdf  # Reference output PDF (48-color legend)
│   ├── DOC-20261211-WA0000.csv           # Partial reference CSV export (first 131,449 rows, ~57% of stream)
│   ├── Screenshot_20261211_070725.jpg    # Reference canvas screenshot
│   └── Screenshot_20261211_070813.jpg    # Reference statistics screenshot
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
- Reads little-endian `uint16` header fields:
  - `0x00`: `headerWidthUnits` (`2562` on sample)
  - `0x02`: `headerHeightUnits` (`7070` on sample)
  - `0x10`: `colorCount`, clamped to `1..256` (`20` on sample)
- Extracts `colorCount` 3-byte `[R, G, B]` entries starting at `0x1C` (`28`), preserving all colors verbatim (including `#000000` and `#FFFFFF`).
- **Color stops beyond `headerPalette.size`:** `resolveColor(headerPalette, colorIndex)` resolves indices `0 until headerPalette.size` from the header palette, and indices `>= headerPalette.size` by cycling through `FALLBACK_COLORS` (15 colors verified against `samples/6-PATTA ++_DHE_1796953136497.pdf` Colors 21–35 and `samples/DOC-20261211-WA0000.csv` `color_index` 20–28):
  `#00CED1, #FF1493, #FFD700, #8B4513, #4682B4, #DCDCDC, #228B22, #FF6347, #8A2BE2, #00BFFF, #DC143C, #0080FF, #32CD32, #FF8C00, #9400D3`.

### Stream Start Detection
- `findStreamStartOffset(bytes)`: for files larger than `0x056A`, scans forward from `0x0568` for the first byte in `STREAM_START_OPCODES` (the 16 stitch and jump opcodes); falls back to `0x0100` for smaller synthetic test inputs.

### 3-Byte Record & Coordinate State Machine
Each record is `[b0, b1, b2]`:
- **EOF:** `(b0 == 0x00 && b1 == 0x00 && b2 == 0x00)` or `b0 == 0xF1`.
- **Alternating bias (`curBias`)**: starts at `35` (`INITIAL_BIAS`), toggling `35 ↔ 41` (`ALTERNATE_BIAS`) after every coordinate byte `< 0x40`. `curBias` is updated for **every** non-EOF record (including color changes, sequins, and null/padding movement records with `(35, 41)` payload) to maintain stream alignment.
- **Coordinate decoding (`decodeCoordByte(byteVal, bias, isY)`):**
  - If `byteVal < 0x40` (64): `floorMod(byteVal - curBias, 61)`, and `curBias` toggles `35 ↔ 41`.
  - If `byteVal >= 0x40` (long displacement): `curBias` does **not** toggle, and subtraction uses the CSV-verified `38`/`37` offsets swapped between `b1` (Y) and `b2` (X) — note that `(Y, 106, bias 41)` and `(Y, 108, bias 35)` never occur in the partial CSV region and are confirmed only through aggregate statistics:
    - `b1` (Y): `bias == 35 -> b1 - 38`, `bias == 41 -> b1 - 37`
    - `b2` (X): `bias == 35 -> b2 - 37`, `bias == 41 -> b2 - 38`
- **Units & Coordinate System:**
  - Raw displacements are in `0.1 mm` units (`* 0.1f`).
  - `x += (dxSign * absDx) * 0.1f`
  - `y -= (dySign * absDy) * 0.1f` (negated for screen Y-down coordinates; CSV uses `+Y` upward).

### Opcode Table
| Category | Opcodes (`b0`) | Behavior |
|---|---|---|
| **Stitch (`STITCH`)** | `0x79, 0xB2` (`+dx, +dy`)<br>`0x7F, 0x99` (`-dx, +dy`)<br>`0x9F, 0xB9` (`+dx, -dy`)<br>`0xC6, 0xD9` (`-dx, -dy`) | Moves `(x, y)` and emits `StitchType.STITCH`. |
| **Jump (`JUMP`)** | `0x7A, 0xB3` (`+dx, +dy`)<br>`0x80, 0x9A` (`-dx, +dy`)<br>`0xE6, 0xF9` (`+dx, -dy`)<br>`0xC7, 0xDA` (`-dx, -dy`) | Moves `(x, y)` and emits `StitchType.JUMP`. |
| **Color Change** | `0x84, 0x82, 0xBD, 0xBB` | Increments `colorIndex`, resolves next color, emits `StitchType.COLOR_CHANGE` at `(x, y)`. |
| **Sequin / Special** | `0xD0, 0xFC` | Zero needle movement (verified in `DOC-20261211-WA0000.csv`); emits `StitchType.SEQUIN` at current `(x, y)` (even when payload is `(35, 41)`). |
| **Null / Padding Payload** | Movement opcodes with `b1 == 35 (0x23)` and `b2 == 41 (0x29)` | Payload byte values `(35, 41)` (not opcodes) on movement opcodes carry no movement: updates `curBias` from `b1, b2` without moving `(x, y)` or emitting a `StitchPoint`. Color-change and `0xD0`/`0xFC` sequin records with `(35, 41)` are not skipped. |
| **EOF** | `0x00 0x00 0x00` or `0xF1` | Stops stream decoding. |

### Bounds Calculation
- `computeBounds` computes `minX..maxX` and `minY..maxY` across `STITCH` and `SEQUIN` points (excluding long out-of-band jump sweeps).

---

## 4. Verification Against Sample Ground Truth (`samples/`)

On `samples/6-PATTA ++.DHE`:
- **Decoded counts & dimensions:** `228,306` normal stitches (`56` null/padding `(35, 41)` movement records excluded), `1,217` jumps, `10,992` sequins, `47` color changes (`48` colors), `229,571` total non-sequin points including start (`228,306 + 1,217 + 47 + 1`), bounds `414.2 × 1123.8 mm`.
- **Aggregate path statistics:** total jump length `815.3 cm`, longest jump `7.0 mm`, total stitch (non-jump) path length `695.1 m`.
- **Partial CSV ground truth (`samples/DOC-20261211-WA0000.csv`):**
  - `DOC-20261211-WA0000.csv` is a **partial export** from the reference app containing only the first ~57% of the stream (`131,449` rows, color indices `0..28`).
  - `DheParserTest` (`matches reference CSV deltas and color changes across all CSV rows when available`) verifies **all `131,449` CSV rows** match in `type`, `colorIndex`, and `(x, y)` within `0.15 mm` (`0` mismatches).
- **Reference screenshots & PDF (`Screenshot_20261211_070725.jpg`, `Screenshot_20261211_070813.jpg`, `6-PATTA ++_DHE_1796953136497.pdf`):**
  - Total points including start (`229,571`), color count (`48` colors / `47` color changes), all 48 thread colors (including `#0080FF` at Color 32 / Color 47), jump count (`1,217`), bounds (`414.2 × 1123.8 mm`), total jump length (`815.3 cm`), longest jump (`7.0 mm`), and total thread / stitch path length (`695.1 m`) match the reference statistics and PDF.

### Known Limits
- **Single-sample calibration:** All calibration comes from ONE file (`samples/6-PATTA ++.DHE`); other `.dhe` files may use unseen opcodes or header layouts.
- **Third-party reference:** The reference app is a third-party viewer, not emCAD itself.
- **Partial row-level coverage:** Rows `131,449` onward (beyond the partial CSV export) are validated only by aggregate statistics.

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
4. All 7 tests in `app/src/test/java/com/example/dhepreviewer/parser/DheParserTest.kt` run and pass (`0` skipped, `0` failures).
