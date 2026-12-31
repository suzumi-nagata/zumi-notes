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
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Renders base PDF pages (without annotations, which the editor draws itself) on a dedicated
 * background thread.
 *
 * Design notes:
 * - The cache lives on the UI thread and is keyed by page + pixel width, so zooming can keep
 *   showing a previously rendered bitmap (scaled) instead of flashing white while the sharper
 *   one is being rendered.
 * - Requests are coalesced to the latest size per page and only pages currently on screen (plus
 *   their neighbours) are kept queued, so fast scrolling and pinching cannot pile up a long
 *   queue of stale PDFium renders.
 */
class PdfPageRenderer(context: Context) : AutoCloseable {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val lock = ReentrantLock()
    private val workAvailable = lock.newCondition()

    private data class OpenRequest(val gen: Long, val data: ByteArray)
    private data class RenderRequest(val gen: Long, val pageIndex: Int, val widthPx: Int, val heightPx: Int)

    // UI-thread-only bitmap cache, bounded by bytes.
    private val cache = object : LruCache<String, Bitmap>(CACHE_BUDGET_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    // Guarded by lock.
    private var docGen: Long = 0L
    private var pendingOpen: OpenRequest? = null
    private val pending = LinkedHashMap<Int, RenderRequest>()
    private val rendering = HashMap<Int, RenderRequest>()
    private var priorityPages: Set<Int> = emptySet()

    @Volatile private var closed = false

    var onBitmapReady: (() -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    private val worker = Thread({ workerLoop() }, "zumi-pdf-render").apply {
        isDaemon = true
        start()
    }

    private fun key(page: Int, widthPx: Int): String = "$page:$widthPx"

    /**
     * Registers the document to render. Set [keepCache] when the new bytes only append pages to
     * the same note, so already rendered pages stay on screen without a white flash.
     */
    fun setDocument(data: ByteArray, keepCache: Boolean = false) {
        if (!keepCache) cache.evictAll()
        lock.withLock {
            if (closed) return
            docGen++
            pendingOpen = OpenRequest(docGen, data)
            pending.clear()
            rendering.clear()
            workAvailable.signalAll()
        }
    }

    /** Keeps queued work limited to the pages that matter right now. */
    fun setPriorityPages(pages: Set<Int>) {
        lock.withLock {
            priorityPages = pages
            if (pending.isNotEmpty()) {
                val it = pending.keys.iterator()
                while (it.hasNext()) {
                    if (it.next() !in pages) it.remove()
                }
            }
        }
    }

    /** Drops queued (not yet started) renders; used while a pinch changes the zoom level. */
    fun clearPending() {
        lock.withLock { pending.clear() }
    }

    /**
     * Returns the exact cached bitmap if present, otherwise a lower-resolution cached bitmap for
     * the same page (so the page never flashes blank) and schedules a render at the wanted size.
     */
    fun request(pageIndex: Int, widthPx: Int, heightPx: Int): Bitmap? {
        if (widthPx <= 0 || heightPx <= 0) return bestCached(pageIndex)
        cache.get(key(pageIndex, widthPx))?.let { return it }
        enqueue(pageIndex, widthPx, heightPx)
        return bestCached(pageIndex)
    }

    /** Returns the best cached bitmap for a page without scheduling anything. */
    fun bestCached(pageIndex: Int): Bitmap? {
        val prefix = "$pageIndex:"
        var bestKey: String? = null
        var bestWidth = -1
        for (k in cache.snapshot().keys) {
            if (!k.startsWith(prefix)) continue
            val w = k.substring(prefix.length).toIntOrNull() ?: continue
            if (w > bestWidth) {
                bestWidth = w
                bestKey = k
            }
        }
        return bestKey?.let { cache.get(it) }
    }

    private fun enqueue(pageIndex: Int, widthPx: Int, heightPx: Int) {
        lock.withLock {
            if (closed) return
            val gen = docGen
            val active = rendering[pageIndex]
            if (active != null && active.gen == gen && active.widthPx == widthPx) return
            val queued = pending[pageIndex]
            if (queued != null && queued.gen == gen && queued.widthPx == widthPx) return
            pending[pageIndex] = RenderRequest(gen, pageIndex, widthPx, heightPx)
            workAvailable.signalAll()
        }
    }

    private fun workerLoop() {
        var core: PdfiumCore? = null
        var doc: PdfDocument? = null
        var openedGen = -1L
        val openedPages = HashSet<Int>()

        fun closeDoc() {
            val d = doc
            val c = core
            if (d != null && c != null) {
                try {
                    c.closeDocument(d)
                } catch (e: Exception) {
                    Log.w(TAG, "closeDocument failed", e)
                }
            }
            doc = null
            openedGen = -1L
            openedPages.clear()
        }

        while (true) {
            var open: OpenRequest? = null
            var req: RenderRequest? = null
            lock.withLock {
                while (!closed && pendingOpen == null && pending.isEmpty()) {
                    try {
                        workAvailable.await()
                    } catch (_: InterruptedException) {
                    }
                }
                if (closed) {
                    // Close below, outside the lock.
                } else if (pendingOpen != null) {
                    open = pendingOpen
                    pendingOpen = null
                } else {
                    var chosen: Map.Entry<Int, RenderRequest>? = null
                    for (e in pending.entries) {
                        if (e.key in priorityPages) {
                            chosen = e
                            break
                        }
                    }
                    if (chosen == null) chosen = pending.entries.first()
                    req = chosen.value
                    pending.remove(chosen.key)
                    rendering[chosen.key] = chosen.value
                }
            }
            if (closed) {
                closeDoc()
                break
            }
            if (open != null) {
                closeDoc()
                try {
                    val c = core ?: PdfiumCore(appContext).also { core = it }
                    doc = c.newDocument(open.data)
                    openedGen = open.gen
                } catch (e: Throwable) {
                    Log.e(TAG, "Could not open PDF for rendering", e)
                    doc = null
                    openedGen = -1L
                    val msg = e.message ?: "Could not render PDF"
                    main.post { onError?.invoke(msg) }
                }
                continue
            }
            val r = req ?: continue
            var outcome: Bitmap? = null
            try {
                val c = core
                val d = doc
                if (c != null && d != null && openedGen == r.gen) {
                    val count = c.getPageCount(d)
                    if (r.pageIndex in 0 until count) {
                        if (openedPages.add(r.pageIndex)) {
                            c.openPage(d, r.pageIndex)
                        }
                        val b = Bitmap.createBitmap(r.widthPx, r.heightPx, Bitmap.Config.ARGB_8888)
                        b.eraseColor(Color.WHITE)
                        c.renderPageBitmap(d, b, r.pageIndex, 0, 0, r.widthPx, r.heightPx, false)
                        outcome = b
                    }
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Render failed for page ${r.pageIndex}", e)
            }
            val bmp = outcome
            main.post {
                var keep = false
                lock.withLock {
                    if (rendering[r.pageIndex] == r) rendering.remove(r.pageIndex)
                    // Don't let a late render for a page that is no longer wanted (e.g. a
                    // prefetched neighbour while zooming) evict a bitmap that is on screen.
                    keep = priorityPages.isEmpty() || r.pageIndex in priorityPages
                }
                if (bmp != null && !closed && keep) {
                    cache.put(key(r.pageIndex, r.widthPx), bmp)
                    onBitmapReady?.invoke()
                }
            }
        }
    }

    override fun close() {
        onBitmapReady = null
        onError = null
        lock.withLock {
            closed = true
            pending.clear()
            pendingOpen = null
            workAvailable.signalAll()
        }
    }

    companion object {
        private const val TAG = "PdfPageRenderer"
        const val CACHE_BUDGET_BYTES = 64 * 1024 * 1024
    }
}
