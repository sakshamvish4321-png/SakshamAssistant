package com.cailin.assistant.tools

import android.accessibilityservice.AccessibilityService
import android.Manifest
import android.app.KeyguardManager
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.cailin.assistant.agent.AutonomousAgentEngine
import com.cailin.assistant.agent.WorkflowAndSchedulerStore
import com.cailin.assistant.assistant.CalculatorEngine
import com.cailin.assistant.assistant.CalendarHelper
import com.cailin.assistant.assistant.CallNotesStore
import com.cailin.assistant.assistant.MessageDraftStore
import com.cailin.assistant.call.CallStateManager
import com.cailin.assistant.call.ContactsHelper
import com.cailin.assistant.callscreening.AiCallScreeningClient
import com.cailin.assistant.callscreening.AiCallScreeningStore
import com.cailin.assistant.data.CailinConstants
import com.cailin.assistant.data.CailinPreferences
import com.cailin.assistant.data.ChatHistoryStore
import com.cailin.assistant.data.CommandActionType
import com.cailin.assistant.data.LlmProviderStore
import com.cailin.assistant.data.MemoryStore
import com.cailin.assistant.data.PersonalizationStore
import com.cailin.assistant.data.SecurityStore
import com.cailin.assistant.service.CailinAccessibilityService
import com.cailin.assistant.service.CailinNotificationListener
import com.cailin.assistant.system.ClipboardHelper
import com.cailin.assistant.system.FileSearchHelper
import com.cailin.assistant.system.ReminderStore
import com.cailin.assistant.web.WebIntelligenceClient
import kotlinx.coroutines.runBlocking
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Direct Android tools that avoid unnecessary screen taps and provide
 * full device control alongside Voice Match unlock.
 */
