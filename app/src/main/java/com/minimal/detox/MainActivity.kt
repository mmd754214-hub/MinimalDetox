package com.minimal.detox

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.NumberPicker
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton

class MainActivity : AppCompatActivity() {

    private lateinit var npHours: NumberPicker
    private lateinit var npMinutes: NumberPicker
    private lateinit var tvPermissionStatus: TextView
    private lateinit var btnStartDetox: MaterialButton

    private var pendingDurationMillis: Long = 0L
    private var hasAskedNotificationPermission = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        if (pendingDurationMillis > 0L) {
            val duration = pendingDurationMillis
            pendingDurationMillis = 0L
            startDetoxAndFinish(duration)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        npHours = findViewById(R.id.npHours)
        npMinutes = findViewById(R.id.npMinutes)
        tvPermissionStatus = findViewById(R.id.tvPermissionStatus)
        btnStartDetox = findViewById(R.id.btnStartDetox)

        setupPickers()
        setupPresets()

        btnStartDetox.setOnClickListener { onStartDetoxClicked() }
    }

    override fun onResume() {
        super.onResume()

        if (DetoxService.isDetoxActive(this)) {
            DetoxService.resumeDetoxService(this)
            DetoxService.launchLockActivity(this)
            finish()
            return
        }

        updatePermissionStatus()
    }

    private fun setupPickers() {
        val twoDigitFormatter = NumberPicker.Formatter { value ->
            String.format("%02d", value)
        }

        npHours.apply {
            minValue = 0
            maxValue = 23
            value = 3
            wrapSelectorWheel = true
            setFormatter(twoDigitFormatter)
            descendantFocusability = NumberPicker.FOCUS_BLOCK_DESCENDANTS
        }

        npMinutes.apply {
            minValue = 0
            maxValue = 59
            value = 0
            wrapSelectorWheel = true
            setFormatter(twoDigitFormatter)
            descendantFocusability = NumberPicker.FOCUS_BLOCK_DESCENDANTS
        }
    }

    private fun setupPresets() {
        findViewById<MaterialButton>(R.id.btnPreset30m).setOnClickListener {
            setDuration(hours = 0, minutes = 30)
        }
        findViewById<MaterialButton>(R.id.btnPreset1h).setOnClickListener {
            setDuration(hours = 1, minutes = 0)
        }
        findViewById<MaterialButton>(R.id.btnPreset3h).setOnClickListener {
            setDuration(hours = 3, minutes = 0)
        }
        findViewById<MaterialButton>(R.id.btnPreset6h).setOnClickListener {
            setDuration(hours = 6, minutes = 0)
        }
    }

    private fun setDuration(hours: Int, minutes: Int) {
        npHours.value = hours
        npMinutes.value = minutes
    }

    private fun updatePermissionStatus() {
        val hasOverlay = Settings.canDrawOverlays(this)
        tvPermissionStatus.text = if (hasOverlay) {
            getString(R.string.permission_granted)
        } else {
            getString(R.string.permission_required)
        }
        tvPermissionStatus.setTextColor(
            ContextCompat.getColor(
                this,
                if (hasOverlay) R.color.text_secondary else R.color.emergency_text
            )
        )
    }

    private fun onStartDetoxClicked() {
        val totalMinutes = npHours.value * 60L + npMinutes.value
        val durationMillis = totalMinutes * 60_000L

        if (durationMillis <= 0L) {
            Toast.makeText(this, getString(R.string.invalid_duration), Toast.LENGTH_SHORT).show()
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            showOverlayPermissionDialog()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasAskedNotificationPermission &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            hasAskedNotificationPermission = true
            pendingDurationMillis = durationMillis
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }

        startDetoxAndFinish(durationMillis)
    }

    private fun showOverlayPermissionDialog() {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.overlay_dialog_title))
            .setMessage(getString(R.string.overlay_dialog_message))
            .setPositiveButton(getString(R.string.open_settings)) { _, _ ->
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun startDetoxAndFinish(durationMillis: Long) {
        DetoxService.startDetox(this, durationMillis)
        finish()
    }
}
