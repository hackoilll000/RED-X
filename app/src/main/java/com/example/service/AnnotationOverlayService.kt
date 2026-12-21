package com.example.service

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.example.core.annotation.AnnotationCanvasView
import com.example.core.annotation.AnnotationEngine
import com.example.core.annotation.AnnotationInteractionMode
import com.example.core.annotation.BrushStyle
import com.example.core.annotation.DrawingTool
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

/**
 * Live screen drawing & annotation overlay service.
 * Uses two independent WindowManager layers:
 * 1) Full-screen AnnotationCanvasView (switches cleanly between Drawing/Pointer capture and
 *    FLAG_NOT_TOUCHABLE Interaction pass-through while staying visible for MediaProjection).
 * 2) Draggable compact Drawing Toolbar (mode switch, tools, colors, size, opacity, undo/redo, clear, close).
 *
 * Drawing history stays preserved inside the active session until cleared or stopped.
 */
class AnnotationOverlayService : Service() {

    private var wm: WindowManager? = null
    private val engine = AnnotationEngine(maxHistory = 120)
    private var canvasView: AnnotationCanvasView? = null
    private var canvasParams: WindowManager.LayoutParams? = null
    private var toolbarView: LinearLayout? = null
    private var toolbarParams: WindowManager.LayoutParams? = null
    private var textInputOverlay: LinearLayout? = null

    private var currentMode = AnnotationInteractionMode.DRAWING
    private var currentTool = DrawingTool.PEN
    private var currentColor = AnnotationEngine.COLOR_PRESETS.first()
    private var currentSize = 10f
    private var currentOpacity = 1.0f
    private var pendingClearConfirm = false
    private var expanded = true
    private var touchSlop = 12

