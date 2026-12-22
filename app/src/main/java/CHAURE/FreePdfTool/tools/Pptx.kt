package CHAURE.FreePdfTool.tools

object PptxParser {

    fun parse(bytes: ByteArray): List<DocBlock> {
        val entries = ZipUtil.readMap(bytes)
        val presBytes = entries["ppt/presentation.xml"] ?: throw java.io.IOException("Not a valid .pptx file (ppt/presentation.xml missing)")
        val pres = Xml.parse(presBytes)
        val presRels = Ooxml.rels(entries, "ppt/presentation.xml")
        val slidePaths = ArrayList<String>()
        val sldIdLst = Xml.child(pres.documentElement, "sldIdLst")
        if (sldIdLst != null) {
            for (sid in Xml.children(sldIdLst, "sldId")) {
                val rid = Xml.attrNs(sid, "relationships", "id") ?: continue
                val target = presRels[rid] ?: continue
                slidePaths.add(Ooxml.resolve("ppt", target))
            }
        }
        if (slidePaths.isEmpty()) {
            entries.keys.filter { Regex("^ppt/slides/slide\\d+\\.xml$").matches(it) }
                .sortedBy { Regex("(\\d+)\\.xml$").find(it)?.groupValues?.get(1)?.toIntOrNull() ?: 0 }
                .forEach { slidePaths.add(it) }
        }
        if (slidePaths.isEmpty()) throw java.io.IOException("No slides found in this .pptx file")

        val blocks = ArrayList<DocBlock>()
        for ((slideIdx, path) in slidePaths.withIndex()) {
            val slideBytes = entries[path] ?: continue
            val slideDoc = runCatching { Xml.parse(slideBytes) }.getOrNull() ?: continue
            val rels = Ooxml.rels(entries, path)
            val baseDir = path.substringBeforeLast('/', "")
            if (slideIdx > 0 && blocks.isNotEmpty()) blocks.add(DocBlock.PageBreak)
            val slideBlocks = ArrayList<DocBlock>()
            val spTree = Xml.descendants(slideDoc.documentElement, "spTree").firstOrNull()
            if (spTree != null) {
                walkTree(spTree, entries, rels, baseDir, slideBlocks)
            }
            // Remove empty paragraphs-only slides.
            if (slideBlocks.isNotEmpty()) {
                blocks.addAll(slideBlocks)
            } else {
                blocks.add(DocBlock.Paragraph("(Slide ${slideIdx + 1} has no extractable text or images)"))
            }
        }
        return blocks
    }

    private fun walkTree(
        parent: org.w3c.dom.Element,
        entries: Map<String, ByteArray>,
        rels: Map<String, String>,
        baseDir: String,
        out: MutableList<DocBlock>,
    ) {
        for (c in Xml.children(parent)) {
            when (Xml.local(c)) {
                "grpSp" -> walkTree(c, entries, rels, baseDir, out)
                "sp" -> parseShape(c, out)
                "graphicFrame" -> parseGraphicFrame(c, out)
                "pic" -> parsePic(c, entries, rels, baseDir, out)
                "AlternateContent" -> {
                    // Use the Fallback branch to avoid duplicating content.
                    val fb = Xml.child(c, "Fallback")
                    if (fb != null) walkTree(fb, entries, rels, baseDir, out)
                }
            }
        }
    }

