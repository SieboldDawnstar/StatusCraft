package dev.statuscraft.oneui9.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.statuscraft.oneui9.model.ConfigStore

/**
 * Non-exported receiver for internal automation actions triggered by StatusCraft's own
 * Live Pill PendingIntents so third-party apps cannot invoke Tasker tasks via StatusCraft.
 */
class InternalAutomationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        if (intent.action != StatusCraftAutomationContract.ACTION_RUN_TASKER_TASK) return
        if (!ConfigStore.isAutomationEnabled(context)) return
        val task = intent.getStringExtra(StatusCraftAutomationContract.EXTRA_TASK_NAME).orEmpty()
        val slot = intent.getStringExtra(StatusCraftAutomationContract.EXTRA_SLOT) ?: "live_pill"
        TaskerDispatcher.runTask(context, task, slot)
    }
}
