package com.digitalboard.app

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.*

class ColorWheelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onColorChanged: ((Int) -> Unit)? = null

    private var hue = 220f
    private var sat = 0.85f
    private var brightness = 0.95f

    private var wheelBitmap: Bitmap? = null
    private var cx = 0f
    private var cy = 0f
    private var radius = 1f

    private val indicatorFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val indicatorStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }
    private val indicatorOuter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#334155")
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }

    fun setBrightness(v: Float) {
        brightness = v.coerceIn(0.05f, 1f)
        onColorChanged?.invoke(getCurrentColor())
        invalidate()
    }

    fun getCurrentColor(): Int = Color.HSVToColor(floatArrayOf(hue, sat, brightness))

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        cx = w * 0.5f
        cy = h * 0.5f
        radius = (min(w, h) * 0.5f - 14f).coerceAtLeast(10f)
        rebuildWheelBitmap(w, h)
    }

    private fun rebuildWheelBitmap(w: Int, h: Int) {
        wheelBitmap?.recycle()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val colors = intArrayOf(
            Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN,
            Color.BLUE, Color.MAGENTA, Color.RED
        )
        val sweep = SweepGradient(cx, cy, colors, null)
        val huePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = sweep }
        c.drawCircle(cx, cy, radius, huePaint)

        val radial = RadialGradient(cx, cy, radius, Color.WHITE, 0x00FFFFFF, Shader.TileMode.CLAMP)
        val satPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = radial }
        c.drawCircle(cx, cy, radius, satPaint)
        wheelBitmap = bmp
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        wheelBitmap?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        val rad = Math.toRadians(hue.toDouble())
        val px = cx + (cos(rad) * sat * radius).toFloat()
        val py = cy + (sin(rad) * sat * radius).toFloat()
        indicatorFill.color = getCurrentColor()
        canvas.drawCircle(px, py, 16f, indicatorFill)
        canvas.drawCircle(px, py, 16f, indicatorStroke)
        canvas.drawCircle(px, py, 19f, indicatorOuter)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val dx = event.x - cx
                val dy = event.y - cy
                val dist = hypot(dx, dy)
                var deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
                if (deg < 0f) deg += 360f
                hue = deg
                sat = (dist / radius).coerceIn(0f, 1f)
                onColorChanged?.invoke(getCurrentColor())
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        wheelBitmap?.recycle()
        wheelBitmap = null
    }
}
