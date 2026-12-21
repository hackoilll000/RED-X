package com.example.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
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
import android.widget.Toast
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.example.CaptureStudioApp
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

enum class FacecamShape { CIRCLE, ROUNDED_RECT, SQUARE }

/**
 * Draggable, resizable CameraX floating facecam overlay service.
 *
 * Critical fixes for real Android 11-15 reliability:
 * - Runs as a typed `camera` Foreground Service so Android does not block camera access when
 *   another app is in the foreground during screen recording.
 * - Uses `PreviewView.ImplementationMode.COMPATIBLE` (TextureView) so circular/rounded clipping
 *   renders properly inside a TYPE_APPLICATION_OVERLAY window without black/invisible frames.
 * - Falls back automatically between front and rear cameras when a lens is unavailable.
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
    private var destroyed = false

    private var useFrontCamera = true
    private var mirrored = true
    private var shape = FacecamShape.CIRCLE
    private var sizeDp = 120
    private var controlsVisible = false
    private var touchSlop = 12

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
        val hasCam = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasCam || !Settings.canDrawOverlays(this)) {
            val msg = if (!hasCam) {
                "Grant Camera permission to turn on Facecam."
            } else {
                "Grant 'Display over other apps' permission for Facecam."
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            (application as? CaptureStudioApp)?.diagnosticsLogger?.log(
                errorCode = "FACECAM-PERM-001",
                severity = "WARNING",
                subsystem = "CAMERA",
                userMessage = msg,
                correctiveAction = "Grant both permissions in Permission Setup.",
            )
            stopSelf()
            return
        }

        // Promote to a camera foreground service BEFORE binding CameraX (Android 11-15 requirement)
        if (!startCameraForeground()) {
            Toast.makeText(this, "Unable to start Facecam service.", Toast.LENGTH_SHORT).show()
            stopSelf()
            return
        }

        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        if (!buildFacecamView()) {
            Toast.makeText(this, "Unable to open Facecam overlay.", Toast.LENGTH_SHORT).show()
            stopSelf()
            return
        }
        _isRunning.value = true
        lifecycleRegistry.currentState = Lifecycle.State.STARTED
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        bindCamera()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startCameraForeground(): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val channel = NotificationChannel(
                    CHANNEL_FACECAM,
                    "Facecam Overlay",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply { description = "Shows active camera preview while recording." }
                nm.createNotificationChannel(channel)
            }
            val openIntent = PendingIntent.getActivity(
                this,
                402,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val stopIntent = PendingIntent.getService(
                this,
                403,
                Intent(this, FacecamOverlayService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val notification: Notification = NotificationCompat.Builder(this, CHANNEL_FACECAM)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("Red T-Rex Recorder Facecam")
                .setContentText("Camera preview active")
                .setContentIntent(openIntent)
                .addAction(0, "Close", stopIntent)
                .setSilent(true)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        }.getOrDefault(false)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildFacecamView(): Boolean {
        val windowManager = wm ?: return false
        val px = dp(sizeDp)

        val frame = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                setColor(0xFF0E1217.toInt())
                cornerRadius = shapeRadiusPx(px)
                setStroke(dp(2f), 0xFF6FE0D3.toInt())
            }
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(
                        0,
                        0,
                        view.width,
                        view.height,
                        shapeRadiusPx(minOf(view.width, view.height)),
                    )
                }
            }
        }

        // TextureView mode (COMPATIBLE) is essential for rounded/circle clipping inside WindowManager overlays
        val pv = PreviewView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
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
                cornerRadius = dp(12).toFloat()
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
                96 -> 120
                120 -> 152
                else -> 96
            }
            applyShapeAndSize()
        })
        bar.addView(miniBtn("×", 0xFFFF3240.toInt()) { stopSelf() })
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
                    if (moved) {
                        val dm = resources.displayMetrics
                        val maxX = (dm.widthPixels - lp.width - dp(6)).coerceAtLeast(dp(6))
                        val maxY = (dm.heightPixels - lp.height - dp(40)).coerceAtLeast(dp(36))
                        val nx = (initX - dx).coerceIn(dp(6), maxX)
                        val ny = (initY + dy).coerceIn(dp(36), maxY)
                        if (nx != lp.x || ny != lp.y) {
                            lp.x = nx
                            lp.y = ny
                            runCatching { windowManager.updateViewLayout(frame, lp) }
                        }
                    }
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
        return runCatching {
            windowManager.addView(frame, lp)
            true
        }.getOrDefault(false)
    }

    private fun bindCamera() {
        val pv = previewView ?: return
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            if (destroyed) return@addListener
            runCatching {
                val provider = future.get()
                cameraProvider = provider
                val desired = if (useFrontCamera) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }
                val fallback = if (useFrontCamera) {
                    CameraSelector.DEFAULT_BACK_CAMERA
                } else {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                }
                val selector = when {
                    provider.hasCamera(desired) -> desired
                    provider.hasCamera(fallback) -> {
                        useFrontCamera = !useFrontCamera
                        fallback
                    }
                    else -> error("No camera available on this device")
                }
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = pv.surfaceProvider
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
                Toast.makeText(
                    this,
                    "Facecam unavailable: ${err.localizedMessage ?: "camera busy"}",
                    Toast.LENGTH_SHORT,
                ).show()
                stopSelf()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun applyShapeAndSize() {
        val frame = rootFrame ?: return
        val lp = params ?: return
        val px = dp(sizeDp)
        lp.width = px
        lp.height = px
        (frame.background as? GradientDrawable)?.cornerRadius = shapeRadiusPx(px)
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
        lp.x = lp.x.coerceIn(dp(6), (dm.widthPixels - lp.width - dp(6)).coerceAtLeast(dp(6)))
        lp.y = lp.y.coerceIn(dp(36), (dm.heightPixels - lp.height - dp(40)).coerceAtLeast(dp(36)))
        runCatching { wm?.updateViewLayout(frame, lp) }
    }

    private fun dp(value: Number): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics,
    ).toInt()

    override fun onDestroy() {
        destroyed = true
        _isRunning.value = false
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        runCatching { cameraProvider?.unbindAll() }
        rootFrame?.let { runCatching { wm?.removeView(it) } }
        rootFrame = null
        previewView = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_FACECAM = "rex_recorder_facecam"
        private const val NOTIFICATION_ID = 4109
        private const val ACTION_STOP = "com.example.action.FACECAM_STOP"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun toggle(context: Context): Boolean {
            if (_isRunning.value) {
                stop(context)
                return false
            }
            if (!Settings.canDrawOverlays(context)) {
                Toast.makeText(
                    context,
                    "Grant 'Display over other apps' permission for Facecam.",
                    Toast.LENGTH_SHORT,
                ).show()
                return false
            }
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                Toast.makeText(
                    context,
                    "Grant Camera permission in Red T-Rex Recorder first.",
                    Toast.LENGTH_SHORT,
                ).show()
                return false
            }
            return runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, FacecamOverlayService::class.java),
                )
                true
            }.onFailure {
                Toast.makeText(context, "Could not start Facecam.", Toast.LENGTH_SHORT).show()
            }.getOrDefault(false)
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, FacecamOverlayService::class.java)) }
        }
    }
}