class DirectTools(
    private val context: Context,
    private val preferences: CailinPreferences,
    private val securityStore: SecurityStore,
    private val memoryStore: MemoryStore,
    private val personalizationStore: PersonalizationStore,
    private val chatHistoryStore: ChatHistoryStore,
    private val reminderStore: ReminderStore,
    private val workflowStore: WorkflowAndSchedulerStore,
    private val agentEngineProvider: () -> AutonomousAgentEngine,
    private val webClient: WebIntelligenceClient,
    private val unlockHelper: DeviceUnlockHelper,
    private val recentPcmProvider: () -> ByteArray,
    private val callStateManager: CallStateManager,
    private val callNotesStore: CallNotesStore,
    private val messageDraftStore: MessageDraftStore,
    private val aiCallScreeningStore: AiCallScreeningStore? = null,
    private val aiCallScreeningClient: AiCallScreeningClient? = null,
    private val llmProviderStore: LlmProviderStore? = null
) {
    private val confirmedNumbers = ConcurrentHashMap.newKeySet<String>()
    private val confirmedSmsTargets = ConcurrentHashMap.newKeySet<String>()

    private data class CachedLauncherApp(
        val label: String,
        val packageName: String
    )

    @Volatile
    private var cachedApps: List<CachedLauncherApp> = emptyList()

    @Volatile
    private var cachedAppsAtMs: Long = 0L

    private fun getLauncherApps(): List<CachedLauncherApp> {
        val now = System.currentTimeMillis()
        val existing = cachedApps
        if (existing.isNotEmpty() && now - cachedAppsAtMs < 30_000L) {
            return existing
        }
        val pm = context.packageManager
        val launchIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val loaded = pm.queryIntentActivities(launchIntent, 0)
            .mapNotNull { info ->
                val pkg = info.activityInfo.packageName
                val label = info.loadLabel(pm).toString().trim()
                if (label.isEmpty()) null else CachedLauncherApp(label, pkg)
            }
            .distinctBy { "${it.packageName}:${it.label.lowercase()}" }
        cachedApps = loaded
        cachedAppsAtMs = now
        return loaded
    }

    fun openApp(appName: String): JsonObject {
        val clean = appName.trim()
        if (clean.isEmpty()) return err("invalid_app", "Provide an app name.")
        if (BlockedApps.isBlockedAppName(clean)) {
            return err("blocked_app", "Tell the user to open banking/payment/auth apps themselves.")
        }

        val candidates = getLauncherApps()
        val match = candidates.firstOrNull { it.label.equals(clean, ignoreCase = true) }
            ?: candidates.firstOrNull { it.label.contains(clean, ignoreCase = true) }
            ?: return err("app_not_found", "Could not find an installed app matching '$clean'.")

        val pkg = match.packageName
        if (BlockedApps.isBlockedPackage(pkg)) {
            return err("blocked_app", "Tell the user to open banking/payment/auth apps themselves.")
        }

        val intent = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return err("app_not_found", "No launch activity for '$clean'.")

        return runCatching {
            context.startActivity(intent)
            ok("opened ${match.label}")
        }.getOrElse { err("open_failed", "Could not launch '$clean'.") }
    }

    fun listApps(query: String): JsonObject {
        val filter = query.trim().lowercase()
        val names = getLauncherApps()
            .asSequence()
            .filter { !BlockedApps.isBlockedPackage(it.packageName) && !BlockedApps.isBlockedAppName(it.label) }
            .map { it.label }
            .distinct()
            .filter { filter.isEmpty() || it.lowercase().contains(filter) }
            .sorted()
            .take(40)
            .toList()

        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("count", names.size)
            add("apps", JsonArray().apply { names.forEach { add(it) } })
        }
    }

    fun openUrl(url: String): JsonObject {
        val trimmed = url.trim()
        val uri = runCatching { Uri.parse(trimmed) }.getOrNull()
        val scheme = uri?.scheme?.lowercase().orEmpty()
        if (uri == null || (scheme != "http" && scheme != "https")) {
            return err("invalid_url", "Only http or https URLs are supported.")
        }
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            ok("opened url")
        }.getOrElse { err("open_failed", "No browser available for that URL.") }
    }

    fun searchWeb(query: String): JsonObject {
        val clean = query.trim()
        if (clean.isEmpty()) return err("invalid_query", "Provide a search query.")
        val url = "https://www.google.com/search?q=${Uri.encode(clean)}"
        return openUrl(url)
    }

    fun openSettings(section: String): JsonObject {
        val key = section.trim().lowercase()
        val action = when (key) {
            "", "main", "settings" -> Settings.ACTION_SETTINGS
            "wifi", "wi-fi" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Settings.Panel.ACTION_WIFI
            } else {
                Settings.ACTION_WIFI_SETTINGS
            }
            "internet", "mobile_data", "data" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Settings.Panel.ACTION_INTERNET_CONNECTIVITY
            } else {
                Settings.ACTION_WIRELESS_SETTINGS
            }
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "hotspot", "tether" -> Settings.ACTION_WIRELESS_SETTINGS
            "airplane" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            "display", "brightness" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound", "ringer" -> Settings.ACTION_SOUND_SETTINGS
            "volume" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Settings.Panel.ACTION_VOLUME
            } else {
                Settings.ACTION_SOUND_SETTINGS
            }
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
            "location", "gps" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "apps", "applications" -> Settings.ACTION_APPLICATION_SETTINGS
            "notifications" -> Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "security" -> Settings.ACTION_SECURITY_SETTINGS
            "date", "time", "date_time" -> Settings.ACTION_DATE_SETTINGS
            "language" -> Settings.ACTION_LOCALE_SETTINGS
            "developer" -> Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }

        val intent = Intent(action).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            ok("opened ${key.ifEmpty { "main" }} settings")
        }.getOrElse {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                ok("opened settings")
            }.getOrElse {
                err("settings_failed", "Could not open settings screen.")
            }
        }
    }

    fun getDeviceStatus(): JsonObject {
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val ringerMode = when (audio.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "silent"
            AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
            else -> "normal"
        }
        fun streamPct(stream: Int): Int {
            val max = audio.getStreamMaxVolume(stream).coerceAtLeast(1)
            return (audio.getStreamVolume(stream) * 100) / max
        }

        val wifiEnabled = runCatching {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            wm.isWifiEnabled
        }.getOrNull()

        val bluetoothEnabled = runCatching {
            val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
            val adapter: BluetoothAdapter? = bm.adapter
            adapter?.isEnabled
        }.getOrNull()

        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val foregroundPkg = CailinAccessibilityService.instance?.foregroundPackage.orEmpty()

        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("battery_percent", batteryPct)
            addProperty("charging", charging)
            addProperty("ringer_mode", ringerMode)
            addProperty("volume_media_pct", streamPct(AudioManager.STREAM_MUSIC))
            addProperty("volume_ring_pct", streamPct(AudioManager.STREAM_RING))
            addProperty("volume_alarm_pct", streamPct(AudioManager.STREAM_ALARM))
            if (wifiEnabled != null) addProperty("wifi_enabled", wifiEnabled)
            if (bluetoothEnabled != null) addProperty("bluetooth_enabled", bluetoothEnabled)
            addProperty("screen_locked", km.isKeyguardLocked)
            addProperty("device_secure", km.isDeviceSecure)
            addProperty("accessibility_connected", CailinAccessibilityService.isConnected())
            addProperty("voice_match_enrolled", unlockHelper.isVoicePrintEnrolled())
            addProperty("voice_match_unlock_enabled", unlockHelper.isVoiceMatchUnlockEnabled())
            addProperty("foreground_package", foregroundPkg)
        }
    }

    fun setRingerMode(mode: String, userConfirmed: Boolean = false): JsonObject {
        if (securityStore.current().confirmSystemActions && !userConfirmed) {
            return err(
                "needs_confirmation",
                "Ask the user to confirm changing ringer mode to '$mode' before passing user_confirmed=true."
            )
        }
        val target = when (mode.trim().lowercase()) {
            "normal", "ring", "sound" -> AudioManager.RINGER_MODE_NORMAL
            "vibrate" -> AudioManager.RINGER_MODE_VIBRATE
            "silent", "mute", "dnd" -> AudioManager.RINGER_MODE_SILENT
            else -> return err("invalid_mode", "Use normal, vibrate, or silent.")
        }

        if (target == AudioManager.RINGER_MODE_SILENT) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (!nm.isNotificationPolicyAccessGranted) {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
                return err(
                    "needs_dnd_permission",
                    "Opened Do Not Disturb access settings. Ask the user to allow Cailin, or use vibrate mode."
                )
            }
        }

        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return runCatching {
            audio.ringerMode = target
            ok("ringer mode set to ${mode.trim().lowercase()}")
        }.getOrElse {
            err("ringer_failed", "Could not change ringer mode on this device.")
        }
    }

    fun setBrightness(percent: Int?, auto: Boolean?, userConfirmed: Boolean = false): JsonObject {
        if (securityStore.current().confirmSystemActions && !userConfirmed) {
            return err(
                "needs_confirmation",
                "Ask the user to confirm changing screen brightness before passing user_confirmed=true."
            )
        }
        if (!Settings.System.canWrite(context)) {
            runCatching {
                val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }
            return err(
                "needs_write_settings",
                "Opened Modify System Settings for Cailin. Ask user to allow it, or open quick_settings to adjust the brightness slider."
            )
        }

        val resolver = context.contentResolver
        return runCatching {
            if (auto == true) {
                Settings.System.putInt(
                    resolver,
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                )
                return@runCatching ok("auto brightness on")
            }
            if (auto == false || percent != null) {
                Settings.System.putInt(
                    resolver,
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                )
            }
            if (percent != null) {
                val pct = percent.coerceIn(5, 100)
                val value = ((pct / 100f) * 255f).toInt().coerceIn(10, 255)
                Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, value)
                ok("brightness set to $pct%")
            } else {
                ok("auto brightness off")
            }
        }.getOrElse {
            err("brightness_failed", "Could not change brightness.")
        }
    }

    fun unlockDevice(): JsonObject {
        val outcome = unlockHelper.attemptUnlock(recentPcmProvider(), allowPromptFallback = true)
        return JsonObject().apply {
            addProperty("ok", outcome.ok)
            addProperty("unlocked", outcome.unlocked)
            addProperty("voice_matched", outcome.voiceMatched)
            addProperty("score", outcome.score)
            addProperty("awaiting_secure_lock", outcome.awaitingSecureLock)
            addProperty("screen_awake", outcome.screenAwake)
            if (outcome.error.isNotEmpty()) addProperty("error", outcome.error)
            addProperty("message", outcome.message)
        }
    }

    fun wakeScreen(mode: String): JsonObject {
        val clean = mode.trim().lowercase()
        val assist = clean == "wake_and_assist" || clean == "assist"
        val res = unlockHelper.wakeScreen(openLockscreenAssist = assist)
        return JsonObject().apply {
            addProperty("ok", res.ok)
            addProperty("screen_awake", res.screenAwake)
            addProperty("screen_locked", res.isLocked)
            addProperty("message", res.message)
        }
    }

    fun takeScreenshot(): JsonObject {
        val service = CailinAccessibilityService.instance
            ?: return err("accessibility_off", "Turn on Cailin Accessibility in settings to take a screenshot.")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return err("unsupported", "Screenshot global action requires Android 9+.")
        }
        val ok = runCatching {
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
        }.getOrDefault(false)
        return if (ok) ok("screenshot captured") else err("screenshot_failed", "Could not take screenshot.")
    }

    fun openCamera(mode: String): JsonObject {
        val clean = mode.trim().lowercase()
        val action = if (clean == "video") {
            MediaStore.INTENT_ACTION_VIDEO_CAMERA
        } else {
            MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA
        }
        val intent = Intent(action).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (clean == "selfie") {
                putExtra("android.intent.extras.CAMERA_FACING", 1)
                putExtra("android.intent.extras.LENS_FACING_FRONT", 1)
                putExtra("android.intent.extra.USE_FRONT_CAMERA", true)
            }
        }
        return runCatching {
            context.startActivity(intent)
            ok("opened $clean camera")
        }.getOrElse {
            err("camera_failed", "Could not launch camera.")
        }
    }

    fun setAiCallScreening(enabled: Boolean, customInstructions: String): JsonObject {
        val store = aiCallScreeningStore ?: return err("unavailable", "Call screening store unavailable.")
        store.updateSettings { cur ->
            cur.copy(
                enabled = enabled,
                customInstructions = if (customInstructions.isNotBlank()) customInstructions else cur.customInstructions
            )
        }
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("enabled", enabled)
            addProperty("message", if (enabled) "AI call screening turned on for unknown numbers" else "AI call screening turned off")
        }
    }

    fun getScreenedCalls(
        limit: Int,
        query: String = "",
        onlyUnread: Boolean = false
    ): JsonObject {
        val store = aiCallScreeningStore ?: return err("unavailable", "Call screening store unavailable.")
        val q = query.trim().lowercase()
        val timeFmt = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())
        val all = store.records.value
        val filtered = all.filter { rec ->
            if (onlyUnread && !rec.unread) return@filter false
            if (q.isBlank()) return@filter true
            rec.callerName.lowercase().contains(q) ||
                rec.callerNumber.lowercase().contains(q) ||
                rec.tag.label.lowercase().contains(q) ||
                rec.reasonSummary.lowercase().contains(q) ||
                rec.transcript.any { it.text.lowercase().contains(q) }
        }.take(limit.coerceIn(1, 20))

        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("total_stored", all.size)
            addProperty("unread_count", all.count { it.unread })
            addProperty("count", filtered.size)
            add("calls", JsonArray().apply {
                filtered.forEach { rec ->
                    val whenText = timeFmt.format(Date(rec.startedAtMs))
                    val snippet = rec.transcript
                        .filter { it.speaker == "caller" }
                        .take(3)
                        .joinToString(" | ") { it.text }
                        .take(180)
                    add(
                        "${rec.bestTitle()} (${rec.callerNumber.ifBlank { "no number" }}) " +
                            "at $whenText [${rec.tag.label}, ${rec.durationSec}s]: " +
                            "${rec.reasonSummary.ifBlank { "No summary" }}" +
                            if (snippet.isNotBlank()) " | Caller said: $snippet" else ""
                    )
                }
            })
        }
    }

    fun sendCallQuickReply(text: String): JsonObject {
        val client = aiCallScreeningClient ?: return err("unavailable", "Screening client unavailable.")
        val live = client.liveState.value
        if (!live.isLive) return err("no_active_screening", "No active AI call screening session right now.")
        client.sendQuickReply(text)
        return ok("sent quick reply: $text")
    }

    fun takeoverScreenedCall(): JsonObject {
        val client = aiCallScreeningClient ?: return err("unavailable", "Screening client unavailable.")
        val live = client.liveState.value
        if (!live.isLive) return err("no_active_screening", "No active AI call screening session right now.")
        client.requestTakeover()
        return ok("requested call takeover to your phone")
    }

    fun mediaControl(action: String): JsonObject {
        val keyCode = when (action.lowercase()) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "toggle" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> return err("invalid_action", "Use play, pause, toggle, next, previous, or stop.")
        }
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        return ok("media $action")
    }

    fun setVolume(percent: Int?, direction: String?): JsonObject {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        when {
            percent != null -> {
                val target = ((percent.coerceIn(0, 100) / 100f) * max).toInt()
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            }
            direction.equals("up", ignoreCase = true) -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
            }
            direction.equals("down", ignoreCase = true) -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
            }
            direction.equals("mute", ignoreCase = true) -> {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
            }
            else -> return err("invalid_volume", "Provide percent (0-100) or direction (up/down/mute).")
        }
        val currentPct = (audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100) / max
        return ok("volume $currentPct%")
    }

    fun setFlashlight(on: Boolean): JsonObject {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val cameraId = cm.cameraIdList.firstOrNull { id ->
            runCatching {
                val chars = cm.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                hasFlash && facing == CameraCharacteristics.LENS_FACING_BACK
            }.getOrDefault(false)
        } ?: return err("no_flash", "No rear flashlight found on this device.")

        return runCatching {
            cm.setTorchMode(cameraId, on)
            ok(if (on) "flashlight on" else "flashlight off")
        }.getOrElse { err("flash_failed", "Could not toggle flashlight.") }
    }

    fun setAlarm(hour: Int, minute: Int, label: String): JsonObject {
        if (hour !in 0..23 || minute !in 0..59) {
            return err("invalid_time", "Hour must be 0-23 and minute 0-59.")
        }
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label.trim())
        }
        return runCatching {
            context.startActivity(intent)
            ok("alarm set")
        }.getOrElse { err("alarm_failed", "Could not set alarm.") }
    }

    fun setTimer(seconds: Int, label: String): JsonObject {
        if (seconds <= 0) return err("invalid_duration", "Timer seconds must be positive.")
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label.trim())
        }
        return runCatching {
            context.startActivity(intent)
            ok("timer set")
        }.getOrElse { err("timer_failed", "Could not set timer.") }
    }

    fun callContact(name: String, userConfirmed: Boolean): JsonObject {
        val target = name.trim()
        if (target.isEmpty()) return err("invalid_contact", "Provide a contact name or number.")

        val needed = arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)
        val hasAll = needed.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        if (!hasAll) {
            val granted = PermissionProxyActivity.requestBlocking(context, needed)
            if (!granted) {
                return err("permission_denied", "Ask the user to allow Contacts and Phone permissions.")
            }
        }

        val resolved = resolvePhoneNumber(target)
            ?: return err("contact_not_found", "Could not find a matching contact for '$target'.")

        val normalizedKey = resolved.second.filter { it.isDigit() }
        if (securityStore.current().confirmCalls && !userConfirmed && normalizedKey !in confirmedNumbers) {
            return err(
                "needs_confirmation",
                "Ask the user to confirm calling ${resolved.first} before passing user_confirmed=true."
            )
        }
        confirmedNumbers.add(normalizedKey)

        val callResult = callStateManager.placeOutgoingCall(resolved.second, resolved.first)
        return if (callResult.ok) {
            ok(callResult.message)
        } else {
            err(callResult.errorCode.ifBlank { "call_failed" }, callResult.message)
        }
    }

    fun sendSms(recipient: String, message: String, userConfirmed: Boolean): JsonObject {
        val target = recipient.trim()
        val body = message.trim()
        if (target.isEmpty() || body.isEmpty()) {
            return err("invalid_sms", "Provide both recipient and message text.")
        }
        if (BlockedApps.containsLuhnCardNumber(body)) {
            return err("blocked_text", "Never include card numbers in messages.")
        }

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            PermissionProxyActivity.requestBlocking(context, arrayOf(Manifest.permission.READ_CONTACTS))
        }

        val resolved = resolvePhoneNumber(target)
            ?: return err("contact_not_found", "Could not find a matching contact for '$target'.")

        val normalizedKey = resolved.second.filter { it.isDigit() }
        if (securityStore.current().confirmMessages && !userConfirmed && normalizedKey !in confirmedSmsTargets) {
            return err(
                "needs_confirmation",
                "Ask the user to confirm texting ${resolved.first} before passing user_confirmed=true."
            )
        }
        confirmedSmsTargets.add(normalizedKey)

        val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(resolved.second)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra("sms_body", body)
        }
        return runCatching {
            context.startActivity(smsIntent)
            ok("opened message draft to ${resolved.first}")
        }.getOrElse { err("sms_failed", "Could not open messaging app.") }
    }

    fun setVoice(name: String, onVoiceSwitchRequested: (String) -> Unit): JsonObject {
        val canonical = CailinConstants.ALL_VOICES.firstOrNull {
            it.equals(name.trim(), ignoreCase = true)
        } ?: return err(
            "invalid_voice",
            "Supported voices: ${CailinConstants.ALL_VOICES.joinToString(", ")}"
        )
        preferences.setVoice(canonical)
        onVoiceSwitchRequested(canonical)
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("voice", canonical)
        }
    }

    fun setGeminiModel(target: String, model: String): JsonObject {
        val store = llmProviderStore ?: return err("unavailable", "Model store unavailable.")
        val cleanModel = model.trim()
        if (cleanModel.isEmpty()) return err("invalid_model", "Provide a Gemini model ID.")
        val cur = store.current()
        return when (target.trim().lowercase()) {
            "live", "voice" -> {
                store.setGeminiLiveModel(cleanModel)
                val resolved = store.current().effectiveGeminiLiveModel()
                ok("Gemini Live model updated to $resolved (applies on next voice session)")
            }
            "reasoning", "pro" -> {
                store.setGeminiModels(cur.geminiFastModel, cleanModel)
                ok("Gemini reasoning model updated to ${store.current().geminiReasoningModel}")
            }
            else -> {
                store.setGeminiModels(cleanModel, cur.geminiReasoningModel)
                ok("Gemini fast model updated to ${store.current().geminiFastModel}")
            }
        }
    }

    fun saveMemory(fact: String, category: String): JsonObject {
        val sec = securityStore.current()
        if (sec.privateMode) {
            return err("private_mode", "Private Conversation Mode is active; nothing was saved.")
        }
        if (!sec.autoMemoryEnabled) {
            return err("memory_disabled", "Memory saving is turned off in Security & Privacy settings.")
        }
        val entry = memoryStore.addMemory(fact, category)
            ?: return err("invalid_memory", "Provide a non-empty fact to remember.")
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("id", entry.id)
            addProperty("message", "saved memory")
        }
    }

    fun forgetMemory(query: String): JsonObject {
        val removed = memoryStore.forgetMatching(query)
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("removed", removed)
            addProperty("message", if (removed > 0) "forgot $removed item(s)" else "no matching memory found")
        }
    }

    fun setPrivateMode(enabled: Boolean): JsonObject {
        securityStore.setPrivateMode(enabled)
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("private_mode", enabled)
            addProperty("message", if (enabled) "private mode on" else "private mode off")
        }
    }

    fun runCustomCommand(trigger: String): JsonObject {
        val needle = trigger.trim().lowercase()
        val cmd = personalizationStore.commands.value.firstOrNull {
            it.enabled && (it.trigger.equals(needle, ignoreCase = true) || it.trigger.lowercase().contains(needle))
        } ?: return err("command_not_found", "No enabled custom command matched '$trigger'.")

        return when (cmd.actionType) {
            CommandActionType.OPEN_APP -> openApp(cmd.payload)
            CommandActionType.OPEN_URL -> openUrl(cmd.payload)
            CommandActionType.RINGER_SILENT -> setRingerMode("silent", userConfirmed = true)
            CommandActionType.RINGER_NORMAL -> setRingerMode("normal", userConfirmed = true)
            CommandActionType.FLASHLIGHT_ON -> setFlashlight(true)
            CommandActionType.FLASHLIGHT_OFF -> setFlashlight(false)
            CommandActionType.PROMPT -> JsonObject().apply {
                addProperty("ok", true)
                addProperty("instruction", cmd.payload)
                addProperty("message", "Follow this custom command instruction: ${cmd.payload}")
            }
        }
    }

    fun searchMemories(query: String): JsonObject {
        val matches = chatHistoryStore.semanticSearch(query, 5)
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("count", matches.size)
            add("matches", JsonArray().apply {
                matches.forEach { (text, _) -> add(text) }
            })
        }
    }

    fun webSearchLive(query: String): JsonObject = runBlocking {
        val summary = webClient.searchAndSummarize(query)
        JsonObject().apply {
            addProperty("ok", true)
            addProperty("summary", summary)
        }
    }

    fun analyzeWebpage(url: String, question: String): JsonObject = runBlocking {
        val summary = webClient.analyzeWebsite(url, question.ifBlank { "Summarize key points" })
        JsonObject().apply {
            addProperty("ok", true)
            addProperty("summary", summary)
        }
    }

    fun getWeather(city: String): JsonObject = runBlocking {
        val report = webClient.fetchWeather(city)
        JsonObject().apply {
            addProperty("ok", true)
            addProperty("location", report.locationLabel)
            addProperty("summary", report.summary)
            addProperty("source", report.sourceUrl)
        }
    }

    fun getNews(topic: String): JsonObject = runBlocking {
        val items = webClient.fetchNews(topic.ifBlank { "world" }, 5)
        JsonObject().apply {
            addProperty("ok", true)
            addProperty("count", items.size)
            add("headlines", JsonArray().apply {
                items.forEach { add("${it.title} (${it.link})") }
            })
        }
    }

    fun createReminder(title: String, delayMinutes: Long): JsonObject {
        val item = reminderStore.addReminder(title, delayMinutes)
            ?: return err("invalid_reminder", "Provide reminder title and positive minutes.")
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("id", item.id)
            addProperty("message", "reminder set for $delayMinutes minute(s)")
        }
    }

    fun listReminders(): JsonObject {
        val items = reminderStore.reminders.value
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("count", items.size)
            add("reminders", JsonArray().apply {
                items.forEach {
                    add("${it.id}: ${it.title} [${if (it.completed) "done" else "pending"}]")
                }
            })
        }
    }

    fun completeReminder(id: String): JsonObject {
        reminderStore.markCompleted(id)
        return ok("reminder updated")
    }

    fun getNotifications(): JsonObject {
        if (!CailinNotificationListener.isEnabled(context)) {
            return err(
                "notification_access_off",
                "Notification access is off. User can enable it in Settings -> Security & Privacy -> Permission Management."
            )
        }
        val items = CailinNotificationListener.getRecent(8)
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("count", items.size)
            add("notifications", JsonArray().apply {
                items.forEach { add("${it.appLabel}: ${it.title} - ${it.text}") }
            })
        }
    }

    fun readClipboard(): JsonObject {
        val text = ClipboardHelper.readText(context)
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("text", text.ifEmpty { "(clipboard empty)" })
        }
    }

    fun searchFiles(query: String): JsonObject {
        val files = FileSearchHelper.searchFiles(context, query, 10)
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("count", files.size)
            add("files", JsonArray().apply {
                files.forEach { add("${it.name} (${it.path})") }
            })
        }
    }

    fun runWorkflow(name: String): JsonObject {
        val needle = name.trim().lowercase()
        val wf = workflowStore.workflows.value.firstOrNull {
            it.enabled && (it.name.equals(needle, true) || it.trigger.lowercase().contains(needle) || it.name.lowercase().contains(needle))
        } ?: return err("workflow_not_found", "No matching workflow found for '$name'.")
        agentEngineProvider().runWorkflow(wf)
        return ok("started workflow ${wf.name}")
    }

    fun getCallState(): JsonObject {
        val snap = callStateManager.callSnapshot.value
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("phase", snap.phase.label)
            addProperty("caller_name", snap.displayName)
            addProperty("caller_number", snap.phoneNumber)
            addProperty("duration_seconds", snap.durationSec)
            addProperty("duration_formatted", snap.formattedDuration())
            addProperty("is_muted", snap.isMuted)
            addProperty("audio_route", snap.audioRoute.label)
            addProperty("supports_hold", snap.supportsHold)
            addProperty("is_default_dialer", callStateManager.isDefaultDialer.value)
            addProperty("control_mode", callStateManager.getControlMode().label)
        }
    }

    fun answerCall(): JsonObject {
        val res = callStateManager.answerIncomingCall()
        return if (res.ok) ok(res.message) else err(res.errorCode.ifBlank { "answer_failed" }, res.message)
    }

    fun rejectCall(userConfirmed: Boolean): JsonObject {
        if (securityStore.current().confirmCalls && !userConfirmed) {
            return err("needs_confirmation", "Confirm rejecting the incoming call before passing user_confirmed=true.")
        }
        val res = callStateManager.rejectIncomingCall()
        return if (res.ok) ok(res.message) else err(res.errorCode.ifBlank { "reject_failed" }, res.message)
    }

    fun endCall(userConfirmed: Boolean): JsonObject {
        if (securityStore.current().confirmCalls && !userConfirmed) {
            return err("needs_confirmation", "Confirm ending the active call before passing user_confirmed=true.")
        }
        val res = callStateManager.endActiveCall()
        return if (res.ok) ok(res.message) else err(res.errorCode.ifBlank { "end_failed" }, res.message)
    }

    fun setCallSpeaker(on: Boolean): JsonObject {
        val res = callStateManager.setSpeakerphone(on)
        return if (res.ok) ok(res.message) else err(res.errorCode.ifBlank { "speaker_failed" }, res.message)
    }

    fun setCallMute(muted: Boolean): JsonObject {
        val res = callStateManager.setMicrophoneMuted(muted)
        return if (res.ok) ok(res.message) else err(res.errorCode.ifBlank { "mute_failed" }, res.message)
    }

    fun holdCall(): JsonObject {
        val res = callStateManager.holdCall()
        return if (res.ok) ok(res.message) else err(res.errorCode.ifBlank { "hold_failed" }, res.message)
    }

    fun resumeCall(): JsonObject {
        val res = callStateManager.resumeCall()
        return if (res.ok) ok(res.message) else err(res.errorCode.ifBlank { "resume_failed" }, res.message)
    }

    fun searchContacts(query: String): JsonObject {
        if (!ContactsHelper.hasContactsPermission(context)) {
            val granted = PermissionProxyActivity.requestBlocking(context, arrayOf(Manifest.permission.READ_CONTACTS))
            if (!granted) {
                return err("permission_denied", "Contacts permission is needed to search contacts.")
            }
        }
        val matches = ContactsHelper.searchContacts(context, query, 10)
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("count", matches.size)
            add("contacts", JsonArray().apply {
                matches.forEach { c ->
                    add("${c.displayName} (${c.phoneTypeLabel}): ${c.phoneNumber}")
                }
            })
        }
    }

    fun openContacts(): JsonObject {
        return if (ContactsHelper.openContactsApp(context)) {
            ok("opened contacts")
        } else {
            err("contacts_failed", "Could not open contacts app.")
        }
    }

    fun createNote(content: String, title: String): JsonObject {
        val caller = callStateManager.callSnapshot.value.let {
            if (it.phase.isOngoingOrRinging()) it.bestCallerTitle() else ""
        }
        val note = callNotesStore.addNote(content = content, title = title, callerContext = caller)
            ?: return err("invalid_note", "Provide non-empty note content.")
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("id", note.id)
            addProperty("message", "note saved: ${note.title}")
        }
    }

    fun listNotes(): JsonObject {
        val items = callNotesStore.notes.value.take(10)
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("count", items.size)
            add("notes", JsonArray().apply {
                items.forEach { n ->
                    val ctx = if (n.callerContext.isNotBlank()) " [call: ${n.callerContext}]" else ""
                    add("${n.title}: ${n.content}$ctx")
                }
            })
        }
    }

    fun checkCalendar(hoursAhead: Int): JsonObject {
        if (!CalendarHelper.hasCalendarPermission(context)) {
            val granted = PermissionProxyActivity.requestBlocking(context, arrayOf(Manifest.permission.READ_CALENDAR))
            if (!granted) {
                return err("permission_denied", "Calendar permission is needed to check upcoming events.")
            }
        }
        val events = CalendarHelper.getUpcomingEvents(context, hoursAhead, 8)
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("count", events.size)
            add("events", JsonArray().apply {
                events.forEach { ev ->
                    val loc = if (ev.location.isNotBlank()) " @ ${ev.location}" else ""
                    add("${ev.formattedWindow()} - ${ev.title}$loc")
                }
            })
        }
    }

    fun calculate(expression: String): JsonObject {
        val res = CalculatorEngine.evaluate(expression)
        return if (res.ok) {
            JsonObject().apply {
                addProperty("ok", true)
                addProperty("result", res.formatted)
                addProperty("message", "Result: ${res.formatted}")
            }
        } else {
            err("calc_error", res.error)
        }
    }

    fun prepareMessageDraft(recipient: String, message: String): JsonObject {
        val resolved = if (ContactsHelper.hasContactsPermission(context)) {
            resolvePhoneNumber(recipient)
        } else {
            null
        }
        val draft = messageDraftStore.createDraft(
            recipientName = resolved?.first ?: recipient,
            recipientNumber = resolved?.second ?: "",
            body = message
        ) ?: return err("invalid_draft", "Provide recipient and safe message text.")
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("id", draft.id)
            addProperty("message", "draft saved for ${draft.recipientName} (not sent)")
        }
    }

    private fun resolvePhoneNumber(query: String): Pair<String, String>? {
        val digitsOnly = query.filter { it.isDigit() || it == '+' }
        if (digitsOnly.count { it.isDigit() } >= 7 && query.none { it.isLetter() }) {
            return query to digitsOnly
        }
        val ranked = ContactsHelper.searchContacts(context, query, 5)
        if (ranked.isNotEmpty()) {
            val exact = ranked.firstOrNull { it.displayName.equals(query.trim(), ignoreCase = true) }
            val chosen = exact ?: ranked.first()
            return chosen.displayName to chosen.phoneNumber
        }
        return runCatching {
            val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
            val args = arrayOf("%$query%")
            context.contentResolver.query(uri, projection, selection, args, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val displayName = cursor.getString(0).orEmpty()
                    val number = cursor.getString(1).orEmpty()
                    if (number.isNotBlank()) return@runCatching displayName to number
                }
                null
            }
        }.getOrNull()
    }

    private fun ok(message: String): JsonObject = JsonObject().apply {
        addProperty("ok", true)
        addProperty("message", message)
    }

    private fun err(code: String, hint: String): JsonObject = JsonObject().apply {
        addProperty("ok", false)
        addProperty("error", code)
        addProperty("hint", hint)
    }
}
