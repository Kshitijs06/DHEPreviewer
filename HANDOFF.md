# DHE Studio (`DHEPreviewer`) — Technical Overview & AI Handoff Guide

**Last Updated:** 2026-12-11  
**Project Root:** `DHEPreviewer-Android/` (`DHEPreviewer/` is the Gradle / Android Studio project)  
**App Package / ID:** `com.example.dhepreviewer`  
**Sample Reference File:** `samples/6-PATTA ++.DHE` (723,264 bytes)

This document summarizes the product architecture, verified `.dhe` binary specification, bugs fixed, current implementation status, and build/test/deployment instructions so another engineer or AI coding agent on a different machine can immediately understand and continue working on the codebase.

---

## 1. Product Summary

**DHE Studio (`DHEPreviewer`)** is a native Android application (Kotlin + Jetpack Compose, Material 3) for inspecting proprietary `.dhe` / `.dha` embroidery machine files on mobile devices and converting them into industry-standard Tajima `.dst` files.

### Core Capabilities
1. **Open `.dhe` / `.dha` from anywhere:**
   - Supports external `ACTION_VIEW` intents from WhatsApp, Downloads, Drive, and File Managers (`content://` URIs without extension filtering, plus `file://` URIs matching `*.dhe` / `*.dha`).
   - Supports hot reloading while already open via `android:launchMode="singleTask"` and `MainActivity.onNewIntent`.
   - Provides an in-app `"Open .dhe"` document picker (`ActivityResultContracts.OpenDocument`).
2. **Accurate `.dhe` Header, Palette, and Stream Parsing:**
   - Reads little-endian `uint16` design extents and variable thread color counts (`1..256`).
   - Extracts all `[R, G, B]` thread entries verbatim (including pure black `#000000` and pure white `#FFFFFF`).
   - Decodes 3-byte `[b0, b1, b2]` stitch/jump/sequin/color-change records using the verified alternating-bias coordinate model.
3. **Interactive Stitch Preview Canvas:**
   - Renders stitched paths on a dark canvas (`DheColors.CanvasBackground`) with pinch-to-zoom and drag-to-pan (`0.5f..40f` zoom scale).
   - Batches contiguous same-color segments into Compose `Path` objects cached via `remember(design, maxIdx)` for smooth frame rates on 200k+ stitch designs.
   - Supports **Jumps** toggle (dashed translucent white lines), **Sequins** toggle (gold circles `#FFD166`), **Reset View**, **Extracted Palette** interactive swatch inspection (`#index` + `#RRGGBB`), and a bottom **stitch playback slider** (`0f..1f`) to scrub embroidery build order from start to finish.
4. **Tajima `.dst` Export:**
   - Converts decoded designs into valid Tajima `.dst` binary output (`"Export .DST"` via `ActivityResultContracts.CreateDocument`) with a 512-byte ASCII header, balanced-ternary 3-byte records, automatic `>12.1 mm` jump splitting, and `0x00 0x00 0xF3` EOF marker.

---

## 2. Tech Stack & Project Structure

- **Gradle / AGP / Kotlin:** AGP `8.3.0`, Kotlin `1.9.22`, Gradle `8.6` wrapper
- **Android SDK:** `compileSdk = 34`, `minSdk = 24`, `targetSdk = 34`, Java/Kotlin JVM target `17`
- **UI & Dependencies (`DHEPreviewer/app/build.gradle.kts`):**
  - `androidx.core:core-ktx:1.12.0`
  - `androidx.activity:activity-compose:1.8.2`
  - Compose BOM `2024.02.00` (`ui`, `material3`, Kotlin compiler extension `1.5.10`)
  - Unit tests: `junit:junit:4.13.2` (`testImplementation`)

