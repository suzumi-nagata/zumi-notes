package com.zumi.notes

import android.content.Context
import android.graphics.Color as AndroidColor
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.MotionEvent
import com.zumi.notes.input.SamsungSpenTouch
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.BorderHorizontal
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.zumi.notes.editor.EditorUiState
import com.zumi.notes.editor.NoteCanvasView
import com.zumi.notes.editor.SaveStatus
import com.zumi.notes.model.AnnotationType
import com.zumi.notes.model.PaperTemplate
import com.zumi.notes.model.Tool
import com.zumi.notes.pdf.LoadedNote
import com.zumi.notes.pdf.PdfStore
import com.zumi.notes.ui.Card
import com.zumi.notes.ui.Ink
import com.zumi.notes.ui.Line
import com.zumi.notes.ui.Moss
import com.zumi.notes.ui.Muted
import com.zumi.notes.ui.Paper
import com.zumi.notes.ui.Sand
import com.zumi.notes.ui.Vermilion
import com.zumi.notes.ui.VermilionSoft
import com.zumi.notes.ui.ZumiTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

private val PEN_COLORS = listOf(
    0x1F2430, 0x2563EB, 0xDC2626, 0x0E9F6E,
    0xD97706, 0x7C3AED, 0x0E7490, 0x8B5E3C,
)
private val HIGHLIGHT_COLORS = listOf(
    0xF7D64A, 0x8CE99A, 0x74C0FC, 0xF7A8C4, 0xFFB35C,
)
private val PEN_WIDTHS = listOf(1.6f, 2.4f, 3.6f)
private val MARKER_WIDTHS = listOf(10f, 15f, 22f)
private val ERASER_RADII = listOf(5f, 9f, 15f)

private fun markupWidthFor(penWidth: Float): Float = when {
    penWidth < 2f -> 1.3f
    penWidth < 3f -> 1.9f
    else -> 2.8f
}

private const val MAX_CUSTOM_COLORS = 8

private data class ColorRemoval(val highlighter: Boolean, val index: Int)
private const val EDITOR_PREFS = "zumi_editor"
private const val PREF_CUSTOM_PEN = "custom_pen_colors"
private const val PREF_CUSTOM_MARKER = "custom_marker_colors"
private const val PREF_STRAIGHT_HIGHLIGHT = "straight_highlight"
private const val PREF_SPEN_BUTTON_ERASE = "spen_button_erase"

private fun rgbToHsv(rgb: Int): FloatArray {
    val hsv = FloatArray(3)
    AndroidColor.colorToHSV(0xFF000000.toInt() or (rgb and 0xFFFFFF), hsv)
    return hsv
}

private fun hsvToRgbInt(hue: Float, saturation: Float, value: Float): Int =
    AndroidColor.HSVToColor(
        floatArrayOf(
            hue.coerceIn(0f, 359.999f),
            saturation.coerceIn(0f, 1f),
            value.coerceIn(0f, 1f),
        )
    ) and 0xFFFFFF

private fun formatHexColor(rgb: Int): String = String.format(Locale.US, "#%06X", rgb and 0xFFFFFF)

private fun loadCustomColors(context: Context, key: String): List<Int> {
    val raw = context.getSharedPreferences(EDITOR_PREFS, Context.MODE_PRIVATE).getString(key, null) ?: return emptyList()
    return raw.split(',').mapNotNull { part ->
        val s = part.trim()
        if (s.isEmpty()) null else s.toIntOrNull(16)?.and(0xFFFFFF)
    }
}

private fun saveCustomColors(context: Context, key: String, colors: List<Int>) {
    context.getSharedPreferences(EDITOR_PREFS, Context.MODE_PRIVATE)
        .edit()
        .putString(key, colors.joinToString(",") { String.format(Locale.US, "%06X", it and 0xFFFFFF) })
        .apply()
}

class EditorActivity : ComponentActivity() {
    var canvasView: NoteCanvasView? = null
        private set

    private var noteUri: Uri? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        noteUri = intent.data
        val name = intent.getStringExtra(EXTRA_NAME) ?: "Note"
        val fingerDraw = intent.getBooleanExtra(EXTRA_FINGER_DRAW, false)
        val twoFingerSaved = getSharedPreferences(EDITOR_PREFS, MODE_PRIVATE)
            .getBoolean(PREF_TWO_FINGER, false)
        setContent {
            ZumiTheme {
                EditorRoot(
                    uri = noteUri,
                    name = name,
                    initialFingerDraw = fingerDraw,
                    initialTwoFingerOnly = twoFingerSaved,
                    onViewCreated = { canvasView = it },
                    onExit = { finish() },
                )
            }
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val rewritten = SamsungSpenTouch.rewrite(ev)
        if (rewritten === ev) return super.dispatchTouchEvent(ev)
        return try {
            super.dispatchTouchEvent(rewritten)
        } finally {
            rewritten.recycle()
        }
    }

    override fun onStop() {
        super.onStop()
        canvasView?.saveNow()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) canvasView = null
    }

    companion object {
        const val EXTRA_NAME = "note_name"
        const val EXTRA_FINGER_DRAW = "finger_draw"
        private const val EDITOR_PREFS = "zumi_editor"
        private const val PREF_TWO_FINGER = "two_finger_only"

        fun intent(context: Context, uri: Uri, name: String, fingerDraw: Boolean = false): Intent =
            Intent(context, EditorActivity::class.java)
                .setData(uri)
                .putExtra(EXTRA_NAME, name)
                .putExtra(EXTRA_FINGER_DRAW, fingerDraw)
    }
}

private sealed interface LoadState {
    data object Loading : LoadState
    data class Ready(val loaded: LoadedNote, val bytes: ByteArray) : LoadState
    data class Failed(val message: String) : LoadState
}

