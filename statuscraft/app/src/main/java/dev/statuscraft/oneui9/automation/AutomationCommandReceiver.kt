package dev.statuscraft.oneui9.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Receives external automation broadcasts from Tasker, MacroDroid, Automate,
 * Tasker/Locale Action Plugins (FIRE_SETTING), and custom Live Pill action buttons.
 */
class AutomationCommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        val action = intent.action.orEmpty()

        if (action == StatusCraftAutomationContract.ACTION_RUN_TASKER_TASK) {
            val task = intent.getStringExtra(StatusCraftAutomationContract.EXTRA_TASK_NAME).orEmpty()
            val slot = intent.getStringExtra(StatusCraftAutomationContract.EXTRA_SLOT) ?: "live_pill"
            TaskerDispatcher.runTask(context, task, slot)
            return
        }

        val cmd = AutomationCommandParser.parseIntent(intent) ?: return
        val source = if (action == StatusCraftAutomationContract.ACTION_LOCALE_FIRE_SETTING) {
            "Tasker Plugin"
        } else {
            "Broadcast"
        }
        StatusCraftAutomationEngine.execute(context, cmd, source = source)
    }
}
