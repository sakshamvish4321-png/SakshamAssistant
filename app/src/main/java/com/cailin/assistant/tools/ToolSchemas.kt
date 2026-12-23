package com.cailin.assistant.tools

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/**
 * Declares all 16 Gemini Live functionDeclarations (6 screen + 10 direct tools).
 */
object ToolSchemas {

    fun buildToolsArray(): JsonArray {
        val declarations = JsonArray().apply {
            // Screen tools (6)
            add(fn("inspect_screen", "Read the current screen's labeled elements.", emptyMap()))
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
                        "clear_first" to prop("boolean", "Clear existing text before typing")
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
                    "press_key",
                    "Press a system navigation or editor key.",
                    mapOf(
                        "key" to prop("string", "back, home, recents, notifications, enter, or delete")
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

            // Direct tools (10)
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
                    "open_url",
                    "Open an http or https URL directly.",
                    mapOf("url" to prop("string", "Full http or https URL")),
                    required = listOf("url")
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
                    "set_voice",
                    "Switch Cailin voice mid-conversation.",
                    mapOf("name" to prop("string", "One of: Aoede, Charon, Kore, Fenrir, Puck, Leda, Orus, Zephyr")),
                    required = listOf("name")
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