@Composable
private fun EditorRoot(
    uri: Uri?,
    name: String,
    initialFingerDraw: Boolean,
    initialTwoFingerOnly: Boolean,
    onViewCreated: (NoteCanvasView) -> Unit,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    var state by remember { mutableStateOf<LoadState>(LoadState.Loading) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(uri, attempt) {
        if (uri == null) {
            state = LoadState.Failed("No file was provided")
            return@LaunchedEffect
        }
        state = LoadState.Loading
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("Could not open this file")
                val loaded = PdfStore.loadFromBytes(bytes)
                LoadState.Ready(loaded, bytes)
            }
        }
        state = result.getOrElse { LoadState.Failed(it.message ?: "Could not open this PDF") }
    }

    when (val s = state) {
        LoadState.Loading -> LoadingScreen(name = name, onExit = onExit)
        is LoadState.Failed -> ErrorScreen(message = s.message, onRetry = { attempt++ }, onExit = onExit)
        is LoadState.Ready -> EditorScreen(
            uri = uri ?: Uri.EMPTY,
            name = name,
            loaded = s.loaded,
            bytes = s.bytes,
            initialFingerDraw = initialFingerDraw,
            initialTwoFingerOnly = initialTwoFingerOnly,
            onViewCreated = onViewCreated,
            onExit = onExit,
        )
    }
}

@Composable
private fun LoadingScreen(name: String, onExit: () -> Unit) {
    BackHandler(onBack = onExit)
    Box(Modifier.fillMaxSize().background(Paper), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = Vermilion, strokeWidth = 3.dp)
            Spacer(Modifier.height(16.dp))
            Text("Opening $name…", style = MaterialTheme.typography.bodyLarge, color = Muted)
        }
    }
}

@Composable
private fun ErrorScreen(message: String, onRetry: () -> Unit, onExit: () -> Unit) {
    BackHandler(onBack = onExit)
    Box(Modifier.fillMaxSize().background(Paper), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 480.dp).padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Couldn't open this note", style = MaterialTheme.typography.headlineMedium, color = Ink)
            Spacer(Modifier.height(8.dp))
            Text(message, style = MaterialTheme.typography.bodyLarge, color = Muted)
            Spacer(Modifier.height(22.dp))
            Button(
                onClick = onRetry,
                colors = ButtonDefaults.buttonColors(containerColor = Vermilion, contentColor = Color.White),
                shape = RoundedCornerShape(16.dp),
            ) { Text("Try again") }
            Spacer(Modifier.height(6.dp))
            TextButton(onClick = onExit) { Text("Back to notes", color = Muted) }
        }
    }
}

