package CHAURE.FreePdfTool.ui

import androidx.compose.ui.graphics.vector.ImageVector
import compose.icons.TablerIcons
import compose.icons.tablericons.FileExport
import compose.icons.tablericons.FileImport
import compose.icons.tablericons.LayoutGrid
import compose.icons.tablericons.Gauge
import compose.icons.tablericons.ShieldLock
import compose.icons.tablericons.Wand
import compose.icons.tablericons.Receipt
import compose.icons.tablericons.Share
import compose.icons.tablericons.FileText
import compose.icons.tablericons.Table
import compose.icons.tablericons.Presentation
import compose.icons.tablericons.Photo
import compose.icons.tablericons.FileCode
import compose.icons.tablericons.Book
import compose.icons.tablericons.Volume
import compose.icons.tablericons.World
import compose.icons.tablericons.Camera
import compose.icons.tablericons.Scan
import compose.icons.tablericons.Microphone
import compose.icons.tablericons.Files
import compose.icons.tablericons.Scissors
import compose.icons.tablericons.Rotate
import compose.icons.tablericons.Crop
import compose.icons.tablericons.Hash
import compose.icons.tablericons.Droplet
import compose.icons.tablericons.Typography
import compose.icons.tablericons.Pencil
import compose.icons.tablericons.Archive
import compose.icons.tablericons.Stack
import compose.icons.tablericons.Tool
import compose.icons.tablericons.Moon
import compose.icons.tablericons.Contrast
import compose.icons.tablericons.Palette
import compose.icons.tablericons.Lock
import compose.icons.tablericons.LockOpen
import compose.icons.tablericons.Eraser
import compose.icons.tablericons.ShieldCheck
import compose.icons.tablericons.Fingerprint
import compose.icons.tablericons.Eye
import compose.icons.tablericons.Messages
import compose.icons.tablericons.Scale
import compose.icons.tablericons.ShoppingCart
import compose.icons.tablericons.Wifi
import compose.icons.tablericons.Brush

// Declarative descriptions of every tool in the FreePdfTool "PDF Tools" hub.
// Most tools are rendered by the generic form runner from this spec; the
// `custom = true` ones have hand-built panels (Chat, Whiteboard, POS, …).

enum class FieldKind { TEXT, MULTILINE, PAGES, INT, DECIMAL, BOOL, CHOICE }

data class ChoiceOpt(val value: String, val label: String)

data class FieldSpec(
    val key: String,
    val label: String,
    val kind: FieldKind,
    val default: Any? = null,
    val choices: List<ChoiceOpt> = emptyList(),
    val placeholder: String = "",
    val help: String? = null,
)

data class InputSlot(
    val key: String,
    val label: String,
    val mime: List<String>,
    val multiple: Boolean = false,
    val optional: Boolean = false,
    val hint: String = "",
)

data class ToolSpec(
    val id: String,
    val title: String,
    val subtitle: String,
    val group: String,
    val icon: ImageVector,
    val badge: String? = null,
    val slots: List<InputSlot> = emptyList(),
    val fields: List<FieldSpec> = emptyList(),
    val actionLabel: String = "Convert",
    val note: String? = null,
    val custom: Boolean = false,
    val unavailable: Boolean = false,
)

object ToolsCatalog {

    const val G_FROM_PDF = "Convert from PDF"
    const val G_TO_PDF = "Convert to PDF"
    const val G_ORGANIZE = "Organize PDF"
    const val G_OPTIMIZE = "Optimize PDF"
    const val G_SECURE = "Secure & Private"
    const val G_AI = "AI Tools · On-device"
    const val G_BUSINESS = "Business"
    const val G_SHARE = "Scan & Share"

    val groups: List<Pair<String, String>> = listOf(
        G_FROM_PDF to "Word, Excel, PowerPoint, images, text, HTML, EPUB, audio",
        G_TO_PDF to "Office files, images, web pages, scans and OCR",
        G_ORGANIZE to "Merge, split, rotate, crop, watermarks and page numbers",
        G_OPTIMIZE to "Compress, flatten, repair and colour effects",
        G_SECURE to "Passwords, metadata, privacy scan and fingerprints",
        G_AI to "Summarize, chat and compare — extractive, fully offline",
        G_BUSINESS to "GST invoice generator and POS billing with receipts",
        G_SHARE to "Camera scanner, Wi-Fi sharing and live whiteboard",
    )

