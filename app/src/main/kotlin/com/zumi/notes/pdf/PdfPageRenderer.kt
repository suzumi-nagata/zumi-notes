package com.zumi.notes.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.LruCache
import com.shockwave.pdfium.PdfDocument
import com.shockwave.pdfium.PdfiumCore
import java.util.concurrent.Executors

/**
 * Renders base PDF pages (without annotations, which we draw ourselves) on a single
 * background thread and exposes the most recently used bitmaps on the UI thread.
 */
class PdfPageRenderer(context: Context) : AutoCloseable {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "zumi-pdf-render").apply { isDaemon = true }
    }

    @Volatile private var generation: Long = 0L
    private var bytes: ByteArray? = null

    // Main-thread-only state.
    private val cache = object : LruCache<String, Bitmap>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val inFlight = HashSet<String>()

    // Render-thread-only state.
    private var core: PdfiumCore? = null
    private var pdf: PdfDocument? = null
    private var openGen: Long = -1L
    private val openedPages = HashSet<Int>()

    var onBitmapReady: (() -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    fun setDocument(data: ByteArray) {
        bytes = data
        val gen = ++generation
        cache.evictAll()
        inFlight.clear()
        executor.execute {
            closeDoc()
            openDoc(gen, data)
        }
    }

    private fun closeDoc() {
        val d = pdf
        val c = core
        if (d != null && c != null) {
            try {
                c.closeDocument(d)
            } catch (e: Exception) {
                Log.w(TAG, "closeDocument failed", e)
            }
        }
        pdf = null
        openGen = -1L
        openedPages.clear()
    }

    private fun openDoc(gen: Long, data: ByteArray) {
        try {
            if (core == null) core = PdfiumCore(appContext)
            pdf = core!!.newDocument(data)
            openGen = gen
        } catch (e: Throwable) {
            Log.e(TAG, "Could not open PDF for rendering", e)
            pdf = null
            openGen = -1L
            main.post {
                if (generation == gen) onError?.invoke(e.message ?: "Could not render PDF")
            }
        }
    }

    /**
     * Returns the cached bitmap for the requested page/width, or null and schedules a
     * background render when it is not available yet.
     */
    fun request(pageIndex: Int, widthPx: Int, heightPx: Int): Bitmap? {
        val gen = generation
        val key = "$gen:$pageIndex:$widthPx"
        cache.get(key)?.let { return it }
        if (widthPx <= 0 || heightPx <= 0) return null
        if (!inFlight.add(key)) return null
        executor.execute {
            var bmp: Bitmap? = null
            try {
                if (openGen != gen) {
                    val data = bytes
                    if (data != null) {
                        closeDoc()
                        openDoc(gen, data)
                    }
                }
                val d = pdf
                val c = core
                if (d != null && c != null && openGen == gen) {
                    val count = c.getPageCount(d)
                    if (pageIndex in 0 until count) {
                        if (openedPages.add(pageIndex)) {
                            c.openPage(d, pageIndex)
                        }
                        val b = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
                        b.eraseColor(Color.WHITE)
                        c.renderPageBitmap(d, b, pageIndex, 0, 0, widthPx, heightPx, false)
                        bmp = b
                    }
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Render failed for page $pageIndex", e)
            }
            val result = bmp
            main.post {
                inFlight.remove(key)
                if (result != null && generation == gen) {
                    cache.put(key, result)
                    onBitmapReady?.invoke()
                }
            }
        }
        return null
    }

    fun clearCache() {
        cache.evictAll()
    }

    override fun close() {
        onBitmapReady = null
        onError = null
        executor.execute { closeDoc() }
        executor.shutdown()
    }

    companion object {
        private const val TAG = "PdfPageRenderer"
        private const val CACHE_BYTES = 48 * 1024 * 1024
    }
}
