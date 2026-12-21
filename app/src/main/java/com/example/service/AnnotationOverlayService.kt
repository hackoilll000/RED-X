package com.example.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import com.example.CaptureStudioApp
import com.example.core.annotation.AnnotationCanvasView
import com.example.core.annotation.AnnotationEngine
import com.example.core.annotation.AnnotationInteractionMode
import com.example.core.annotation.AnnotationPanelState
import com.example.core.annotation.BrushStyle
import com.example.core.annotation.DrawingTool
import com.example.core.annotation.ToolGroup
import com.example.core.annotation.ToolPreset
import com.example.core.reliability.RecordingController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Live screen drawing & annotation overlay service powered by the bottom-anchored
 * minimalist AnnotationStudioDock.
 *
 * - Full-screen AnnotationCanvasView switches cleanly between Draw/Pointer capture and
 *   FLAG_NOT_TOUCHABLE Interaction pass-through while keeping strokes visible.
 * - Bottom-anchored dock adapts to gesture/3-button navigation bars, display cutouts,
 *   portrait/landscape orientations, narrow phones, and tablets (capped 640dp width).
 */
class AnnotationOverlayService : Service(), AnnotationDockListener {

    private var wm: WindowManager? = null
    private val engine = AnnotationEngine(maxHistory = 150)
    private var canvasView: AnnotationCanvasView? = null
    private var canvasParams: WindowManager.LayoutParams? = null
    private var dock: AnnotationStudioDock? = null
    private var dockParams: WindowManager.LayoutParams? = null
    private var textInputOverlay: LinearLayout? = null

