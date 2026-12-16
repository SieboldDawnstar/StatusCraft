package dev.statuscraft.oneui9.automation

import android.app.Activity
import android.os.Bundle

/**
 * Transparent, headless dispatch Activity for Samsung Modes & Routines app shortcuts,
 * pinned shortcuts, NFC tags, and `statuscraft://` deep links. Executes silently and
 * finishes immediately without flashing StatusCraft Studio open.
 */
class AutomationDispatchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cmd = AutomationCommandParser.parseIntent(intent)
        if (cmd != null) {
            StatusCraftAutomationEngine.execute(
                context = this,
                command = cmd,
                source = "Routines / Shortcut"
            )
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
