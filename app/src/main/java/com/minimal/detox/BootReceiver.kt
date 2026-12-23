package com.minimal.detox

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != ACTION_QUICKBOOT_POWERON) {
            return
        }

        // Standard SharedPreferences is only available after the user unlocks the device
        val userManager = context.getSystemService(UserManager::class.java)
        if (userManager != null && !userManager.isUserUnlocked) {
            return
        }

        if (DetoxService.isDetoxActive(context)) {
            DetoxService.resumeDetoxService(context)
            DetoxService.launchLockActivity(context)
        } else if (DetoxService.getUnlockTimestamp(context) > 0L) {
            DetoxService.clearUnlockTimestamp(context)
        }
    }

    companion object {
        private const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
    }
}
