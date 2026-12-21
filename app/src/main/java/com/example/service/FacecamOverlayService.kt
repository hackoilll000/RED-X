package com.example.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Outline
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
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.example.CaptureStudioApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

enum class FacecamShape { CIRCLE, ROUNDED_RECT, SQUARE }

/**
 * Draggable, resizable CameraX floating facecam overlay service.
 * Supports front/rear camera switching, Circle/RoundedRect/Square shapes, mirror flip,
 * adjustable size, and close without stopping the active screen recording.
 */
class FacecamOverlayService : Service(), LifecycleOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry

    private var wm: WindowManager? = null
    private var rootFrame: FrameLayout? = null
    private var previewView: PreviewView? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var params: WindowManager.LayoutParams? = null
    private var controlsBar: LinearLayout? = null

    private var useFrontCamera = true
    private var mirrored = true
    private var shape = FacecamShape.CIRCLE
    private var sizeDp = 128
    private var controlsVisible = false
    private var touchSlop = 12

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
        val hasCam = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasCam || !Settings.canDrawOverlays(this)) {
            (application as? CaptureStudioApp)?.diagnosticsLogger?.log(
                errorCode = "FACECAM-PERM-001",
                severity = "WARNING",
                subsystem = "CAMERA",
                userMessage = "Facecam requires Camera and Display Over Other Apps permissions.",
                correctiveAction = "Grant both permissions in Permission Setup.",
            )
            stopSelf()
            return
        }
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        _isRunning.value = true
        buildFacecamView()
        lifecycleRegistry.currentState = Lifecycle.State.STARTED
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        bindCamera()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildFacecamView() {
        val windowManager = wm ?: return
        val px = dp(sizeDp)

        val frame = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                setColor(0xFF0E1217.toInt())
                cornerRadius = shapeRadiusPx(px)
                setStroke(dp(2.5f), 0xFF2EE6D6.toInt())
            }
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, shapeRadiusPx(minOf(view.width, view.height)))
                }
            }
        }

        val pv = PreviewView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
            scaleType = PreviewView.ScaleType.FILL_CENTER
            scaleX = if (mirrored && useFrontCamera) -1f else 1f
        }
        previewView = pv
        frame.addView(pv)

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                setColor(0xCC0E1217.toInt())
                cornerRadius = dp(10).toFloat()
            }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ).apply { bottomMargin = dp(6) }
        }
        bar.addView(miniBtn("⇄") {
            useFrontCamera = !useFrontCamera
            bindCamera()
        })
        bar.addView(miniBtn("◫") {
            shape = when (shape) {
                FacecamShape.CIRCLE -> FacecamShape.ROUNDED_RECT
                FacecamShape.ROUNDED_RECT -> FacecamShape.SQUARE
                FacecamShape.SQUARE -> FacecamShape.CIRCLE
            }
            applyShapeAndSize()
        })
        bar.addView(miniBtn("⤢") {
            sizeDp = when (sizeDp) {
                104 -> 128
                128 -> 160
                else -> 104
            }
            applyShapeAndSize()
        })
        bar.addView(miniBtn("×", 0xFFFF3B47.toInt()) { stopSelf() })
        controlsBar = bar
        frame.addView(bar)

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val lp = WindowManager.LayoutParams(
            px,
            px,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(16)
            y = dp(120)
        }

        var initX = 0
        var initY = 0
        var tx = 0f
        var ty = 0f
        var moved = false
        frame.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initX = lp.x
                    initY = lp.y
                    tx = ev.rawX
                    ty = ev.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - tx).toInt()
                    val dy = (ev.rawY - ty).toInt()
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) moved = true
                    lp.x = (initX - dx).coerceAtLeast(dp(6))
                    lp.y = (initY + dy).coerceAtLeast(dp(36))
                    runCatching { windowManager.updateViewLayout(frame, lp) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        controlsVisible = !controlsVisible
                        controlsBar?.visibility = if (controlsVisible) View.VISIBLE else View.GONE
                    }
                    true
                }
                else -> false
            }
        }

        rootFrame = frame
        params = lp
        runCatching { windowManager.addView(frame, lp) }
    }

    private fun bindCamera() {
        val pv = previewView ?: return
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            runCatching {
                val provider = future.get()
                cameraProvider = provider
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = pv.surfaceProvider
                }
                val selector = if (useFrontCamera) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }
                provider.unbindAll()
                provider.bindToLifecycle(this, selector, preview)
                pv.scaleX = if (mirrored && useFrontCamera) -1f else 1f
            }.onFailure { err ->
                (application as? CaptureStudioApp)?.diagnosticsLogger?.log(
                    errorCode = "FACECAM-BIND-001",
                    severity = "WARNING",
                    subsystem = "CAMERA",
                    userMessage = "Could not bind facecam: ${err.message}",
                )
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun applyShapeAndSize() {
        val frame = rootFrame ?: return
        val lp = params ?: return
        val px = dp(sizeDp)
        lp.width = px
        lp.height = px
        frame.background = GradientDrawable().apply {
            setColor(0xFF0E1217.toInt())
            cornerRadius = shapeRadiusPx(px)
            setStroke(dp(2.5f), 0xFF2EE6D6.toInt())
        }
        frame.invalidateOutline()
        runCatching { wm?.updateViewLayout(frame, lp) }
    }

    private fun shapeRadiusPx(sizePx: Int): Float = when (shape) {
        FacecamShape.CIRCLE -> sizePx / 2f
        FacecamShape.ROUNDED_RECT -> dp(20).toFloat()
        FacecamShape.SQUARE -> dp(4).toFloat()
    }

    private fun miniBtn(label: String, bg: Int = 0xFF232B36.toInt(), onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
            val s = dp(24)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { marginEnd = dp(3) }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(bg)
            }
            setOnClickListener { onClick() }
        }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val frame = rootFrame ?: return
        val lp = params ?: return
        val dm = resources.displayMetrics
        lp.x = lp.x.coerceIn(dp(6), (dm.widthPixels - lp.width).coerceAtLeast(dp(6)))
        lp.y = lp.y.coerceIn(dp(36), (dm.heightPixels - lp.height - dp(40)).coerceAtLeast(dp(36)))
        runCatching { wm?.updateViewLayout(frame, lp) }
    }

    private fun dp(value: Number): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics,
    ).toInt()

    override fun onDestroy() {
        _isRunning.value = false
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        runCatching { cameraProvider?.unbindAll() }
        rootFrame?.let { runCatching { wm?.removeView(it) } }
        rootFrame = null
        previewView = null
        super.onDestroy()
    }

    companion object {
        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun toggle(context: Context): Boolean {
            if (!Settings.canDrawOverlays(context)) return false
            return if (_isRunning.value) {
                runCatching { context.stopService(Intent(context, FacecamOverlayService::class.java)) }
                false
            } else {
                runCatching {
                    context.startService(Intent(context, FacecamOverlayService::class.java))
                    true
                }.getOrDefault(false)
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, FacecamOverlayService::class.java)) }
        }
    }
}
