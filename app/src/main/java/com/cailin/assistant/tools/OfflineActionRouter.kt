package com.cailin.assistant.tools

import com.google.gson.JsonObject

data class OfflineCommandMatch(
    val toolName: String,
    val args: JsonObject,
    val spokenReply: String
)

/**
 * Parses clear offline phone-control commands (English & Hinglish) so basic
 * assistant actions work deterministically in Local AI mode without cloud tools.
 */
object OfflineActionRouter {

    private val numberRegex = Regex("""\b(\d{1,4})\b""")

    fun matchCommand(rawInput: String): OfflineCommandMatch? {
        val text = rawInput.trim().lowercase()
        if (text.isEmpty()) return null

        // Flashlight on/off
        if (text.contains("flashlight") || text.contains("torch")) {
            val off = text.contains("off") || text.contains("band") || text.contains("disable")
            val on = !off && (text.contains("on") || text.contains("chalu") || text.contains("jala") || text.contains("start"))
            if (on || off) {
                return OfflineCommandMatch(
                    toolName = "set_flashlight",
                    args = JsonObject().apply { addProperty("on", on) },
                    spokenReply = if (on) "Flashlight turned on." else "Flashlight turned off."
                )
            }
        }

        // Volume control
        if (text.contains("volume") || text.contains("awaz")) {
            when {
                text.contains("mute") || text.contains("silent") -> return OfflineCommandMatch(
                    toolName = "set_volume",
                    args = JsonObject().apply { addProperty("direction", "mute") },
                    spokenReply = "Volume muted."
                )
                text.contains("up") || text.contains("increase") || text.contains("badha") || text.contains("high") -> return OfflineCommandMatch(
                    toolName = "set_volume",
                    args = JsonObject().apply { addProperty("direction", "up") },
                    spokenReply = "Turned the volume up."
                )
                text.contains("down") || text.contains("decrease") || text.contains("kam") || text.contains("low") -> return OfflineCommandMatch(
                    toolName = "set_volume",
                    args = JsonObject().apply { addProperty("direction", "down") },
                    spokenReply = "Turned the volume down."
                )
                else -> {
                    val pct = numberRegex.find(text)?.groupValues?.get(1)?.toIntOrNull()
                    if (pct != null && pct in 0..100) {
                        return OfflineCommandMatch(
                            toolName = "set_volume",
                            args = JsonObject().apply { addProperty("percent", pct) },
                            spokenReply = "Volume set to $pct percent."
                        )
                    }
                }
            }
        }

        // Media controls
        when {
            text in setOf("pause", "pause music", "pause media", "stop music", "gaana roko") -> return OfflineCommandMatch(
                toolName = "media_control",
                args = JsonObject().apply { addProperty("action", "pause") },
                spokenReply = "Paused."
            )
            text in setOf("play", "play music", "resume", "resume music", "gaana chalao") -> return OfflineCommandMatch(
                toolName = "media_control",
                args = JsonObject().apply { addProperty("action", "play") },
                spokenReply = "Playing."
            )
            text.contains("next song") || text.contains("next track") || text == "next" -> return OfflineCommandMatch(
                toolName = "media_control",
                args = JsonObject().apply { addProperty("action", "next") },
                spokenReply = "Skipped to next track."
            )
            text.contains("previous song") || text.contains("previous track") -> return OfflineCommandMatch(
                toolName = "media_control",
                args = JsonObject().apply { addProperty("action", "previous") },
                spokenReply = "Went back to previous track."
            )
        }

        // Timer ("set timer for 5 minutes" / "set timer 30 seconds")
        if (text.contains("timer")) {
            val amount = numberRegex.find(text)?.groupValues?.get(1)?.toIntOrNull()
            if (amount != null && amount > 0) {
                val seconds = when {
                    text.contains("hour") || text.contains("hr") -> amount * 3600
                    text.contains("min") -> amount * 60
                    else -> amount
                }
                return OfflineCommandMatch(
                    toolName = "set_timer",
                    args = JsonObject().apply {
                        addProperty("seconds", seconds)
                        addProperty("label", "Cailin Timer")
                    },
                    spokenReply = "Timer set."
                )
            }
        }

        // Open app ("open camera", "open whatsapp", "settings kholo")
        val openMatch = Regex("""^(?:open|launch|start)\s+([a-z0-9 ._-]{2,32})$""").find(text)
            ?: Regex("""^([a-z0-9 ._-]{2,32})\s+(?:kholo|open karo)$""").find(text)
        if (openMatch != null) {
            val appName = openMatch.groupValues[1].trim()
            if (appName.isNotEmpty() && !BlockedApps.isBlockedAppName(appName)) {
                return OfflineCommandMatch(
                    toolName = "open_app",
                    args = JsonObject().apply { addProperty("app_name", appName) },
                    spokenReply = "Opening $appName."
                )
            } else if (BlockedApps.isBlockedAppName(appName)) {
                return OfflineCommandMatch(
                    toolName = "blocked_notice",
                    args = JsonObject(),
                    spokenReply = "For your security, please open banking or payment apps yourself."
                )
            }
        }

        return null
    }
}
