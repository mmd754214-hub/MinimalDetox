package com.minimal.detox

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent

class DetoxAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this

        if (DetoxService.isDetoxActive(this)) {
            DetoxService.resumeDetoxService(this)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !DetoxService.isDetoxActive(this)) return

        val type = event.eventType
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) {
            return
        }

        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) return
        if (isKeyboardPackage(pkg)) return

        if (DetoxService.isInEmergencyGrace()) {
            if (DetoxService.isAllowedEmergencyPackage(this, pkg)) {
                // Keep grace period alive while user is genuinely in the dialer or active call
                DetoxService.extendEmergencyDialGrace()
                return
            }

            // User left the dialer (e.g., pressed Home or switched apps) -> lock immediately
            DetoxService.clearEmergencyDialGrace()
            DetoxService.requestShowOverlay(this)
            if (isBlockedSystemSettings(pkg)) {
                performGlobalAction(GLOBAL_ACTION_HOME)
            }
            return
        }

        if (pkg == "com.android.systemui") {
            val cls = event.className?.toString().orEmpty()
            if (cls.contains("Shade", ignoreCase = true) ||
                cls.contains("StatusBar", ignoreCase = true) ||
                cls.contains("QuickSettings", ignoreCase = true) ||
                cls.contains("Notification", ignoreCase = true)
            ) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
                }
            }
            DetoxService.requestShowOverlay(this)
            return
        }

        // Any other foreground app/launcher/settings -> ensure overlay lock is immediately shown
        DetoxService.requestShowOverlay(this)
        if (isBlockedSystemSettings(pkg)) {
            performGlobalAction(GLOBAL_ACTION_HOME)
        }
    }

    override fun onInterrupt() {
        // No ongoing speech/feedback to interrupt
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    private fun isKeyboardPackage(pkg: String): Boolean {
        return pkg.contains("inputmethod", ignoreCase = true) ||
            pkg.contains("keyboard", ignoreCase = true) ||
            pkg.contains("honeyboard", ignoreCase = true)
    }

    private fun isBlockedSystemSettings(pkg: String): Boolean {
        return pkg == "com.android.settings" ||
            pkg.contains("packageinstaller", ignoreCase = true) ||
            pkg.contains("permissioncontroller", ignoreCase = true)
    }

    companion object {
        @Volatile
        var instance: DetoxAccessibilityService? = null

        fun isEnabled(context: Context): Boolean {
            if (instance != null) return true

            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false

            val component = ComponentName(context, DetoxAccessibilityService::class.java)
            val fullName = component.flattenToString()
            val shortName = component.flattenToShortString()

            return enabledServices.split(':')
                .any { it.equals(fullName, ignoreCase = true) || it.equals(shortName, ignoreCase = true) }
        }
    }
}
