# DHE Studio — Technical Handoff (Preview-Only)

**Last Updated:** 2026-12-11  
**Project:** `DHEPreviewer-Android/` (Gradle/Android Studio project: `DHEPreviewer/`)  
**App Package / ID:** `com.example.dhepreviewer`  
**Primary sample:** `samples/6-PATTA ++.DHE` (723,264 bytes)

## 1. Product scope (current)

**DHE Studio** is a native Android app (Kotlin + Jetpack Compose, Material 3) that **opens and previews** proprietary `.dhe` embroidery files on-device.

### In scope
- Open `.dhe` files from external apps (`ACTION_VIEW`) and from an in-app file picker.
- Parse the `.dhe` binary (header, palette, stitch stream) and render a smooth, pannable/zoomable preview.
- Show basic design metadata (extents, colors, counts) and an interactive palette.
- Provide viewing controls: show/hide jumps, show/hide sequins, reset view, stitch playback slider.

### Explicitly out of scope (by design)
- **No conversion/export to `.dst`** (and no other export formats).
- **No `.dha` support** (earlier `.dha` mention was a typo; the app targets `.dhe`).

## 2. Repo layout

```text
DHEPreviewer-Android/
├── README.md
├── HANDOFF.md
├── .gitignore / .gitattributes
├── samples/
│   ├── 6-PATTA ++.DHE                    # Real sample used for calibration
│   ├── 6-PATTA ++_DHE_1796928379061.jpg  # Reference rendered preview (image)
│   ├── 6-PATTA ++_DHE_1796953136497.pdf  # Reference output PDF with legend
│   ├── DOC-20261211-WA0000.csv           # Reference stitch/color CSV export
│   ├── Screenshot_20261211_070725.jpg    # Stitch details reference screenshot
│   └── Screenshot_20261211_070813.jpg    # Stitch details reference screenshot
└── DHEPreviewer/                         # Android Studio / Gradle project root
    └── app/src/
        ├── main/
        │   ├── AndroidManifest.xml
        │   ├── java/com/example/dhepreviewer/
        │   │   ├── MainActivity.kt
        │   │   ├── model/DheModels.kt
        │   │   ├── parser/DheParser.kt
        │   │   └── ui/
        │   │       ├── DheCanvas.kt
        │   │       ├── DheControlPanel.kt
        │   │       ├── DheViewerScreen.kt
        │   │       └── theme/Theme.kt
        │   └── res/
        └── test/
            └── java/com/example/dhepreviewer/parser/
                └── DheParserTest.kt
```

## 3. What’s implemented

### File opening / lifecycle
- `AndroidManifest.xml` declares `MainActivity` as `singleTask` with:
  - `content://` VIEW filters (no extension assumptions; works for WhatsApp/Downloads/Drive style URIs)
  - `file://` VIEW filters for `*.dhe` / `*.DHE`
- `MainActivity` passes the incoming URI to Compose and handles re-open while running via `onNewIntent` (a `reloadToken` forces reload).
- `DheViewerScreen` supports in-app open via `ActivityResultContracts.OpenDocument()` and reads/parses on `Dispatchers.IO`.

### Parsing (`parser/DheParser.kt`)
- Reads header extents as `uint16 LE`:
  - width @ `0x00`, height @ `0x02`
  - `colorCount` @ `0x10` (clamped `1..256`)
- Reads palette from `0x1C` as `3 * colorCount` bytes (`[R,G,B]` per entry). Colors are preserved verbatim (including `#000000` / `#FFFFFF`).
- Finds stitch stream start by scanning from `0x0568` for known opcodes (falls back to `0x0100` for small/synthetic inputs).
- Decodes 3-byte records `[b0,b1,b2]` using the calibrated alternating-bias coordinate model:
  - single bias state `curBias` starts at `35` and toggles `35 <-> 41` when a coord byte is `< 0x40`
  - for `byte >= 0x40`: `abs = byte - curBias` (no modulo) and bias does **not** toggle
  - for `byte < 0x40`: `abs = floorMod(byte - curBias, 61)` and bias toggles
  - **bias is updated for every non-EOF record** (including color changes / sequins / unknown opcodes) to keep alignment
- Recognized opcodes (current):
  - Stitches (signs for dx/dy): `0x79,0xB2,0x7F,0x99,0x9F,0xB9,0xC6,0xD9`
  - Jumps: `0x7A,0xB3,0x80,0x9A,0xE6,0xF9,0xC7,0xDA`
  - Color change: `0x84` and `0x82` (advances active palette index; palette is extended with a fallback cycle if needed)
  - Sequin/special marker: `0xD0,0xFC` (recorded at current position)
  - EOF: `0x00 0x00 0x00` or `b0 == 0xF1`
- Unknown opcodes are currently skipped (after bias update). The sample contains a few rare opcodes (see below); they do not prevent rendering but should be validated against more files.
- Computes bounds from `STITCH` points and returns a `DheDesign` with counts/metadata.

### Rendering / UI
- `DheCanvas.kt`: builds a cached render model (`remember(design, maxIdx)`) that batches contiguous same-color stitch segments into `Path`s; draws optional dashed jump path and sequin markers; supports pinch-zoom/pan; shows a fallback info card when no stitches are decoded.
- `DheControlPanel.kt`: shows extents/colors/payload, bounds and stitch/jump/sequin counts, selectable palette swatches, toggles (Jumps/Sequins), Reset View, and a playback slider (`0..100%`).
- `DheViewerScreen.kt`: loads/parses files, displays errors via snackbar/text, and wires the canvas + control panel.

## 4. Sample reference data (in `samples/`)

For `6-PATTA ++.DHE` the repo includes reference outputs used for validation:
- `6-PATTA ++_DHE_1796928379061.jpg` / `6-PATTA ++_DHE_1796953136497.pdf` (visual reference + legend)
- `DOC-20261211-WA0000.csv` (reference stitch/color export; columns include `x_mm,y_mm,type,color_index,color_hex,...`)
- `Screenshot_20261211_070725.jpg`, `Screenshot_20261211_070813.jpg` (stitch details reference)

**Important observed mismatch (needs follow-up):** the reference CSV for the same sample contains `131,449` rows (`130,989 normal`, `432 jump`, `28 colorChange`, no sequin rows) and different coordinate extents than the current decoder’s raw interpretation. The current decoder (based on the earlier calibrated model) yields `228,362` normal / `1,217` jumps / `10,992` sequins / `9` color changes for the same file. This means the on-disk format likely encodes additional semantics (e.g. sequin/stop records, repeated sub-stitches, or different event mapping) than the current “stitch/jump/sequin/color-change” model assumes. Use the provided CSV/PDF/images as ground truth when refining the decoder.

## 5. Known gaps / next work
- Reconcile decoder output with the provided reference CSV/PDF/images (counts, color-change mapping including `0x82`, and coordinate/frame mapping/origin).
- Validate rare/unknown opcodes seen in the sample (`0x82` handled as color-change candidate, others like `0xBD/0xBB/0x23/0x29` observed) across more `.dhe` files.
- Confirm sequin representation (`0xD0/0xFC`) against reference outputs (CSV shows no `sequin` rows).
- Add/adjust unit tests once the canonical mapping is confirmed (current test encodes the previous calibrated expectations).

## 6. Build / test
From `DHEPreviewer/`:
```bash
./gradlew testDebugUnitTest assembleDebug
```
(Windows: `.\gradlew.bat ...`). Ensure `DHEPreviewer/local.properties` points to a valid Android SDK (`sdk.dir`).

## 7. Notes
- Preview-only app: no `.dst` conversion/export code.
- Supported input: `.dhe` (not `.dha`).
