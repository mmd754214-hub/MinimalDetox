package com.minimal.detox

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent

class DetoxDeviceAdminReceiver : DeviceAdminReceiver() {

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence? {
        return if (DetoxService.isDetoxActive(context)) {
            context.getString(R.string.admin_disable_blocked_msg)
        } else {
            null
        }
    }

    companion object {
        fun getComponentName(context: Context): ComponentName {
            return ComponentName(context, DetoxDeviceAdminReceiver::class.java)
        }

        fun isAdminActive(context: Context): Boolean {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
                ?: return false
            return dpm.isAdminActive(getComponentName(context))
        }
    }
}
