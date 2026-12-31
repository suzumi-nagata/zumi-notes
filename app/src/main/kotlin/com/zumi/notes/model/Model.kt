package com.zumi.notes.model

import android.graphics.RectF
import java.util.UUID
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** A point in global note space (PDF points, origin at top-left of the whole note). */
data class Pt(val x: Float, val y: Float)

enum class Tool(val label: String) {
    PEN("Pen"),
    HIGHLIGHTER("Highlighter"),
    UNDERLINE("Underline"),
    STRIKEOUT("Strikeout"),
    SQUIGGLY("Squiggly"),
    ERASER("Eraser"),
    SELECT("Select"),
    TEXT("Text"),
}

enum class AnnotationType {
    PEN,
    HIGHLIGHT,
    UNDERLINE,
    STRIKEOUT,
    SQUIGGLY,
}

enum class PaperTemplate(val id: String, val label: String) {
    BLANK("blank", "Blank"),
    LINED("lined", "Lined"),
    DOTTED("dotted", "Dotted"),
    GRID("grid", "Grid"),
    CORNELL_DOTS("cornell_dots", "Cornell Dots");

    companion object {
        fun fromId(id: String?): PaperTemplate = entries.firstOrNull { it.id == id } ?: DOTTED
    }
}

/** Layout constants for the Cornell Dots template, in PDF points relative to a page's top-left. */
object CornellLayout {
    const val DOT_SPACING = 22f
    const val DOT_RADIUS = 0.72f
    const val MARGIN = 22f
    const val HEADER_BOTTOM = 88f
    const val CUE_DIVIDER_X = 176f
    const val SUMMARY_HEIGHT = 144f

    fun summaryDividerY(pageHeight: Float): Float = pageHeight - MARGIN - SUMMARY_HEIGHT
}

enum class NoteMode { ENDLESS, PAGED }

/** Geometry of one page inside the vertically stacked note. All values are in PDF points. */
data class PageInfo(
    val index: Int,
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
}

data class NoteMetrics(
    val mode: NoteMode,
    val pages: List<PageInfo>,
    val contentWidth: Float,
    val contentHeight: Float,
) {
    fun pageBottom(pageIndex: Int): Float = pages.getOrNull(pageIndex)?.bottom ?: 0f

    fun pageAt(y: Float): Int =
        pages.indexOfFirst { y >= it.top && y <= it.bottom }.let { if (it < 0) pages.lastIndex.coerceAtLeast(0) else it }
}

