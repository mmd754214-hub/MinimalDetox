package com.minimal.detox

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.text.format.DateFormat
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LockActivity : AppCompatActivity() {

    private lateinit var tvCurrentTime: TextView
    private lateinit var tvCountdown: TextView
    private lateinit var btnEmergencyCall: Button

    private val handler = Handler(Looper.getMainLooper())
    private var isAllowingExit = false
    private var isOpeningDialer = false
    private var isReceiverRegistered = false
    private var pinDialog: AlertDialog? = null

    private var clockTapCount = 0
    private var lastClockTapElapsedMs = 0L

    private val detoxEndedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            if (intent?.action == DetoxService.ACTION_DETOX_ENDED) {
                isAllowingExit = true
                finish()
            }
        }
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            updateClock()

            val remainingMs = DetoxService.getRemainingMillis(this@LockActivity)
            if (remainingMs <= 0L) {
                isAllowingExit = true
                DetoxService.stopDetox(this@LockActivity)
                finish()
                return
            }

            updateCountdown(remainingMs)
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_lock)

        hideSystemBars()

        tvCurrentTime = findViewById(R.id.tvCurrentTime)
        tvCountdown = findViewById(R.id.tvCountdown)
        btnEmergencyCall = findViewById(R.id.btnEmergencyCall)

        // Block hardware/gesture back button while detox timer is active
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Intentionally blocked during active detox
            }
        })

        // Hidden Developer Safety Escape Hatch: tap live clock 10 times rapidly
        tvCurrentTime.setOnClickListener { handleSecretClockTap() }

        // Only allowed external action: open default phone dialer
        btnEmergencyCall.setOnClickListener { openEmergencyDialer() }

        ContextCompat.registerReceiver(
            this,
            detoxEndedReceiver,
            IntentFilter(DetoxService.ACTION_DETOX_ENDED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        isReceiverRegistered = true
    }

    override fun onResume() {
        super.onResume()
        DetoxService.isLockActivityForeground = true
        isOpeningDialer = false
        DetoxService.clearEmergencyDialGrace()
        hideSystemBars()

        if (!DetoxService.isDetoxActive(this)) {
            isAllowingExit = true
            DetoxService.stopDetox(this)
            finish()
            return
        }

        handler.removeCallbacks(tickRunnable)
        handler.post(tickRunnable)
    }

    override fun onPause() {
        super.onPause()
        DetoxService.isLockActivityForeground = false
        handler.removeCallbacks(tickRunnable)

        if (!isAllowingExit && !isOpeningDialer && DetoxService.isDetoxActive(this)) {
            requestBringToFront()
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!isAllowingExit && !isOpeningDialer && DetoxService.isDetoxActive(this)) {
            requestBringToFront()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemBars()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(tickRunnable)
        pinDialog?.dismiss()
        pinDialog = null
        if (isReceiverRegistered) {
            runCatching { unregisterReceiver(detoxEndedReceiver) }
            isReceiverRegistered = false
        }
        DetoxService.isLockActivityForeground = false
        super.onDestroy()
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun updateClock() {
        val pattern = if (DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm a"
        val formatted = SimpleDateFormat(pattern, Locale.getDefault()).format(Date())
        tvCurrentTime.text = formatted
    }

    private fun updateCountdown(remainingMs: Long) {
        val totalSeconds = (remainingMs + 999L) / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        tvCountdown.text = String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
    }

    private fun openEmergencyDialer() {
        isOpeningDialer = true
        DetoxService.grantEmergencyDialGrace()
        DetoxService.requestHideOverlayForEmergency(this)

        try {
            startActivity(Intent(Intent.ACTION_DIAL))
        } catch (_: ActivityNotFoundException) {
            isOpeningDialer = false
            DetoxService.clearEmergencyDialGrace()
            DetoxService.requestShowOverlay(this)
            Toast.makeText(this, getString(R.string.no_dialer_found), Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestBringToFront() {
        val intent = Intent(this, DetoxService::class.java).apply {
            action = DetoxService.ACTION_BRING_TO_FRONT
        }
        runCatching { startService(intent) }
    }

    private fun handleSecretClockTap() {
        val now = SystemClock.elapsedRealtime()
        clockTapCount = if (now - lastClockTapElapsedMs <= MAX_TAP_INTERVAL_MS) {
            clockTapCount + 1
        } else {
            1
        }
        lastClockTapElapsedMs = now

        if (clockTapCount >= REQUIRED_TAPS) {
            clockTapCount = 0
            showEscapePinDialog()
        }
    }

    private fun showEscapePinDialog() {
        if (pinDialog?.isShowing == true) return

        val pinInput = EditText(this).apply {
            hint = getString(R.string.escape_dialog_hint)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(context, R.color.text_muted))
        }

        val container = FrameLayout(this).apply {
            val horizontalPadding = (24 * resources.displayMetrics.density).toInt()
            val topPadding = (12 * resources.displayMetrics.density).toInt()
            setPadding(horizontalPadding, topPadding, horizontalPadding, 0)
            addView(pinInput)
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.escape_dialog_title))
            .setView(container)
            .setNegativeButton(getString(R.string.cancel), null)
            .setPositiveButton(getString(R.string.escape_unlock), null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val enteredPin = pinInput.text?.toString()?.trim().orEmpty()
                if (enteredPin == ESCAPE_PIN) {
                    isAllowingExit = true
                    DetoxService.stopDetox(this)
                    Toast.makeText(
                        this,
                        getString(R.string.escape_cancelled),
                        Toast.LENGTH_SHORT
                    ).show()
                    dialog.dismiss()
                    finish()
                } else {
                    pinInput.text?.clear()
                    Toast.makeText(
                        this,
                        getString(R.string.escape_wrong_pin),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        dialog.setOnDismissListener {
            pinDialog = null
            hideSystemBars()
        }

        pinDialog = dialog
        dialog.show()
    }

    companion object {
        private const val ESCAPE_PIN = "1234"
        private const val REQUIRED_TAPS = 10
        private const val MAX_TAP_INTERVAL_MS = 1500L
    }
}
