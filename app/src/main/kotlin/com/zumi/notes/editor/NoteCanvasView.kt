package com.zumi.notes.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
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
import com.zumi.notes.model.Tool
import com.zumi.notes.pdf.LoadedNote
import com.zumi.notes.pdf.PdfPageRenderer
import com.zumi.notes.pdf.PdfStore
import com.zumi.notes.pdf.SaveRequest
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

enum class SaveStatus { SAVED, DIRTY, SAVING, ERROR }

data class EditorUiState(
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val hasSelection: Boolean = false,
    val hasTextSelection: Boolean = false,
    val selectionTypes: Set<AnnotationType> = emptySet(),
    val selectionColor: Int? = null,
    val saveStatus: SaveStatus = SaveStatus.SAVED,
    val error: String? = null,
    val pageIndex: Int = 0,
    val pageCount: Int = 1,
    val endless: Boolean = true,
)

class NoteCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private enum class Interaction { NONE, DRAW, MARKUP, ERASE, MARQUEE, MOVE_SELECTION, SCALE_SELECTION, ROTATE_SELECTION, TEXT_SELECT, PAN_ZOOM }
    private enum class DrawKind { PEN, HIGHLIGHT, STRAIGHT_HIGHLIGHT, MARKUP }
    private enum class TransformHandle { CORNER_TL, CORNER_TR, CORNER_BR, CORNER_BL, EDGE_LEFT, EDGE_RIGHT, EDGE_TOP, EDGE_BOTTOM, ROTATE }
    private data class SelectionFrame(
        val cx: Float,
        val cy: Float,
        val halfW: Float,
        val halfH: Float,
        val rotation: Float,
    )
    private data class TextCharRef(val lineIndex: Int, val ch: PdfTextChar)
    private class TextLineSpan(val lineIndex: Int, var left: Float, var right: Float)

    var onUiState: ((EditorUiState) -> Unit)? = null
    var drawWithFinger: Boolean = false
        set(value) {
            field = value
            invalidate()
        }
    var showBoundaries: Boolean = true
        set(value) {
            field = value
            invalidate()
        }
    /** Eraser reach in PDF points (independent of the active drawing tool width). */
    var eraserRadius: Float = 9f
        set(value) {
            field = value.coerceAtLeast(2f)
            invalidate()
        }
    /** When true, the highlighter draws a straight line from touch-down to touch-up. */
    var straightHighlight: Boolean = false
        set(value) {
            field = value
            invalidate()
        }
    /** When true, touching the screen with the stylus side button held erases instead of drawing. */
    var stylusButtonErases: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val renderer = PdfPageRenderer(context.applicationContext)
    private val handler = Handler(Looper.getMainLooper())
    private val scroller = OverScroller(context)

    // ---------------------------------------------------------------- document state
    private var uri: Uri? = null
    private var mode: NoteMode = NoteMode.ENDLESS
    private var template: PaperTemplate = PaperTemplate.DOTTED
    private var metrics: NoteMetrics = PdfStore.a4EndlessMetrics(1)
    private var annotations: MutableList<NoteAnnotation> = ArrayList()
    private var nextId: Long = 1L
    private val undoStack = ArrayDeque<List<NoteAnnotation>>()
    private val redoStack = ArrayDeque<List<NoteAnnotation>>()
    private val selectedSids = LinkedHashSet<String>()
    private var selectionFrame: SelectionFrame? = null
    private var textLines: List<PdfTextLine> = emptyList()
    private var textChars: List<TextCharRef> = emptyList()
    private var textSelectAnchor = -1
    private var textSelectCursor = -1
    private var textSelecting = false

    // ---------------------------------------------------------------- viewport
    private var scale: Float = 1f
    private var offsetX: Float = 0f
    private var scrollY: Float = 0f
    private var fitted = false
    private var renderPageCount = 0
    var bottomInsetPx: Float = 0f
        set(value) {
            field = value
            clampOffsets()
            invalidate()
        }

    // ---------------------------------------------------------------- tool state
    private var tool: Tool = Tool.PEN
    private var activeColor: Int = 0x1F2430
    private var activeWidth: Float = 2.4f

    /** When true, single-finger touches never pan, zoom or select; two fingers are required. */
    var twoFingerOnly: Boolean = false
        set(value) {
            field = value
            if (value) invalidate()
        }
    private val touchSlopPx = ViewConfiguration.get(context).scaledTouchSlop

    // ---------------------------------------------------------------- save state
    private var saveStatus: SaveStatus = SaveStatus.SAVED
    private var lastError: String? = null
    private var changeCounter: Long = 0L
    private var savedCounter: Long = 0L
    private var saveInFlight = false
    private var flushCallbacks = ArrayList<(Boolean) -> Unit>()
    private val saveRunnable = Runnable { startSave() }

    // ---------------------------------------------------------------- interaction state
    private var interaction = Interaction.NONE
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var activeFromFinger = false
    private var activeTool: Tool = Tool.PEN
    private var drawKind: DrawKind? = null
    private var activeSid: String? = null
    private var activePage: PageInfo? = null
    private var preActionSnapshot: List<NoteAnnotation>? = null
    private val liveRaw = ArrayList<Pt>()
    private var liveStart: Pt? = null
    private var liveEnd: Pt? = null
    private var eraserLast: Pt? = null
    private var eraserSnapshot: List<NoteAnnotation>? = null
    private var eraserCursor: Pt? = null
    private var eraserCursorScreen: Pt? = null
    private var historyPushedInAction = false
    private var moveOrigin: List<NoteAnnotation>? = null
    private var moveStart = Pt(0f, 0f)
    private var moveOriginBounds: RectF? = null
    private var moveStartFrame: SelectionFrame? = null
    private var moveApplied = false
    private var transformOrigin: List<NoteAnnotation>? = null
    private var transformStartFrame: SelectionFrame? = null
    private var transformHandle: TransformHandle? = null
    private var transformStart = Pt(0f, 0f)
    private var transformAnchor = Pt(0f, 0f)
    private var transformPivot = Pt(0f, 0f)
    private var transformStartDist = 1f
    private var transformStartAngle = 0f
    private var transformApplied = false
    private val lassoPoints = ArrayList<Pt>()
    private var lassoActive = false
    private var lastCentroid: Pt? = null
    private var lastSpan = 0f
    private var lastPointerCount = 0
    private var gestureHadMulti = false
    private var gestureBlockSingleFinger = false
    private var panSlopReached = false
    private var slopAccum = 0f
    private var pinchBaselineValid = false
    private var pinchBaselineSpan = 0f
    private var pinchBaselineScale = 1f
    private var suppressPageRendering = false
    private var velocityTracker: VelocityTracker? = null
    private var overscrollPull = 0f
    private var hoverPoint: Pt? = null
    private var hoverIsStylus = false
    private var stylusDown = false
    private var activeSourceStylus = false
    private var palmGuardUntil = 0L
    private var lastReportedPage = -1

    // ---------------------------------------------------------------- paints
    private val pagePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val whitePaint = Paint().apply { color = Color.WHITE; style = Paint.Style.FILL }
    private val backdropPaint = Paint().apply { color = 0xFFE9E4DA.toInt(); style = Paint.Style.FILL }
    private val pageBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFCFC7B9.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }
    private val shadowPaint = Paint().apply { color = 0x26000000; style = Paint.Style.FILL }
    private val placeholderLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val placeholderDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF8C94A0.toInt()
    }
    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val selectionFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x1AC1592F
        style = Paint.Style.FILL
    }
    private val textSelectionFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x5574C0FC
        style = Paint.Style.FILL
    }
    private val selectionStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFC1592F.toInt()
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        pathEffect = DashPathEffect(floatArrayOf(9f, 7f), 0f)
    }
    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val handleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFC1592F.toInt()
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val handleStemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xB3C1592F.toInt()
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val handleArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFC1592F.toInt()
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val boundaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF9A9082.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
        pathEffect = DashPathEffect(floatArrayOf(7f * density, 6f * density), 0f)
    }
    private val boundaryChipFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFDF8.toInt()
        style = Paint.Style.FILL
    }
    private val boundaryChipStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFD9D1C4.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val boundaryTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF84796B.toInt()
        textSize = 10.5f * resources.configuration.fontScale * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        letterSpacing = 0.08f
        textAlign = Paint.Align.CENTER
    }
    private val cursorRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCC1F2430.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val cursorDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xE6C1592F.toInt()
        style = Paint.Style.FILL
    }
    private val eraserRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xAA84796B.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        pathEffect = DashPathEffect(floatArrayOf(4f * density, 4f * density), 0f)
    }

    init {
        isFocusable = true
        isHovered = true
        renderer.onBitmapReady = { invalidate() }
        renderer.onError = { msg ->
            lastError = msg
            emitUi()
        }
    }

    // ================================================================ public API

    fun load(uri: Uri, loaded: LoadedNote, bytes: ByteArray) {
        this.uri = uri
        this.mode = loaded.mode
        this.template = loaded.template
        this.metrics = loaded.metrics
        this.annotations = ArrayList(loaded.annotations)
        this.nextId = (loaded.annotations.maxOfOrNull { it.id } ?: 0L) + 1L
        this.textLines = loaded.textLines
        val chars = ArrayList<TextCharRef>()
        loaded.textLines.forEachIndexed { li, line ->
            line.chars.forEach { ch -> chars.add(TextCharRef(li, ch)) }
        }
        this.textChars = chars
        textSelectAnchor = -1
        textSelectCursor = -1
        textSelecting = false
        undoStack.clear()
        redoStack.clear()
        selectedSids.clear()
        selectionFrame = null
        renderPageCount = loaded.metrics.pages.size
        saveStatus = SaveStatus.SAVED
        lastError = null
        changeCounter = 0L
        savedCounter = 0L
        hoverPoint = null
        interaction = Interaction.NONE
        renderer.setDocument(bytes)
        if (width > 0 && height > 0) {
            fitted = true
            fitWidth(resetScroll = true)
        } else {
            fitted = false
        }
        requestLayout()
        invalidate()
        emitUi()
    }

    fun setTool(tool: Tool, color: Int, width: Float) {
        val toolChanged = this.tool != tool
        this.tool = tool
        this.activeColor = color and 0xFFFFFF
        this.activeWidth = width
        if (toolChanged) {
            cancelInteraction()
        }
        if (tool != Tool.SELECT) clearSelection()
        if (tool != Tool.TEXT) clearTextSelection()
        invalidate()
        emitUi()
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        val prev = undoStack.removeLast()
        redoStack.addLast(ArrayList(annotations))
        if (redoStack.size > 60) redoStack.removeFirst()
        annotations = ArrayList(prev)
        pruneSelection()
        selectionFrame = null
        markDirty()
        invalidate()
        emitUi()
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        val next = redoStack.removeLast()
        undoStack.addLast(ArrayList(annotations))
        if (undoStack.size > 60) undoStack.removeFirst()
        annotations = ArrayList(next)
        pruneSelection()
        selectionFrame = null
        markDirty()
        invalidate()
        emitUi()
    }

    fun deleteSelection() {
        if (selectedSids.isEmpty()) return
        pushUndo(ArrayList(annotations))
        annotations.removeAll { it.sid in selectedSids }
        selectedSids.clear()
        selectionFrame = null
        markDirty()
        invalidate()
        emitUi()
    }

    /** Recolors every selected annotation, keeping a single undo step. */
    fun applySelectionColor(color: Int): Boolean {
        if (selectedSids.isEmpty()) return false
        val rgb = color and 0xFFFFFF
        if (annotations.none { it.sid in selectedSids && (it.color and 0xFFFFFF) != rgb }) return false
        pushUndo(ArrayList(annotations))
        annotations = annotations.map { ann ->
            if (ann.sid in selectedSids) ann.copy(color = rgb) else ann
        }.toMutableList()
        markDirty()
        invalidate()
        emitUi()
        return true
    }

    /** Updates the width/style size of every selected annotation by type. */
    fun applySelectionWidth(penWidth: Float, markerWidth: Float, markupWidth: Float): Boolean {
        if (selectedSids.isEmpty()) return false
        fun widthFor(ann: NoteAnnotation): Float = when (ann.type) {
            AnnotationType.PEN -> penWidth
            AnnotationType.HIGHLIGHT -> markerWidth
            AnnotationType.UNDERLINE, AnnotationType.STRIKEOUT, AnnotationType.SQUIGGLY -> markupWidth
        }
        if (annotations.none { it.sid in selectedSids && abs(it.width - widthFor(it)) > 0.001f }) return false
        pushUndo(ArrayList(annotations))
        annotations = annotations.map { ann ->
            if (ann.sid in selectedSids) ann.copy(width = widthFor(ann)) else ann
        }.toMutableList()
        if (selectionFrame?.rotation == 0f) selectionFrame = null
        markDirty()
        invalidate()
        emitUi()
        return true
    }

    fun fitWidth(resetScroll: Boolean = true) {
        if (width <= 0) return
        val cw = metrics.contentWidth.takeIf { it > 0f } ?: return
        val centerContentY = if (!resetScroll && scale > 0f) (height * 0.5f - scrollY) / scale else 0f
        scale = width / cw
        offsetX = 0f
        scrollY = if (resetScroll) 0f else height * 0.5f - centerContentY * scale
        clampOffsets()
        invalidate()
        emitPageIfChanged()
    }

    /** Schedules an immediate save and invokes [onDone] once the file is up to date. */
    fun saveThen(onDone: (Boolean) -> Unit) {
        if (isClean()) {
            onDone(true)
            return
        }
        flushCallbacks.add(onDone)
        handler.removeCallbacks(saveRunnable)
        startSave()
    }

    fun saveNow() {
        if (!isClean()) {
            handler.removeCallbacks(saveRunnable)
            startSave()
        }
    }

    /** Test hooks used by instrumentation tests. */
    fun annotationCountForTest(): Int = annotations.size
    fun annotationsForTest(): List<NoteAnnotation> = annotations.toList()
    fun scrollYForTest(): Float = scrollY
    fun scaleForTest(): Float = scale
    fun selectedCountForTest(): Int = selectedSids.size
    fun pageCountForTest(): Int = metrics.pages.size
    fun selectionBoundsForTest(): RectF? = selectionBounds()
    fun selectionFrameRotationForTest(): Float = ensureSelectionFrame()?.rotation ?: 0f
    fun textSelectionCountForTest(): Int = textSelectionRange()?.let { it.last - it.first + 1 } ?: 0

    private fun textSelectionRange(): IntRange? {
        val a = textSelectAnchor
        val b = textSelectCursor
        if (a < 0 || b < 0 || textChars.isEmpty()) return null
        val lo = minOf(a, b).coerceIn(0, textChars.lastIndex)
        val hi = maxOf(a, b).coerceIn(0, textChars.lastIndex)
        return lo..hi
    }

    fun clearTextSelection() {
        if (textSelectAnchor >= 0 || textSelectCursor >= 0) {
            textSelectAnchor = -1
            textSelectCursor = -1
            textSelecting = false
            emitUi()
            invalidate()
        }
    }

    /** Applies a standard text markup annotation to the currently selected PDF text. */
    fun applyTextMarkup(type: AnnotationType, color: Int, width: Float): Boolean {
        val range = textSelectionRange() ?: return false
        if (type != AnnotationType.HIGHLIGHT && type != AnnotationType.UNDERLINE &&
            type != AnnotationType.STRIKEOUT && type != AnnotationType.SQUIGGLY
        ) {
            return false
        }
        val spans = LinkedHashMap<Int, TextLineSpan>()
        for (i in range) {
            val ref = textChars.getOrNull(i) ?: continue
            val ch = ref.ch
            val span = spans.getOrPut(ref.lineIndex) { TextLineSpan(ref.lineIndex, ch.left, ch.right) }
            if (ch.left < span.left) span.left = ch.left
            if (ch.right > span.right) span.right = ch.right
        }
        if (spans.isEmpty()) return false
        pushUndo(ArrayList(annotations))
        val rgb = color and 0xFFFFFF
        val lineWidth = width.coerceAtLeast(0.5f)
        for (span in spans.values) {
            val line = textLines.getOrNull(span.lineIndex) ?: continue
            val h = line.height.coerceAtLeast(2f)
            val baseline = line.baseline
            val y: Float
            val annWidth: Float
            val opacity: Float
            val quadHeight: Float
            when (type) {
                AnnotationType.HIGHLIGHT -> {
                    y = baseline - h * 0.35f
                    annWidth = h
                    opacity = Geometry.HIGHLIGHT_OPACITY
                    quadHeight = 0f
                }
                AnnotationType.UNDERLINE -> {
                    y = baseline + h * 0.10f
                    annWidth = lineWidth
                    opacity = 1f
                    quadHeight = h * 0.90f
                }
                AnnotationType.STRIKEOUT -> {
                    y = baseline - h * 0.30f
                    annWidth = lineWidth
                    opacity = 1f
                    quadHeight = h * 0.85f
                }
                else -> {
                    y = baseline + h * 0.12f
                    annWidth = lineWidth
                    opacity = 1f
                    quadHeight = h * 0.85f
                }
            }
            val path = listOf(Pt(span.left, y), Pt(span.right, y))
            annotations.add(
                NoteAnnotation(
                    id = nextId++,
                    sid = Geometry.newSid(),
                    type = type,
                    color = rgb,
                    opacity = opacity,
                    width = annWidth,
                    paths = listOf(path),
                    quadHeight = quadHeight,
                )
            )
        }
        textSelectAnchor = -1
        textSelectCursor = -1
        textSelecting = false
        markDirty()
        emitUi()
        invalidate()
        return true
    }

    private fun isClean(): Boolean =
        saveStatus == SaveStatus.SAVED && !saveInFlight && changeCounter == savedCounter

    // ================================================================ lifecycle

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(saveRunnable)
        renderer.close()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        if (!fitted) {
            fitted = true
            fitWidth(resetScroll = true)
            return
        }
        if (oldw > 0 && oldh > 0 && (w != oldw || h != oldh)) {
            // Keep the same spot of the page under the screen centre across rotation / resize.
            val cw = metrics.contentWidth
            if (cw > 0f && scale > 0f) {
                val centerX = (oldw * 0.5f - offsetX) / scale
                val centerY = (oldh * 0.5f - scrollY) / scale
                scale = w / cw
                offsetX = w * 0.5f - centerX * scale
                scrollY = h * 0.5f - centerY * scale
            }
        }
        clampOffsets()
        invalidate()
        emitPageIfChanged()
    }

    // ================================================================ geometry helpers

    private fun contentPoint(sx: Float, sy: Float): Pt =
        Pt((sx - offsetX) / scale, (sy - scrollY) / scale)

    private fun pageScreenRect(page: PageInfo): RectF {
        val left = offsetX + page.left * scale
        val top = scrollY + page.top * scale
        return RectF(left, top, left + page.width * scale, top + page.height * scale)
    }

    private fun maxScroll(): Float {
        val scaledH = metrics.contentHeight * scale
        return max(0f, scaledH - height + bottomInsetPx)
    }

    private fun clampOffsets() {
        val scaledW = metrics.contentWidth * scale
        offsetX = if (scaledW <= width) (width - scaledW) / 2f else offsetX.coerceIn(width - scaledW, 0f)
        // scrollY is the vertical translation of the content (0 at top, negative when scrolled down).
        scrollY = scrollY.coerceIn(-maxScroll(), 0f)
    }

    private fun pageForPoint(p: Pt): Int {
        for (pg in metrics.pages) {
            if (p.x >= pg.left - 0.01f && p.x <= pg.right + 0.01f && p.y >= pg.top - 0.01f && p.y <= pg.bottom + 0.01f) {
                return pg.index
            }
        }
        return -1
    }

    private fun isPointOnPage(p: Pt): Boolean = pageForPoint(p) >= 0

    private fun extendPage() {
        if (mode != NoteMode.ENDLESS || metrics.pages.isEmpty()) return
        metrics = PdfStore.extendEndlessMetrics(metrics, metrics.pages.size + 1)
        // Extending only shows a provisional page; it is persisted once something is written on it.
        invalidate()
        emitUi()
    }

    private fun ensurePageForWriting(y: Float) {
        if (mode != NoteMode.ENDLESS || metrics.pages.isEmpty()) return
        val last = metrics.pages.last()
        if (y > last.bottom - AUTO_EXTEND_MARGIN && y >= last.top) {
            extendPage()
        }
    }

    /** Last page that contains any annotation, plus one, with at least page 1 kept. */
    private fun persistedPageCount(annots: List<NoteAnnotation>, m: NoteMetrics): Int {
        if (m.pages.isEmpty()) return 0
        if (m.mode != NoteMode.ENDLESS) return m.pages.size
        var highest = 0
        for (ann in annots) {
            for (path in ann.paths) {
                for (p in path) {
                    val idx = pageIndexForY(p.y, m.pages)
                    if (idx > highest) highest = idx
                }
            }
        }
        return (highest + 1).coerceIn(1, m.pages.size)
    }

    private fun pageIndexForY(y: Float, pages: List<PageInfo>): Int {
        var lo = 0
        var hi = pages.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val pg = pages[mid]
            when {
                y < pg.top -> hi = mid - 1
                y > pg.bottom -> lo = mid + 1
                else -> return mid
            }
        }
        return -1
    }

    // ================================================================ draw

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        // AndroidViewsHandler does not clip its children; clip so scrolled content never
        // paints over the Compose top bar above this view.
        canvas.clipRect(0f, 0f, w, h)

        canvas.drawRect(0f, 0f, w, h, backdropPaint)

        val visibleTop = (-scrollY) / scale
        val visibleBottom = (h - scrollY) / scale
        val visibleLeft = (-offsetX) / scale
        val visibleRight = (w - offsetX) / scale

        // Base PDF pages.
        val visiblePages = ArrayList<PageInfo>(2)
        for (page in metrics.pages) {
            val r = pageScreenRect(page)
            if (r.bottom >= 0f && r.top <= h) visiblePages.add(page)
        }
        // Prefetch neighbouring pages only when their bitmaps still fit comfortably in the
        // cache alongside the visible ones. Without this budget check, large zoomed-in bitmaps
        // (up to ~23 MB each) would evict the visible page every time a neighbour finished
        // rendering, making the page flash continuously at high zoom.
        val visibleRenderable = visiblePages.filter { it.index < renderPageCount }
        val prefetchPages = ArrayList<Int>(2)
        if (!suppressPageRendering && visibleRenderable.isNotEmpty()) {
            var usedBytes = 0L
            for (pg in visibleRenderable) usedBytes += bitmapBytesFor(pg)
            val firstIdx = visibleRenderable.first().index
            val lastIdx = visibleRenderable.last().index
            val candidates = ArrayList<Int>(2)
            if (lastIdx + 1 < renderPageCount) candidates.add(lastIdx + 1)
            if (firstIdx - 1 >= 0) candidates.add(firstIdx - 1)
            val budget = PdfPageRenderer.CACHE_BUDGET_BYTES - PREFETCH_RESERVE_BYTES
            for (idx in candidates) {
                if (prefetchPages.size >= 2) break
                val pg = metrics.pages.getOrNull(idx) ?: continue
                if (pg.index >= renderPageCount) continue
                val bytes = bitmapBytesFor(pg)
                if (usedBytes + bytes <= budget) {
                    prefetchPages.add(idx)
                    usedBytes += bytes
                }
            }
        }
        val wantedPages = LinkedHashSet<Int>()
        for (page in visiblePages) wantedPages.add(page.index)
        wantedPages.addAll(prefetchPages)
        renderer.setPriorityPages(wantedPages)
        if (suppressPageRendering) renderer.clearPending()

        for (page in visiblePages) {
            val r = pageScreenRect(page)
            if (mode == NoteMode.PAGED) {
                canvas.drawRect(r.left + 3f * density, r.top + 4f * density, r.right + 3f * density, r.bottom + 4f * density, shadowPaint)
            }
            if (page.index >= renderPageCount) {
                drawPaperPlaceholder(canvas, r, page)
                continue
            }
            val (rw, rh) = renderSizeFor(page)
            val bmp: Bitmap? = if (suppressPageRendering) {
                // While pinching, keep showing whatever resolution we already have; rendering
                // resumes once the gesture finishes.
                renderer.bestCached(page.index)
            } else {
                renderer.request(page.index, rw, rh)
            }
            if (bmp != null) {
                canvas.drawBitmap(bmp, null, r, pagePaint)
            } else {
                drawPaperPlaceholder(canvas, r, page)
            }
            if (mode == NoteMode.PAGED) {
                canvas.drawRect(r, pageBorderPaint)
            }
        }
        if (!suppressPageRendering) {
            for (idx in prefetchPages) {
                val pg = metrics.pages.getOrNull(idx) ?: continue
                val (rw, rh) = renderSizeFor(pg)
                renderer.request(pg.index, rw, rh) // prefetch, bitmap picked up on the next draw
            }
        }

        val viewLeft = visibleLeft - 4f
        val viewTop = visibleTop - 4f
        val viewRight = visibleRight + 4f
        val viewBottom = visibleBottom + 4f

        // Annotations.
        canvas.save()
        canvas.translate(offsetX, scrollY)
        canvas.scale(scale, scale)
        for (ann in annotations) {
            val b = ann.bounds()
            if (b.right < viewLeft || b.left > viewRight || b.bottom < viewTop || b.top > viewBottom) continue
            drawAnnotation(canvas, ann)
        }

        // Live stroke preview.
        drawLivePreview(canvas)

        // Selection overlay and transform handles.
        drawSelectionOverlay(canvas)

        // Selected PDF text highlight.
        drawTextSelection(canvas)

        // Freehand lasso trail.
        if (interaction == Interaction.MARQUEE && lassoActive && lassoPoints.size >= 2) {
            val path = Path()
            path.moveTo(lassoPoints[0].x, lassoPoints[0].y)
            for (i in 1 until lassoPoints.size) {
                path.lineTo(lassoPoints[i].x, lassoPoints[i].y)
            }
            selectionStrokePaint.strokeWidth = 1.6f / scale
            selectionStrokePaint.pathEffect = DashPathEffect(floatArrayOf(7f / scale, 5f / scale), 0f)
            canvas.drawPath(path, selectionStrokePaint)
        }
        canvas.restore()

        // Page seams (only in endless mode; they are UI-only and never saved into the PDF).
        if (mode == NoteMode.ENDLESS && showBoundaries) {
            drawBoundaries(canvas, w, h)
        }

        // Eraser cursor.
        val er = eraserCursorScreen
        if (er != null) {
            canvas.drawCircle(er.x, er.y, eraserRadius * scale, eraserRingPaint)
        }

        // Stylus hover cursor.
        val hv = hoverPoint
        if (hv != null && hoverIsStylus && isDrawingTool(tool) && interaction != Interaction.DRAW) {
            canvas.drawCircle(hv.x, hv.y, 5f * density, cursorRingPaint)
            canvas.drawCircle(hv.x, hv.y, 1.8f * density, cursorDotPaint)
        }
    }

    /**
     * Instant stand-in drawn while PDFium rasterises a page: the same dot/line pattern that is
     * baked into endless-note pages, so scrolling or zooming never flashes a blank white sheet.
     */
    private fun drawPaperPlaceholder(canvas: Canvas, r: RectF, page: PageInfo) {
        if (mode != NoteMode.ENDLESS || template == PaperTemplate.BLANK) {
            canvas.drawRect(r, whitePaint)
            return
        }
        canvas.save()
        canvas.clipRect(r)
        canvas.drawRect(r, whitePaint)
        canvas.translate(offsetX, scrollY)
        canvas.scale(scale, scale)
        val top = page.top
        val w = page.width
        val h = page.height
        when (template) {
            PaperTemplate.DOTTED -> {
                val spacing = 22f
                val firstK = ceil((top + 0.5f) / spacing).toInt()
                val lastK = kotlin.math.floor((top + h - 0.5f) / spacing).toInt()
                for (k in firstK..lastK) {
                    val y = k * spacing - top
                    var x = spacing
                    while (x < w - 0.5f) {
                        canvas.drawCircle(x, y, 0.72f, placeholderDotPaint)
                        x += spacing
                    }
                }
            }
            PaperTemplate.LINED -> {
                placeholderLinePaint.color = 0xFFC4C9D1.toInt()
                placeholderLinePaint.strokeWidth = 0.55f
                val spacing = 26f
                val firstK = ceil((top + 0.5f) / spacing).toInt()
                val lastK = kotlin.math.floor((top + h - 0.5f) / spacing).toInt()
                for (k in firstK..lastK) {
                    val y = k * spacing - top
                    canvas.drawLine(0f, y, w, y, placeholderLinePaint)
                }
            }
            PaperTemplate.GRID -> {
                placeholderLinePaint.color = 0xFFCCD1D9.toInt()
                placeholderLinePaint.strokeWidth = 0.5f
                val spacing = 22f
                val firstK = ceil((top + 0.5f) / spacing).toInt()
                val lastK = kotlin.math.floor((top + h - 0.5f) / spacing).toInt()
                for (k in firstK..lastK) {
                    val y = k * spacing - top
                    canvas.drawLine(0f, y, w, y, placeholderLinePaint)
                }
                var x = spacing
                while (x < w - 0.5f) {
                    canvas.drawLine(x, 0f, x, h, placeholderLinePaint)
                    x += spacing
                }
            }
            PaperTemplate.CORNELL_DOTS -> {
                val spacing = CornellLayout.DOT_SPACING
                val firstK = ceil((top + 0.5f) / spacing).toInt()
                val lastK = kotlin.math.floor((top + h - 0.5f) / spacing).toInt()
                for (k in firstK..lastK) {
                    val y = k * spacing - top
                    var x = spacing
                    while (x < w - 0.5f) {
                        canvas.drawCircle(x, y, CornellLayout.DOT_RADIUS, placeholderDotPaint)
                        x += spacing
                    }
                }
                placeholderLinePaint.color = 0xFFA8B0BD.toInt()
                placeholderLinePaint.strokeWidth = 0.8f
                val left = CornellLayout.MARGIN
                val right = w - CornellLayout.MARGIN
                val headerY = CornellLayout.HEADER_BOTTOM
                val summaryY = CornellLayout.summaryDividerY(h)
                canvas.drawLine(left, headerY, right, headerY, placeholderLinePaint)
                canvas.drawLine(left, summaryY, right, summaryY, placeholderLinePaint)
                canvas.drawLine(CornellLayout.CUE_DIVIDER_X, headerY, CornellLayout.CUE_DIVIDER_X, summaryY, placeholderLinePaint)
            }
            PaperTemplate.BLANK -> Unit
        }
        canvas.restore()
    }

    private fun renderSizeFor(page: PageInfo): Pair<Int, Int> {
        val targetW = (page.width * scale).roundToInt()
        var rw = (((targetW + 31) / 32) * 32).coerceIn(256, MAX_RENDER_WIDTH)
        var rh = max(1, (rw * page.height / page.width).roundToInt())
        // Guard against unusually tall/odd PDF pages producing oversized bitmaps.
        val bytes = rw.toLong() * rh * 4L
        if (bytes > MAX_PAGE_BITMAP_BYTES) {
            val factor = kotlin.math.sqrt(MAX_PAGE_BITMAP_BYTES.toDouble() / bytes.toDouble()).toFloat()
            rw = ((rw * factor).toInt() / 32 * 32).coerceIn(256, MAX_RENDER_WIDTH)
            rh = max(1, (rw * page.height / page.width).roundToInt())
        }
        return rw to rh
    }

    private fun bitmapBytesFor(page: PageInfo): Long {
        val (rw, rh) = renderSizeFor(page)
        return rw.toLong() * rh * 4L
    }

    private fun drawAnnotation(canvas: Canvas, ann: NoteAnnotation) {
        when (ann.type) {
            AnnotationType.PEN -> {
                inkPaint.color = ann.color or 0xFF000000.toInt()
                inkPaint.alpha = (ann.opacity.coerceIn(0f, 1f) * 255f).roundToInt()
                inkPaint.strokeWidth = ann.width
                val path = Path()
                for (p in ann.paths) {
                    appendPolylineToPath(path, p)
                }
                canvas.drawPath(path, inkPaint)
            }
            AnnotationType.HIGHLIGHT -> {
                val path = Path()
                for (p in ann.paths) {
                    appendPolylineToPath(path, p)
                }
                drawHighlight(canvas, path, ann.width, ann.color, ann.opacity)
            }
            AnnotationType.UNDERLINE, AnnotationType.STRIKEOUT -> {
                inkPaint.color = ann.color or 0xFF000000.toInt()
                inkPaint.alpha = (ann.opacity.coerceIn(0f, 1f) * 255f).roundToInt()
                inkPaint.strokeWidth = ann.width
                val path = Path()
                for (p in ann.paths) {
                    if (p.size < 2) continue
                    path.moveTo(p.first().x, p.first().y)
                    path.lineTo(p.last().x, p.last().y)
                }
                canvas.drawPath(path, inkPaint)
            }
            AnnotationType.SQUIGGLY -> {
                inkPaint.color = ann.color or 0xFF000000.toInt()
                inkPaint.alpha = (ann.opacity.coerceIn(0f, 1f) * 255f).roundToInt()
                inkPaint.strokeWidth = ann.width
                val path = Path()
                for (p in ann.paths) {
                    if (p.size < 2) continue
                    val wave = Geometry.squigglePoints(p.first(), p.last(), ann.quadHeight)
                    appendPolylineToPath(path, wave, newSubpath = true)
                }
                canvas.drawPath(path, inkPaint)
            }
        }
    }

    private fun drawLivePreview(canvas: Canvas) {
        when (interaction) {
            Interaction.DRAW -> {
                val kind = drawKind ?: return
                if (liveRaw.isEmpty()) return
                val path = buildSmoothPath(liveRaw)
                if (kind == DrawKind.HIGHLIGHT) {
                    drawHighlight(canvas, path, activeWidth, activeColor, Geometry.HIGHLIGHT_OPACITY)
                } else {
                    inkPaint.color = activeColor or 0xFF000000.toInt()
                    inkPaint.alpha = 255
                    inkPaint.strokeWidth = activeWidth
                    canvas.drawPath(path, inkPaint)
                }
            }
            Interaction.MARKUP -> {
                val start = liveStart ?: return
                val end = liveEnd ?: return
                val (a, b) = Geometry.normalizeLeftToRight(start, end)
                if (hypot(b.x - a.x, b.y - a.y) < 1.5f) return
                if (drawKind == DrawKind.STRAIGHT_HIGHLIGHT) {
                    val path = Path()
                    path.moveTo(a.x, a.y)
                    path.lineTo(b.x, b.y)
                    drawHighlight(canvas, path, activeWidth, activeColor, Geometry.HIGHLIGHT_OPACITY)
                    return
                }
                inkPaint.color = activeColor or 0xFF000000.toInt()
                inkPaint.alpha = 255
                inkPaint.strokeWidth = activeWidth
                val path = Path()
                when (activeTool) {
                    Tool.UNDERLINE, Tool.STRIKEOUT -> {
                        path.moveTo(a.x, a.y)
                        path.lineTo(b.x, b.y)
                    }
                    Tool.SQUIGGLY -> {
                        val wave = Geometry.squigglePoints(a, b, Geometry.MARKUP_QUAD_HEIGHT)
                        appendPolylineToPath(path, wave, newSubpath = true)
                    }
                    else -> return
                }
                canvas.drawPath(path, inkPaint)
            }
            else -> Unit
        }
    }

    private fun drawBoundaries(canvas: Canvas, w: Float, h: Float) {
        if (metrics.pages.size <= 1) return
        val page = metrics.pages[0]
        val left = offsetX + page.left * scale
        val right = offsetX + page.right * scale
        for (i in 1 until metrics.pages.size) {
            val seamY = scrollY + metrics.pages[i].top * scale
            if (seamY < -40f * density || seamY > h + 40f * density) continue
            canvas.drawLine(left, seamY, right, seamY, boundaryPaint)

            val label = "PAGE ${i + 1}"
            val textWidth = boundaryTextPaint.measureText(label)
            val padH = 10f * density
            val chipW = textWidth + padH * 2
            val chipH = 21f * density
            val cx = (left + right) / 2f
            val rect = RectF(cx - chipW / 2f, seamY - chipH / 2f, cx + chipW / 2f, seamY + chipH / 2f)
            canvas.drawRoundRect(rect, chipH / 2f, chipH / 2f, boundaryChipFill)
            canvas.drawRoundRect(rect, chipH / 2f, chipH / 2f, boundaryChipStroke)
            val baseline = rect.centerY() - (boundaryTextPaint.descent() + boundaryTextPaint.ascent()) / 2f
            canvas.drawText(label, cx, baseline, boundaryTextPaint)
        }
    }

    private fun drawHighlight(canvas: Canvas, path: Path, width: Float, color: Int, opacity: Float) {
        highlightPaint.color = color or 0xFF000000.toInt()
        highlightPaint.alpha = (opacity.coerceIn(0f, 1f) * 255f).roundToInt()
        highlightPaint.strokeWidth = width
        canvas.drawPath(path, highlightPaint)
    }

    private fun appendPolylineToPath(path: Path, points: List<Pt>, newSubpath: Boolean = true) {
        if (points.isEmpty()) return
        if (newSubpath) path.moveTo(points[0].x, points[0].y)
        if (points.size == 1) {
            path.lineTo(points[0].x + 0.01f, points[0].y)
            return
        }
        for (i in 1 until points.size) {
            path.lineTo(points[i].x, points[i].y)
        }
    }

    // ================================================================ touch handling

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val tt = event.getToolType(0)
            // Stylus streams are handled directly; historical samples are read in onMove.
            if (tt == MotionEvent.TOOL_TYPE_STYLUS || tt == MotionEvent.TOOL_TYPE_ERASER) {
                // Kept as a hook for future low-latency tuning.
            }
        }
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                val tt = event.getToolType(0)
                hoverIsStylus = tt == MotionEvent.TOOL_TYPE_STYLUS || tt == MotionEvent.TOOL_TYPE_ERASER
                if (hoverIsStylus) {
                    palmGuardUntil = max(palmGuardUntil, SystemClock.uptimeMillis() + PALM_GUARD_MS)
                    hoverPoint = Pt(event.x, event.y)
                } else {
                    hoverPoint = null
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                hoverPoint = null
                invalidate()
                return true
            }
        }
        return super.dispatchHoverEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        when (action) {
            MotionEvent.ACTION_DOWN -> onDown(event)
            MotionEvent.ACTION_POINTER_DOWN -> onPointerDown(event)
            MotionEvent.ACTION_MOVE -> onMove(event)
            MotionEvent.ACTION_POINTER_UP -> onPointerUp(event)
            MotionEvent.ACTION_UP -> onUp(event)
            MotionEvent.ACTION_CANCEL -> onCancel()
        }
        return true
    }

    private fun isStylusEvent(event: MotionEvent): Boolean {
        if (event.isFromSource(InputDevice.SOURCE_STYLUS)) return true
        for (i in 0 until event.pointerCount) {
            val tt = event.getToolType(i)
            if (tt == MotionEvent.TOOL_TYPE_STYLUS || tt == MotionEvent.TOOL_TYPE_ERASER) return true
        }
        return false
    }

    private fun onDown(event: MotionEvent) {
        abortFling()
        hoverPoint = null
        val now = SystemClock.uptimeMillis()
        val idx = event.actionIndex
        val toolType = event.getToolType(idx)
        val isStylus = toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER ||
            event.isFromSource(InputDevice.SOURCE_STYLUS)
        if (isStylus) {
            // The pen always wins: drop any finger gesture or uncommitted finger mark in progress.
            if (interaction != Interaction.NONE) cancelInteraction()
            stylusDown = true
            activeSourceStylus = true
            palmGuardUntil = now + PALM_GUARD_MS
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                requestUnbufferedDispatch(InputDevice.SOURCE_CLASS_POINTER)
            }
            activePointerId = event.getPointerId(idx)
            activeFromFinger = false
            val buttonErase = stylusButtonErases &&
                (event.buttonState and com.zumi.notes.input.SamsungSpenTouch.STYLUS_BUTTON_MASK) != 0
            val effective = if (toolType == MotionEvent.TOOL_TYPE_ERASER || buttonErase) Tool.ERASER else tool
            startPrimaryAction(contentPoint(event.getX(idx), event.getY(idx)), effective)
        } else {
            // A palm or finger touching while the pen is down or hovering is ignored completely.
            if (stylusDown || (hoverPoint != null && hoverIsStylus)) return
            activeSourceStylus = false
            if (twoFingerOnly) {
                // S Pen-safe mode: a single finger never moves, zooms or selects the page.
                startPanZoom(event, blockSingleFinger = true)
            } else if (now < palmGuardUntil) {
                startPanZoom(event)
            } else if (tool == Tool.SELECT || tool == Tool.TEXT) {
                activePointerId = event.getPointerId(idx)
                activeFromFinger = true
                startPrimaryAction(contentPoint(event.getX(idx), event.getY(idx)), tool)
            } else if (drawWithFinger) {
                activePointerId = event.getPointerId(idx)
                activeFromFinger = true
                startPrimaryAction(contentPoint(event.getX(idx), event.getY(idx)), tool)
            } else {
                startPanZoom(event)
            }
        }
    }

    private fun onPointerDown(event: MotionEvent) {
        if (activeSourceStylus && !isStylusEvent(event)) return
        if (interaction == Interaction.PAN_ZOOM) {
            velocityTracker?.addMovement(event)
            lastCentroid = null
            lastSpan = 0f
            lastPointerCount = event.pointerCount
            capturePinchBaseline(event)
            gestureHadMulti = true
            return
        }
        val activeIdx = event.findPointerIndex(activePointerId)
        val activeIsFinger = activeIdx >= 0 && !isStylusPointer(event, activeIdx)
        if (activeIsFinger && (interaction == Interaction.DRAW || interaction == Interaction.MARKUP || interaction == Interaction.ERASE)) {
            // A second finger means pinch/pan, not drawing: discard the in-progress mark.
            cancelFingerAction()
            startPanZoom(event)
        }
        // Stylus drawing: extra fingers are palms and are ignored.
    }

    private fun onMove(event: MotionEvent) {
        if (activeSourceStylus && !isStylusEvent(event)) return
        if (!activeSourceStylus && isStylusEvent(event)) return
        when (interaction) {
            Interaction.PAN_ZOOM -> handlePanZoomMove(event)
            Interaction.DRAW, Interaction.MARKUP -> handleDrawMove(event)
            Interaction.ERASE -> handleEraseMove(event)
            Interaction.MARQUEE -> handleMarqueeMove(event)
            Interaction.MOVE_SELECTION -> handleMoveSelection(event)
            Interaction.SCALE_SELECTION -> handleScaleMove(event)
            Interaction.ROTATE_SELECTION -> handleRotateMove(event)
            Interaction.TEXT_SELECT -> handleTextSelectMove(event)
            Interaction.NONE -> Unit
        }
    }

    private fun onPointerUp(event: MotionEvent) {
        if (activeSourceStylus && !isStylusEvent(event)) return
        if (interaction == Interaction.PAN_ZOOM) {
            lastCentroid = null
            lastSpan = 0f
            lastPointerCount = event.pointerCount - 1
            pinchBaselineValid = false
            gestureHadMulti = true
            velocityTracker?.addMovement(event)
            return
        }
        val idx = event.actionIndex
        if (event.getPointerId(idx) == activePointerId) {
            when (interaction) {
                Interaction.DRAW, Interaction.MARKUP -> finishStroke()
                Interaction.ERASE -> finishErase()
                Interaction.MARQUEE -> finishMarquee()
                Interaction.MOVE_SELECTION -> finishMoveSelection()
                Interaction.SCALE_SELECTION, Interaction.ROTATE_SELECTION -> finishTransformSelection()
                Interaction.TEXT_SELECT -> finishTextSelect()
                else -> Unit
            }
            val wasStylus = stylusDown
            activePointerId = MotionEvent.INVALID_POINTER_ID
            interaction = Interaction.NONE
            if (wasStylus) {
                stylusDown = false
                palmGuardUntil = SystemClock.uptimeMillis() + PALM_GUARD_MS
            }
            invalidate()
        }
    }

    private fun onUp(event: MotionEvent) {
        if (activeSourceStylus && !isStylusEvent(event)) return
        if (!activeSourceStylus && isStylusEvent(event)) return
        when (interaction) {
            Interaction.PAN_ZOOM -> {
                if (!gestureHadMulti && panSlopReached && !gestureBlockSingleFinger && event.pointerCount <= 1) {
                    maybeFling(event)
                }
                endPanZoom()
                if (suppressPageRendering) {
                    suppressPageRendering = false
                    invalidate()
                }
            }
            Interaction.DRAW, Interaction.MARKUP -> finishStroke()
            Interaction.ERASE -> finishErase()
            Interaction.MARQUEE -> finishMarquee()
            Interaction.MOVE_SELECTION -> finishMoveSelection()
            Interaction.SCALE_SELECTION, Interaction.ROTATE_SELECTION -> finishTransformSelection()
            Interaction.TEXT_SELECT -> finishTextSelect()
            else -> Unit
        }
        if (stylusDown) {
            stylusDown = false
            palmGuardUntil = SystemClock.uptimeMillis() + PALM_GUARD_MS
        }
        activePointerId = MotionEvent.INVALID_POINTER_ID
        interaction = Interaction.NONE
        activeFromFinger = false
        activeSourceStylus = false
        eraserCursorScreen = null
        overscrollPull = 0f
        invalidate()
    }

    private fun onCancel() {
        when (interaction) {
            Interaction.DRAW, Interaction.MARKUP -> clearLiveStroke()
            Interaction.ERASE -> finishErase()
            else -> Unit
        }
        endPanZoom()
        if (stylusDown) {
            stylusDown = false
            palmGuardUntil = SystemClock.uptimeMillis() + PALM_GUARD_MS
        }
        interaction = Interaction.NONE
        activePointerId = MotionEvent.INVALID_POINTER_ID
        activeFromFinger = false
        activeSourceStylus = false
        eraserCursor = null
        eraserCursorScreen = null
        lassoActive = false
        lassoPoints.clear()
        moveOrigin = null
        moveStartFrame = null
        textSelecting = false
        clearTransformState()
        overscrollPull = 0f
        suppressPageRendering = false
        invalidate()
    }

    private fun cancelInteraction() {
        clearLiveStroke()
        eraserCursor = null
        eraserCursorScreen = null
        lassoActive = false
        lassoPoints.clear()
        moveOrigin = null
        moveStartFrame = null
        textSelecting = false
        clearTransformState()
        endPanZoom()
        interaction = Interaction.NONE
        activePointerId = MotionEvent.INVALID_POINTER_ID
        activeFromFinger = false
        activeSourceStylus = false
        suppressPageRendering = false
        invalidate()
    }

    private fun isStylusPointer(event: MotionEvent, index: Int): Boolean {
        val tt = event.getToolType(index)
        return tt == MotionEvent.TOOL_TYPE_STYLUS || tt == MotionEvent.TOOL_TYPE_ERASER
    }

    // ================================================================ pan / zoom

    private fun startPanZoom(event: MotionEvent, blockSingleFinger: Boolean = false) {
        abortFling()
        interaction = Interaction.PAN_ZOOM
        lastCentroid = null
        lastSpan = 0f
        lastPointerCount = event.pointerCount
        gestureHadMulti = event.pointerCount > 1
        gestureBlockSingleFinger = blockSingleFinger
        panSlopReached = event.pointerCount > 1
        slopAccum = 0f
        pinchBaselineValid = false
        pinchBaselineSpan = 0f
        pinchBaselineScale = scale
        if (event.pointerCount >= 2) capturePinchBaseline(event)
        overscrollPull = 0f
        suppressPageRendering = false
        velocityTracker?.recycle()
        velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }
    }

    private fun capturePinchBaseline(event: MotionEvent) {
        if (event.pointerCount >= 2) {
            val sp = hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1))
            if (sp > 0f) {
                pinchBaselineValid = true
                pinchBaselineSpan = sp
                pinchBaselineScale = scale
            } else {
                pinchBaselineValid = false
            }
        } else {
            pinchBaselineValid = false
        }
    }

    private fun endPanZoom() {
        velocityTracker?.recycle()
        velocityTracker = null
        lastCentroid = null
        lastSpan = 0f
        lastPointerCount = 0
        gestureHadMulti = false
        gestureBlockSingleFinger = false
        panSlopReached = false
        slopAccum = 0f
        pinchBaselineValid = false
        pinchBaselineSpan = 0f
    }

    private fun handlePanZoomMove(event: MotionEvent) {
        velocityTracker?.addMovement(event)
        val count = event.pointerCount
        if (count == 0) return
        var sx = 0f
        var sy = 0f
        for (i in 0 until count) {
            sx += event.getX(i)
            sy += event.getY(i)
        }
        val cx = sx / count
        val cy = sy / count
        var span = 0f
        if (count >= 2) {
            span = hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1))
        }
        if (count < 2 && gestureBlockSingleFinger) {
            // Two-finger navigation mode: ignore single-finger movement entirely.
            lastCentroid = Pt(cx, cy)
            lastSpan = 0f
            lastPointerCount = count
            return
        }
        if (count >= 2) {
            panSlopReached = true
            if (!pinchBaselineValid && span > 0f) {
                // Anchor pinch scaling to the span when both fingers first touched down, with
                // a dead zone around it. Small span changes while two-finger scrolling must not
                // trigger zoom.
                pinchBaselineValid = true
                pinchBaselineSpan = span
                pinchBaselineScale = scale
            }
            if (!suppressPageRendering) {
                // Don't queue PDFium renders at every intermediate pinch scale; keep showing
                // the cached bitmaps and render once the gesture settles.
                suppressPageRendering = true
                renderer.clearPending()
            }
        } else {
            pinchBaselineValid = false
        }
        val prevC = lastCentroid
        val prevSpan = lastSpan
        if (prevC != null && lastPointerCount == count) {
            val dx = cx - prevC.x
            val dy = cy - prevC.y
            if (count == 1 && !panSlopReached) {
                slopAccum += hypot(dx, dy)
                if (slopAccum < touchSlopPx) {
                    lastCentroid = Pt(cx, cy)
                    lastSpan = span
                    lastPointerCount = count
                    return
                }
                panSlopReached = true
            }
            if (count >= 2 && span > 0f && pinchBaselineValid) {
                val spanDelta = span - pinchBaselineSpan
                val threshold = max(PINCH_MIN_SPAN_DELTA_DP * density, pinchBaselineSpan * PINCH_SPAN_DEADZONE_FRACTION)
                if (abs(spanDelta) > threshold) {
                    // Start zooming from the edge of the dead zone so it engages smoothly and
                    // every event computes an absolute target scale (no compounding drift).
                    val sign = if (spanDelta > 0f) 1f else -1f
                    val effectiveDelta = spanDelta - sign * threshold
                    val targetScale = pinchBaselineScale * (pinchBaselineSpan + effectiveDelta) / pinchBaselineSpan
                    val factor = targetScale / scale
                    zoomAt(cx, cy, factor)
                } else if (abs(scale - pinchBaselineScale) > 0.0001f) {
                    zoomAt(cx, cy, pinchBaselineScale / scale)
                }
                panBy(dx, dy, fromPinch = true)
            } else {
                panBy(dx, dy, fromPinch = false)
            }
        }
        lastCentroid = Pt(cx, cy)
        lastSpan = span
        lastPointerCount = count
        emitPageIfChanged()
        invalidate()
    }

    private fun panBy(dx: Float, dy: Float, fromPinch: Boolean) {
        offsetX += dx
        val oldScroll = scrollY
        scrollY = (scrollY + dy).coerceIn(-maxScroll(), 0f)
        val consumed = scrollY - oldScroll
        val leftoverY = dy - consumed
        if (!fromPinch && leftoverY < -0.5f && mode == NoteMode.ENDLESS) {
            // Dragging past the bottom edge of the last page materialises the next page.
            overscrollPull += -leftoverY
            if (overscrollPull >= extendThresholdPx()) {
                val pull = overscrollPull
                overscrollPull = 0f
                val beforeCount = metrics.pages.size
                extendPage()
                if (metrics.pages.size > beforeCount) {
                    // Carry the whole accumulated drag into the new page so the sheet follows
                    // the finger instead of jumping by just the last event's delta.
                    scrollY = (scrollY - pull).coerceIn(-maxScroll(), 0f)
                }
            }
        } else if (leftoverY > 0.5f || fromPinch) {
            overscrollPull = 0f
        }
        clampOffsets()
    }

    private fun extendThresholdPx(): Float = 64f * density

    private fun zoomAt(fx: Float, fy: Float, factor: Float) {
        val cw = metrics.contentWidth
        if (cw <= 0f) return
        val minScale = width / cw
        val maxScale = minScale * 8f
        val newScale = (scale * factor).coerceIn(minScale, maxScale)
        if (abs(newScale - scale) < 0.0001f) return
        val contentX = (fx - offsetX) / scale
        val contentY = (fy - scrollY) / scale
        scale = newScale
        offsetX = fx - contentX * scale
        scrollY = fy - contentY * scale
        clampOffsets()
        emitPageIfChanged()
        invalidate()
    }

    private fun maybeFling(event: MotionEvent) {
        val vt = velocityTracker ?: return
        vt.addMovement(event)
        vt.computeCurrentVelocity(1000)
        val vx = vt.xVelocity
        val vy = vt.yVelocity
        val minVel = 120f * density
        if (abs(vx) < minVel && abs(vy) < minVel) return
        val scaledW = metrics.contentWidth * scale
        val minX = if (scaledW <= width) offsetX.roundToInt() else (width - scaledW).roundToInt()
        val maxX = if (scaledW <= width) offsetX.roundToInt() else 0
        val maxScroll = maxScroll().roundToInt().coerceAtLeast(0)
        scroller.fling(
            offsetX.roundToInt(), scrollY.roundToInt(),
            vx.roundToInt(), vy.roundToInt(),
            minX, maxX, -maxScroll, 0,
        )
        postInvalidateOnAnimation()
    }

    private fun abortFling() {
        if (!scroller.isFinished) scroller.abortAnimation()
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            offsetX = scroller.currX.toFloat()
            scrollY = scroller.currY.toFloat()
            clampOffsets()
            emitPageIfChanged()
            postInvalidateOnAnimation()
        }
    }

    // ================================================================ primary actions

    private fun startPrimaryAction(p: Pt, effectiveTool: Tool) {
        activeTool = effectiveTool
        when (effectiveTool) {
            Tool.PEN, Tool.HIGHLIGHTER, Tool.UNDERLINE, Tool.STRIKEOUT, Tool.SQUIGGLY -> {
                if (!isPointOnPage(p)) return
                val page = metrics.pages.getOrNull(pageForPoint(p)) ?: return
                val cp = Pt(p.x.coerceIn(page.left, page.right), p.y.coerceIn(page.top, page.bottom))
                ensurePageForWriting(cp.y)
                clearSelection()
                preActionSnapshot = ArrayList(annotations)
                historyPushedInAction = false
                activePage = page
                activeSid = Geometry.newSid()
                liveRaw.clear()
                liveStart = cp
                liveEnd = cp
                liveRaw.add(cp)
                drawKind = when {
                    effectiveTool == Tool.PEN -> DrawKind.PEN
                    effectiveTool == Tool.HIGHLIGHTER && straightHighlight -> DrawKind.STRAIGHT_HIGHLIGHT
                    effectiveTool == Tool.HIGHLIGHTER -> DrawKind.HIGHLIGHT
                    else -> DrawKind.MARKUP
                }
                interaction = if (drawKind == DrawKind.MARKUP || drawKind == DrawKind.STRAIGHT_HIGHLIGHT) {
                    Interaction.MARKUP
                } else {
                    Interaction.DRAW
                }
                invalidate()
            }
            Tool.ERASER -> beginErase(p)
            Tool.SELECT -> beginSelect(p)
            Tool.TEXT -> beginTextSelect(p)
        }
    }

    // ================================================================ drawing

    private fun handleDrawMove(event: MotionEvent) {
        val idx = event.findPointerIndex(activePointerId)
        if (idx < 0) return
        val kind = drawKind ?: return
        if (kind == DrawKind.MARKUP || kind == DrawKind.STRAIGHT_HIGHLIGHT) {
            val p = contentPoint(event.getX(idx), event.getY(idx))
            val page = activePage ?: metrics.pages.getOrNull(pageForPoint(liveStart ?: p)) ?: metrics.pages.firstOrNull() ?: return
            val clamped = Pt(
                p.x.coerceIn(page.left, page.right),
                if (mode == NoteMode.PAGED || kind == DrawKind.STRAIGHT_HIGHLIGHT) {
                    p.y.coerceIn(page.top, page.bottom)
                } else {
                    p.y
                },
            )
            liveEnd = clamped
            invalidate()
            return
        }
        val history = event.historySize
        for (h in 0 until history) {
            addRawPoint(contentPoint(event.getHistoricalX(idx, h), event.getHistoricalY(idx, h)))
        }
        addRawPoint(contentPoint(event.getX(idx), event.getY(idx)))
        invalidate()
    }

    private fun addRawPoint(raw: Pt) {
        val last = liveRaw.lastOrNull()
        if (last != null) {
            val d = hypot(raw.x - last.x, raw.y - last.y)
            if (d < MIN_POINT_DISTANCE) return
        }
        val contentW = metrics.contentWidth
        val page = activePage
        val p = if (mode == NoteMode.PAGED && page != null) {
            Pt(raw.x.coerceIn(page.left, page.right), raw.y.coerceIn(page.top, page.bottom))
        } else {
            Pt(raw.x.coerceIn(0f, contentW), raw.y.coerceAtLeast(0f))
        }
        val last2 = liveRaw.lastOrNull()
        if (last2 != null && hypot(p.x - last2.x, p.y - last2.y) < MIN_POINT_DISTANCE) return
        liveRaw.add(p)
        if (mode == NoteMode.ENDLESS) ensurePageForWriting(p.y)
    }

    private fun finishStroke() {
        val kind = drawKind
        val sid = activeSid
        val snapshot = preActionSnapshot
        if (kind == null || sid == null || snapshot == null) {
            clearLiveStroke()
            return
        }
        when (kind) {
            DrawKind.PEN, DrawKind.HIGHLIGHT -> {
                if (liveRaw.isEmpty()) {
                    clearLiveStroke()
                    return
                }
                val points = resampleSmooth(liveRaw)
                val stored = if (points.size <= 1) {
                    val p = points.firstOrNull() ?: liveRaw.first()
                    listOf(p, Pt(p.x + 0.02f, p.y))
                } else points
                val type = if (kind == DrawKind.HIGHLIGHT) AnnotationType.HIGHLIGHT else AnnotationType.PEN
                val opacity = if (type == AnnotationType.HIGHLIGHT) Geometry.HIGHLIGHT_OPACITY else 1f
                val ann = NoteAnnotation(
                    id = nextId++, sid = sid, type = type, color = activeColor, opacity = opacity,
                    width = activeWidth, paths = listOf(stored),
                )
                undoStack.addLast(snapshot)
                if (undoStack.size > 60) undoStack.removeFirst()
                redoStack.clear()
                annotations.add(ann)
                markDirty()
            }
            DrawKind.STRAIGHT_HIGHLIGHT -> {
                val start = liveStart
                val end = liveEnd
                if (start != null && end != null) {
                    val (a, b) = Geometry.normalizeLeftToRight(start, end)
                    if (hypot(b.x - a.x, b.y - a.y) >= 3f) {
                        val ann = NoteAnnotation(
                            id = nextId++, sid = sid, type = AnnotationType.HIGHLIGHT,
                            color = activeColor, opacity = Geometry.HIGHLIGHT_OPACITY,
                            width = activeWidth, paths = listOf(listOf(a, b)),
                        )
                        undoStack.addLast(snapshot)
                        if (undoStack.size > 60) undoStack.removeFirst()
                        redoStack.clear()
                        annotations.add(ann)
                        markDirty()
                    }
                }
            }
            DrawKind.MARKUP -> {
                val start = liveStart
                val end = liveEnd
                if (start != null && end != null) {
                    val (a, b) = Geometry.normalizeLeftToRight(start, end)
                    if (hypot(b.x - a.x, b.y - a.y) >= 3f) {
                        val type = when (activeTool) {
                            Tool.UNDERLINE -> AnnotationType.UNDERLINE
                            Tool.STRIKEOUT -> AnnotationType.STRIKEOUT
                            else -> AnnotationType.SQUIGGLY
                        }
                        val ann = NoteAnnotation(
                            id = nextId++, sid = sid, type = type, color = activeColor, opacity = 1f,
                            width = activeWidth, paths = listOf(listOf(a, b)),
                            quadHeight = Geometry.MARKUP_QUAD_HEIGHT,
                        )
                        undoStack.addLast(snapshot)
                        if (undoStack.size > 60) undoStack.removeFirst()
                        redoStack.clear()
                        annotations.add(ann)
                        markDirty()
                    }
                }
            }
        }
        clearLiveStroke()
        emitUi()
        invalidate()
    }

    private fun clearLiveStroke() {
        drawKind = null
        activeSid = null
        activePage = null
        preActionSnapshot = null
        historyPushedInAction = false
        liveRaw.clear()
        liveStart = null
        liveEnd = null
    }

    private fun cancelFingerAction() {
        clearLiveStroke()
        eraserCursor = null
        eraserCursorScreen = null
        eraserSnapshot = null
        eraserLast = null
        invalidate()
    }

    private fun buildSmoothPath(points: List<Pt>): Path {
        val path = Path()
        if (points.isEmpty()) return path
        path.moveTo(points[0].x, points[0].y)
        if (points.size == 1) {
            path.lineTo(points[0].x + 0.01f, points[0].y)
            return path
        }
        val n = points.size
        for (i in 0 until n - 1) {
            val p0 = points[(i - 1).coerceAtLeast(0)]
            val p1 = points[i]
            val p2 = points[i + 1]
            val p3 = points[(i + 2).coerceAtMost(n - 1)]
            val c1x = p1.x + (p2.x - p0.x) / 6f
            val c1y = p1.y + (p2.y - p0.y) / 6f
            val c2x = p2.x - (p3.x - p1.x) / 6f
            val c2y = p2.y - (p3.y - p1.y) / 6f
            path.cubicTo(c1x, c1y, c2x, c2y, p2.x, p2.y)
        }
        return path
    }

    /** Resamples the Catmull-Rom curve through [points] into a dense polyline. */
    private fun resampleSmooth(points: List<Pt>, step: Float = 1.1f): List<Pt> {
        if (points.size <= 1) return points.toList()
        val out = ArrayList<Pt>(points.size * 4)
        out.add(points[0])
        val n = points.size
        for (i in 0 until n - 1) {
            val p0 = points[(i - 1).coerceAtLeast(0)]
            val p1 = points[i]
            val p2 = points[i + 1]
            val p3 = points[(i + 2).coerceAtMost(n - 1)]
            val c1x = p1.x + (p2.x - p0.x) / 6f
            val c1y = p1.y + (p2.y - p0.y) / 6f
            val c2x = p2.x - (p3.x - p1.x) / 6f
            val c2y = p2.y - (p3.y - p1.y) / 6f
            val approxLen = hypot(p2.x - p1.x, p2.y - p1.y) + 0.3f * (hypot(c1x - p1.x, c1y - p1.y) + hypot(c2x - p2.x, c2y - p2.y))
            val steps = ceil(approxLen / step).toInt().coerceIn(1, 48)
            for (s in 1..steps) {
                val t = s.toFloat() / steps
                val mt = 1f - t
                val x = mt * mt * mt * p1.x + 3f * mt * mt * t * c1x + 3f * mt * t * t * c2x + t * t * t * p2.x
                val y = mt * mt * mt * p1.y + 3f * mt * mt * t * c1y + 3f * mt * t * t * c2y + t * t * t * p2.y
                val last = out.last()
                if (hypot(x - last.x, y - last.y) >= 0.05f) out.add(Pt(x, y))
            }
        }
        return out
    }

    // ================================================================ eraser

    private fun beginErase(p: Pt) {
        eraserSnapshot = ArrayList(annotations)
        eraserLast = p
        eraserCursor = p
        eraserCursorScreen = Pt(offsetX + p.x * scale, scrollY + p.y * scale)
        historyPushedInAction = false
        interaction = Interaction.ERASE
        eraseAt(p)
        invalidate()
    }

    private fun handleEraseMove(event: MotionEvent) {
        val idx = event.findPointerIndex(activePointerId)
        if (idx < 0) return
        val p = contentPoint(event.getX(idx), event.getY(idx))
        eraserCursorScreen = Pt(event.getX(idx), event.getY(idx))
        val last = eraserLast
        if (last != null) {
            val dist = hypot(p.x - last.x, p.y - last.y)
            val steps = max(1, ceil(dist / (eraserRadius * 0.5f)).toInt())
            for (s in 1..steps) {
                val t = s.toFloat() / steps
                eraseAt(Pt(last.x + (p.x - last.x) * t, last.y + (p.y - last.y) * t))
            }
        } else {
            eraseAt(p)
        }
        eraserLast = p
        eraserCursor = p
        invalidate()
    }

    private fun eraseAt(p: Pt) {
        var changed = false
        val it = annotations.iterator()
        val removedSids = HashSet<String>()
        while (it.hasNext()) {
            val ann = it.next()
            if (ann.sid in removedSids) {
                it.remove()
                changed = true
                continue
            }
            val tol = eraserRadius + ann.width / 2f
            var hit = false
            if (ann.isMarkup) {
                // Markup annotations are selected/erased by their bounding band around the line.
                val b = ann.bounds()
                val bl = b.left + ann.width / 2f
                val br = b.right - ann.width / 2f
                if (p.x >= bl - eraserRadius && p.x <= br + eraserRadius && p.y >= b.top && p.y <= b.bottom) {
                    for (path in ann.paths) {
                        if (path.size >= 2) {
                            val d = Geometry.distanceToSegment(p, path.first(), path.last())
                            if (d <= eraserRadius + ann.quadHeight * 0.6f) {
                                hit = true
                                break
                            }
                        }
                    }
                }
            } else {
                for (path in ann.paths) {
                    if (Geometry.distanceToPolyline(p, path) <= tol) {
                        hit = true
                        break
                    }
                }
            }
            if (hit) {
                removedSids.add(ann.sid)
                it.remove()
                changed = true
            }
        }
        if (changed) {
            if (!historyPushedInAction) {
                eraserSnapshot?.let { snap ->
                    undoStack.addLast(snap)
                    if (undoStack.size > 60) undoStack.removeFirst()
                    redoStack.clear()
                }
                historyPushedInAction = true
            }
            markDirty()
            emitUi()
        }
        pruneSelection()
    }

    private fun finishErase() {
        eraserSnapshot = null
        eraserLast = null
        eraserCursor = null
        eraserCursorScreen = null
        historyPushedInAction = false
        invalidate()
    }

    // ================================================================ selection

    private fun beginSelect(p: Pt) {
        val selBounds = selectionBounds()
        val frame = ensureSelectionFrame()
        if (selectedSids.isNotEmpty() && selBounds != null && frame != null) {
            val w = frame.halfW + SELECTION_PAD
            val h = frame.halfH + SELECTION_PAD
            val gap = 28f * density / scale
            val dx = p.x - frame.cx
            val dy = p.y - frame.cy
            val c = cos(frame.rotation)
            val s = sin(frame.rotation)
            val lx = dx * c + dy * s
            val ly = -dx * s + dy * c
            val handles = listOf(
                TransformHandle.CORNER_TL to Pt(-w, -h),
                TransformHandle.CORNER_TR to Pt(w, -h),
                TransformHandle.CORNER_BR to Pt(w, h),
                TransformHandle.CORNER_BL to Pt(-w, h),
                TransformHandle.EDGE_LEFT to Pt(-w, 0f),
                TransformHandle.EDGE_RIGHT to Pt(w, 0f),
                TransformHandle.EDGE_TOP to Pt(0f, -h),
                TransformHandle.EDGE_BOTTOM to Pt(0f, h),
                TransformHandle.ROTATE to Pt(0f, -h - gap),
            )
            val hitRadius = 22f * density / scale
            var bestHandle: TransformHandle? = null
            var bestDist = Float.MAX_VALUE
            for ((handle, hp) in handles) {
                val d = hypot(lx - hp.x, ly - hp.y)
                if (d <= hitRadius && d < bestDist) {
                    bestDist = d
                    bestHandle = handle
                }
            }
            if (bestHandle == TransformHandle.ROTATE) {
                startRotateSelection(frame, p)
                return
            }
            if (bestHandle != null) {
                startScaleSelection(bestHandle, frame, p)
                return
            }
            val pad = 10f / scale
            if (lx >= -w - pad && lx <= w + pad && ly >= -h - pad && ly <= h + pad) {
                moveOrigin = ArrayList(annotations)
                moveStart = p
                moveOriginBounds = selBounds
                moveStartFrame = frame
                moveApplied = false
                interaction = Interaction.MOVE_SELECTION
                return
            }
        }
        lassoPoints.clear()
        lassoPoints.add(p)
        lassoActive = true
        interaction = Interaction.MARQUEE
        invalidate()
    }

    private fun beginTextSelect(p: Pt) {
        clearSelection()
        val idx = textCharAt(p)
        textSelectAnchor = idx
        textSelectCursor = idx
        textSelecting = idx >= 0
        interaction = Interaction.TEXT_SELECT
        emitUi()
        invalidate()
    }

    private fun textCharAt(p: Pt): Int {
        if (textChars.isEmpty()) return -1
        val tol = 14f * density / scale
        var bestLine = -1
        var bestLineDy = Float.MAX_VALUE
        var lineStart = 0
        val lineStarts = IntArray(textLines.size)
        for ((li, line) in textLines.withIndex()) {
            lineStarts[li] = lineStart
            if (line.chars.isNotEmpty()) {
                val dy = when {
                    p.y < line.top -> line.top - p.y
                    p.y > line.bottom -> p.y - line.bottom
                    else -> 0f
                }
                if (dy < bestLineDy) {
                    bestLineDy = dy
                    bestLine = li
                }
            }
            lineStart += line.chars.size
        }
        if (bestLine >= 0 && bestLineDy <= tol) {
            val line = textLines[bestLine]
            val startIdx = lineStarts[bestLine]
            var chosen = -1
            var chosenDx = Float.MAX_VALUE
            for (k in line.chars.indices) {
                val c = line.chars[k]
                if (p.x >= c.left && p.x <= c.right) return startIdx + k
                val dx = when {
                    p.x < c.left -> c.left - p.x
                    p.x > c.right -> p.x - c.right
                    else -> 0f
                }
                if (dx < chosenDx) {
                    chosenDx = dx
                    chosen = startIdx + k
                }
            }
            if (chosen >= 0) return chosen
        }
        var best = -1
        var bestDist = Float.MAX_VALUE
        for (i in textChars.indices) {
            val c = textChars[i].ch
            val dx = when {
                p.x < c.left -> c.left - p.x
                p.x > c.right -> p.x - c.right
                else -> 0f
            }
            val dy = when {
                p.y < c.top -> c.top - p.y
                p.y > c.bottom -> p.y - c.bottom
                else -> 0f
            }
            val d = hypot(dx, dy)
            if (d < bestDist) {
                bestDist = d
                best = i
            }
        }
        return if (bestDist <= tol * 1.5f) best else -1
    }

    private fun handleTextSelectMove(event: MotionEvent) {
        val idx = event.findPointerIndex(activePointerId)
        if (idx < 0) return
        val hit = textCharAt(contentPoint(event.getX(idx), event.getY(idx)))
        if (hit < 0) return
        if (textSelectAnchor < 0) {
            textSelectAnchor = hit
            textSelectCursor = hit
            textSelecting = true
            emitUi()
            invalidate()
            return
        }
        if (textSelectCursor != hit) {
            textSelectCursor = hit
            emitUi()
            invalidate()
        }
    }

    private fun finishTextSelect() {
        textSelecting = false
        if (textSelectAnchor < 0 || textSelectCursor < 0) {
            textSelectAnchor = -1
            textSelectCursor = -1
        }
        emitUi()
        invalidate()
    }

    private fun drawTextSelection(canvas: Canvas) {
        val range = textSelectionRange() ?: return
        var i = range.first
        while (i <= range.last) {
            val lineIndex = textChars[i].lineIndex
            var minLeft = Float.MAX_VALUE
            var maxRight = -Float.MAX_VALUE
            var top = Float.MAX_VALUE
            var bottom = -Float.MAX_VALUE
            var j = i
            while (j <= range.last && textChars[j].lineIndex == lineIndex) {
                val c = textChars[j].ch
                if (c.left < minLeft) minLeft = c.left
                if (c.right > maxRight) maxRight = c.right
                if (c.top < top) top = c.top
                if (c.bottom > bottom) bottom = c.bottom
                j++
            }
            if (maxRight > minLeft) {
                val padY = 1.5f
                canvas.drawRect(minLeft, top - padY, maxRight, bottom + padY, textSelectionFillPaint)
            }
            i = j
        }
    }

    private fun addLassoPoint(p: Pt) {
        val last = lassoPoints.lastOrNull()
        if (last != null && hypot(p.x - last.x, p.y - last.y) < 2.5f / scale) return
        lassoPoints.add(p)
    }

    private fun handleMarqueeMove(event: MotionEvent) {
        val idx = event.findPointerIndex(activePointerId)
        if (idx < 0) return
        for (h in 0 until event.historySize) {
            addLassoPoint(contentPoint(event.getHistoricalX(idx, h), event.getHistoricalY(idx, h)))
        }
        addLassoPoint(contentPoint(event.getX(idx), event.getY(idx)))
        invalidate()
    }

    private fun finishMarquee() {
        lassoActive = false
        val poly = ArrayList(lassoPoints)
        val newSel = LinkedHashSet<String>()
        val length = Geometry.pathLength(poly)
        if (poly.size < 3 || length * scale < 16f) {
            poly.firstOrNull()?.let { start ->
                hitAnnotationAt(start, 10f / scale)?.let { newSel.add(it.sid) }
            }
        } else {
            for (ann in annotations) {
                if (Geometry.annotationInsidePolygon(ann, poly)) newSel.add(ann.sid)
            }
        }
        lassoPoints.clear()
        selectedSids.clear()
        selectedSids.addAll(newSel)
        selectionFrame = null
        emitUi()
        invalidate()
    }

    private fun hitAnnotationAt(p: Pt, tolerance: Float): NoteAnnotation? {
        for (i in annotations.indices.reversed()) {
            val ann = annotations[i]
            if (ann.type == AnnotationType.HIGHLIGHT || ann.type == AnnotationType.PEN) {
                for (path in ann.paths) {
                    if (Geometry.distanceToPolyline(p, path) <= ann.width / 2f + tolerance) return ann
                }
            } else {
                val b = ann.bounds()
                if (p.x >= b.left - tolerance && p.x <= b.right + tolerance && p.y >= b.top - tolerance && p.y <= b.bottom + tolerance) {
                    for (path in ann.paths) {
                        if (path.size >= 2 && Geometry.distanceToSegment(p, path.first(), path.last()) <= ann.quadHeight + tolerance) return ann
                    }
                }
            }
        }
        return null
    }

    private fun handleMoveSelection(event: MotionEvent) {
        val idx = event.findPointerIndex(activePointerId)
        if (idx < 0) return
        val origin = moveOrigin ?: return
        val ob = moveOriginBounds ?: return
        val p = contentPoint(event.getX(idx), event.getY(idx))
        var dx = p.x - moveStart.x
        var dy = p.y - moveStart.y
        if (!moveApplied && hypot(dx, dy) * scale < 2f) return
        // Keep the moved selection on the note.
        dx = dx.coerceIn(-ob.left, max(0f, metrics.contentWidth - ob.right))
        dy = dy.coerceIn(-ob.top, max(0f, metrics.contentHeight - ob.bottom))
        if (!moveApplied) {
            moveApplied = true
            undoStack.addLast(origin)
            if (undoStack.size > 60) undoStack.removeFirst()
            redoStack.clear()
        }
        val moved = ArrayList<NoteAnnotation>(origin.size)
        for (ann in origin) {
            moved.add(if (ann.sid in selectedSids) ann.translated(dx, dy) else ann)
        }
        annotations = moved
        moveStartFrame?.let { f ->
            selectionFrame = f.copy(cx = f.cx + dx, cy = f.cy + dy)
        }
        invalidate()
    }

    private fun finishMoveSelection() {
        if (moveApplied) {
            markDirty()
            emitUi()
        }
        moveOrigin = null
        moveOriginBounds = null
        moveStartFrame = null
        moveApplied = false
        invalidate()
    }

    private fun startScaleSelection(handle: TransformHandle, frame: SelectionFrame, p: Pt) {
        val anchor = when (handle) {
            TransformHandle.CORNER_TL -> framePointLocal(frame, frame.halfW, frame.halfH)
            TransformHandle.CORNER_TR -> framePointLocal(frame, -frame.halfW, frame.halfH)
            TransformHandle.CORNER_BR -> framePointLocal(frame, -frame.halfW, -frame.halfH)
            TransformHandle.CORNER_BL -> framePointLocal(frame, frame.halfW, -frame.halfH)
            TransformHandle.EDGE_LEFT -> framePointLocal(frame, frame.halfW, 0f)
            TransformHandle.EDGE_RIGHT -> framePointLocal(frame, -frame.halfW, 0f)
            TransformHandle.EDGE_TOP -> framePointLocal(frame, 0f, frame.halfH)
            TransformHandle.EDGE_BOTTOM -> framePointLocal(frame, 0f, -frame.halfH)
            TransformHandle.ROTATE -> return
        }
        val c = cos(frame.rotation)
        val s = sin(frame.rotation)
        val ux = c
        val uy = s
        val vx = -s
        val vy = c
        val rawDist = when (handle) {
            TransformHandle.CORNER_TL, TransformHandle.CORNER_TR,
            TransformHandle.CORNER_BR, TransformHandle.CORNER_BL ->
                hypot(p.x - anchor.x, p.y - anchor.y)
            TransformHandle.EDGE_LEFT, TransformHandle.EDGE_RIGHT ->
                abs((p.x - anchor.x) * ux + (p.y - anchor.y) * uy)
            TransformHandle.EDGE_TOP, TransformHandle.EDGE_BOTTOM ->
                abs((p.x - anchor.x) * vx + (p.y - anchor.y) * vy)
            else -> 1f
        }
        transformOrigin = ArrayList(annotations)
        transformStartFrame = frame
        transformHandle = handle
        transformStart = p
        transformAnchor = anchor
        transformStartDist = rawDist.coerceAtLeast(1f)
        transformApplied = false
        interaction = Interaction.SCALE_SELECTION
        invalidate()
    }

    private fun startRotateSelection(frame: SelectionFrame, p: Pt) {
        transformOrigin = ArrayList(annotations)
        transformStartFrame = frame
        transformHandle = TransformHandle.ROTATE
        transformStart = p
        transformPivot = Pt(frame.cx, frame.cy)
        transformStartAngle = atan2(p.y - frame.cy, p.x - frame.cx)
        transformApplied = false
        interaction = Interaction.ROTATE_SELECTION
        invalidate()
    }

    private fun handleScaleMove(event: MotionEvent) {
        val idx = event.findPointerIndex(activePointerId)
        if (idx < 0) return
        val origin = transformOrigin ?: return
        val frame = transformStartFrame ?: return
        val handle = transformHandle ?: return
        val p = contentPoint(event.getX(idx), event.getY(idx))
        val c = cos(frame.rotation)
        val s = sin(frame.rotation)
        val ux = c
        val uy = s
        val vx = -s
        val vy = c
        val anchor = transformAnchor
        val isEdge = handle == TransformHandle.EDGE_LEFT || handle == TransformHandle.EDGE_RIGHT ||
            handle == TransformHandle.EDGE_TOP || handle == TransformHandle.EDGE_BOTTOM
        val rawFactor = when (handle) {
            TransformHandle.CORNER_TL, TransformHandle.CORNER_TR,
            TransformHandle.CORNER_BR, TransformHandle.CORNER_BL ->
                hypot(p.x - anchor.x, p.y - anchor.y) / transformStartDist
            TransformHandle.EDGE_LEFT, TransformHandle.EDGE_RIGHT ->
                abs((p.x - anchor.x) * ux + (p.y - anchor.y) * uy) / transformStartDist
            TransformHandle.EDGE_TOP, TransformHandle.EDGE_BOTTOM ->
                abs((p.x - anchor.x) * vx + (p.y - anchor.y) * vy) / transformStartDist
            else -> return
        }
        val maxFactor = when (handle) {
            TransformHandle.CORNER_TL, TransformHandle.CORNER_TR,
            TransformHandle.CORNER_BR, TransformHandle.CORNER_BL -> maxUniformFactor(frame, anchor)
            TransformHandle.EDGE_LEFT, TransformHandle.EDGE_RIGHT -> maxAxisFactor(frame, anchor, ux, uy)
            TransformHandle.EDGE_TOP, TransformHandle.EDGE_BOTTOM -> maxAxisFactor(frame, anchor, vx, vy)
            else -> return
        }
        val factor = rawFactor.coerceIn(0.1f, maxFactor.coerceAtLeast(0.1f))
        val spanPx = if (isEdge) {
            if (handle == TransformHandle.EDGE_LEFT || handle == TransformHandle.EDGE_RIGHT) {
                frame.halfW * 2f * scale
            } else {
                frame.halfH * 2f * scale
            }
        } else {
            hypot(frame.halfW * 2f, frame.halfH * 2f) * scale
        }
        if (!transformApplied && abs(factor - 1f) * spanPx < 2f) return
        if (!transformApplied) {
            transformApplied = true
            pushUndo(origin)
        }
        when (handle) {
            TransformHandle.CORNER_TL, TransformHandle.CORNER_TR,
            TransformHandle.CORNER_BR, TransformHandle.CORNER_BL -> {
                annotations = origin.map { ann ->
                    if (ann.sid in selectedSids) ann.scaled(factor, anchor.x, anchor.y) else ann
                }.toMutableList()
                selectionFrame = SelectionFrame(
                    cx = anchor.x + (frame.cx - anchor.x) * factor,
                    cy = anchor.y + (frame.cy - anchor.y) * factor,
                    halfW = frame.halfW * factor,
                    halfH = frame.halfH * factor,
                    rotation = frame.rotation,
                )
            }
            TransformHandle.EDGE_LEFT, TransformHandle.EDGE_RIGHT -> {
                annotations = origin.map { ann ->
                    if (ann.sid in selectedSids) ann.scaledAxes(factor, 1f, anchor.x, anchor.y, ux, uy) else ann
                }.toMutableList()
                val du = (frame.cx - anchor.x) * ux + (frame.cy - anchor.y) * uy
                val dv = (frame.cx - anchor.x) * vx + (frame.cy - anchor.y) * vy
                val ndu = du * factor
                selectionFrame = SelectionFrame(
                    cx = anchor.x + ux * ndu + vx * dv,
                    cy = anchor.y + uy * ndu + vy * dv,
                    halfW = frame.halfW * factor,
                    halfH = frame.halfH,
                    rotation = frame.rotation,
                )
            }
            TransformHandle.EDGE_TOP, TransformHandle.EDGE_BOTTOM -> {
                annotations = origin.map { ann ->
                    if (ann.sid in selectedSids) ann.scaledAxes(1f, factor, anchor.x, anchor.y, ux, uy) else ann
                }.toMutableList()
                val du = (frame.cx - anchor.x) * ux + (frame.cy - anchor.y) * uy
                val dv = (frame.cx - anchor.x) * vx + (frame.cy - anchor.y) * vy
                val ndv = dv * factor
                selectionFrame = SelectionFrame(
                    cx = anchor.x + ux * du + vx * ndv,
                    cy = anchor.y + uy * du + vy * ndv,
                    halfW = frame.halfW,
                    halfH = frame.halfH * factor,
                    rotation = frame.rotation,
                )
            }
            else -> Unit
        }
        invalidate()
    }

    private fun handleRotateMove(event: MotionEvent) {
        val idx = event.findPointerIndex(activePointerId)
        if (idx < 0) return
        val origin = transformOrigin ?: return
        val frame = transformStartFrame ?: return
        val p = contentPoint(event.getX(idx), event.getY(idx))
        var delta = atan2(p.y - transformPivot.y, p.x - transformPivot.x) - transformStartAngle
        while (delta > PI.toFloat()) delta -= (2 * PI).toFloat()
        while (delta < -PI.toFloat()) delta += (2 * PI).toFloat()
        if (!transformApplied && abs(delta) < 0.005f && hypot(p.x - transformStart.x, p.y - transformStart.y) * scale < 3f) return
        if (!transformApplied) {
            transformApplied = true
            pushUndo(origin)
        }
        val rotated = origin.map { ann ->
            if (ann.sid in selectedSids) ann.rotated(delta, transformPivot.x, transformPivot.y) else ann
        }
        var dx = 0f
        var dy = 0f
        val sb = boundsOfSelected(rotated)
        if (sb != null) {
            if (sb.left < 0f) dx = -sb.left
            if (sb.right + dx > metrics.contentWidth) dx = metrics.contentWidth - sb.right
            if (sb.top < 0f) dy = -sb.top
            if (sb.bottom + dy > metrics.contentHeight) dy = metrics.contentHeight - sb.bottom
        }
        annotations = if (dx != 0f || dy != 0f) {
            rotated.map { ann -> if (ann.sid in selectedSids) ann.translated(dx, dy) else ann }.toMutableList()
        } else {
            rotated.toMutableList()
        }
        selectionFrame = frame.copy(cx = frame.cx + dx, cy = frame.cy + dy, rotation = frame.rotation + delta)
        invalidate()
    }

    private fun finishTransformSelection() {
        if (transformApplied) {
            markDirty()
            emitUi()
        }
        clearTransformState()
        invalidate()
    }

    private fun clearTransformState() {
        transformOrigin = null
        transformStartFrame = null
        transformHandle = null
        transformStart = Pt(0f, 0f)
        transformAnchor = Pt(0f, 0f)
        transformPivot = Pt(0f, 0f)
        transformStartDist = 1f
        transformStartAngle = 0f
        transformApplied = false
    }

    private fun maxUniformFactor(frame: SelectionFrame, anchor: Pt): Float {
        val cw = metrics.contentWidth
        val ch = metrics.contentHeight
        var limit = 10f
        for (c in frameBoundsCorners(frame)) {
            val dx = c.x - anchor.x
            val dy = c.y - anchor.y
            if (abs(dx) > 1e-4f) {
                val f = if (dx > 0f) (cw - anchor.x) / dx else (0f - anchor.x) / dx
                if (f > 0f) limit = min(limit, f)
            }
            if (abs(dy) > 1e-4f) {
                val f = if (dy > 0f) (ch - anchor.y) / dy else (0f - anchor.y) / dy
                if (f > 0f) limit = min(limit, f)
            }
        }
        return limit
    }

    private fun maxAxisFactor(frame: SelectionFrame, anchor: Pt, axisUx: Float, axisUy: Float): Float {
        val cw = metrics.contentWidth
        val ch = metrics.contentHeight
        val vx = -axisUy
        val vy = axisUx
        var limit = 10f
        for (c in frameBoundsCorners(frame)) {
            val relX = c.x - anchor.x
            val relY = c.y - anchor.y
            val dx = relX * axisUx + relY * axisUy
            val dy = relX * vx + relY * vy
            val baseX = anchor.x + dy * vx
            val baseY = anchor.y + dy * vy
            val kx = dx * axisUx
            val ky = dx * axisUy
            if (abs(kx) > 1e-4f) {
                val f = if (kx > 0f) (cw - baseX) / kx else (0f - baseX) / kx
                if (f > 0f) limit = min(limit, f)
            }
            if (abs(ky) > 1e-4f) {
                val f = if (ky > 0f) (ch - baseY) / ky else (0f - baseY) / ky
                if (f > 0f) limit = min(limit, f)
            }
        }
        return limit
    }

    private fun boundsOfSelected(list: List<NoteAnnotation>): RectF? {
        var result: RectF? = null
        for (ann in list) {
            if (ann.sid !in selectedSids) continue
            val b = ann.bounds()
            if (result == null) result = RectF(b) else result.union(b)
        }
        return result
    }

    private fun ensureSelectionFrame(): SelectionFrame? {
        selectionFrame?.let { return it }
        val b = selectionBounds() ?: return null
        val frame = SelectionFrame(
            cx = b.centerX(),
            cy = b.centerY(),
            halfW = b.width() / 2f,
            halfH = b.height() / 2f,
            rotation = 0f,
        )
        selectionFrame = frame
        return frame
    }

    private fun framePointLocal(frame: SelectionFrame, lx: Float, ly: Float): Pt {
        val c = cos(frame.rotation)
        val s = sin(frame.rotation)
        return Pt(frame.cx + lx * c - ly * s, frame.cy + lx * s + ly * c)
    }

    private fun frameBoundsCorners(frame: SelectionFrame): List<Pt> = listOf(
        framePointLocal(frame, -frame.halfW, -frame.halfH),
        framePointLocal(frame, frame.halfW, -frame.halfH),
        framePointLocal(frame, frame.halfW, frame.halfH),
        framePointLocal(frame, -frame.halfW, frame.halfH),
    )

    private fun drawSelectionOverlay(canvas: Canvas) {
        if (selectedSids.isEmpty()) return
        val frame = ensureSelectionFrame() ?: return
        val w = frame.halfW + SELECTION_PAD
        val h = frame.halfH + SELECTION_PAD
        canvas.save()
        canvas.translate(frame.cx, frame.cy)
        canvas.rotate(Math.toDegrees(frame.rotation.toDouble()).toFloat())
        val localRect = RectF(-w, -h, w, h)
        val radius = 6f
        canvas.drawRoundRect(localRect, radius, radius, selectionFillPaint)
        selectionStrokePaint.strokeWidth = 1.5f / scale
        selectionStrokePaint.pathEffect = DashPathEffect(floatArrayOf(7f / scale, 5f / scale), 0f)
        canvas.drawRoundRect(localRect, radius, radius, selectionStrokePaint)
        drawSelectionHandlesLocal(canvas, w, h)
        canvas.restore()
    }

    private fun drawSelectionHandlesLocal(canvas: Canvas, w: Float, h: Float) {
        val radius = 5.5f * density / scale
        val edgeRadius = 4.5f * density / scale
        val strokeW = 1.6f * density / scale
        val gap = 28f * density / scale
        handleStrokePaint.strokeWidth = strokeW
        handleStemPaint.strokeWidth = strokeW
        handleArcPaint.strokeWidth = 1.5f * density / scale
        canvas.drawLine(0f, -h, 0f, -h - gap, handleStemPaint)
        for (c in listOf(Pt(-w, -h), Pt(w, -h), Pt(w, h), Pt(-w, h))) {
            canvas.drawCircle(c.x, c.y, radius, handleFillPaint)
            canvas.drawCircle(c.x, c.y, radius, handleStrokePaint)
        }
        for (c in listOf(Pt(-w, 0f), Pt(w, 0f), Pt(0f, -h), Pt(0f, h))) {
            canvas.drawCircle(c.x, c.y, edgeRadius, handleFillPaint)
            canvas.drawCircle(c.x, c.y, edgeRadius, handleStrokePaint)
        }
        val rotY = -h - gap
        val rr = radius * 1.2f
        canvas.drawCircle(0f, rotY, rr, handleFillPaint)
        canvas.drawCircle(0f, rotY, rr, handleStrokePaint)
        val ar = radius * 0.55f
        canvas.drawArc(
            RectF(-ar, rotY - ar, ar, rotY + ar),
            -40f, 250f, false, handleArcPaint,
        )
    }

    private fun selectionBounds(): RectF? {
        var result: RectF? = null
        for (ann in annotations) {
            if (ann.sid !in selectedSids) continue
            val b = ann.bounds()
            if (result == null) result = RectF(b) else result.union(b)
        }
        return result
    }

    private fun clearSelection() {
        selectionFrame = null
        moveStartFrame = null
        if (selectedSids.isNotEmpty()) {
            selectedSids.clear()
            emitUi()
        }
    }

    private fun pruneSelection() {
        if (selectedSids.isEmpty()) return
        val before = selectedSids.size
        val alive = annotations.map { it.sid }.toSet()
        selectedSids.retainAll(alive)
        if (selectedSids.size != before) selectionFrame = null
    }

    // ================================================================ history & saving

    private fun pushUndo(snapshot: List<NoteAnnotation>) {
        undoStack.addLast(snapshot)
        if (undoStack.size > 60) undoStack.removeFirst()
        redoStack.clear()
    }

    private fun markDirty() {
        changeCounter++
        if (saveStatus != SaveStatus.SAVING) {
            saveStatus = SaveStatus.DIRTY
        }
        emitUi()
        handler.removeCallbacks(saveRunnable)
        handler.postDelayed(saveRunnable, SAVE_DEBOUNCE_MS)
    }

    private fun startSave() {
        val target = uri ?: return
        if (saveInFlight) return
        if (isClean()) {
            runFlush(true)
            return
        }
        handler.removeCallbacks(saveRunnable)
        val metricsSnap = metrics
        val annotsSnap = annotations.toList()
        val counterSnap = changeCounter
        val pagesToSave = persistedPageCount(annotsSnap, metricsSnap)
        val req = SaveRequest(mode, template, metricsSnap, annotsSnap, pagesToSave)
        saveInFlight = true
        saveStatus = SaveStatus.SAVING
        emitUi()
        val appContext = context.applicationContext
        saveExecutor.execute {
            val result = runCatching { PdfStore.save(appContext, target, req) }
            handler.post {
                saveInFlight = false
                result.onSuccess { saved ->
                    val savedPages = saved.pageCount
                    if (savedPages != renderPageCount) {
                        renderPageCount = savedPages
                        // Existing pages did not change; keep their bitmaps so the page being
                        // written on never flashes white when a page is appended or trimmed.
                        renderer.setDocument(saved.bytes, keepCache = true)
                    }
                    savedCounter = counterSnap
                    lastError = null
                    val cleanNow = changeCounter == counterSnap
                    saveStatus = if (cleanNow) SaveStatus.SAVED else SaveStatus.DIRTY
                    emitUi()
                    invalidate()
                    if (cleanNow) {
                        runFlush(true)
                    } else {
                        handler.removeCallbacks(saveRunnable)
                        handler.postDelayed(saveRunnable, 200)
                    }
                }.onFailure { e ->
                    Log.e(TAG, "Save failed", e)
                    lastError = e.message ?: "Could not save PDF"
                    saveStatus = SaveStatus.ERROR
                    emitUi()
                    runFlush(false)
                }
            }
        }
    }

    private fun runFlush(success: Boolean) {
        if (flushCallbacks.isEmpty()) return
        val callbacks = flushCallbacks
        flushCallbacks = ArrayList()
        for (cb in callbacks) cb(success)
    }

    // ================================================================ UI state

    private fun currentPageIndex(): Int {
        if (metrics.pages.isEmpty()) return 0
        val y = (height * 0.5f - scrollY) / scale
        return metrics.pageAt(y).coerceIn(0, metrics.pages.size - 1)
    }

    private fun emitPageIfChanged() {
        val p = currentPageIndex()
        if (p != lastReportedPage) emitUi()
    }

    private fun emitUi() {
        val page = currentPageIndex()
        lastReportedPage = page
        val selected = if (selectedSids.isEmpty()) emptyList() else annotations.filter { it.sid in selectedSids }
        val selectionTypes = selected.mapTo(LinkedHashSet()) { it.type }
        val selectionColor = selected.map { it.color and 0xFFFFFF }.distinct().singleOrNull()
        val hasTextSelection = textSelectionRange() != null
        onUiState?.invoke(
            EditorUiState(
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                hasSelection = selectedSids.isNotEmpty(),
                hasTextSelection = hasTextSelection,
                selectionTypes = selectionTypes,
                selectionColor = selectionColor,
                saveStatus = saveStatus,
                error = lastError,
                pageIndex = page,
                pageCount = metrics.pages.size,
                endless = mode == NoteMode.ENDLESS,
            )
        )
    }

    private fun isDrawingTool(t: Tool): Boolean =
        t == Tool.PEN || t == Tool.HIGHLIGHTER || t == Tool.UNDERLINE || t == Tool.STRIKEOUT || t == Tool.SQUIGGLY

    companion object {
        private const val TAG = "NoteCanvasView"
        private const val SAVE_DEBOUNCE_MS = 900L
        private const val PALM_GUARD_MS = 1400L
        private const val MIN_POINT_DISTANCE = 0.35f
        private const val AUTO_EXTEND_MARGIN = 110f
        private const val MAX_RENDER_WIDTH = 2048
        private const val MAX_PAGE_BITMAP_BYTES = 28L * 1024 * 1024
        private const val PREFETCH_RESERVE_BYTES = 4L * 1024 * 1024
        private const val PINCH_MIN_SPAN_DELTA_DP = 16f
        private const val PINCH_SPAN_DEADZONE_FRACTION = 0.09f
        private const val SELECTION_PAD = 5f

        private val saveExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "zumi-pdf-save").apply { isDaemon = true }
        }
    }
}
