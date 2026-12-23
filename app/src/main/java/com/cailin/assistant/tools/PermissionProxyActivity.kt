package com.cailin.assistant.tools

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Translucent proxy activity used to request runtime permissions (such as READ_CONTACTS
 * or CALL_PHONE) when triggered by a background tool call.
 */
class PermissionProxyActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val perms = intent.getStringArrayExtra(EXTRA_PERMISSIONS)
        if (perms.isNullOrEmpty()) {
            complete(false)
            return
        }
        ActivityCompat.requestPermissions(this, perms, REQUEST_CODE)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.isNotEmpty() && grantResults.all {
            it == PackageManager.PERMISSION_GRANTED
        }
        complete(granted)
    }

    private fun complete(granted: Boolean) {
        lastResult = granted
        pendingLatch?.countDown()
        pendingLatch = null
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    companion object {
        private const val EXTRA_PERMISSIONS = "extra_permissions"
        private const val REQUEST_CODE = 4201

        @Volatile
        private var pendingLatch: CountDownLatch? = null

        @Volatile
        private var lastResult: Boolean = false

        fun requestBlocking(
            context: Context,
            permissions: Array<String>,
            timeoutMs: Long = 4_500L
        ): Boolean {
            if (permissions.all {
                    ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
                }
            ) {
                return true
            }
            val latch = CountDownLatch(1)
            pendingLatch = latch
            lastResult = false
            val intent = Intent(context, PermissionProxyActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                putExtra(EXTRA_PERMISSIONS, permissions)
            }
            runCatching { context.startActivity(intent) }.onFailure { return false }
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            return lastResult
        }
    }
}