@Composable
private fun EditorScreen(
    uri: Uri,
    name: String,
    loaded: LoadedNote,
    bytes: ByteArray,
    initialFingerDraw: Boolean,
    initialTwoFingerOnly: Boolean,
    onViewCreated: (NoteCanvasView) -> Unit,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var canvas by remember { mutableStateOf<NoteCanvasView?>(null) }
    var ui by remember { mutableStateOf(EditorUiState(endless = loaded.mode == com.zumi.notes.model.NoteMode.ENDLESS, pageCount = loaded.metrics.pages.size)) }

    var selectedTool by remember { mutableStateOf(Tool.PEN) }
    val penColorList = remember {
        mutableStateListOf<Int>().apply {
            addAll(PEN_COLORS)
            addAll(loadCustomColors(context, PREF_CUSTOM_PEN))
        }
    }
    val markerColorList = remember {
        mutableStateListOf<Int>().apply {
            addAll(HIGHLIGHT_COLORS)
            addAll(loadCustomColors(context, PREF_CUSTOM_MARKER))
        }
    }
    var penColorIndex by remember { mutableIntStateOf(0) }
    var markerColorIndex by remember { mutableIntStateOf(0) }
    var textColorExplicit by remember { mutableStateOf(false) }
    var colorPickerTarget by remember { mutableStateOf<Boolean?>(null) }
    var pendingColorRemoval by remember { mutableStateOf<ColorRemoval?>(null) }
    var penSizeIndex by remember { mutableIntStateOf(1) }
    var markerSizeIndex by remember { mutableIntStateOf(1) }
    var eraserSizeIndex by remember { mutableIntStateOf(1) }
    var drawWithFinger by remember { mutableStateOf(initialFingerDraw) }
    var twoFingerOnly by remember { mutableStateOf(initialTwoFingerOnly && !initialFingerDraw) }
    var straightHighlight by remember {
        mutableStateOf(
            context.getSharedPreferences(EDITOR_PREFS, Context.MODE_PRIVATE)
                .getBoolean(PREF_STRAIGHT_HIGHLIGHT, false)
        )
    }
    var spenButtonErases by remember {
        mutableStateOf(
            context.getSharedPreferences(EDITOR_PREFS, Context.MODE_PRIVATE)
                .getBoolean(PREF_SPEN_BUTTON_ERASE, true)
        )
    }
    var showBoundaries by remember { mutableStateOf(true) }
    var menuOpen by remember { mutableStateOf(false) }
    var toolbarHeightPx by remember { mutableIntStateOf(0) }
    var exiting by remember { mutableStateOf(false) }

    val penColor: Int = penColorList[penColorIndex.coerceIn(0, penColorList.lastIndex)]
    val markerColor: Int = markerColorList[markerColorIndex.coerceIn(0, markerColorList.lastIndex)]
    val activeColor: Int = if (selectedTool == Tool.HIGHLIGHTER) markerColor else penColor
    val activeWidth: Float = when (selectedTool) {
        Tool.HIGHLIGHTER -> MARKER_WIDTHS[markerSizeIndex]
        Tool.UNDERLINE, Tool.STRIKEOUT, Tool.SQUIGGLY -> markupWidthFor(PEN_WIDTHS[penSizeIndex])
        else -> PEN_WIDTHS[penSizeIndex]
    }

    fun persistTwoFinger(value: Boolean) {
        context.getSharedPreferences("zumi_editor", Context.MODE_PRIVATE)
            .edit().putBoolean("two_finger_only", value).apply()
    }

    fun toggleTwoFingerMode() {
        menuOpen = false
        val next = !twoFingerOnly
        twoFingerOnly = next
        if (next) drawWithFinger = false
        persistTwoFinger(next)
        scope.launch {
            snackbar.showSnackbar(
                if (next) "Two-finger mode on — use two fingers to move or zoom"
                else "Two-finger mode off"
            )
        }
    }

    fun toggleFingerDraw() {
        menuOpen = false
        val next = !drawWithFinger
        drawWithFinger = next
        if (next && twoFingerOnly) {
            twoFingerOnly = false
            persistTwoFinger(false)
        }
    }

    fun addCustomColor(rgb: Int) {
        val highlighter = colorPickerTarget == true ||
            (colorPickerTarget == null && selectedTool == Tool.HIGHLIGHTER)
        val list = if (highlighter) markerColorList else penColorList
        val builtin = if (highlighter) HIGHLIGHT_COLORS.size else PEN_COLORS.size
        val clean = rgb and 0xFFFFFF
        var idx = list.indexOf(clean)
        if (idx < 0) {
            while (list.size - builtin >= MAX_CUSTOM_COLORS) {
                list.removeAt(builtin)
                if (highlighter) {
                    if (markerColorIndex >= builtin) markerColorIndex = (markerColorIndex - 1).coerceAtLeast(0)
                } else {
                    if (penColorIndex >= builtin) penColorIndex = (penColorIndex - 1).coerceAtLeast(0)
                }
            }
            list.add(clean)
            idx = list.lastIndex
            saveCustomColors(
                context,
                if (highlighter) PREF_CUSTOM_MARKER else PREF_CUSTOM_PEN,
                list.drop(builtin),
            )
        }
        if (highlighter) markerColorIndex = idx else penColorIndex = idx
        if (!highlighter && selectedTool == Tool.TEXT) textColorExplicit = true
        if (selectedTool == Tool.SELECT && ui.hasSelection) canvas?.applySelectionColor(clean)
        colorPickerTarget = null
    }

    fun removeCustomColor(highlighter: Boolean, index: Int) {
        val list = if (highlighter) markerColorList else penColorList
        val builtin = if (highlighter) HIGHLIGHT_COLORS.size else PEN_COLORS.size
        if (index < builtin || index >= list.size) return
        val removedPenSelection = !highlighter && penColorIndex == index
        list.removeAt(index)
        saveCustomColors(
            context,
            if (highlighter) PREF_CUSTOM_MARKER else PREF_CUSTOM_PEN,
            list.drop(builtin),
        )
        if (highlighter) {
            markerColorIndex = when {
                markerColorIndex == index -> 0
                markerColorIndex > index -> markerColorIndex - 1
                else -> markerColorIndex.coerceAtMost(list.lastIndex)
            }
        } else {
            penColorIndex = when {
                penColorIndex == index -> 0
                penColorIndex > index -> penColorIndex - 1
                else -> penColorIndex.coerceAtMost(list.lastIndex)
            }
            if (removedPenSelection && selectedTool == Tool.TEXT) textColorExplicit = false
        }
    }

    fun exitWithSave() {
        if (exiting) return
        val v = canvas
        if (v == null) {
            onExit()
            return
        }
        exiting = true
        v.saveThen { ok ->
            exiting = false
            if (ok) {
                onExit()
            } else {
                scope.launch { snackbar.showSnackbar("Could not save — check that the folder is still available") }
            }
        }
    }

    BackHandler(enabled = true) { exitWithSave() }

    LaunchedEffect(
        selectedTool, activeColor, activeWidth, eraserSizeIndex, straightHighlight, spenButtonErases,
        drawWithFinger, twoFingerOnly, showBoundaries, canvas,
    ) {
        val v = canvas ?: return@LaunchedEffect
        v.setTool(selectedTool, activeColor, activeWidth)
        v.eraserRadius = ERASER_RADII[eraserSizeIndex]
        v.straightHighlight = straightHighlight
        v.stylusButtonErases = spenButtonErases
        v.drawWithFinger = drawWithFinger
        v.twoFingerOnly = twoFingerOnly
        v.showBoundaries = showBoundaries
    }

    LaunchedEffect(toolbarHeightPx, canvas) {
        val v = canvas ?: return@LaunchedEffect
        v.bottomInsetPx = toolbarHeightPx + with(density) { 30.dp.toPx() }
    }

    DisposableEffect(Unit) {
        onDispose { }
    }

    val selectionActive = selectedTool == Tool.SELECT && ui.hasSelection
    val selectionHighlighter = selectionActive &&
        ui.selectionTypes.isNotEmpty() && ui.selectionTypes.all { it == AnnotationType.HIGHLIGHT }
    val paletteIsHighlighter = if (selectionActive) selectionHighlighter else selectedTool == Tool.HIGHLIGHTER
    val toolbarPalette = if (paletteIsHighlighter) markerColorList else penColorList

    Column(Modifier.fillMaxSize().background(Paper)) {
        EditorTopBar(
            name = name,
            ui = ui,
            showBoundaries = showBoundaries,
            drawWithFinger = drawWithFinger,
            twoFingerOnly = twoFingerOnly,
            spenButtonErases = spenButtonErases,
            menuOpen = menuOpen,
            onMenuOpenChange = { menuOpen = it },
            onBack = { exitWithSave() },
            onToggleBoundaries = { showBoundaries = !showBoundaries; menuOpen = false },
            onToggleTwoFinger = { toggleTwoFingerMode() },
            onToggleFinger = { toggleFingerDraw() },
            onToggleSpenButtonErase = {
                spenButtonErases = !spenButtonErases
                menuOpen = false
                context.getSharedPreferences(EDITOR_PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(PREF_SPEN_BUTTON_ERASE, spenButtonErases).apply()
            },
            onFitWidth = { canvas?.fitWidth(resetScroll = false); menuOpen = false },
            onRetrySave = { canvas?.saveNow() },
        )
        Box(Modifier.fillMaxSize().weight(1f)) {
            AndroidView(
                factory = { ctx ->
                    NoteCanvasView(ctx).also { v ->
                        v.onUiState = { ui = it }
                        v.bottomInsetPx = with(density) { 150.dp.toPx() }
                        v.drawWithFinger = drawWithFinger
                        v.twoFingerOnly = twoFingerOnly
                        v.showBoundaries = showBoundaries
                        v.load(uri, loaded, bytes)
                        canvas = v
                        onViewCreated(v)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            EditorToolbar(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 12.dp, vertical = 12.dp)
                    .widthIn(max = 780.dp)
                    .fillMaxWidth()
                    .onSizeChanged { toolbarHeightPx = it.height },
                selectedTool = selectedTool,
                onSelectTool = { selectedTool = it },
                selectedColor = if (selectionActive) (ui.selectionColor ?: (activeColor and 0xFFFFFF)) else activeColor and 0xFFFFFF,
                paletteColors = toolbarPalette,
                selectedColorIndex = when {
                    selectionActive -> ui.selectionColor?.let { toolbarPalette.indexOf(it) } ?: -1
                    selectedTool == Tool.TEXT -> if (textColorExplicit) penColorIndex else -1
                    else -> if (paletteIsHighlighter) markerColorIndex else penColorIndex
                },
                onSelectColor = { index ->
                    if (paletteIsHighlighter) markerColorIndex = index else penColorIndex = index
                    if (selectionActive) {
                        toolbarPalette.getOrNull(index)?.let { canvas?.applySelectionColor(it) }
                    }
                    if (selectedTool == Tool.TEXT) textColorExplicit = true
                },
                onAddCustomColor = { colorPickerTarget = paletteIsHighlighter },
                onRemoveCustomColor = { index ->
                    pendingColorRemoval = ColorRemoval(paletteIsHighlighter, index)
                },
                straightHighlight = straightHighlight,
                onToggleStraightHighlight = {
                    straightHighlight = !straightHighlight
                    context.getSharedPreferences(EDITOR_PREFS, Context.MODE_PRIVATE)
                        .edit().putBoolean(PREF_STRAIGHT_HIGHLIGHT, straightHighlight).apply()
                },
                markerStyle = paletteIsHighlighter,
                selectedSizeIndex = when {
                    selectionActive -> if (selectionHighlighter) markerSizeIndex else penSizeIndex
                    selectedTool == Tool.HIGHLIGHTER -> markerSizeIndex
                    selectedTool == Tool.ERASER -> eraserSizeIndex
                    else -> penSizeIndex
                },
                onSelectSize = { index ->
                    when {
                        selectionActive -> {
                            if (selectionHighlighter) markerSizeIndex = index else penSizeIndex = index
                            canvas?.applySelectionWidth(
                                PEN_WIDTHS[penSizeIndex],
                                MARKER_WIDTHS[markerSizeIndex],
                                markupWidthFor(PEN_WIDTHS[penSizeIndex]),
                            )
                        }
                        selectedTool == Tool.HIGHLIGHTER -> markerSizeIndex = index
                        selectedTool == Tool.ERASER -> eraserSizeIndex = index
                        else -> penSizeIndex = index
                    }
                },
                canUndo = ui.canUndo,
                canRedo = ui.canRedo,
                hasSelection = ui.hasSelection && selectedTool == Tool.SELECT,
                hasTextSelection = ui.hasTextSelection && selectedTool == Tool.TEXT,
                onApplyTextStyle = { type ->
                    val v = canvas ?: return@EditorToolbar
                    val chosen = if (textColorExplicit) penColor else null
                    when (type) {
                        AnnotationType.HIGHLIGHT -> v.applyTextMarkup(
                            type,
                            chosen ?: markerColor,
                            MARKER_WIDTHS[markerSizeIndex],
                        )
                        else -> v.applyTextMarkup(
                            type,
                            chosen ?: penColor,
                            markupWidthFor(PEN_WIDTHS[penSizeIndex]),
                        )
                    }
                },
                onClearTextSelection = { canvas?.clearTextSelection() },
                onUndo = { canvas?.undo() },
                onRedo = { canvas?.redo() },
                onDelete = { canvas?.deleteSelection() },
            )
            SnackbarHost(
                hostState = snackbar,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 170.dp),
            )
        }
    }

    colorPickerTarget?.let { highlighter ->
        val pickerList = if (highlighter) markerColorList else penColorList
        val pickerBuiltin = if (highlighter) HIGHLIGHT_COLORS.size else PEN_COLORS.size
        ColorPickerDialog(
            initialColor = if (highlighter) markerColor else penColor,
            savedColors = pickerList.drop(pickerBuiltin),
            onRemoveSavedColor = { rgb ->
                val idx = pickerList.indexOf(rgb)
                if (idx >= 0) removeCustomColor(highlighter, idx)
            },
            onDismiss = { colorPickerTarget = null },
            onApply = { rgb -> addCustomColor(rgb) },
        )
    }

    pendingColorRemoval?.let { request ->
        val list = if (request.highlighter) markerColorList else penColorList
        val rgb = list.getOrNull(request.index)
        AlertDialog(
            onDismissRequest = { pendingColorRemoval = null },
            containerColor = Card,
            title = { Text("Remove custom color?", style = MaterialTheme.typography.titleLarge) },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (rgb != null) {
                        Box(
                            Modifier.size(34.dp).clip(CircleShape)
                                .background(Color(0xFF000000.toInt() or (rgb and 0xFFFFFF)))
                                .border(1.dp, Line, CircleShape)
                        )
                        Spacer(Modifier.width(12.dp))
                    }
                    Text(
                        "Remove this color from the ${if (request.highlighter) "highlighter" else "pen"} palette?",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Muted,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    removeCustomColor(request.highlighter, request.index)
                    pendingColorRemoval = null
                }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingColorRemoval = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun EditorTopBar(
    name: String,
    ui: EditorUiState,
    showBoundaries: Boolean,
    drawWithFinger: Boolean,
    twoFingerOnly: Boolean,
    spenButtonErases: Boolean,
    menuOpen: Boolean,
    onMenuOpenChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onToggleBoundaries: () -> Unit,
    onToggleTwoFinger: () -> Unit,
    onToggleFinger: () -> Unit,
    onToggleSpenButtonErase: () -> Unit,
    onFitWidth: () -> Unit,
    onRetrySave: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(Card)) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(start = 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back to notes", tint = Ink)
            }
            Column(Modifier.weight(1f).padding(start = 2.dp)) {
                Text(
                    name,
                    style = MaterialTheme.typography.titleMedium,
                    color = Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(1.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable(enabled = ui.saveStatus == SaveStatus.ERROR, onClick = onRetrySave),
                ) {
                    val (dotColor, label) = when (ui.saveStatus) {
                        SaveStatus.SAVED -> Moss to "Saved"
                        SaveStatus.SAVING -> Color(0xFFC08A2E) to "Saving…"
                        SaveStatus.DIRTY -> Color(0xFFC08A2E) to "Saving…"
                        SaveStatus.ERROR -> Color(0xFFB3261E) to "Save failed — tap to retry"
                    }
                    Box(Modifier.size(6.dp).clip(CircleShape).background(dotColor))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "$label  ·  Page ${ui.pageIndex + 1} of ${ui.pageCount}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (ui.saveStatus == SaveStatus.ERROR) Color(0xFFB3261E) else Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(onClick = onToggleTwoFinger) {
                Box(
                    Modifier.size(36.dp).clip(RoundedCornerShape(11.dp))
                        .background(if (twoFingerOnly) VermilionSoft else Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.PanTool,
                        contentDescription = if (twoFingerOnly) "Two-finger mode on" else "Two-finger mode off",
                        tint = if (twoFingerOnly) Vermilion else Muted,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (ui.endless) {
                IconButton(onClick = onToggleBoundaries) {
                    Box(
                        Modifier.size(36.dp).clip(RoundedCornerShape(11.dp))
                            .background(if (showBoundaries) VermilionSoft else Color.Transparent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Outlined.BorderHorizontal,
                            contentDescription = if (showBoundaries) "Hide page breaks" else "Show page breaks",
                            tint = if (showBoundaries) Vermilion else Muted,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }
            }
            Box {
                IconButton(onClick = { onMenuOpenChange(true) }) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = "Editor options", tint = Muted)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { onMenuOpenChange(false) }) {
                    if (ui.endless) {
                        DropdownMenuItem(
                            text = { Text("Page break indicators") },
                            leadingIcon = {
                                if (showBoundaries) Icon(Icons.Outlined.Check, contentDescription = null, tint = Vermilion)
                            },
                            onClick = onToggleBoundaries,
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Two-finger pan & zoom") },
                        leadingIcon = {
                            if (twoFingerOnly) Icon(Icons.Outlined.Check, contentDescription = null, tint = Vermilion)
                        },
                        onClick = onToggleTwoFinger,
                    )
                    DropdownMenuItem(
                        text = { Text("Draw with finger") },
                        leadingIcon = {
                            if (drawWithFinger) Icon(Icons.Outlined.Check, contentDescription = null, tint = Vermilion)
                        },
                        onClick = onToggleFinger,
                    )
                    DropdownMenuItem(
                        text = { Text("S Pen button erases") },
                        leadingIcon = {
                            if (spenButtonErases) Icon(Icons.Outlined.Check, contentDescription = null, tint = Vermilion)
                        },
                        onClick = onToggleSpenButtonErase,
                    )
                    DropdownMenuItem(
                        text = { Text("Fit width") },
                        onClick = onFitWidth,
                    )
                }
            }
        }
        HorizontalDivider(color = Line, thickness = 1.dp)
    }
}

@Composable
private fun EditorToolbar(
    modifier: Modifier = Modifier,
    selectedTool: Tool,
    onSelectTool: (Tool) -> Unit,
    selectedColor: Int,
    paletteColors: List<Int>,
    selectedColorIndex: Int,
    onSelectColor: (Int) -> Unit,
    onAddCustomColor: () -> Unit,
    onRemoveCustomColor: (Int) -> Unit,
    straightHighlight: Boolean,
    onToggleStraightHighlight: () -> Unit,
    markerStyle: Boolean,
    selectedSizeIndex: Int,
    onSelectSize: (Int) -> Unit,
    canUndo: Boolean,
    canRedo: Boolean,
    hasSelection: Boolean,
    hasTextSelection: Boolean,
    onApplyTextStyle: (AnnotationType) -> Unit,
    onClearTextSelection: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onDelete: () -> Unit,
) {
    val selectionMode = selectedTool == Tool.SELECT && hasSelection
    val showColors = selectionMode || selectedTool == Tool.PEN || selectedTool == Tool.HIGHLIGHTER ||
        selectedTool == Tool.UNDERLINE || selectedTool == Tool.STRIKEOUT || selectedTool == Tool.SQUIGGLY
    val isEraser = selectedTool == Tool.ERASER
    val sizes = when {
        markerStyle -> MARKER_WIDTHS
        isEraser -> ERASER_RADII
        else -> PEN_WIDTHS
    }
    val sizeRadii = when {
        markerStyle -> listOf(3.5f, 5.5f, 7.5f)
        isEraser -> listOf(4.5f, 7f, 10f)
        else -> listOf(2.2f, 3.4f, 4.8f)
    }
    val activeRgb = Color(0xFF000000.toInt() or selectedColor)
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = Card,
        border = BorderStroke(1.dp, Line),
        shadowElevation = 10.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
            // Row 1 — colors and sizes (or a short hint for eraser/select)
            Box(Modifier.fillMaxWidth().height(38.dp), contentAlignment = Alignment.CenterStart) {
                if (selectedTool == Tool.TEXT) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (hasTextSelection) {
                            TextStyleChip("Highlight") { onApplyTextStyle(AnnotationType.HIGHLIGHT) }
                            TextStyleChip("Underline") { onApplyTextStyle(AnnotationType.UNDERLINE) }
                            TextStyleChip("Strikeout") { onApplyTextStyle(AnnotationType.STRIKEOUT) }
                            TextStyleChip("Squiggly") { onApplyTextStyle(AnnotationType.SQUIGGLY) }
                            Box(Modifier.padding(horizontal = 2.dp).width(1.dp).height(22.dp).background(Line))
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(1.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            paletteColors.forEachIndexed { index, rgb ->
                                ColorSwatch(
                                    rgb = rgb,
                                    selected = selectedColorIndex == index,
                                    onClick = { onSelectColor(index) },
                                    onLongClick = if (index >= PEN_COLORS.size) ({ onRemoveCustomColor(index) }) else null,
                                )
                            }
                            CustomColorButton(onClick = onAddCustomColor)
                        }
                        if (!hasTextSelection) {
                            Text(
                                "Drag across PDF text to select it",
                                style = MaterialTheme.typography.bodySmall,
                                color = Muted,
                                modifier = Modifier.padding(start = 4.dp),
                            )
                        }
                    }
                } else if (showColors || isEraser) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                            sizes.forEachIndexed { index, _ ->
                                SizeButton(
                                    index = index,
                                    selected = index == selectedSizeIndex,
                                    color = if (isEraser) Color(0xFF84796B) else activeRgb,
                                    radii = sizeRadii,
                                    onClick = { onSelectSize(index) },
                                )
                            }
                        }
                        if (showColors) {
                            Spacer(Modifier.width(4.dp))
                            Box(Modifier.width(1.dp).height(22.dp).background(Line))
                            Spacer(Modifier.width(8.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val builtinCount = if (markerStyle) HIGHLIGHT_COLORS.size else PEN_COLORS.size
                                paletteColors.forEachIndexed { index, rgb ->
                                    ColorSwatch(
                                        rgb = rgb,
                                        selected = index == selectedColorIndex,
                                        onClick = { onSelectColor(index) },
                                        onLongClick = if (index >= builtinCount) ({ onRemoveCustomColor(index) }) else null,
                                    )
                                }
                                CustomColorButton(onClick = onAddCustomColor)
                                if (selectedTool == Tool.HIGHLIGHTER) {
                                    Surface(
                                        onClick = onToggleStraightHighlight,
                                        shape = RoundedCornerShape(9.dp),
                                        color = if (straightHighlight) VermilionSoft else Color.Transparent,
                                        border = BorderStroke(
                                            1.dp,
                                            if (straightHighlight) Vermilion.copy(alpha = 0.35f) else Line,
                                        ),
                                    ) {
                                        Text(
                                            "Straight",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (straightHighlight) Vermilion else Muted,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                        )
                                    }
                                }
                            }
                        } else {
                            Spacer(Modifier.width(10.dp))
                            Text(
                                "Drag over a stroke to erase it",
                                style = MaterialTheme.typography.bodySmall,
                                color = Muted,
                            )
                        }
                    }
                } else {
                    Text(
                        "Draw around items to select · drag to move · corners scale · top dot rotates",
                        style = MaterialTheme.typography.bodySmall,
                        color = Muted,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            // Row 2 — tools and actions
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
            ) {
                Tool.entries.forEach { t ->
                    ToolButton(
                        tool = t,
                        selected = t == selectedTool,
                        onClick = { onSelectTool(t) },
                    )
                }
                Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(30.dp).background(Line))
                ActionButton(
                    icon = { Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = "Undo", modifier = Modifier.size(21.dp)) },
                    label = "Undo",
                    enabled = canUndo,
                    onClick = onUndo,
                )
                ActionButton(
                    icon = { Icon(Icons.AutoMirrored.Outlined.Redo, contentDescription = "Redo", modifier = Modifier.size(21.dp)) },
                    label = "Redo",
                    enabled = canRedo,
                    onClick = onRedo,
                )
                if (hasSelection) {
                    ActionButton(
                        icon = { Icon(Icons.Outlined.Delete, contentDescription = "Delete selection", modifier = Modifier.size(21.dp)) },
                        label = "Delete",
                        enabled = true,
                        tint = Color(0xFFB3261E),
                        onClick = onDelete,
                    )
                }
                if (hasTextSelection) {
                    ActionButton(
                        icon = { Icon(Icons.Outlined.Close, contentDescription = "Clear text selection", modifier = Modifier.size(21.dp)) },
                        label = "Clear",
                        enabled = true,
                        onClick = onClearTextSelection,
                    )
                }
            }
        }
    }
}

@Composable
private fun TextStyleChip(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(9.dp),
        color = Card,
        border = BorderStroke(1.dp, Line),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = Ink,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun SizeButton(index: Int, selected: Boolean, color: Color, radii: List<Float>, onClick: () -> Unit) {
    Box(
        Modifier.size(32.dp).clip(CircleShape)
            .background(if (selected) VermilionSoft else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size((radii[index] * 2f).dp).clip(CircleShape)
                .background(if (selected) color else color.copy(alpha = 0.55f))
        )
    }
}

@Composable
private fun CustomColorButton(onClick: () -> Unit) {
    Box(
        Modifier.size(31.dp).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(20.dp).clip(CircleShape)
                .background(
                    Brush.sweepGradient(
                        listOf(
                            Color(0xFFE53935), Color(0xFFFB8C00), Color(0xFFFDD835),
                            Color(0xFF43A047), Color(0xFF00ACC1), Color(0xFF3949AB),
                            Color(0xFF8E24AA), Color(0xFFD81B60), Color(0xFFE53935),
                        )
                    )
                )
                .border(1.dp, Color(0x33000000), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Outlined.Palette,
                contentDescription = "Pick a custom color",
                tint = Color.White,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

@Composable
private fun ColorPickerDialog(
    initialColor: Int,
    savedColors: List<Int>,
    onRemoveSavedColor: (Int) -> Unit,
    onDismiss: () -> Unit,
    onApply: (Int) -> Unit,
) {
    val initialHsv = remember(initialColor) { rgbToHsv(initialColor) }
    var hue by remember { mutableStateOf(initialHsv[0]) }
    var sat by remember { mutableStateOf(initialHsv[1]) }
    var value by remember { mutableStateOf(initialHsv[2]) }
    var hexText by remember { mutableStateOf(formatHexColor(initialColor)) }

    fun applyHsv(newHue: Float, newSat: Float, newValue: Float, updateHex: Boolean = true) {
        hue = newHue.coerceIn(0f, 359.99f)
        sat = newSat.coerceIn(0f, 1f)
        value = newValue.coerceIn(0f, 1f)
        if (updateHex) hexText = formatHexColor(hsvToRgbInt(hue, sat, value))
    }

    fun loadColor(rgb: Int) {
        val hsv = rgbToHsv(rgb)
        applyHsv(hsv[0], hsv[1], hsv[2])
    }

    val currentRgb = hsvToRgbInt(hue, sat, value)
    val currentColor = Color(0xFF000000.toInt() or currentRgb)

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Card,
            border = BorderStroke(1.dp, Line),
            shadowElevation = 12.dp,
        ) {
            Column(Modifier.widthIn(min = 300.dp, max = 360.dp).padding(20.dp)) {
                Text("Custom color", style = MaterialTheme.typography.titleLarge, color = Ink)
                Spacer(Modifier.height(14.dp))

                // Saturation / value square.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(168.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .pointerInput(hue) {
                            fun handle(pos: Offset) {
                                val s = (pos.x / size.width).coerceIn(0f, 1f)
                                val v = (1f - pos.y / size.height).coerceIn(0f, 1f)
                                applyHsv(hue, s, v)
                            }
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                handle(down.position)
                                down.consume()
                                drag(down.id) { change ->
                                    handle(change.position)
                                    change.consume()
                                }
                            }
                        }
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawRect(Color(0xFF000000.toInt() or hsvToRgbInt(hue, 1f, 1f)))
                        drawRect(brush = Brush.horizontalGradient(listOf(Color.White, Color.Transparent)))
                        drawRect(brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                        val cx = (sat.coerceIn(0f, 1f) * size.width)
                        val cy = ((1f - value.coerceIn(0f, 1f)) * size.height)
                        drawCircle(Color.Black.copy(alpha = 0.45f), radius = 11.dp.toPx(), center = Offset(cx, cy), style = Stroke(2.5.dp.toPx()))
                        drawCircle(Color.White, radius = 9.dp.toPx(), center = Offset(cx, cy), style = Stroke(2.5.dp.toPx()))
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Hue strip.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .pointerInput(Unit) {
                            fun handle(pos: Offset) {
                                val h = (pos.x / size.width).coerceIn(0f, 1f) * 359.99f
                                applyHsv(h, sat, value)
                            }
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                handle(down.position)
                                down.consume()
                                drag(down.id) { change ->
                                    handle(change.position)
                                    change.consume()
                                }
                            }
                        }
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawRect(
                            brush = Brush.horizontalGradient(
                                listOf(
                                    Color(0xFFFF0000), Color(0xFFFFFF00), Color(0xFF00FF00),
                                    Color(0xFF00FFFF), Color(0xFF0000FF), Color(0xFFFF00FF),
                                    Color(0xFFFF0000),
                                )
                            )
                        )
                        val pad = 11.dp.toPx()
                        val cx = (hue / 360f * size.width).coerceIn(pad, size.width - pad)
                        drawCircle(Color.Black.copy(alpha = 0.35f), radius = 10.5.dp.toPx(), center = Offset(cx, size.height / 2f), style = Stroke(3.5.dp.toPx()))
                        drawCircle(Color.White, radius = 9.dp.toPx(), center = Offset(cx, size.height / 2f), style = Stroke(3.dp.toPx()))
                    }
                }

                Spacer(Modifier.height(14.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                            .background(currentColor)
                            .border(1.dp, Line, RoundedCornerShape(12.dp))
                    )
                    Spacer(Modifier.width(12.dp))
                    OutlinedTextField(
                        value = hexText,
                        onValueChange = { input ->
                            var cleaned = input.uppercase(Locale.US)
                            if (!cleaned.startsWith("#")) cleaned = "#$cleaned"
                            cleaned = cleaned.filter { it == '#' || it in "0123456789ABCDEF" }.take(7)
                            hexText = cleaned
                            val digits = cleaned.removePrefix("#")
                            if (digits.length == 6) {
                                val parsed = digits.toIntOrNull(16)
                                if (parsed != null) {
                                    val hsv = rgbToHsv(parsed)
                                    applyHsv(hsv[0], hsv[1], hsv[2], updateHex = false)
                                }
                            }
                        },
                        singleLine = true,
                        label = { Text("Hex") },
                        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 15.sp),
                        modifier = Modifier.weight(1f),
                    )
                }

                if (savedColors.isNotEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    Text("Saved custom colors", style = MaterialTheme.typography.labelMedium, color = Muted)
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        savedColors.forEach { rgb ->
                            val saved = Color(0xFF000000.toInt() or (rgb and 0xFFFFFF))
                            Box(Modifier.size(36.dp)) {
                                Box(
                                    Modifier.size(30.dp).align(Alignment.Center).clip(CircleShape)
                                        .background(saved)
                                        .border(
                                            if (rgb == currentRgb) 2.dp else 1.dp,
                                            if (rgb == currentRgb) Vermilion else Color(0x33000000),
                                            CircleShape,
                                        )
                                        .clickable { loadColor(rgb) }
                                )
                                Box(
                                    Modifier.size(17.dp).align(Alignment.TopEnd).clip(CircleShape)
                                        .background(Ink)
                                        .clickable { onRemoveSavedColor(rgb) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        Icons.Outlined.Close,
                                        contentDescription = "Remove saved color",
                                        tint = Color.White,
                                        modifier = Modifier.size(11.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss) { Text("Cancel", color = Muted) }
                    Spacer(Modifier.width(6.dp))
                    Button(
                        onClick = { onApply(currentRgb) },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Vermilion, contentColor = Color.White),
                    ) { Text("Use color") }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ColorSwatch(
    rgb: Int,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val color = Color(0xFF000000.toInt() or rgb)
    val gesture = if (onLongClick != null) {
        Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
    } else {
        Modifier.clickable(onClick = onClick)
    }
    Box(
        Modifier.size(31.dp).clip(CircleShape)
            .background(if (selected) VermilionSoft else Color.Transparent)
            .then(gesture),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(if (selected) 21.dp else 19.dp).clip(CircleShape)
                .background(color)
                .border(1.dp, Color(0x33000000), CircleShape)
        )
    }
}

@Composable
private fun ToolButton(tool: Tool, selected: Boolean, onClick: () -> Unit) {
    val fg = if (selected) Vermilion else Muted
    Column(
        Modifier.clip(RoundedCornerShape(13.dp))
            .background(if (selected) VermilionSoft else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ToolGlyph(tool = tool, color = fg, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(2.dp))
        Text(
            tool.label,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            fontSize = 9.5.sp,
            letterSpacing = 0.2.sp,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun ActionButton(
    icon: @Composable () -> Unit,
    label: String,
    enabled: Boolean,
    tint: Color = Muted,
    onClick: () -> Unit,
) {
    val alpha = if (enabled) 1f else 0.35f
    Column(
        Modifier.clip(RoundedCornerShape(13.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.material3.LocalContentColor provides tint.copy(alpha = alpha)
            ) { icon() }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = tint.copy(alpha = alpha),
            fontSize = 9.5.sp,
            letterSpacing = 0.2.sp,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** Hand-drawn style tool icons so every tool is recognizable without relying on generic Material glyphs. */
@Composable
private fun ToolGlyph(tool: Tool, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension / 24f
        fun o(x: Float, y: Float) = Offset(x * s, y * s)
        val stroke = Stroke(width = 1.75f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (tool) {
            Tool.PEN -> {
                val body = Path().apply {
                    moveTo(5f * s, 19f * s)
                    lineTo(6.6f * s, 14.2f * s)
                    lineTo(15.6f * s, 5.2f * s)
                    cubicTo(16.4f * s, 4.4f * s, 17.5f * s, 4.2f * s, 18.4f * s, 4.8f * s)
                    lineTo(19.2f * s, 5.6f * s)
                    cubicTo(19.8f * s, 6.5f * s, 19.6f * s, 7.6f * s, 18.8f * s, 8.4f * s)
                    lineTo(9.8f * s, 17.4f * s)
                    close()
                }
                drawPath(body, color, style = stroke)
                drawLine(color, o(6.6f, 14.2f), o(9.8f, 17.4f), strokeWidth = 1.4f * s, cap = StrokeCap.Round)
            }
            Tool.HIGHLIGHTER -> {
                val body = Path().apply {
                    moveTo(9.5f * s, 7.5f * s)
                    lineTo(14.5f * s, 3.8f * s)
                    lineTo(20.2f * s, 9.5f * s)
                    lineTo(15.2f * s, 13.2f * s)
                }
                drawPath(body, color, style = stroke)
                val tip = Path().apply {
                    moveTo(9.5f * s, 7.5f * s)
                    lineTo(5.2f * s, 12.8f * s)
                    lineTo(9.2f * s, 16.8f * s)
                    lineTo(15.2f * s, 13.2f * s)
                }
                drawPath(tip, color, style = stroke)
                drawLine(color, o(4f, 20.5f), o(15f, 20.5f), strokeWidth = 2.8f * s, cap = StrokeCap.Round)
            }
            Tool.UNDERLINE -> {
                val u = Path().apply {
                    moveTo(7f * s, 4.5f * s)
                    lineTo(7f * s, 12f * s)
                    cubicTo(7f * s, 16.5f * s, 9.5f * s, 17.8f * s, 12f * s, 17.8f * s)
                    cubicTo(14.5f * s, 17.8f * s, 17f * s, 16.5f * s, 17f * s, 12f * s)
                    lineTo(17f * s, 4.5f * s)
                }
                drawPath(u, color, style = stroke)
                drawLine(color, o(5f, 21f), o(19f, 21f), strokeWidth = 1.9f * s, cap = StrokeCap.Round)
            }
            Tool.STRIKEOUT -> {
                val sPath = Path().apply {
                    moveTo(17f * s, 6.2f * s)
                    cubicTo(15f * s, 3.8f * s, 8.6f * s, 4f * s, 8.2f * s, 8.2f * s)
                    cubicTo(7.9f * s, 11.6f * s, 16.2f * s, 11f * s, 16f * s, 15f * s)
                    cubicTo(15.8f * s, 19f * s, 9f * s, 19.2f * s, 7f * s, 16.6f * s)
                }
                drawPath(sPath, color, style = stroke)
                drawLine(color, o(5f, 11.6f), o(19f, 11.6f), strokeWidth = 1.7f * s, cap = StrokeCap.Round)
            }
            Tool.SQUIGGLY -> {
                val wave = Path().apply {
                    moveTo(4f * s, 14f * s)
                    cubicTo(5.5f * s, 8.5f * s, 7.5f * s, 8.5f * s, 9f * s, 14f * s)
                    cubicTo(10.5f * s, 19.5f * s, 12.5f * s, 19.5f * s, 14f * s, 14f * s)
                    cubicTo(15.5f * s, 8.5f * s, 17.5f * s, 8.5f * s, 19f * s, 14f * s)
                    cubicTo(19.8f * s, 16.6f * s, 20.4f * s, 17.2f * s, 21f * s, 17f * s)
                }
                drawPath(wave, color, style = stroke)
                drawLine(color, o(4.5f, 20.5f), o(19.5f, 20.5f), strokeWidth = 1.3f * s, cap = StrokeCap.Round)
            }
            Tool.ERASER -> {
                val e = Path().apply {
                    moveTo(4.8f * s, 15.5f * s)
                    lineTo(12.2f * s, 8.1f * s)
                    cubicTo(13f * s, 7.3f * s, 14.2f * s, 7.2f * s, 15f * s, 8f * s)
                    lineTo(19.2f * s, 12.2f * s)
                    cubicTo(20f * s, 13f * s, 20f * s, 14.2f * s, 19.1f * s, 15f * s)
                    lineTo(11.6f * s, 21f * s)
                    close()
                }
                drawPath(e, color, style = stroke)
                drawLine(color, o(9f, 11.3f), o(15.2f, 17.5f), strokeWidth = 1.5f * s, cap = StrokeCap.Round)
                drawLine(color, o(4f, 21f), o(21f, 21f), strokeWidth = 1.2f * s, cap = StrokeCap.Round, alpha = 0.5f)
            }
            Tool.SELECT -> {
                val dash = PathEffect.dashPathEffect(floatArrayOf(3.2f * s, 2.6f * s))
                val r = 5f * s
                val l = 5f * s
                val rr = 19f * s
                val b = 19f * s
                drawLine(color, o(5f, 6f), o(5f, 18f), strokeWidth = 1.5f * s, pathEffect = dash, cap = StrokeCap.Round)
                drawLine(color, o(19f, 6f), o(19f, 18f), strokeWidth = 1.5f * s, pathEffect = dash, cap = StrokeCap.Round)
                drawLine(color, o(6f, 5f), o(18f, 5f), strokeWidth = 1.5f * s, pathEffect = dash, cap = StrokeCap.Round)
                drawLine(color, o(6f, 19f), o(18f, 19f), strokeWidth = 1.5f * s, pathEffect = dash, cap = StrokeCap.Round)
                drawCircle(color, radius = 1.9f * s, center = Offset(l, b))
                drawCircle(color, radius = 1.9f * s, center = Offset(rr, b))
                // inner small check-like mark
                drawLine(color, o(9.5f, 12.5f), o(11.5f, 14.5f), strokeWidth = 1.5f * s, cap = StrokeCap.Round)
                drawLine(color, o(11.5f, 14.5f), o(15f, 10f), strokeWidth = 1.5f * s, cap = StrokeCap.Round)
                if (r <= 0f) Unit
            }
            Tool.TEXT -> {
                // Text cursor with selection bars.
                drawLine(color, o(8f, 5.5f), o(16f, 5.5f), strokeWidth = 1.8f * s, cap = StrokeCap.Round)
                drawLine(color, o(12f, 5.5f), o(12f, 18.5f), strokeWidth = 1.8f * s, cap = StrokeCap.Round)
                drawLine(color, o(8f, 18.5f), o(16f, 18.5f), strokeWidth = 1.8f * s, cap = StrokeCap.Round)
                drawLine(color, o(4f, 8f), o(4f, 16f), strokeWidth = 1.2f * s, cap = StrokeCap.Round, alpha = 0.45f)
                drawLine(color, o(20f, 8f), o(20f, 16f), strokeWidth = 1.2f * s, cap = StrokeCap.Round, alpha = 0.45f)
            }
        }
    }
}