    private fun parseShape(sp: org.w3c.dom.Element, out: MutableList<DocBlock>) {
        val nv = Xml.child(sp, "nvSpPr")
        val ph = Xml.descendants(nv ?: sp, "ph").firstOrNull()
        val phType = ph?.let { Xml.attr(it, "type") }?.lowercase().orEmpty()
        val isTitle = phType == "title" || phType == "ctrtitle"
        val isBody = phType == "body" || phType == "subtitle" || phType == ""
        val txBody = Xml.child(sp, "txBody") ?: return
        val pendingList = ArrayList<List<Span>>()
        var listOrdered = false

        fun flushList() {
            if (pendingList.isNotEmpty()) {
                out.add(DocBlock.ListBlock(pendingList.toList(), ordered = listOrdered))
                pendingList.clear()
            }
        }

        for (p in Xml.children(txBody, "p")) {
            val pPr = Xml.child(p, "pPr")
            val hasBullet = pPr != null && (Xml.child(pPr, "buChar") != null || Xml.child(pPr, "buAutoNum") != null || Xml.child(pPr, "buBlip") != null)
            val ordered = pPr != null && Xml.child(pPr, "buAutoNum") != null
            val spans = ArrayList<Span>()
            var maxSize = 0f
            var link: String? = null
            for (child in Xml.children(p)) {
                when (Xml.local(child)) {
                    "r", "fld" -> {
                        val rPr = Xml.child(child, "rPr")
                        val sz = Xml.attr(rPr ?: child, "sz")?.toFloatOrNull()?.div(100f) ?: 0f
                        if (sz > maxSize) maxSize = sz
                        val bold = Xml.attr(rPr ?: child, "b") == "1" || Xml.attr(rPr ?: child, "b") == "true"
                        val italic = Xml.attr(rPr ?: child, "i") == "1"
                        val underline = Xml.attr(rPr ?: child, "u")?.let { it != "none" } ?: false
                        val text = Xml.child(child, "t")?.textContent ?: ""
                        if (text.isNotEmpty()) spans.add(Span(text, bold = bold, italic = italic, underline = underline, linkUrl = link))
                    }
                    "br" -> spans.add(Span("\n"))
                }
            }
            val text = spans.joinToString("") { it.text }.trim()
            if (text.isEmpty()) {
                if (!isBody) continue
                continue
            }
            if (hasBullet && !isTitle) {
                flushList()
                val cleaned = spans.map { it.copy(text = it.text.replace("\t", " ").trim()) }.filter { it.text.isNotEmpty() }
                pendingList.add(cleaned)
                listOrdered = ordered
                continue
            }
            flushList()
            when {
                isTitle && (phType == "ctrtitle" || slideTitleSeen(out) == false) -> {
                    if (phType == "ctrtitle" || maxSize >= 28f || maxSize == 0f) out.add(DocBlock.Heading(1, text))
                    else out.add(DocBlock.Heading(2, text))
                }
                isTitle -> out.add(DocBlock.Heading(2, text))
                maxSize >= 26f && spans.all { it.bold } -> out.add(DocBlock.Heading(2, text))
                maxSize >= 20f && spans.all { it.bold } -> out.add(DocBlock.Heading(3, text))
                else -> out.add(DocBlock.Paragraph(spans))
            }
        }
        flushList()
    }

    private fun slideTitleSeen(out: List<DocBlock>): Boolean = out.isNotEmpty()

    private fun parseGraphicFrame(gf: org.w3c.dom.Element, out: MutableList<DocBlock>) {
        val tbl = Xml.descendants(gf, "tbl").firstOrNull() ?: return
        val rows = ArrayList<List<FlowCell>>()
        for (tr in Xml.children(tbl, "tr")) {
            val cells = ArrayList<FlowCell>()
            for (tc in Xml.children(tr, "tc")) {
                val tx = Xml.child(tc, "txBody")
                val text = if (tx != null) Xml.children(tx, "p").joinToString("\n") { p ->
                    Xml.children(p).filter { Xml.local(it) == "r" || Xml.local(it) == "fld" }.joinToString("") { r -> Xml.child(r, "t")?.textContent ?: "" }
                }.trim() else ""
                cells.add(FlowCell(text))
            }
            if (cells.isNotEmpty()) rows.add(cells)
        }
        if (rows.isNotEmpty()) {
            val cols = rows.maxOf { it.size }
            var sawHeader = false
            val normalized = rows.mapIndexed { ri, row ->
                List(cols) { ci ->
                    val c = row.getOrElse(ci) { FlowCell("") }
                    if (ri == 0) c.copy(bold = true) else c
                }
            }
            out.add(DocBlock.TableBlock(normalized, headerRow = !sawHeader || true))
        }
    }

    private fun parsePic(
        pic: org.w3c.dom.Element,
        entries: Map<String, ByteArray>,
        rels: Map<String, String>,
        baseDir: String,
        out: MutableList<DocBlock>,
    ) {
        val blip = Xml.descendants(pic, "blip").firstOrNull() ?: return
        val embed = Xml.attrNs(blip, "relationships", "embed") ?: return
        val target = rels[embed] ?: return
        val path = Ooxml.resolve(baseDir, target)
        val data = entries[path.trimStart('/')] ?: return
        if (data.size < 32) return
        out.add(DocBlock.ImageBlock(data, source = target))
    }

