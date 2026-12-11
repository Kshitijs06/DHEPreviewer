# DHE Studio

Android Jetpack Compose viewer for `.dhe` embroidery files.

## Features
- **Open `.dhe` files:** Handles `content://` URIs (WhatsApp, Downloads, Drive, file managers) and `file://` `.dhe` URIs via `ACTION_VIEW` (`singleTask` + `onNewIntent`), plus an in-app document picker.
- **`.dhe` preview parsing:** Reads `uint16 LE` extents and `colorCount` (`1..256`), extracts every 3-byte `[R, G, B]` palette entry at `0x1C` (including `#000000` and `#FFFFFF`), and decodes stitch, jump, sequin, and color-change records using the alternating `35 ↔ 41` coordinate-bias model.
- **Smooth canvas preview:** Batches contiguous same-color stitches into `Path` objects cached off the draw frame for smooth pan/zoom, with jump/sequin toggles, interactive palette swatches, and a stitch playback slider.

## Project Structure
```text
DHEPreviewer-Android/
├── .gitignore
├── .gitattributes
├── HANDOFF.md
├── README.md
├── samples/
│   ├── 6-PATTA ++.DHE                    # Real sample .dhe file
│   ├── 6-PATTA ++_DHE_1796928379061.jpg  # Reference preview image output
│   ├── 6-PATTA ++_DHE_1796953136497.pdf  # Reference output PDF (with legend)
│   ├── DOC-20261211-WA0000.csv           # Reference stitch/color CSV
│   ├── Screenshot_20261211_070725.jpg    # Stitch details reference screenshot
│   └── Screenshot_20261211_070813.jpg    # Stitch details reference screenshot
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

## Building
1. Open `DHEPreviewer/` in Android Studio (JDK 17, Android SDK Platform 34) or use the included Gradle wrapper (`gradlew.bat` / `./gradlew`).
2. Ensure `DHEPreviewer/local.properties` points to your Android SDK (`sdk.dir=...`).
3. Build or run tests:
   ```bash
   cd DHEPreviewer
   ./gradlew testDebugUnitTest assembleDebug
   ```

## Notes
- This app is **preview-only**: it opens and renders `.dhe` files. It does **not** convert/export to `.dst`.
- Reference outputs for the included sample are in `samples/` (images/PDF/CSV) to help validate parsing and rendering.
- `.dha` was a typo in earlier notes; the supported format is `.dhe`.
