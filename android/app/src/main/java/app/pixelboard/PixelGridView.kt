package app.pixelboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/** Shows the drawing like the LEDs of the panel and reports the pixels under the finger. */
class PixelGridView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var pixels = IntArray(Protocol.PIXELS)
    var onStart: (Int) -> Unit = {}
    var onMove: (from: Int, to: Int) -> Unit = { _, _ -> }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var last = -1
    private var editable = true
    private var animation: Runnable? = null

    /** Turns the view into a preview that repeats [frames] and ignores touches. */
    fun play(frames: List<IntArray>, frameMs: Int) {
        editable = false
        removeCallbacks(animation)
        var next = 0
        animation = object : Runnable {
            override fun run() {
                pixels = frames[next]
                next = (next + 1) % frames.size
                invalidate()
                if (frames.size > 1) postDelayed(this, frameMs.toLong())
            }
        }
        pixels = frames[0]
        invalidate()
        if (isAttachedToWindow) animation?.run()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        removeCallbacks(animation)
        animation?.run()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(animation)
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val width = MeasureSpec.getSize(widthSpec)
        setMeasuredDimension(width, width)
    }

    override fun onDraw(canvas: Canvas) {
        val radius = width * 0.02f
        paint.color = 0xFF000000.toInt()
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, paint)
        val cell = cell()
        val gap = cell * 0.07f
        for (i in pixels.indices) {
            val x = PADDING * width + i % Protocol.SIZE * cell
            val y = PADDING * width + i / Protocol.SIZE * cell
            // dark LEDs stay visible as a faint grid
            paint.color = if (pixels[i] == 0) 0xFF1D2027.toInt() else 0xFF000000.toInt() or pixels[i]
            canvas.drawRoundRect(x + gap, y + gap, x + cell - gap, y + cell - gap, gap * 2, gap * 2, paint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!editable) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                last = indexAt(event.x, event.y)
                onStart(last)
            }
            MotionEvent.ACTION_MOVE -> {
                for (h in 0 until event.historySize) moveTo(event.getHistoricalX(h), event.getHistoricalY(h))
                moveTo(event.x, event.y)
            }
        }
        return true
    }

    private fun moveTo(x: Float, y: Float) {
        val index = indexAt(x, y)
        if (index == last) return
        onMove(last, index)
        last = index
    }

    private fun cell() = width * (1 - 2 * PADDING) / Protocol.SIZE

    private fun indexAt(x: Float, y: Float): Int {
        fun position(v: Float) = ((v - PADDING * width) / cell()).toInt().coerceIn(0, Protocol.SIZE - 1)
        return position(y) * Protocol.SIZE + position(x)
    }

    private companion object {
        const val PADDING = 0.015f
    }
}
