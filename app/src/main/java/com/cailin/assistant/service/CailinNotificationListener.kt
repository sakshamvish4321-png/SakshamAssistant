package com.cailin.assistant.service

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.cailin.assistant.tools.BlockedApps
import java.util.ArrayDeque

data class CapturedNotification(
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val postedAtMs: Long
)

/**
 * Permission-based NotificationListenerService.
 * Excludes banking/payment/auth packages from BlockedApps and keeps only
 * a bounded in-memory ring of recent notifications.
 */
class CailinNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        instance = this
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val n = sbn ?: return
        val pkg = n.packageName.orEmpty()
        if (pkg == packageName || BlockedApps.isBlockedPackage(pkg)) return
        val extras = n.notification?.extras ?: return
        val title = extras.getCharSequence("android.title")?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence("android.text")?.toString()?.trim().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return

        val appLabel = runCatching {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        }.getOrDefault(pkg)

        synchronized(lock) {
            if (recent.size >= 30) recent.removeLast()
            recent.addFirst(
                CapturedNotification(
                    packageName = pkg,
                    appLabel = appLabel,
                    title = title.take(80),
                    text = text.take(220),
                    postedAtMs = n.postTime
                )
            )
        }
    }

    companion object {
        @Volatile
        var instance: CailinNotificationListener? = null
            private set

        private val lock = Any()
        private val recent = ArrayDeque<CapturedNotification>(30)

        fun getRecent(limit: Int = 10): List<CapturedNotification> = synchronized(lock) {
            recent.take(limit)
        }

        fun isEnabled(context: Context): Boolean {
            val flat = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ).orEmpty()
            val expected = ComponentName(context, CailinNotificationListener::class.java).flattenToString()
            return flat.contains(expected)
        }
    }
}
