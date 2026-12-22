package io.github.redfoxius.torchlogger

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Foreground service that listens to the torch and camera callbacks while the app is closed. */
class MonitorService : Service() {

    data class TorchStatus(val enabled: Boolean, val since: Long)

    companion object {
        const val ACTION_START = "io.github.redfoxius.torchlogger.START"
        const val ACTION_STOP = "io.github.redfoxius.torchlogger.STOP"
        const val ACTION_MARK_NO_LIGHT = "io.github.redfoxius.torchlogger.MARK_NO_LIGHT"
        const val ACTION_MARK_LIGHT = "io.github.redfoxius.torchlogger.MARK_LIGHT"
        private const val CHANNEL = "monitor"
        private const val NOTIFICATION_ID = 1
        private const val PREFS = "settings"
        private const val KEY_MONITORING = "monitoring"

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running

        private val _torch = MutableStateFlow<Map<String, TorchStatus>>(emptyMap())
        /** What the system last reported for each camera's torch, while the service runs. */
        val torch: StateFlow<Map<String, TorchStatus>> = _torch

        fun start(context: Context) {
            setWanted(context, true)
            ContextCompat.startForegroundService(
                context,
                Intent(context, MonitorService::class.java).setAction(ACTION_START),
            )
        }

        fun stop(context: Context) {
            setWanted(context, false)
            context.startService(Intent(context, MonitorService::class.java).setAction(ACTION_STOP))
        }

        fun isWanted(context: Context) =
            context.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_MONITORING, false)

