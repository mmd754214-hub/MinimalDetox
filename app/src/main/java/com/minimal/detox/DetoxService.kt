package com.minimal.detox

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.text.format.DateFormat
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DetoxService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var isMonitoring = false
    private var isReceiverRegistered = false

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var tvOverlayTime: TextView? = null
    private var tvOverlayCountdown: TextView? = null
    private var layoutOverlayPin: FrameLayout? = null
    private var tvPinDots: TextView? = null
    private var tvPinError: TextView? = null

    private var overlayTapCount = 0
    private var lastOverlayTapElapsedMs = 0L
    private val pinBuffer = StringBuilder()

    private val monitorRunnable = object : Runnable {
        override fun run() {
            if (!isDetoxActive(this@DetoxService)) {
                stopDetox(this@DetoxService)
                return
            }

            if (isInEmergencyGrace()) {
                removeOverlay()
            } else if (Settings.canDrawOverlays(this@DetoxService)) {
                showOverlay()
                val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
                if (powerManager.isInteractive) {
                    updateOverlayTimeAndCountdown()
                }
            } else {
                bringLockActivityToFrontIfNeeded()
            }

            handler.postDelayed(this, CHECK_INTERVAL_MS)
        }
    }

    private val systemStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_USER_PRESENT,
                Intent.ACTION_SCREEN_ON -> {
                    if (!isDetoxActive(this@DetoxService) || isInEmergencyGrace()) return
                    if (Settings.canDrawOverlays(this@DetoxService)) {
                        showOverlay()
                        updateOverlayTimeAndCountdown()
                    } else if (intent.action == Intent.ACTION_USER_PRESENT) {
                        bringLockActivityToFrontIfNeeded()
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(
            this,
            systemStateReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        isReceiverRegistered = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Always enter foreground immediately to avoid ForegroundServiceDidNotStartInTimeException
        startForegroundWithNotification()

        if (!isDetoxActive(this)) {
            removeOverlay()
            clearUnlockTimestamp(this)
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        if (!isMonitoring) {
            isMonitoring = true
            handler.post(monitorRunnable)
        }

        when (intent?.action) {
            ACTION_HIDE_OVERLAY_FOR_EMERGENCY -> removeOverlay()
            ACTION_SHOW_OVERLAY,
            ACTION_BRING_TO_FRONT,
            ACTION_START -> {
                if (!isInEmergencyGrace()) {
                    if (Settings.canDrawOverlays(this)) {
                        showOverlay()
                        updateOverlayTimeAndCountdown()
                    } else {
                        bringLockActivityToFrontIfNeeded()
                    }
                }
            }
        }

        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (isDetoxActive(this) && !isInEmergencyGrace()) {
            if (Settings.canDrawOverlays(this)) {
                showOverlay()
            } else {
                launchLockActivity(this)
            }
        }
    }

    override fun onDestroy() {
        isMonitoring = false
        handler.removeCallbacks(monitorRunnable)
        removeOverlay()
        if (isReceiverRegistered) {
            runCatching { unregisterReceiver(systemStateReceiver) }
            isReceiverRegistered = false
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    private fun showOverlay() {
        if (!Settings.canDrawOverlays(this)) return
        if (!isDetoxActive(this)) return
        if (isInEmergencyGrace()) return

        if (overlayView != null) {
            applyOverlayImmersiveFlags(overlayView!!)
            return
        }

        val themedContext = ContextThemeWrapper(this, R.style.Theme_MinimalDetox_Lock)
        val view = LayoutInflater.from(themedContext).inflate(R.layout.overlay_lock, null)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
            PixelFormat.OPAQUE
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        applyOverlayImmersiveFlags(view)
        view.setOnSystemUiVisibilityChangeListener {
            applyOverlayImmersiveFlags(view)
        }

        // Consume hardware/gesture Back key on the overlay
        view.isFocusableInTouchMode = true
        view.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                if (layoutOverlayPin?.visibility == View.VISIBLE) {
                    closeOverlayPinPad()
                }
                true
            } else {
                keyCode == KeyEvent.KEYCODE_BACK
            }
        }

        tvOverlayTime = view.findViewById(R.id.tvOverlayTime)
        tvOverlayCountdown = view.findViewById(R.id.tvOverlayCountdown)
        layoutOverlayPin = view.findViewById(R.id.layoutOverlayPin)
        tvPinDots = view.findViewById(R.id.tvPinDots)
        tvPinError = view.findViewById(R.id.tvPinError)

        tvOverlayTime?.setOnClickListener { handleOverlayClockTap() }
        view.findViewById<Button>(R.id.btnOverlayEmergency)?.setOnClickListener {
            triggerEmergencyDial()
        }

        setupOverlayPinPad(view)

        val added = runCatching {
            windowManager?.addView(view, params)
        }.isSuccess

        if (added) {
            overlayView = view
            view.requestFocus()
            updateOverlayTimeAndCountdown()
        }
    }

    @Suppress("DEPRECATION")
    private fun applyOverlayImmersiveFlags(view: View) {
        view.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            )
    }

    private fun removeOverlay() {
        val view = overlayView ?: return
        runCatching { windowManager?.removeViewImmediate(view) }
            .onFailure { runCatching { windowManager?.removeView(view) } }
        overlayView = null
        tvOverlayTime = null
        tvOverlayCountdown = null
        layoutOverlayPin = null
        tvPinDots = null
        tvPinError = null
        overlayTapCount = 0
        pinBuffer.clear()
    }

    private fun updateOverlayTimeAndCountdown() {
        val timeView = tvOverlayTime ?: return
        val countdownView = tvOverlayCountdown ?: return

        val pattern = if (DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm a"
        timeView.text = SimpleDateFormat(pattern, Locale.getDefault()).format(Date())

        val remainingMs = getRemainingMillis(this)
        val totalSeconds = (remainingMs + 999L) / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        countdownView.text = String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
    }

    private fun handleOverlayClockTap() {
        val now = SystemClock.elapsedRealtime()
        overlayTapCount = if (now - lastOverlayTapElapsedMs <= MAX_TAP_INTERVAL_MS) {
            overlayTapCount + 1
        } else {
            1
        }
        lastOverlayTapElapsedMs = now

        if (overlayTapCount >= REQUIRED_TAPS) {
            overlayTapCount = 0
            openOverlayPinPad()
        }
    }

    private fun openOverlayPinPad() {
        pinBuffer.clear()
        tvPinError?.visibility = View.INVISIBLE
        renderPinDots()
        layoutOverlayPin?.visibility = View.VISIBLE
    }

    private fun closeOverlayPinPad() {
        pinBuffer.clear()
        tvPinError?.visibility = View.INVISIBLE
        layoutOverlayPin?.visibility = View.GONE
    }

    private fun setupOverlayPinPad(root: View) {
        val digitButtons = listOf(
            R.id.btnPin0 to "0",
            R.id.btnPin1 to "1",
            R.id.btnPin2 to "2",
            R.id.btnPin3 to "3",
            R.id.btnPin4 to "4",
            R.id.btnPin5 to "5",
            R.id.btnPin6 to "6",
            R.id.btnPin7 to "7",
            R.id.btnPin8 to "8",
            R.id.btnPin9 to "9"
        )

        digitButtons.forEach { (id, digit) ->
            root.findViewById<Button>(id)?.setOnClickListener { onPinDigitPressed(digit) }
        }

        root.findViewById<Button>(R.id.btnPinCancel)?.setOnClickListener {
            closeOverlayPinPad()
        }

        root.findViewById<Button>(R.id.btnPinBack)?.setOnClickListener {
            if (pinBuffer.isNotEmpty()) {
                pinBuffer.deleteCharAt(pinBuffer.length - 1)
                tvPinError?.visibility = View.INVISIBLE
                renderPinDots()
            }
        }
    }

    private fun onPinDigitPressed(digit: String) {
        if (pinBuffer.length >= ESCAPE_PIN.length) return

        tvPinError?.visibility = View.INVISIBLE
        pinBuffer.append(digit)
        renderPinDots()

        if (pinBuffer.length == ESCAPE_PIN.length) {
            if (pinBuffer.toString() == ESCAPE_PIN) {
                Toast.makeText(this, getString(R.string.escape_cancelled), Toast.LENGTH_SHORT).show()
                removeOverlay()
                stopDetox(this)
            } else {
                tvPinError?.visibility = View.VISIBLE
                pinBuffer.clear()
                renderPinDots()
            }
        }
    }

    private fun renderPinDots() {
        val display = buildString {
            for (i in 0 until ESCAPE_PIN.length) {
                if (i > 0) append(' ')
                append(if (i < pinBuffer.length) '●' else '_')
            }
        }
        tvPinDots?.text = display
    }

    private fun triggerEmergencyDial() {
        grantEmergencyDialGrace()
        removeOverlay()

        try {
            val dialIntent = Intent(Intent.ACTION_DIAL).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(dialIntent)
        } catch (_: ActivityNotFoundException) {
            clearEmergencyDialGrace()
            showOverlay()
            Toast.makeText(this, getString(R.string.no_dialer_found), Toast.LENGTH_SHORT).show()
        }
    }

    private fun startForegroundWithNotification() {
        val notification = buildNotification()
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
    }

    private fun buildNotification(): Notification {
        val unlockTimestamp = getUnlockTimestamp(this)
        val contentText = if (unlockTimestamp > System.currentTimeMillis()) {
            val formattedTime = DateFormat.getTimeFormat(this).format(Date(unlockTimestamp))
            getString(R.string.notification_text, formattedTime)
        } else {
            getString(R.string.notification_text_fallback)
        }

        val lockIntent = Intent(this, LockActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            lockIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_detox_lock)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(contentText)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun bringLockActivityToFrontIfNeeded() {
        if (!isDetoxActive(this)) return
        if (isLockActivityForeground) return
        if (isInEmergencyGrace()) return
        if (!isDeviceInteractiveAndUnlocked()) return

        launchLockActivity(this)
    }

    private fun isDeviceInteractiveAndUnlocked(): Boolean {
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        val keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        return powerManager.isInteractive && !keyguardManager.isKeyguardLocked
    }

    companion object {
        private const val PREFS_NAME = "minimal_detox_prefs"
        private const val KEY_UNLOCK_TIMESTAMP = "target_unlock_timestamp"

        private const val CHANNEL_ID = "minimal_detox_channel"
        private const val NOTIFICATION_ID = 1001
        private const val CHECK_INTERVAL_MS = 500L
        private const val EMERGENCY_DIAL_GRACE_MS = 45_000L

        private const val ESCAPE_PIN = "1234"
        private const val REQUIRED_TAPS = 10
        private const val MAX_TAP_INTERVAL_MS = 1500L

        const val ACTION_START = "com.minimal.detox.action.START"
        const val ACTION_BRING_TO_FRONT = "com.minimal.detox.action.BRING_TO_FRONT"
        const val ACTION_SHOW_OVERLAY = "com.minimal.detox.action.SHOW_OVERLAY"
        const val ACTION_HIDE_OVERLAY_FOR_EMERGENCY = "com.minimal.detox.action.HIDE_OVERLAY_FOR_EMERGENCY"
        const val ACTION_DETOX_ENDED = "com.minimal.detox.action.DETOX_ENDED"

        @Volatile
        var isLockActivityForeground: Boolean = false

        @Volatile
        private var emergencyGraceUntilElapsedMs: Long = 0L

        fun saveUnlockTimestamp(context: Context, unlockTimestampMs: Long) {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_UNLOCK_TIMESTAMP, unlockTimestampMs)
                .commit()
        }

        fun getUnlockTimestamp(context: Context): Long {
            return context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getLong(KEY_UNLOCK_TIMESTAMP, 0L)
        }

        fun clearUnlockTimestamp(context: Context) {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_UNLOCK_TIMESTAMP)
                .commit()
        }

        fun getRemainingMillis(context: Context): Long {
            val unlockTimestamp = getUnlockTimestamp(context)
            if (unlockTimestamp <= 0L) return 0L
            return maxOf(0L, unlockTimestamp - System.currentTimeMillis())
        }

        fun isDetoxActive(context: Context): Boolean {
            return getRemainingMillis(context) > 0L
        }

        fun grantEmergencyDialGrace() {
            emergencyGraceUntilElapsedMs = SystemClock.elapsedRealtime() + EMERGENCY_DIAL_GRACE_MS
        }

        fun extendEmergencyDialGrace() {
            emergencyGraceUntilElapsedMs = SystemClock.elapsedRealtime() + EMERGENCY_DIAL_GRACE_MS
        }

        fun clearEmergencyDialGrace() {
            emergencyGraceUntilElapsedMs = 0L
        }

        fun isInEmergencyGrace(): Boolean {
            return SystemClock.elapsedRealtime() < emergencyGraceUntilElapsedMs
        }

        fun isAllowedEmergencyPackage(context: Context, pkg: String): Boolean {
            val dialerPkg = context.packageManager
                .resolveActivity(Intent(Intent.ACTION_DIAL), 0)
                ?.activityInfo
                ?.packageName

            if (dialerPkg != null && pkg == dialerPkg) return true

            return pkg == "com.android.phone" ||
                pkg.contains("dialer", ignoreCase = true) ||
                pkg.contains("incallui", ignoreCase = true) ||
                pkg.contains("telecom", ignoreCase = true) ||
                pkg.contains("telephonyui", ignoreCase = true)
        }

        fun requestShowOverlay(context: Context) {
            val intent = Intent(context, DetoxService::class.java).apply {
                action = ACTION_SHOW_OVERLAY
            }
            runCatching { context.startService(intent) }
        }

        fun requestHideOverlayForEmergency(context: Context) {
            val intent = Intent(context, DetoxService::class.java).apply {
                action = ACTION_HIDE_OVERLAY_FOR_EMERGENCY
            }
            runCatching { context.startService(intent) }
        }

        fun startDetox(context: Context, durationMillis: Long) {
            val unlockTimestamp = System.currentTimeMillis() + durationMillis
            saveUnlockTimestamp(context, unlockTimestamp)
            clearEmergencyDialGrace()

            val serviceIntent = Intent(context, DetoxService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, serviceIntent)
            launchLockActivity(context)
        }

        fun resumeDetoxService(context: Context) {
            val serviceIntent = Intent(context, DetoxService::class.java).apply {
                action = ACTION_BRING_TO_FRONT
            }
            ContextCompat.startForegroundService(context, serviceIntent)
        }

        fun stopDetox(context: Context) {
            val appContext = context.applicationContext
            clearUnlockTimestamp(appContext)
            clearEmergencyDialGrace()

            appContext.sendBroadcast(
                Intent(ACTION_DETOX_ENDED).setPackage(appContext.packageName)
            )
            appContext.stopService(Intent(appContext, DetoxService::class.java))
        }

        fun launchLockActivity(context: Context) {
            val intent = Intent(context, LockActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                )
            }
            runCatching { context.startActivity(intent) }
        }
    }
}