    private var panelState = AnnotationPanelState.EXPANDED
    private var activeGroup = ToolGroup.DRAW
    private var activeTool = DrawingTool.PEN
    private var mode = AnnotationInteractionMode.DRAWING
    private var style = BrushStyle()
    private var eraserRadiusPx = 38f
    private var pendingClearConfirm = false
    private var layerLocked = false
    private var annotationsVisible = true
    private val recentColors = mutableListOf<Int>()
    private val favoriteColors = mutableListOf<Int>()
    private val presets = AnnotationEngine.DEFAULT_PRESETS.toMutableList()
    private var lastViewportW = 0
    private var lastViewportH = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Grant 'Display over other apps' to use Annotation Studio.", Toast.LENGTH_SHORT).show()
            stopSelf()
            return
        }
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val (sw, sh, _) = readScreenAndInsets()
        lastViewportW = sw
        lastViewportH = sh

        val canvasOk = buildCanvasLayer()
        val dockOk = buildDockLayer()
        if (!canvasOk || !dockOk) {
            (application as? CaptureStudioApp)?.diagnosticsLogger?.log(
                errorCode = "DRAW-OVERLAY-001",
                severity = "WARNING",
                subsystem = "OVERLAY",
                userMessage = "Could not attach Annotation Studio overlay window.",
            )
            Toast.makeText(this, "Unable to open Annotation Studio.", Toast.LENGTH_SHORT).show()
            cleanupViews()
            stopSelf()
            return
        }
        _isRunning.value = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_SHOW && canvasView != null && dock != null) {
            panelState = AnnotationPanelState.EXPANDED
            mode = AnnotationInteractionMode.DRAWING
            syncCanvas()
            renderDock()
        }
        return START_NOT_STICKY
    }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun buildCanvasLayer(): Boolean {
        val windowManager = wm ?: return false
        val canvas = AnnotationCanvasView(
            context = this,
            engine = engine,
            onHistoryChanged = { renderDock() },
            onRequestTextInput = { x, y -> showTextInputOverlay(x, y) },
        )
        canvasView = canvas
        syncCanvas()

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
        }
        canvasParams = params
        return runCatching {
            windowManager.addView(canvas, params)
            true
        }.getOrDefault(false)
    }

    private fun buildDockLayer(): Boolean {
        val windowManager = wm ?: return false
        val studioDock = AnnotationStudioDock(
            context = this,
            listener = this,
            touchSlop = ViewConfiguration.get(this).scaledTouchSlop,
        )
        dock = studioDock

        val (screenW, _, insets) = readScreenAndInsets()
        val params = WindowManager.LayoutParams(
            computeDockWidth(screenW, insets.first, insets.second),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = 0
            y = 0
        }
        dockParams = params
        renderDock()
        return runCatching {
            windowManager.addView(studioDock.root, params)
            true
        }.getOrDefault(false)
    }

    private fun computeDockWidth(screenW: Int, leftInset: Int, rightInset: Int): Int {
        val maxDpWidth = dp(640f)
        val usable = (screenW - leftInset - rightInset).coerceAtLeast(dp(280f))
        return if (usable > maxDpWidth) maxDpWidth else WindowManager.LayoutParams.MATCH_PARENT
    }

    private fun readScreenAndInsets(): Triple<Int, Int, Triple<Int, Int, Int>> {
        val windowManager = wm ?: return Triple(1080, 1920, Triple(0, 0, dp(24f)))
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val wi = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            Triple(metrics.bounds.width(), metrics.bounds.height(), Triple(wi.left, wi.right, wi.bottom))
        } else {
            val dm = resources.displayMetrics
            Triple(dm.widthPixels, dm.heightPixels, Triple(0, 0, dp(24f)))
        }
    }

    private fun syncCanvas() {
        val windowManager = wm ?: return
        val canvas = canvasView ?: return
        val params = canvasParams ?: return
        canvas.interactionMode = mode
        canvas.currentTool = activeTool
        canvas.currentStyle = style
        canvas.eraserRadiusPx = eraserRadiusPx
        canvas.annotationsVisible = annotationsVisible
        canvas.layerLocked = layerLocked

        val passThrough = mode == AnnotationInteractionMode.INTERACTION || layerLocked
        val desiredFlags = if (passThrough) {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }
        if (params.flags != desiredFlags) {
            params.flags = desiredFlags
            runCatching { windowManager.updateViewLayout(canvas, params) }
        }
    }

    private fun renderDock() {
        val studioDock = dock ?: return
        val (_, _, insets) = readScreenAndInsets()
        studioDock.render(
            AnnotationDockSnapshot(
                panelState = panelState,
                activeGroup = activeGroup,
                activeTool = activeTool,
                mode = mode,
                style = style,
                eraserRadiusPx = eraserRadiusPx,
                canUndo = engine.canUndo,
                canRedo = engine.canRedo,
                canRestoreCleared = engine.canRestoreCleared,
                pendingClearConfirm = pendingClearConfirm,
                layerLocked = layerLocked,
                annotationsVisible = annotationsVisible,
                recentColors = recentColors.toList(),
                favoriteColors = favoriteColors.toList(),
                presets = presets.toList(),
                bottomInsetPx = insets.third,
                sideInsetPx = maxOf(insets.first, insets.second) / 2,
            ),
        )
    }

    override fun onChangePanelState(next: AnnotationPanelState) {
        panelState = next
        pendingClearConfirm = false
        renderDock()
    }

    override fun onSelectGroup(group: ToolGroup) {
        activeGroup = group
        renderDock()
    }

    override fun onSelectTool(tool: DrawingTool) {
        activeTool = tool
        activeGroup = tool.group
        pendingClearConfirm = false
        mode = if (tool == DrawingTool.LASER || tool == DrawingTool.POINTER) {
            AnnotationInteractionMode.POINTER
        } else {
            AnnotationInteractionMode.DRAWING
        }
        syncCanvas()
        renderDock()
    }

    override fun onSelectMode(mode: AnnotationInteractionMode) {
        this.mode = mode
        pendingClearConfirm = false
        syncCanvas()
        renderDock()
    }

    override fun onSelectColor(color: Int) {
        style = style.copy(color = color)
        recentColors.remove(color)
        recentColors.add(0, color)
        if (recentColors.size > 6) recentColors.removeAt(recentColors.lastIndex)
        syncCanvas()
        renderDock()
    }

    override fun onToggleFavoriteColor(color: Int) {
        if (!favoriteColors.remove(color)) {
            favoriteColors.add(0, color)
            if (favoriteColors.size > 8) favoriteColors.removeAt(favoriteColors.lastIndex)
        }
        renderDock()
    }

    override fun onUpdateStyle(transform: (BrushStyle) -> BrushStyle) {
        style = transform(style)
        syncCanvas()
        renderDock()
    }

    override fun onUpdateEraserRadius(radiusPx: Float) {
        eraserRadiusPx = radiusPx
        syncCanvas()
        renderDock()
    }

    override fun onUndo() {
        if (engine.undo()) canvasView?.invalidate()
        renderDock()
    }

    override fun onRedo() {
        if (engine.redo()) canvasView?.invalidate()
        renderDock()
    }

    override fun onToggleLock() {
        layerLocked = !layerLocked
        syncCanvas()
        renderDock()
    }

    override fun onToggleVisibility() {
        annotationsVisible = !annotationsVisible
        syncCanvas()
        renderDock()
    }

    override fun onClearTap() {
        if (pendingClearConfirm) {
            engine.clearAll()
            pendingClearConfirm = false
            canvasView?.invalidate()
        } else {
            pendingClearConfirm = true
        }
        renderDock()
    }

    override fun onRestoreCleared() {
        if (engine.restoreLastCleared()) {
            canvasView?.invalidate()
            Toast.makeText(this, "Annotations restored", Toast.LENGTH_SHORT).show()
        }
        renderDock()
    }

    override fun onTakeScreenshot() {
        if (RecordingController.isActiveState((application as CaptureStudioApp).telemetry.value.state)) {
            // Temporarily hide dock during screenshot so it doesn't clutter the capture
            val studioDock = dock?.root
            studioDock?.visibility = android.view.View.INVISIBLE
            RecordingController.dispatchScreenshot(this)
            studioDock?.postDelayed({ studioDock.visibility = android.view.View.VISIBLE }, 380L)
        } else {
            Toast.makeText(this, "Start recording to capture screenshots.", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onApplyPreset(preset: ToolPreset) {
        activeTool = preset.tool
        activeGroup = preset.tool.group
        style = preset.style
        mode = if (preset.tool.isFocusTool) AnnotationInteractionMode.POINTER else AnnotationInteractionMode.DRAWING
        panelState = AnnotationPanelState.EXPANDED
        syncCanvas()
        renderDock()
    }

    override fun onSaveCurrentPreset() {
        val name = "${activeTool.label} ${presets.size + 1}"
        presets.add(ToolPreset(name, activeTool, style))
        if (presets.size > 10) presets.removeAt(0)
        Toast.makeText(this, "Saved preset '$name'", Toast.LENGTH_SHORT).show()
        renderDock()
    }

    override fun onClose() {
        stopSelf()
    }

    private fun showTextInputOverlay(x: Float, y: Float) {
        val windowManager = wm ?: return
        dismissTextInput()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            background = GradientDrawable().apply {
                setColor(0xF20D0F12.toInt())
                cornerRadius = dp(14f).toFloat()
                setStroke(dp(1f), 0xFF6FE0D3.toInt())
            }
        }
        val input = EditText(this).apply {
            hint = "Annotation text"
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF94A3B8.toInt())
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(dp(190f), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val ok = Button(this).apply {
            text = "Add"
            setOnClickListener {
                canvasView?.addTextAnnotation(input.text.toString(), x, y)
                dismissTextInput()
            }
        }
        val cancel = Button(this).apply {
            text = "×"
            setOnClickListener { dismissTextInput() }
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
        ).apply {
            gravity = Gravity.CENTER
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
        }
        textInputOverlay = box
        runCatching {
            windowManager.addView(box, params)
            input.requestFocus()
            input.post {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    private fun dismissTextInput() {
        val windowManager = wm ?: return
        textInputOverlay?.let { view ->
            runCatching {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.hideSoftInputFromWindow(view.windowToken, 0)
            }
            runCatching { windowManager.removeView(view) }
        }
        textInputOverlay = null
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val (sw, sh, insets) = readScreenAndInsets()
        if (lastViewportW > 0 && lastViewportH > 0) {
            engine.rescaleForViewport(lastViewportW, lastViewportH, sw, sh)
        }
        lastViewportW = sw
        lastViewportH = sh
        dockParams?.let { lp ->
            lp.width = computeDockWidth(sw, insets.first, insets.second)
            dock?.root?.let { view -> runCatching { wm?.updateViewLayout(view, lp) } }
        }
        renderDock()
        canvasView?.invalidate()
    }

    private fun dp(value: Float): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value,
        resources.displayMetrics,
    ).toInt()

    private fun cleanupViews() {
        dismissTextInput()
        dock?.root?.let { runCatching { wm?.removeView(it) } }
        canvasView?.let { runCatching { wm?.removeView(it) } }
        dock = null
        canvasView = null
    }

    override fun onDestroy() {
        _isRunning.value = false
        cleanupViews()
        super.onDestroy()
    }

    companion object {
        const val ACTION_SHOW = "com.example.action.ANNOTATION_SHOW"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun toggle(context: Context): Boolean {
            if (!Settings.canDrawOverlays(context)) {
                Toast.makeText(
                    context,
                    "Grant 'Display over other apps' permission to draw.",
                    Toast.LENGTH_SHORT,
                ).show()
                return false
            }
            return if (_isRunning.value) {
                stop(context)
                false
            } else {
                val intent = Intent(context, AnnotationOverlayService::class.java).setAction(ACTION_SHOW)
                runCatching {
                    context.startService(intent)
                    true
                }.onFailure {
                    Toast.makeText(context, "Could not start Annotation Studio.", Toast.LENGTH_SHORT).show()
                }.getOrDefault(false)
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, AnnotationOverlayService::class.java)) }
        }
    }
}
