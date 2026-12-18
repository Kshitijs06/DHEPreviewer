# DHE Studio

Android Jetpack Compose viewer for `.dhe` embroidery files.

## Features
- **Home & Recents:** Opens to a Home screen with an **Open .dhe file** picker and a persisted **Recents** list (up to 15 files with decoded dimensions, stitch count, color count, and relative time, plus single-item removal and clear-all). System **Back** returns from the viewer to Home instead of exiting.
- **Open `.dhe` files from anywhere:** Handles `content://` URIs (WhatsApp, Downloads, Drive, file managers) and `file://` `.dhe` / `.DHE` URIs via `ACTION_VIEW` (`singleTask` + `onNewIntent`), plus persistable read permissions for files opened through the system document picker.
- **Invariant-based `.dhe` parsing (Stages A–G):** Derives stream structure purely from each file using general format invariants ([DHE_FORMAT_FINDINGS.md](DHE_FORMAT_FINDINGS.md) & [DheFormat.kt](DHEPreviewer/app/src/main/java/com/example/dhepreviewer/parser/DheFormat.kt)) with zero per-sample constants or legacy fallbacks:
  - **Stage A–C:** Locates the stream at `0x0538` (or upward scan from `max(0x100, 0x1C + 3 * colorCount)`), reads `[anchor, biasY, biasX]` from the head record, and scans forward to `00 00 00` or an aligned `>= 0x60` alternating end run while checking the bias-phase checksum (`F6`).
  - **Stage D:** Classifies color-change and sequin opcodes without hardcoded opcode lists, recovers the 4 direction classes via bipartite 2-coloring on the primary stitch transition graph (`F10`), attaches jump pairs (`F11`), and resolves direction signs via minimum bounding area (`F12`).
  - **Stage E:** Calibrates per-file long offsets `(longSubA, longSubB)` over valid mod-49 values (`0..48`) using consecutive jump diffs, `60 <-> long` crossovers, and mod-49 unwrapping (`F8`, `F9`, `F13`).
  - **Stage F–G:** Produces a `DecodeReport` classifying confidence as `Verified`, `LowConfidence(reasons)`, or `Unrecognized(stage, reason)` (`parseWithReport` / `UnrecognizedDheException`).
- **Full-screen interactive canvas:** Centroid-anchored pinch-to-zoom (`0.5×..40×`), smooth panning, cached per-color `Path` batching, adaptive thread stroke widths, and optional jump-path and sequin overlays.
- **Diagnostics, Writer & Generation (`v6` Spike on `dhepreviewer-v6-writer`):**
  - **LowConfidence banner:** Surfaces specific verification warnings with direct access to **Decode details**.
  - **Decode details sheet:** Shows `DecodeReport` telemetry (stream start, record coverage, end-run & phase checksum status, alternation rate, out-of-alphabet & `> 12.1 mm` shares, direction margin, long offsets, confidence).
  - **Share diagnostic report:** On `UnrecognizedDheException`, offers a **Share diagnostic report** action containing filename, size, failed stage/reason, `DecodeReport` (when available), and up to 96 bytes from `0x538` in hex (never the full design file).
  - **App Options Drawer & Insights Sheet:** Navigation drawer (`Home & Recents`, `Open .dhe file`, `App Theme`, `Canvas Background`, recent quick-switch), decoded size (`mm`), stitch/jump/sequin/color-change counts, palette swatch strip, Jumps/Sequins toggles, Reset View, and stitch playback slider.
  - **`.dhe` Writer Pipeline (`encoder/`):** Experimental `.dhe` writer (`StitchProgram` IR, `DheWriteProfile`, `DheEncoder`) + CLI test-file generator (`./gradlew generate-dhe-testfiles`) outputting 7 verification fixtures in [generated/](generated/). See [docs/WRITER_FINDINGS.md](docs/WRITER_FINDINGS.md) and [generated/MACHINE_TEST_PROTOCOL.md](generated/MACHINE_TEST_PROTOCOL.md).

