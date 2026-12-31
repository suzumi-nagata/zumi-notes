package com.zumi.notes

import android.net.Uri
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.zumi.notes.editor.NoteCanvasView
import com.zumi.notes.model.AnnotationType
import com.zumi.notes.model.Pt
import com.zumi.notes.model.Tool
import com.zumi.notes.pdf.PdfStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class TextMarkupTest {

    private fun makeTextPdf(): ByteArray {
        val doc = PDDocument()
        try {
            val page = PDPage(PDRectangle.A4)
            doc.addPage(page)
            PDPageContentStream(doc, page).use { cs ->
                cs.beginText()
                cs.setFont(PDType1Font.HELVETICA, 18f)
                cs.setLeading(24f)
                cs.newLineAtOffset(72f, 700f)
                cs.showText("Hello world")
                cs.newLine()
                cs.showText("Second line")
                cs.endText()
            }
            val out = ByteArrayOutputStream()
            doc.save(out)
            return out.toByteArray()
        } finally {
            doc.close()
        }
    }

    private fun event(action: Int, x: Float, y: Float, downTime: Long, time: Long): MotionEvent {
        val ev = MotionEvent.obtain(downTime, time, action, x, y, 0)
        ev.source = InputDevice.SOURCE_TOUCHSCREEN
        return ev
    }

    private fun send(view: NoteCanvasView, vararg events: MotionEvent) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            for (e in events) {
                view.dispatchTouchEvent(e)
                e.recycle()
            }
        }
    }

    private fun createTextView(pdf: ByteArray, file: File, loaded: com.zumi.notes.pdf.LoadedNote): NoteCanvasView {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        PdfStore.init(ctx)
        lateinit var view: NoteCanvasView
        inst.runOnMainSync {
            view = NoteCanvasView(ctx)
            view.measure(
                View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1400, View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, 1000, 1400)
            view.load(Uri.fromFile(file), loaded, pdf)
        }
        return view
    }

    private fun dragSelect(view: NoteCanvasView, from: Pt, to: Pt, startTime: Long) {
        val scale = view.scaleForTest()
        val scrollY = view.scrollYForTest()
        fun sx(p: Pt) = p.x * scale
        fun sy(p: Pt) = p.y * scale + scrollY
        val x0 = sx(from)
        val y0 = sy(from)
        val x1 = sx(to)
        val y1 = sy(to)
        val midX = (x0 + x1) / 2f
        val midY = (y0 + y1) / 2f
        send(
            view,
            event(MotionEvent.ACTION_DOWN, x0, y0, startTime, startTime),
            event(MotionEvent.ACTION_MOVE, midX, midY, startTime, startTime + 16),
            event(MotionEvent.ACTION_MOVE, x1, y1, startTime, startTime + 32),
            event(MotionEvent.ACTION_UP, x1, y1, startTime, startTime + 48),
        )
    }

    private fun charCenter(c: com.zumi.notes.model.PdfTextChar): Pt =
        Pt((c.left + c.right) / 2f, (c.top + c.bottom) / 2f)

    @Test
    fun extractsTextAndAppliesTextMarkupRoundTrip() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val pdf = makeTextPdf()
        val loaded = PdfStore.loadFromBytes(pdf)
        assertTrue("expected extracted text lines, got ${loaded.textLines.size}", loaded.textLines.size >= 2)
        val line0 = loaded.textLines[0]
        val line1 = loaded.textLines[1]
        val expectedBaseline = PdfStore.A4_HEIGHT - 700f
        assertEquals("first line baseline", expectedBaseline, line0.baseline, 2.5f)
        assertTrue("text should have glyph height, h=${line0.height}", line0.height > 5f)
        assertEquals("first glyph x", 72f, line0.chars.first().left, 3f)
        assertTrue(
            "line text should contain Hello world: ${line0.chars.joinToString("") { it.text }}",
            line0.chars.joinToString("") { it.text }.contains("Hello") &&
                line0.chars.joinToString("") { it.text }.contains("world"),
        )
        assertTrue(line1.baseline > line0.baseline + 10f)

        val file = File(ctx.cacheDir, "text-markup-${System.nanoTime()}.pdf")
        file.writeBytes(pdf)
        try {
            val view = createTextView(pdf, file, loaded)
            view.setTool(Tool.TEXT, 0x1F2430, 2.4f)

            // Underline the first line.
            dragSelect(view, charCenter(line0.chars.first()), charCenter(line0.chars.last()), SystemClock.uptimeMillis())
            assertEquals(line0.chars.size, view.textSelectionCountForTest())
            assertTrue(view.applyTextMarkup(AnnotationType.UNDERLINE, 0x2563EB, 1.9f))
            assertEquals(1, view.annotationCountForTest())
            val underline = view.annotationsForTest().single()
            assertEquals(AnnotationType.UNDERLINE, underline.type)
            assertEquals(0x2563EB, underline.color)
            assertEquals(1.9f, underline.width, 0.001f)
            assertTrue(underline.quadHeight > 0f)
            val up = underline.paths.single()
            assertEquals(2, up.size)
            assertEquals(line0.baseline + line0.height * 0.10f, up[0].y, 0.5f)
            assertTrue(up[0].x <= line0.chars.first().left + 0.1f)
            assertTrue(up[1].x >= line0.chars.last().right - 0.1f)
            assertEquals(0, view.textSelectionCountForTest())

            // Highlight the second line.
            val t1 = SystemClock.uptimeMillis() + 100
            dragSelect(view, charCenter(line1.chars.first()), charCenter(line1.chars.last()), t1)
            assertTrue(view.applyTextMarkup(AnnotationType.HIGHLIGHT, 0xF7D64A, 15f))
            val highlight = view.annotationsForTest().last()
            assertEquals(AnnotationType.HIGHLIGHT, highlight.type)
            assertEquals(0xF7D64A, highlight.color)
            assertEquals(line1.height, highlight.width, 0.01f)

            // Strikeout spanning two lines creates one annotation per line.
            val t2 = t1 + 100
            dragSelect(view, charCenter(line0.chars.first()), charCenter(line1.chars.last()), t2)
            assertTrue(view.applyTextMarkup(AnnotationType.STRIKEOUT, 0xDC2626, 1.9f))
            val after = view.annotationsForTest()
            assertEquals(4, after.size)
            assertEquals(2, after.count { it.type == AnnotationType.STRIKEOUT })

            // Squiggly underline on the first line.
            val t3 = t2 + 100
            dragSelect(view, charCenter(line0.chars.first()), charCenter(line0.chars.last()), t3)
            assertTrue(view.applyTextMarkup(AnnotationType.SQUIGGLY, 0x0E9F6E, 1.9f))
            assertEquals(5, view.annotationCountForTest())

            // Save and reload: standard PDF annotations + text layer survive.
            val latch = CountDownLatch(1)
            val ok = AtomicBoolean(false)
            view.saveThen { success ->
                ok.set(success)
                latch.countDown()
            }
            assertTrue(latch.await(10, TimeUnit.SECONDS))
            assertTrue(ok.get())
            val reloaded = PdfStore.loadFromBytes(file.readBytes())
            assertTrue("text layer should survive save", reloaded.textLines.isNotEmpty())
            val types = reloaded.annotations.map { it.type }.toSet()
            assertTrue("expected Underline after reload, got ${reloaded.annotations.map { it.type }}", AnnotationType.UNDERLINE in types)
            assertTrue("expected Highlight after reload", AnnotationType.HIGHLIGHT in types)
            assertTrue("expected StrikeOut after reload", AnnotationType.STRIKEOUT in types)
            assertTrue("expected Squiggly after reload", AnnotationType.SQUIGGLY in types)
        } finally {
            file.delete()
        }
    }
}
