package com.cailin.assistant.tools

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/**
 * Declares all Gemini Live functionDeclarations (screen control + full device control + voice unlock).
 */
object ToolSchemas {

    private val cachedToolsArray: JsonArray by lazy { createToolsArray() }

    fun buildToolsArray(): JsonArray = cachedToolsArray

    private fun createToolsArray(): JsonArray {
        val declarations = JsonArray().apply {
            // Screen tools (8)
            add(fn("inspect_screen", "Read the current screen's labeled interactive elements for tapping/typing.", emptyMap()))
            add(
                fn(
                    "read_screen",
                    "Fast live screen reader: extracts full readable text on the current screen (with OCR fallback for images/videos) so you can summarize or read it aloud immediately.",
                    mapOf(
                        "mode" to prop("string", "summary, full, or ocr")
                    )
                )
            )
            add(
                fn(
                    "tap",
                    "Tap an element from the latest inspect_screen list by number and exact label.",
                    mapOf(
                        "number" to prop("integer", "Element index from latest screen list"),
                        "label" to prop("string", "Exact label of that element"),
                        "mode" to prop("string", "click or long_click"),
                        "user_confirmed" to prop("boolean", "True only after user explicitly confirmed risky action")
                    ),
                    required = listOf("number", "label")
                )
            )
            add(
                fn(
                    "type_text",
                    "Type text into an editable element from the latest screen list.",
                    mapOf(
                        "number" to prop("integer", "Element index from latest screen list"),
                        "label" to prop("string", "Exact label of that element"),
                        "text" to prop("string", "Text to type"),
                        "submit" to prop("boolean", "Submit/search after typing"),
                        "clear_first" to prop("boolean", "Clear existing text before typing"),
                        "user_confirmed" to prop("boolean", "True only after user confirmed form submission")
                    ),
                    required = listOf("number", "label", "text")
                )
            )
            add(
                fn(
                    "scroll",
                    "Scroll the current screen.",
                    mapOf(
                        "direction" to prop("string", "up, down, left, or right"),
                        "amount" to prop("number", "Scroll factor between 0.2 and 1.0")
                    ),
                    required = listOf("direction")
                )
            )
            add(
                fn(
                    "swipe",
                    "Perform a custom swipe or drag gesture using screen percentages (2-98).",
                    mapOf(
                        "start_x" to prop("number", "Start X percentage (2 to 98)"),
                        "start_y" to prop("number", "Start Y percentage (2 to 98)"),
                        "end_x" to prop("number", "End X percentage (2 to 98)"),
                        "end_y" to prop("number", "End Y percentage (2 to 98)"),
                        "duration_ms" to prop("integer", "Swipe duration in milliseconds (100 to 1500)")
                    ),
                    required = listOf("start_x", "start_y", "end_x", "end_y")
                )
            )
            add(
                fn(
                    "press_key",
                    "Press a system navigation, hardware, or editor key.",
                    mapOf(
                        "key" to prop(
                            "string",
                            "back, home, recents, notifications, quick_settings, clear_notifications, power_dialog, lock_screen, screenshot, split_screen, all_apps, enter, or delete"
                        ),
                        "user_confirmed" to prop("boolean", "True if user confirmed sensitive system action")
                    ),
                    required = listOf("key")
                )
            )
            add(
                fn(
                    "wait",
                    "Wait briefly while screen content finishes loading.",
                    mapOf(
                        "ms" to prop("integer", "Milliseconds to wait (100 to 3000)")
                    )
                )
            )

            // Direct & Full Device Control tools (18)
            add(
                fn(
                    "open_app",
                    "Open an installed app by its display name.",
                    mapOf("app_name" to prop("string", "App name such as YouTube or Settings")),
                    required = listOf("app_name")
                )
            )
            add(
                fn(
                    "list_apps",
                    "List installed non-blocked app names, optionally filtered by query.",
                    mapOf("query" to prop("string", "Optional partial app name filter"))
                )
            )
            add(
                fn(
                    "open_url",
                    "Open an http or https URL directly.",
                    mapOf("url" to prop("string", "Full http or https URL")),
                    required = listOf("url")
                )
            )
            add(
                fn(
                    "search_web",
                    "Search the web directly in the browser.",
                    mapOf("query" to prop("string", "Search query")),
                    required = listOf("query")
                )
            )
            add(
                fn(
                    "open_settings",
                    "Open a specific Android system settings page or quick panel.",
                    mapOf(
                        "section" to prop(
                            "string",
                            "main, wifi, internet, bluetooth, hotspot, airplane, display, sound, volume, battery, storage, location, apps, notifications, accessibility, security, date_time, language, or developer"
                        )
                    ),
                    required = listOf("section")
                )
            )
            add(
                fn(
                    "get_device_status",
                    "Read battery, charging, ringer mode, volumes, lock state, accessibility status, and foreground app.",
                    emptyMap()
                )
            )
            add(
                fn(
                    "set_ringer_mode",
                    "Change device ringer mode.",
                    mapOf(
                        "mode" to prop("string", "normal, vibrate, or silent"),
                        "user_confirmed" to prop("boolean", "True if user confirmed system change")
                    ),
                    required = listOf("mode")
                )
            )
            add(
                fn(
                    "set_brightness",
                    "Set screen brightness percentage or toggle auto brightness.",
                    mapOf(
                        "percent" to prop("integer", "Brightness 5 to 100"),
                        "auto" to prop("boolean", "True to enable adaptive/auto brightness"),
                        "user_confirmed" to prop("boolean", "True if user confirmed system change")
                    )
                )
            )
            add(
                fn(
                    "unlock_device",
                    "Open the lock screen or unlock the device (verifies owner voiceprint if enabled, or opens PIN/biometric prompt).",
                    emptyMap()
                )
            )
            add(
                fn(
                    "wake_screen",
                    "Wake up the mobile screen without requiring unlock (shows lock screen or Cailin lock screen assistant).",
                    mapOf(
                        "mode" to prop("string", "wake_only, show_lockscreen, or wake_and_assist")
                    )
                )
            )
            add(
                fn(
                    "take_screenshot",
                    "Capture a screenshot of the current screen.",
                    emptyMap()
                )
            )
            add(
                fn(
                    "open_camera",
                    "Launch the phone camera for photo, video, or selfie.",
                    mapOf(
                        "mode" to prop("string", "photo, video, or selfie")
                    )
                )
            )
            add(
                fn(
                    "set_ai_call_screening",
                    "Turn unknown-caller AI Call Screening on or off and optionally update custom screening instructions.",
                    mapOf(
                        "enabled" to prop("boolean", "True to enable AI call screening, false to disable"),
                        "custom_instructions" to prop("string", "Optional custom instruction like declining loan calls")
                    ),
                    required = listOf("enabled")
                )
            )
            add(
                fn(
                    "get_screened_calls",
                    "List AI-answered or screened calls (saved contacts and unknown callers) with caller info, timestamp, tag, summary, and transcript snippets.",
                    mapOf(
                        "limit" to prop("integer", "Maximum calls to return (1 to 20)"),
                        "query" to prop("string", "Optional caller name, number, or keyword to filter"),
                        "only_unread" to prop("boolean", "If true, return only unread/new call reports")
                    )
                )
            )
            add(
                fn(
                    "send_call_quick_reply",
                    "Send a quick reply for the AI to speak to the caller during an active screened call.",
                    mapOf("text" to prop("string", "Quick reply sentence")),
                    required = listOf("text")
                )
            )
            add(
                fn(
                    "takeover_screened_call",
                    "Transfer/take over the currently AI-screened call onto the user's phone.",
                    emptyMap()
                )
            )
            add(
                fn(
                    "media_control",
                    "Control media playback.",
                    mapOf("action" to prop("string", "play, pause, toggle, next, previous, or stop")),
                    required = listOf("action")
                )
            )
            add(
                fn(
                    "set_volume",
                    "Adjust device media volume by percent or direction.",
                    mapOf(
                        "percent" to prop("integer", "Target volume 0 to 100"),
                        "direction" to prop("string", "up, down, or mute")
                    )
                )
            )
            add(
                fn(
                    "set_flashlight",
                    "Turn the device torch on or off.",
                    mapOf("on" to prop("boolean", "True for on, false for off")),
                    required = listOf("on")
                )
            )
            add(
                fn(
                    "set_alarm",
                    "Set an alarm clock time.",
                    mapOf(
                        "hour" to prop("integer", "Hour in 24-hour format (0-23)"),
                        "minute" to prop("integer", "Minute (0-59)"),
                        "label" to prop("string", "Optional alarm label")
                    ),
                    required = listOf("hour", "minute")
                )
            )
            add(
                fn(
                    "set_timer",
                    "Start a countdown timer.",
                    mapOf(
                        "seconds" to prop("integer", "Duration in seconds"),
                        "label" to prop("string", "Optional timer label")
                    ),
                    required = listOf("seconds")
                )
            )
            add(
                fn(
                    "call_contact",
                    "Place a phone call to a contact name or number.",
                    mapOf(
                        "name" to prop("string", "Contact name or phone number"),
                        "user_confirmed" to prop("boolean", "True only after user explicitly said yes")
                    ),
                    required = listOf("name")
                )
            )
            add(
                fn(
                    "send_sms",
                    "Open a prefilled SMS draft to a contact or number after user confirmation.",
                    mapOf(
                        "recipient" to prop("string", "Contact name or phone number"),
                        "message" to prop("string", "Message text"),
                        "user_confirmed" to prop("boolean", "True only after user explicitly confirmed")
                    ),
                    required = listOf("recipient", "message")
                )
            )
            add(
                fn(
                    "set_voice",
                    "Switch Cailin voice mid-conversation.",
                    mapOf("name" to prop("string", "One of: Aoede, Charon, Kore, Fenrir, Puck, Leda, Orus, Zephyr")),
                    required = listOf("name")
                )
            )
            add(
                fn(
                    "set_gemini_model",
                    "Change the active Gemini model used for live voice, fast chat, or reasoning.",
                    mapOf(
                        "target" to prop("string", "live, fast, or reasoning"),
                        "model" to prop("string", "Gemini model ID such as gemini-2.5-flash, gemini-2.5-pro, or models/gemini-2.5-flash-native-audio-preview-12-2025")
                    ),
                    required = listOf("target", "model")
                )
            )
            add(
                fn(
                    "save_memory",
                    "Save a persistent personal fact or preference locally (only when Private Mode is off).",
                    mapOf(
                        "fact" to prop("string", "Short clear fact to remember"),
                        "category" to prop("string", "preference, personal, routine, or general")
                    ),
                    required = listOf("fact")
                )
            )
            add(
                fn(
                    "forget_memory",
                    "Delete saved memories matching a topic or query.",
                    mapOf("query" to prop("string", "Topic or text to forget")),
                    required = listOf("query")
                )
            )
            add(
                fn(
                    "set_private_mode",
                    "Turn Private Conversation Mode on or off.",
                    mapOf("enabled" to prop("boolean", "True to enable private mode, false to disable")),
                    required = listOf("enabled")
                )
            )
            add(
                fn(
                    "run_custom_command",
                    "Execute a user-defined custom command by its trigger phrase.",
                    mapOf("trigger" to prop("string", "Trigger phrase of the custom command")),
                    required = listOf("trigger")
                )
            )
            add(
                fn(
                    "search_memories",
                    "Semantically search encrypted local memories and knowledge base.",
                    mapOf("query" to prop("string", "Question or topic to look up")),
                    required = listOf("query")
                )
            )
            add(
                fn(
                    "web_search",
                    "Search the live web and return cited answers.",
                    mapOf("query" to prop("string", "Search query")),
                    required = listOf("query")
                )
            )
            add(
                fn(
                    "analyze_webpage",
                    "Fetch and summarize a webpage URL.",
                    mapOf(
                        "url" to prop("string", "Webpage URL"),
                        "question" to prop("string", "What to extract or summarize")
                    ),
                    required = listOf("url")
                )
            )
            add(
                fn(
                    "get_weather",
                    "Get live weather and 3-day outlook for a city.",
                    mapOf("city" to prop("string", "City name")),
                    required = listOf("city")
                )
            )
            add(
                fn(
                    "get_news",
                    "Fetch latest news headlines by topic.",
                    mapOf("topic" to prop("string", "Topic such as world, tech, sports, india"))
                )
            )
            add(
                fn(
                    "create_reminder",
                    "Create a local reminder notification after N minutes.",
                    mapOf(
                        "title" to prop("string", "Reminder text"),
                        "delay_minutes" to prop("integer", "Minutes from now (minimum 1)")
                    ),
                    required = listOf("title", "delay_minutes")
                )
            )
            add(
                fn(
                    "list_reminders",
                    "List pending and completed reminders.",
                    emptyMap()
                )
            )
            add(
                fn(
                    "complete_reminder",
                    "Mark a reminder completed by id.",
                    mapOf("id" to prop("string", "Reminder id")),
                    required = listOf("id")
                )
            )
            add(
                fn(
                    "get_notifications",
                    "Read recent non-banking notifications if notification access is granted.",
                    emptyMap()
                )
            )
            add(
                fn(
                    "read_clipboard",
                    "Read current non-sensitive clipboard text when user asks.",
                    emptyMap()
                )
            )
            add(
                fn(
                    "search_files",
                    "Search device files by name.",
                    mapOf("query" to prop("string", "Filename keyword")),
                    required = listOf("query")
                )
            )
            add(
                fn(
                    "run_workflow",
                    "Trigger a saved smart multi-step workflow by name.",
                    mapOf("name" to prop("string", "Workflow name or trigger")),
                    required = listOf("name")
                )
            )
            // Smart Call Management & During-Call Assistant tools
            add(fn("get_call_state", "Get current phone call phase, caller info, duration, mute, speaker, and hold support.", emptyMap()))
            add(fn("answer_call", "Answer an incoming ringing phone call.", emptyMap()))
            add(
                fn(
                    "reject_call",
                    "Reject an incoming ringing phone call after user confirmation.",
                    mapOf("user_confirmed" to prop("boolean", "True after user asked or confirmed rejecting the call"))
                )
            )
            add(
                fn(
                    "end_call",
                    "End the active phone call after user confirmation.",
                    mapOf("user_confirmed" to prop("boolean", "True after user asked or confirmed ending the call"))
                )
            )
            add(
                fn(
                    "set_call_speaker",
                    "Turn call speakerphone on or off.",
                    mapOf("on" to prop("boolean", "True for speakerphone, false for earpiece")),
                    required = listOf("on")
                )
            )
            add(
                fn(
                    "set_call_mute",
                    "Mute or unmute the microphone during an active call.",
                    mapOf("muted" to prop("boolean", "True to mute microphone, false to unmute")),
                    required = listOf("muted")
                )
            )
            add(fn("hold_call", "Put the active call on hold where supported.", emptyMap()))
            add(fn("resume_call", "Resume a held call where supported.", emptyMap()))
            add(
                fn(
                    "search_contacts",
                    "Search saved contacts by name or phone number.",
                    mapOf("query" to prop("string", "Contact name or partial number")),
                    required = listOf("query")
                )
            )
            add(fn("open_contacts", "Open the device Contacts app.", emptyMap()))
            add(
                fn(
                    "create_note",
                    "Save a quick encrypted note (including during an active call).",
                    mapOf(
                        "content" to prop("string", "Note content"),
                        "title" to prop("string", "Optional short title")
                    ),
                    required = listOf("content")
                )
            )
            add(fn("list_notes", "List recent saved notes.", emptyMap()))
            add(
                fn(
                    "check_calendar",
                    "Check upcoming calendar events when Calendar permission is granted.",
                    mapOf("hours_ahead" to prop("integer", "Lookahead hours (1 to 168)"))
                )
            )
            add(
                fn(
                    "calculate",
                    "Evaluate an arithmetic math expression silently.",
                    mapOf("expression" to prop("string", "Arithmetic expression like (1250 * 0.18) + 40")),
                    required = listOf("expression")
                )
            )
            add(
                fn(
                    "prepare_message_draft",
                    "Save a message draft locally without automatically sending it.",
                    mapOf(
                        "recipient" to prop("string", "Contact name or number"),
                        "message" to prop("string", "Draft message text")
                    ),
                    required = listOf("recipient", "message")
                )
            )
            add(
                fn(
                    "task_done",
                    "Mark the current multi-step task complete once proven on screen.",
                    mapOf("summary" to prop("string", "One short sentence summarizing the proven result")),
                    required = listOf("summary")
                )
            )
        }

        return JsonArray().apply {
            add(JsonObject().apply {
                add("functionDeclarations", declarations)
            })
        }
    }

    private fun fn(
        name: String,
        description: String,
        properties: Map<String, JsonObject>,
        required: List<String> = emptyList()
    ): JsonObject = JsonObject().apply {
        addProperty("name", name)
        addProperty("description", description)
        add("parameters", JsonObject().apply {
            addProperty("type", "object")
            add("properties", JsonObject().apply {
                for ((k, v) in properties) add(k, v)
            })
            if (required.isNotEmpty()) {
                add("required", JsonArray().apply {
                    required.forEach { add(it) }
                })
            }
        })
    }

    private fun prop(type: String, description: String): JsonObject = JsonObject().apply {
        addProperty("type", type)
        addProperty("description", description)
    }
}
