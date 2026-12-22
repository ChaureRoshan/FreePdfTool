<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="96" alt="FreePdfTool icon" />
</p>

<h1 align="center">FreePdfTool</h1>

<p align="center">
  Offline PDF editing, OCR and 45+ tools for Android.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-8.0%2B-3ddc84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+" />
</p>

---

**FreePdfTool** is an Android PDF editor developed and maintained by Roshan Chaure.
Edit text and images directly, run OCR offline and use more than 45 PDF tools.
No accounts, ads or telemetry.

Source version: **v0.6.4-preview** (`versionCode 19`, applicationId `SVS.pdfinspector`).

## Download

[Download the Android Studio source ZIP](https://github.com/ChaureRoshan/FreePdfTool/archive/refs/heads/main.zip) and build the APK using the instructions below. Requires Android 8.0 or newer.

## Features

### Inspect PDF elements

- Every page's content stream is parsed into a navigable tree of text blocks, runs, vector paths and images.
- Two-way selection between the page and the tree, with structured or raw content-stream view.
- Smooth pan and pinch-zoom, fit to width / height, fullscreen, and a dockable **Inspect** panel (side in landscape, bottom in portrait) that starts closed so the page fills the screen, and can be opened from a floating chip, resized or made transparent.
- Material 3 interface with dynamic colour on Android 12+, light / dark / system themes and accent choices.
- Open PDFs from the home screen, file picker, or Android's "Open with" share intent.

### Direct Edit (real content-stream edits)

Tap **Direct edit** in the toolbar. All edits rewrite the page content stream, are undoable/redoable, and are saved to a copy — never over the original file.

- Select by Block / Line / Word / Row; multi-select, lock, group / ungroup, nudge pad and z-order controls.
- Move, resize, rotate, copy, cut, paste, duplicate, delete and edit exact X/Y/W/H and colours in Properties.
- **Edit text / Add text** — retype text, change size and colour, keep the original font or substitute a bundled, system or imported font.
- **Add image** — pick a JPG / PNG / WebP (or other image the device can decode), tap the page, confirm X/Y/W/H with aspect-ratio lock, and embed it as a real PDF image XObject. JPEG sources are embedded as JPEG; other images are embedded losslessly.
- **Table rows** — edit cells, clear cells, duplicate below, insert a new row above or below with typeset cell values, and delete a row. Lower rows and horizontal rules shift by one row pitch.
- **Circle / ellipse rows** — closed vector circles and ellipses drawn with cubic Bézier arcs are recognised. Double-tap one (or select it and press Edit) to copy the row above/below or delete the row, shifting the other circle/ellipse rows.
- Save warning for digital signatures, encrypted files, forms and usage-rights signatures; the original file is left untouched.

See [DIRECT_EDIT.md](DIRECT_EDIT.md) for the full toolbar and sheet reference.

### OCR

- Offline OCR powered by bundled Tesseract (English).
- Recognised words become selectable/editable OCR objects on the page; convert scans into searchable PDFs from the tools hub.

### PDF Tools hub

- The home screen and in-document tools studio expose 45+ tools grouped into:
  **Convert from PDF**, **Convert to PDF**, **Organize PDF**, **Optimize PDF**, **Secure & Private**, **AI Tools (on-device)**, **Business**, and **Scan & Share**.
- Includes PDF ↔ Word / Excel / PowerPoint / images / text / HTML / EPUB, merge, split, rotate, crop, watermarks, page numbers, compress, OCR, repair, password protect, metadata cleaning, privacy scan, offline extractive summarize/chat/compare, GST invoice generator, POS billing, P2P Wi-Fi sharing, camera scan-to-PDF and collaborative whiteboard.
- Outputs are produced on-device and can be opened directly back in the app.

### Privacy

- No accounts, no analytics, no tracking.
- Files are opened and saved through Android's Storage Access Framework, so the app only touches documents you pick.
- Core inspection, editing, OCR and conversion tools run on-device. The `INTERNET` permission is declared for the optional local Wi-Fi sharing and collaborative whiteboard (LAN HTTP server) features.

## Build from source

Requires **JDK 17** and an Android SDK with API 35 (`compileSdk = 35`).

```bash
git clone https://github.com/ChaureRoshan/FreePdfTool.git
cd FreePdfTool

# Run the JVM unit tests (139 tests)
./gradlew :app:testDebugUnitTest

# Build the debug APK
./gradlew :app:assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`

For a release build, create a gitignored `keystore.properties` with your signing details; see
`app/build.gradle.kts`. The app bundles `app/src/main/assets/tessdata/eng.traineddata` and the
Tesseract native libraries for four Android ABIs.

## Preview status and known limitations

- Camera, OCR, file pickers, gestures and rendering still need testing across physical devices.
- **Direct Edit**: any edit invalidates digital signatures; AcroForm/XFA fields and Form XObjects are not directly edited; table insert requires at least one non-empty cell; vertical table rules are not resized; circle/ellipse row operations only shift detected vector cubic-Bézier paths (raster images, text labels/legends and other shapes stay in place); images are downscaled to 2400 px on the long side before embedding.
- **Tools**: PDF → PowerPoint produces image slides (non-editable text); offline AI summarize/chat is extractive; PDF → audio uses the device TTS engine and is capped around 45,000 characters; OCR is English-only; audio-PDF and legacy `.doc/.xls/.ppt/.mobi/.azw3` inputs are unsupported; scanned PDFs need OCR before text-based tools; the Organize preview is capped at 150 pages.

## Project layout

- `app/src/main/java/SVS/pdfinspector/` — activity, view model and UI
  - `engine/` — content-stream parser/editor, semantic analysis, table and shape-row editors, OCR, security checks
  - `tools/` — document converters, PDF operations, GST/POS, local servers and Android helpers
  - `ui/` — Compose screens, inspector, Direct Edit UI and tools hub
- `app/src/test/java/` — JVM unit tests
- `DIRECT_EDIT.md` — Direct Edit reference and limitations
- `dist/` — local build outputs (gitignored)

## Support

[Request a feature](https://github.com/ChaureRoshan/FreePdfTool/issues/new?labels=enhancement) · [Report a bug](https://github.com/ChaureRoshan/FreePdfTool/issues/new?labels=bug) · [Sponsor / GitHub profile](https://github.com/ChaureRoshan)

## Copyright and licences

FreePdfTool uses open-source libraries including Apache PDFBox-Android, Tesseract4Android, ZXing, Jetpack Compose and Tabler Icons.

© 2026 Roshan Chaure. All rights reserved. See [copyright terms](LICENSE).
