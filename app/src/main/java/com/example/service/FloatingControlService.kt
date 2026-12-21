package com.example.service

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.CaptureStudioApp
import com.example.MainActivity
import com.example.core.data.StudioSettings
import com.example.core.model.FloatingLayoutMode
import com.example.core.model.FloatingThemeStyle
import com.example.core.model.LiveTelemetry
import com.example.core.model.RecordingState
import com.example.core.model.StudioFormatters
import com.example.core.reliability.RecordingController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Minimal, zero-lag, adaptive floating recording bubble & smart expandable panel.
 *
 * Optimizations:
 * - Only rebuilds the WindowManager view when an overlay visual setting actually changes.
 * - Caches icon & circle drawables so telemetry ticks allocate zero Drawables/Paints.
 * - Observes AnnotationOverlayService.isRunning and FacecamOverlayService.isRunning directly
 *   so Draw & Facecam button states never drift out of sync.
 * - Respects Settings -> Facecam toggle (`facecamEnabled`).
 * - Collapses automatically when opening live Draw tools so the canvas is unobstructed.
 */
class FloatingControlService : Service() {

    private data class OverlayConfigKey(
        val theme: String,
        val layout: String,
        val scale: Float,
        val opacity: Float,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val posPrefs by lazy { getSharedPreferences(PREFS_POS, Context.MODE_PRIVATE) }

    private var windowManager: WindowManager? = null
    private var rootView: LinearLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var snapAnimator: ValueAnimator? = null

    private var currentSettings = StudioSettings()
    private var lastConfigKey: OverlayConfigKey? = null
    private var latestTelemetry = LiveTelemetry()
    private var expanded = false
    private var moreExpanded = false
    private var touchSlop = 12
    private var lastTapMs = 0L
    private var currentX = -1
    private var currentY = -1

    // Bound views updated without rebuilding WindowManager window
    private var bubbleDot: View? = null
    private var bubbleDotBg: GradientDrawable? = null
    private var bubbleMiniTimer: TextView? = null
    private var primaryRow: LinearLayout? = null
    private var moreRow: LinearLayout? = null
    private var statusStrip: TextView? = null
    private var pauseBtn: ImageView? = null
    private var micBtn: ImageView? = null
    private var shotBtn: ImageView? = null
    private var drawBtn: ImageView? = null
    private var facecamBtn: ImageView? = null
    private var stopBtn: ImageView? = null
    private var moreBtn: ImageView? = null
    private var openAppBtn: ImageView? = null
    private var closeBtn: ImageView? = null

    // Cached drawables to eliminate GC churn on telemetry ticks
    private var stopBg: GradientDrawable? = null
    private var savingBg: GradientDrawable? = null
    private var activeAccentBg: GradientDrawable? = null
    private var idleBtnBg: GradientDrawable? = null
    private var pauseDrawable: FloatingIconDrawable? = null
    private var playDrawable: FloatingIconDrawable? = null
    private var micDrawable: FloatingIconDrawable? = null
    private var micOffDrawable: FloatingIconDrawable? = null
    private var stopDrawable: FloatingIconDrawable? = null
    private var recordDrawable: FloatingIconDrawable? = null
    private var savingDrawable: FloatingIconDrawable? = null
    private var brushIdleDrawable: FloatingIconDrawable? = null
    private var brushActiveDrawable: FloatingIconDrawable? = null
    private var facecamIdleDrawable: FloatingIconDrawable? = null
    private var facecamActiveDrawable: FloatingIconDrawable? = null

    // Last rendered values to skip redundant invalidations
    private var lastDrawnState: RecordingState? = null
    private var lastDrawnMicMuted: Boolean? = null
    private var lastDrawnTimer: String? = null
    private var lastDrawnStrip: String? = null
    private var lastDrawActive: Boolean? = null
    private var lastFacecamActive: Boolean? = null

    private val autoDimRunnable = Runnable {
        if (currentSettings.floatingAutoDim &&
            !expanded &&
            RecordingController.isActiveState(latestTelemetry.state)
        ) {
            rootView?.animate()?.alpha(0.45f)?.setDuration(260L)?.start()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        currentX = posPrefs.getInt(KEY_POS_X, -1)
        currentY = posPrefs.getInt(KEY_POS_Y, -1)
        _isRunning.value = true

        val app = application as CaptureStudioApp
        latestTelemetry = app.telemetry.value

        scope.launch {
            app.settingsRepository.settingsFlow.collect { s ->
                currentSettings = s
                val key = OverlayConfigKey(s.floatingTheme, s.floatingLayout, s.floatingSizeScale, s.floatingOpacity)
                if (rootView == null || key != lastConfigKey) {
                    lastConfigKey = key
                    resetLastDrawnCache()
                    rebuildOverlay(s)
                }
                rootView?.alpha = s.floatingOpacity.coerceIn(0.45f, 1.0f)
                updateVisibilityForState()
                updateTelemetryUi(latestTelemetry)
                syncOverlayToolButtons()
                scheduleAutoDim()
            }
        }
        scope.launch {
            app.telemetry.collect { t ->
                latestTelemetry = t
                updateTelemetryUi(t)
                scheduleAutoDim()
            }
        }
        scope.launch {
            AnnotationOverlayService.isRunning.collect { syncOverlayToolButtons() }
        }
        scope.launch {
            FacecamOverlayService.isRunning.collect { syncOverlayToolButtons() }
        }
    }

    private fun resetLastDrawnCache() {
        lastDrawnState = null
        lastDrawnMicMuted = null
        lastDrawnTimer = null
        lastDrawnStrip = null
        lastDrawActive = null
        lastFacecamActive = null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_TOGGLE_EXPAND -> {
                expanded = !expanded
                if (!expanded) moreExpanded = false
                updateVisibilityForState()
            }
            ACTION_RESET_POSITION -> {
                posPrefs.edit().clear().apply()
                currentX = dp(10f)
                currentY = dp(140f)
                layoutParams?.let {
                    it.x = currentX
                    it.y = currentY
                }
                clampPositionToScreen()
            }
        }
        return START_NOT_STICKY
    }

    private fun scheduleAutoDim() {
        mainHandler.removeCallbacks(autoDimRunnable)
        val targetAlpha = currentSettings.floatingOpacity.coerceIn(0.45f, 1.0f)
        val view = rootView ?: return
        if (view.alpha != targetAlpha) {
            view.animate().alpha(targetAlpha).setDuration(140L).start()
        }
        if (currentSettings.floatingAutoDim &&
            !expanded &&
            RecordingController.isActiveState(latestTelemetry.state)
        ) {
            mainHandler.postDelayed(autoDimRunnable, 3500L)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun rebuildOverlay(settings: StudioSettings) {
        val wm = windowManager ?: return
        val theme = FloatingThemeStyle.fromId(settings.floatingTheme)
        val layoutMode = FloatingLayoutMode.fromId(settings.floatingLayout)
        val isVertical = layoutMode == FloatingLayoutMode.VERTICAL
        val scale = settings.floatingSizeScale.coerceIn(0.8f, 1.25f)

        val fgColor = theme.fgArgb.toInt()
        val accentColor = theme.accentArgb.toInt()
        val btnBgColor = theme.buttonBgArgb.toInt()

        // Cache reusable drawables for this theme
        bubbleDotBg = makeCircleBg(COLOR_CRIMSON, Color.TRANSPARENT)
        stopBg = makeCircleBg(COLOR_CRIMSON, Color.TRANSPARENT)
        savingBg = makeCircleBg(COLOR_AMBER, Color.TRANSPARENT)
        activeAccentBg = makeCircleBg(accentColor, Color.TRANSPARENT)
        idleBtnBg = makeCircleBg(btnBgColor, Color.TRANSPARENT)
        pauseDrawable = FloatingIconDrawable(FloatingIconType.PAUSE, fgColor)
        playDrawable = FloatingIconDrawable(FloatingIconType.PLAY, fgColor)
        micDrawable = FloatingIconDrawable(FloatingIconType.MIC, fgColor)
        micOffDrawable = FloatingIconDrawable(FloatingIconType.MIC_OFF, COLOR_AMBER)
        stopDrawable = FloatingIconDrawable(FloatingIconType.STOP, Color.WHITE)
        recordDrawable = FloatingIconDrawable(FloatingIconType.RECORD, Color.WHITE)
        savingDrawable = FloatingIconDrawable(FloatingIconType.SAVING, Color.WHITE)
        brushIdleDrawable = FloatingIconDrawable(FloatingIconType.BRUSH, fgColor)
        brushActiveDrawable = FloatingIconDrawable(FloatingIconType.BRUSH, 0xFF08090B.toInt())
        facecamIdleDrawable = FloatingIconDrawable(FloatingIconType.FACECAM, fgColor)
        facecamActiveDrawable = FloatingIconDrawable(FloatingIconType.FACECAM, 0xFF08090B.toInt())

        val root = LinearLayout(this).apply {
            orientation = if (isVertical) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            alpha = settings.floatingOpacity.coerceIn(0.45f, 1.0f)
        }

        val mainShell = LinearLayout(this).apply {
            orientation = if (isVertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(theme.bgArgb.toInt())
                cornerRadius = dp(24f * scale).toFloat()
                setStroke(dp(1f), theme.borderArgb.toInt())
            }
            val p = dp(3f * scale)
            setPadding(p, p, p, p)
        }

        val bubbleSize = dp(40f * scale)
        val bubble = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(bubbleSize, bubbleSize)
            contentDescription = "Red T-Rex Recorder floating bubble. Tap to expand, double tap to pause or resume, drag to move."
        }
        val dot = View(this).apply {
            val d = dp(10f * scale)
            layoutParams = FrameLayout.LayoutParams(d, d, Gravity.CENTER)
            background = bubbleDotBg
        }
        bubbleDot = dot

        val miniTimer = TextView(this).apply {
            text = ""
            setTextColor(fgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f * scale)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            )
            visibility = View.GONE
        }
        bubbleMiniTimer = miniTimer
        bubble.addView(dot)
        bubble.addView(miniTimer)

        val pRow = LinearLayout(this).apply {
            orientation = if (isVertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = if (expanded) View.VISIBLE else View.GONE
        }
        primaryRow = pRow

        val btnDp = 36f * scale
        val gapDp = 4f * scale

        val stop = makeIconBtn(
            iconDrawable = stopDrawable!!,
            bg = stopBg!!,
            sizeDp = btnDp,
            gapDp = gapDp,
            vertical = isVertical,
            contentDesc = "Stop recording",
        ) { btn ->
            btn.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            val st = latestTelemetry.state
            when {
                st == RecordingState.FINALIZING -> Unit
                RecordingController.isActiveState(st) || RecordingController.isServiceActive() -> {
                    btn.background = savingBg
                    btn.setImageDrawable(savingDrawable)
                    if (!RecordingController.dispatchStop(this)) stopSelf()
                }
                else -> openMainApp(startScreenSetup = true)
            }
        }
        stopBtn = stop

        val pause = makeIconBtn(
            iconDrawable = pauseDrawable!!,
            bg = makeCircleBg(btnBgColor, Color.TRANSPARENT),
            sizeDp = btnDp,
            gapDp = gapDp,
            vertical = isVertical,
            contentDesc = "Pause or resume recording",
        ) {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            val act = if (latestTelemetry.state == RecordingState.PAUSED) {
                ScreenRecordService.ACTION_RESUME
            } else {
                ScreenRecordService.ACTION_PAUSE
            }
            if (RecordingController.isActiveState(latestTelemetry.state)) {
                ScreenRecordService.dispatchAction(this, act)
            }
        }
        pauseBtn = pause

        val shot = makeIconBtn(
            iconDrawable = FloatingIconDrawable(FloatingIconType.CAMERA, accentColor),
            bg = makeCircleBg(btnBgColor, Color.TRANSPARENT),
            sizeDp = btnDp,
            gapDp = gapDp,
            vertical = isVertical,
            contentDesc = "Take screenshot",
        ) {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            if (RecordingController.isActiveState(latestTelemetry.state)) {
                RecordingController.dispatchScreenshot(this)
            }
        }
        shotBtn = shot

        val draw = makeIconBtn(
            iconDrawable = brushIdleDrawable!!,
            bg = makeCircleBg(btnBgColor, Color.TRANSPARENT),
            sizeDp = btnDp,
            gapDp = gapDp,
            vertical = isVertical,
            contentDesc = "Toggle drawing tools",
        ) { btn ->
            btn.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            val started = AnnotationOverlayService.toggle(this)
            if (started) {
                // Auto-collapse bubble panel so the live drawing canvas & toolbar are unobstructed
                expanded = false
                moreExpanded = false
                updateVisibilityForState()
                rootView?.post { clampPositionToScreen() }
            }
            syncOverlayToolButtons()
        }
        drawBtn = draw

        val mic = makeIconBtn(
            iconDrawable = micDrawable!!,
            bg = makeCircleBg(btnBgColor, Color.TRANSPARENT),
            sizeDp = btnDp,
            gapDp = gapDp,
            vertical = isVertical,
            contentDesc = "Mute or unmute microphone",
        ) {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            if (RecordingController.isActiveState(latestTelemetry.state)) {
                RecordingController.dispatchToggleMic(this)
            }
        }
        micBtn = mic

        val more = makeIconBtn(
            iconDrawable = FloatingIconDrawable(FloatingIconType.MORE, fgColor),
            bg = makeCircleBg(withAlpha(fgColor, 0.12f), Color.TRANSPARENT),
            sizeDp = btnDp,
            gapDp = gapDp,
            vertical = isVertical,
            contentDesc = "More overlay controls",
        ) {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            moreExpanded = !moreExpanded
            updateVisibilityForState()
            rootView?.post { clampPositionToScreen() }
        }
        moreBtn = more

        pRow.addView(stop)
        pRow.addView(pause)
        pRow.addView(shot)
        pRow.addView(draw)
        pRow.addView(mic)
        pRow.addView(more)

        mainShell.addView(bubble)
        mainShell.addView(pRow)

        val mRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = if (expanded && moreExpanded) View.VISIBLE else View.GONE
            setPadding(dp(6f * scale), dp(4f * scale), dp(6f * scale), dp(5f * scale))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (isVertical) marginStart = dp(5f) else topMargin = dp(4f)
            }
            background = GradientDrawable().apply {
                setColor(theme.bgArgb.toInt())
                cornerRadius = dp(18f * scale).toFloat()
                setStroke(dp(1f), theme.borderArgb.toInt())
            }
        }
        moreRow = mRow

        val strip = TextView(this).apply {
            text = "Ready"
            setTextColor(fgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f * scale)
            typeface = Typeface.MONOSPACE
            setPadding(dp(4f), 0, dp(4f), dp(4f))
        }
        statusStrip = strip

        val secondaryBtns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val facecam = makeIconBtn(
            iconDrawable = facecamIdleDrawable!!,
            bg = makeCircleBg(btnBgColor, Color.TRANSPARENT),
            sizeDp = 34f * scale,
            gapDp = 4f * scale,
            vertical = false,
            contentDesc = "Toggle facecam overlay",
        ) { btn ->
            btn.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            FacecamOverlayService.toggle(this)
            syncOverlayToolButtons()
        }
        facecamBtn = facecam

        val openApp = makeIconBtn(
            iconDrawable = FloatingIconDrawable(FloatingIconType.OPEN_APP, fgColor),
            bg = makeCircleBg(btnBgColor, Color.TRANSPARENT),
            sizeDp = 34f * scale,
            gapDp = 4f * scale,
            vertical = false,
            contentDesc = "Open Red T-Rex Recorder",
        ) {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            openMainApp()
        }
        openAppBtn = openApp

        val close = makeIconBtn(
            iconDrawable = FloatingIconDrawable(FloatingIconType.CLOSE, COLOR_CRIMSON),
            bg = makeCircleBg(withAlpha(COLOR_CRIMSON, 0.2f), Color.TRANSPARENT),
            sizeDp = 34f * scale,
            gapDp = 4f * scale,
            vertical = false,
            contentDesc = "Hide floating bubble without stopping recording",
        ) {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            stopSelf()
        }
        closeBtn = close

        secondaryBtns.addView(facecam)
        secondaryBtns.addView(openApp)
        secondaryBtns.addView(close)
        mRow.addView(strip)
        mRow.addView(secondaryBtns)

        root.addView(mainShell)
        root.addView(mRow)

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val lp = layoutParams ?: WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (currentX >= 0) currentX else dp(10f)
            y = if (currentY >= 0) currentY else dp(140f)
        }
        layoutParams = lp

