# DHE Studio (`DHEPreviewer`)

Android Jetpack Compose viewer and `.dst` converter for `.dhe` / `.dha` embroidery vector files.

## Features
- **Open from anywhere:** Handles `content://` URIs (WhatsApp, Downloads, Drive, file managers) and `file://` `.dhe` / `.dha` URIs via `ACTION_VIEW` (`singleTask` + `onNewIntent`), plus an in-app document picker.
- **Calibrated `.dhe` parsing:** Reads `uint16 LE` extents and `colorCount` (`1..256`), extracts every 3-byte `[R, G, B]` palette entry at `0x1C` (including `#000000` and `#FFFFFF`), and decodes stitch, jump, sequin, and color-change records using the alternating `35 ↔ 41` coordinate bias model.
- **Smooth canvas preview:** Batches contiguous same-color stitches into `Path` objects cached off the draw frame for smooth pan/zoom, with jump/sequin toggles, interactive palette swatches, and a stitch playback slider.
- **`.dst` export:** Converts designs into Tajima `.dst` format (512-byte ASCII header, balanced-ternary 3-byte records with `>12.1 mm` jump splitting, and `0x00 0x00 0xF3` EOF).

## Project Structure
```text
DHEPreviewer-Android/
├── .gitignore
├── .gitattributes
├── HANDOFF.md                        # Full technical specification & AI handoff guide
├── README.md
├── samples/
│   └── 6-PATTA ++.DHE                # Calibration sample (20 colors, 228,362 stitches)
└── DHEPreviewer/                     # Gradle / Android Studio project root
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
            │   │   ├── parser/DstExporter.kt
            │   │   └── ui/
            │   │       ├── DheCanvas.kt
            │   │       ├── DheControlPanel.kt
            │   │       ├── DheViewerScreen.kt
            │   │       └── theme/Theme.kt
            │   └── res/
            └── test/
                └── java/com/example/dhepreviewer/parser/
                    ├── DheParserTest.kt
                    └── DstExporterTest.kt
```

## Building
1. Open `DHEPreviewer/` in Android Studio (JDK 17, Android SDK Platform 34) or use the included Gradle wrapper (`gradlew.bat` / `./gradlew`).
2. Update `DHEPreviewer/local.properties` (`sdk.dir`) if moving to a new machine.
3. Build or run tests (`.\gradlew.bat testDebugUnitTest assembleDebug`).
