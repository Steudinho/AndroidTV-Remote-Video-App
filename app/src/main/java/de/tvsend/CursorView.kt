package de.tvsend

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/** Mauszeiger für die Fernbedienung, falls eine Seite von Hand bedient werden muss. */
class CursorView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val d = resources.displayMetrics.density
    private var px = 0f
    private var py = 0f
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 2 * d }
    private val arrow = Path().apply {
        moveTo(0f, 0f); lineTo(0f, 24 * d); lineTo(6 * d, 18 * d); lineTo(10 * d, 27 * d)
        lineTo(14 * d, 25 * d); lineTo(10 * d, 16.5f * d); lineTo(18 * d, 16.5f * d); close()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { px = w / 2f; py = h / 2f }

    override fun onDraw(canvas: Canvas) {
        canvas.translate(px, py)
        canvas.drawPath(arrow, fill)
        canvas.drawPath(arrow, line)
    }

    /** Bewegt den Zeiger. Am oberen und unteren Rand scrollt stattdessen die Seite. */
    fun move(dx: Int, dy: Int, repeat: Int, page: View) {
        val step = (10 + minOf(repeat, 20) * 2) * d
        px = (px + dx * step).coerceIn(0f, width - 1f)
        val y = py + dy * step
        if (y < 0 || y > height - 1) scroll(page, dy)
        py = y.coerceIn(0f, height - 1f)
        invalidate()
    }

    private fun scroll(page: View, dy: Int) {
        val now = SystemClock.uptimeMillis()
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE })
        val coords = arrayOf(MotionEvent.PointerCoords().apply { x = px; y = py; setAxisValue(MotionEvent.AXIS_VSCROLL, -dy.toFloat()) })
        val e = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1, props, coords, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_MOUSE, 0)
        page.dispatchGenericMotionEvent(e)
        e.recycle()
    }

    fun click(page: View) = tap(page, px, py)

    companion object {
        fun tap(page: View, px: Float, py: Float) {
        val now = SystemClock.uptimeMillis()
        for ((action, time) in listOf(MotionEvent.ACTION_DOWN to now, MotionEvent.ACTION_UP to now + 60)) {
            val e = MotionEvent.obtain(now, time, action, px, py, 0)
            e.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            page.dispatchTouchEvent(e)
            e.recycle()
        }
        }
    }
}
