package com.cailin.assistant.assistant

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CalendarEventItem(
    val id: Long,
    val title: String,
    val startMs: Long,
    val endMs: Long,
    val location: String
) {
    fun formattedWindow(): String {
        val fmt = SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault())
        return fmt.format(Date(startMs))
    }
}

/**
 * Permission-gated Android Calendar reader for during-call schedule lookup.
 */
object CalendarHelper {

    fun hasCalendarPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED

    fun getUpcomingEvents(
        context: Context,
        hoursAhead: Int = 48,
        limit: Int = 8
    ): List<CalendarEventItem> {
        if (!hasCalendarPermission(context)) return emptyList()
        val now = System.currentTimeMillis()
        val endWindow = now + hoursAhead.coerceIn(1, 168) * 3_600_000L
        val out = mutableListOf<CalendarEventItem>()

        runCatching {
            val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
            ContentUris.appendId(builder, now)
            ContentUris.appendId(builder, endWindow)
            val projection = arrayOf(
                CalendarContract.Instances.EVENT_ID,
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END,
                CalendarContract.Instances.EVENT_LOCATION
            )
            val sort = "${CalendarContract.Instances.BEGIN} ASC"
            context.contentResolver.query(builder.build(), projection, null, null, sort)?.use { cursor ->
                while (cursor.moveToNext() && out.size < limit) {
                    val id = cursor.getLong(0)
                    val title = cursor.getString(1).orEmpty().trim().ifBlank { "(Untitled event)" }
                    val begin = cursor.getLong(2)
                    val end = cursor.getLong(3)
                    val loc = cursor.getString(4).orEmpty().trim()
                    out.add(CalendarEventItem(id, title, begin, end, loc))
                }
            }
        }
        return out
    }
}
