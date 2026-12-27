package com.cailin.assistant.call

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat

/**
 * Queries Android ContactsContract safely when READ_CONTACTS is granted.
 */
object ContactsHelper {

    fun hasContactsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    fun searchContacts(context: Context, query: String, limit: Int = 12): List<ContactMatch> {
        if (!hasContactsPermission(context)) return emptyList()
        val clean = query.trim()
        val results = mutableListOf<ContactMatch>()
        val seen = HashSet<String>()

        runCatching {
            val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.TYPE,
                ContactsContract.CommonDataKinds.Phone.LABEL
            )
            val selection = if (clean.isNotEmpty()) {
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ? OR ${ContactsContract.CommonDataKinds.Phone.NUMBER} LIKE ?"
            } else {
                null
            }
            val args = if (clean.isNotEmpty()) arrayOf("%$clean%", "%$clean%") else null
            val sortOrder = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"

            context.contentResolver.query(uri, projection, selection, args, sortOrder)?.use { cursor ->
                while (cursor.moveToNext() && results.size < limit) {
                    val id = cursor.getString(0).orEmpty()
                    val name = cursor.getString(1).orEmpty().trim()
                    val number = cursor.getString(2).orEmpty().trim()
                    val typeInt = cursor.getInt(3)
                    val customLabel = cursor.getString(4)
                    if (name.isBlank() || number.isBlank()) continue
                    val normalizedNum = number.filter { it.isDigit() || it == '+' }
                    val dedupeKey = "${name.lowercase()}:$normalizedNum"
                    if (!seen.add(dedupeKey)) continue

                    val typeLabel = ContactsContract.CommonDataKinds.Phone.getTypeLabel(
                        context.resources,
                        typeInt,
                        customLabel
                    ).toString()

                    results.add(
                        ContactMatch(
                            id = id,
                            displayName = name,
                            phoneNumber = number,
                            phoneTypeLabel = typeLabel
                        )
                    )
                }
            }
        }
        return results
    }

    fun lookupCallerName(context: Context, phoneNumber: String): String {
        if (!hasContactsPermission(context) || phoneNumber.isBlank()) return ""
        return runCatching {
            val lookupUri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(phoneNumber)
            )
            val projection = arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME)
            context.contentResolver.query(lookupUri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0).orEmpty().trim() else ""
            }.orEmpty()
        }.getOrDefault("")
    }

    fun openContactsApp(context: Context): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
