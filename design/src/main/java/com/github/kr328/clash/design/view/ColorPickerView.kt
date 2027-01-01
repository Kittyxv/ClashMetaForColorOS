package com.github.kr328.clash.design.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.min

/**
 * 轻量 HSV 取色器：左侧饱和度/明度方块 + 右侧色相条。
 * 用于设置里的「自定义主题色」，不依赖第三方库。
 */
class ColorPickerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    var onColorChanged: ((Int) -> Unit)? = null

    private val hsv = floatArrayOf(0f, 1f, 1f)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val clipPath = Path()
    private val density = resources.displayMetrics.density

    private val hueBarWidth = 28f * density
    private val gap = 12f * density
    private val corner = 14f * density
    private val indicatorRadius = 8f * density

    private var dragTarget = TARGET_NONE

    fun setColor(color: Int) {
        val converted = FloatArray(3)

        Color.colorToHSV(color, converted)

        hsv[0] = converted[0]
        hsv[1] = converted[1]
        hsv[2] = converted[2]
        invalidate()
    }

    fun getColor(): Int {
        return Color.HSVToColor(0xFF, hsv)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = (220f * density).toInt()

        setMeasuredDimension(width, resolveSize(height, heightMeasureSpec))
    }

    private fun svSize(): Float {
        return min(height.toFloat(), (width - hueBarWidth - gap).coerceAtLeast(1f))
    }

    private fun svLeft(): Float = 0f

    private fun svTop(): Float = (height - svSize()) / 2f

    private fun barLeft(): Float = width - hueBarWidth

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val h = height.toFloat()
        val size = svSize()
        val left = svLeft()
        val top = svTop()

        // ---- 饱和度 / 明度方块 ----
        rect.set(left, top, left + size, top + size)

        clipPath.reset()
        clipPath.addRoundRect(rect, corner, corner, Path.Direction.CW)

        canvas.save()
        canvas.clipPath(clipPath)

        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = Color.HSVToColor(floatArrayOf(hsv[0], 1f, 1f))
        canvas.drawRect(rect, paint)

        paint.shader = LinearGradient(
            rect.left, 0f, rect.right, 0f,
            Color.WHITE, 0x00FFFFFF, Shader.TileMode.CLAMP
        )
        canvas.drawRect(rect, paint)

        paint.shader = LinearGradient(
            0f, rect.top, 0f, rect.bottom,
            0x00000000, Color.BLACK, Shader.TileMode.CLAMP
        )
        canvas.drawRect(rect, paint)
        paint.shader = null

        canvas.restore()

        // 选框指示点
        val cx = rect.left + hsv[1] * rect.width()
        val cy = rect.top + (1f - hsv[2]) * rect.height()

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f * density
        paint.color = Color.BLACK
        canvas.drawCircle(cx, cy, indicatorRadius, paint)
        paint.strokeWidth = 2f * density
        paint.color = Color.WHITE
        canvas.drawCircle(cx, cy, indicatorRadius, paint)

        // ---- 色相条 ----
        val bar = barLeft()
        rect.set(bar, 0f, width.toFloat(), h)

        clipPath.reset()
        clipPath.addRoundRect(rect, corner, corner, Path.Direction.CW)

        canvas.save()
        canvas.clipPath(clipPath)

        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(
                Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN,
                Color.BLUE, Color.MAGENTA, Color.RED
            ),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRect(rect, paint)
        paint.shader = null

        canvas.restore()

        // 色相指示条
        val hy = (hsv[0] / 360f * h).coerceIn(0f, h)
        val half = 3f * density
        rect.set(bar - half, (hy - 8f * density).coerceIn(0f, h - 16f * density), width + half, (hy + 8f * density).coerceIn(16f * density, h))

        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        canvas.drawRoundRect(rect, 4f * density, 4f * density, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f * density
        paint.color = 0x66000000
        canvas.drawRoundRect(rect, 4f * density, 4f * density, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragTarget = if (event.x >= barLeft() - gap / 2f) TARGET_HUE else TARGET_SV
                parent?.requestDisallowInterceptTouchEvent(true)
                updateFromTouch(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                updateFromTouch(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragTarget = TARGET_NONE
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }

        return super.onTouchEvent(event)
    }

    private fun updateFromTouch(x: Float, y: Float) {
        val h = height.toFloat().coerceAtLeast(1f)

        if (dragTarget == TARGET_HUE) {
            hsv[0] = (y / h).coerceIn(0f, 1f) * 360f
        } else {
            val size = svSize()

            hsv[1] = ((x - svLeft()) / size).coerceIn(0f, 1f)
            hsv[2] = 1f - ((y - svTop()) / size).coerceIn(0f, 1f)
        }

        invalidate()
        onColorChanged?.invoke(getColor())
    }

    companion object {
        private const val TARGET_NONE = 0
        private const val TARGET_SV = 1
        private const val TARGET_HUE = 2
    }
}