    fun plainText(bytes: ByteArray): String = HtmlBlocks.blocksToPlainText(parse(bytes))
}

data class SlideImage(val jpeg: ByteArray, val widthPx: Int, val heightPx: Int)

// Builds a real .pptx with one full-bleed rendered page image per slide.
// (Text is not editable: pages are embedded as pictures.)
object PptxWriter {

    private const val EMU_PER_INCH = 914400L

    fun writeSlides(slides: List<SlideImage>, title: String = ""): ByteArray {
        require(slides.isNotEmpty()) { "Nothing to export" }
        val first = slides.first()
        val aspect = first.heightPx.toDouble() / first.widthPx.coerceAtLeast(1).toDouble()
        val cx = 10L * EMU_PER_INCH // 10 inch wide
        val cy = (cx * aspect).toLong().coerceIn(4L * EMU_PER_INCH, 22L * EMU_PER_INCH)

        val entries = ArrayList<Pair<String, ByteArray>>()
        val p = "http://schemas.openxmlformats.org/presentationml/2006/main"
        val a = "http://schemas.openxmlformats.org/drawingml/2006/main"
        val r = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        val relPkg = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

        val ct = StringBuilder()
        ct.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        ct.append("""<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""")
        ct.append("""<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Default Extension="jpeg" ContentType="image/jpeg"/><Default Extension="jpg" ContentType="image/jpeg"/><Default Extension="png" ContentType="image/png"/>""")
        ct.append("""<Override PartName="/ppt/presentation.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"/><Override PartName="/ppt/slideMasters/slideMaster1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml"/><Override PartName="/ppt/slideLayouts/slideLayout1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml"/><Override PartName="/ppt/theme/theme1.xml" ContentType="application/vnd.openxmlformats-officedocument.theme+xml"/><Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/><Override PartName="/docProps/app.xml" ContentType="application/vnd.openxmlformats-officedocument.extended-properties+xml"/>""")
        for (i in slides.indices) ct.append("""<Override PartName="/ppt/slides/slide${i + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slide+xml"/>""")
        ct.append("</Types>")

        entries.add("[Content_Types].xml" to ct.toString().toByteArray(Charsets.UTF_8))
        entries.add("_rels/.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="$relPkg/officeDocument" Target="ppt/presentation.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/><Relationship Id="rId3" Type="$relPkg/extended-properties" Target="docProps/app.xml"/></Relationships>""".toByteArray(Charsets.UTF_8))

        val now = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.format(java.util.Date())
        entries.add("docProps/core.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:dcterms="http://purl.org/dc/terms/" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"><dc:title>${Xml.esc(title)}</dc:title><dc:creator>FreePdfTool</dc:creator><dcterms:created xsi:type="dcterms:W3CDTF">$now</dcterms:created><dcterms:modified xsi:type="dcterms:W3CDTF">$now</dcterms:modified></cp:coreProperties>""".toByteArray(Charsets.UTF_8))
        entries.add("docProps/app.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/extended-properties"><Application>FreePdfTool</Application><Slides>${slides.size}</Slides><PresentationFormat>On-screen Show (10 x ${"%.2f".format(java.util.Locale.US, cy / EMU_PER_INCH.toDouble())} in)</PresentationFormat></Properties>""".toByteArray(Charsets.UTF_8))

        // presentation.xml
        val pres = StringBuilder()
        pres.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?><p:presentation xmlns:a="$a" xmlns:r="$r" xmlns:p="$p" saveSubsetFonts="1">""")
        pres.append("""<p:sldMasterIdLst><p:sldMasterId id="2147483648" r:id="rId1"/></p:sldMasterIdLst><p:sldIdLst>""")
        for (i in slides.indices) pres.append("""<p:sldId id="${256 + i}" r:id="rId${i + 2}"/>""")
        pres.append("""</p:sldIdLst><p:sldSz cx="$cx" cy="$cy"/><p:notesSz cx="6858000" cy="9144000"/></p:presentation>""")
        entries.add("ppt/presentation.xml" to pres.toString().toByteArray(Charsets.UTF_8))

        val presRels = StringBuilder()
        presRels.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="$relPkg/slideMaster" Target="slideMasters/slideMaster1.xml"/>""")
        for (i in slides.indices) presRels.append("""<Relationship Id="rId${i + 2}" Type="$relPkg/slide" Target="slides/slide${i + 1}.xml"/>""")
        presRels.append("</Relationships>")
        entries.add("ppt/_rels/presentation.xml.rels" to presRels.toString().toByteArray(Charsets.UTF_8))

        // master / layout / theme
        val emptyTree = """<p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>"""
        entries.add("ppt/slideMasters/slideMaster1.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><p:sldMaster xmlns:a="$a" xmlns:r="$r" xmlns:p="$p"><p:cSld><p:bg><p:bgRef idx="1001"><a:schemeClr val="bg1"/></p:bgRef></p:bg><p:spTree>$emptyTree</p:spTree></p:cSld><p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/><p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="rId1"/></p:sldLayoutIdLst><p:txStyles><p:titleStyle><a:lvl1pPr algn="l"><a:defRPr sz="4400" kern="1200"><a:solidFill><a:schemeClr val="tx1"/></a:solidFill><a:latin typeface="+mj-lt"/><a:ea typeface="+mj-ea"/><a:cs typeface="+mj-cs"/></a:defRPr></a:lvl1pPr></p:titleStyle><p:bodyStyle><a:lvl1pPr algn="l"><a:defRPr sz="1800" kern="1200"><a:solidFill><a:schemeClr val="tx1"/></a:solidFill><a:latin typeface="+mn-lt"/><a:ea typeface="+mn-ea"/><a:cs typeface="+mn-cs"/></a:defRPr></a:lvl1pPr></p:bodyStyle><p:otherStyle><a:defPPr><a:defRPr lang="en-US"/></a:defPPr></p:otherStyle></p:txStyles></p:sldMaster>""".toByteArray(Charsets.UTF_8))
        entries.add("ppt/slideMasters/_rels/slideMaster1.xml.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="$relPkg/slideLayout" Target="../slideLayouts/slideLayout1.xml"/><Relationship Id="rId2" Type="$relPkg/theme" Target="../theme/theme1.xml"/></Relationships>""".toByteArray(Charsets.UTF_8))
        entries.add("ppt/slideLayouts/slideLayout1.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><p:sldLayout xmlns:a="$a" xmlns:r="$r" xmlns:p="$p" type="blank" preserve="1"><p:cSld name="Blank"><p:spTree>$emptyTree</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>""".toByteArray(Charsets.UTF_8))
        entries.add("ppt/slideLayouts/_rels/slideLayout1.xml.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="$relPkg/slideMaster" Target="../slideMasters/slideMaster1.xml"/></Relationships>""".toByteArray(Charsets.UTF_8))
        entries.add("ppt/theme/theme1.xml" to themeXml(a, p).toByteArray(Charsets.UTF_8))

