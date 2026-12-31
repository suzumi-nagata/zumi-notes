package com.zumi.notes.pdf

import android.content.Context
import android.net.Uri
import android.util.Log
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import com.zumi.notes.model.AnnotationType
import com.zumi.notes.model.Geometry
import com.zumi.notes.model.NoteAnnotation
import com.zumi.notes.model.NoteMetrics
import com.zumi.notes.model.NoteMode
import com.zumi.notes.model.PageInfo
import com.zumi.notes.model.CornellLayout
import com.zumi.notes.model.PaperTemplate
import com.zumi.notes.model.PdfTextChar
import com.zumi.notes.model.PdfTextLine
import com.zumi.notes.model.Pt
import java.io.ByteArrayOutputStream
import java.io.StringWriter
import java.util.Calendar
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class LoadedNote(
    val mode: NoteMode,
    val template: PaperTemplate,
    val metrics: NoteMetrics,
    val annotations: List<NoteAnnotation>,
    val textLines: List<PdfTextLine> = emptyList(),
)

data class SaveRequest(
    val mode: NoteMode,
    val template: PaperTemplate,
    val metrics: NoteMetrics,
    val annotations: List<NoteAnnotation>,
    /** Number of pages to persist for endless notes; trailing pages beyond this are trimmed. */
    val pageCount: Int = metrics.pages.size,
)

data class SaveResult(val bytes: ByteArray, val pageCount: Int)

object PdfStore {
    private const val TAG = "PdfStore"

    val A4_WIDTH: Float = PDRectangle.A4.width
    val A4_HEIGHT: Float = PDRectangle.A4.height
    const val PAGE_GAP = 18f

    private val ZUMI_MODE = COSName.getPDFName("ZumiMode")
    private val ZUMI_TEMPLATE = COSName.getPDFName("ZumiTemplate")
    private val ZUMI_SID = COSName.getPDFName("ZumiSID")
    private val EXT_G_STATE = COSName.getPDFName("ExtGState")
    private val GS0 = COSName.getPDFName("GS0")
    private val CA_LC = COSName.getPDFName("ca")

    private val SUPPORTED = setOf("Ink", "Highlight", "Underline", "StrikeOut", "Squiggly")

    fun init(context: Context) {
        if (!PDFBoxResourceLoader.isReady()) {
            PDFBoxResourceLoader.init(context.applicationContext)
        }
    }

    fun metricsForPages(mode: NoteMode, sizes: List<Pair<Float, Float>>): NoteMetrics {
        val gap = if (mode == NoteMode.ENDLESS) 0f else PAGE_GAP
        var top = 0f
        var maxW = 0f
        val pages = ArrayList<PageInfo>(sizes.size)
        for ((i, size) in sizes.withIndex()) {
            val (w, h) = size
            pages.add(PageInfo(i, 0f, top, w, h))
            top += h + gap
            if (w > maxW) maxW = w
        }
        val contentHeight = if (pages.isEmpty()) 0f else pages.last().bottom
        return NoteMetrics(mode, pages, maxW, contentHeight)
    }

    fun a4EndlessMetrics(pageCount: Int): NoteMetrics =
        metricsForPages(NoteMode.ENDLESS, List(pageCount.coerceAtLeast(1)) { A4_WIDTH to A4_HEIGHT })

    fun extendEndlessMetrics(metrics: NoteMetrics, newPageCount: Int): NoteMetrics {
        val count = newPageCount.coerceAtLeast(metrics.pages.size)
        if (count == metrics.pages.size) return metrics
        val sizes = ArrayList<Pair<Float, Float>>(count)
        for (i in 0 until count) {
            val existing = metrics.pages.getOrNull(i)
            sizes.add(if (existing != null) existing.width to existing.height else A4_WIDTH to A4_HEIGHT)
        }
        return metricsForPages(NoteMode.ENDLESS, sizes)
    }

    // ---------------------------------------------------------------- I/O

    private fun readBytes(context: Context, uri: Uri): ByteArray {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Could not open $uri")
        return input.use { it.readBytes() }
    }

    private fun writeBytes(context: Context, uri: Uri, bytes: ByteArray) {
        val output = context.contentResolver.openOutputStream(uri, "wt")
            ?: throw IllegalStateException("Could not write $uri")
        output.use { it.write(bytes) }
    }

    // ---------------------------------------------------------------- create

    fun createEndlessNote(context: Context, uri: Uri, template: PaperTemplate): ByteArray {
        val doc = PDDocument()
        try {
            addBackgroundPage(doc, template, 0)
            val catalog = doc.documentCatalog.cosObject
            catalog.setString(ZUMI_MODE, "endless")
            catalog.setString(ZUMI_TEMPLATE, template.id)
            doc.documentInformation.creator = "Zumi Notes"
            doc.documentInformation.producer = "Zumi Notes"
            val out = ByteArrayOutputStream()
            doc.save(out)
            val bytes = out.toByteArray()
            writeBytes(context, uri, bytes)
            return bytes
        } finally {
            doc.close()
        }
    }

    // ---------------------------------------------------------------- load

    fun load(context: Context, uri: Uri): LoadedNote = loadFromBytes(readBytes(context, uri))

    fun loadFromBytes(bytes: ByteArray): LoadedNote =
        PDDocument.load(bytes).use { doc -> loadFromDocument(doc) }

