package io.github.redfoxius.torchlogger

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Starts watching again after a reboot or an app update, if it was on. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (!MonitorService.isWanted(context)) return
        if (action == Intent.ACTION_BOOT_COMPLETED) context.logEvent(EventType.INFO, details = "телефон увімкнено")
        runCatching { MonitorService.start(context) }
            .onFailure { context.logEvent(EventType.SERVICE, details = "не вдалося запустити: ${it.message}") }
    }
}
