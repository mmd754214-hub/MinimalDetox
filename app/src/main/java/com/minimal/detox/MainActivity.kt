package com.minimal.detox

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var npHours: NumberPicker
    private lateinit var npMinutes: NumberPicker
    private lateinit var tvOverlayStatus: TextView
    private lateinit var tvAccessibilityStatus: TextView
    private lateinit var tvAdminStatus: TextView
    private lateinit var btnStartDetox: MaterialButton

    private var pendingDurationMillis: Long = 0L
    private var hasAskedNotificationPermission = false
    private var hasDismissedAccessibilityPrompt = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        if (pendingDurationMillis > 0L) {
            val duration = pendingDurationMillis
            pendingDurationMillis = 0L
            showStartConfirmationDialog(duration)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        npHours = findViewById(R.id.npHours)
        npMinutes = findViewById(R.id.npMinutes)
        tvOverlayStatus = findViewById(R.id.tvOverlayStatus)
        tvAccessibilityStatus = findViewById(R.id.tvAccessibilityStatus)
        tvAdminStatus = findViewById(R.id.tvAdminStatus)
        btnStartDetox = findViewById(R.id.btnStartDetox)

        setupPickers()
        setupPresets()
        setupPermissionRows()

        btnStartDetox.setOnClickListener { onStartDetoxClicked() }
    }

    override fun onResume() {
        super.onResume()

        if (DetoxService.isDetoxActive(this)) {
            DetoxService.resumeDetoxService(this)
            if (!Settings.canDrawOverlays(this)) {
                DetoxService.launchLockActivity(this)
            }
            finish()
            return
        }

        updatePermissionStatuses()
    }

    private fun setupPickers() {
        val twoDigitFormatter = NumberPicker.Formatter { value ->
            String.format(Locale.US, "%02d", value)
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

    private fun setupPermissionRows() {
        findViewById<LinearLayout>(R.id.rowPermOverlay).setOnClickListener {
            openOverlaySettings()
        }
        findViewById<LinearLayout>(R.id.rowPermAccessibility).setOnClickListener {
            showAccessibilityGuideDialog()
        }
        findViewById<LinearLayout>(R.id.rowPermAdmin).setOnClickListener {
            onDeviceAdminRowClicked()
        }
    }

    private fun setDuration(hours: Int, minutes: Int) {
        npHours.value = hours
        npMinutes.value = minutes
    }

    private fun updatePermissionStatuses() {
        val hasOverlay = Settings.canDrawOverlays(this)
        val hasAccessibility = DetoxAccessibilityService.isEnabled(this)
        val hasAdmin = DetoxDeviceAdminReceiver.isAdminActive(this)

        applyStatusBadge(tvOverlayStatus, hasOverlay, isRequired = true)
        applyStatusBadge(tvAccessibilityStatus, hasAccessibility, isRequired = true)
        applyStatusBadge(tvAdminStatus, hasAdmin, isRequired = false)
    }

    private fun applyStatusBadge(view: TextView, enabled: Boolean, isRequired: Boolean) {
        view.text = getString(if (enabled) R.string.status_on else R.string.status_off)
        val colorRes = when {
            enabled -> R.color.status_on
            isRequired -> R.color.emergency_text
            else -> R.color.text_muted
        }
        view.setTextColor(ContextCompat.getColor(this, colorRes))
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

        if (!DetoxAccessibilityService.isEnabled(this) && !hasDismissedAccessibilityPrompt) {
            showRecommendAccessibilityDialog(durationMillis)
            return
        }

        proceedToNotificationOrConfirm(durationMillis)
    }

    private fun proceedToNotificationOrConfirm(durationMillis: Long) {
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

        showStartConfirmationDialog(durationMillis)
    }

    private fun showStartConfirmationDialog(durationMillis: Long) {
        val totalMinutes = durationMillis / 60_000L
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        val formattedDuration = when {
            hours > 0L && minutes > 0L -> String.format(Locale.US, "%dh %02dm", hours, minutes)
            hours > 0L -> String.format(Locale.US, "%dh", hours)
            else -> String.format(Locale.US, "%dm", minutes)
        }

        val unlockTime = System.currentTimeMillis() + durationMillis
        val formattedUnlockTime = DateFormat.getTimeFormat(this).format(Date(unlockTime))

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.confirm_detox_title))
            .setMessage(getString(R.string.confirm_detox_message, formattedDuration, formattedUnlockTime))
            .setNegativeButton(getString(R.string.cancel), null)
            .setPositiveButton(getString(R.string.confirm_detox_continue)) { _, _ ->
                startDetoxAndFinish(durationMillis)
            }
            .show()
    }

    private fun showOverlayPermissionDialog() {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.overlay_dialog_title))
            .setMessage(getString(R.string.overlay_dialog_message))
            .setPositiveButton(getString(R.string.open_settings)) { _, _ ->
                openOverlaySettings()
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun showRecommendAccessibilityDialog(durationMillis: Long) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.start_without_accessibility_title))
            .setMessage(getString(R.string.start_without_accessibility_message))
            .setPositiveButton(getString(R.string.enable_now)) { _, _ ->
                showAccessibilityGuideDialog()
            }
            .setNeutralButton(getString(R.string.continue_anyway)) { _, _ ->
                hasDismissedAccessibilityPrompt = true
                proceedToNotificationOrConfirm(durationMillis)
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun showAccessibilityGuideDialog() {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.accessibility_dialog_title))
            .setMessage(getString(R.string.accessibility_dialog_message))
            .setPositiveButton(getString(R.string.open_accessibility)) { _, _ ->
                runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            }
            .setNeutralButton(getString(R.string.open_app_info)) { _, _ ->
                openAppInfoSettings()
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun onDeviceAdminRowClicked() {
        val dpm = getSystemService(DevicePolicyManager::class.java) ?: return
        val component = DetoxDeviceAdminReceiver.getComponentName(this)

        if (dpm.isAdminActive(component)) {
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.admin_disable_title))
                .setMessage(getString(R.string.admin_disable_message))
                .setPositiveButton(getString(R.string.disable)) { _, _ ->
                    dpm.removeActiveAdmin(component)
                    Toast.makeText(this, getString(R.string.admin_disabled_toast), Toast.LENGTH_SHORT).show()
                    updatePermissionStatuses()
                }
                .setNegativeButton(getString(R.string.cancel), null)
                .show()
        } else {
            val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, component)
                putExtra(
                    DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    getString(R.string.device_admin_explanation)
                )
            }
            runCatching { startActivity(intent) }
        }
    }

    private fun openOverlaySettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        runCatching { startActivity(intent) }
    }

    private fun openAppInfoSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:$packageName")
        )
        runCatching { startActivity(intent) }
    }

    private fun startDetoxAndFinish(durationMillis: Long) {
        DetoxService.startDetox(this, durationMillis)
        finish()
    }
}
