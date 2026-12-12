# DHE Studio

Android Jetpack Compose viewer for `.dhe` embroidery files.

## Features
- **Home & Recents:** Opens to a Home screen with an **Open .dhe file** picker and a persisted **Recents** list (up to 15 files with dimensions, stitch count, color count, and relative time, plus single-item removal and clear-all). System **Back** returns from the viewer to Home instead of exiting.
- **Open `.dhe` files from anywhere:** Handles `content://` URIs (WhatsApp, Downloads, Drive, file managers) and `file://` `.dhe` / `.DHE` URIs via `ACTION_VIEW` (`singleTask` + `onNewIntent`), plus persistable read permissions for files opened through the system document picker.
- **Auto-calibrated `.dhe` parsing & two-tier validation:** Validates `uint16 LE` header extents (`> 0`) and `colorCount` (`1..256`), extracts 3-byte `[R, G, B]` palette entries at `0x1C` (cycling through the verified 15-color fallback palette beyond the header), and automatically profiles each file's EOF marker, alternating bias pair, stream start (`>= 0x60`), opcode tables (`solveTriadOpcodes` for standard/alternate `T2` spacings and `T1`-only motifs, plus `solveOpcodesViaJumpGraph` via alternating jump pairs and satin cancellations for arbitrary layouts), and per-file long-displacement offsets (`COORD_MODULUS = 61`, mod-`49` `canonicalSubDiff`, per-role stitch/jump ceiling wraps including dual full-wrap past `109`, bias-pair null filtering, and leading non-stitch trimming). Header-valid files that cannot auto-calibrate attempt best-effort fallback with an on-canvas `"Unverified DHE layout"` banner (`parseInternal` rejects only invalid headers, empty stitch results, or `< 35%` recognized fallback opcodes).
- **Full-screen interactive canvas:** Fills the viewport below the top bar with centroid-anchored pinch-to-zoom (`0.5×..40×`), smooth panning, cached per-color `Path` batching, adaptive thread stroke widths, and optional jump-path and sequin overlays.
- **App Options Drawer & Insights Sheet:**
  - **Left menu (`☰`):** Navigation drawer for **Home & Recents**, **Open .dhe file**, **App Theme** (`System` / `Light` / `Dark`), **Canvas Background** (`Auto` / `Dark` / `Light`), and quick-switch recent files.
  - **Right bar actions:** 1-tap dark/light canvas contrast toggle and an **Insights** icon opening a bottom sheet with header extents, wrapping `FlowRow` metrics (bounds `mm`, stitch/jump/sequin/color-change counts), interactive palette swatches, Jumps/Sequins toggles, Reset View, and a stitch playback slider.
- **Light & Dark support:** Full Light and Dark Material 3 themes plus independent Dark/Light canvas background switching so both light and dark thread colors can be inspected cleanly.

## Project Structure
```text
DHEPreviewer/
├── .gitignore
├── .gitattributes
├── HANDOFF.md
├── README.md
├── samples/
│   ├── 6-PATTA ++/
│   │   ├── 6-PATTA ++.DHE                    # Real sample .dhe file (723,264 bytes)
│   │   ├── 6-PATTA ++_DHE_1796928379061.jpg  # Reference preview image output
│   │   ├── 6-PATTA ++_DHE_1796953136497.pdf  # Reference output PDF (48-color legend)
│   │   ├── DOC-20261211-WA0000.csv           # Partial reference stitch/color CSV export (first 131,449 rows, ~57% of stream)
│   │   ├── Screenshot_20261211_070725.jpg    # Reference canvas screenshot
│   │   └── Screenshot_20261211_070813.jpg    # Reference design statistics screenshot
│   ├── 154 TOP__/
│   │   ├── 154 TOP____.csv                   # Reference CSV export (59,030 lines incl. header)
│   │   └── *.jpg                             # Reference screenshots & stats
│   └── 130 TOP_HALKI/
│       ├── 130 TOP_HALKI.csv                 # Reference CSV export (42,253 lines incl. header)
│       └── *.jpg                             # Reference screenshots & stats
└── DHEPreviewer/                         # Gradle / Android Studio project root
    ├── build.gradle.kts
    ├── gradle.properties
    ├── gradlew / gradlew.bat
    ├── settings.gradle.kts
    ├── gradle/wrapper/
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

## Building & Testing
1. Open the inner `DHEPreviewer/` folder in Android Studio (JDK 17–21 required for AGP `8.3.0` + Gradle `8.6`; Android SDK Platform 34) or use the included Gradle wrapper (`./gradlew` / `gradlew.bat`).
2. Ensure `DHEPreviewer/local.properties` points to your Android SDK (`sdk.dir=...`).
3. Run unit tests, build, or install onto a connected device/emulator:
   ```bash
   cd DHEPreviewer
   ./gradlew testDebugUnitTest assembleDebug
   # Or install directly on a connected device/emulator:
   ./gradlew installDebug
   ```

## Notes
- This app is **preview-only**: it opens and renders `.dhe` files and does **not** convert or export to `.dst` or open `.dha`.
- Reference outputs in `samples/` (`6-PATTA ++/`, `154 TOP__/`, `130 TOP_HALKI/`) are used for validation (`DOC-20261211-WA0000.csv` is a partial export covering the first 131,449 rows / ~57% of `6-PATTA ++.DHE`; full-file metrics are in the PDF and screenshots). Unit tests in `DheParserTest.kt` (`16` tests) cross-check `samples/6-PATTA ++/` and auto-calibration behaviors (note: `154 TOP__/` contains the reference CSV/screenshots only, so the optional `154_TOP` real-file CSV test returns early unless `154_TOP++++.DHE` is placed there; `154_TOP++++.DHE`, `130_TOP+HALKI.DHE`, `8-CENTER.DHE`, `9.DHE`, `12.DHE`, `16.DHE`, and `17.DHE` were verified directly on the Android emulator).
