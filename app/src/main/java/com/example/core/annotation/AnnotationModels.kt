package com.example.core.annotation

import android.graphics.PointF

enum class AnnotationInteractionMode(val label: String) {
    DRAWING("Draw"),
    INTERACTION("Interact"),
    POINTER("Laser"),
}

enum class DrawingTool(val label: String, val isShape: Boolean = false) {
    PEN("Pen"),
    SMOOTH_BRUSH("Brush"),
    HIGHLIGHTER("Highlighter"),
    FINE_PEN("Fine"),
    MARKER("Marker"),
    ERASER("Eraser"),
    LASER("Laser"),
    POINTER("Pointer"),
    SPOTLIGHT("Spotlight"),
    ARROW("Arrow", isShape = true),
    LINE("Line", isShape = true),
    RECT("Rect", isShape = true),
    ROUNDED_RECT("RoundRect", isShape = true),
    CIRCLE("Circle", isShape = true),
    ELLIPSE("Ellipse", isShape = true),
    NUMBERED_MARKER("Step #", isShape = true),
    TEXT("Text", isShape = true),
}

data class BrushStyle(
    val color: Int = 0xFFFF3B47.toInt(),
    val sizePx: Float = 10f,
    val opacity: Float = 1.0f,
    val smoothing: Float = 0.5f,
)

data class AnnotationElement(
    val id: Long,
    val tool: DrawingTool,
    val style: BrushStyle,
    val points: List<PointF> = emptyList(),
    val start: PointF? = null,
    val end: PointF? = null,
    val text: String? = null,
    val stepNumber: Int = 0,
    val createdAtMs: Long = System.currentTimeMillis(),
)

/**
 * Pure Kotlin undo/redo history engine for live screen annotations.
 * Bounded to prevent unbounded memory growth during long recording sessions.
 */
class AnnotationEngine(private val maxHistory: Int = 120) {
    private val active = mutableListOf<AnnotationElement>()
    private val redoStack = mutableListOf<AnnotationElement>()
    private var nextId = 1L
    private var nextStepNumber = 1

    val elements: List<AnnotationElement> get() = active.toList()
    val canUndo: Boolean get() = active.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun allocateId(): Long = nextId++

    fun nextStep(): Int = nextStepNumber++

    fun addElement(element: AnnotationElement) {
        if (active.size >= maxHistory) {
            active.removeAt(0)
        }
        active.add(element)
        redoStack.clear()
    }

    fun undo(): Boolean {
        if (active.isEmpty()) return false
        val removed = active.removeAt(active.lastIndex)
        redoStack.add(removed)
        return true
    }

    fun redo(): Boolean {
        if (redoStack.isEmpty()) return false
        val restored = redoStack.removeAt(redoStack.lastIndex)
        active.add(restored)
        return true
    }

    fun removeAtPoint(x: Float, y: Float, radiusPx: Float): Boolean {
        val hitIndex = active.indexOfLast { el ->
            when {
                el.points.isNotEmpty() -> el.points.any { pt ->
                    val dx = pt.x - x
                    val dy = pt.y - y
                    dx * dx + dy * dy <= (radiusPx + el.style.sizePx) * (radiusPx + el.style.sizePx)
                }
                el.start != null && el.end != null -> {
                    val minX = minOf(el.start.x, el.end.x) - radiusPx
                    val maxX = maxOf(el.start.x, el.end.x) + radiusPx
                    val minY = minOf(el.start.y, el.end.y) - radiusPx
                    val maxY = maxOf(el.start.y, el.end.y) + radiusPx
                    x in minX..maxX && y in minY..maxY
                }
                el.start != null -> {
                    val dx = el.start.x - x
                    val dy = el.start.y - y
                    dx * dx + dy * dy <= (radiusPx + 36f) * (radiusPx + 36f)
                }
                else -> false
            }
        }
        if (hitIndex >= 0) {
            active.removeAt(hitIndex)
            return true
        }
        return false
    }

    fun clearAll() {
        active.clear()
        redoStack.clear()
        nextStepNumber = 1
    }

    companion object {
        val COLOR_PRESETS: List<Int> = listOf(
            0xFFFF3B47.toInt(), // Tally Crimson
            0xFF2EE6D6.toInt(), // Focus Teal
            0xFFF5A623.toInt(), // Signal Amber
            0xFFFFFFFF.toInt(), // Pure White
            0xFF3B82F6.toInt(), // Studio Blue
            0xFFA855F7.toInt(), // Vivid Purple
            0xFF22C55E.toInt(), // Safe Green
            0xFF0F172A.toInt(), // Matte Ink
        )
    }
}
