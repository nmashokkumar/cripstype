package com.crisptype.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * Restarts [CrispOverlayService] and schedules [OverlayRecoveryJobService] after a device reboot
 * or app update without requiring the user to reopen [MainActivity].
 */
class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return

        val appCtx = context.applicationContext
        val settings = SettingsStore(appCtx)
        if (!settings.overlayEnabled || !Settings.canDrawOverlays(appCtx)) return

        if (BackgroundPersistenceHelper.isAccessibilityServiceEnabled(appCtx)) {
            OverlayRecoveryJobService.schedulePeriodic(appCtx)
            CrispOverlayService.start(appCtx, allowMicForeground = false)
        }
    }
}
