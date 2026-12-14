# DHE Studio

Android Jetpack Compose viewer for `.dhe`, `.dha`, and `.dhp` embroidery files.

## Features
- **Home & Recents:** Opens to a Home screen with an **Open .dhe file** picker and a persisted **Recents** list (up to 15 files with decoded dimensions, stitch count, color count, and relative time, plus single-item removal and clear-all). System **Back** returns from the viewer to Home instead of exiting.
- **Open embroidery files from anywhere:** Handles `content://` URIs (WhatsApp, Downloads, Drive, file managers) and `file://` `.dhe` / `.dha` / `.dhp` URIs (including uppercase extensions) via `ACTION_VIEW` (`singleTask` + `onNewIntent`), plus persistable read permissions for files opened through the system document picker.
- **Linked-chunk `.dhp` parsing:** Discovers reciprocal-linked stitch components, follows native component order, decodes absolute 0.01 mm coordinates, kind-0/1/2/7 records, embedded color changes, and terminal travel chains. Matches all 309,948 supplied DHP CSV rows exactly; closed-component visibility inference is explicitly low-confidence.
- **Provisional `.dha` parsing:** Reuses verified DHE rolling-bias mechanics while identifying/removing the anchor jump pair before primary-stitch selection (required by DHA 130). DHA output remains low-confidence until genuine DHA reference exports are available. See [DHA_DHP_FORMAT_FINDINGS.md](DHA_DHP_FORMAT_FINDINGS.md).
- **Invariant-based `.dhe` parsing (Stages A–G):** Derives stream structure purely from each file using general format invariants ([DHE_FORMAT_FINDINGS.md](DHE_FORMAT_FINDINGS.md) & [DheFormat.kt](DHEPreviewer/app/src/main/java/com/example/dhepreviewer/parser/DheFormat.kt)) with zero per-sample constants or legacy fallbacks:
  - **Stage A–C:** Locates the stream at `0x0538` (or upward scan from `max(0x100, 0x1C + 3 * colorCount)`), reads `[anchor, biasY, biasX]` from the head record, and scans forward to `00 00 00` or an aligned `>= 0x60` alternating end run while checking the bias-phase checksum (`F6`).
  - **Stage D:** Classifies color-change and sequin opcodes without hardcoded opcode lists, recovers the 4 direction classes via bipartite 2-coloring on the primary stitch transition graph (`F10`), attaches jump pairs (`F11`), and resolves direction signs via minimum bounding area (`F12`).
  - **Stage E:** Calibrates per-file long offsets `(longSubA, longSubB)` over valid mod-49 values (`0..48`) using consecutive jump diffs, `60 <-> long` crossovers, and mod-49 unwrapping (`F8`, `F9`, `F13`).
  - **Stage F–G:** Produces a `DecodeReport` classifying confidence as `Verified`, `LowConfidence(reasons)`, or `Unrecognized(stage, reason)` (`parseWithReport` / `UnrecognizedDheException`).
- **Full-screen interactive canvas:** Centroid-anchored pinch-to-zoom (`0.5×..40×`), smooth panning, cached per-color `Path` batching, adaptive thread stroke widths, and optional jump-path and sequin overlays.
- **Diagnostics & Insights UI:**
  - **LowConfidence banner:** Surfaces specific verification warnings with direct access to **Decode details**.
  - **Decode details sheet:** Shows `DecodeReport` telemetry (stream start, record coverage, end-run & phase checksum status, alternation rate, out-of-alphabet & `> 12.1 mm` shares, direction margin, long offsets, confidence).
  - **Share diagnostic report:** On `UnrecognizedDheException`, offers a **Share diagnostic report** action containing filename, size, failed stage/reason, `DecodeReport` (when available), and up to 96 bytes from `0x538` in hex (never the full design file).
  - **App Options Drawer & Insights Sheet:** Navigation drawer (`Home & Recents`, `Open .dhe file`, `App Theme`, `Canvas Background`, recent quick-switch), decoded size (`mm`), stitch/jump/sequin/color-change counts, palette swatch strip, Jumps/Sequins toggles, Reset View, and stitch playback slider.

## Project Structure
```text
DHEPreviewer/
├── .gitignore
├── .gitattributes
├── DHE_FORMAT_FINDINGS.md
├── DHA_DHP_FORMAT_FINDINGS.md
├── HANDOFF.md
├── README.md
├── docs/
│   └── SCOREBOARD.md
├── samples/
│   ├── manifest.json                         # Expected counts, bounds, offsets, and CSV references
│   ├── 6-PATTA ++/                           # 6-PATTA ++.DHE + partial DOC-20261211-WA0000.csv (131,449 rows) + PDF/screenshots
│   ├── 154 TOP__/                            # 154_TOP____.DHE + 154 TOP____.csv (59,029 rows) + screenshots
│   ├── 130 TOP_HALKI/                        # 130_TOP_HALKI.DHE + 130 TOP_HALKI.csv (42,252 rows) + screenshots
│   ├── 9/                                    # 9.DHE
│   ├── 12/                                   # 12.DHE
│   ├── 17/                                   # 17.DHE
│   ├── DHA/                                  # 3 DHA binaries (provisional geometry)
│   └── DHP/                                  # 4 DHP binaries + complete CSV/stat references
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
            │   ├── model/DheModels.kt
            │   ├── parser/DheFormat.kt
            │   ├── parser/DheParser.kt
            │   ├── parser/DhaParser.kt
            │   ├── parser/DhpParser.kt
            │   ├── parser/EmbroideryParser.kt
            │   └── ui/
            │       ├── DheCanvas.kt
            │       ├── DheControlPanel.kt
            │       ├── DheViewerScreen.kt
            │       ├── HomeScreen.kt
            │       ├── StudioIcons.kt
            │       └── theme/Theme.kt
            └── test/java/com/example/dhepreviewer/parser/
                ├── DheParserTest.kt
                ├── DhaParserTest.kt
                ├── DhpParserTest.kt
                └── EmbroideryParserTest.kt
```

## Building & Testing (New PC Setup)
1. Install JDK `17`–`21` and Android SDK Platform `34` (Android Studio handles both automatically when opening the inner `DHEPreviewer/` folder).
2. Create `DHEPreviewer/local.properties` (git-ignored) pointing to your Android SDK (`sdk.dir=...`) or let Android Studio generate it.
3. Run unit tests (runs against tracked `samples/` binaries), build, or install onto a connected device/emulator:
   ```bash
   cd DHEPreviewer
   # macOS / Linux:
   ./gradlew testDebugUnitTest assembleDebug
   ./gradlew installDebug

   # Windows:
   gradlew.bat testDebugUnitTest assembleDebug
   gradlew.bat installDebug
   ```

## Notes & Scope
- **Preview-only:** Renders `.dhe`, `.dha`, and `.dhp` files locally on-device; does **not** export `.dst` or other machine formats.
- **Tested Real Files:** The original 6 DHE samples retain their 16 regression tests. Four DHP samples are compared against every supplied CSV row, three DHA samples have provisional geometry tests, and content/extension routing has dedicated tests (`26` total tests). See [docs/SCOREBOARD.md](docs/SCOREBOARD.md), [DHE_FORMAT_FINDINGS.md](DHE_FORMAT_FINDINGS.md), and [DHA_DHP_FORMAT_FINDINGS.md](DHA_DHP_FORMAT_FINDINGS.md) for confidence status and known open items.
