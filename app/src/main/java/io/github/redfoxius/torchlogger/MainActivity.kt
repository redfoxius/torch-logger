package io.github.redfoxius.torchlogger

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        EventLog.init(this)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val scheme = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                    if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)
                dark -> darkColorScheme()
                else -> lightColorScheme()
            }
            MaterialTheme(colorScheme = scheme) { MainScreen() }
        }
    }
}

private val IMPORTANT = setOf(
    EventType.TORCH_ON, EventType.TORCH_OFF, EventType.TORCH_UNAVAILABLE, EventType.CAMERA_BUSY,
    EventType.MARK_NO_LIGHT, EventType.MARK_LIGHT, EventType.APP_COMMAND, EventType.APP_ERROR,
    EventType.THERMAL, EventType.SERVICE,
)

@Composable
private fun MainScreen() {
    val context = LocalContext.current
    val events by EventLog.events.collectAsStateWithLifecycle()
    val running by MonitorService.running.collectAsStateWithLifecycle()
    val torch by MonitorService.torch.collectAsStateWithLifecycle()
    var onlyImportant by remember { mutableStateOf(true) }
    var confirmClear by remember { mutableStateOf(false) }

    // Permissions and settings change outside the app, so check again on every resume.
    var resumeCount by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { resumeCount++ }
    }
    val notificationsOk = remember(resumeCount) { notificationsAllowed(context) }
    val batteryOk = remember(resumeCount) { ignoresBatteryOptimizations(context) }
    val usageOk = remember(resumeCount) { DeviceState.hasUsageAccess(context) }

    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        resumeCount++
    }

    val shown = remember(events, onlyImportant) {
        val list = if (onlyImportant) events.filter { it.type in IMPORTANT } else events
        list.asReversed()
    }

    Scaffold { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(4.dp))
                val torchText = when {
                    !running -> stringResource(R.string.status_off)
                    torch.isEmpty() -> stringResource(R.string.status_no_data)
                    else -> stringResource(
                        R.string.status_on,
                        torch.entries.joinToString(", ") { (id, s) ->
                            context.getString(
                                R.string.status_camera, id,
                                context.getString(if (s.enabled) R.string.state_on else R.string.state_off),
                            )
                        },
                    )
                }
                Text(torchText, style = MaterialTheme.typography.bodyMedium)
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    if (running) {
                        OutlinedButton(onClick = { MonitorService.stop(context) }, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.stop_monitoring))
                        }
                    } else {
                        Button(onClick = { MonitorService.start(context) }, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.start_monitoring))
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { MonitorService.mark(context, noLight = true) },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.mark_no_light_button)) }
                    OutlinedButton(
                        onClick = { MonitorService.mark(context, noLight = false) },
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.mark_light_button)) }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { setTorch(context, true) }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.torch_on_button))
                    }
                    OutlinedButton(onClick = { setTorch(context, false) }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.torch_off_button))
                    }
                }
            }
            if (!notificationsOk || !batteryOk || !usageOk) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(stringResource(R.string.settings_title), fontWeight = FontWeight.Bold)
                            if (!notificationsOk && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                Text(stringResource(R.string.notif_hint))
                                TextButton(onClick = {
                                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }) { Text(stringResource(R.string.notif_allow)) }
                            }
                            if (!batteryOk) {
                                Text(stringResource(R.string.battery_hint))
                                TextButton(onClick = { requestIgnoreBattery(context) }) {
                                    Text(stringResource(R.string.battery_allow))
                                }
                            }
                            if (!usageOk) {
                                Text(stringResource(R.string.usage_hint))
                                TextButton(onClick = {
                                    context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                                }) { Text(stringResource(R.string.usage_allow)) }
                            }
                        }
                    }
                }
            }
            item {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    FilterChip(
                        selected = onlyImportant,
                        onClick = { onlyImportant = !onlyImportant },
                        label = { Text(stringResource(R.string.only_important)) },
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { shareLog(context, events) }) { Text(stringResource(R.string.share)) }
                    TextButton(onClick = { confirmClear = true }) { Text(stringResource(R.string.clear)) }
                }
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.records, events.size), style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.weight(1f))
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        TextButton(onClick = { openLanguageSettings(context) }) { Text(stringResource(R.string.language)) }
                    }
                }
            }
            items(shown) { event -> EventRow(event) }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.clear_title)) },
            text = { Text(stringResource(R.string.clear_text)) },
            confirmButton = {
                TextButton(onClick = {
                    EventLog.clear(context)
                    confirmClear = false
                }) { Text(stringResource(R.string.clear)) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun EventRow(event: LogEvent) {
    val alert = event.type == EventType.MARK_NO_LIGHT || event.type == EventType.TORCH_UNAVAILABLE ||
        event.type == EventType.APP_ERROR || event.isShortOn
    val color = when {
        alert -> MaterialTheme.colorScheme.error
        event.type == EventType.TORCH_ON -> Color(0xFF2E7D32)
        event.type == EventType.CAMERA_BUSY -> Color(0xFFE65100)
        else -> MaterialTheme.colorScheme.onSurface
    }
    Column {
        Row {
            Text(LogEvent.formatTime(event.time, full = false), fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            if (event.cameraId != null) Text(stringResource(R.string.camera_label, event.cameraId), fontSize = 12.sp)
        }
        Text(stringResource(event.type.label), color = color, fontWeight = FontWeight.Bold)
        if (event.details.isNotEmpty()) Text(event.details, style = MaterialTheme.typography.bodyMedium)
        if (event.device.isNotEmpty()) {
            Text(event.device, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(6.dp))
        HorizontalDivider()
    }
}

private fun notificationsAllowed(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

private fun ignoresBatteryOptimizations(context: Context): Boolean =
    context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

@SuppressLint("BatteryLife")
private fun requestIgnoreBattery(context: Context) {
    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
    runCatching { context.startActivity(intent) }
        .onFailure { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
}

/** Turns the torch on or off from this app, so its own commands are easy to tell apart in the log. */
private fun setTorch(context: Context, on: Boolean) {
    val cm = context.getSystemService(CameraManager::class.java)
    val id = runCatching {
        cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
    }.getOrNull()
    if (id == null) {
        context.logEvent(EventType.APP_ERROR, details = context.getString(R.string.no_flash_camera))
        return
    }
    context.logEvent(EventType.APP_COMMAND, id, context.getString(if (on) R.string.cmd_on else R.string.cmd_off))
    try {
        cm.setTorchMode(id, on)
    } catch (e: CameraAccessException) {
        val reason = when (e.reason) {
            CameraAccessException.CAMERA_IN_USE -> context.getString(R.string.err_in_use)
            CameraAccessException.MAX_CAMERAS_IN_USE -> context.getString(R.string.err_max)
            CameraAccessException.CAMERA_DISABLED -> context.getString(R.string.err_disabled)
            CameraAccessException.CAMERA_DISCONNECTED -> context.getString(R.string.err_disconnected)
            CameraAccessException.CAMERA_ERROR -> context.getString(R.string.err_camera)
            else -> context.getString(R.string.err_code, e.reason)
        }
        context.logEvent(EventType.APP_ERROR, id, context.getString(R.string.refused, reason))
    } catch (e: Exception) {
        context.logEvent(EventType.APP_ERROR, id, context.getString(R.string.refused, "${e.javaClass.simpleName} ${e.message.orEmpty()}"))
    }
}

private fun shareLog(context: Context, events: List<LogEvent>) {
    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
    dir.listFiles()?.forEach { it.delete() }
    val stamp = LogEvent.formatTime(System.currentTimeMillis(), full = true)
        .replace(" ", "_").replace(":", "-").substringBefore('.')
    val file = File(dir, "torch-log-$stamp.txt")
    val version = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull()
    val header = buildString {
        appendLine(context.getString(R.string.export_title, version.orEmpty()))
        appendLine(
            context.getString(
                R.string.export_phone, Build.MANUFACTURER, Build.MODEL, Build.VERSION.RELEASE, Build.VERSION.SDK_INT,
            ),
        )
        appendLine(context.getString(R.string.export_build, Build.DISPLAY))
        appendLine(context.getString(R.string.records, events.size))
        appendLine()
    }
    file.writeText(header + events.joinToString("\n") { it.toText(context) } + "\n")
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_SUBJECT, file.name)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, context.getString(R.string.share_title)))
}

/** Android 13+ lets each app have its own language; this opens that screen. */
private fun openLanguageSettings(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val intent = Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.parse("package:${context.packageName}"))
    runCatching { context.startActivity(intent) }
}