    private fun loadFromDocument(doc: PDDocument): LoadedNote {
        val catalog = doc.documentCatalog.cosObject
        val mode = if (catalog.getString(ZUMI_MODE) == "endless") NoteMode.ENDLESS else NoteMode.PAGED
        val template = PaperTemplate.fromId(catalog.getString(ZUMI_TEMPLATE))

        val sizes = ArrayList<Pair<Float, Float>>(doc.numberOfPages)
        for (i in 0 until doc.numberOfPages) {
            val box = doc.getPage(i).mediaBox
            sizes.add(box.width to box.height)
        }
        val metrics = metricsForPages(mode, sizes)
        val annotations = parseAnnotations(doc, metrics)
        val textLines = extractText(doc, metrics)
        return LoadedNote(mode, template, metrics, annotations, textLines)
    }

    /**
     * Extracts character boxes for selectable text in the editor. Coordinates are converted to
     * global note space (top-left origin). Pages with /Rotate are skipped because their text
     * positions are not mapped by the current annotation model.
     */
    private fun extractText(doc: PDDocument, metrics: NoteMetrics): List<PdfTextLine> {
        return try {
            val collected = ArrayList<PdfTextLine>()
            val currentChars = ArrayList<PdfTextChar>()
            var curPage = -1
            var curBaseline = 0f
            var curHeight = 0f
            var curTop = Float.MAX_VALUE
            var curBottom = -Float.MAX_VALUE
            var pageRotated = false
            var pageIdx = 0

            fun flushLine() {
                if (currentChars.isEmpty()) return
                collected.add(
                    PdfTextLine(
                        pageIndex = curPage,
                        baseline = curBaseline,
                        height = curHeight,
                        top = curTop,
                        bottom = curBottom,
                        chars = ArrayList(currentChars),
                    )
                )
                currentChars.clear()
            }

            val stripper = object : PDFTextStripper() {
                override fun startPage(page: PDPage) {
                    flushLine()
                    pageIdx = currentPageNo - 1
                    pageRotated = page.rotation != 0
                    super.startPage(page)
                }

                override fun endPage(page: PDPage) {
                    flushLine()
                    super.endPage(page)
                }

                override fun writeString(text: String, textPositions: List<TextPosition>) {
                    if (pageRotated) return
                    val pageInfo = metrics.pages.getOrNull(pageIdx) ?: return
                    for (tp in textPositions) {
                        val unicode = tp.unicode
                        if (unicode.isNullOrBlank()) continue
                        if (kotlin.math.abs(tp.dir) > 0.01f) continue
                        val h = tp.heightDir
                        val w = tp.widthDirAdj
                        if (h <= 0.5f || w <= 0.1f) continue
                        val baselineLocal = tp.yDirAdj
                        val left = pageInfo.left + tp.xDirAdj
                        val top = pageInfo.top + baselineLocal - h * 0.85f
                        val right = left + w
                        val bottom = pageInfo.top + baselineLocal + h * 0.15f
                        val baseline = pageInfo.top + baselineLocal
                        val sameLine = currentChars.isNotEmpty() &&
                            curPage == pageIdx &&
                            kotlin.math.abs(baseline - curBaseline) <= max(curHeight, h) * 0.55f
                        if (!sameLine) {
                            flushLine()
                            curPage = pageIdx
                            curBaseline = baseline
                            curHeight = h
                            curTop = top
                            curBottom = bottom
                        } else {
                            curHeight = max(curHeight, h)
                            curTop = min(curTop, top)
                            curBottom = max(curBottom, bottom)
                        }
                        currentChars.add(PdfTextChar(unicode, left, top, right, bottom))
                    }
                }

                override fun writeString(text: String) {
                    // Word-level callback above carries the glyph positions we need.
                }
            }
            stripper.sortByPosition = true
            stripper.startPage = 1
            stripper.endPage = doc.numberOfPages
            stripper.writeText(doc, StringWriter())
            flushLine()
            collected
        } catch (e: Exception) {
            Log.w(TAG, "Could not extract PDF text layer", e)
            emptyList()
        }
    }

