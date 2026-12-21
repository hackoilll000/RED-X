package com.example.core.annotation

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Hardware-accelerated live annotation canvas rendered over any app while recording.
 * Supports freehand smooth brush, highlighter, fine pen, marker, eraser, laser trail,
 * pointer indicator, spotlight cutout, arrows, lines, rectangles, rounded rects,
 * circles, ellipses, numbered step markers, and text callouts.
 */
class AnnotationCanvasView(
    context: Context,
    private val engine: AnnotationEngine,
    private val onHistoryChanged: () -> Unit,
    private val onRequestTextInput: (x: Float, y: Float) -> Unit,
) : View(context) {

    var interactionMode: AnnotationInteractionMode = AnnotationInteractionMode.DRAWING
        set(value) {
            field = value
            if (value == AnnotationInteractionMode.INTERACTION) {
                pointerPos = null
                spotlightPos = null
            }
            invalidate()
        }

    var currentTool: DrawingTool = DrawingTool.PEN
    var currentStyle: BrushStyle = BrushStyle()
    var eraserRadiusPx: Float = 38f

    private var activePathPoints = mutableListOf<PointF>()
    private var shapeStart: PointF? = null
    private var shapeEnd: PointF? = null
    private var laserPoints = mutableListOf<Pair<PointF, Long>>()
    private var pointerPos: PointF? = null
    private var spotlightPos: PointF? = null

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(145, 0, 0, 0)
        style = Paint.Style.FILL
    }
    private val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }
    private val scratchPath = Path()

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    fun addTextAnnotation(text: String, x: Float, y: Float) {
        if (text.isBlank()) return
        engine.addElement(
            AnnotationElement(
                id = engine.allocateId(),
                tool = DrawingTool.TEXT,
                style = currentStyle,
                start = PointF(x, y),
                text = text.trim(),
            ),
        )
        onHistoryChanged()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        // Draw saved elements
        engine.elements.forEach { drawElement(canvas, it) }

        // Draw in-progress freehand stroke
        if (activePathPoints.size >= 2) {
            drawFreehand(canvas, activePathPoints, currentTool, currentStyle)
        }

        // Draw in-progress shape
        val s = shapeStart
        val e = shapeEnd
        if (s != null && e != null) {
            drawElement(
                canvas,
                AnnotationElement(
                    id = 0L,
                    tool = currentTool,
                    style = currentStyle,
                    start = s,
                    end = e,
                ),
            )
        }

        // Draw spotlight cutout mask if active
        spotlightPos?.let { sp ->
            val saveCount = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dimPaint)
            canvas.drawCircle(sp.x, sp.y, (110f + currentStyle.sizePx * 3f), clearPaint)
            canvas.restoreToCount(saveCount)
            strokePaint.color = currentStyle.color
            strokePaint.alpha = 200
            strokePaint.strokeWidth = 5f
            canvas.drawCircle(sp.x, sp.y, (110f + currentStyle.sizePx * 3f), strokePaint)
        }

        // Draw fading laser trail
        val now = System.currentTimeMillis()
        laserPoints.removeAll { now - it.second > 950L }
        if (laserPoints.size >= 2) {
            for (i in 1 until laserPoints.size) {
                val (p1, t1) = laserPoints[i - 1]
                val (p2, _) = laserPoints[i]
                val age = (now - t1).toFloat() / 950f
                val alpha = ((1f - age).coerceIn(0f, 1f) * 255).toInt()
                strokePaint.color = Color.RED
                strokePaint.alpha = alpha
                strokePaint.strokeWidth = (12f * (1f - age * 0.6f)).coerceAtLeast(3f)
                canvas.drawLine(p1.x, p1.y, p2.x, p2.y, strokePaint)
            }
            postInvalidateDelayed(32L)
        }

        // Draw live pointer dot
        pointerPos?.let { pt ->
            fillPaint.color = currentStyle.color
            fillPaint.alpha = 180
            canvas.drawCircle(pt.x, pt.y, 18f, fillPaint)
            strokePaint.color = Color.WHITE
            strokePaint.alpha = 230
            strokePaint.strokeWidth = 4f
            canvas.drawCircle(pt.x, pt.y, 18f, strokePaint)
        }
    }

    private fun drawElement(canvas: Canvas, el: AnnotationElement) {
        when (el.tool) {
            DrawingTool.PEN,
            DrawingTool.SMOOTH_BRUSH,
            DrawingTool.HIGHLIGHTER,
            DrawingTool.FINE_PEN,
            DrawingTool.MARKER,
            -> drawFreehand(canvas, el.points, el.tool, el.style)
            DrawingTool.LINE -> {
                val s = el.start ?: return
                val e = el.end ?: return
                applyStyle(strokePaint, el.style, el.tool)
                canvas.drawLine(s.x, s.y, e.x, e.y, strokePaint)
            }
            DrawingTool.ARROW -> {
                val s = el.start ?: return
                val e = el.end ?: return
                applyStyle(strokePaint, el.style, el.tool)
                canvas.drawLine(s.x, s.y, e.x, e.y, strokePaint)
                drawArrowHead(canvas, s, e, el.style.sizePx * 2.8f + 16f)
            }
            DrawingTool.RECT -> {
                val s = el.start ?: return
                val e = el.end ?: return
                applyStyle(strokePaint, el.style, el.tool)
                canvas.drawRect(minOf(s.x, e.x), minOf(s.y, e.y), maxOf(s.x, e.x), maxOf(s.y, e.y), strokePaint)
            }
            DrawingTool.ROUNDED_RECT -> {
                val s = el.start ?: return
                val e = el.end ?: return
                applyStyle(strokePaint, el.style, el.tool)
                val rect = RectF(minOf(s.x, e.x), minOf(s.y, e.y), maxOf(s.x, e.x), maxOf(s.y, e.y))
                canvas.drawRoundRect(rect, 26f, 26f, strokePaint)
            }
            DrawingTool.CIRCLE -> {
                val s = el.start ?: return
                val e = el.end ?: return
                applyStyle(strokePaint, el.style, el.tool)
                val r = hypot((e.x - s.x).toDouble(), (e.y - s.y).toDouble()).toFloat()
                canvas.drawCircle(s.x, s.y, r, strokePaint)
            }
            DrawingTool.ELLIPSE -> {
                val s = el.start ?: return
                val e = el.end ?: return
                applyStyle(strokePaint, el.style, el.tool)
                canvas.drawOval(RectF(minOf(s.x, e.x), minOf(s.y, e.y), maxOf(s.x, e.x), maxOf(s.y, e.y)), strokePaint)
            }
            DrawingTool.NUMBERED_MARKER -> {
                val s = el.start ?: return
                val r = 24f + el.style.sizePx * 0.8f
                fillPaint.color = el.style.color
                fillPaint.alpha = (el.style.opacity * 255).toInt().coerceIn(80, 255)
                canvas.drawCircle(s.x, s.y, r, fillPaint)
                strokePaint.color = Color.WHITE
                strokePaint.alpha = 230
                strokePaint.strokeWidth = 4f
                canvas.drawCircle(s.x, s.y, r, strokePaint)
                textPaint.color = Color.WHITE
                textPaint.textSize = r * 1.05f
                canvas.drawText(el.stepNumber.toString(), s.x, s.y + textPaint.textSize * 0.35f, textPaint)
            }
            DrawingTool.TEXT -> {
                val s = el.start ?: return
                val label = el.text ?: return
                val textSize = 34f + el.style.sizePx * 1.4f
                textPaint.textSize = textSize
                val tw = textPaint.measureText(label)
                val bgRect = RectF(s.x - tw / 2f - 18f, s.y - textSize - 8f, s.x + tw / 2f + 18f, s.y + 16f)
                fillPaint.color = Color.argb(190, 14, 18, 23)
                canvas.drawRoundRect(bgRect, 14f, 14f, fillPaint)
                strokePaint.color = el.style.color
                strokePaint.alpha = 220
                strokePaint.strokeWidth = 3f
                canvas.drawRoundRect(bgRect, 14f, 14f, strokePaint)
                textPaint.color = Color.WHITE
                canvas.drawText(label, s.x, s.y, textPaint)
            }
            else -> Unit
        }
    }

    private fun drawFreehand(canvas: Canvas, pts: List<PointF>, tool: DrawingTool, style: BrushStyle) {
        if (pts.size < 2) return
        applyStyle(strokePaint, style, tool)
        scratchPath.reset()
        scratchPath.moveTo(pts[0].x, pts[0].y)
        for (i in 1 until pts.size) {
            val prev = pts[i - 1]
            val cur = pts[i]
            val mx = (prev.x + cur.x) / 2f
            val my = (prev.y + cur.y) / 2f
            scratchPath.quadTo(prev.x, prev.y, mx, my)
        }
        scratchPath.lineTo(pts.last().x, pts.last().y)
        canvas.drawPath(scratchPath, strokePaint)
    }

    private fun applyStyle(paint: Paint, style: BrushStyle, tool: DrawingTool) {
        paint.color = style.color
        val (widthMul, alphaMul) = when (tool) {
            DrawingTool.FINE_PEN -> 0.55f to 1.0f
            DrawingTool.MARKER -> 2.0f to 0.85f
            DrawingTool.HIGHLIGHTER -> 3.0f to 0.36f
            DrawingTool.SMOOTH_BRUSH -> 1.35f to 0.92f
            else -> 1.0f to 1.0f
        }
        paint.strokeWidth = (style.sizePx * widthMul).coerceAtLeast(3f)
        paint.alpha = (style.opacity * alphaMul * 255).toInt().coerceIn(25, 255)
    }

    private fun drawArrowHead(canvas: Canvas, start: PointF, end: PointF, size: Float) {
        val angle = atan2((end.y - start.y).toDouble(), (end.x - start.x).toDouble())
        val a1 = angle + Math.toRadians(150.0)
        val a2 = angle - Math.toRadians(150.0)
        canvas.drawLine(
            end.x,
            end.y,
            (end.x + size * cos(a1)).toFloat(),
            (end.y + size * sin(a1)).toFloat(),
            strokePaint,
        )
        canvas.drawLine(
            end.x,
            end.y,
            (end.x + size * cos(a2)).toFloat(),
            (end.y + size * sin(a2)).toFloat(),
            strokePaint,
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (interactionMode == AnnotationInteractionMode.INTERACTION) return false

        val x = event.x
        val y = event.y

        // Pointer/Laser mode never writes permanent strokes
        if (interactionMode == AnnotationInteractionMode.POINTER ||
            currentTool == DrawingTool.LASER ||
            currentTool == DrawingTool.POINTER
        ) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    if (currentTool == DrawingTool.POINTER) {
                        pointerPos = PointF(x, y)
                    } else {
                        laserPoints.add(PointF(x, y) to System.currentTimeMillis())
                    }
                    invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    pointerPos = null
                    invalidate()
                }
            }
            return true
        }

        if (currentTool == DrawingTool.SPOTLIGHT) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    spotlightPos = PointF(x, y)
                    invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    spotlightPos = null
                    invalidate()
                }
            }
            return true
        }

        if (currentTool == DrawingTool.ERASER) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_MOVE) {
                if (engine.removeAtPoint(x, y, eraserRadiusPx)) {
                    onHistoryChanged()
                    invalidate()
                }
            }
            return true
        }

        if (currentTool == DrawingTool.NUMBERED_MARKER) {
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                engine.addElement(
                    AnnotationElement(
                        id = engine.allocateId(),
                        tool = DrawingTool.NUMBERED_MARKER,
                        style = currentStyle,
                        start = PointF(x, y),
                        stepNumber = engine.nextStep(),
                    ),
                )
                onHistoryChanged()
                invalidate()
            }
            return true
        }

        if (currentTool == DrawingTool.TEXT) {
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                onRequestTextInput(x, y)
            }
            return true
        }

        if (currentTool.isShape) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    shapeStart = PointF(x, y)
                    shapeEnd = PointF(x, y)
                }
                MotionEvent.ACTION_MOVE -> {
                    shapeEnd = PointF(x, y)
                    invalidate()
                }
                MotionEvent.ACTION_UP -> {
                    val s = shapeStart
                    val e = shapeEnd
                    if (s != null && e != null && (abs(e.x - s.x) > 4f || abs(e.y - s.y) > 4f)) {
                        engine.addElement(
                            AnnotationElement(
                                id = engine.allocateId(),
                                tool = currentTool,
                                style = currentStyle,
                                start = s,
                                end = e,
                            ),
                        )
                        onHistoryChanged()
                    }
                    shapeStart = null
                    shapeEnd = null
                    invalidate()
                }
                MotionEvent.ACTION_CANCEL -> {
                    shapeStart = null
                    shapeEnd = null
                    invalidate()
                }
            }
            return true
        }

        // Freehand strokes
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePathPoints = mutableListOf(PointF(x, y))
            }
            MotionEvent.ACTION_MOVE -> {
                val last = activePathPoints.lastOrNull()
                if (last == null || hypot((x - last.x).toDouble(), (y - last.y).toDouble()) >= 2.5) {
                    activePathPoints.add(PointF(x, y))
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                if (activePathPoints.size >= 2) {
                    engine.addElement(
                        AnnotationElement(
                            id = engine.allocateId(),
                            tool = currentTool,
                            style = currentStyle,
                            points = activePathPoints.toList(),
                        ),
                    )
                    onHistoryChanged()
                }
                activePathPoints.clear()
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                activePathPoints.clear()
                invalidate()
            }
        }
        return true
    }
}
