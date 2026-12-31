package com.github.kr328.clash.design.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import com.github.kr328.clash.design.util.resolveThemedColor

/**
 * 仪表盘「网络速度」卡片里的实时曲线：最近 [CAPACITY] 秒的下载（主题色，带渐变填充）与上传（中性色）速率。
 *
 * 两条线共用一个纵轴，按窗口内的最大值自适应；最低按 [MIN_SCALE] 字节/秒算，空闲时的零星流量不会被放大成大起伏。
 */
class SpeedChartView @JvmOverloads constructor(
    context: Context,
    attributeSet: AttributeSet? = null,
) : View(context, attributeSet) {
    private val upload = LongArray(CAPACITY)
    private val download = LongArray(CAPACITY)
    private var head = 0
    private var size = 0

    private val xs = FloatArray(CAPACITY)
    private val ys = FloatArray(CAPACITY)
    private val linePath = Path()
    private val fillPath = Path()

    private val density = resources.displayMetrics.density
    private val primary = context.resolveThemedColor(com.google.android.material.R.attr.colorPrimary)
    private val neutral = context.resolveThemedColor(androidx.appcompat.R.attr.colorControlNormal)

    private val downloadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = primary
    }
    private val uploadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = ColorUtils.setAlphaComponent(neutral, 0x73)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val baselinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
        color = ColorUtils.setAlphaComponent(neutral, 0x1F)
    }

    /** 追加一秒的采样（字节/秒），最旧的一个被挤出窗口 */
    fun push(uploadBytes: Long, downloadBytes: Long) {
        upload[head] = uploadBytes.coerceAtLeast(0)
        download[head] = downloadBytes.coerceAtLeast(0)

        head = (head + 1) % CAPACITY

        if (size < CAPACITY)
            size += 1

        invalidate()
    }

    fun clear() {
        head = 0
        size = 0

        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)

        fillPaint.shader = LinearGradient(
            0f, paddingTop.toFloat(), 0f, (h - paddingBottom).toFloat(),
            ColorUtils.setAlphaComponent(primary, 0x59),
            ColorUtils.setAlphaComponent(primary, 0x00),
            Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val left = paddingLeft.toFloat()
        val right = (width - paddingRight).toFloat()
        val top = paddingTop + downloadPaint.strokeWidth
        val bottom = height - paddingBottom - baselinePaint.strokeWidth / 2

        canvas.drawLine(left, bottom, right, bottom, baselinePaint)

        if (size < 2 || right <= left || bottom <= top)
            return

        var max = MIN_SCALE
        for (i in 0 until size) {
            val index = indexOf(i)

            max = maxOf(max, upload[index], download[index])
        }

        val step = (right - left) / (CAPACITY - 1)

        project(download, max, right, top, bottom, step)
        buildLine()

        fillPath.set(linePath)
        fillPath.lineTo(xs[size - 1], bottom)
        fillPath.lineTo(xs[0], bottom)
        fillPath.close()

        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(linePath, downloadPaint)

        project(upload, max, right, top, bottom, step)
        buildLine()

        canvas.drawPath(linePath, uploadPaint)
    }

    // i = 0 为窗口内最旧的采样
    private fun indexOf(i: Int): Int {
        return (head - size + i + CAPACITY) % CAPACITY
    }

    // 最新的采样贴着右边缘，往左依次排开
    private fun project(values: LongArray, max: Long, right: Float, top: Float, bottom: Float, step: Float) {
        for (i in 0 until size) {
            xs[i] = right - (size - 1 - i) * step
            ys[i] = bottom - (bottom - top) * (values[indexOf(i)].toFloat() / max)
        }
    }

    // 相邻两点之间用水平切线的三次曲线连接：曲线平滑且不会冲出纵轴范围
    private fun buildLine() {
        linePath.reset()
        linePath.moveTo(xs[0], ys[0])

        for (i in 1 until size) {
            val midX = (xs[i - 1] + xs[i]) / 2

            linePath.cubicTo(midX, ys[i - 1], midX, ys[i], xs[i], ys[i])
        }
    }

    companion object {
        private const val CAPACITY = 30
        private const val MIN_SCALE = 8L * 1024
    }
}