        private fun setWanted(context: Context, wanted: Boolean) =
            context.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_MONITORING, wanted).apply()

        /** Records a manual mark, with what the system says about the torch right now. */
        fun mark(context: Context, noLight: Boolean) {
            val now = System.currentTimeMillis()
            val details = if (!_running.value) {
                context.getString(R.string.mark_unknown)
            } else if (_torch.value.isEmpty()) {
                context.getString(R.string.mark_no_reports)
            } else {
                _torch.value.entries.joinToString("; ") { (id, s) ->
                    val state = context.getString(if (s.enabled) R.string.state_on else R.string.state_off)
                    context.getString(R.string.mark_state, id, state, LogEvent.formatSeconds(context, now - s.since))
                }
            }
            context.logEvent(if (noLight) EventType.MARK_NO_LIGHT else EventType.MARK_LIGHT, details = details)
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val tracker = TorchTracker()
    private val seenCameras = mutableSetOf<String>()
    private lateinit var cameraManager: CameraManager
    private var registered = false

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            val now = System.currentTimeMillis()
            val result = tracker.update(cameraId, enabled, now)
            publishTorch()
            val notes = mutableListOf<String>()
            if (result.initial) notes += getString(R.string.initial_state)
            if (enabled) {
                strength(cameraId)?.let { notes += it }
                logEvent(EventType.TORCH_ON, cameraId, notes.joinToString(" · "))
            } else {
                val d = result.durationMs
                if (d != null) {
                    notes += getString(R.string.was_on_for, LogEvent.formatSeconds(this@MonitorService, d))
                    if (d < LogEvent.SHORT_ON_MS) notes += getString(R.string.short_flag)
                }
                logEvent(EventType.TORCH_OFF, cameraId, notes.joinToString(" · "), d)
            }
            updateNotification()
        }

        override fun onTorchModeUnavailable(cameraId: String) {
            tracker.unavailable(cameraId)
            publishTorch()
            val notes = mutableListOf(getString(R.string.unavailable_reason))
            DeviceState.foregroundApp(this@MonitorService)?.let { notes += getString(R.string.foreground_app, it) }
            logEvent(EventType.TORCH_UNAVAILABLE, cameraId, notes.joinToString(" · "))
            updateNotification()
        }

        override fun onTorchStrengthLevelChanged(cameraId: String, newStrengthLevel: Int) {
            logEvent(EventType.TORCH_STRENGTH, cameraId, getString(R.string.strength_level, newStrengthLevel))
        }
    }

    private val availabilityCallback = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(cameraId: String) {
            // The first callback for each camera only reports its current state.
            if (seenCameras.add(cameraId)) return
            logEvent(EventType.CAMERA_FREE, cameraId, describeCamera(cameraId))
        }

        override fun onCameraUnavailable(cameraId: String) {
            val notes = mutableListOf(describeCamera(cameraId))
            if (seenCameras.add(cameraId)) notes += getString(R.string.initial_state)
            DeviceState.foregroundApp(this@MonitorService)?.let { notes += getString(R.string.foreground_app, it) }
            logEvent(EventType.CAMERA_BUSY, cameraId, notes.joinToString(" · "))
        }
    }

    private var thermalListener: Any? = null

    private val powerSaveReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val on = getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
            logEvent(EventType.POWER_SAVE, details = getString(if (on) R.string.state_on else R.string.state_off))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        cameraManager = getSystemService(CameraManager::class.java)
        createChannel()
        goForeground()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_MARK_NO_LIGHT, ACTION_MARK_LIGHT -> {
                mark(this, intent.action == ACTION_MARK_NO_LIGHT)
                Toast.makeText(this, R.string.mark_saved, Toast.LENGTH_SHORT).show()
            }
        }
        if (!registered) {
            registered = true
            // A null intent means the system restarted the service after killing it.
            logEvent(
                EventType.SERVICE,
                details = getString(if (intent == null) R.string.service_restarted else R.string.service_started),
            )
            logCameras()
            cameraManager.registerTorchCallback(torchCallback, handler)
            cameraManager.registerAvailabilityCallback(availabilityCallback, handler)
            registerThermal()
            ContextCompat.registerReceiver(
                this,
                powerSaveReceiver,
                IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            _running.value = true
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (registered) {
            cameraManager.unregisterTorchCallback(torchCallback)
            cameraManager.unregisterAvailabilityCallback(availabilityCallback)
            unregisterThermal()
            unregisterReceiver(powerSaveReceiver)
            logEvent(EventType.SERVICE, details = getString(R.string.service_stopped))
        }
        _running.value = false
        _torch.value = emptyMap()
        super.onDestroy()
    }

    private fun publishTorch() {
        _torch.value = tracker.cameras().associateWith { id ->
            TorchStatus(tracker.state(id) == true, tracker.onSince(id) ?: System.currentTimeMillis())
        }
    }

    private fun strength(cameraId: String): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        return runCatching {
            val max = cameraManager.getCameraCharacteristics(cameraId)
                .get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
            getString(R.string.brightness, cameraManager.getTorchStrengthLevel(cameraId), max)
        }.getOrNull()
    }

    private fun describeCamera(cameraId: String): String = runCatching {
        val c = cameraManager.getCameraCharacteristics(cameraId)
        val facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
            CameraCharacteristics.LENS_FACING_BACK -> R.string.facing_back
            CameraCharacteristics.LENS_FACING_FRONT -> R.string.facing_front
            CameraCharacteristics.LENS_FACING_EXTERNAL -> R.string.facing_external
            else -> R.string.facing_unknown
        }
        val flash = if (c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true) R.string.with_flash else R.string.without_flash
        getString(R.string.camera_desc, getString(facing), getString(flash))
    }.getOrDefault(getString(R.string.camera_info_unavailable))

    private fun logCameras() {
        val ids = runCatching { cameraManager.cameraIdList.toList() }.getOrDefault(emptyList())
        val list = ids.joinToString("; ") { id -> "$id: ${describeCamera(id)}" }
        logEvent(EventType.INFO, details = getString(R.string.cameras_list, list.ifEmpty { getString(R.string.cameras_none) }))
    }

    private fun registerThermal() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val pm = getSystemService(PowerManager::class.java) ?: return
        val listener = PowerManager.OnThermalStatusChangedListener { status ->
            logEvent(EventType.THERMAL, details = DeviceState.thermalName(this, status))
        }
        pm.addThermalStatusListener(ContextCompat.getMainExecutor(this), listener)
        thermalListener = listener
    }

    private fun unregisterThermal() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val listener = thermalListener as? PowerManager.OnThermalStatusChangedListener ?: return
        getSystemService(PowerManager::class.java)?.removeThermalStatusListener(listener)
        thermalListener = null
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW)
        channel.setShowBadge(false)
        nm.createNotificationChannel(channel)
    }

    private fun goForeground() {
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
    }

    private fun updateNotification() {
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification()) }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val state = tracker.cameras().let { ids ->
            if (ids.isEmpty()) getString(R.string.notif_no_data)
            else ids.joinToString(", ") { id ->
                getString(if (tracker.state(id) == true) R.string.notif_torch_on else R.string.notif_torch_off)
            }
        }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_torch)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text, state))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(action(getString(R.string.action_no_light), ACTION_MARK_NO_LIGHT, 1))
            .addAction(action(getString(R.string.action_light), ACTION_MARK_LIGHT, 2))
            .build()
    }

    private fun action(title: String, action: String, code: Int): Notification.Action {
        val pi = PendingIntent.getService(
            this, code,
            Intent(this, MonitorService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Action.Builder(null as android.graphics.drawable.Icon?, title, pi).build()
    }
}
