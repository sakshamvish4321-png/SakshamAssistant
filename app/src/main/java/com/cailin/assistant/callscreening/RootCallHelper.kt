package com.cailin.assistant.callscreening

import android.content.Context
import android.media.AudioManager
import com.cailin.assistant.data.DiagnosticLogger
import java.io.File
import java.util.concurrent.TimeUnit

data class RootCheckResult(
    val suPresent: Boolean,
    val granted: Boolean,
    val message: String
)

/**
 * Optional user-approved Root (su) call-control helper for rooted ROMs (e.g. Evolution X / Magisk / KernelSU).
 * Only executes su when the user explicitly enables Root Call Control in Equal AI settings.
 */
object RootCallHelper {

    private val SU_PATHS = listOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/su/bin/su",
        "/vendor/bin/su"
    )

    fun hasSuBinary(): Boolean = SU_PATHS.any { runCatching { File(it).exists() }.getOrDefault(false) }

    fun testRootAccess(): RootCheckResult {
        if (!hasSuBinary()) {
            return RootCheckResult(
                suPresent = false,
                granted = false,
                message = "su binary not found (device not rooted)"
            )
        }
        val (ok, out) = runSuCommand("id", timeoutSec = 5L)
        val granted = ok && out.contains("uid=0")
        return if (granted) {
            DiagnosticLogger.log("Root", "Root access verified (uid=0)")
            RootCheckResult(true, true, "root granted (uid=0)")
        } else {
            DiagnosticLogger.log("Root", "Root check denied/failed: $out")
            RootCheckResult(true, false, out.ifBlank { "root permission denied in su manager" })
        }
    }

    fun answerCallViaRoot(): Boolean {
        if (!hasSuBinary()) return false
        val (ok, out) = runSuCommand("input keyevent 5", timeoutSec = 3L)
        DiagnosticLogger.log("Root", "KEYCODE_CALL answer ok=$ok ${out.take(60)}")
        return ok
    }

    fun endCallViaRoot(): Boolean {
        if (!hasSuBinary()) return false
        val (ok, out) = runSuCommand("input keyevent 6", timeoutSec = 3L)
        DiagnosticLogger.log("Root", "KEYCODE_ENDCALL end ok=$ok ${out.take(60)}")
        return ok
    }

    fun boostInCallSpeakerAudio(context: Context) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        runCatching {
            val maxCall = am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL).coerceAtLeast(1)
            am.setStreamVolume(AudioManager.STREAM_VOICE_CALL, maxCall, 0)
            val maxMusic = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, (maxMusic * 0.9f).toInt().coerceAtLeast(1), 0)
        }
    }

    private fun runSuCommand(command: String, timeoutSec: Long): Pair<Boolean, String> {
        return runCatching {
            val proc = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()
            val finished = proc.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return@runCatching false to "timeout"
            }
            val output = proc.inputStream.bufferedReader().use { it.readText() }.trim()
            (proc.exitValue() == 0) to output
        }.getOrElse { err ->
            false to (err.message ?: "su failed")
        }
    }
}