    private const val MIME_PDF = "application/pdf"
    private const val MIME_DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    private const val MIME_XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    private const val MIME_PPTX = "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    private const val MIME_EPUB = "application/epub+zip"

    private fun pdfSlot(label: String = "Choose a PDF", key: String = "file", optional: Boolean = false) =
        InputSlot(key, label, listOf(MIME_PDF), hint = "PDF")

    private fun pagesField(label: String = "Pages (optional)", help: String = "1-based, e.g. 1-3, 5, 8-10. Leave empty for all pages.") =
        FieldSpec("pages", label, FieldKind.PAGES, default = "", placeholder = "All pages (e.g. 1-3, 5)", help = help)

    private fun dpiField(def: String = "150") = FieldSpec(
        "dpi", "Resolution", FieldKind.CHOICE, default = def,
        choices = listOf(
            ChoiceOpt("72", "72 DPI · screen"),
            ChoiceOpt("110", "110 DPI · small"),
            ChoiceOpt("150", "150 DPI · balanced"),
            ChoiceOpt("200", "200 DPI · sharp"),
            ChoiceOpt("300", "300 DPI · print"),
        ),
    )

    private fun choice(key: String, label: String, def: String, vararg opts: Pair<String, String>) =
        FieldSpec(key, label, FieldKind.CHOICE, default = def, choices = opts.map { ChoiceOpt(it.first, it.second) })

    private fun pagesBool(def: Boolean = true) = FieldSpec("pageNumbers", "Add page numbers", FieldKind.BOOL, default = def)