        for ((i, slide) in slides.withIndex()) {
            val n = i + 1
            val ext = Ooxml.imageExt(slide.jpeg).let { if (it == "png") "png" else "jpeg" }
            val mediaName = "image$n.$ext"
            entries.add("ppt/media/$mediaName" to slide.jpeg)
            val slideXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><p:sld xmlns:a="$a" xmlns:r="$r" xmlns:p="$p"><p:cSld><p:spTree>$emptyTree<p:pic><p:nvPicPr><p:cNvPr id="2" name="Page $n"/><p:cNvPicPr><a:picLocks noChangeAspect="1"/></p:cNvPicPr><p:nvPr/></p:nvPicPr><p:blipFill><a:blip r:embed="rId2"/><a:stretch><a:fillRect/></a:stretch></p:blipFill><p:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="$cx" cy="$cy"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></p:spPr></p:pic></p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>"""
            entries.add("ppt/slides/slide$n.xml" to slideXml.toByteArray(Charsets.UTF_8))
            entries.add("ppt/slides/_rels/slide$n.xml.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="$relPkg/slideLayout" Target="../slideLayouts/slideLayout1.xml"/><Relationship Id="rId2" Type="$relPkg/image" Target="../media/$mediaName"/></Relationships>""".toByteArray(Charsets.UTF_8))
        }
        return ZipUtil.write(entries)
    }

    private fun themeXml(a: String, p: String): String = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<a:theme xmlns:a="$a" name="Office Theme"><a:themeElements><a:clrScheme name="Office"><a:dk1><a:sysClr val="windowText" lastClr="000000"/></a:dk1><a:lt1><a:sysClr val="window" lastClr="FFFFFF"/></a:lt1><a:dk2><a:srgbClr val="44546A"/></a:dk2><a:lt2><a:srgbClr val="E7E6E6"/></a:lt2><a:accent1><a:srgbClr val="4472C4"/></a:accent1><a:accent2><a:srgbClr val="ED7D31"/></a:accent2><a:accent3><a:srgbClr val="A5A5A5"/></a:accent3><a:accent4><a:srgbClr val="FFC000"/></a:accent4><a:accent5><a:srgbClr val="5B9BD5"/></a:accent5><a:accent6><a:srgbClr val="70AD47"/></a:accent6><a:hlink><a:srgbClr val="0563C1"/></a:hlink><a:folHlink><a:srgbClr val="954F72"/></a:folHlink></a:clrScheme><a:fontScheme name="Office"><a:majorFont><a:latin typeface="Calibri Light"/><a:ea typeface=""/><a:cs typeface=""/></a:majorFont><a:minorFont><a:latin typeface="Calibri"/><a:ea typeface=""/><a:cs typeface=""/></a:minorFont></a:fontScheme><a:fmtScheme name="Office"><a:fillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:gradFill rotWithShape="1"><a:gsLst><a:gs pos="0"><a:schemeClr val="phClr"><a:tint val="50000"/><a:satMod val="300000"/></a:schemeClr></a:gs><a:gs pos="35000"><a:schemeClr val="phClr"><a:tint val="37000"/><a:satMod val="300000"/></a:schemeClr></a:gs><a:gs pos="100000"><a:schemeClr val="phClr"><a:tint val="15000"/><a:satMod val="350000"/></a:schemeClr></a:gs></a:gsLst><a:lin ang="16200000" scaled="1"/></a:gradFill><a:gradFill rotWithShape="1"><a:gsLst><a:gs pos="0"><a:schemeClr val="phClr"><a:shade val="51000"/><a:satMod val="130000"/></a:schemeClr></a:gs><a:gs pos="80000"><a:schemeClr val="phClr"><a:shade val="93000"/><a:satMod val="130000"/></a:schemeClr></a:gs><a:gs pos="100000"><a:schemeClr val="phClr"><a:shade val="94000"/><a:satMod val="135000"/></a:schemeClr></a:gs></a:gsLst><a:lin ang="16200000" scaled="0"/></a:gradFill></a:fillStyleLst><a:lnStyleLst><a:ln w="6350" cap="flat" cmpd="sng" algn="ctr"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:prstDash val="solid"/></a:ln><a:ln w="12700" cap="flat" cmpd="sng" algn="ctr"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:prstDash val="solid"/></a:ln><a:ln w="19050" cap="flat" cmpd="sng" algn="ctr"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:prstDash val="solid"/></a:ln></a:lnStyleLst><a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst><a:bgFillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:gradFill rotWithShape="1"><a:gsLst><a:gs pos="0"><a:schemeClr val="phClr"><a:tint val="40000"/><a:satMod val="350000"/></a:schemeClr></a:gs><a:gs pos="40000"><a:schemeClr val="phClr"><a:tint val="45000"/><a:shade val="99000"/><a:satMod val="350000"/></a:schemeClr></a:gs><a:gs pos="100000"><a:schemeClr val="phClr"><a:shade val="20000"/><a:satMod val="255000"/></a:schemeClr></a:gs></a:gsLst><a:path path="circle"><a:fillToRect l="50000" t="-80000" r="50000" b="180000"/></a:path></a:gradFill><a:gradFill rotWithShape="1"><a:gsLst><a:gs pos="0"><a:schemeClr val="phClr"><a:tint val="80000"/><a:satMod val="300000"/></a:schemeClr></a:gs><a:gs pos="100000"><a:schemeClr val="phClr"><a:shade val="30000"/><a:satMod val="200000"/></a:schemeClr></a:gs></a:gsLst><a:path path="circle"><a:fillToRect l="50000" t="50000" r="50000" b="50000"/></a:path></a:gradFill></a:bgFillStyleLst></a:fmtScheme></a:themeElements><a:objectDefaults/><a:extraClrSchemeLst/></a:theme>"""
}
