package dev.statuscraft.oneui9.overlay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import android.provider.Settings
import dev.statuscraft.oneui9.model.ConfigStore

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_LOCKED_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        try {
            val um = context.getSystemService(Context.USER_SERVICE) as? UserManager
            if (um != null && !um.isUserUnlocked) return
            val cfg = ConfigStore.load(context)
            if (!cfg.overlayBehavior.autoStartOnBoot) return
            if (!ConfigStore.isOverlayDesired(context)) return
            if (!Settings.canDrawOverlays(context)) return
            context.startForegroundService(Intent(context, StatusBarOverlayService::class.java))
        } catch (_: Throwable) {
        }
    }
}