    val all: List<ToolSpec> = listOf(
        /* ------------------------- Convert from PDF ------------------------- */
        ToolSpec(
            "pdf-word", "PDF to Word", "Editable .docx with headings, lists & tables", G_FROM_PDF, TablerIcons.FileText,
            slots = listOf(pdfSlot()), fields = listOf(pagesField()), actionLabel = "Create Word file",
            note = "Text, tables, lists and detected headings are rebuilt into a real .docx you can edit. Images and exact fonts / complex multi-column layouts are not carried over.",
        ),
        ToolSpec(
            "pdf-excel", "PDF to Excel", "Detected tables → .xlsx workbook", G_FROM_PDF, TablerIcons.Table,
            slots = listOf(pdfSlot()), fields = listOf(pagesField()), actionLabel = "Create Excel file",
            note = "Tables are detected from ruled lines or aligned columns. Pages without tables fall back to text rows so nothing is lost.",
        ),
        ToolSpec(
            "pdf-ppt", "PDF to PowerPoint", "Every page becomes a slide (.pptx)", G_FROM_PDF, TablerIcons.Presentation,
            badge = "Image slides", slots = listOf(pdfSlot()), fields = listOf(pagesField(), dpiField("150")), actionLabel = "Create PowerPoint",
            note = "Each page is placed on a 16:9-friendly slide as a high-quality picture. Text on slides is not editable — use PDF to Word for editable text.",
        ),
        ToolSpec(
            "pdf-jpg", "PDF to JPG", "Page images packed into a ZIP", G_FROM_PDF, TablerIcons.Photo,
            slots = listOf(pdfSlot()), fields = listOf(pagesField(), dpiField("150")), actionLabel = "Create JPG images",
            note = "Output is a ZIP with one JPG per selected page (page_001.jpg, …).",
        ),
        ToolSpec(
            "pdf-png", "PDF to PNG", "Lossless page images in a ZIP", G_FROM_PDF, TablerIcons.Photo,
            slots = listOf(pdfSlot()), fields = listOf(pagesField(), dpiField("150")), actionLabel = "Create PNG images",
            note = "Lossless but larger files. Great for charts and screenshots.",
        ),
        ToolSpec(
            "pdf-txt", "PDF to Text", "Plain text with page markers", G_FROM_PDF, TablerIcons.FileText,
            slots = listOf(pdfSlot()), fields = listOf(pagesField()), actionLabel = "Extract text",
            note = "Scanned (image-only) PDFs have no text layer — run OCR Searchable PDF first.",
        ),
        ToolSpec(
            "pdf-html", "PDF to HTML", "Clean, reflowable web page", G_FROM_PDF, TablerIcons.FileCode,
            slots = listOf(pdfSlot()), fields = listOf(pagesField()), actionLabel = "Create HTML page",
            note = "Produces a single self-contained HTML file with headings, paragraphs and tables. Images are not embedded.",
        ),
        ToolSpec(
            "pdf-epub", "PDF to EPUB", "E-reader book (.epub) for Kindle / Kobo", G_FROM_PDF, TablerIcons.Book,
            slots = listOf(pdfSlot()), fields = listOf(
                pagesField(),
                FieldSpec("title", "Book title (optional)", FieldKind.TEXT, default = "", placeholder = "Defaults to the file name"),
                FieldSpec("author", "Author (optional)", FieldKind.TEXT, default = "", placeholder = "Author"),
            ), actionLabel = "Create EPUB",
            note = "Each PDF page becomes a chapter; page breaks split sections. Reflowable EPUB 3 text, no fixed layout.",
        ),
        ToolSpec(
            "pdf-audio", "PDF to Audio", "Read aloud with the device's TTS voice → WAV", G_FROM_PDF, TablerIcons.Volume,
            badge = "Device TTS", slots = listOf(pdfSlot()), fields = listOf(pagesField()), actionLabel = "Generate audio",
            note = "Uses the text-to-speech engine installed on this device (set the voice under Android Settings → Accessibility → Text-to-speech). Up to ~45,000 characters per file; longer documents are truncated with a warning. Scanned PDFs need OCR first.",
        ),

        /* ------------------------- Convert to PDF ------------------------- */
        ToolSpec(
            "word-pdf", "Word to PDF", ".docx → clean, paginated PDF", G_TO_PDF, TablerIcons.FileText,
            slots = listOf(InputSlot("file", "Choose a Word file", listOf(MIME_DOCX, "application/octet-stream"), hint = "DOCX")),
            fields = listOf(pagesBool(true)), actionLabel = "Create PDF",
            note = "Supports .docx only (legacy .doc is not supported). Headings, bold/italic/underline, colours, lists, tables, hyperlinks and inline images are preserved with clean typography.",
        ),
        ToolSpec(
            "excel-pdf", "Excel to PDF", ".xlsx → printable PDF, one table per sheet", G_TO_PDF, TablerIcons.Table,
            slots = listOf(InputSlot("file", "Choose an Excel file", listOf(MIME_XLSX, "application/octet-stream"), hint = "XLSX")),
            fields = listOf(FieldSpec("landscape", "Landscape pages", FieldKind.BOOL, default = true), pagesBool(true)), actionLabel = "Create PDF",
            note = "Supports .xlsx only (legacy .xls is not supported). Cell values are laid out as clean tables; formulas are shown as their saved results and formatting is normalised.",
        ),
        ToolSpec(
            "ppt-pdf", "PowerPoint to PDF", ".pptx → PDF, one page per slide", G_TO_PDF, TablerIcons.Presentation,
            slots = listOf(InputSlot("file", "Choose a PowerPoint file", listOf(MIME_PPTX, "application/octet-stream"), hint = "PPTX")),
            fields = listOf(pagesBool(false)), actionLabel = "Create PDF",
            note = "Supports .pptx only (legacy .ppt is not supported). Slide titles, text boxes, bullets, tables and pictures are reflowed onto pages; slide design themes are not replicated.",
        ),
        ToolSpec(
            "epub-pdf", "EPUB to PDF", ".epub e-book → PDF", G_TO_PDF, TablerIcons.Book,
            slots = listOf(InputSlot("file", "Choose an EPUB file", listOf(MIME_EPUB, "application/octet-stream"), hint = "EPUB")),
            fields = listOf(pagesBool(true)), actionLabel = "Create PDF",
            note = "Chapters are rendered in spine order with their headings and pictures; publisher CSS is replaced with readable defaults.",
        ),
        ToolSpec(
            "html-pdf", "HTML / Website to PDF", "Paste HTML, pick a .html file or enter a URL", G_TO_PDF, TablerIcons.World,
            custom = true,
        ),
        ToolSpec(
            "text-pdf", "Text / Markdown to PDF", "Markdown, notes or .txt → PDF", G_TO_PDF, TablerIcons.FileText,
            slots = listOf(InputSlot("file", "Optional: choose a .txt / .md file", listOf("text/*", "application/octet-stream"), optional = true, hint = "TXT / MD")),
            fields = listOf(
                FieldSpec("text", "…or type / paste text here", FieldKind.MULTILINE, default = "", placeholder = "# Heading\n\nWrite **Markdown** or plain text…"),
                FieldSpec("title", "Document title (optional)", FieldKind.TEXT, default = "", placeholder = "Title shown at the top"),
                pagesBool(true),
            ), actionLabel = "Create PDF",
            note = "If a file is chosen it takes priority over the text box. Markdown headings, lists, tables, quotes, code blocks and links are rendered.",
        ),
        ToolSpec(
            "img-pdf", "Images to PDF", "JPG, PNG or WebP pictures → PDF", G_TO_PDF, TablerIcons.Photo,
            slots = listOf(InputSlot("file", "Choose images", listOf("image/*"), multiple = true, hint = "JPG / PNG / WebP")),
            fields = listOf(
                choice("pageSize", "Page size", "A4", "A4" to "A4 portrait (centered)", "FIT" to "Fit page to image"),
                FieldSpec("margin", "Margin in points (0–100)", FieldKind.DECIMAL, default = "0", placeholder = "0"),
            ), actionLabel = "Create PDF",
            note = "EXIF rotation is applied automatically. Other formats (HEIC, SVG, PDF pages) are not supported.",
        ),
        ToolSpec(
            "scan-pdf", "Scan Photo to PDF", "Camera → auto-crop, deskew & enhance", G_TO_PDF, TablerIcons.Camera,
            custom = true,
        ),
        ToolSpec(
            "ocr-pdf", "OCR — Searchable PDF", "Add invisible selectable text to scans", G_TO_PDF, TablerIcons.Scan,
            badge = "Tesseract offline", slots = listOf(pdfSlot()), fields = listOf(pagesField(), dpiField("200")), actionLabel = "Run OCR",
            note = "Renders each page, recognises text with Tesseract on-device and writes an invisible text layer over the original page (nothing is flattened). Works best on 200–300 DPI scans.",
        ),
        ToolSpec(
            "audio-pdf", "Audio to PDF (Speech to Text)", "Not available offline", G_TO_PDF, TablerIcons.Microphone,
            badge = "Not supported", custom = true, unavailable = true,
            note = "Speech recognition needs a large language model that is not bundled with FreePdfTool. See the tool screen for free alternatives.",
        ),

        /* ------------------------- Organize PDF ------------------------- */
        ToolSpec(
            "merge-pdf", "Merge PDF", "Combine PDFs — reorder before merging", G_ORGANIZE, TablerIcons.Files,
            custom = true,
        ),
        ToolSpec(
            "split-pdf", "Split / Extract PDF", "Extract pages, split ranges or every page", G_ORGANIZE, TablerIcons.Scissors,
            slots = listOf(pdfSlot()), fields = listOf(
                choice("mode", "Mode", "extract",
                    "extract" to "Extract pages → one PDF",
                    "each" to "Every page → separate PDFs (ZIP)",
                    "ranges" to "Each range → separate PDF (ZIP)"),
                FieldSpec("pages", "Pages / ranges", FieldKind.TEXT, default = "1-2", placeholder = "e.g. 1-3, 4-6, 7", help = "Extract: pages like 1-3, 5. Ranges: each comma-separated part (1-3, 4-6) becomes its own PDF. Every page: not needed."),
            ), actionLabel = "Split PDF",
            note = "Encrypted PDFs must be unlocked first. Output ZIPs contain page_001.pdf or named range files.",
        ),
        ToolSpec(
            "organize-pdf", "Organize Pages", "Reorder, rotate, duplicate or delete pages", G_ORGANIZE, TablerIcons.LayoutGrid,
            custom = true,
        ),
        ToolSpec(
            "rotate-pdf", "Rotate PDF", "Turn pages 90° / 180° / 270°", G_ORGANIZE, TablerIcons.Rotate,
            slots = listOf(pdfSlot()), fields = listOf(
                choice("degrees", "Rotate by", "90", "90" to "90° clockwise", "180" to "180°", "270" to "270° clockwise"),
                pagesField(),
            ), actionLabel = "Rotate pages",
        ),
        ToolSpec(
            "crop-pdf", "Crop / Resize PDF", "Trim margins and change page size", G_ORGANIZE, TablerIcons.Crop,
            slots = listOf(pdfSlot()), fields = listOf(
                FieldSpec("left", "Crop left (pt)", FieldKind.DECIMAL, default = "0"),
                FieldSpec("bottom", "Crop bottom (pt)", FieldKind.DECIMAL, default = "0"),
                FieldSpec("right", "Crop right (pt)", FieldKind.DECIMAL, default = "0"),
                FieldSpec("top", "Crop top (pt)", FieldKind.DECIMAL, default = "0"),
                FieldSpec("width", "New width (pt, optional)", FieldKind.DECIMAL, default = "", placeholder = "Keep original"),
                FieldSpec("height", "New height (pt, optional)", FieldKind.DECIMAL, default = "", placeholder = "Keep original"),
                FieldSpec("stretch", "Stretch to new size (instead of keeping proportions)", FieldKind.BOOL, default = false),
            ), actionLabel = "Crop & resize",
            note = "Crop values are PDF points (72 pt = 1 inch) removed from each edge. 1 cm ≈ 28.3 pt. Resizing scales content uniformly unless Stretch is on.",
        ),
        ToolSpec(
            "page-numbers", "Add Page Numbers", "Stamp page numbers anywhere on pages", G_ORGANIZE, TablerIcons.Hash,
            slots = listOf(pdfSlot()), fields = listOf(
                FieldSpec("format", "Format", FieldKind.TEXT, default = "{n} / {total}", placeholder = "{n} / {total}", help = "{n} = page number, {total} = total pages"),
                choice("slot", "Position", "BOTTOM_CENTER",
                    "BOTTOM_CENTER" to "Bottom center", "BOTTOM_RIGHT" to "Bottom right", "BOTTOM_LEFT" to "Bottom left",
                    "TOP_CENTER" to "Top center", "TOP_RIGHT" to "Top right", "TOP_LEFT" to "Top left"),
                FieldSpec("startAt", "Start numbering at", FieldKind.INT, default = "1"),
                FieldSpec("fontSize", "Font size (pt)", FieldKind.DECIMAL, default = "9"),
                pagesField("Pages to number (optional)"),
            ), actionLabel = "Add page numbers",
        ),
        ToolSpec(
            "watermark", "Add Watermark", "Text or image watermark on every page", G_ORGANIZE, TablerIcons.Droplet,
            slots = listOf(
                pdfSlot(),
                InputSlot("image", "Optional: watermark image (PNG with transparency works best)", listOf("image/*"), optional = true, hint = "PNG / JPG"),
            ), fields = listOf(
                FieldSpec("text", "Watermark text", FieldKind.TEXT, default = "CONFIDENTIAL", placeholder = "Leave empty to use the image only"),
                choice("layout", "Layout", "CENTER", "CENTER" to "Center", "TILED" to "Tiled", "CORNER" to "Bottom-right corner"),
                FieldSpec("opacity", "Opacity (0.03 – 1)", FieldKind.DECIMAL, default = "0.18"),
                FieldSpec("rotation", "Rotation (degrees)", FieldKind.DECIMAL, default = "-35"),
                FieldSpec("fontSize", "Font size (pt)", FieldKind.DECIMAL, default = "46"),
            ), actionLabel = "Add watermark",
            note = "If an image is chosen and the text is empty, the image is stamped as the watermark (35% of page width by default).",
        ),
        ToolSpec(
            "header-footer", "Header & Footer", "Running headers and footers on pages", G_ORGANIZE, TablerIcons.Typography,
            slots = listOf(pdfSlot()), fields = listOf(
                FieldSpec("header", "Header text", FieldKind.TEXT, default = "", placeholder = "e.g. {title}"),
                FieldSpec("footer", "Footer text", FieldKind.TEXT, default = "Page {page} of {total}", placeholder = "Page {page} of {total}"),
                FieldSpec("fontSize", "Font size (pt)", FieldKind.DECIMAL, default = "9"),
                FieldSpec("skipFirst", "Skip the first page (cover)", FieldKind.BOOL, default = false),
                pagesField(),
            ), actionLabel = "Add header & footer",
            note = "Placeholders: {page}, {total}, {date}, {title} (document title or file name), {name} (file name).",
        ),
        ToolSpec(
            "edit-text", "Edit PDF Text", "Change text, move, resize, recolor or delete objects", G_ORGANIZE, TablerIcons.Pencil,
            badge = "Direct Edit",
        ),

        /* ------------------------- Optimize PDF ------------------------- */
        ToolSpec(
            "compress-pdf", "Compress PDF", "Downsample images and recompress streams", G_OPTIMIZE, TablerIcons.Archive,
            slots = listOf(pdfSlot()), fields = listOf(
                choice("level", "Compression level", "MEDIUM",
                    "LIGHT" to "Light (good quality)", "MEDIUM" to "Medium (recommended)", "HEAVY" to "Heavy (smallest)"),
            ), actionLabel = "Compress PDF",
            note = "Pages are rendered, downsampled and recompressed as JPEG, then wrapped in a fresh PDF. Text becomes part of the image; digital signatures are not preserved.",
        ),
        ToolSpec(
            "flatten-pdf", "Flatten PDF", "Merge annotations, forms & layers into the page", G_OPTIMIZE, TablerIcons.Stack,
            slots = listOf(pdfSlot()), actionLabel = "Flatten PDF",
            note = "Form fields are flattened, annotations and comments are merged into page content and removed as separate objects, and optional-content layers are made visible. Good before sharing or archiving.",
        ),
        ToolSpec(
            "repair-pdf", "Repair PDF", "Recover damaged or unreadable files", G_OPTIMIZE, TablerIcons.Tool,
            slots = listOf(pdfSlot()), actionLabel = "Repair PDF",
            note = "Tries progressively more lenient recovery strategies: trailing garbage trimming, lenient parsing, xref rebuild and page-tree salvage. Severely corrupted pages may be lost.",
        ),
        ToolSpec(
            "invert-pdf", "Invert Colors", "Dark-mode PDF — white pages become dark", G_OPTIMIZE, TablerIcons.Moon,
            slots = listOf(pdfSlot()), actionLabel = "Invert colors",
            note = "Uses PDF blend modes so text stays vector and selectable. Colours are inverted, photos look like negatives.",
        ),
        ToolSpec(
            "grayscale-pdf", "Grayscale PDF", "Remove all colour from pages", G_OPTIMIZE, TablerIcons.Contrast,
            slots = listOf(pdfSlot()), actionLabel = "Convert to grayscale",
            note = "Uses the PDF Saturation blend mode; text stays vector and selectable.",
        ),
        ToolSpec(
            "sepia-pdf", "Sepia PDF", "Warm, eye-friendly paper tone", G_OPTIMIZE, TablerIcons.Palette,
            slots = listOf(pdfSlot()), actionLabel = "Apply sepia",
        ),

        /* ------------------------- Secure & Private ------------------------- */
        ToolSpec(
            "protect-pdf", "Password Protect", "AES-256 encryption with permissions", G_SECURE, TablerIcons.Lock,
            slots = listOf(pdfSlot()), fields = listOf(
                FieldSpec("user", "Open password (required to open)", FieldKind.TEXT, default = "", placeholder = "Password"),
                FieldSpec("owner", "Owner password (optional)", FieldKind.TEXT, default = "", placeholder = "Defaults to open password + -owner"),
                FieldSpec("allowPrint", "Allow printing", FieldKind.BOOL, default = true),
                FieldSpec("allowCopy", "Allow copying text", FieldKind.BOOL, default = true),
                FieldSpec("allowModify", "Allow editing content", FieldKind.BOOL, default = false),
                FieldSpec("allowAnnotate", "Allow comments & annotations", FieldKind.BOOL, default = false),
                FieldSpec("allowAssemble", "Allow page assembly", FieldKind.BOOL, default = false),
            ), actionLabel = "Protect PDF",
            note = "Saved with AES-256. There is no password recovery — remember the password you set.",
        ),
        ToolSpec(
            "unlock-pdf", "Unlock PDF", "Remove password and permission restrictions", G_SECURE, TablerIcons.LockOpen,
            slots = listOf(pdfSlot()), fields = listOf(
                FieldSpec("password", "Current open password (leave empty for owner-password-only files)", FieldKind.TEXT, default = "", placeholder = "Password if required to open"),
            ), actionLabel = "Unlock PDF",
            note = "You must know the password (if the file requires one to open). Only use this on documents you are allowed to modify.",
        ),
        ToolSpec(
            "clear-metadata", "Remove Metadata", "Erase author, title, producer, XMP & history", G_SECURE, TablerIcons.Eraser,
            slots = listOf(pdfSlot()), actionLabel = "Remove metadata",
            note = "Clears document info, XMP metadata streams, page labels and the modification history.",
        ),
        ToolSpec(
            "privacy-scan", "Privacy Scanner & Cleaner", "Audit hidden data and produce a clean copy", G_SECURE, TablerIcons.ShieldCheck,
            slots = listOf(pdfSlot()), fields = listOf(
                FieldSpec("strip", "Create a cleaned copy (metadata, scripts, embedded files, hidden layers removed)", FieldKind.BOOL, default = true),
            ), actionLabel = "Scan for privacy risks",
            note = "Checks metadata, JavaScript / auto-actions, embedded files, hidden optional layers, annotations, forms and external links. The cleaned copy keeps the visible page content.",
        ),
        ToolSpec(
            "fingerprint-add", "Add Fingerprint", "Embed a traceable recipient ID in the PDF", G_SECURE, TablerIcons.Fingerprint,
            slots = listOf(pdfSlot()), fields = listOf(
                FieldSpec("recipient", "Recipient / copy label", FieldKind.TEXT, default = "Confidential copy", placeholder = "e.g. Rahul Sharma — review copy"),
            ), actionLabel = "Embed fingerprint",
            note = "Stores a trace ID plus the recipient label in the document's custom metadata and hidden XMP. It travels with the file; cropping or screenshotting does not remove metadata but re-saving the pages may.",
        ),
        ToolSpec(
            "fingerprint-detect", "Detect Fingerprint", "Find who a fingerprinted PDF was issued to", G_SECURE, TablerIcons.Eye,
            slots = listOf(pdfSlot()), actionLabel = "Detect fingerprint",
        ),

        /* ------------------------- AI Tools (offline) ------------------------- */
        ToolSpec(
            "summarize", "Summarize PDF", "Quick, bullet or detailed summary — anywhere offline", G_AI, TablerIcons.Wand,
            badge = "Extractive", custom = true,
        ),
        ToolSpec(
            "chat-pdf", "Chat with PDF", "Ask questions and get answers quoted from the PDF", G_AI, TablerIcons.Messages,
            badge = "Extractive", custom = true,
        ),
        ToolSpec(
            "compare-pdf", "Compare PDFs", "See added, removed and changed text side by side", G_AI, TablerIcons.Scale,
            custom = true,
        ),

        /* ------------------------- Business ------------------------- */
        ToolSpec(
            "gst-invoice", "GST Invoice Generator", "CGST/SGST or IGST tax invoice PDF with HSN summary", G_BUSINESS, TablerIcons.Receipt,
            badge = "India GST", custom = true,
        ),
        ToolSpec(
            "pos-billing", "POS Billing", "Quick counter billing with catalog, cart & receipt PDF", G_BUSINESS, TablerIcons.ShoppingCart,
            custom = true,
        ),

        /* ------------------------- Scan & Share ------------------------- */
        ToolSpec(
            "p2p-share", "Share over Wi-Fi (P2P)", "Let nearby devices download files straight from this phone", G_SHARE, TablerIcons.Wifi,
            custom = true,
        ),
        ToolSpec(
            "whiteboard", "Collaborative Whiteboard", "Draw together in real time with devices on the same Wi-Fi", G_SHARE, TablerIcons.Brush,
            badge = "LAN live", custom = true,
        ),
    )

    private val byId = all.associateBy { it.id }
    fun find(id: String): ToolSpec? = byId[id]
    fun count(): Int = all.size
}
