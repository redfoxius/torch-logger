package io.github.redfoxius.torchlogger

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/** The log, kept as a tab-separated file in the app's private storage. */
object EventLog {
    private const val MAX_LINES = 20_000
    private const val KEEP_LINES = 15_000

    private val lock = Any()
    private var file: File? = null
    private val _events = MutableStateFlow<List<LogEvent>>(emptyList())
    val events: StateFlow<List<LogEvent>> = _events

    fun init(context: Context) = synchronized(lock) {
        if (file != null) return
        val f = File(context.applicationContext.filesDir, "events.tsv")
        file = f
        _events.value = if (f.exists()) f.readLines().mapNotNull(LogEvent::parse) else emptyList()
    }

    fun add(context: Context, event: LogEvent) = synchronized(lock) {
        init(context)
        val f = file ?: return
        f.appendText(event.serialize() + "\n")
        var list = _events.value + event
        if (list.size > MAX_LINES) {
            list = list.takeLast(KEEP_LINES)
            f.writeText(list.joinToString("") { it.serialize() + "\n" })
        }
        _events.value = list
    }

    fun clear(context: Context) = synchronized(lock) {
        init(context)
        file?.writeText("")
        _events.value = emptyList()
    }
}

/** Builds an event with the device state attached and writes it to the log. */
fun Context.logEvent(type: EventType, cameraId: String? = null, details: String = "", durationMs: Long? = null) {
    EventLog.add(
        this,
        LogEvent(
            time = System.currentTimeMillis(),
            type = type,
            cameraId = cameraId,
            details = details,
            device = DeviceState.snapshot(this),
            durationMs = durationMs,
        ),
    )
}
