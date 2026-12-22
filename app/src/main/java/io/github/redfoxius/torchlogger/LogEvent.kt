package io.github.redfoxius.torchlogger

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class EventType(val label: String) {
    TORCH_ON("Ліхтарик увімкнено"),
    TORCH_OFF("Ліхтарик вимкнено"),
    TORCH_UNAVAILABLE("Ліхтарик недоступний"),
    TORCH_STRENGTH("Яскравість ліхтарика"),
    CAMERA_BUSY("Камеру відкрито"),
    CAMERA_FREE("Камеру звільнено"),
    MARK_NO_LIGHT("Позначка: НЕ СВІТИТЬ"),
    MARK_LIGHT("Позначка: світить"),
    APP_COMMAND("Команда з застосунку"),
    APP_ERROR("Помилка команди"),
    THERMAL("Нагрів"),
    POWER_SAVE("Енергозбереження"),
    SERVICE("Стеження"),
    INFO("Інфо"),
}

/** One line of the log. [durationMs] is set on [EventType.TORCH_OFF]: how long the torch was on. */
data class LogEvent(
    val time: Long,
    val type: EventType,
    val cameraId: String?,
    val details: String,
    val device: String,
    val durationMs: Long? = null,
) {
    val isShortOn: Boolean get() = type == EventType.TORCH_OFF && durationMs != null && durationMs < SHORT_ON_MS

    /** Tab-separated, one event per line. */
    fun serialize(): String = listOf(
        time.toString(),
        type.name,
        cameraId ?: "-",
        clean(details),
        clean(device),
        durationMs?.toString() ?: "-",
    ).joinToString("\t")

    /** Human-readable line for the exported file. */
    fun toText(): String = buildString {
        append(formatTime(time, full = true)).append("  ").append(type.label)
        if (cameraId != null) append(" [камера ").append(cameraId).append(']')
        if (details.isNotEmpty()) append(" — ").append(details)
        if (device.isNotEmpty()) append("  {").append(device).append('}')
    }

    companion object {
        /** A torch that goes out sooner than this is flagged. */
        const val SHORT_ON_MS = 3_000L

        fun parse(line: String): LogEvent? {
            val parts = line.split('\t')
            if (parts.size < 6) return null
            val type = runCatching { EventType.valueOf(parts[1]) }.getOrNull() ?: return null
            return LogEvent(
                time = parts[0].toLongOrNull() ?: return null,
                type = type,
                cameraId = parts[2].takeIf { it != "-" },
                details = parts[3],
                device = parts[4],
                durationMs = parts[5].toLongOrNull(),
            )
        }

        private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

        fun formatTime(time: Long, full: Boolean): String {
            val pattern = if (full) "yyyy-MM-dd HH:mm:ss.SSS" else "dd.MM HH:mm:ss.SSS"
            return SimpleDateFormat(pattern, Locale.ROOT).format(Date(time))
        }

        fun formatSeconds(ms: Long): String = String.format(Locale.ROOT, "%.1f с", ms / 1000.0)
    }
}

/** Tracks when each camera's torch went on, to tell how long it stayed on. */
class TorchTracker {
    data class Result(val initial: Boolean, val durationMs: Long?)

    private val onSince = mutableMapOf<String, Long>()
    private val seen = mutableSetOf<String>()
    private val states = mutableMapOf<String, Boolean>()

    /** Current state per camera, and since when the torch has been on. */
    fun state(cameraId: String): Boolean? = states[cameraId]
    fun onSince(cameraId: String): Long? = onSince[cameraId]
    fun cameras(): Set<String> = states.keys

    fun update(cameraId: String, enabled: Boolean, now: Long): Result {
        val initial = seen.add(cameraId)
        states[cameraId] = enabled
        return if (enabled) {
            onSince[cameraId] = now
            Result(initial, null)
        } else {
            val since = onSince.remove(cameraId)
            Result(initial, since?.let { now - it })
        }
    }

    fun unavailable(cameraId: String) {
        onSince.remove(cameraId)
        states.remove(cameraId)
    }
}