    private fun parseAnnotations(doc: PDDocument, metrics: NoteMetrics): List<NoteAnnotation> {
        val result = ArrayList<NoteAnnotation>()
        val ids = AtomicLong(1L)
        for (i in 0 until doc.numberOfPages) {
            val pageInfo = metrics.pages.getOrNull(i) ?: continue
            val page = doc.getPage(i)
            val annots = try {
                page.annotations
            } catch (e: Exception) {
                Log.w(TAG, "Could not read annotations on page $i", e)
                continue
            }
            for (ann in annots) {
                try {
                    val dict = ann.cosObject
                    val subtype = dict.getNameAsString(COSName.SUBTYPE) ?: continue
                    if (subtype !in SUPPORTED) continue
                    when (subtype) {
                        "Ink" -> parseInk(ann, dict, pageInfo, ids)?.let { result.add(it) }
                        "Highlight" -> parseHighlight(dict, pageInfo, ids)?.let { result.add(it) }
                        "Underline", "StrikeOut", "Squiggly" -> parseMarkup(dict, subtype, pageInfo, ids)?.let { result.add(it) }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Skipping unreadable annotation on page $i", e)
                }
            }
        }
        return coalesceHighlights(result)
    }

    /**
     * Re-joins Highlight annotations that share a logical id (ZumiSID). This repairs documents
     * written by early builds that emitted one Highlight annotation per quad, and keeps a
     * multi-quad highlight as a single editable stroke.
     */
    private fun coalesceHighlights(list: List<NoteAnnotation>): List<NoteAnnotation> {
        val groups = LinkedHashMap<String, MutableList<NoteAnnotation>>()
        for (a in list) {
            if (a.type == AnnotationType.HIGHLIGHT) groups.getOrPut(a.sid) { ArrayList() }.add(a)
        }
        if (groups.values.none { it.size > 1 }) return list
        val mergedByFirstId = HashMap<Long, NoteAnnotation>()
        val dropIds = HashSet<Long>()
        for ((sid, group) in groups) {
            if (group.size <= 1) continue
            val paths = ArrayList<List<Pt>>()
            var current: ArrayList<Pt>? = null
            var widthSum = 0f
            var widthCount = 0
            for (ann in group) {
                widthSum += ann.width * ann.paths.size
                widthCount += ann.paths.size
                for (path in ann.paths) {
                    if (path.isEmpty()) continue
                    val run = current
                    if (run != null && hypot(run.last().x - path.first().x, run.last().y - path.first().y) < 0.35f) {
                        for (k in 1 until path.size) run.add(path[k])
                    } else {
                        run?.let { if (it.size >= 2) paths.add(it) }
                        current = ArrayList(path)
                    }
                }
            }
            current?.let { if (it.size >= 2) paths.add(it) }
            if (paths.isEmpty()) continue
            val first = group.first()
            mergedByFirstId[first.id] = first.copy(
                paths = paths,
                width = if (widthCount > 0) widthSum / widthCount else first.width,
            )
            for (k in 1 until group.size) dropIds.add(group[k].id)
        }
        if (mergedByFirstId.isEmpty()) return list
        return list.mapNotNull { a ->
            if (a.id in dropIds) null else mergedByFirstId[a.id] ?: a
        }
    }

    private fun polylineLength(path: List<Pt>): Float {
        var len = 0f
        for (i in 1 until path.size) {
            len += hypot(path[i].x - path[i - 1].x, path[i].y - path[i - 1].y)
        }
        return len
    }

    private fun toGlobal(page: PageInfo, x: Float, yPdf: Float): Pt =
        Pt(page.left + x, page.top + page.height - yPdf)

    private fun toPdf(page: PageInfo, p: Pt): Pt =
        Pt(p.x - page.left, page.height - (p.y - page.top))

    private fun parseInk(ann: PDAnnotation, dict: COSDictionary, page: PageInfo, ids: AtomicLong): NoteAnnotation? {
        val inkList: Array<FloatArray> = (ann as? PDAnnotationMarkup)?.inkList ?: run {
            val arr = dict.getCOSArray(COSName.INKLIST) ?: return null
            emptyArray()
        }
        val paths = ArrayList<List<Pt>>()
        for (flat in inkList) {
            if (flat.size < 2) continue
            val pts = ArrayList<Pt>(flat.size / 2)
            var i = 0
            while (i + 1 < flat.size) {
                pts.add(toGlobal(page, flat[i], flat[i + 1]))
                i += 2
            }
            if (pts.isNotEmpty()) paths.add(pts)
        }
        // A malformed InkList accessed via raw array (rare) — try again through the COS array.
        if (paths.isEmpty() && dict.getCOSArray(COSName.INKLIST) != null) {
            val arr = dict.getCOSArray(COSName.INKLIST)!!
            for (k in 0 until arr.size()) {
                val pathArr = arr.getObject(k) as? COSArray ?: continue
                val flat = pathArr.toFloatArray()
                if (flat.size < 2) continue
                val pts = ArrayList<Pt>(flat.size / 2)
                var i = 0
                while (i + 1 < flat.size) {
                    pts.add(toGlobal(page, flat[i], flat[i + 1]))
                    i += 2
                }
                if (pts.isNotEmpty()) paths.add(pts)
            }
        }
        if (paths.isEmpty()) return null
        val color = readColor(dict, 0x1F2430)
        val opacity = dict.getFloat(COSName.CA, 1f).coerceIn(0f, 1f)
        val width = readWidth(dict, 2f)
        val sid = readSid(dict) ?: Geometry.newSid()
        return NoteAnnotation(ids.getAndIncrement(), sid, AnnotationType.PEN, color, opacity, width, paths)
    }

    private fun parseHighlight(dict: COSDictionary, page: PageInfo, ids: AtomicLong): NoteAnnotation? {
        val quads = readQuads(dict) ?: return null
        if (quads.isEmpty()) return null
        val paths = ArrayList<List<Pt>>()
        var current: ArrayList<Pt>? = null
        var totalWidth = 0f
        var count = 0
        for (q in quads) {
            val ul = toGlobal(page, q[0], q[1])
            val ur = toGlobal(page, q[2], q[3])
            val ll = toGlobal(page, q[4], q[5])
            val lr = toGlobal(page, q[6], q[7])
            val a = Pt((ul.x + ll.x) / 2f, (ul.y + ll.y) / 2f)
            val b = Pt((ur.x + lr.x) / 2f, (ur.y + lr.y) / 2f)
            val w = hypot(ul.x - ll.x, ul.y - ll.y)
            if (w > 0.05f) {
                val run = current
                if (run != null && hypot(run.last().x - a.x, run.last().y - a.y) < 0.35f) {
                    run.add(b)
                } else {
                    run?.let { if (it.size >= 2) paths.add(it) }
                    current = arrayListOf(a, b)
                }
                totalWidth += w
                count++
            }
        }
        current?.let { if (it.size >= 2) paths.add(it) }
        if (paths.isEmpty()) return null
        val color = readColor(dict, 0xF7D64A)
        val defaultOpacity = if (dict.containsKey(COSName.CA)) 1f else Geometry.HIGHLIGHT_OPACITY
        val opacity = dict.getFloat(COSName.CA, defaultOpacity).coerceIn(0f, 1f)
        val sid = readSid(dict) ?: Geometry.newSid()
        return NoteAnnotation(
            ids.getAndIncrement(), sid, AnnotationType.HIGHLIGHT, color, opacity,
            totalWidth / count, paths,
        )
    }

    private fun parseMarkup(dict: COSDictionary, subtype: String, page: PageInfo, ids: AtomicLong): NoteAnnotation? {
        val quads = readQuads(dict) ?: return null
        if (quads.isEmpty()) return null
        val type = when (subtype) {
            "Underline" -> AnnotationType.UNDERLINE
            "StrikeOut" -> AnnotationType.STRIKEOUT
            else -> AnnotationType.SQUIGGLY
        }
        val paths = ArrayList<List<Pt>>()
        var height = 0f
        for (q in quads) {
            val ul = toGlobal(page, q[0], q[1])
            val ur = toGlobal(page, q[2], q[3])
            val ll = toGlobal(page, q[4], q[5])
            val lr = toGlobal(page, q[6], q[7])
            val (path, h) = Geometry.markupFromQuad(ul, ur, ll, lr, type)
            if (h > 0.05f) {
                paths.add(path)
                if (h > height) height = h
            }
        }
        if (paths.isEmpty() || height <= 0.05f) return null
        val color = readColor(dict, 0x1F2430)
        val opacity = dict.getFloat(COSName.CA, 1f).coerceIn(0f, 1f)
        val width = readWidth(dict, 1.6f).coerceAtLeast(0.5f)
        val sid = readSid(dict) ?: Geometry.newSid()
        return NoteAnnotation(ids.getAndIncrement(), sid, type, color, opacity, width, paths, height)
    }

    private fun readQuads(dict: COSDictionary): List<FloatArray>? {
        val arr = dict.getDictionaryObject(COSName.QUADPOINTS) as? COSArray ?: return null
        val flat = arr.toFloatArray()
        val out = ArrayList<FloatArray>(flat.size / 8)
        var i = 0
        while (i + 7 < flat.size) {
            out.add(floatArrayOf(flat[i], flat[i + 1], flat[i + 2], flat[i + 3], flat[i + 4], flat[i + 5], flat[i + 6], flat[i + 7]))
            i += 8
        }
        return out
    }

    private fun readSid(dict: COSDictionary): String? =
        dict.getString(ZUMI_SID)?.takeIf { it.isNotBlank() }

    private fun readColor(dict: COSDictionary, default: Int): Int {
        val arr = dict.getDictionaryObject(COSName.C) as? COSArray ?: return default
        val c = FloatArray(arr.size()) { i -> (arr.getObject(i) as? COSNumber)?.floatValue() ?: 0f }
        fun clamp(v: Float) = v.coerceIn(0f, 1f)
        val rgb = when (c.size) {
            1 -> floatArrayOf(clamp(c[0]), clamp(c[0]), clamp(c[0]))
            3 -> floatArrayOf(clamp(c[0]), clamp(c[1]), clamp(c[2]))
            4 -> {
                val k = clamp(c[3])
                floatArrayOf(clamp((1f - c[0]) * (1f - k)), clamp((1f - c[1]) * (1f - k)), clamp((1f - c[2]) * (1f - k)))
            }
            else -> return default
        }
        return (Math.round(rgb[0] * 255f) shl 16) or (Math.round(rgb[1] * 255f) shl 8) or Math.round(rgb[2] * 255f)
    }

    private fun readWidth(dict: COSDictionary, default: Float): Float {
        val bs = dict.getDictionaryObject(COSName.BS) as? COSDictionary
        val w = bs?.getFloat(COSName.W, -1f) ?: -1f
        if (w > 0f) return w
        val border = dict.getDictionaryObject(COSName.BORDER) as? COSArray
        if (border != null) {
            val arr = border.toFloatArray()
            if (arr.size >= 3 && arr[2] > 0f) return arr[2]
        }
        return default
    }

    // ---------------------------------------------------------------- save

    fun save(context: Context, uri: Uri, request: SaveRequest): SaveResult {
        val original = readBytes(context, uri)
        val doc = PDDocument.load(original)
        try {
            val catalog = doc.documentCatalog.cosObject
            if (request.mode == NoteMode.ENDLESS) {
                catalog.setString(ZUMI_MODE, "endless")
                catalog.setString(ZUMI_TEMPLATE, request.template.id)
                val targetPages = request.pageCount.coerceIn(1, request.metrics.pages.size.coerceAtLeast(1))
                while (doc.numberOfPages < targetPages) {
                    addBackgroundPage(doc, request.template, doc.numberOfPages)
                }
                // Unused trailing pages are provisional in the editor; don't leave them in the
                // PDF. Keep a trailing page if another app left an annotation we cannot parse.
                while (doc.numberOfPages > targetPages) {
                    val lastIdx = doc.numberOfPages - 1
                    val trailing = doc.getPage(lastIdx)
                    val hasUnsupported = try {
                        trailing.annotations.any { it.cosObject.getNameAsString(COSName.SUBTYPE) !in SUPPORTED }
                    } catch (_: Exception) {
                        false
                    }
                    if (hasUnsupported) break
                    doc.removePage(lastIdx)
                }
            }

            for (i in 0 until doc.numberOfPages) {
                val page = doc.getPage(i)
                val pageInfo = request.metrics.pages.getOrNull(i)
                val existing = try {
                    page.annotations
                } catch (e: Exception) {
                    emptyList()
                }
                val kept = existing.filter { ann ->
                    val subtype = try {
                        ann.cosObject.getNameAsString(COSName.SUBTYPE)
                    } catch (e: Exception) {
                        null
                    }
                    subtype !in SUPPORTED
                }
                val created = if (pageInfo != null) buildPageAnnotations(doc, page, pageInfo, request.annotations) else emptyList()
                page.annotations = kept + created
            }

            val out = ByteArrayOutputStream()
            doc.save(out)
            val bytes = out.toByteArray()
            writeBytes(context, uri, bytes)
            return SaveResult(bytes, doc.numberOfPages)
        } finally {
            doc.close()
        }
    }

    private fun buildPageAnnotations(
        doc: PDDocument,
        page: PDPage,
        pageInfo: PageInfo,
        annotations: List<NoteAnnotation>,
    ): List<PDAnnotation> {
        val out = ArrayList<PDAnnotation>()
        val l = pageInfo.left
        val t = pageInfo.top
        val r = pageInfo.right
        val b = pageInfo.bottom

        for (ann in annotations) {
            when (ann.type) {
                AnnotationType.PEN -> {
                    for (path in ann.paths) {
                        val origLen = polylineLength(path)
                        val runs = Geometry.clipPolylineToRect(path, l, t, r, b)
                        for (run in runs) {
                            // Ignore hair-thin slivers created when a segment that already lives on
                            // the neighbouring page pokes a fraction of a point across the seam.
                            if (origLen > 0.5f && polylineLength(run) < 0.5f) continue
                            val local = run.map { toPdf(pageInfo, it) }
                            if (local.isEmpty()) continue
                            out.add(makeInkAnnotation(doc, page, pageInfo, local, ann.color, ann.opacity, ann.width, ann.sid))
                        }
                    }
                }
                AnnotationType.HIGHLIGHT -> {
                    val runsPdf = ArrayList<List<Pt>>()
                    val quadsPdf = ArrayList<List<Pt>>()
                    for (path in ann.paths) {
                        val origLen = polylineLength(path)
                        val runs = Geometry.clipPolylineToRect(path, l, t, r, b)
                        for (run in runs) {
                            if (origLen > 0.5f && polylineLength(run) < 0.5f) continue
                            val local = run.map { toPdf(pageInfo, it) }
                            val quadsGlobal = Geometry.highlightQuads(run, ann.width)
                            if (local.isEmpty() || quadsGlobal.isEmpty()) continue
                            runsPdf.add(local)
                            for (q in quadsGlobal) quadsPdf.add(q.map { toPdf(pageInfo, it) })
                        }
                    }
                    if (runsPdf.isNotEmpty() && quadsPdf.isNotEmpty()) {
                        out.add(
                            makeHighlightAnnotation(
                                doc, page, pageInfo, runsPdf, quadsPdf, ann.color, ann.opacity, ann.width, ann.sid
                            )
                        )
                    }
                }
                AnnotationType.UNDERLINE, AnnotationType.STRIKEOUT, AnnotationType.SQUIGGLY -> {
                    for (path in ann.paths) {
                        if (path.size < 2) continue
                        val a = path.first()
                        val c = path.last()
                        val origLen = hypot(c.x - a.x, c.y - a.y)
                        val clipped = Geometry.clipSegment(a, c, l, t, r, b) ?: continue
                        if (clipped.first.x == clipped.second.x && clipped.first.y == clipped.second.y) continue
                        val len = hypot(clipped.second.x - clipped.first.x, clipped.second.y - clipped.first.y)
                        if (len < 0.25f) continue
                        if (origLen > 0.5f && len < 0.5f) continue
                        val quadGlobal = Geometry.markupQuad(clipped.first, clipped.second, ann.type, ann.quadHeight)
                        if (quadGlobal.size != 4) continue
                        val quadPdf = quadGlobal.map { toPdf(pageInfo, it) }
                        val lineStart = toPdf(pageInfo, clipped.first)
                        val lineEnd = toPdf(pageInfo, clipped.second)
                        out.add(
                            makeMarkupAnnotation(
                                doc, page, pageInfo, ann.type, quadPdf, lineStart, lineEnd,
                                ann.color, ann.opacity, ann.width, ann.quadHeight, ann.sid
                            )
                        )
                    }
                }
            }
        }
        return out
    }

    private fun clampRect(rect: PDRectangle, page: PageInfo): PDRectangle {
        val llx = rect.lowerLeftX.coerceIn(0f, page.width)
        val lly = rect.lowerLeftY.coerceIn(0f, page.height)
        val urx = rect.upperRightX.coerceIn(0f, page.width)
        val ury = rect.upperRightY.coerceIn(0f, page.height)
        return PDRectangle(min(llx, urx), min(lly, ury), max(0.02f, max(llx, urx) - min(llx, urx)), max(0.02f, max(lly, ury) - min(lly, ury)))
    }

    private fun newAnnotation(
        dict: COSDictionary,
        subtype: String,
        page: PDPage,
        rect: PDRectangle,
        color: Int,
        opacity: Float,
        sid: String,
        markupClass: Boolean,
    ): PDAnnotation {
        dict.setItem(COSName.TYPE, COSName.ANNOT)
        dict.setName(COSName.SUBTYPE, subtype)
        val ann: PDAnnotation = if (markupClass) PDAnnotationTextMarkup(dict) else PDAnnotationMarkup(dict)
        ann.rectangle = rect
        ann.annotationFlags = 4 // print
        ann.color = PDColor(rgb(color), PDDeviceRGB.INSTANCE)
        ann.setModifiedDate(Calendar.getInstance())
        ann.annotationName = UUID.randomUUID().toString()
        ann.page = page
        if (ann is PDAnnotationMarkup) ann.constantOpacity = opacity.coerceIn(0f, 1f)
        dict.setString(ZUMI_SID, sid)
        dict.setString(COSName.T, "Zumi Notes")
        return ann
    }

    private fun makeInkAnnotation(
        doc: PDDocument,
        page: PDPage,
        pageInfo: PageInfo,
        points: List<Pt>,
        color: Int,
        opacity: Float,
        width: Float,
        sid: String,
    ): PDAnnotation {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (p in points) {
            minX = min(minX, p.x); minY = min(minY, p.y)
            maxX = max(maxX, p.x); maxY = max(maxY, p.y)
        }
        val pad = width / 2f + 0.8f
        val rect = clampRect(PDRectangle(minX - pad, minY - pad, (maxX - minX) + pad * 2, (maxY - minY) + pad * 2), pageInfo)
        val llx = rect.lowerLeftX
        val lly = rect.lowerLeftY

        val dict = COSDictionary()
        val ann = newAnnotation(dict, "Ink", page, rect, color, opacity, sid, markupClass = false) as PDAnnotationMarkup
        ann.inkList = arrayOf(flat(points))
        dict.setItem(
            COSName.BS,
            COSDictionary().apply {
                setName(COSName.S, "S")
                setFloat(COSName.W, width)
            }
        )

        val sb = StringBuilder()
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val bl = color and 0xFF
        sb.append("q ")
        sb.append(String.format(Locale.US, "%.4f %.4f %.4f RG ", r / 255f, g / 255f, bl / 255f))
        sb.append(f(width)).append(" w 1 J 1 j ")
        appendPolyline(sb, points, llx, lly)
        sb.append("S Q")
        val ap = buildAppearance(doc, rect, sb.toString(), if (opacity < 0.999f) opacity else null)
        ann.appearance = PDAppearanceDictionary().apply { setNormalAppearance(ap) }
        return ann
    }

    private fun makeHighlightAnnotation(
        doc: PDDocument,
        page: PDPage,
        pageInfo: PageInfo,
        pathsPdf: List<List<Pt>>,
        quadsPdf: List<List<Pt>>,
        color: Int,
        opacity: Float,
        width: Float,
        sid: String,
    ): PDAnnotation {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (path in pathsPdf) {
            for (p in path) {
                minX = min(minX, p.x); minY = min(minY, p.y)
                maxX = max(maxX, p.x); maxY = max(maxY, p.y)
            }
        }
        if (minX > maxX) {
            minX = 0f; minY = 0f; maxX = 0.1f; maxY = 0.1f
        }
        val pad = width / 2f + 1f
        val rect = clampRect(PDRectangle(minX - pad, minY - pad, (maxX - minX) + pad * 2, (maxY - minY) + pad * 2), pageInfo)
        val llx = rect.lowerLeftX
        val lly = rect.lowerLeftY

        val dict = COSDictionary()
        val ann = newAnnotation(dict, "Highlight", page, rect, color, opacity, sid, markupClass = true) as PDAnnotationTextMarkup
        val flatQuads = ArrayList<Float>(quadsPdf.size * 8)
        for (q in quadsPdf) {
            if (q.size != 4) continue
            for (p in q) {
                flatQuads.add(p.x)
                flatQuads.add(p.y)
            }
        }
        ann.quadPoints = flatQuads.toFloatArray()
        ann.setSubtype("Highlight")
        dict.setItem(
            COSName.BS,
            COSDictionary().apply {
                setName(COSName.S, "S")
                setFloat(COSName.W, 0f)
            }
        )

        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val bl = color and 0xFF
        val sb = StringBuilder()
        sb.append("q /GS0 gs ")
        sb.append(String.format(Locale.US, "%.4f %.4f %.4f RG ", r / 255f, g / 255f, bl / 255f))
        sb.append(f(width)).append(" w 1 J 1 j ")
        for (path in pathsPdf) {
            appendPolyline(sb, path, llx, lly)
        }
        sb.append("S Q")
        val ap = buildAppearance(doc, rect, sb.toString(), opacity.coerceIn(0.02f, 1f), multiply = true)
        ann.appearance = PDAppearanceDictionary().apply { setNormalAppearance(ap) }
        return ann
    }

    private fun makeMarkupAnnotation(
        doc: PDDocument,
        page: PDPage,
        pageInfo: PageInfo,
        type: AnnotationType,
        quadPdf: List<Pt>,
        lineStart: Pt,
        lineEnd: Pt,
        color: Int,
        opacity: Float,
        width: Float,
        quadHeight: Float,
        sid: String,
    ): PDAnnotation {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (p in quadPdf) {
            minX = min(minX, p.x); minY = min(minY, p.y)
            maxX = max(maxX, p.x); maxY = max(maxY, p.y)
        }
        val pad = width / 2f + 0.6f
        val rect = clampRect(PDRectangle(minX - pad, minY - pad, (maxX - minX) + pad * 2, (maxY - minY) + pad * 2), pageInfo)
        val llx = rect.lowerLeftX
        val lly = rect.lowerLeftY

        val subtype = when (type) {
            AnnotationType.UNDERLINE -> "Underline"
            AnnotationType.STRIKEOUT -> "StrikeOut"
            else -> "Squiggly"
        }
        val dict = COSDictionary()
        val ann = newAnnotation(dict, subtype, page, rect, color, opacity, sid, markupClass = true) as PDAnnotationTextMarkup
        val flatQuads = FloatArray(8)
        for (i in 0 until 4) {
            flatQuads[i * 2] = quadPdf[i].x
            flatQuads[i * 2 + 1] = quadPdf[i].y
        }
        ann.quadPoints = flatQuads
        ann.setSubtype(subtype)
        dict.setItem(
            COSName.BS,
            COSDictionary().apply {
                setName(COSName.S, "S")
                setFloat(COSName.W, width)
            }
        )

        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val bl = color and 0xFF
        val sb = StringBuilder()
        sb.append("q ")
        sb.append(String.format(Locale.US, "%.4f %.4f %.4f RG ", r / 255f, g / 255f, bl / 255f))
        sb.append(f(width)).append(" w 1 J 1 j ")
        if (type == AnnotationType.SQUIGGLY) {
            val wave = squigglePdf(lineStart, lineEnd, quadHeight)
            appendPolyline(sb, wave, llx, lly)
        } else {
            appendPolyline(sb, listOf(lineStart, lineEnd), llx, lly)
        }
        sb.append("S Q")
        val ap = buildAppearance(doc, rect, sb.toString(), if (opacity < 0.999f) opacity else null)
        ann.appearance = PDAppearanceDictionary().apply { setNormalAppearance(ap) }
        return ann
    }

    private fun squigglePdf(start: Pt, end: Pt, quadHeight: Float): List<Pt> {
        val dx = end.x - start.x
        val dy = end.y - start.y
        val len = hypot(dx, dy)
        if (len < 0.01f) return listOf(start)
        val ux = dx / len
        val uy = dy / len
        // PDF y-up: "up" side of the baseline is (-uy, ux).
        val nx = -uy
        val ny = ux
        val amp = min(Geometry.SQUIGGLE_MAX_AMP, max(1.2f, quadHeight * 0.22f))
        val count = max(2, kotlin.math.ceil(len / 0.8f).toInt())
        val pts = ArrayList<Pt>(count + 1)
        for (i in 0..count) {
            val s = len * i / count
            val phase = (2.0 * Math.PI * s / Geometry.SQUIGGLE_WAVELENGTH).toFloat()
            val off = amp * (1f - kotlin.math.cos(phase)) / 2f
            pts.add(Pt(start.x + ux * s + nx * off, start.y + uy * s + ny * off))
        }
        return pts
    }

    private fun appendPolyline(sb: StringBuilder, points: List<Pt>, offsetX: Float, offsetY: Float) {
        if (points.isEmpty()) return
        val first = points.first()
        sb.append(f(first.x - offsetX)).append(' ').append(f(first.y - offsetY)).append(" m ")
        if (points.size == 1) {
            sb.append(f(first.x - offsetX + 0.01f)).append(' ').append(f(first.y - offsetY)).append(" l ")
        } else {
            for (i in 1 until points.size) {
                sb.append(f(points[i].x - offsetX)).append(' ').append(f(points[i].y - offsetY)).append(" l ")
            }
        }
    }

    private fun buildAppearance(
        doc: PDDocument,
        rect: PDRectangle,
        content: String,
        alpha: Float? = null,
        multiply: Boolean = false,
    ): PDAppearanceStream {
        val stream = PDStream(doc)
        val cos = stream.cosObject
        cos.setName(COSName.TYPE, COSName.XOBJECT.name)
        cos.setName(COSName.SUBTYPE, COSName.FORM.name)
        cos.setInt(COSName.FORMTYPE, 1)
        val bbox = COSArray()
        bbox.add(COSFloat(0f))
        bbox.add(COSFloat(0f))
        bbox.add(COSFloat(rect.width))
        bbox.add(COSFloat(rect.height))
        cos.setItem(COSName.BBOX, bbox)
        if (alpha != null) {
            val gs = COSDictionary()
            gs.setName(COSName.TYPE, "ExtGState")
            gs.setFloat(COSName.CA, alpha)
            gs.setFloat(CA_LC, alpha)
            if (multiply) gs.setName(COSName.BM, "Multiply")
            val gsDict = COSDictionary()
            gsDict.setItem(GS0, gs)
            val resources = COSDictionary()
            resources.setItem(EXT_G_STATE, gsDict)
            cos.setItem(COSName.RESOURCES, resources)
        }
        stream.createOutputStream(COSName.FLATE_DECODE).use { out ->
            out.write(content.toByteArray(Charsets.ISO_8859_1))
        }
        return PDAppearanceStream(stream.cosObject)
    }

    private fun flat(points: List<Pt>): FloatArray {
        val arr = FloatArray(points.size * 2)
        for ((i, p) in points.withIndex()) {
            arr[i * 2] = p.x
            arr[i * 2 + 1] = p.y
        }
        return arr
    }

    private fun rgb(color: Int): FloatArray = floatArrayOf(
        ((color shr 16) and 0xFF) / 255f,
        ((color shr 8) and 0xFF) / 255f,
        (color and 0xFF) / 255f,
    )

    private fun f(v: Float): String {
        val s = String.format(Locale.US, "%.3f", v)
        val trimmed = s.trimEnd('0').trimEnd('.')
        return if (trimmed == "-0" || trimmed.isEmpty()) "0" else trimmed
    }

    // ---------------------------------------------------------------- paper background

    private fun addBackgroundPage(doc: PDDocument, template: PaperTemplate, pageIndex: Int) {
        val page = PDPage(PDRectangle(A4_WIDTH, A4_HEIGHT))
        doc.addPage(page)
        val w = A4_WIDTH
        val h = A4_HEIGHT
        PDPageContentStream(doc, page).use { cs ->
            cs.setNonStrokingColor(1f, 1f, 1f)
            cs.addRect(0f, 0f, w, h)
            cs.fill()

            val top = pageIndex * h
            when (template) {
                PaperTemplate.BLANK -> Unit
                PaperTemplate.LINED -> {
                    cs.setStrokingColor(0.77f, 0.79f, 0.82f)
                    cs.setLineWidth(0.55f)
                    val spacing = 26f
                    var k = 1
                    while (true) {
                        val gy = k * spacing
                        if (gy > top + h - 0.5f) break
                        if (gy > top + 0.5f) {
                            val y = h - (gy - top)
                            cs.moveTo(0f, y)
                            cs.lineTo(w, y)
                        }
                        k++
                    }
                    cs.stroke()
                }
                PaperTemplate.GRID -> {
                    cs.setStrokingColor(0.80f, 0.82f, 0.85f)
                    cs.setLineWidth(0.5f)
                    val spacing = 22f
                    var k = 1
                    while (true) {
                        val gy = k * spacing
                        if (gy > top + h - 0.5f) break
                        if (gy > top + 0.5f) {
                            val y = h - (gy - top)
                            cs.moveTo(0f, y)
                            cs.lineTo(w, y)
                        }
                        k++
                    }
                    var x = spacing
                    while (x < w - 0.5f) {
                        cs.moveTo(x, 0f)
                        cs.lineTo(x, h)
                        x += spacing
                    }
                    cs.stroke()
                }
                PaperTemplate.DOTTED -> {
                    drawDotGrid(cs, top, w, h)
                }
                PaperTemplate.CORNELL_DOTS -> {
                    drawDotGrid(cs, top, w, h)
                    cs.setStrokingColor(0.66f, 0.69f, 0.74f)
                    cs.setLineWidth(0.8f)
                    val left = CornellLayout.MARGIN
                    val right = w - CornellLayout.MARGIN
                    val headerY = h - CornellLayout.HEADER_BOTTOM
                    val summaryY = h - CornellLayout.summaryDividerY(h)
                    cs.moveTo(left, headerY)
                    cs.lineTo(right, headerY)
                    cs.moveTo(left, summaryY)
                    cs.lineTo(right, summaryY)
                    cs.moveTo(CornellLayout.CUE_DIVIDER_X, headerY)
                    cs.lineTo(CornellLayout.CUE_DIVIDER_X, summaryY)
                    cs.stroke()
                }
            }
        }
    }

    private fun drawDotGrid(cs: PDPageContentStream, top: Float, w: Float, h: Float) {
        cs.setNonStrokingColor(0.55f, 0.58f, 0.63f)
        val spacing = CornellLayout.DOT_SPACING
        val r = CornellLayout.DOT_RADIUS
        val kappa = 0.5522848f * r
        var k = 1
        while (true) {
            val gy = k * spacing
            if (gy > top + h - 0.5f) break
            if (gy > top + 0.5f) {
                val y = h - (gy - top)
                var x = spacing
                while (x < w - 0.5f) {
                    // A round dot, drawn as four Bézier curves.
                    cs.moveTo(x + r, y)
                    cs.curveTo(x + r, y + kappa, x + kappa, y + r, x, y + r)
                    cs.curveTo(x - kappa, y + r, x - r, y + kappa, x - r, y)
                    cs.curveTo(x - r, y - kappa, x - kappa, y - r, x, y - r)
                    cs.curveTo(x + kappa, y - r, x + r, y - kappa, x + r, y)
                    cs.fill()
                    x += spacing
                }
            }
            k++
        }
    }
}
