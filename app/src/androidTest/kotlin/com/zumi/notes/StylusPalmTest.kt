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