```text
DHEPreviewer-Android/
├── .gitattributes                              # Line-ending & binary attributes for Git
├── .gitignore                                  # Excludes .gradle/, **/build/, local.properties, *.apk, .idea/
├── HANDOFF.md                                  # This handoff & architecture document
├── README.md                                   # Repository overview & quick-start build instructions
├── samples/
│   └── 6-PATTA ++.DHE                          # Real 20-color, 228,362-stitch calibration sample (723,264 bytes)
└── DHEPreviewer/                               # Android Studio / Gradle project root
    ├── .gradle/                                # [gitignored] Local Gradle cache & task execution state
    ├── build.gradle.kts                        # Root Gradle plugins config (AGP 8.3.0, Kotlin 1.9.22)
    ├── gradle.properties                       # JVM & AndroidX Gradle properties
    ├── gradlew                                 # Unix Gradle wrapper script
    ├── gradlew.bat                             # Windows Gradle wrapper script
    ├── local.properties                        # [gitignored] Machine-specific Android SDK path (`sdk.dir`) — update on new PC
    ├── settings.gradle.kts                     # Gradle module settings (`:app`)
    ├── gradle/
    │   └── wrapper/
    │       ├── gradle-wrapper.jar              # Gradle wrapper bootstrap JAR
    │       └── gradle-wrapper.properties       # Gradle 8.6 wrapper distribution config
    └── app/
        ├── build/                              # [gitignored] Compiled outputs (intermediates, test results, `outputs/apk/debug/app-debug.apk`)
        ├── build.gradle.kts                    # App module config (Compose BOM, JUnit 4.13.2)
        ├── proguard-rules.pro                  # ProGuard / R8 configuration
        └── src/
            ├── main/
            │   ├── AndroidManifest.xml         # singleTask MainActivity + content:// & file:// VIEW filters
            │   ├── java/
            │   │   └── com/
            │   │       └── example/
            │   │           └── dhepreviewer/
            │   │               ├── MainActivity.kt         # Handles onCreate & onNewIntent URI state delivery
            │   │               ├── model/
            │   │               │   └── DheModels.kt        # DheDesign, StitchPoint, StitchType, DesignBounds
            │   │               ├── parser/
            │   │               │   ├── DheParser.kt        # Header, palette, 0x0568 offset & alternating-bias decoder
            │   │               │   └── DstExporter.kt      # Balanced-ternary Tajima .dst serializer
            │   │               └── ui/
            │   │                   ├── DheCanvas.kt        # Path batching cache, pan/zoom transform, fallback card
            │   │                   ├── DheControlPanel.kt  # Metadata chips, palette LazyRow, toggles, export, slider
            │   │                   ├── DheViewerScreen.kt  # Screen state, SAF pickers, coroutine parsing & export
            │   │                   └── theme/
            │   │                       └── Theme.kt        # DheColors palette & DheStudioTheme
            │   └── res/
            │       ├── drawable/
            │       │   ├── ic_launcher_background.xml
            │       │   └── ic_launcher_foreground.xml
            │       ├── mipmap-anydpi/
            │       │   ├── ic_launcher.xml
            │       │   └── ic_launcher_round.xml
            │       ├── mipmap-anydpi-v26/
            │       │   ├── ic_launcher.xml
            │       │   └── ic_launcher_round.xml
            │       └── values/
            │           ├── strings.xml                     # App name (`DHE Studio`)
            │           └── themes.xml                      # Material dark action bar theme
            └── test/
                └── java/
                    └── com/
                        └── example/
                            └── dhepreviewer/
                                └── parser/
                                    ├── DheParserTest.kt    # Quadrant math, offset search, bias lock, sequins, 6-PATTA ++.DHE
                                    └── DstExporterTest.kt  # 512B header, jump splitting, EOF & delta roundtrip check
```

### Ignored Files (`.gitignore`)
The following generated, machine-local, binary, and editor paths are excluded from Git tracking:
- **Gradle & Android build outputs:** `.gradle/`, `**/build/`, `local.properties`
- **Android Studio / IntelliJ IDEA:** `.idea/`, `*.iml`, `*.ipr`, `*.iws`, `.navigation/`, `captures/`, `.externalNativeBuild/`, `.cxx/`
- **Generated binaries & signing:** `*.apk`, `*.aab`, `*.ap_`, `*.dex`, `*.class`, `*.jks`, `*.keystore`
- **OS / Editor artifacts:** `.DS_Store`, `Thumbs.db`, `*.swp`, `*~`

---

## 3. Verified `.dhe` Binary Specification (Reverse-Engineered Findings)

