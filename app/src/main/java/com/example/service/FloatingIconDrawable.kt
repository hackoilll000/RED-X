package com.example.service

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

enum class FloatingIconType {
    STOP,
    PAUSE,
    PLAY,
    CAMERA,
    MIC,
    MIC_OFF,
    OPEN_APP,
    CLOSE,
    GRIP,
    CHEVRON_LEFT,
    CHEVRON_RIGHT,
    RECORD,
    SAVING,
    BRUSH,
    FACECAM,
    MORE,
}

/**
 * Resolution-independent vector-style Canvas icons for the floating overlay toolbar.
 * Avoids font-dependent Unicode glyphs that render inconsistently across OEM Android builds.
 */
class FloatingIconDrawable(
    private val type: FloatingIconType,
    private val color: Int,
) : Drawable() {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        this.color = this@FloatingIconDrawable.color
    }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        this.color = this@FloatingIconDrawable.color
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = b.exactCenterX()
        val cy = b.exactCenterY()
        val s = minOf(w, h)
        strokePaint.strokeWidth = (s * 0.11f).coerceAtLeast(2f)

        when (type) {
            FloatingIconType.STOP -> {
                val half = s * 0.24f
                canvas.drawRoundRect(
                    RectF(cx - half, cy - half, cx + half, cy + half),
                    s * 0.08f,
                    s * 0.08f,
                    fillPaint,
                )
            }
            FloatingIconType.RECORD -> {
                canvas.drawCircle(cx, cy, s * 0.26f, fillPaint)
            }
            FloatingIconType.SAVING -> {
                strokePaint.strokeWidth = (s * 0.12f).coerceAtLeast(2.2f)
                val r = s * 0.26f
                canvas.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), -90f, 250f, false, strokePaint)
            }
            FloatingIconType.PAUSE -> {
                val bw = s * 0.13f
                val bh = s * 0.27f
                val gap = s * 0.09f
                canvas.drawRoundRect(RectF(cx - gap - bw, cy - bh, cx - gap, cy + bh), bw * 0.4f, bw * 0.4f, fillPaint)
                canvas.drawRoundRect(RectF(cx + gap, cy - bh, cx + gap + bw, cy + bh), bw * 0.4f, bw * 0.4f, fillPaint)
            }
            FloatingIconType.PLAY -> {
                val path = Path().apply {
                    moveTo(cx - s * 0.18f, cy - s * 0.26f)
                    lineTo(cx + s * 0.26f, cy)
                    lineTo(cx - s * 0.18f, cy + s * 0.26f)
                    close()
                }
                canvas.drawPath(path, fillPaint)
            }
            FloatingIconType.CAMERA -> {
                val rw = s * 0.30f
                val rh = s * 0.21f
                canvas.drawRoundRect(RectF(cx - rw, cy - rh + s * 0.03f, cx + rw, cy + rh + s * 0.05f), s * 0.08f, s * 0.08f, strokePaint)
                canvas.drawCircle(cx, cy + s * 0.04f, s * 0.11f, strokePaint)
                val bump = RectF(cx - s * 0.12f, cy - rh - s * 0.05f, cx + s * 0.12f, cy - rh + s * 0.04f)
                canvas.drawRoundRect(bump, s * 0.03f, s * 0.03f, strokePaint)
            }
            FloatingIconType.MIC, FloatingIconType.MIC_OFF -> {
                val cw = s * 0.13f
                val ch = s * 0.20f
                canvas.drawRoundRect(RectF(cx - cw, cy - ch - s * 0.04f, cx + cw, cy + s * 0.06f), cw, cw, fillPaint)
                val arcR = s * 0.22f
                canvas.drawArc(RectF(cx - arcR, cy - arcR + s * 0.02f, cx + arcR, cy + arcR + s * 0.02f), 0f, 180f, false, strokePaint)
                canvas.drawLine(cx, cy + arcR + s * 0.02f, cx, cy + s * 0.33f, strokePaint)
                canvas.drawLine(cx - s * 0.12f, cy + s * 0.33f, cx + s * 0.12f, cy + s * 0.33f, strokePaint)
                if (type == FloatingIconType.MIC_OFF) {
                    canvas.drawLine(cx - s * 0.28f, cy - s * 0.26f, cx + s * 0.28f, cy + s * 0.28f, strokePaint)
                }
            }
            FloatingIconType.OPEN_APP -> {
                val r = s * 0.25f
                val box = Path().apply {
                    moveTo(cx - s * 0.02f, cy - r)
                    lineTo(cx - r, cy - r)
                    lineTo(cx - r, cy + r)
                    lineTo(cx + r, cy + r)
                    lineTo(cx + r, cy + s * 0.02f)
                }
                canvas.drawPath(box, strokePaint)
                canvas.drawLine(cx - s * 0.02f, cy + s * 0.02f, cx + r, cy - r, strokePaint)
                canvas.drawLine(cx + s * 0.07f, cy - r, cx + r, cy - r, strokePaint)
                canvas.drawLine(cx + r, cy - r, cx + r, cy - s * 0.07f, strokePaint)
            }
            FloatingIconType.CLOSE -> {
                val r = s * 0.20f
                canvas.drawLine(cx - r, cy - r, cx + r, cy + r, strokePaint)
                canvas.drawLine(cx + r, cy - r, cx - r, cy + r, strokePaint)
            }
            FloatingIconType.GRIP -> {
                val dotR = (s * 0.07f).coerceAtLeast(1.6f)
                val dx = s * 0.14f
                val dy = s * 0.20f
                for (row in -1..1) {
                    canvas.drawCircle(cx - dx, cy + row * dy, dotR, fillPaint)
                    canvas.drawCircle(cx + dx, cy + row * dy, dotR, fillPaint)
                }
            }
            FloatingIconType.CHEVRON_LEFT -> {
                val p = Path().apply {
                    moveTo(cx + s * 0.11f, cy - s * 0.22f)
                    lineTo(cx - s * 0.11f, cy)
                    lineTo(cx + s * 0.11f, cy + s * 0.22f)
                }
                canvas.drawPath(p, strokePaint)
            }
            FloatingIconType.CHEVRON_RIGHT -> {
                val p = Path().apply {
                    moveTo(cx - s * 0.11f, cy - s * 0.22f)
                    lineTo(cx + s * 0.11f, cy)
                    lineTo(cx - s * 0.11f, cy + s * 0.22f)
                }
                canvas.drawPath(p, strokePaint)
            }
            FloatingIconType.BRUSH -> {
                canvas.drawLine(cx - s * 0.24f, cy + s * 0.24f, cx + s * 0.22f, cy - s * 0.22f, strokePaint)
                val tip = Path().apply {
                    moveTo(cx - s * 0.28f, cy + s * 0.28f)
                    lineTo(cx - s * 0.14f, cy + s * 0.22f)
                    lineTo(cx - s * 0.22f, cy + s * 0.14f)
                    close()
                }
                canvas.drawPath(tip, fillPaint)
            }
            FloatingIconType.FACECAM -> {
                val r = s * 0.29f
                canvas.drawCircle(cx, cy, r, strokePaint)
                canvas.drawCircle(cx, cy - s * 0.06f, s * 0.09f, fillPaint)
                canvas.drawArc(
                    RectF(cx - s * 0.17f, cy + s * 0.04f, cx + s * 0.17f, cy + s * 0.28f),
                    180f,
                    180f,
                    false,
                    strokePaint,
                )
            }
            FloatingIconType.MORE -> {
                val r = (s * 0.08f).coerceAtLeast(2f)
                val dx = s * 0.22f
                canvas.drawCircle(cx - dx, cy, r, fillPaint)
                canvas.drawCircle(cx, cy, r, fillPaint)
                canvas.drawCircle(cx + dx, cy, r, fillPaint)
            }
        }
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        strokePaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        strokePaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
