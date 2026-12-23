package com.cailin.assistant.tools

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.google.gson.JsonObject
import com.cailin.assistant.data.CailinConstants
import com.cailin.assistant.data.CailinPreferences
import java.util.concurrent.ConcurrentHashMap

/**
 * Direct Android tools that avoid unnecessary screen taps.
 */
class DirectTools(
    private val context: Context,
    private val preferences: CailinPreferences
) {
    private val confirmedNumbers = ConcurrentHashMap.newKeySet<String>()

    fun openApp(appName: String): JsonObject {
        val clean = appName.trim()
        if (clean.isEmpty()) return err("invalid_app", "Provide an app name.")
        if (BlockedApps.isBlockedAppName(clean)) {
            return err("blocked_app", "Tell the user to open banking/payment/auth apps themselves.")
        }

        val pm = context.packageManager
        val launchIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val candidates = pm.queryIntentActivities(launchIntent, 0)
        val match = candidates.firstOrNull { info ->
            val label = info.loadLabel(pm).toString()
            label.equals(clean, ignoreCase = true)
        } ?: candidates.firstOrNull { info ->
            val label = info.loadLabel(pm).toString()
            label.contains(clean, ignoreCase = true)
        } ?: return err("app_not_found", "Could not find an installed app matching '$clean'.")

        val pkg = match.activityInfo.packageName
        if (BlockedApps.isBlockedPackage(pkg)) {
            return err("blocked_app", "Tell the user to open banking/payment/auth apps themselves.")
        }

        val intent = pm.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return err("app_not_found", "No launch activity for '$clean'.")

        return runCatching {
            context.startActivity(intent)
            ok("opened ${match.loadLabel(pm)}")
        }.getOrElse { err("open_failed", "Could not launch '$clean'.") }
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
        if (!userConfirmed && normalizedKey !in confirmedNumbers) {
            return err(
                "needs_confirmation",
                "Ask the user to confirm calling ${resolved.first} before passing user_confirmed=true."
            )
        }
        confirmedNumbers.add(normalizedKey)

        val callIntent = Intent(Intent.ACTION_CALL, Uri.parse("tel:${Uri.encode(resolved.second)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(callIntent)
            ok("calling ${resolved.first}")
        }.getOrElse { err("call_failed", "Could not start the call.") }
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

    private fun resolvePhoneNumber(query: String): Pair<String, String>? {
        val digitsOnly = query.filter { it.isDigit() || it == '+' }
        if (digitsOnly.count { it.isDigit() } >= 7 && query.none { it.isLetter() }) {
            return query to digitsOnly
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
