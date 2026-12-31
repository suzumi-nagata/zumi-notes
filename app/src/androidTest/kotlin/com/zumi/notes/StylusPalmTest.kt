package com.zumi.notes

import android.net.Uri
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zumi.notes.editor.NoteCanvasView
import com.zumi.notes.model.AnnotationType
import com.zumi.notes.model.PaperTemplate
import com.zumi.notes.model.Tool
import com.zumi.notes.pdf.PdfStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class StylusPalmTest {

    private fun createView(): NoteCanvasView {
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
        return view
    }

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
