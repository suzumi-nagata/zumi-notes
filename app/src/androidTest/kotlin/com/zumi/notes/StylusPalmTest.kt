package com.zumi.notes

import android.net.Uri
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zumi.notes.editor.NoteCanvasView
import com.zumi.notes.input.SamsungSpenTouch
import com.zumi.notes.model.AnnotationType
import com.zumi.notes.model.PaperTemplate
import com.zumi.notes.model.Pt
import com.zumi.notes.model.Tool
import com.zumi.notes.pdf.PdfStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class StylusPalmTest {

    private fun createViewAndFile(): Pair<NoteCanvasView, File> {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        PdfStore.init(ctx)
        val file = File(ctx.cacheDir, "gesture-test-${System.nanoTime()}.pdf")
        PdfStore.createEndlessNote(ctx, Uri.fromFile(file), PaperTemplate.BLANK)
        val bytes = file.readBytes()
        val loaded = PdfStore.loadFromBytes(bytes)
        lateinit var view: NoteCanvasView
        inst.runOnMainSync {
            view = NoteCanvasView(ctx)
            val w = 1000
            val h = 1400
            view.measure(
                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, w, h)
            view.load(Uri.fromFile(file), loaded, bytes)
        }
        return view to file
    }

    private fun createView(): NoteCanvasView = createViewAndFile().first

    private fun send(view: NoteCanvasView, vararg events: MotionEvent) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            for (e in events) {
                view.dispatchTouchEvent(e)
                e.recycle()
            }
        }
    }

    private fun event(source: Int, action: Int, x: Float, y: Float, downTime: Long, time: Long): MotionEvent {
        val ev = MotionEvent.obtain(downTime, time, action, x, y, 0)
        ev.source = source
        return ev
    }

    private fun stylusButtonEvent(
        action: Int,
        x: Float,
        y: Float,
        downTime: Long,
        time: Long,
        buttonState: Int,
    ): MotionEvent {
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_STYLUS
            }
        )
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                this.x = x
                this.y = y
                pressure = 1f
                size = 1f
            }
        )
        return MotionEvent.obtain(
            downTime, time, action, 1, props, coords,
            0, buttonState, 1f, 1f, 0, 0, InputDevice.SOURCE_STYLUS, 0,
        )
    }

    private fun multiEvent(
        action: Int,
        downTime: Long,
        time: Long,
        vararg pointers: Pair<Int, Pair<Float, Float>>,
    ): MotionEvent {
        val props = Array(pointers.size) { i ->
            MotionEvent.PointerProperties().apply {
                id = pointers[i].first
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coords = Array(pointers.size) { i ->
            MotionEvent.PointerCoords().apply {
                x = pointers[i].second.first
                y = pointers[i].second.second
                pressure = 1f
                size = 1f
            }
        }
        return MotionEvent.obtain(
            downTime, time, action, pointers.size, props, coords,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
    }

    @Test
    fun lassoSelectsDrawnStrokeAndDeletesIt() {
        val view = createView()
        val s0 = SystemClock.uptimeMillis()
        send(
            view,
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_DOWN, 150f, 200f, s0, s0),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_MOVE, 200f, 230f, s0, s0 + 16),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_MOVE, 250f, 260f, s0, s0 + 32),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_UP, 250f, 260f, s0, s0 + 48),
        )
        assertEquals(1, view.annotationCountForTest())

        view.setTool(Tool.SELECT, 0x1F2430, 2.4f)
        // Right after the stylus lifts, single-finger input is treated as palm-guard pan; wait
        // out the palm guard before lassoing with a finger.
        SystemClock.sleep(1500)
        val t0 = SystemClock.uptimeMillis()
        // Draw a freehand lasso enclosing the stroke.
        send(
            view,
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_DOWN, 80f, 140f, t0, t0),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 320f, 140f, t0, t0 + 10),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 320f, 330f, t0, t0 + 20),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 80f, 330f, t0, t0 + 30),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 80f, 150f, t0, t0 + 40),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_UP, 80f, 150f, t0, t0 + 50),
        )
        assertEquals(1, view.selectedCountForTest())

        // A lasso in an empty area clears the selection.
        val t1 = t0 + 100
        send(
            view,
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_DOWN, 500f, 100f, t1, t1),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 620f, 100f, t1, t1 + 10),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 620f, 200f, t1, t1 + 20),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 500f, 200f, t1, t1 + 30),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_UP, 500f, 110f, t1, t1 + 40),
        )
        assertEquals(0, view.selectedCountForTest())

        // Lasso again and delete the selection.
        val t2 = t1 + 100
        send(
            view,
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_DOWN, 80f, 140f, t2, t2),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 320f, 140f, t2, t2 + 10),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 320f, 330f, t2, t2 + 20),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 80f, 330f, t2, t2 + 30),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_UP, 80f, 150f, t2, t2 + 40),
        )
        assertEquals(1, view.selectedCountForTest())
        view.deleteSelection()
        assertEquals(0, view.annotationCountForTest())
    }

    @Test
    fun twoFingerPinchZoomsEvenInTwoFingerOnlyMode() {
        val view = createView()
        view.twoFingerOnly = true
        view.drawWithFinger = true
        val minScale = view.scaleForTest()
        val t0 = SystemClock.uptimeMillis()
        val down = MotionEvent.ACTION_DOWN
        val pDown = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        val pUp = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        send(
            view,
            multiEvent(down, t0, t0, 0 to (400f to 500f)),
            multiEvent(pDown, t0, t0 + 10, 0 to (400f to 500f), 1 to (600f to 500f)),
            multiEvent(MotionEvent.ACTION_MOVE, t0, t0 + 20, 0 to (350f to 500f), 1 to (650f to 500f)),
            multiEvent(MotionEvent.ACTION_MOVE, t0, t0 + 30, 0 to (250f to 500f), 1 to (750f to 500f)),
            multiEvent(pUp, t0, t0 + 40, 0 to (250f to 500f)),
            multiEvent(MotionEvent.ACTION_UP, t0, t0 + 50, 0 to (250f to 500f)),
        )
        assertEquals(0, view.annotationCountForTest())
        assertTrue(
            "pinch should zoom in: scale=${view.scaleForTest()} min=$minScale",
            view.scaleForTest() > minScale * 1.4f,
        )
    }

    @Test
    fun parallelTwoFingerScrollDoesNotZoomFromSmallSpanChanges() {
        val view = createView()
        view.bottomInsetPx = 400f
        val minScale = view.scaleForTest()
        val t0 = SystemClock.uptimeMillis()
        val down = MotionEvent.ACTION_DOWN
        val pDown = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        val pUp = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        send(
            view,
            multiEvent(down, t0, t0, 0 to (400f to 800f)),
            multiEvent(pDown, t0, t0 + 10, 0 to (400f to 800f), 1 to (600f to 800f)),
            // Fingers slide up together (scrolling down); their span shrinks by 20px (inside the
            // 9%/16dp dead zone).
            multiEvent(MotionEvent.ACTION_MOVE, t0, t0 + 20, 0 to (410f to 700f), 1 to (590f to 700f)),
            multiEvent(MotionEvent.ACTION_MOVE, t0, t0 + 30, 0 to (410f to 600f), 1 to (590f to 600f)),
            multiEvent(MotionEvent.ACTION_MOVE, t0, t0 + 40, 0 to (415f to 500f), 1 to (585f to 500f)),
            multiEvent(pUp, t0, t0 + 50, 0 to (415f to 500f)),
            multiEvent(MotionEvent.ACTION_UP, t0, t0 + 60, 0 to (415f to 500f)),
        )
        assertEquals(0, view.annotationCountForTest())
        assertEquals("parallel two-finger scroll must not zoom", minScale, view.scaleForTest(), 0.001f)
        assertTrue("expected the page to scroll, scrollY=${view.scrollYForTest()}", view.scrollYForTest() < -50f)
    }

    @Test
    fun stylusDrawsWhenFingerDrawingIsDisabled() {
        val view = createView()
        view.drawWithFinger = false
        val t0 = SystemClock.uptimeMillis()
        send(
            view,
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_DOWN, 100f, 200f, t0, t0),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_MOVE, 200f, 260f, t0, t0 + 16),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_MOVE, 300f, 320f, t0, t0 + 32),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_UP, 300f, 320f, t0, t0 + 48),
        )
        assertEquals(1, view.annotationCountForTest())
        assertEquals(AnnotationType.PEN, view.annotationsForTest().single().type)
    }

    @Test
    fun fingerTouchWhileStylusIsDownIsIgnoredEvenWhenFingerDrawingIsOn() {
        val view = createView()
        view.drawWithFinger = true
        val s0 = SystemClock.uptimeMillis()
        val f0 = s0 + 5
        // Stylus draws; a palm/finger stream touches, drags, and lifts in the middle of the stroke.
        send(
            view,
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_DOWN, 400f, 400f, s0, s0),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_DOWN, 700f, 500f, f0, f0),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 800f, 650f, f0, f0 + 20),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 850f, 750f, f0, f0 + 40),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_UP, 850f, 750f, f0, f0 + 60),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_MOVE, 500f, 480f, s0, s0 + 80),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_UP, 500f, 480f, s0, s0 + 100),
        )
        assertEquals(1, view.annotationCountForTest())
        val ann = view.annotationsForTest().single()
        assertEquals(AnnotationType.PEN, ann.type)
        val maxX = ann.paths.flatten().maxOf { it.x }
        // Stylus ended at screen x=500. The palm reached x=850 and must not have been drawn.
        val scale = 1000f / PdfStore.A4_WIDTH
        assertTrue("stroke should stay near the stylus path, maxX=$maxX", maxX < 600f / scale)
    }

    @Test
    fun twoFingerOnlyIgnoresSingleFingerForDrawingAndScrolling() {
        val view = createView()
        view.twoFingerOnly = true
        view.drawWithFinger = true
        val t0 = SystemClock.uptimeMillis()
        send(
            view,
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_DOWN, 150f, 300f, t0, t0),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 150f, 500f, t0, t0 + 16),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 150f, 800f, t0, t0 + 32),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_UP, 150f, 800f, t0, t0 + 48),
        )
        assertEquals(0, view.annotationCountForTest())
        assertEquals(0f, view.scrollYForTest())

        // The stylus still draws normally in two-finger mode.
        val s0 = t0 + 100
        send(
            view,
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_DOWN, 300f, 300f, s0, s0),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_MOVE, 400f, 380f, s0, s0 + 16),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_UP, 400f, 380f, s0, s0 + 32),
        )
        assertEquals(1, view.annotationCountForTest())
        assertEquals(AnnotationType.PEN, view.annotationsForTest().single().type)
    }

    @Test
    fun singleFingerScrollsPageWhenTwoFingerModeIsOff() {
        val view = createView()
        view.twoFingerOnly = false
        view.drawWithFinger = false
        val t0 = SystemClock.uptimeMillis()
        send(
            view,
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_DOWN, 500f, 900f, t0, t0),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 500f, 800f, t0, t0 + 16),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 500f, 600f, t0, t0 + 32),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 500f, 400f, t0, t0 + 48),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_UP, 500f, 400f, t0, t0 + 64),
        )
        assertEquals(0, view.annotationCountForTest())
        assertTrue("expected the page to scroll down, scrollY=${view.scrollYForTest()}", view.scrollYForTest() < 0f)
    }

    @Test
    fun unusedProvisionalPageIsNotSavedAndErasingTheLastPageTrimsIt() {
        val (view, file) = createViewAndFile()
        view.twoFingerOnly = false
        view.drawWithFinger = false
        view.bottomInsetPx = 400f
        val t0 = SystemClock.uptimeMillis()
        send(
            view,
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_DOWN, 500f, 1200f, t0, t0),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 500f, 900f, t0, t0 + 16),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 500f, 500f, t0, t0 + 32),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 500f, 100f, t0, t0 + 48),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_UP, 500f, 100f, t0, t0 + 64),
        )
        assertTrue("expected a provisional page, pages=${view.pageCountForTest()}", view.pageCountForTest() >= 2)
        assertEquals(0, view.annotationCountForTest())

        val latch1 = CountDownLatch(1)
        val ok1 = AtomicBoolean(false)
        view.saveThen { ok ->
            ok1.set(ok)
            latch1.countDown()
        }
        assertTrue(latch1.await(5, TimeUnit.SECONDS))
        assertTrue(ok1.get())
        assertEquals(1, PdfStore.loadFromBytes(file.readBytes()).metrics.pages.size)

        // Draw on the provisional page: it is now used and must be saved.
        val s0 = SystemClock.uptimeMillis()
        send(
            view,
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_DOWN, 300f, 700f, s0, s0),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_MOVE, 380f, 740f, s0, s0 + 16),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_UP, 380f, 740f, s0, s0 + 32),
        )
        assertEquals(1, view.annotationCountForTest())
        val drawn = view.annotationsForTest().single()
        val scale = view.scaleForTest()
        val scrollY = view.scrollYForTest()
        assertTrue(
            "stroke should land on page 2: scrollY=$scrollY scale=$scale contentY=${(700f - scrollY) / scale} " +
                "pages=${view.pageCountForTest()} points=${drawn.paths.flatten().take(4)}",
            drawn.paths.flatten().any { it.y >= PdfStore.A4_HEIGHT },
        )
        val latch2 = CountDownLatch(1)
        val ok2 = AtomicBoolean(false)
        view.saveThen { ok ->
            ok2.set(ok)
            latch2.countDown()
        }
        assertTrue(latch2.await(10, TimeUnit.SECONDS))
        assertTrue(ok2.get())
        val withPage2 = PdfStore.loadFromBytes(file.readBytes())
        assertEquals(2, withPage2.metrics.pages.size)
        assertTrue(
            "stroke should be on page 2",
            withPage2.annotations.single().paths.flatten().all { it.y >= PdfStore.A4_HEIGHT },
        )

        // Undoing the only stroke on page 2 trims the empty trailing page again.
        view.undo()
        assertEquals(0, view.annotationCountForTest())
        val latch3 = CountDownLatch(1)
        val ok3 = AtomicBoolean(false)
        view.saveThen { ok ->
            ok3.set(ok)
            latch3.countDown()
        }
        assertTrue(latch3.await(10, TimeUnit.SECONDS))
        assertTrue(ok3.get())
        assertEquals(1, PdfStore.loadFromBytes(file.readBytes()).metrics.pages.size)
    }

    @Test
    fun selectedStrokeColorAndWidthCanBeChangedAndUndone() {
        val view = createView()
        val s0 = SystemClock.uptimeMillis()
        send(
            view,
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_DOWN, 150f, 200f, s0, s0),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_MOVE, 250f, 230f, s0, s0 + 16),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_MOVE, 350f, 260f, s0, s0 + 32),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_UP, 350f, 260f, s0, s0 + 48),
        )
        assertEquals(1, view.annotationCountForTest())
        view.setTool(Tool.SELECT, 0x1F2430, 2.4f)
        SystemClock.sleep(1500)
        val t0 = SystemClock.uptimeMillis()
        send(
            view,
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_DOWN, 80f, 130f, t0, t0),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 420f, 130f, t0, t0 + 10),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 420f, 330f, t0, t0 + 20),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 80f, 330f, t0, t0 + 30),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 80f, 140f, t0, t0 + 40),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_UP, 80f, 140f, t0, t0 + 50),
        )
        assertEquals(1, view.selectedCountForTest())
        assertTrue(view.applySelectionColor(0xAA3355))
        assertEquals(0xAA3355, view.annotationsForTest().single().color)
        assertEquals(1, view.selectedCountForTest())
        assertTrue(view.applySelectionWidth(3.6f, 15f, 2.8f))
        assertEquals(3.6f, view.annotationsForTest().single().width, 0.001f)
        assertEquals(1, view.selectedCountForTest())
        view.undo()
        assertEquals(2.4f, view.annotationsForTest().single().width, 0.001f)
        assertEquals(0xAA3355, view.annotationsForTest().single().color)
    }

    @Test
    fun straightHighlightDrawsStraightTwoPointHighlight() {
        val view = createView()
        view.straightHighlight = true
        view.setTool(Tool.HIGHLIGHTER, 0x33AA55, 10f)
        val s0 = SystemClock.uptimeMillis()
        send(
            view,
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_DOWN, 200f, 400f, s0, s0),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_MOVE, 400f, 460f, s0, s0 + 16),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_MOVE, 600f, 400f, s0, s0 + 32),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_UP, 600f, 400f, s0, s0 + 48),
        )
        assertEquals(1, view.annotationCountForTest())
        val ann = view.annotationsForTest().single()
        assertEquals(AnnotationType.HIGHLIGHT, ann.type)
        assertEquals(10f, ann.width, 0.001f)
        assertEquals(1, ann.paths.size)
        val path = ann.paths.single()
        assertEquals("straight highlight should store only its two endpoints", 2, path.size)
        assertEquals(path[0].y, path[1].y, 0.01f)
        assertTrue("highlight should span the drag distance", path[1].x - path[0].x > 100f)
    }

    @Test
    fun selectionHandlesScaleAndRotateSelectedStroke() {
        val view = createView()
        val s0 = SystemClock.uptimeMillis()
        send(
            view,
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_DOWN, 150f, 300f, s0, s0),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_MOVE, 250f, 300f, s0, s0 + 16),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_MOVE, 350f, 300f, s0, s0 + 32),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_UP, 350f, 300f, s0, s0 + 48),
        )
        view.setTool(Tool.SELECT, 0x1F2430, 2.4f)
        SystemClock.sleep(1500)
        val t0 = SystemClock.uptimeMillis()
        send(
            view,
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_DOWN, 100f, 250f, t0, t0),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 420f, 250f, t0, t0 + 10),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 420f, 350f, t0, t0 + 20),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 100f, 350f, t0, t0 + 30),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 100f, 260f, t0, t0 + 40),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_UP, 100f, 260f, t0, t0 + 50),
        )
        assertEquals(1, view.selectedCountForTest())
        val b0 = view.selectionBoundsForTest()!!
        val scale = view.scaleForTest()
        val scrollY = view.scrollYForTest()
        val density = view.resources.displayMetrics.density
        fun toScreen(p: Pt) = Pt(p.x * scale, p.y * scale + scrollY)
        fun rectOf(b: android.graphics.RectF) = android.graphics.RectF(b.left - 5f, b.top - 5f, b.right + 5f, b.bottom + 5f)

        // Drag the bottom-right corner outward to scale up around the top-left anchor.
        val r0 = rectOf(b0)
        val br = toScreen(Pt(r0.right, r0.bottom))
        val t1 = t0 + 100
        send(
            view,
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_DOWN, br.x, br.y, t1, t1),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, br.x + 120f, br.y + 120f, t1, t1 + 16),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_UP, br.x + 120f, br.y + 120f, t1, t1 + 32),
        )
        val b1 = view.selectionBoundsForTest()!!
        assertTrue("scaling should widen the selection: ${b0.width()} -> ${b1.width()}", b1.width() > b0.width() * 1.15f)

        view.undo()
        val restored = view.selectionBoundsForTest()!!
        assertEquals(b0.width(), restored.width(), 0.05f)

        // Drag the top rotate handle to the right of the center (~90 degrees).
        val r1 = rectOf(restored)
        val rotContent = Pt(r1.centerX(), r1.top - 28f * density / scale)
        val rotScreen = toScreen(rotContent)
        val rightScreen = toScreen(Pt(r1.right, r1.centerY()))
        val t2 = t1 + 200
        send(
            view,
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_DOWN, rotScreen.x, rotScreen.y, t2, t2),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, rightScreen.x, rightScreen.y, t2, t2 + 16),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_UP, rightScreen.x, rightScreen.y, t2, t2 + 32),
        )
        val b2 = view.selectionBoundsForTest()!!
        assertTrue(
            "rotating a horizontal stroke by ~90° should make it taller than wide: ${b2.width()}x${b2.height()}",
            b2.height() > b2.width() * 4f,
        )
        assertEquals(
            "selection box should rotate with its contents",
            kotlin.math.PI.toFloat() / 2f,
            view.selectionFrameRotationForTest(),
            0.05f,
        )
    }

    @Test
    fun edgeHandlesScaleOneAxisOnly() {
        val view = createView()
        val s0 = SystemClock.uptimeMillis()
        send(
            view,
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_DOWN, 150f, 300f, s0, s0),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_MOVE, 250f, 300f, s0, s0 + 16),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_MOVE, 350f, 300f, s0, s0 + 32),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_UP, 350f, 300f, s0, s0 + 48),
        )
        view.setTool(Tool.SELECT, 0x1F2430, 2.4f)
        SystemClock.sleep(1500)
        val t0 = SystemClock.uptimeMillis()
        send(
            view,
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_DOWN, 100f, 250f, t0, t0),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 420f, 250f, t0, t0 + 10),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 420f, 350f, t0, t0 + 20),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 100f, 350f, t0, t0 + 30),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 100f, 260f, t0, t0 + 40),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_UP, 100f, 260f, t0, t0 + 50),
        )
        assertEquals(1, view.selectedCountForTest())
        val b0 = view.selectionBoundsForTest()!!
        val scale = view.scaleForTest()
        val scrollY = view.scrollYForTest()
        fun toScreen(p: Pt) = Pt(p.x * scale, p.y * scale + scrollY)
        val right = toScreen(Pt(b0.right + 5f, b0.centerY()))

        val t1 = t0 + 100
        send(
            view,
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_DOWN, right.x, right.y, t1, t1),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, right.x + 120f, right.y, t1, t1 + 16),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_UP, right.x + 120f, right.y, t1, t1 + 32),
        )
        val b1 = view.selectionBoundsForTest()!!
        assertTrue("right edge handle should widen selection: ${b0.width()} -> ${b1.width()}", b1.width() > b0.width() * 1.15f)
        assertEquals("horizontal edge scale must not change height", b0.height(), b1.height(), 0.05f)
    }

    @Test
    fun stylusButtonErasesWhenEnabledAndDoesNotDraw() {
        val view = createView()
        val s0 = SystemClock.uptimeMillis()
        send(
            view,
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_DOWN, 200f, 400f, s0, s0),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_MOVE, 350f, 400f, s0, s0 + 16),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_MOVE, 500f, 400f, s0, s0 + 32),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_UP, 500f, 400f, s0, s0 + 48),
        )
        assertEquals(1, view.annotationCountForTest())

        // With the setting off, a button-held stylus still draws instead of erasing.
        view.stylusButtonErases = false
        val t1 = s0 + 100
        send(
            view,
            stylusButtonEvent(MotionEvent.ACTION_DOWN, 300f, 600f, t1, t1, MotionEvent.BUTTON_STYLUS_PRIMARY),
            stylusButtonEvent(MotionEvent.ACTION_UP, 300f, 600f, t1, t1 + 16, MotionEvent.BUTTON_STYLUS_PRIMARY),
        )
        assertEquals(2, view.annotationCountForTest())

        // When enabled, touching with the button held erases the stroke under it.
        view.stylusButtonErases = true
        val t2 = t1 + 100
        send(
            view,
            stylusButtonEvent(MotionEvent.ACTION_DOWN, 350f, 400f, t2, t2, MotionEvent.BUTTON_STYLUS_PRIMARY),
            stylusButtonEvent(MotionEvent.ACTION_MOVE, 400f, 400f, t2, t2 + 16, MotionEvent.BUTTON_STYLUS_PRIMARY),
            stylusButtonEvent(MotionEvent.ACTION_UP, 400f, 400f, t2, t2 + 32, MotionEvent.BUTTON_STYLUS_PRIMARY),
        )
        assertEquals(1, view.annotationCountForTest())
    }

    @Test
    fun samsungLegacySpenButtonActionsRewriteToEraserGesture() {
        val view = createView()
        val s0 = SystemClock.uptimeMillis()
        send(
            view,
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_DOWN, 200f, 400f, s0, s0),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_MOVE, 350f, 400f, s0, s0 + 16),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_UP, 500f, 400f, s0, s0 + 32),
        )
        assertEquals(1, view.annotationCountForTest())
        view.stylusButtonErases = true

        val t1 = s0 + 100
        // Older Samsung firmware sends private action codes 211/213/212 with no button bit.
        val down = SamsungSpenTouch.rewrite(stylusButtonEvent(211, 350f, 400f, t1, t1, 0))
        val move = SamsungSpenTouch.rewrite(stylusButtonEvent(213, 400f, 400f, t1, t1 + 16, 0))
        val up = SamsungSpenTouch.rewrite(stylusButtonEvent(212, 400f, 400f, t1, t1 + 32, 0))
        assertEquals(MotionEvent.ACTION_DOWN, down.actionMasked)
        assertEquals(MotionEvent.ACTION_MOVE, move.actionMasked)
        assertEquals(MotionEvent.ACTION_UP, up.actionMasked)
        assertTrue((down.buttonState and SamsungSpenTouch.STYLUS_BUTTON_MASK) != 0)

        val finger = MotionEvent.obtain(t1, t1, 211, 100f, 100f, 0)
        finger.source = InputDevice.SOURCE_TOUCHSCREEN
        val unchanged = SamsungSpenTouch.rewrite(finger)
        assertTrue("non-stylus events must pass through unchanged", unchanged === finger)
        finger.recycle()

        send(view, down, move, up)
        assertEquals("rewritten Samsung button contact should erase the stroke", 0, view.annotationCountForTest())
    }

    @Test
    fun eraserSizeControlsEraseReach() {
        val view = createView()
        val s0 = SystemClock.uptimeMillis()
        // Draw a horizontal stroke with the pen.
        send(
            view,
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_DOWN, 200f, 400f, s0, s0),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_MOVE, 350f, 400f, s0, s0 + 16),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_MOVE, 500f, 400f, s0, s0 + 32),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_UP, 500f, 400f, s0, s0 + 48),
        )
        assertEquals(1, view.annotationCountForTest())

        view.setTool(Tool.ERASER, 0x1F2430, 1f)
        view.eraserRadius = 2f
        val t1 = s0 + 100
        send(
            view,
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_DOWN, 350f, 410f, t1, t1),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_UP, 350f, 410f, t1, t1 + 16),
        )
        assertEquals("small eraser should not reach the stroke", 1, view.annotationCountForTest())

        view.eraserRadius = 15f
        val t2 = t1 + 100
        send(
            view,
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_DOWN, 350f, 410f, t2, t2),
            event(InputDevice.SOURCE_STYLUS, MotionEvent.ACTION_UP, 350f, 410f, t2, t2 + 16),
        )
        assertEquals("large eraser should erase the stroke", 0, view.annotationCountForTest())
    }

    @Test
    fun fingerDrawsNormallyWhenStylusIsNotActive() {
        val view = createView()
        view.drawWithFinger = true
        val t0 = SystemClock.uptimeMillis()
        send(
            view,
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_DOWN, 150f, 200f, t0, t0),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_MOVE, 250f, 260f, t0, t0 + 16),
            event(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.ACTION_UP, 250f, 260f, t0, t0 + 32),
        )
        assertEquals(1, view.annotationCountForTest())
        assertEquals(AnnotationType.PEN, view.annotationsForTest().single().type)
    }
}
