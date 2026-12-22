# Direct PDF Editing (v0.6.4-preview)

FreePdfTool’s Direct Edit mode lets you change text, images and shapes in a PDF’s content stream. You can still inspect individual page elements in the inspector panel.

## How to use

1. Open a PDF, then tap **Direct edit** in the top toolbar (it turns into **Done**).
   The inspector dock steps aside so the page fills the workspace.
2. Pick a granularity in the top pill toolbar: **Block / Line / Word / Row**.
3. Tap an object to select it (blue box with 8 resize handles + rotate handle).
   * **Double-tap** an object to edit it (text sheet, table row sheet, or properties).
   * **Long-press** an object to add/remove it from a multi-selection (multi-select turns on).
   * **Multi-select** chip keeps adding/removing objects on tap.
4. One-finger drag:
   * inside the selection box moves the selection (live preview, magenta alignment guides, snapping);
   * on a handle resizes (corners keep the opposite corner fixed) — the top handle rotates,
     the round handle above the box also rotates (15° magnet within 4°);
   * outside the selection pans the page; two fingers pinch-zoom and pan.
5. The bottom floating context toolbar acts on the selection:
   **Edit | Copy | Cut | Paste | Duplicate | Move | Resize | Rotate | Delete | Properties**.

## Toolbar reference

| Control | What it does |
| --- | --- |
| Block / Line / Word / Row | Selection granularity. Row selects table rows and opens the row editor on edit. |
| OCR scan | Offline Tesseract OCR (English) on the current page; detected words become selectable/editable OCR objects. |
| Add text | Arm placement, tap the page, then choose text, size, colour, font and rotation. |
| Add image | Opens the system image picker (JPG / PNG / WebP and other decodable images), then tap the page and confirm X/Y/W/H and aspect lock. The picture is embedded as a real PDF image XObject (JPEG photos as JPEG, other images losslessly); it can then be selected, moved, resized, rotated, copied or deleted like any other object. |
| Snap 8 pt | Toggles the 8 pt grid (drawn on canvas and used as the snapping fallback). |
| Multi-select | Tap to add/remove objects instead of replacing the selection. |
| Arrow pad | Nudge the selection by 1 PDF point in each direction. |
| Lock / unlock | Protects objects from edits (locked objects show a grey dashed box and are skipped by edits). |
| Group / Ungroup | Treats two or more selected objects as one unit for selection and drags. |
| Arrange | Bring forward / send backward / bring to front / send to back in the content stream. |

## Editing sheets

* **Text edit** — edit the text, font size and colour; keep the original font or substitute
  a bundled / system / imported font. Multi-line paragraphs split the new text across the
  detected lines (one line per line; extra lines fold into the last line).
* **Table row** — edit cells, clear a cell by emptying it, **Duplicate below** (inserts a
  copy of the row and pushes the rows below, with their horizontal rules, down),
  **Insert above / Insert below** (typesets a brand-new row using each column's own font
  and colour, at least one non-empty cell required, and pushes the lower rows/rules down)
  and **Delete row** (shifts the rows below and their rules up).
* **Circle / ellipse row** — closed vector circles/ellipses drawn with cubic Bézier arcs
  are recognised. Double-tap one (or select it and tap **Edit**) to open its row sheet:
  **Copy above / Copy below** duplicates every circle/ellipse in that row and shifts the
  other shape rows, **Delete row** removes the row's circles and pulls lower shape rows up.
  Row membership lines up shapes by horizontal centre Y; rows are top-down.
* **Properties** — exact X / Y / W / H in PDF points, text/fill colour, and ±90° rotation.
* **Add text** — text, font size, colour, font, rotation.
* **Save / Save As** — the document is inspected first; a warning dialog appears for
  digitally signed PDFs, AcroForm/XFA forms, encrypted files and usage-rights signatures.
  The edited result is always written to a new copy; the opened file is not modified.

Undo / Redo in the top toolbar covers direct edits (including deleted/duplicated table rows
and OCR word edits, because each snapshot carries the page content stream and OCR words).

## Known limitations (reported truthfully in the app)

* Digital signatures are invalidated by any edit; the save warning says so.
* Encrypted PDFs are edited and saved as decrypted copies.
* AcroForm / XFA form fields are not re-rendered or edited as fields; their existing
  appearance remains and edits are written into page content.
* Form XObjects cannot be moved, resized, rotated, recoloured or deleted directly (the
  selection shows the reason).
* Raster images keep their pixels: they can be moved, resized, rotated, copied, deleted and
  re-ordered, but not recoloured.
* OCR is English-only, offline. An OCR word is a word-level object; editing/moving it paints
  over the scanned pixels with the sampled flat background colour and typesets real text on
  top, so it works best on plain-background scanned text.
* Vector paths are recoloured via fill/stroke operators; gradients/patterns may not follow.
* Table row **Duplicate/Delete/Insert** shifts horizontal rules; vertical rules are not
  resized. Dragging a table row moves its text, not the table rules. Inserted rows need at
  least one non-empty cell; multi-column values are the most reliably re-detected.
* Circle/ellipse row operations only move detected vector circle/ellipse paths (cubic
  Bézier closed loops). Raster images of circles, text labels/legends next to circles and
  other shapes on the page are not shifted; circles drawn with non-cubic operators, open
  paths or odd decompositions are not recognised. Detection uses path space, so unusual
  non-uniform CTM scaling can change the Circle/Ellipse label.
* The Add image picker needs an image the device can decode (JPG/PNG/WebP on Android 8+);
  very large images are downscaled to 2400 px on the long side before embedding, and
  transparency is preserved only through lossless (non-JPEG) embedding.
* Text that the original font cannot encode is rejected with a message listing the missing
  characters; choose a substitute font or an imported font.
* Undo snapshots store the edited page's content stream and OCR words. Cross-page paste is
  undone on the page where the paste was applied.
* Rotated pages are supported by `PageTransform` for hit-testing, handles, OCR mapping and
  overlays; resizing semantics remain in unrotated PDF axes.

## Verification

* JVM unit tests (`./gradlew :app:testDebugUnitTest`): 139 tests, 0 failures. Suites cover
  snapping/resize/rotation geometry, text planning/slices, groups, content-stream edits,
  table rows (edit/duplicate/delete/insert above-below), image insertion (including
  incremental-save reload and undo/redo via page snapshot), placement math, circle/ellipse
  recognition, shape-row detection/duplicate/delete, security inspection, OCR/text analysis.
* `./gradlew :app:assembleDebug` builds `app/build/outputs/apk/debug/app-debug.apk`
  (`versionCode 19`, `versionName 0.6.4-preview`), containing `assets/tessdata/eng.traineddata`
  and the four Tesseract native ABIs.
* On-device gesture/SAF picker/image decode/render/OCR execution was not run here (no
  emulator/device available in this environment); everything was verified by compilation,
  JVM unit tests and APK inspection.