## Project Structure
```text
DHEPreviewer/
├── .gitignore
├── .gitattributes
├── DHE_FORMAT_FINDINGS.md
├── HANDOFF.md
├── README.md
├── docs/
│   ├── SCOREBOARD.md
│   └── WRITER_FINDINGS.md                    # .dhe writer spike notes, small-design & web-viewer observations
├── generated/                                # 7 generated .dhe writer-spike fixtures + device/machine checklist
│   ├── README.md
│   ├── MACHINE_TEST_PROTOCOL.md
│   └── *.dhe
├── samples/
│   ├── manifest.json                         # Expected counts, bounds, offsets, and CSV references
│   ├── 6-PATTA ++/                           # 6-PATTA ++.DHE + partial DOC-20261211-WA0000.csv (131,449 rows) + PDF/screenshots
│   ├── 154 TOP__/                            # 154_TOP____.DHE + 154 TOP____.csv (59,029 rows) + screenshots
│   ├── 130 TOP_HALKI/                        # 130_TOP_HALKI.DHE + 130 TOP_HALKI.csv (42,252 rows) + screenshots
│   ├── 9/                                    # 9.DHE
│   ├── 12/                                   # 12.DHE
│   └── 17/                                   # 17.DHE
└── DHEPreviewer/                             # Gradle / Android Studio project root
    ├── build.gradle.kts
    ├── gradle.properties
    ├── gradlew / gradlew.bat
    ├── settings.gradle.kts
    ├── gradle/wrapper/
    └── app/
        ├── build.gradle.kts
        └── src/
            ├── main/java/com/example/dhepreviewer/
            │   ├── MainActivity.kt
            │   ├── data/StudioPreferences.kt
            │   ├── encoder/
            │   │   ├── DheEncoder.kt
            │   │   ├── DheWriteProfile.kt
            │   │   ├── GenerateDheTestFiles.kt
            │   │   └── StitchProgram.kt
            │   ├── model/DheModels.kt
            │   ├── parser/DheFormat.kt
            │   ├── parser/DheParser.kt
            │   └── ui/
            │       ├── DheCanvas.kt
            │       ├── DheControlPanel.kt
            │       ├── DheViewerScreen.kt
            │       ├── HomeScreen.kt
            │       ├── StudioIcons.kt
            │       └── theme/Theme.kt
            └── test/java/com/example/dhepreviewer/
                ├── encoder/
                │   └── DheEncoderTest.kt
                └── parser/
                    └── DheParserTest.kt
```

## Building & Testing (New PC Setup)
1. Install JDK `17`–`21` and Android SDK Platform `34` (Android Studio handles both automatically when opening the inner `DHEPreviewer/` folder).
2. Create `DHEPreviewer/local.properties` (git-ignored) pointing to your Android SDK (`sdk.dir=...`) or let Android Studio generate it.
3. Run unit tests (runs against tracked `samples/` binaries), build, or install onto a connected device/emulator:
   ```bash
   cd DHEPreviewer
   # macOS / Linux:
   ./gradlew testDebugUnitTest assembleDebug
   ./gradlew generate-dhe-testfiles
   ./gradlew installDebug

   # Windows (with JDK 17–21 in JAVA_HOME):
   gradlew.bat testDebugUnitTest assembleDebug
   gradlew.bat generate-dhe-testfiles
   gradlew.bat installDebug
   ```

## Notes, Scope & Next Steps
- **Current Focus (`dhepreviewer-v6-writer`):**
  - **Implemented:** Pure-Kotlin `.dhe` writer spike (`StitchProgram`, `DheWriteProfile`, `DheEncoder`), `GenerateDheTestFiles` (`7` fixtures in [generated/](generated/)), and `DheEncoderTest` (`7` unit tests alongside `16` tests in `DheParserTest`). All `7` fixtures pass encoder invariants and round-trip geometry checks against our parser (except intentional edge probes `tiny_5_stitches.dhe`, `tiny_50_stitches.dhe`, and `badge_demo.dhe`, which expose compact/no-long-jump calibration limits documented in [docs/WRITER_FINDINGS.md](docs/WRITER_FINDINGS.md)).
  - **Preliminary external check (`https://prithvirajdesigner.com/viewer/`):** `probe_all_features.dhe`, `tiny_50_stitches.dhe`, and `badge_demo.dhe` opened (with stat/dimension differences from our parser), `tiny_5_stitches.dhe` was rejected (`no stitch data`), and large files (`reencode_154.dhe`, `reencode_9.dhe`, `reencode_9_variant.dhe`) await manual check. Emulator `Stitch Viewer` testing hit local AVD RAM/GPU crashes.
  - **What to do next:** Follow [generated/MACHINE_TEST_PROTOCOL.md](generated/MACHINE_TEST_PROTOCOL.md) to verify `generated/*.dhe` in physical Android `Stitch Viewer`, desktop reference viewer / web viewer (large files vs originals), emCAD, and hardware contour trace; then refine compact-stream decoding in `DheParser` and plan image/vector-to-`StitchProgram` digitizing.
- **Preview-only App UI (for now):** The Android app renders `.dhe` files locally on-device and does **not** export `.dst` or open `.dha` / `.dhp` yet.
- **Tested Real Files:** All 6 samples in `samples/manifest.json` (`6-PATTA ++.DHE`, `154_TOP____.DHE`, `130_TOP_HALKI.DHE`, `9.DHE`, `12.DHE`, `17.DHE`) are verified in CI (`DheParserTest` — `16` tests covering manifest validation, full CSV comparisons, 9 in-memory mutation probes, 220 randomized synthetic seeds, and the no-hardcoding guard test). See [docs/SCOREBOARD.md](docs/SCOREBOARD.md) and [DHE_FORMAT_FINDINGS.md](DHE_FORMAT_FINDINGS.md) for known open items (`130_TOP_HALKI.csv` 6-row `0.1 mm` Y diff and 3 extra trailing rows, partial CSV on `6-PATTA ++`, uncalibrated zero-jump streams).
