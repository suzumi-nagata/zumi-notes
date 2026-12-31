package com.zumi.notes.input

import android.view.MotionEvent

/**
 * Samsung S Pen firmware on One UI 5 / Android 13 and older sends side-button contacts as
 * private action codes 211-214 instead of ACTION_DOWN/MOVE/UP/CANCEL, and does not set a
 * standard stylus button bit. ViewGroup only routes gestures that begin with ACTION_DOWN, so
 * these events die at the window root unless rewritten before dispatch.
 */
object SamsungSpenTouch {
    private const val SPEN_ACTION_DOWN = 211
    private const val SPEN_ACTION_UP = 212
    private const val SPEN_ACTION_MOVE = 213
    private const val SPEN_ACTION_CANCEL = 214

    /** Stylus/barrel button bitmask seen across Android and vendor implementations. */
    const val STYLUS_BUTTON_MASK: Int =
        MotionEvent.BUTTON_STYLUS_PRIMARY or
            MotionEvent.BUTTON_STYLUS_SECONDARY or
            MotionEvent.BUTTON_SECONDARY or
            MotionEvent.BUTTON_TERTIARY

    /**
     * Returns [event] unchanged unless it is a Samsung-style stylus contact action, in which
     * case a rewritten copy with a standard action and BUTTON_STYLUS_PRIMARY is returned.
     * Callers own the returned event only when it is not the same instance as [event].
     */
    fun rewrite(event: MotionEvent): MotionEvent {
        val mapped = when (event.actionMasked) {
            SPEN_ACTION_DOWN -> MotionEvent.ACTION_DOWN
            SPEN_ACTION_UP -> MotionEvent.ACTION_UP
            SPEN_ACTION_MOVE -> MotionEvent.ACTION_MOVE
            SPEN_ACTION_CANCEL -> MotionEvent.ACTION_CANCEL
            else -> return event
        }
        var hasStylus = false
        for (i in 0 until event.pointerCount) {
            val tt = event.getToolType(i)
            if (tt == MotionEvent.TOOL_TYPE_STYLUS || tt == MotionEvent.TOOL_TYPE_ERASER) {
                hasStylus = true
                break
            }
        }
        if (!hasStylus) return event

        val count = event.pointerCount
        val props = Array(count) { MotionEvent.PointerProperties() }
        val coords = Array(count) { MotionEvent.PointerCoords() }
        for (i in 0 until count) {
            event.getPointerProperties(i, props[i])
            event.getPointerCoords(i, coords[i])
        }
        val newAction = mapped or (event.action and MotionEvent.ACTION_POINTER_INDEX_MASK)
        val newButtonState = event.buttonState or MotionEvent.BUTTON_STYLUS_PRIMARY
        val copy = MotionEvent.obtain(
            event.downTime,
            event.eventTime,
            newAction,
            count,
            props,
            coords,
            event.metaState,
            newButtonState,
            event.xPrecision,
            event.yPrecision,
            event.deviceId,
            event.edgeFlags,
            event.source,
            event.flags,
        )
        val histCoords = Array(count) { MotionEvent.PointerCoords() }
        for (h in 0 until event.historySize) {
            for (i in 0 until count) event.getHistoricalPointerCoords(i, h, histCoords[i])
            copy.addBatch(event.getHistoricalEventTime(h), histCoords, count)
        }
        return copy
    }
}
