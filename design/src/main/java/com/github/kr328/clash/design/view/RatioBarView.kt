package com.github.kr328.clash.design.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import com.github.kr328.clash.design.util.resolveThemedColor

/**
 * 仪表盘「流量统计」卡片里的分段条（类似 ColorOS 存储空间条）：
 * 下载（主题色）与上传（中性色）各占已转发流量的比例，两段之间留一道细缝；没有流量时只画底槽。
 */
class RatioBarView @JvmOverloads constructor(
    context: Context,
    attributeSet: AttributeSet? = null,
) : View(context, attributeSet) {
    private var upload = 0L
    private var download = 0L

    private val rect = RectF()
    private val density = resources.displayMetrics.density
    private val neutral = context.resolveThemedColor(androidx.appcompat.R.attr.colorControlNormal)

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ColorUtils.setAlphaComponent(neutral, 0x1F)
    }
    private val downloadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.resolveThemedColor(com.google.android.material.R.attr.colorPrimary)
    }
    private val uploadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ColorUtils.setAlphaComponent(neutral, 0x73)
    }

    fun setValues(uploadBytes: Long, downloadBytes: Long) {
        val up = uploadBytes.coerceAtLeast(0)
        val down = downloadBytes.coerceAtLeast(0)

        if (up == upload && down == download)
            return

        upload = up
        download = down

        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val left = paddingLeft.toFloat()
        val right = (width - paddingRight).toFloat()
        val top = paddingTop.toFloat()
        val bottom = (height - paddingBottom).toFloat()
        val radius = (bottom - top) / 2
        val total = upload + download

        if (right <= left || bottom <= top)
            return

        if (total <= 0L) {
            rect.set(left, top, right, bottom)
            canvas.drawRoundRect(rect, radius, radius, trackPaint)

            return
        }

        val gap = if (upload > 0 && download > 0) 3f * density else 0f
        val split = left + (right - left - gap) * (download.toDouble() / total).toFloat()

        if (download > 0) {
            rect.set(left, top, split, bottom)
            canvas.drawRoundRect(rect, radius, radius, downloadPaint)
        }

        if (upload > 0) {
            rect.set(split + gap, top, right, bottom)
            canvas.drawRoundRect(rect, radius, radius, uploadPaint)
        }
    }
}
