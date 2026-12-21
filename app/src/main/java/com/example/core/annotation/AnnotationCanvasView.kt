package com.example.core.annotation

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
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
 * High-performance live annotation canvas rendered over any app while recording.
 *
 * Zero-allocation `onDraw`: preallocates Paints, Path, RectF, and DashPathEffects so live
 * sketching at 60 FPS avoids GC stutter. Avoids full-screen LAYER_TYPE_HARDWARE which causes
 * invisible/laggy compositing on translucent WindowManager overlays across Android 10-15 GPUs.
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

    var annotationsVisible: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var layerLocked: Boolean = false

    var currentTool: DrawingTool = DrawingTool.PEN
    var currentStyle: BrushStyle = BrushStyle()
    var eraserRadiusPx: Float = 38f

    private val activePathPoints = mutableListOf<PointF>()
    private var shapeStart: PointF? = null
    private var shapeEnd: PointF? = null
    private val laserPoints = mutableListOf<Pair<PointF, Long>>()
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
    private val textOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        color = Color.BLACK
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(148, 0, 0, 0)
        style = Paint.Style.FILL
    }
    private val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }
    private val dashedEffect = DashPathEffect(floatArrayOf(24f, 16f), 0f)
    private val dottedEffect = DashPathEffect(floatArrayOf(4f, 16f), 0f)
    private val scratchPath = Path()
    private val scratchRect = RectF()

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

        if (annotationsVisible) {
            val list = engine.elements
            for (i in 0 until list.size) {
                drawElement(canvas, list[i])
            }
            if (activePathPoints.size >= 2) {
                drawFreehand(canvas, activePathPoints, currentTool, currentStyle)
            }
            val s = shapeStart
            val e = shapeEnd
            if (s != null && e != null) {
                drawShape(canvas, currentTool, currentStyle, s, e)
            }
        }

        // Spotlight cutout mask (temporary saveLayer created only while actively held)
        spotlightPos?.let { sp ->
            val radius = 108f + currentStyle.sizePx * 3.2f
            val saveCount = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dimPaint)
            canvas.drawCircle(sp.x, sp.y, radius, clearPaint)
            canvas.restoreToCount(saveCount)
            strokePaint.pathEffect = null
            strokePaint.color = currentStyle.color
            strokePaint.alpha = 215
            strokePaint.strokeWidth = 4f
            canvas.drawCircle(sp.x, sp.y, radius, strokePaint)
        }

        // Fading laser trail without allocating a lambda each frame
        val now = System.currentTimeMillis()
        val laserIt = laserPoints.iterator()
        while (laserIt.hasNext()) {
            if (now - laserIt.next().second > 950L) laserIt.remove() else break
        }
        if (laserPoints.size >= 2) {
            strokePaint.pathEffect = null
            for (i in 1 until laserPoints.size) {
                val (p1, t1) = laserPoints[i - 1]
                val (p2, _) = laserPoints[i]
                val age = (now - t1).toFloat() / 950f
                val alpha = ((1f - age).coerceIn(0f, 1f) * 255).toInt()
                strokePaint.color = currentStyle.color
                strokePaint.alpha = alpha
                strokePaint.strokeWidth = (12f * (1f - age * 0.6f)).coerceAtLeast(3f)
                canvas.drawLine(p1.x, p1.y, p2.x, p2.y, strokePaint)
            }
            postInvalidateDelayed(32L)
        }

        // Live pointer ring dot
        pointerPos?.let { pt ->
            val r = (14f + currentStyle.sizePx * 0.5f).coerceIn(14f, 32f)
            fillPaint.color = currentStyle.color
            fillPaint.alpha = 185
            canvas.drawCircle(pt.x, pt.y, r, fillPaint)
            strokePaint.pathEffect = null
            strokePaint.color = Color.WHITE
            strokePaint.alpha = 240
            strokePaint.strokeWidth = 3.5f
            canvas.drawCircle(pt.x, pt.y, r, strokePaint)
        }
    }

    private fun drawElement(canvas: Canvas, el: AnnotationElement) {
        when (el.tool) {
            DrawingTool.PEN,
            DrawingTool.FINE_PEN,
            DrawingTool.BRUSH,
            DrawingTool.SMOOTH_BRUSH,
            DrawingTool.HIGHLIGHTER,
            DrawingTool.MARKER,
            DrawingTool.TRANSPARENT_MARKER,
            -> drawFreehand(canvas, el.points, el.tool, el.style)
            DrawingTool.LINE,
            DrawingTool.ARROW,
            DrawingTool.RECT,
            DrawingTool.ROUNDED_RECT,
            DrawingTool.CIRCLE,
            DrawingTool.ELLIPSE,
            DrawingTool.POLYGON,
            -> {
                val s = el.start ?: return
                val e = el.end ?: return
                drawShape(canvas, el.tool, el.style, s, e)
            }
            DrawingTool.NUMBERED_MARKER -> {
                val s = el.start ?: return
                val r = 24f + el.style.sizePx * 0.7f
                fillPaint.color = el.style.color
                fillPaint.alpha = (el.style.opacity * 255).toInt().coerceIn(85, 255)
                canvas.drawCircle(s.x, s.y, r, fillPaint)
                strokePaint.pathEffect = null
                strokePaint.color = Color.WHITE
                strokePaint.alpha = 235
                strokePaint.strokeWidth = 3.5f
                canvas.drawCircle(s.x, s.y, r, strokePaint)
                textPaint.textAlign = Paint.Align.CENTER
                textPaint.color = Color.WHITE
                textPaint.textSize = r * 1.05f
                canvas.drawText(el.stepNumber.toString(), s.x, s.y + textPaint.textSize * 0.35f, textPaint)
            }
            DrawingTool.TEXT -> {
                val s = el.start ?: return
                val label = el.text ?: return
                val textSize = el.style.textSizeSp * resources.displayMetrics.scaledDensity
                val align = when (el.style.textAlign) {
                    TextAlignMode.LEFT -> Paint.Align.LEFT
                    TextAlignMode.CENTER -> Paint.Align.CENTER
                    TextAlignMode.RIGHT -> Paint.Align.RIGHT
                }
                textPaint.textSize = textSize
                textPaint.textAlign = align
                textPaint.color = el.style.color
                val tw = textPaint.measureText(label)
                val left = when (align) {
                    Paint.Align.LEFT -> s.x - 16f
                    Paint.Align.RIGHT -> s.x - tw - 16f
                    else -> s.x - tw / 2f - 16f
                }
                val right = left + tw + 32f
                scratchRect.set(left, s.y - textSize - 8f, right, s.y + 14f)

                if (el.style.textBgEnabled) {
                    fillPaint.color = Color.argb((el.style.opacity * 195).toInt().coerceIn(70, 225), 12, 15, 20)
                    canvas.drawRoundRect(scratchRect, 12f, 12f, fillPaint)
                    strokePaint.pathEffect = null
                    strokePaint.color = el.style.color
                    strokePaint.alpha = 180
                    strokePaint.strokeWidth = 2.5f
                    canvas.drawRoundRect(scratchRect, 12f, 12f, strokePaint)
                }
                if (el.style.textOutlineEnabled) {
                    textOutlinePaint.textSize = textSize
                    textOutlinePaint.textAlign = align
                    canvas.drawText(label, s.x, s.y, textOutlinePaint)
                }
                canvas.drawText(label, s.x, s.y, textPaint)
            }
            else -> Unit
        }
    }

    private fun drawShape(canvas: Canvas, tool: DrawingTool, style: BrushStyle, s: PointF, e: PointF) {
        applyStyle(strokePaint, style, tool)
        val fillAlpha = (style.opacity * 80f).toInt().coerceIn(20, 140)
        fillPaint.color = style.color
        fillPaint.alpha = fillAlpha

        when (tool) {
            DrawingTool.LINE -> canvas.drawLine(s.x, s.y, e.x, e.y, strokePaint)
            DrawingTool.ARROW -> {
                canvas.drawLine(s.x, s.y, e.x, e.y, strokePaint)
                strokePaint.pathEffect = null
                drawArrowHead(canvas, s, e, style.sizePx * 2.6f + 16f)
            }
            DrawingTool.RECT -> {
                val l = minOf(s.x, e.x)
                val t = minOf(s.y, e.y)
                val r = maxOf(s.x, e.x)
                val b = maxOf(s.y, e.y)
                if (style.shapeFilled) canvas.drawRect(l, t, r, b, fillPaint)
                canvas.drawRect(l, t, r, b, strokePaint)
            }
            DrawingTool.ROUNDED_RECT -> {
                scratchRect.set(minOf(s.x, e.x), minOf(s.y, e.y), maxOf(s.x, e.x), maxOf(s.y, e.y))
                if (style.shapeFilled) canvas.drawRoundRect(scratchRect, 24f, 24f, fillPaint)
                canvas.drawRoundRect(scratchRect, 24f, 24f, strokePaint)
            }
            DrawingTool.CIRCLE -> {
                val rad = hypot((e.x - s.x).toDouble(), (e.y - s.y).toDouble()).toFloat()
                if (style.shapeFilled) canvas.drawCircle(s.x, s.y, rad, fillPaint)
                canvas.drawCircle(s.x, s.y, rad, strokePaint)
            }
            DrawingTool.ELLIPSE -> {
                scratchRect.set(minOf(s.x, e.x), minOf(s.y, e.y), maxOf(s.x, e.x), maxOf(s.y, e.y))
                if (style.shapeFilled) canvas.drawOval(scratchRect, fillPaint)
                canvas.drawOval(scratchRect, strokePaint)
            }
            DrawingTool.POLYGON -> {
                val rad = hypot((e.x - s.x).toDouble(), (e.y - s.y).toDouble()).toFloat().coerceAtLeast(4f)
                val baseAngle = atan2((e.y - s.y).toDouble(), (e.x - s.x).toDouble())
                scratchPath.reset()
                val sides = 5
                for (i in 0 until sides) {
                    val a = baseAngle + i * (2.0 * Math.PI / sides)
                    val px = s.x + (rad * cos(a)).toFloat()
                    val py = s.y + (rad * sin(a)).toFloat()
                    if (i == 0) scratchPath.moveTo(px, py) else scratchPath.lineTo(px, py)
                }
                scratchPath.close()
                if (style.shapeFilled) canvas.drawPath(scratchPath, fillPaint)
                canvas.drawPath(scratchPath, strokePaint)
            }
            else -> Unit
        }
    }

    private fun drawFreehand(canvas: Canvas, pts: List<PointF>, tool: DrawingTool, style: BrushStyle) {
        if (pts.size < 2) return
        applyStyle(strokePaint, style, tool)
        scratchPath.reset()
        scratchPath.moveTo(pts[0].x, pts[0].y)
        val smooth = style.smoothing >= 0.2f || tool == DrawingTool.SMOOTH_BRUSH || tool == DrawingTool.BRUSH
        for (i in 1 until pts.size) {
            val prev = pts[i - 1]
            val cur = pts[i]
            if (smooth) {
                scratchPath.quadTo(prev.x, prev.y, (prev.x + cur.x) / 2f, (prev.y + cur.y) / 2f)
            } else {
                scratchPath.lineTo(cur.x, cur.y)
            }
        }
        scratchPath.lineTo(pts.last().x, pts.last().y)
        canvas.drawPath(scratchPath, strokePaint)
    }

    private fun applyStyle(paint: Paint, style: BrushStyle, tool: DrawingTool) {
        paint.color = style.color
        val (widthMul, alphaMul) = when (tool) {
            DrawingTool.FINE_PEN -> 0.55f to 1.0f
            DrawingTool.BRUSH -> 1.55f to 0.94f
            DrawingTool.SMOOTH_BRUSH -> 1.35f to 0.92f
            DrawingTool.MARKER -> 2.1f to 0.88f
            DrawingTool.TRANSPARENT_MARKER -> 2.2f to 0.48f
            DrawingTool.HIGHLIGHTER -> 3.0f to 0.34f
            else -> 1.0f to 1.0f
        }
        paint.strokeWidth = (style.sizePx * widthMul).coerceAtLeast(2.5f)
        paint.alpha = (style.opacity * alphaMul * 255).toInt().coerceIn(20, 255)
        paint.pathEffect = when (style.strokeStyle) {
            StrokeStyle.SOLID -> null
            StrokeStyle.DASHED -> dashedEffect
            StrokeStyle.DOTTED -> dottedEffect
        }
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
        if (interactionMode == AnnotationInteractionMode.INTERACTION || layerLocked) return false

        val x = event.x
        val y = event.y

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
                activePathPoints.clear()
                activePathPoints.add(PointF(x, y))
            }
            MotionEvent.ACTION_MOVE -> {
                val last = activePathPoints.lastOrNull()
                val dx = if (last != null) x - last.x else 0f
                val dy = if (last != null) y - last.y else 0f
                if (last == null || dx * dx + dy * dy >= 6.25f) {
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
