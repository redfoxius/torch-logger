package io.github.redfoxius.torchlogger

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.Process

object DeviceState {
    /** Battery, temperature and power state, as one short line. */
    fun snapshot(context: Context): String {
        val parts = mutableListOf<String>()
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (battery != null) {
            val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            if (level >= 0) parts += context.getString(R.string.battery_level, level * 100 / scale)
            val temp = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            if (temp != Int.MIN_VALUE) parts += context.getString(R.string.temperature, temp / 10.0)
            val mv = battery.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)
            if (mv > 0) parts += context.getString(R.string.voltage, mv)
            parts += context.getString(
                when (battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)) {
                    BatteryManager.BATTERY_PLUGGED_AC -> R.string.charging_ac
                    BatteryManager.BATTERY_PLUGGED_USB -> R.string.charging_usb
                    BatteryManager.BATTERY_PLUGGED_WIRELESS -> R.string.charging_wireless
                    0 -> R.string.on_battery
                    else -> R.string.charging
                },
            )
        }
        val pm = context.getSystemService(PowerManager::class.java)
        if (pm != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                parts += context.getString(R.string.thermal_label, thermalName(context, pm.currentThermalStatus))
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val headroom = pm.getThermalHeadroom(0)
                if (!headroom.isNaN()) parts += context.getString(R.string.headroom, headroom)
            }
            if (pm.isPowerSaveMode) parts += context.getString(R.string.power_save)
            parts += context.getString(if (pm.isInteractive) R.string.screen_on else R.string.screen_off)
        }
        return parts.joinToString(" · ")
    }

    fun thermalName(context: Context, status: Int): String = when (status) {
        0 -> context.getString(R.string.thermal_none)
        1 -> context.getString(R.string.thermal_light)
        2 -> context.getString(R.string.thermal_moderate)
        3 -> context.getString(R.string.thermal_severe)
        4 -> context.getString(R.string.thermal_critical)
        5 -> context.getString(R.string.thermal_emergency)
        6 -> context.getString(R.string.thermal_shutdown)
        else -> context.getString(R.string.thermal_unknown, status)
    }

    fun hasUsageAccess(context: Context): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /**
     * The app that most recently came to the front, if usage access is granted.
     * Android doesn't tell other apps who opened the camera, so this is only a hint.
     */
    fun foregroundApp(context: Context): String? {
        if (!hasUsageAccess(context)) return null
        val usm = context.getSystemService(UsageStatsManager::class.java) ?: return null
        val end = System.currentTimeMillis()
        val events = usm.queryEvents(end - 10 * 60_000, end)
        val event = UsageEvents.Event()
        var last: String? = null
        @Suppress("DEPRECATION")
        val resumed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            UsageEvents.Event.ACTIVITY_RESUMED
        } else {
            UsageEvents.Event.MOVE_TO_FOREGROUND
        }
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == resumed) last = event.packageName
        }
        return last
    }
}
