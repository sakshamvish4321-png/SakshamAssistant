package com.cailin.assistant.system

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.cailin.assistant.R
import com.cailin.assistant.data.EncryptedVault
import com.cailin.assistant.tools.BlockedApps
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.TimeUnit

data class ReminderItem(
    val id: String = UUID.randomUUID().toString().take(8),
    val title: String,
    val triggerAtMs: Long,
    val completed: Boolean = false
)

data class FoundFileItem(
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val mimeType: String
)

/**
 * Encrypted Reminder Manager backed by WorkManager notifications.
 */
class ReminderStore(
    context: Context,
    private val vault: EncryptedVault
) {
    private val appContext = context.applicationContext
    private val gson = Gson()

    private val _reminders = MutableStateFlow(load())
    val reminders: StateFlow<List<ReminderItem>> = _reminders.asStateFlow()

    fun addReminder(title: String, delayMinutes: Long): ReminderItem? {
        val clean = title.trim().take(120)
        if (clean.isEmpty()) return null
        val mins = delayMinutes.coerceAtLeast(1L)
        val item = ReminderItem(
            title = clean,
            triggerAtMs = System.currentTimeMillis() + mins * 60_000L
        )
        val next = (listOf(item) + _reminders.value).take(40)
        persist(next)

        val input = Data.Builder()
            .putString(ReminderWorker.KEY_TITLE, clean)
            .build()
        val req = OneTimeWorkRequestBuilder<ReminderWorker>()
            .setInitialDelay(mins, TimeUnit.MINUTES)
            .setInputData(input)
            .build()
        WorkManager.getInstance(appContext).enqueueUniqueWork(
            "cailin_rem_${item.id}",
            ExistingWorkPolicy.REPLACE,
            req
        )
        return item
    }

    fun markCompleted(id: String) {
        val next = _reminders.value.map {
            if (it.id == id) it.copy(completed = true) else it
        }
        persist(next)
        runCatching { WorkManager.getInstance(appContext).cancelUniqueWork("cailin_rem_$id") }
    }

    fun removeReminder(id: String) {
        persist(_reminders.value.filterNot { it.id == id })
        runCatching { WorkManager.getInstance(appContext).cancelUniqueWork("cailin_rem_$id") }
    }

    private fun load(): List<ReminderItem> = runCatching {
        val raw = vault.getString(KEY_REMINDERS, "")
        if (raw.isBlank()) emptyList()
        else gson.fromJson<List<ReminderItem>>(raw, object : TypeToken<List<ReminderItem>>() {}.type).orEmpty()
    }.getOrDefault(emptyList())

    private fun persist(list: List<ReminderItem>) {
        vault.putString(KEY_REMINDERS, gson.toJson(list))
        _reminders.value = list
    }

    private companion object {
        const val KEY_REMINDERS = "sys_reminders_json"
    }
}

class ReminderWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val title = inputData.getString(KEY_TITLE).orEmpty()
        if (title.isBlank()) return Result.success()
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Cailin Reminders", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val notif = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Cailin Reminder")
            .setContentText(title)
            .setAutoCancel(true)
            .build()
        nm.notify((System.currentTimeMillis() and 0xFFFFFF).toInt(), notif)
        return Result.success()
    }

    companion object {
        const val KEY_TITLE = "title"
        private const val CHANNEL_ID = "cailin_reminders_channel"
    }
}

object ClipboardHelper {
    fun readText(context: Context): String {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip ?: return ""
        if (clip.itemCount == 0) return ""
        val text = clip.getItemAt(0).coerceToText(context)?.toString()?.trim().orEmpty()
        if (BlockedApps.containsLuhnCardNumber(text)) {
            return "[blocked sensitive card number]"
        }
        return text.take(2000)
    }

    fun writeText(context: Context, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Cailin", text))
    }
}

object FileSearchHelper {
    fun searchFiles(context: Context, query: String, limit: Int = 15): List<FoundFileItem> {
        val clean = query.trim()
        if (clean.isEmpty()) return emptyList()
        val out = mutableListOf<FoundFileItem>()
        val uri = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.DATA,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.MIME_TYPE
        )
        val selection = "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?"
        val args = arrayOf("%$clean%")
        runCatching {
            context.contentResolver.query(uri, projection, selection, args, null)?.use { c ->
                while (c.moveToNext() && out.size < limit) {
                    val name = c.getString(0).orEmpty()
                    val path = c.getString(1).orEmpty()
                    val size = c.getLong(2)
                    val mime = c.getString(3).orEmpty()
                    if (name.isNotBlank()) out.add(FoundFileItem(name, path, size, mime))
                }
            }
        }
        return out
    }
}
