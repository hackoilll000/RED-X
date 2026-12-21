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
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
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
 * Fully customizable, reliable floating overlay toolbar over other apps (SYSTEM_ALERT_WINDOW).
 *
 * Key reliability fixes:
 * - Red STOP button invokes ScreenRecordService.dispatchAction() directly in-process so Android 8-15
 *   background startService() restrictions can never silently drop or block stop requests.
 * - Dedicated drag handle + proper touchSlop separation so tapping Stop/Pause/Mic/Shot never
 *   accidentally collapses the toolbar.
 * - Live DataStore settings observation updates layout, theme, opacity, scale, edge-snap, auto-dim,
 *   and visible buttons immediately without restarting the service.
 */
class FloatingControlService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var windowManager: WindowManager? = null
    private var rootView: LinearLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var snapAnimator: ValueAnimator? = null

    private var currentSettings: StudioSettings = StudioSettings()
    private var latestTelemetry: LiveTelemetry = LiveTelemetry()
    private var expanded = true
    private var touchSlop = 12
    private var currentX = -1
    private var currentY = -1

    // Bound dynamic views updated by live telemetry without rebuilding WindowManager view
    private var dotView: View? = null
    private var timerView: TextView? = null
    private var fpsView: TextView? = null
    private var pauseBtn: ImageView? = null
    private var micBtn: ImageView? = null
    private var shotBtn: ImageView? = null
    private var drawBtn: ImageView? = null
    private var facecamBtn: ImageView? = null
    private var stopBtn: ImageView? = null
    private var openAppBtn: ImageView? = null
    private var closeBtn: ImageView? = null
    private var collapseBtn: ImageView? = null
    private var controlsContainer: LinearLayout? = null
    private val posPrefs by lazy { getSharedPreferences(PREFS_POS, Context.MODE_PRIVATE) }

    private val autoDimRunnable = Runnable {
        if (currentSettings.floatingAutoDim && isRecordingActive(latestTelemetry.state)) {
            rootView?.animate()?.alpha(0.42f)?.setDuration(280L)?.start()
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
                rebuildOverlay(s)
                updateTelemetryUi(latestTelemetry)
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
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_TOGGLE_EXPAND) {
            expanded = !expanded
            updateVisibilityForState()
        } else if (intent?.action == ACTION_RESET_POSITION) {
            currentX = dp(12f)
            currentY = dp(180f)
            savePosition(currentX, currentY)
            layoutParams?.let {
                it.x = currentX
                it.y = currentY
            }
            clampPositionToScreen()
        }
        return START_NOT_STICKY
    }

    private fun isRecordingActive(state: RecordingState): Boolean =
        state == RecordingState.RECORDING ||
            state == RecordingState.PAUSED ||
            state == RecordingState.INITIALIZING

    private fun scheduleAutoDim() {
        mainHandler.removeCallbacks(autoDimRunnable)
        val targetAlpha = currentSettings.floatingOpacity.coerceIn(0.4f, 1.0f)
        rootView?.animate()?.alpha(targetAlpha)?.setDuration(140L)?.start()
        if (currentSettings.floatingAutoDim && isRecordingActive(latestTelemetry.state)) {
            mainHandler.postDelayed(autoDimRunnable, 4000L)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun rebuildOverlay(settings: StudioSettings) {
        val wm = windowManager ?: return
        val theme = FloatingThemeStyle.fromId(settings.floatingTheme)
        val layoutMode = FloatingLayoutMode.fromId(settings.floatingLayout)
        val isVertical = layoutMode == FloatingLayoutMode.VERTICAL
        val isCompact = layoutMode == FloatingLayoutMode.COMPACT
        val scale = settings.floatingSizeScale.coerceIn(0.8f, 1.35f)

        val container = LinearLayout(this).apply {
            orientation = if (isVertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            alpha = settings.floatingOpacity.coerceIn(0.4f, 1.0f)
            val padH = dp((if (isCompact) 7f else 9f) * scale)
            val padV = dp((if (isCompact) 6f else 7f) * scale)
            setPadding(padH, padV, padH, padV)
            background = GradientDrawable().apply {
                setColor(theme.bgArgb.toInt())
                cornerRadius = dp((if (isVertical) 24f else 28f) * scale).toFloat()
                setStroke(dp(1.2f), theme.borderArgb.toInt())
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                elevation = dp(10f).toFloat()
            }
        }

        // Dedicated drag + status header (dragging here NEVER triggers button clicks)
        val header = LinearLayout(this).apply {
            orientation = if (isVertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumWidth = dp(40f * scale)
            minimumHeight = dp(38f * scale)
            setPadding(dp(4f * scale), dp(2f * scale), dp(4f * scale), dp(2f * scale))
            contentDescription = "Drag floating toolbar or tap to expand"
        }

        val grip = ImageView(this).apply {
            val sz = dp((if (isCompact) 14f else 16f) * scale)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                if (isVertical) bottomMargin = dp(4f * scale) else marginEnd = dp(4f * scale)
            }
            setImageDrawable(FloatingIconDrawable(FloatingIconType.GRIP, withAlpha(theme.fgArgb.toInt(), 0.55f)))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        val dot = View(this).apply {
            val sz = dp(10f * scale)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                if (isVertical) bottomMargin = dp(3f * scale) else marginEnd = dp(6f * scale)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(COLOR_CRIMSON)
            }
        }
        dotView = dot

        val timer = TextView(this).apply {
            text = "00:00"
            setTextColor(theme.fgArgb.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, (if (isCompact) 11f else 12.5f) * scale)
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, if (isVertical) 0 else dp(4f * scale), 0)
            visibility = if (settings.floatingShowTimer) View.VISIBLE else View.GONE
        }
        timerView = timer

        val fps = TextView(this).apply {
            text = "-- FPS"
            setTextColor(theme.accentArgb.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f * scale)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setPadding(if (isVertical) 0 else dp(3f * scale), dp(1f * scale), if (isVertical) 0 else dp(4f * scale), 0)
            visibility = if (settings.floatingShowFps) View.VISIBLE else View.GONE
        }
        fpsView = fps

        header.addView(grip)
        header.addView(dot)
        header.addView(timer)
        if (!isCompact) header.addView(fps)

        // Action buttons group (hidden cleanly when collapsed)
        val actions = LinearLayout(this).apply {
            orientation = if (isVertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = if (expanded) View.VISIBLE else View.GONE
        }
        controlsContainer = actions

        val btnSizeDp = (if (isCompact) 38f else 42f) * scale
        val marginDp = (if (isCompact) 4f else 5f) * scale

        val pause = makeActionButton(
            iconType = FloatingIconType.PAUSE,
            bgColor = theme.buttonBgArgb.toInt(),
            fgColor = theme.fgArgb.toInt(),
            sizeDp = btnSizeDp,
            marginDp = marginDp,
            vertical = isVertical,
            contentDesc = "Pause or resume recording",
        ) {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            scheduleAutoDim()
            val state = latestTelemetry.state
            if (isRecordingActive(state)) {
                val act = if (state == RecordingState.PAUSED) {
                    ScreenRecordService.ACTION_RESUME
                } else {
                    ScreenRecordService.ACTION_PAUSE
                }
                ScreenRecordService.dispatchAction(this, act)
            } else {
                openMainApp()
            }
        }
        pauseBtn = pause

        val mic = makeActionButton(
            iconType = FloatingIconType.MIC,
            bgColor = theme.buttonBgArgb.toInt(),
            fgColor = theme.fgArgb.toInt(),
            sizeDp = btnSizeDp,
            marginDp = marginDp,
            vertical = isVertical,
            contentDesc = "Toggle microphone mute",
        ) {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            scheduleAutoDim()
            if (isRecordingActive(latestTelemetry.state)) {
                ScreenRecordService.dispatchAction(this, ScreenRecordService.ACTION_TOGGLE_MIC)
            }
        }
        micBtn = mic

        val shot = makeActionButton(
            iconType = FloatingIconType.CAMERA,
            bgColor = theme.buttonBgArgb.toInt(),
            fgColor = theme.accentArgb.toInt(),
            sizeDp = btnSizeDp,
            marginDp = marginDp,
            vertical = isVertical,
            contentDesc = "Take screenshot",
        ) {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            scheduleAutoDim()
            if (isRecordingActive(latestTelemetry.state)) {
                RecordingController.dispatchScreenshot(this)
            }
        }
        shotBtn = shot

        val draw = makeActionButton(
            iconType = FloatingIconType.BRUSH,
            bgColor = if (AnnotationOverlayService.isRunning.value) theme.accentArgb.toInt() else theme.buttonBgArgb.toInt(),
            fgColor = if (AnnotationOverlayService.isRunning.value) 0xFF0A0E12.toInt() else theme.fgArgb.toInt(),
            sizeDp = btnSizeDp,
            marginDp = marginDp,
            vertical = isVertical,
            contentDesc = "Toggle live screen drawing tools",
        ) { btn ->
            btn.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            scheduleAutoDim()
            val active = AnnotationOverlayService.toggle(this)
            btn.background = makeCircleBg(
                if (active) theme.accentArgb.toInt() else theme.buttonBgArgb.toInt(),
                Color.TRANSPARENT,
            )
            btn.setImageDrawable(
                FloatingIconDrawable(
                    FloatingIconType.BRUSH,
                    if (active) 0xFF0A0E12.toInt() else theme.fgArgb.toInt(),
                ),
            )
        }
        drawBtn = draw

        val facecam = makeActionButton(
            iconType = FloatingIconType.FACECAM,
            bgColor = if (FacecamOverlayService.isRunning.value) theme.accentArgb.toInt() else theme.buttonBgArgb.toInt(),
            fgColor = if (FacecamOverlayService.isRunning.value) 0xFF0A0E12.toInt() else theme.fgArgb.toInt(),
            sizeDp = btnSizeDp,
            marginDp = marginDp,
            vertical = isVertical,
            contentDesc = "Toggle floating facecam",
        ) { btn ->
            btn.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            scheduleAutoDim()
            val active = FacecamOverlayService.toggle(this)
            btn.background = makeCircleBg(
                if (active) theme.accentArgb.toInt() else theme.buttonBgArgb.toInt(),
                Color.TRANSPARENT,
            )
            btn.setImageDrawable(
                FloatingIconDrawable(
                    FloatingIconType.FACECAM,
                    if (active) 0xFF0A0E12.toInt() else theme.fgArgb.toInt(),
                ),
            )
        }
        facecamBtn = facecam

        val openApp = makeActionButton(
            iconType = FloatingIconType.OPEN_APP,
            bgColor = theme.buttonBgArgb.toInt(),
            fgColor = theme.fgArgb.toInt(),
            sizeDp = btnSizeDp,
            marginDp = marginDp,
            vertical = isVertical,
            contentDesc = "Open Capture Studio",
        ) {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            openMainApp()
        }
        openAppBtn = openApp

        // Primary RED STOP button — large 46dp*scale target, white border ring, direct in-process dispatch
        val stop = makeActionButton(
            iconType = FloatingIconType.STOP,
            bgColor = COLOR_CRIMSON,
            fgColor = Color.WHITE,
            sizeDp = btnSizeDp + 4f * scale,
            marginDp = marginDp,
            vertical = isVertical,
            strokeColor = withAlpha(Color.WHITE, 0.35f),
            contentDesc = "Stop recording",
        ) { btn ->
            btn.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            scheduleAutoDim()
            val state = latestTelemetry.state
            when {
                state == RecordingState.FINALIZING -> Unit
                isRecordingActive(state) || RecordingController.isServiceActive() -> {
                    btn.background = makeCircleBg(COLOR_AMBER, withAlpha(Color.WHITE, 0.35f))
                    btn.setImageDrawable(FloatingIconDrawable(FloatingIconType.SAVING, Color.WHITE))
                    val dispatched = RecordingController.dispatchStop(this)
                    if (!dispatched) {
                        stopSelf()
                    }
                }
                else -> {
                    openMainApp(startScreenSetup = true)
                }
            }
        }
        stopBtn = stop

        val close = makeActionButton(
            iconType = FloatingIconType.CLOSE,
            bgColor = withAlpha(theme.fgArgb.toInt(), 0.14f),
            fgColor = theme.fgArgb.toInt(),
            sizeDp = btnSizeDp - 4f * scale,
            marginDp = marginDp,
            vertical = isVertical,
            contentDesc = "Hide floating overlay",
        ) {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            stopSelf()
        }
        closeBtn = close

        val collapse = makeActionButton(
            iconType = if (expanded) FloatingIconType.CHEVRON_LEFT else FloatingIconType.CHEVRON_RIGHT,
            bgColor = withAlpha(theme.fgArgb.toInt(), 0.10f),
            fgColor = theme.fgArgb.toInt(),
            sizeDp = (btnSizeDp - 8f * scale).coerceAtLeast(30f),
            marginDp = marginDp,
            vertical = isVertical,
            contentDesc = "Expand or collapse controls",
        ) {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            scheduleAutoDim()
            expanded = !expanded
            updateVisibilityForState()
        }
        collapseBtn = collapse

        actions.addView(pause)
        actions.addView(mic)
        actions.addView(shot)
        actions.addView(draw)
        actions.addView(facecam)
        actions.addView(openApp)
        actions.addView(stop)
        actions.addView(close)

        container.addView(header)
        container.addView(actions)
        container.addView(collapse)

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = layoutParams ?: WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (currentX >= 0) currentX else dp(12f)
            y = if (currentY >= 0) currentY else dp(180f)
        }
        layoutParams = params

        attachDragListener(header, container, params, wm)

        // Replace existing view seamlessly if rebuilding after a live Settings change
        rootView?.let { old -> runCatching { wm.removeView(old) } }
        rootView = container
        val added = runCatching {
            wm.addView(container, params)
            true
        }.getOrDefault(false)

        if (!added) {
            rootView = null
            stopSelf()
            return
        }

        updateVisibilityForState()
        clampPositionToScreen()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragListener(
        handle: View,
        container: View,
        params: WindowManager.LayoutParams,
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
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        moved = true
                    }
                    params.x = initX + dx
                    params.y = initY + dy
                    currentX = params.x
                    currentY = params.y
                    runCatching { wm.updateViewLayout(container, params) }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!moved && event.actionMasked == MotionEvent.ACTION_UP) {
                        handle.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        expanded = !expanded
                        updateVisibilityForState()
                    } else if (currentSettings.floatingSnapToEdge) {
                        snapToNearestEdge()
                    } else {
                        clampPositionToScreen()
                        savePosition(params.x, params.y)
                    }
                    scheduleAutoDim()
                    true
                }
                else -> false
            }
        }
    }

    private fun savePosition(x: Int, y: Int) {
        posPrefs.edit().putInt(KEY_POS_X, x).putInt(KEY_POS_Y, y).apply()
    }

    private fun snapToNearestEdge() {
        val container = rootView ?: return
        val params = layoutParams ?: return
        val wm = windowManager ?: return
        val dm = resources.displayMetrics
        val margin = dp(8f)
        val viewW = container.width.coerceAtLeast(dp(64f))
        val maxX = (dm.widthPixels - viewW - margin).coerceAtLeast(margin)
        val targetX = if (params.x + viewW / 2 < dm.widthPixels / 2) margin else maxX
        val maxY = (dm.heightPixels - container.height.coerceAtLeast(dp(48f)) - dp(48f)).coerceAtLeast(dp(36f))
        params.y = params.y.coerceIn(dp(36f), maxY)
        currentY = params.y

        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofInt(params.x, targetX).apply {
            duration = 190L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                params.x = anim.animatedValue as Int
                currentX = params.x
                runCatching { wm.updateViewLayout(container, params) }
            }
            start()
        }
        savePosition(targetX, currentY)
    }

    private fun clampPositionToScreen() {
        val container = rootView ?: return
        val params = layoutParams ?: return
        val wm = windowManager ?: return
        val dm = resources.displayMetrics
        val maxX = (dm.widthPixels - container.width.coerceAtLeast(dp(64f)) - dp(6f)).coerceAtLeast(dp(6f))
        val maxY = (dm.heightPixels - container.height.coerceAtLeast(dp(48f)) - dp(48f)).coerceAtLeast(dp(36f))
        params.x = params.x.coerceIn(dp(6f), maxX)
        params.y = params.y.coerceIn(dp(36f), maxY)
        currentX = params.x
        currentY = params.y
        runCatching { wm.updateViewLayout(container, params) }
    }

    private fun updateVisibilityForState() {
        val s = currentSettings
        val recording = isRecordingActive(latestTelemetry.state)
        controlsContainer?.visibility = if (expanded) View.VISIBLE else View.GONE
        timerView?.visibility = if (s.floatingShowTimer) View.VISIBLE else View.GONE
        fpsView?.visibility = if (s.floatingShowFps && s.floatingLayout != FloatingLayoutMode.COMPACT.id) View.VISIBLE else View.GONE
        pauseBtn?.visibility = if (s.floatingShowPause && recording) View.VISIBLE else View.GONE
        micBtn?.visibility = if (s.floatingShowMicToggle && recording) View.VISIBLE else View.GONE
        shotBtn?.visibility = if (s.floatingShowScreenshot && recording) View.VISIBLE else View.GONE
        openAppBtn?.visibility = if (s.floatingShowOpenApp) View.VISIBLE else View.GONE
        closeBtn?.visibility = if (s.floatingShowClose) View.VISIBLE else View.GONE
        stopBtn?.visibility = View.VISIBLE

        val theme = FloatingThemeStyle.fromId(s.floatingTheme)
        collapseBtn?.setImageDrawable(
            FloatingIconDrawable(
                if (expanded) FloatingIconType.CHEVRON_LEFT else FloatingIconType.CHEVRON_RIGHT,
                theme.fgArgb.toInt(),
            ),
        )
    }

    private fun updateTelemetryUi(t: LiveTelemetry) {
        val theme = FloatingThemeStyle.fromId(currentSettings.floatingTheme)
        val recording = isRecordingActive(t.state)
        val finalizing = t.state == RecordingState.FINALIZING

        timerView?.text = when {
            finalizing -> "SAVE"
            t.countdownRemainingSec > 0 -> "00:0${t.countdownRemainingSec}"
            recording -> StudioFormatters.formatDuration(t.elapsedMs)
            else -> "READY"
        }

        fpsView?.text = when {
            recording -> {
                val lowStorage = t.availableStorageBytes in 1L..(currentSettings.minFreeSpaceMb.toLong() * 1_048_576L * 2)
                val mb = StudioFormatters.formatBytes(t.totalBytesWritten)
                val base = "${t.observedCaptureFps.toInt().coerceAtLeast(0)}/${t.configuredFps}p • $mb"
                if (lowStorage) "⚠ $base" else base
            }
            else -> "${currentSettings.height}p${currentSettings.fps}"
        }

        dotView?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(
                when (t.state) {
                    RecordingState.RECORDING -> COLOR_CRIMSON
                    RecordingState.PAUSED -> COLOR_AMBER
                    RecordingState.FINALIZING -> COLOR_TEAL
                    else -> theme.accentArgb.toInt()
                },
            )
        }

        pauseBtn?.setImageDrawable(
            FloatingIconDrawable(
                if (t.state == RecordingState.PAUSED) FloatingIconType.PLAY else FloatingIconType.PAUSE,
                theme.fgArgb.toInt(),
            ),
        )

        micBtn?.setImageDrawable(
            FloatingIconDrawable(
                if (t.micMuted) FloatingIconType.MIC_OFF else FloatingIconType.MIC,
                if (t.micMuted) COLOR_AMBER else theme.fgArgb.toInt(),
            ),
        )

        // Update primary RED button for Recording vs Finalizing vs Quick-Launch
        stopBtn?.let { btn ->
            when {
                finalizing -> {
                    btn.background = makeCircleBg(COLOR_AMBER, withAlpha(Color.WHITE, 0.35f))
                    btn.setImageDrawable(FloatingIconDrawable(FloatingIconType.SAVING, Color.WHITE))
                    btn.contentDescription = "Finalizing recording"
                }
                recording -> {
                    btn.background = makeCircleBg(COLOR_CRIMSON, withAlpha(Color.WHITE, 0.35f))
                    btn.setImageDrawable(FloatingIconDrawable(FloatingIconType.STOP, Color.WHITE))
                    btn.contentDescription = "Stop recording"
                }
                else -> {
                    btn.background = makeCircleBg(COLOR_CRIMSON, withAlpha(Color.WHITE, 0.35f))
                    btn.setImageDrawable(FloatingIconDrawable(FloatingIconType.RECORD, Color.WHITE))
                    btn.contentDescription = "Start screen recording in Capture Studio"
                }
            }
        }

        updateVisibilityForState()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun makeActionButton(
        iconType: FloatingIconType,
        bgColor: Int,
        fgColor: Int,
        sizeDp: Float,
        marginDp: Float,
        vertical: Boolean,
        strokeColor: Int = Color.TRANSPARENT,
        contentDesc: String,
        onClick: (ImageView) -> Unit,
    ): ImageView {
        val sizePx = dp(sizeDp)
        val iconPad = (sizePx * 0.20f).toInt()
        return ImageView(this).apply {
            setImageDrawable(FloatingIconDrawable(iconType, fgColor))
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(iconPad, iconPad, iconPad, iconPad)
            contentDescription = contentDesc
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                if (vertical) {
                    topMargin = dp(marginDp)
                } else {
                    marginStart = dp(marginDp)
                }
            }
            background = makeCircleBg(bgColor, strokeColor)
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.animate().scaleX(0.88f).scaleY(0.88f).setDuration(70L).start()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.animate().scaleX(1f).scaleY(1f).setDuration(90L).start()
                    }
                }
                false // allow OnClickListener to fire normally
            }
            setOnClickListener { onClick(this) }
        }
    }

    private fun makeCircleBg(fillColor: Int, strokeColor: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fillColor)
            if (strokeColor != Color.TRANSPARENT) {
                setStroke(dp(1.4f), strokeColor)
            }
        }

    private fun openMainApp(startScreenSetup: Boolean = false) {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (startScreenSetup) {
                putExtra(EXTRA_OPEN_SCREEN_SETUP, true)
            }
        }
        runCatching { startActivity(intent) }
    }

    private fun withAlpha(color: Int, factor: Float): Int {
        val a = (Color.alpha(color) * factor.coerceIn(0f, 1f)).toInt()
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }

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

        private const val COLOR_CRIMSON = 0xFFFF3B47.toInt()
        private const val COLOR_AMBER = 0xFFF5A623.toInt()
        private const val COLOR_TEAL = 0xFF2EE6D6.toInt()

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
            runCatching {
                context.stopService(Intent(context, FloatingControlService::class.java))
            }
        }
    }
}