All findings below were verified against real sample file `samples/6-PATTA ++.DHE` and visual/device renders.

### 3.1 Header (`0x0000`–`0x00FF`, minimum 256 bytes)
| Offset | Type | Field | Notes |
| --- | --- | --- | --- |
| `0x00..0x01` | `uint16 LE` | `headerWidthUnits` | Design width extent (`2562` in `6-PATTA ++.DHE`) |
| `0x02..0x03` | `uint16 LE` | `headerHeightUnits` | Design height extent (`7070` in `6-PATTA ++.DHE`) |
| `0x10..0x11` | `uint16 LE` | `colorCount` | Number of colors in header palette, clamped `1..256` (`20` in `6-PATTA ++.DHE`) |
| `0x1C` onward | `3 * colorCount` bytes | RGB Palette | Consecutive `[R, G, B]` triplets. Read every color directly into `Color(r, g, b)` — do **not** skip `#000000` or `#FFFFFF` |
| After palette (`28 + 3 * colorCount`) | `0x20` padding | Header padding | ASCII space (`0x20`) padding up to `0x0100` |

### 3.2 Stream Start Discovery (`findStreamStartOffset`)
- After `0x0100`, real files contain repeating filler bytes (e.g., `08 03 06 37 11 35` around `0x0140..0x0527`) and initial positioning bytes before the stitch records start.
- `DheParser.findStreamStartOffset` scans forward starting at `0x0568` (`CALIBRATED_STREAM_SEARCH_OFFSET`) for the first byte in `STREAM_START_OPCODES` (`0x79, 0x7F, 0x99, 0x9F, 0xB2, 0xB9, 0xC6, 0xD9, 0x7A, 0xB3, 0x80, 0x9A, 0xE6, 0xF9, 0xC7, 0xDA`).
- If the file is smaller than `0x0568 + 2` (e.g., compact synthetic unit tests), it falls back to `0x0100` (`DEFAULT_HEADER_SIZE`).

### 3.3 3-Byte Coordinate Stream (`[b0, b1, b2]`) — Crucial Decoder Rules

Earlier attempts failed on real hardware with `+27,701.2 mm` X-drift because of three subtle encoding rules that are now solved and implemented in `DheParser.decodeStitchStream`:

1. **Single Alternating Bias (`curBias`), NOT fixed Y/X biases:**
   - The decoder maintains **one** bias variable `var curBias = 35` (`INITIAL_BIAS = 35`, `ALTERNATE_BIAS = 41`).
   - Decode `absDy` from `b1` using `curBias`, then **if `b1 < 0x40`, flip `curBias` (`35 ↔ 41`)**.
   - Next, decode `absDx` from `b2` using the updated `curBias`, then **if `b2 < 0x40`, flip `curBias` (`35 ↔ 41`)**.
   - **Critical invariant:** `b1` and `b2` MUST update `curBias` on **every non-EOF triplet**, including `0x84` color changes, `0xD0`/`0xFC` sequins, and unhandled/no-op opcodes. Skipping bias updates on control triplets desynchronizes `curBias` for the remainder of the stream.

2. **Threshold `0x40` separates modular short deltas from direct long deltas (`decodeCoordByte`):**
   - If `byteVal < 0x40`: `Math.floorMod(byteVal - curBias, 61)` (short wrapped magnitude in `0.1 mm` units).
   - If `byteVal >= 0x40`: `byteVal - curBias` **directly without `% 61`** (long jump magnitudes such as `0x5D..0x6C`, while keeping `curBias` un-flipped for the next coordinate byte).

3. **Coordinate Integration:**
   - Movements scale from `0.1 mm` to millimeters and invert Y for Compose screen coordinates:
     - `x += (dxSign * absDx) * 0.1f`
     - `y -= (dySign * absDy) * 0.1f`