    private var undoBtn: TextView? = null
    private var redoBtn: TextView? = null
    private var clearBtn: TextView? = null
    private var toolsRow: LinearLayout? = null
    private var styleRow: LinearLayout? = null
    private var modeLabel: TextView? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        _isRunning.value = true
        buildCanvasLayer()
        buildToolbarLayer()
    }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun buildCanvasLayer() {
        val windowManager = wm ?: return
        val canvas = AnnotationCanvasView(
            context = this,
            engine = engine,
            onHistoryChanged = { refreshHistoryButtons() },
            onRequestTextInput = { x, y -> showTextInputOverlay(x, y) },
        )
        canvas.interactionMode = currentMode
        canvas.currentTool = currentTool
        canvas.currentStyle = BrushStyle(currentColor, currentSize, currentOpacity)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        canvasView = canvas
        canvasParams = params
        runCatching { windowManager.addView(canvas, params) }
    }

    private fun updateCanvasTouchability() {
        val windowManager = wm ?: return
        val canvas = canvasView ?: return
        val params = canvasParams ?: return
        canvas.interactionMode = currentMode
        params.flags = if (currentMode == AnnotationInteractionMode.INTERACTION) {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }
        runCatching { windowManager.updateViewLayout(canvas, params) }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildToolbarLayer() {
        val windowManager = wm ?: return
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = GradientDrawable().apply {
                setColor(0xEE14181E.toInt())
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), 0xFF2D3644.toInt())
            }
        }

        // Top drag + mode bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dragBadge = makeChip("⋮⋮ Draw", 0xFF2EE6D6.toInt(), 0xFF0A0E12.toInt()) {
            expanded = !expanded
            toolsRow?.visibility = if (expanded) View.VISIBLE else View.GONE
            styleRow?.visibility = if (expanded) View.VISIBLE else View.GONE
        }
        modeLabel = dragBadge

        val modeSwitch = makeChip("Interact", 0xFF232B36.toInt(), Color.WHITE) {
            currentMode = when (currentMode) {
                AnnotationInteractionMode.DRAWING -> AnnotationInteractionMode.INTERACTION
                AnnotationInteractionMode.INTERACTION -> AnnotationInteractionMode.POINTER
                AnnotationInteractionMode.POINTER -> AnnotationInteractionMode.DRAWING
            }
            modeLabel?.text = "⋮⋮ ${currentMode.label}"
            updateCanvasTouchability()
        }

        val undo = makeChip("↶", 0xFF232B36.toInt(), Color.WHITE) {
            if (engine.undo()) canvasView?.invalidate()
            refreshHistoryButtons()
        }
        undoBtn = undo

        val redo = makeChip("↷", 0xFF232B36.toInt(), Color.WHITE) {
            if (engine.redo()) canvasView?.invalidate()
            refreshHistoryButtons()
        }
        redoBtn = redo

        val clear = makeChip("Clear", 0xFF341F23.toInt(), 0xFFFF6B74.toInt()) {
            if (pendingClearConfirm) {
                engine.clearAll()
                canvasView?.invalidate()
                pendingClearConfirm = false
                clearBtn?.text = "Clear"
                refreshHistoryButtons()
            } else {
                pendingClearConfirm = true
                clearBtn?.text = "Confirm?"
            }
        }
        clearBtn = clear

        val close = makeChip("×", 0xFFFF3B47.toInt(), Color.WHITE) {
            stopSelf()
        }

        topBar.addView(dragBadge)
        topBar.addView(modeSwitch)
        topBar.addView(undo)
        topBar.addView(redo)
        topBar.addView(clear)
        topBar.addView(close)

        // Tools horizontal scroll
        val toolsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val tRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(5), 0, 0)
        }
        toolsRow = tRow
        DrawingTool.entries.forEach { tool ->
            val chip = makeChip(
                label = tool.label,
                bg = if (tool == currentTool) 0xFF2EE6D6.toInt() else 0xFF232B36.toInt(),
                fg = if (tool == currentTool) 0xFF0A0E12.toInt() else Color.WHITE,
            ) {
                currentTool = tool
                pendingClearConfirm = false
                clearBtn?.text = "Clear"
                currentMode = if (tool == DrawingTool.LASER || tool == DrawingTool.POINTER) {
                    AnnotationInteractionMode.POINTER
                } else {
                    AnnotationInteractionMode.DRAWING
                }
                modeLabel?.text = "⋮⋮ ${currentMode.label}"
                canvasView?.currentTool = tool
                updateCanvasTouchability()
                highlightSelectedTool(tRow, tool.label)
            }
            chip.tag = tool.label
            tRow.addView(chip)
        }
        toolsScroll.addView(tRow)

        // Colors + Brush size row
        val sRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(5), 0, 0)
        }
        styleRow = sRow
        AnnotationEngine.COLOR_PRESETS.forEach { col ->
            val dot = View(this).apply {
                val sz = dp(22)
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = dp(5) }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(col)
                    setStroke(dp(if (col == currentColor) 2.5f else 1f), Color.WHITE)
                }
                setOnClickListener {
                    currentColor = col
                    canvasView?.currentStyle = BrushStyle(currentColor, currentSize, currentOpacity)
                }
            }
            sRow.addView(dot)
        }

        val sizeBar = SeekBar(this).apply {
            max = 36
            progress = currentSize.toInt()
            layoutParams = LinearLayout.LayoutParams(dp(90), LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    currentSize = p.coerceAtLeast(3).toFloat()
                    canvasView?.currentStyle = BrushStyle(currentColor, currentSize, currentOpacity)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        sRow.addView(sizeBar)

        container.addView(topBar)
        container.addView(toolsScroll)
        container.addView(sRow)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = 0
            y = dp(76)
        }

        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        dragBadge.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) moved = true
                    params.x = initX + dx
                    params.y = initY - dy // gravity BOTTOM
                    runCatching { windowManager.updateViewLayout(container, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        expanded = !expanded
                        toolsScroll.visibility = if (expanded) View.VISIBLE else View.GONE
                        sRow.visibility = if (expanded) View.VISIBLE else View.GONE
                    }
                    true
                }
                else -> false
            }
        }

        toolbarView = container
        toolbarParams = params
        runCatching { windowManager.addView(container, params) }
        refreshHistoryButtons()
    }

    private fun showTextInputOverlay(x: Float, y: Float) {
        val windowManager = wm ?: return
        textInputOverlay?.let { runCatching { windowManager.removeView(it) } }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(0xF014181E.toInt())
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), 0xFF2EE6D6.toInt())
            }
        }
        val input = EditText(this).apply {
            hint = "Annotation text"
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF94A3B8.toInt())
            layoutParams = LinearLayout.LayoutParams(dp(190), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val ok = Button(this).apply {
            text = "Add"
            setOnClickListener {
                canvasView?.addTextAnnotation(input.text.toString(), x, y)
                runCatching { windowManager.removeView(box) }
                textInputOverlay = null
            }
        }
        val cancel = Button(this).apply {
            text = "×"
            setOnClickListener {
                runCatching { windowManager.removeView(box) }
                textInputOverlay = null
            }
        }
        box.addView(input)
        box.addView(ok)
        box.addView(cancel)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.CENTER }

        textInputOverlay = box
        runCatching { windowManager.addView(box, params) }
    }

    private fun highlightSelectedTool(row: LinearLayout, activeTag: String) {
        for (i in 0 until row.childCount) {
            val child = row.getChildAt(i) as? TextView ?: continue
            val selected = child.tag == activeTag
            child.background = GradientDrawable().apply {
                setColor(if (selected) 0xFF2EE6D6.toInt() else 0xFF232B36.toInt())
                cornerRadius = dp(12).toFloat()
            }
            child.setTextColor(if (selected) 0xFF0A0E12.toInt() else Color.WHITE)
        }
    }

    private fun refreshHistoryButtons() {
        undoBtn?.alpha = if (engine.canUndo) 1f else 0.4f
        redoBtn?.alpha = if (engine.canRedo) 1f else 0.4f
    }

    private fun makeChip(label: String, bg: Int, fg: Int, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(dp(9), dp(6), dp(9), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(4) }
            background = GradientDrawable().apply {
                setColor(bg)
                cornerRadius = dp(12).toFloat()
            }
            setOnClickListener { onClick() }
        }

    private fun dp(value: Number): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics,
    ).toInt()

    override fun onDestroy() {
        _isRunning.value = false
        textInputOverlay?.let { runCatching { wm?.removeView(it) } }
        toolbarView?.let { runCatching { wm?.removeView(it) } }
        canvasView?.let { runCatching { wm?.removeView(it) } }
        textInputOverlay = null
        toolbarView = null
        canvasView = null
        super.onDestroy()
    }

    companion object {
        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun toggle(context: Context): Boolean {
            if (!Settings.canDrawOverlays(context)) return false
            return if (_isRunning.value) {
                runCatching { context.stopService(Intent(context, AnnotationOverlayService::class.java)) }
                false
            } else {
                runCatching {
                    context.startService(Intent(context, AnnotationOverlayService::class.java))
                    true
                }.getOrDefault(false)
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, AnnotationOverlayService::class.java)) }
        }
    }
}
