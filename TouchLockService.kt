package com.touchboundary.app.service

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.touchboundary.app.MainActivity
import com.touchboundary.app.R
import com.touchboundary.app.model.TouchProfile
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class TouchLockService : Service() {

    private lateinit var windowManager: WindowManager
    private val blockerViews = mutableListOf<View>()
    private var unlockButton: TextView? = null
    private var activeProfile: TouchProfile? = null
    private var lastScreenW = 0
    private var lastScreenH = 0
    private val handler = Handler(Looper.getMainLooper())
    private var holdTriggered = false

    private val unlockRunnable = Runnable {
        holdTriggered = true
        Toast.makeText(this, "TouchBoundary unlocked", Toast.LENGTH_SHORT).show()
        stopSelf()
    }

    // Detects rotation changes even when switching into landscape games like BGMI
    private val sizeWatcher = object : Runnable {
        override fun run() {
            if (!isRunning) return
            val (w, h) = getRealScreenSize()
            if (w > 0 && h > 0 && (w != lastScreenW || h != lastScreenH)) {
                rebuildOverlays()
            }
            handler.postDelayed(this, 600L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val rawProfile = intent?.getStringExtra(EXTRA_PROFILE_JSON)
        if (!rawProfile.isNullOrBlank()) {
            try {
                activeProfile = TouchProfile.fromJson(JSONObject(rawProfile))
            } catch (e: Exception) {
                notifyError("Profile read error: ${e.message}")
            }
        }

        try {
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            notifyError("Could not start lock service: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }

        isRunning = true
        val addedCount = rebuildOverlays()
        handler.removeCallbacks(sizeWatcher)
        handler.postDelayed(sizeWatcher, 600L)

        if (addedCount == 0) {
            notifyError("Android blocked the overlay window. Check Display over other apps permission.")
            stopSelf()
            return START_NOT_STICKY
        }

        sendBroadcast(Intent(ACTION_STATE_CHANGED).setPackage(packageName))
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        handler.postDelayed({ if (isRunning) rebuildOverlays() }, 150L)
    }

    override fun onDestroy() {
        handler.removeCallbacks(unlockRunnable)
        handler.removeCallbacks(sizeWatcher)
        clearOverlays()
        isRunning = false
        sendBroadcast(Intent(ACTION_STATE_CHANGED).setPackage(packageName))
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notifyError(message: String) {
        lastError = message
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        sendBroadcast(
            Intent(ACTION_STATE_CHANGED)
                .setPackage(packageName)
                .putExtra(EXTRA_ERROR, message)
        )
    }

    private fun clearOverlays() {
        blockerViews.forEach { view ->
            try {
                windowManager.removeViewImmediate(view)
            } catch (_: Exception) {
                try {
                    windowManager.removeView(view)
                } catch (_: Exception) {
                }
            }
        }
        blockerViews.clear()
        unlockButton?.let { btn ->
            try {
                windowManager.removeViewImmediate(btn)
            } catch (_: Exception) {
                try {
                    windowManager.removeView(btn)
                } catch (_: Exception) {
                }
            }
        }
        unlockButton = null
    }

    private fun rebuildOverlays(): Int {
        clearOverlays()
        val profile = activeProfile ?: return 0
        val (screenW, screenH) = getRealScreenSize()
        lastScreenW = screenW
        lastScreenH = screenH
        if (screenW <= 0 || screenH <= 0) return 0

        val bounds = profile.effectiveBounds()
        val leftPx = (bounds[0] * screenW).toInt().coerceIn(0, screenW)
        val topPx = (bounds[1] * screenH).toInt().coerceIn(0, screenH)
        val rightPx = (bounds[2] * screenW).toInt().coerceIn(leftPx + 1, screenW)
        val bottomPx = (bounds[3] * screenH).toInt().coerceIn(topPx + 1, screenH)

        var added = 0
        // Four independent blocker strips surround the playable safe zone so touches
        // inside the center hole pass straight through to BGMI, YouTube, or any app.
        if (topPx > 0 && addBlockerStrip(0, 0, screenW, topPx, Edge.TOP, profile)) added++
        if (bottomPx < screenH && addBlockerStrip(0, bottomPx, screenW, screenH - bottomPx, Edge.BOTTOM, profile)) added++
        if (leftPx > 0 && bottomPx > topPx && addBlockerStrip(0, topPx, leftPx, bottomPx - topPx, Edge.LEFT, profile)) added++
        if (rightPx < screenW && bottomPx > topPx && addBlockerStrip(rightPx, topPx, screenW - rightPx, bottomPx - topPx, Edge.RIGHT, profile)) added++

        if (addFloatingUnlockButton(profile, screenW, screenH)) added++
        return added
    }

    private enum class Edge { TOP, BOTTOM, LEFT, RIGHT }

    private fun makeStripBackground(color: Int, edge: Edge, showBorder: Boolean): LayerDrawable {
        val fill = GradientDrawable().apply { setColor(color) }
        if (!showBorder) return LayerDrawable(arrayOf(fill))
        val borderColor = Color.parseColor("#CCFF7A1A")
        val border = GradientDrawable().apply { setColor(borderColor) }
        val strokePx = max((2f * resources.displayMetrics.density).toInt(), 2)
        val layer = LayerDrawable(arrayOf(fill, border))
        when (edge) {
            Edge.TOP -> layer.setLayerGravity(1, Gravity.BOTTOM).also {
                layer.setLayerHeight(1, strokePx)
            }
            Edge.BOTTOM -> layer.setLayerGravity(1, Gravity.TOP).also {
                layer.setLayerHeight(1, strokePx)
            }
            Edge.LEFT -> layer.setLayerGravity(1, Gravity.END).also {
                layer.setLayerWidth(1, strokePx)
            }
            Edge.RIGHT -> layer.setLayerGravity(1, Gravity.START).also {
                layer.setLayerWidth(1, strokePx)
            }
        }
        return layer
    }

    private fun addBlockerStrip(
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        edge: Edge,
        profile: TouchProfile
    ): Boolean {
        if (w <= 0 || h <= 0) return false

        val baseColor = if (profile.showBlockedTint) Color.parseColor("#33EF4444") else Color.parseColor("#01000000")
        val flashColor = Color.parseColor("#66EF4444")

        val view = View(this).apply {
            background = makeStripBackground(baseColor, edge, profile.showBlockedTint)
            isClickable = true
            isFocusable = false
            setOnTouchListener { v, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    if (profile.showBlockedTint) {
                        v.background = makeStripBackground(flashColor, edge, true)
                        handler.postDelayed({
                            v.background = makeStripBackground(baseColor, edge, true)
                        }, 140)
                    }
                    if (profile.hapticsEnabled) {
                        triggerHaptic()
                    }
                }
                true // Swallow touch so app underneath never receives it
            }
        }

        val baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN

        val tryParams = listOf(
            baseFlags,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        )

        for (flags in tryParams) {
            val params = WindowManager.LayoutParams(
                w,
                h,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                flags,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                this.x = x
                this.y = y
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            try {
                windowManager.addView(view, params)
                blockerViews.add(view)
                return true
            } catch (_: Exception) {
                // Retry with safer flags on strict OEM ROMs
            }
        }
        return false
    }

    private fun addFloatingUnlockButton(profile: TouchProfile, screenW: Int, screenH: Int): Boolean {
        val density = resources.displayMetrics.density
        val padH = (14 * density).toInt()
        val padV = (10 * density).toInt()

        val button = TextView(this).apply {
            text = "LOCK ON · Hold to Unlock"
            setTextColor(Color.parseColor("#FFFFFF"))
            textSize = 12f
            setPadding(padH, padV, padH, padV)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 999f
                setColor(Color.parseColor("#F00E131E"))
                setStroke((2f * density).toInt(), Color.parseColor("#FF7A1A"))
            }
            elevation = 14 * density
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = max((screenW * 0.5f - 100 * density).toInt(), 16)
            y = max((36 * density).toInt(), 20)
        }

        var downX = 0f
        var downY = 0f
        var origX = 0
        var origY = 0
        var moved = false

        button.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    holdTriggered = false
                    moved = false
                    downX = event.rawX
                    downY = event.rawY
                    origX = params.x
                    origY = params.y
                    (v as TextView).text = "Keep holding to unlock…"
                    handler.postDelayed(unlockRunnable, HOLD_UNLOCK_MS)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!moved && (abs(dx) > 18 || abs(dy) > 18)) {
                        moved = true
                        handler.removeCallbacks(unlockRunnable)
                        (v as TextView).text = "LOCK ON · Hold to Unlock"
                    }
                    if (moved) {
                        params.x = min(max((origX + dx).toInt(), 0), max(screenW - v.width, 0))
                        params.y = min(max((origY + dy).toInt(), 0), max(screenH - v.height, 0))
                        try {
                            windowManager.updateViewLayout(v, params)
                        } catch (_: Exception) {
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(unlockRunnable)
                    if (!holdTriggered) {
                        (v as TextView).text = "LOCK ON · Hold to Unlock"
                        if (profile.hapticsEnabled && !moved) triggerHaptic()
                    }
                    true
                }
                else -> false
            }
        }

        return try {
            windowManager.addView(button, params)
            unlockButton = button
            true
        } catch (e: Exception) {
            notifyError("Unlock button error: ${e.message}")
            false
        }
    }

    private fun getRealScreenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            Pair(bounds.width(), bounds.height())
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(dm)
            Pair(dm.widthPixels, dm.heightPixels)
        }
    }

    private fun triggerHaptic() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator.vibrate(
                    VibrationEffect.createOneShot(18, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            } else {
                @Suppress("DEPRECATION")
                val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                v.vibrate(VibrationEffect.createOneShot(18, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        } catch (_: Exception) {
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps TouchBoundary overlay lock running over games and videos."
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, TouchLockService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.notification_stop), stopIntent)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "touchboundary_lock"
        const val NOTIFICATION_ID = 4201
        const val ACTION_STOP = "com.touchboundary.app.STOP_LOCK"
        const val ACTION_STATE_CHANGED = "com.touchboundary.app.LOCK_STATE_CHANGED"
        const val EXTRA_PROFILE_JSON = "extra_profile_json"
        const val EXTRA_ERROR = "extra_error"
        private const val HOLD_UNLOCK_MS = 1200L

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var lastError: String? = null
            private set

        fun canDrawOverlaysCompat(context: Context): Boolean {
            if (Settings.canDrawOverlays(context)) return true
            val appOpsAllowed = try {
                val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    appOps.unsafeCheckOpNoThrow(
                        AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
                        Process.myUid(),
                        context.packageName
                    )
                } else {
                    @Suppress("DEPRECATION")
                    appOps.checkOpNoThrow(
                        AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
                        Process.myUid(),
                        context.packageName
                    )
                }
                mode == AppOpsManager.MODE_ALLOWED
            } catch (_: Exception) {
                false
            }
            if (appOpsAllowed) return true
            return probeOverlayAllowed(context)
        }

        // Defeats Android 10-15 OEM bug where canDrawOverlays() falsely returns false
        // immediately after enabling Display over other apps in Settings.
        fun probeOverlayAllowed(context: Context): Boolean {
            return try {
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val probe = View(context).apply { alpha = 0f }
                val params = WindowManager.LayoutParams(
                    1,
                    1,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT
                )
                wm.addView(probe, params)
                wm.removeViewImmediate(probe)
                true
            } catch (_: Exception) {
                false
            }
        }

        fun startOrUpdate(context: Context, profile: TouchProfile): Boolean {
            lastError = null
            return try {
                val intent = Intent(context, TouchLockService::class.java)
                    .putExtra(EXTRA_PROFILE_JSON, profile.toJson().toString())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                true
            } catch (e: Exception) {
                lastError = "Failed to start lock: ${e.message}"
                Toast.makeText(context, lastError, Toast.LENGTH_LONG).show()
                false
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, TouchLockService::class.java))
            } catch (_: Exception) {
            }
        }
    }
}