4. **Verified Opcode Table (`b0`):**
   | Opcode(s) (`b0`) | Event (`StitchType`) | Sign / Behavior |
   | --- | --- | --- |
   | `0x79`, `0xB2` | `STITCH` | `(+absDx, +absDy)` |
   | `0x7F`, `0x99` | `STITCH` | `(-absDx, +absDy)` |
   | `0x9F`, `0xB9` | `STITCH` | `(+absDx, -absDy)` |
   | `0xC6`, `0xD9` | `STITCH` | `(-absDx, -absDy)` |
   | `0x7A`, `0xB3` | `JUMP` | `(+absDx, +absDy)` (updates `x, y`) |
   | `0x80`, `0x9A` | `JUMP` | `(-absDx, +absDy)` (updates `x, y`) |
   | `0xE6`, `0xF9` | `JUMP` | `(+absDx, -absDy)` (updates `x, y`) |
   | `0xC7`, `0xDA` | `JUMP` | `(-absDx, -absDy)` (updates `x, y`) |
   | `0x84` | `COLOR_CHANGE` | `(0, 0)` delta; advances `colorIndex = (colorIndex + 1) % activePalette.size` (header palette + 15-color `FALLBACK_COLORS` cycle) |
   | `0xD0`, `0xFC` | `SEQUIN` | `(0, 0)` delta; marks sequin at current `(x, y)` |
   | `0x00 0x00 0x00` **or** `b0 == 0xF1` | **EOF** | Stops decoding immediately before trailing file padding |
   | Other (e.g., zero-delta markers) | Skip | Updates `curBias` from `b1, b2`, then continues |

