package com.example.core.annotation

import android.graphics.PointF

enum class AnnotationPanelState {
    COMPACT,
    EXPANDED,
    FULL_SETTINGS,
}

enum class AnnotationInteractionMode(val label: String) {
    DRAWING("Draw"),
    INTERACTION("Interact"),
    POINTER("Pointer"),
}

enum class StrokeStyle(val label: String) {
    SOLID("Solid"),
    DASHED("Dash"),
    DOTTED("Dot"),
}

enum class TextAlignMode(val label: String) {
    LEFT("L"),
    CENTER("C"),
    RIGHT("R"),
}

enum class ToolGroup(val label: String) {
    DRAW("Draw"),
    SHAPES("Shapes"),
    CALLOUT("Text & Mark"),
    FOCUS("Focus"),
}

enum class DrawingTool(
    val label: String,
    val group: ToolGroup,
    val isShape: Boolean = false,
) {
    PEN("Pen", ToolGroup.DRAW),
    FINE_PEN("Fine", ToolGroup.DRAW),
    BRUSH("Brush", ToolGroup.DRAW),
    SMOOTH_BRUSH("Smooth", ToolGroup.DRAW),
    HIGHLIGHTER("Highlight", ToolGroup.DRAW),
    MARKER("Marker", ToolGroup.DRAW),
    TRANSPARENT_MARKER("Transp.", ToolGroup.DRAW),
    ERASER("Eraser", ToolGroup.DRAW),
    ARROW("Arrow", ToolGroup.SHAPES, isShape = true),
    LINE("Line", ToolGroup.SHAPES, isShape = true),
    RECT("Rect", ToolGroup.SHAPES, isShape = true),
    ROUNDED_RECT("RoundRect", ToolGroup.SHAPES, isShape = true),
    CIRCLE("Circle", ToolGroup.SHAPES, isShape = true),
    ELLIPSE("Ellipse", ToolGroup.SHAPES, isShape = true),
    POLYGON("Polygon", ToolGroup.SHAPES, isShape = true),
    TEXT("Text", ToolGroup.CALLOUT, isShape = true),
    NUMBERED_MARKER("Step #", ToolGroup.CALLOUT, isShape = true),
    LASER("Laser", ToolGroup.FOCUS),
    POINTER("Pointer", ToolGroup.FOCUS),
    SPOTLIGHT("Spotlight", ToolGroup.FOCUS);

    val isTextTool: Boolean get() = this == TEXT
    val isFocusTool: Boolean get() = group == ToolGroup.FOCUS
}

data class BrushStyle(
    val color: Int = 0xFFFF3240.toInt(),
    val sizePx: Float = 8f,
    val opacity: Float = 1.0f,
    val smoothing: Float = 0.5f,
    val strokeStyle: StrokeStyle = StrokeStyle.SOLID,
    val shapeFilled: Boolean = false,
    val textSizeSp: Float = 20f,
    val textAlign: TextAlignMode = TextAlignMode.CENTER,
    val textBgEnabled: Boolean = true,
    val textOutlineEnabled: Boolean = false,
)

data class ToolPreset(
    val name: String,
    val tool: DrawingTool,
    val style: BrushStyle,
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
 * Pure Kotlin undo/redo & snapshot recovery engine for live screen annotations.
 * Bounded to prevent memory growth during long recording sessions.
 */
class AnnotationEngine(private val maxHistory: Int = 150) {
    private val active = mutableListOf<AnnotationElement>()
    private val redoStack = mutableListOf<AnnotationElement>()
    private var lastClearedSnapshot: List<AnnotationElement> = emptyList()
    private var lastClearedStepNumber = 1
    private var nextId = 1L
    private var nextStepNumber = 1

    val elements: List<AnnotationElement> get() = active
    val canUndo: Boolean get() = active.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val canRestoreCleared: Boolean get() = lastClearedSnapshot.isNotEmpty()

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
        redoStack.add(active.removeAt(active.lastIndex))
        return true
    }

    fun redo(): Boolean {
        if (redoStack.isEmpty()) return false
        active.add(redoStack.removeAt(redoStack.lastIndex))
        return true
    }

    fun removeAtPoint(x: Float, y: Float, radiusPx: Float): Boolean {
        val hitIndex = active.indexOfLast { el ->
            when {
                el.points.isNotEmpty() -> {
                    val thresholdSq = (radiusPx + el.style.sizePx) * (radiusPx + el.style.sizePx)
                    el.points.any { pt ->
                        val dx = pt.x - x
                        val dy = pt.y - y
                        dx * dx + dy * dy <= thresholdSq
                    }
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
            redoStack.add(active.removeAt(hitIndex))
            return true
        }
        return false
    }

    fun clearAll() {
        if (active.isNotEmpty()) {
            lastClearedSnapshot = active.toList()
            lastClearedStepNumber = nextStepNumber
        }
        active.clear()
        redoStack.clear()
        nextStepNumber = 1
    }

    fun restoreLastCleared(): Boolean {
        if (lastClearedSnapshot.isEmpty()) return false
        active.clear()
        active.addAll(lastClearedSnapshot)
        nextStepNumber = lastClearedStepNumber
        lastClearedSnapshot = emptyList()
        redoStack.clear()
        return true
    }

    /**
     * Scales existing annotations proportionally when the screen rotates between portrait & landscape
     * so strokes remain aligned within the visible display bounds.
     */
    fun rescaleForViewport(oldWidth: Int, oldHeight: Int, newWidth: Int, newHeight: Int) {
        if (oldWidth <= 0 || oldHeight <= 0 || newWidth <= 0 || newHeight <= 0) return
        if (oldWidth == newWidth && oldHeight == newHeight) return
        val sx = newWidth.toFloat() / oldWidth.toFloat()
        val sy = newHeight.toFloat() / oldHeight.toFloat()
        fun mapPt(pt: PointF): PointF = PointF(pt.x * sx, pt.y * sy)
        for (i in 0 until active.size) {
            val el = active[i]
            active[i] = el.copy(
                points = if (el.points.isEmpty()) el.points else el.points.map(::mapPt),
                start = el.start?.let(::mapPt),
                end = el.end?.let(::mapPt),
            )
        }
    }

    companion object {
        val COLOR_PRESETS: List<Int> = listOf(
            0xFFFF3240.toInt(), // Rex Crimson
            0xFF6FE0D3.toInt(), // Focus Teal
            0xFFEAB308.toInt(), // Signal Amber
            0xFFFFFFFF.toInt(), // Pure White
            0xFF3B82F6.toInt(), // Studio Blue
            0xFFA855F7.toInt(), // Vivid Purple
            0xFF22C55E.toInt(), // Safe Green
            0xFF111318.toInt(), // Matte Ink
        )

        val DEFAULT_PRESETS: List<ToolPreset> = listOf(
            ToolPreset("Red Pen", DrawingTool.PEN, BrushStyle(0xFFFF3240.toInt(), 8f, 1.0f)),
            ToolPreset("Fine Note", DrawingTool.FINE_PEN, BrushStyle(0xFFFFFFFF.toInt(), 5f, 1.0f)),
            ToolPreset("Yellow HL", DrawingTool.HIGHLIGHTER, BrushStyle(0xFFEAB308.toInt(), 16f, 0.42f)),
            ToolPreset("Arrow", DrawingTool.ARROW, BrushStyle(0xFF6FE0D3.toInt(), 8f, 1.0f)),
            ToolPreset("Callout", DrawingTool.TEXT, BrushStyle(0xFFFFFFFF.toInt(), 8f, 1.0f, textSizeSp = 22f, textBgEnabled = true)),
        )
    }
}