/** One character/glyph box extracted from a PDF page, in global note coordinates. */
data class PdfTextChar(
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

/** A horizontal run of extracted PDF text on one page, in reading order. */
data class PdfTextLine(
    val pageIndex: Int,
    val baseline: Float,
    val height: Float,
    val top: Float,
    val bottom: Float,
    val chars: List<PdfTextChar>,
)

/**
 * One editable object on the note canvas.
 *
 * - PEN: [paths] are ink centerlines; [width] is the stroke width.
 * - HIGHLIGHT: [paths] are highlighter centerlines; [width] is the highlighter thickness (full width).
 * - UNDERLINE / STRIKEOUT / SQUIGGLY: each path is a straight line in global space.
 *   [width] is the line thickness and [quadHeight] is the height of the text-markup
 *   quad that encloses it (used for PDF export and squiggle amplitude).
 *
 * [color] is RGB (0xRRGGBB). [opacity] is 0..1.
 * [sid] is the logical stroke id, shared by segments that were split across page seams.
 */
data class NoteAnnotation(
    val id: Long,
    val sid: String,
    val type: AnnotationType,
    val color: Int,
    val opacity: Float,
    val width: Float,
    val paths: List<List<Pt>>,
    val quadHeight: Float = 0f,
) {
    val isMarkup: Boolean
        get() = type == AnnotationType.UNDERLINE || type == AnnotationType.STRIKEOUT || type == AnnotationType.SQUIGGLY

    fun bounds(): RectF {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var any = false
        for (path in paths) {
            for (p in path) {
                any = true
                if (p.x < minX) minX = p.x
                if (p.y < minY) minY = p.y
                if (p.x > maxX) maxX = p.x
                if (p.y > maxY) maxY = p.y
            }
        }
        if (!any) return RectF()
        val pad = when {
            isMarkup -> width / 2f + quadHeight
            type == AnnotationType.HIGHLIGHT -> width / 2f
            else -> width / 2f
        }
        return RectF(minX - pad, minY - pad, maxX + pad, maxY + pad)
    }

    fun translated(dx: Float, dy: Float): NoteAnnotation {
        if (dx == 0f && dy == 0f) return this
        return copy(paths = paths.map { path -> path.map { Pt(it.x + dx, it.y + dy) } })
    }

    /** Scales geometry and stroke/markup thickness around ([px], [py]) by [factor]. */
    fun scaled(factor: Float, px: Float, py: Float): NoteAnnotation {
        if (abs(factor - 1f) < 1e-6f) return this
        return copy(
            width = max(0.4f, width * factor),
            quadHeight = quadHeight * factor,
            paths = paths.map { path ->
                path.map { Pt(px + (it.x - px) * factor, py + (it.y - py) * factor) }
            },
        )
    }

    /**
     * Non-uniform scale along local axes defined by unit vector ([ux], [uy]) and its
     * perpendicular, around ([ax], [ay]). Stroke width is kept; markup quad height follows
     * the perpendicular (vertical) scale.
     */
    fun scaledAxes(
        sx: Float,
        sy: Float,
        ax: Float,
        ay: Float,
        ux: Float,
        uy: Float,
    ): NoteAnnotation {
        if (abs(sx - 1f) < 1e-6f && abs(sy - 1f) < 1e-6f) return this
        val vx = -uy
        val vy = ux
        return copy(
            quadHeight = max(0f, quadHeight * sy),
            paths = paths.map { path ->
                path.map { p ->
                    val dx = p.x - ax
                    val dy = p.y - ay
                    val lx = dx * ux + dy * uy
                    val ly = dx * vx + dy * vy
                    val nlx = lx * sx
                    val nly = ly * sy
                    Pt(ax + nlx * ux + nly * vx, ay + nlx * uy + nly * vy)
                }
            },
        )
    }

    /** Rotates geometry around ([cx], [cy]) by [angleRad] radians. */
    fun rotated(angleRad: Float, cx: Float, cy: Float): NoteAnnotation {
        if (abs(angleRad) < 1e-6f) return this
        val c = cos(angleRad)
        val s = sin(angleRad)
        return copy(
            paths = paths.map { path ->
                path.map { p ->
                    val dx = p.x - cx
                    val dy = p.y - cy
                    Pt(cx + dx * c - dy * s, cy + dx * s + dy * c)
                }
            },
        )
    }
}

object Geometry {
    const val MARKUP_QUAD_HEIGHT = 16f
    const val HIGHLIGHT_OPACITY = 0.42f
    const val SQUIGGLE_WAVELENGTH = 7f
    const val SQUIGGLE_MAX_AMP = 2.3f

    fun newSid(): String = UUID.randomUUID().toString()

    /** Clips a polyline against an axis-aligned rectangle, returning one or more continuous runs. */
    fun clipPolylineToRect(points: List<Pt>, l: Float, t: Float, r: Float, b: Float): List<List<Pt>> {
        if (points.isEmpty()) return emptyList()
        val out = ArrayList<List<Pt>>()
        var run: ArrayList<Pt>? = null
        if (points.size == 1) {
            val p = points[0]
            if (p.x in l..r && p.y in t..b) return listOf(points)
            return emptyList()
        }
        for (i in 0 until points.size - 1) {
            val a = points[i]
            val c = points[i + 1]
            val clipped = clipSegment(a, c, l, t, r, b)
            if (clipped == null) {
                run?.let { if (it.size >= 2) out.add(it) }
                run = null
                continue
            }
            val (ca, cb) = clipped
            if (hypot(cb.x - ca.x, cb.y - ca.y) < 1e-4f) {
                // A segment that only touches the rectangle at a single point.
                continue
            }
            val current = run
            if (current != null && hypot(current.last().x - ca.x, current.last().y - ca.y) < 0.01f) {
                current.add(cb)
            } else {
                current?.let { if (it.size >= 2) out.add(it) }
                run = arrayListOf(ca, cb)
            }
        }
        run?.let { if (it.size >= 2) out.add(it) }
        return out
    }

    /** Liang-Barsky segment clipping. Returns the clipped segment or null when fully outside. */
    fun clipSegment(a: Pt, b: Pt, l: Float, t: Float, r: Float, bb: Float): Pair<Pt, Pt>? {
        var t0 = 0f
        var t1 = 1f
        val dx = b.x - a.x
        val dy = b.y - a.y
        val p = floatArrayOf(-dx, dx, -dy, dy)
        val q = floatArrayOf(a.x - l, r - a.x, a.y - t, bb - a.y)
        for (i in 0 until 4) {
            if (abs(p[i]) < 1e-9f) {
                if (q[i] < 0f) return null
            } else {
                val u = q[i] / p[i]
                if (p[i] < 0f) {
                    if (u > t1) return null
                    if (u > t0) t0 = u
                } else {
                    if (u < t0) return null
                    if (u < t1) t1 = u
                }
            }
        }
        return Pt(a.x + t0 * dx, a.y + t0 * dy) to Pt(a.x + t1 * dx, a.y + t1 * dy)
    }

    /** Triangle-free point-to-polyline distance. */
    fun distanceToPolyline(p: Pt, path: List<Pt>): Float {
        if (path.isEmpty()) return Float.MAX_VALUE
        if (path.size == 1) return hypot(p.x - path[0].x, p.y - path[0].y)
        var best = Float.MAX_VALUE
        for (i in 0 until path.size - 1) {
            best = min(best, distanceToSegment(p, path[i], path[i + 1]))
        }
        return best
    }

    fun distanceToSegment(p: Pt, a: Pt, b: Pt): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val len2 = dx * dx + dy * dy
        if (len2 < 1e-9f) return hypot(p.x - a.x, p.y - a.y)
        var t = ((p.x - a.x) * dx + (p.y - a.y) * dy) / len2
        t = t.coerceIn(0f, 1f)
        return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
    }

    fun pathLength(path: List<Pt>): Float {
        var len = 0f
        for (i in 1 until path.size) {
            len += hypot(path[i].x - path[i - 1].x, path[i].y - path[i - 1].y)
        }
        return len
    }

    /** Ray-casting point-in-polygon test. The polygon is implicitly closed. */
    fun pointInPolygon(p: Pt, polygon: List<Pt>): Boolean {
        if (polygon.size < 3) return false
        var inside = false
        var j = polygon.size - 1
        for (i in polygon.indices) {
            val pi = polygon[i]
            val pj = polygon[j]
            if ((pi.y > p.y) != (pj.y > p.y)) {
                val xCross = (pj.x - pi.x) * (p.y - pi.y) / (pj.y - pi.y) + pi.x
                if (p.x < xCross) inside = !inside
            }
            j = i
        }
        return inside
    }

    /** True when any point along the annotation's centreline lies inside the lasso polygon. */
    fun annotationInsidePolygon(ann: NoteAnnotation, polygon: List<Pt>): Boolean {
        if (polygon.size < 3) return false
        for (path in ann.paths) {
            if (path.isEmpty()) continue
            if (path.size == 1) {
                if (pointInPolygon(path[0], polygon)) return true
                continue
            }
            for (i in 0 until path.size - 1) {
                val a = path[i]
                val b = path[i + 1]
                val len = hypot(b.x - a.x, b.y - a.y)
                val steps = max(1, kotlin.math.ceil(len / 3f).toInt())
                for (s in 0..steps) {
                    val t = s.toFloat() / steps
                    if (pointInPolygon(Pt(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t), polygon)) return true
                }
            }
        }
        return false
    }

    fun normalizeLeftToRight(start: Pt, end: Pt): Pair<Pt, Pt> =
        if (start.x <= end.x) start to end else end to start

    /**
     * Samples a squiggle along the straight segment start -> end. Offsets are toward the
     * text "up" side (screen-up for horizontal text), starting on the baseline.
     */
    fun squigglePoints(start: Pt, end: Pt, quadHeight: Float, step: Float = 0.8f): List<Pt> {
        val dx = end.x - start.x
        val dy = end.y - start.y
        val len = hypot(dx, dy)
        if (len < 0.01f) return listOf(start)
        val ux = dx / len
        val uy = dy / len
        // Screen coords: y grows downward, so "up" relative to the line is (uy, -ux).
        val nx = uy
        val ny = -ux
        val amp = min(SQUIGGLE_MAX_AMP, max(1.2f, quadHeight * 0.22f))
        val count = max(2, kotlin.math.ceil(len / step).toInt())
        val pts = ArrayList<Pt>(count + 1)
        for (i in 0..count) {
            val s = len * i / count
            val phase = (2.0 * Math.PI * s / SQUIGGLE_WAVELENGTH).toFloat()
            val off = amp * (1f - cos(phase)) / 2f
            pts.add(Pt(start.x + ux * s + nx * off, start.y + uy * s + ny * off))
        }
        return pts
    }

    /**
     * Builds the four corners of a text-markup quad in global screen coordinates.
     * Order matches the PDF QuadPoints convention: upper-left, upper-right, lower-left, lower-right.
     */
    fun markupQuad(start: Pt, end: Pt, type: AnnotationType, quadHeight: Float): List<Pt> {
        val dx = end.x - start.x
        val dy = end.y - start.y
        val len = hypot(dx, dy)
        if (len < 0.001f) return emptyList()
        val ux = dx / len
        val uy = dy / len
        val nx = uy
        val ny = -ux
        val (hTop, hBottom) = when (type) {
            AnnotationType.STRIKEOUT -> quadHeight / 2f to quadHeight / 2f
            else -> quadHeight to 0f
        }
        val ul = Pt(start.x + nx * hTop, start.y + ny * hTop)
        val ur = Pt(end.x + nx * hTop, end.y + ny * hTop)
        val ll = Pt(start.x - nx * hBottom, start.y - ny * hBottom)
        val lr = Pt(end.x - nx * hBottom, end.y - ny * hBottom)
        return listOf(ul, ur, ll, lr)
    }

    /** Builds the QuadPoints-style rectangles of a highlighter stroke in global screen coordinates. */
    fun highlightQuads(path: List<Pt>, width: Float): List<List<Pt>> {
        if (path.isEmpty()) return emptyList()
        val half = width / 2f
        if (path.size == 1) {
            val p = path[0]
            return listOf(
                listOf(Pt(p.x - half, p.y - half), Pt(p.x + half, p.y - half), Pt(p.x - half, p.y + half), Pt(p.x + half, p.y + half))
            )
        }
        val out = ArrayList<List<Pt>>(path.size)
        for (i in 0 until path.size - 1) {
            val a = path[i]
            val b = path[i + 1]
            val dx = b.x - a.x
            val dy = b.y - a.y
            val len = hypot(dx, dy)
            if (len < 0.01f) continue
            val ux = dx / len
            val uy = dy / len
            val nx = uy
            val ny = -ux
            out.add(
                listOf(
                    Pt(a.x + nx * half, a.y + ny * half),
                    Pt(b.x + nx * half, b.y + ny * half),
                    Pt(a.x - nx * half, a.y - ny * half),
                    Pt(b.x - nx * half, b.y - ny * half),
                )
            )
        }
        return out
    }

    /** Distance from a point to an annotation, in global points, used for eraser/selection hits. */
    fun distanceToAnnotation(p: Pt, ann: NoteAnnotation): Float {
        var best = Float.MAX_VALUE
        for (path in ann.paths) {
            best = min(best, distanceToPolyline(p, path))
        }
        return best
    }

    /** Converts a 4-point quad in global screen coordinates into global screen-space centerline/height. */
    fun markupFromQuad(ul: Pt, ur: Pt, ll: Pt, lr: Pt, type: AnnotationType): Pair<List<Pt>, Float> {
        return when (type) {
            AnnotationType.STRIKEOUT -> {
                val a = Pt((ul.x + ll.x) / 2f, (ul.y + ll.y) / 2f)
                val b = Pt((ur.x + lr.x) / 2f, (ur.y + lr.y) / 2f)
                val h = hypot(ul.x - ll.x, ul.y - ll.y)
                (if (a.x <= b.x) listOf(a, b) else listOf(b, a)) to h
            }
            else -> {
                val h = hypot(ul.x - ll.x, ul.y - ll.y)
                (if (ll.x <= lr.x) listOf(ll, lr) else listOf(lr, ll)) to h
            }
        }
    }
}