### 3.4 Verified Ground Truth Metrics for `samples/6-PATTA ++.DHE`
- **Header Extents:** `2562 × 7070`
- **Header Colors:** `20` (notably `#009900` at #0, `#FFFFFF` at #12, `#000000` at #13, `#7E7EFF` at #19)
- **Stream Start Offset:** `0x0568` (`streamByteLength = 721880`)
- **Decoded Counts:** `228,362` normal stitches, `1,217` jumps, `10,992` sequins (`9` `0x84` color changes)
- **Decoded Bounds:** `~432.1 × 1072.4 mm` (renders visually as 8 stacked floral embroidery border panels)

---

## 4. What We Built, Fixed & Verified

### Code & Architecture Summary
- **`model/DheModels.kt`**:
  - `StitchType` (`STITCH`, `JUMP`, `COLOR_CHANGE`, `SEQUIN`), `StitchPoint`, `DesignBounds` (`widthMm`, `heightMm`, `centerX`, `centerY`), `DheDesign` (includes header metadata `headerWidthUnits`, `headerHeightUnits`, `colorCount`, `streamStartOffset`, `streamByteLength`, `isCoordinateDecoderReady`).
- **`parser/DheParser.kt`**:
  - Complete header/palette extraction + calibrated stream search + bias-aware 3-byte decoder (`decodeStitchStream`, `decodeCoordByte`, `toggleBias`) + bounds calculation over `StitchType.STITCH` points (`computeBounds`).
- **`parser/DstExporter.kt`**:
  - Converts `DheDesign` to Tajima `.dst`: builds 512-byte ASCII header (`LA:`, `ST:`, `CO:`, `+X:`, `-X:`, `+Y:`, `-Y:`, `AX:`, `AY:`, `MX:`, `MY:`, `PD:`), converts `y` back to Tajima Y-up (`targetY = (-stitch.y * 10f).roundToInt()`), splits moves exceeding `MAX_STEP_UNITS = 121` (`12.1 mm`) into balanced-ternary jumps, writes `0x00 0x00 0xC3` on `COLOR_CHANGE`, ignores `SEQUIN` moves, and terminates with `0x00 0x00 0xF3`.
- **`ui/DheCanvas.kt`**:
  - `buildRenderCache(design, maxIdx)` batches contiguous same-color `STITCH` segments into `Path` objects, aggregates `JUMP` segments into a single `jumpPath`, and collects `SEQUIN` centers.
  - Uses `minVisibleWorldWidth = 1.25f / effectiveScale` and switches to `StrokeCap.Butt` + `StrokeJoin.Bevel` when zoomed out (`effectiveScale < 1f`) so thin/dense stitches stay crisp at full-design zoom without blurry caps.
  - Displays an informational fallback card when `!design.isCoordinateDecoderReady || design.stitches.isEmpty()`.
- **`ui/DheControlPanel.kt` & `ui/DheViewerScreen.kt`**:
  - Top bar displays `"DHE Studio"`, loaded filename, and `"Open .dhe"` SAF button.
  - Panel displays `Header Extents`, `Colors`, `Payload`, `Bounds` (`mm`), `Stitches`, `Jumps`, `Sequins`, horizontally scrollable `Extracted Palette` swatch cards (tap to inspect `#index` and `#RRGGBB`), toggle chips (`Jumps`, `Sequins`), `"Reset View"`, `"Export .DST"`, and a `Slider` to scrub `0%..100%` of stitches (`progress`).
- **`AndroidManifest.xml` & `MainActivity.kt`**:
  - Removed `android:pathPattern` from `content://` `ACTION_VIEW` filters (WhatsApp/Downloads URIs have no file extension).
  - Kept `file://` `.dhe`/`.dha` filters and added `singleTask` + `onNewIntent` so tapping new `.dhe` files while already running reloads immediately.
- **`app/build.gradle.kts` & `DheParserTest.kt`**:
  - Added `testImplementation("junit:junit:4.13.2")` so unit tests compile and execute cleanly.
  - Expanded `DheParserTest.kt` to test quadrants, modular wrap, fallback colors, `0x0568` offset discovery, `curBias` lock across `>= 0x40` jumps, `0xFC`/`0xD0` sequins, `0xF1` EOF, and full verification against `samples/6-PATTA ++.DHE`.

### Latest Verification Status (2026-12-11)
- **Unit tests & Debug APK:** `.\gradlew.bat testDebugUnitTest assembleDebug --offline` passed (`BUILD SUCCESSFUL`).
- **On-device validation (`RZ8W90JC21X`):** Installed `DHEPreviewer\app\build\outputs\apk\debug\app-debug.apk` cleanly (`Success`), opened `6-PATTA ++.DHE`, and confirmed on live screenshot that all 8 floral border strips render accurately (`Bounds: 432.1×1072.4 mm`, `Stitches: 228362`, `Jumps: 1217`, `Sequins: 10992`, `Colors: 20`).

---

## 5. Setup, Build, Test & Deploy Guide (New PC)

1. **Check `DHEPreviewer/local.properties`:**
   Update `sdk.dir` to match the Android SDK location on the office PC (or open `DHEPreviewer/` in Android Studio once so it updates `local.properties` automatically):
   ```properties
   sdk.dir=C\:\\Users\\<USER>\\AppData\\Local\\Android\\Sdk
   ```
2. **Run Unit Tests & Build Debug APK (Windows PowerShell):**
   ```powershell
   cd DHEPreviewer
   .\gradlew.bat testDebugUnitTest assembleDebug
   ```
   Output APK: `DHEPreviewer\app\build\outputs\apk\debug\app-debug.apk`
3. **Install & Launch on Connected Android Phone via ADB:**
   ```powershell
   adb devices
   adb install -r DHEPreviewer\app\build\outputs\apk\debug\app-debug.apk
   adb shell am start -n com.example.dhepreviewer/.MainActivity
   ```

---

## 6. Notes & Potential Next Work for the Next Agent

- **`README.md` cleanup:** `README.md` line 7 still mentions *"Reads all 16 four-byte header color slots"* from an earlier draft. The real verified implementation in `DheParser.kt` reads variable `uint16 LE` `colorCount` at `0x10` followed by `3`-byte `[R, G, B]` entries starting at `0x1C`.
- **Expanding `.dhe` format coverage:** While `samples/6-PATTA ++.DHE` (228k stitches, 8 border strips) decodes cleanly end-to-end, additional real `.dhe` / `.dha` files from different embroidery machines/digitizers should be tested to check:
  - Whether any unhandled opcodes appear in other files (anything currently hitting `else -> continue` in `DheParser.decodeStitchStream`).
  - Whether designs with trim/stop/appliqué codes or smaller headers start at different offsets before `0x0568`.
- **`.dst` export UX / fidelity:** `DstExporter` converts stitches/jumps/color changes cleanly in unit tests (`DstExporterTest`); testing exported `.dst` files on an embroidery machine or desktop viewer with real `6-PATTA ++.DHE` exports is a great next validation step (and optionally exposing progress/sharing UX after `.dst` creation).