        attachBubbleGestures(bubble, root, lp, wm)

        rootView?.let { old -> runCatching { wm.removeView(old) } }
        rootView = root
        val added = runCatching {
            wm.addView(root, lp)
            true
        }.getOrDefault(false)
        if (!added) {
            rootView = null
            stopSelf()
            return
        }

        updateVisibilityForState()
        syncOverlayToolButtons()
        root.post { clampPositionToScreen() }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachBubbleGestures(
        handle: View,
        container: View,
        lp: WindowManager.LayoutParams,
        wm: WindowManager,
    ) {
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        handle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnimator?.cancel()
                    scheduleAutoDim()
                    initX = lp.x
                    initY = lp.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) moved = true
                    if (moved) {
                        val safe = clampCoords(initX + dx, initY + dy, container)
                        if (safe.x != lp.x || safe.y != lp.y) {
                            lp.x = safe.x
                            lp.y = safe.y
                            currentX = lp.x
                            currentY = lp.y
                            runCatching { wm.updateViewLayout(container, lp) }
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        val now = System.currentTimeMillis()
                        if (now - lastTapMs < 260L && RecordingController.isActiveState(latestTelemetry.state)) {
                            lastTapMs = 0L
                            handle.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            val act = if (latestTelemetry.state == RecordingState.PAUSED) {
                                ScreenRecordService.ACTION_RESUME
                            } else {
                                ScreenRecordService.ACTION_PAUSE
                            }
                            ScreenRecordService.dispatchAction(this, act)
                        } else {
                            lastTapMs = now
                            handle.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            expanded = !expanded
                            if (!expanded) moreExpanded = false
                            updateVisibilityForState()
                            container.post { clampPositionToScreen() }
                        }
                    } else if (currentSettings.floatingSnapToEdge) {
                        snapToNearestEdge()
                    } else {
                        savePosition(lp.x, lp.y)
                    }
                    scheduleAutoDim()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (currentSettings.floatingSnapToEdge) snapToNearestEdge()
                    scheduleAutoDim()
                    true
                }
                else -> false
            }
        }
    }

    private fun readSafeBounds(): Triple<Int, Int, FloatingBoundsCalculator.Insets> {
        val wm = windowManager ?: return Triple(1080, 1920, FloatingBoundsCalculator.Insets())
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = wm.currentWindowMetrics
            val wi = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            Triple(
                metrics.bounds.width(),
                metrics.bounds.height(),
                FloatingBoundsCalculator.Insets(wi.left, wi.top, wi.right, wi.bottom),
            )
        } else {
            val dm = resources.displayMetrics
            Triple(
                dm.widthPixels,
                dm.heightPixels,
                FloatingBoundsCalculator.Insets(0, dp(28f), 0, dp(42f)),
            )
        }
    }

    private fun clampCoords(x: Int, y: Int, container: View): FloatingBoundsCalculator.Position {
        val (sw, sh, insets) = readSafeBounds()
        val vw = container.width.coerceAtLeast(dp(44f))
        val vh = container.height.coerceAtLeast(dp(44f))
        return FloatingBoundsCalculator.clamp(x, y, vw, vh, sw, sh, insets, dp(6f))
    }

    private fun clampPositionToScreen() {
        val container = rootView ?: return
        val lp = layoutParams ?: return
        val pos = clampCoords(lp.x, lp.y, container)
        if (pos.x != lp.x || pos.y != lp.y) {
            lp.x = pos.x
            lp.y = pos.y
            currentX = lp.x
            currentY = lp.y
            runCatching { windowManager?.updateViewLayout(container, lp) }
        }
    }

    private fun snapToNearestEdge() {
        val container = rootView ?: return
        val lp = layoutParams ?: return
        val wm = windowManager ?: return
        val (sw, sh, insets) = readSafeBounds()
        val vw = container.width.coerceAtLeast(dp(44f))
        val vh = container.height.coerceAtLeast(dp(44f))
        val targetX = FloatingBoundsCalculator.snapTargetX(lp.x, vw, sw, insets, dp(6f))
        val clampedY = FloatingBoundsCalculator.clamp(targetX, lp.y, vw, vh, sw, sh, insets, dp(6f)).y
        lp.y = clampedY
        currentY = clampedY

        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofInt(lp.x, targetX).apply {
            duration = 160L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val nx = anim.animatedValue as Int
                if (nx != lp.x) {
                    lp.x = nx
                    currentX = nx
                    runCatching { wm.updateViewLayout(container, lp) }
                }
            }
            start()
        }
        savePosition(targetX, clampedY)
    }

    private fun savePosition(x: Int, y: Int) {
        posPrefs.edit().putInt(KEY_POS_X, x).putInt(KEY_POS_Y, y).apply()
    }

    private fun syncOverlayToolButtons() {
        val drawActive = AnnotationOverlayService.isRunning.value
        if (drawActive != lastDrawActive) {
            lastDrawActive = drawActive
            drawBtn?.let { btn ->
                btn.background = if (drawActive) activeAccentBg else idleBtnBg
                btn.setImageDrawable(if (drawActive) brushActiveDrawable else brushIdleDrawable)
            }
        }
        val facecamActive = FacecamOverlayService.isRunning.value
        if (facecamActive != lastFacecamActive) {
            lastFacecamActive = facecamActive
            facecamBtn?.let { btn ->
                btn.background = if (facecamActive) activeAccentBg else idleBtnBg
                btn.setImageDrawable(if (facecamActive) facecamActiveDrawable else facecamIdleDrawable)
            }
        }
    }

    private fun updateVisibilityForState() {
        val s = currentSettings
        val recording = RecordingController.isActiveState(latestTelemetry.state)
        primaryRow?.visibility = if (expanded) View.VISIBLE else View.GONE
        moreRow?.visibility = if (expanded && moreExpanded) View.VISIBLE else View.GONE

        stopBtn?.visibility = View.VISIBLE
        pauseBtn?.visibility = if (s.floatingShowPause && recording) View.VISIBLE else View.GONE
        shotBtn?.visibility = if (s.floatingShowScreenshot && recording) View.VISIBLE else View.GONE
        drawBtn?.visibility = View.VISIBLE
        micBtn?.visibility = if (s.floatingShowMicToggle && recording) View.VISIBLE else View.GONE
        moreBtn?.visibility = View.VISIBLE
        facecamBtn?.visibility = if (s.facecamEnabled) View.VISIBLE else View.GONE
        openAppBtn?.visibility = if (s.floatingShowOpenApp) View.VISIBLE else View.GONE
        closeBtn?.visibility = if (s.floatingShowClose) View.VISIBLE else View.GONE

        val showMiniTimer = !expanded && recording && s.floatingShowTimer
        bubbleMiniTimer?.visibility = if (showMiniTimer) View.VISIBLE else View.GONE
        bubbleDot?.visibility = if (showMiniTimer) View.GONE else View.VISIBLE
    }

    private fun updateTelemetryUi(t: LiveTelemetry) {
        val recording = RecordingController.isActiveState(t.state)
        val finalizing = t.state == RecordingState.FINALIZING

        val timerText = if (t.countdownRemainingSec > 0) {
            "${t.countdownRemainingSec}s"
        } else {
            StudioFormatters.formatDuration(t.elapsedMs)
        }
        if (timerText != lastDrawnTimer) {
            lastDrawnTimer = timerText
            bubbleMiniTimer?.text = timerText
        }

        if (expanded && moreExpanded) {
            val stripText = when {
                finalizing -> "Saving MP4…"
                t.state == RecordingState.ERROR -> "Error — tap app"
                recording -> {
                    val low = t.availableStorageBytes in 1L..(currentSettings.minFreeSpaceMb.toLong() * 1_048_576L * 2)
                    val base = "${timerText} • ${t.observedCaptureFps.toInt()}/${t.configuredFps}fps • ${StudioFormatters.formatBytes(t.totalBytesWritten)}"
                    if (low) "⚠ $base" else base
                }
                else -> "Ready • ${currentSettings.height}p${currentSettings.fps}"
            }
            if (stripText != lastDrawnStrip) {
                lastDrawnStrip = stripText
                statusStrip?.text = stripText
            }
        }

        if (t.state != lastDrawnState) {
            lastDrawnState = t.state
            val theme = FloatingThemeStyle.fromId(currentSettings.floatingTheme)
            bubbleDotBg?.setColor(
                when (t.state) {
                    RecordingState.RECORDING -> COLOR_CRIMSON
                    RecordingState.PAUSED -> COLOR_AMBER
                    RecordingState.FINALIZING -> COLOR_TEAL
                    RecordingState.ERROR -> COLOR_CRIMSON
                    else -> theme.accentArgb.toInt()
                },
            )
            pauseBtn?.setImageDrawable(
                if (t.state == RecordingState.PAUSED) playDrawable else pauseDrawable,
            )
            stopBtn?.let { btn ->
                when {
                    finalizing -> {
                        btn.background = savingBg
                        btn.setImageDrawable(savingDrawable)
                        btn.contentDescription = "Finalizing MP4"
                    }
                    recording -> {
                        btn.background = stopBg
                        btn.setImageDrawable(stopDrawable)
                        btn.contentDescription = "Stop recording"
                    }
                    else -> {
                        btn.background = stopBg
                        btn.setImageDrawable(recordDrawable)
                        btn.contentDescription = "Start screen recording"
                    }
                }
            }
            updateVisibilityForState()
        }

        if (t.micMuted != lastDrawnMicMuted) {
            lastDrawnMicMuted = t.micMuted
            micBtn?.setImageDrawable(if (t.micMuted) micOffDrawable else micDrawable)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun makeIconBtn(
        iconDrawable: FloatingIconDrawable,
        bg: GradientDrawable,
        sizeDp: Float,
        gapDp: Float,
        vertical: Boolean,
        contentDesc: String,
        onClick: (ImageView) -> Unit,
    ): ImageView {
        val px = dp(sizeDp)
        val pad = (px * 0.22f).toInt()
        return ImageView(this).apply {
            setImageDrawable(iconDrawable)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(pad, pad, pad, pad)
            contentDescription = contentDesc
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(px, px).apply {
                if (vertical) topMargin = dp(gapDp) else marginStart = dp(gapDp)
            }
            background = bg
            setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.88f).scaleY(0.88f).setDuration(60L).start()
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(80L).start()
                }
                false
            }
            setOnClickListener { onClick(this) }
        }
    }

    private fun makeCircleBg(fill: Int, stroke: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fill)
        if (stroke != Color.TRANSPARENT) setStroke(dp(1f), stroke)
    }

    private fun openMainApp(startScreenSetup: Boolean = false) {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (startScreenSetup) putExtra(EXTRA_OPEN_SCREEN_SETUP, true)
        }
        runCatching { startActivity(intent) }
    }

    private fun withAlpha(color: Int, factor: Float): Int = Color.argb(
        (Color.alpha(color) * factor.coerceIn(0f, 1f)).toInt(),
        Color.red(color),
        Color.green(color),
        Color.blue(color),
    )

    private fun dp(value: Number): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics,
    ).toInt()

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        mainHandler.postDelayed({ clampPositionToScreen() }, 120L)
    }

    override fun onDestroy() {
        _isRunning.value = false
        snapAnimator?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        scope.cancel()
        rootView?.let { runCatching { windowManager?.removeView(it) } }
        rootView = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_TOGGLE_EXPAND = "com.example.action.FLOATING_TOGGLE_EXPAND"
        const val ACTION_RESET_POSITION = "com.example.action.FLOATING_RESET_POSITION"
        const val EXTRA_OPEN_SCREEN_SETUP = "extra_open_screen_setup"

        private const val PREFS_POS = "floating_overlay_pos"
        private const val KEY_POS_X = "pos_x"
        private const val KEY_POS_Y = "pos_y"

        private const val COLOR_CRIMSON = 0xFFFF3240.toInt()
        private const val COLOR_AMBER = 0xFFEAB308.toInt()
        private const val COLOR_TEAL = 0xFF6FE0D3.toInt()

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun start(context: Context): Boolean {
            if (!Settings.canDrawOverlays(context)) return false
            return runCatching {
                context.startService(Intent(context, FloatingControlService::class.java))
                true
            }.getOrDefault(false)
        }

        fun resetPosition(context: Context) {
            context.getSharedPreferences(PREFS_POS, Context.MODE_PRIVATE).edit().clear().apply()
            if (_isRunning.value) {
                runCatching {
                    context.startService(Intent(context, FloatingControlService::class.java).setAction(ACTION_RESET_POSITION))
                }
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, FloatingControlService::class.java)) }
        }
    }
}
