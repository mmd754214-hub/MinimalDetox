package com.minimal.detox

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.text.format.DateFormat
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.util.Date

class DetoxService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var isMonitoring = false
    private var isReceiverRegistered = false

    private val monitorRunnable = object : Runnable {
        override fun run() {
            if (!isDetoxActive(this@DetoxService)) {
                stopDetox(this@DetoxService)
                return
            }

            bringLockActivityToFrontIfNeeded()
            handler.postDelayed(this, CHECK_INTERVAL_MS)
        }
    }

    private val userPresentReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            if (intent?.action == Intent.ACTION_USER_PRESENT) {
                bringLockActivityToFrontIfNeeded()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()

        val filter = IntentFilter(Intent.ACTION_USER_PRESENT)
        ContextCompat.registerReceiver(
            this,
            userPresentReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        isReceiverRegistered = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Always enter foreground immediately to avoid ForegroundServiceDidNotStartInTimeException
        startForegroundWithNotification()

        if (!isDetoxActive(this)) {
            clearUnlockTimestamp(this)
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        if (!isMonitoring) {
            isMonitoring = true
            handler.post(monitorRunnable)
        }

        if (intent?.action == ACTION_BRING_TO_FRONT || intent?.action == ACTION_START) {
            bringLockActivityToFrontIfNeeded()
        }

        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (isDetoxActive(this) && !isInEmergencyGrace()) {
            launchLockActivity(this)
        }
    }

    override fun onDestroy() {
        isMonitoring = false
        handler.removeCallbacks(monitorRunnable)
        if (isReceiverRegistered) {
            runCatching { unregisterReceiver(userPresentReceiver) }
            isReceiverRegistered = false
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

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
        private const val CHECK_INTERVAL_MS = 1000L
        private const val EMERGENCY_DIAL_GRACE_MS = 45_000L

        const val ACTION_START = "com.minimal.detox.action.START"
        const val ACTION_BRING_TO_FRONT = "com.minimal.detox.action.BRING_TO_FRONT"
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

        fun clearEmergencyDialGrace() {
            emergencyGraceUntilElapsedMs = 0L
        }

        fun isInEmergencyGrace(): Boolean {
            return SystemClock.elapsedRealtime() < emergencyGraceUntilElapsedMs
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
