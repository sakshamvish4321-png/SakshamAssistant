package com.cailin.assistant.call

/**
 * Deterministic multilingual (English, Hindi, Hinglish) voice command parser for
 * call actions and rapid during-call assistant shortcuts.
 */
enum class CallVoiceActionType {
    ANSWER_CALL,
    REJECT_CALL,
    END_CALL,
    SPEAKER_ON,
    SPEAKER_OFF,
    MUTE_MIC,
    UNMUTE_MIC,
    HOLD_CALL,
    RESUME_CALL,
    CALL_CONTACT,
    OPEN_CONTACTS,
    CREATE_REMINDER,
    CREATE_NOTE,
    CHECK_CALENDAR,
    CALCULATE,
    WAKE_SCREEN,
    UNLOCK_DEVICE,
    LOCK_SCREEN,
    TAKE_SCREENSHOT,
    OPEN_CAMERA,
    READ_SCREEN
}

data class ParsedCallVoiceCommand(
    val action: CallVoiceActionType,
    val targetQuery: String = "",
    val requiresConfirmation: Boolean = false,
    val confirmationPrompt: String = ""
)

object CallVoiceCommandParser {

    private val REMINDER_PREFIX_REGEX =
        Regex("(?i)^(create a reminder( to| for)?|create reminder( to| for)?|set a reminder( to| for)?|remind me( to)?|reminder lagao)")
    private val NOTE_PREFIX_REGEX =
        Regex("(?i)^(take a note|create a note|create note|save note|note likho|नोट लिखो)")
    private val CALC_PREFIX_REGEX =
        Regex("(?i)^(calculate|what is|hisab karo)")
    private val ENGLISH_CALL_REGEX =
        Regex("(?i)^(?:please\\s+)?(?:make a call to|call|dial|ring|phone)\\s+(.+)$")
    private val FILLER_WORDS_REGEX =
        Regex("(?i)\\b(please|karo|lagao|ko)\\b")
    private val HINGLISH_CALL_REGEX =
        Regex("(?i)^(.+?)\\s+(?:ko|को)\\s+(?:call|phone|कॉल|फोन)\\s+(?:karo|lagao|करो|लगाओ)$")

    /**
     * Strips optional wake prefixes ("hey cailin", "ok cailin", "cailin", Hindi "हे केलिन")
     * and parses the command cleanly across English, Hindi (Devanagari/transliterated), and Hinglish.
     */
    fun parse(rawUtterance: String): ParsedCallVoiceCommand? {
        val cleaned = stripWakePrefix(rawUtterance)
        if (cleaned.isBlank()) return null
        val lower = cleaned.lowercase()

        // 1. Answer incoming call
        if (matchesAny(
                lower,
                listOf(
                    "answer the call", "answer call", "pick up the call", "pick up call", "pick up",
                    "receive call", "accept call", "call uthao", "phone uthao", "utha lo", "uthao",
                    "कॉल उठाओ", "फोन उठाओ", "उठाओ", "रिसीव करो"
                )
            )
        ) {
            return ParsedCallVoiceCommand(CallVoiceActionType.ANSWER_CALL)
        }

        // 2. Reject incoming call (confirmation recommended if ambiguous/explicitly enabled)
        if (matchesAny(
                lower,
                listOf(
                    "reject this call", "reject call", "reject the call", "decline call", "decline",
                    "ignore call", "call cut karo", "call kaat do", "phone kaat do", "mat uthao",
                    "कॉल काटो", "रिजेक्ट करो", "फोन काटो"
                )
            )
        ) {
            return ParsedCallVoiceCommand(
                action = CallVoiceActionType.REJECT_CALL,
                requiresConfirmation = true,
                confirmationPrompt = "Reject this incoming call?"
            )
        }

        // 3. End active call
        if (matchesAny(
                lower,
                listOf(
                    "end the call", "end call", "hang up", "disconnect call", "disconnect the call",
                    "call band karo", "phone band karo", "call rakho", "phone rakho", "call end karo",
                    "कॉल बंद करो", "फोन रखो", "कॉल खत्म करो"
                )
            )
        ) {
            return ParsedCallVoiceCommand(
                action = CallVoiceActionType.END_CALL,
                requiresConfirmation = true,
                confirmationPrompt = "End the active call?"
            )
        }

        // 4. Speakerphone ON / OFF
        if (matchesAny(
                lower,
                listOf(
                    "turn on speaker", "speaker on", "enable speaker", "speakerphone on",
                    "speaker on karo", "speaker chalu karo", "लाउडस्पीकर ऑन करो", "स्पीकर ऑन करो"
                )
            )
        ) {
            return ParsedCallVoiceCommand(CallVoiceActionType.SPEAKER_ON)
        }
        if (matchesAny(
                lower,
                listOf(
                    "turn off speaker", "speaker off", "disable speaker", "speakerphone off",
                    "speaker band karo", "speaker off karo", "earpiece", "स्पीकर बंद करो"
                )
            )
        ) {
            return ParsedCallVoiceCommand(CallVoiceActionType.SPEAKER_OFF)
        }

        // 5. Mute / Unmute microphone (check unmute first so "unmute" doesn't match "mute")
        if (matchesAny(
                lower,
                listOf(
                    "unmute the microphone", "unmute microphone", "unmute mic", "unmute",
                    "mic unmute karo", "mic chalu karo", "awaz chalu karo", "अनम्यूट करो", "माइक चालू करो"
                )
            )
        ) {
            return ParsedCallVoiceCommand(CallVoiceActionType.UNMUTE_MIC)
        }
        if (matchesAny(
                lower,
                listOf(
                    "mute the microphone", "mute microphone", "mute mic", "mute my mic", "mute",
                    "mic mute karo", "mic band karo", "awaz band karo", "म्यूट करो", "माइक बंद करो"
                )
            )
        ) {
            return ParsedCallVoiceCommand(CallVoiceActionType.MUTE_MIC)
        }

        // 6. Hold / Resume call
        if (matchesAny(
                lower,
                listOf(
                    "hold the call", "hold call", "put on hold", "call hold karo", "होल्ड करो"
                )
            )
        ) {
            return ParsedCallVoiceCommand(CallVoiceActionType.HOLD_CALL)
        }
        if (matchesAny(
                lower,
                listOf(
                    "resume the call", "resume call", "unhold call", "unhold",
                    "call resume karo", "होल्ड हटाओ"
                )
            )
        ) {
            return ParsedCallVoiceCommand(CallVoiceActionType.RESUME_CALL)
        }

        // 7. Open contacts
        if (matchesAny(
                lower,
                listOf(
                    "open contacts", "show contacts", "contacts kholo", "contact kholo",
                    "कॉन्टैक्ट्स खोलो", "कॉन्टैक्ट खोलो"
                )
            )
        ) {
            return ParsedCallVoiceCommand(CallVoiceActionType.OPEN_CONTACTS)
        }

        // 7b. Wake up mobile / display on (checked before generic "phone ..." call regex)
        if (matchesAny(
                lower,
                listOf(
                    "wake up phone", "wake up mobile", "wake up screen", "wake screen", "turn on screen",
                    "screen on karo", "phone wake up karo", "mobile wake up karo", "phone jagao",
                    "स्क्रीन ऑन करो", "फोन जगाओ", "मोबाइल जगाओ"
                )
            )
        ) {
            return ParsedCallVoiceCommand(CallVoiceActionType.WAKE_SCREEN)
        }

        // 7c. Open lock screen / unlock device
        if (matchesAny(
                lower,
                listOf(
                    "unlock phone", "unlock mobile", "unlock device", "open lock screen", "open lockscreen",
                    "lock screen kholo", "lockscreen kholo", "phone unlock karo", "mobile kholo",
                    "lock kholo", "लॉक खोलो", "फोन अनलॉक करो"
                )
            )
        ) {
            return ParsedCallVoiceCommand(CallVoiceActionType.UNLOCK_DEVICE)
        }

        // 7d. Lock screen now
        if (matchesAny(
                lower,
                listOf(
                    "lock phone", "lock screen", "lock the screen", "phone lock karo", "screen band karo",
                    "screen lock karo", "फोन लॉक करो", "स्क्रीन लॉक करो"
                )
            )
        ) {
            return ParsedCallVoiceCommand(
                action = CallVoiceActionType.LOCK_SCREEN,
                requiresConfirmation = true,
                confirmationPrompt = "Lock the phone screen?"
            )
        }

        // 7e. Take screenshot
        if (matchesAny(
                lower,
                listOf(
                    "take screenshot", "take a screenshot", "screenshot", "screenshot lo", "स्क्रीनशॉट लो"
                )
            )
        ) {
            return ParsedCallVoiceCommand(CallVoiceActionType.TAKE_SCREENSHOT)
        }

        // 7f. Open camera
        if (matchesAny(
                lower,
                listOf(
                    "open camera", "launch camera", "camera kholo", "selfie camera", "कैमरा खोलो"
                )
            )
        ) {
            return ParsedCallVoiceCommand(
                action = CallVoiceActionType.OPEN_CAMERA,
                targetQuery = if (lower.contains("selfie") || lower.contains("front")) "selfie" else "photo"
            )
        }

        // 7g. Live fast screen reading
        if (matchesAny(
                lower,
                listOf(
                    "read screen", "read my screen", "read the screen", "what is on my screen",
                    "what's on my screen", "whats on my screen", "live screen read",
                    "screen padho", "screen par kya hai", "screen read karo", "स्क्रीन पढ़ो", "स्क्रीन पर क्या है"
                )
            )
        ) {
            return ParsedCallVoiceCommand(CallVoiceActionType.READ_SCREEN)
        }

        // 8. Call contact: "call Rahul", "Rahul ko call karo", "phone lagao Rahul ko"
        extractCallContactTarget(cleaned)?.let { target ->
            return ParsedCallVoiceCommand(
                action = CallVoiceActionType.CALL_CONTACT,
                targetQuery = target,
                requiresConfirmation = true,
                confirmationPrompt = "Call $target?"
            )
        }

        // 9. Create reminder: "create a reminder ...", "reminder lagao ..."
        if (lower.startsWith("create a reminder") ||
            lower.startsWith("create reminder") ||
            lower.startsWith("set a reminder") ||
            lower.startsWith("remind me") ||
            lower.contains("reminder lagao") ||
            lower.contains("याद दिलाना")
        ) {
            val payload = cleaned
                .replace(REMINDER_PREFIX_REGEX, "")
                .trim()
            return ParsedCallVoiceCommand(
                action = CallVoiceActionType.CREATE_REMINDER,
                targetQuery = payload
            )
        }

        // 10. Create note: "take a note ...", "note likho ..."
        if (lower.startsWith("take a note") ||
            lower.startsWith("create a note") ||
            lower.startsWith("create note") ||
            lower.startsWith("save note") ||
            lower.startsWith("note likho") ||
            lower.startsWith("नोट लिखो")
        ) {
            val payload = cleaned
                .replace(NOTE_PREFIX_REGEX, "")
                .trim()
            return ParsedCallVoiceCommand(
                action = CallVoiceActionType.CREATE_NOTE,
                targetQuery = payload
            )
        }

        // 11. Calendar check
        if (lower.contains("calendar") || lower.contains("schedule") || lower.contains("meeting") || lower.contains("कैलेंडर")) {
            return ParsedCallVoiceCommand(
                action = CallVoiceActionType.CHECK_CALENDAR,
                targetQuery = cleaned
            )
        }

        // 12. Quick calculation
        if (lower.startsWith("calculate ") || lower.startsWith("what is ") || lower.contains("hisab")) {
            val expr = cleaned
                .replace(CALC_PREFIX_REGEX, "")
                .trim()
            if (expr.any { it.isDigit() }) {
                return ParsedCallVoiceCommand(
                    action = CallVoiceActionType.CALCULATE,
                    targetQuery = expr
                )
            }
        }

        return null
    }

    fun stripWakePrefix(raw: String): String {
        var text = raw.trim()
        val prefixes = listOf(
            "hey cailin", "ok cailin", "okay cailin", "hi cailin", "hello cailin", "cailin",
            "हे केलिन", "ओके केलिन", "केलिन"
        )
        for (prefix in prefixes) {
            if (text.lowercase().startsWith(prefix)) {
                text = text.substring(prefix.length).trimStart(',', ' ', ':', '-', '!')
                break
            }
        }
        return text.trim()
    }

    private fun extractCallContactTarget(cleaned: String): String? {
        val lower = cleaned.lowercase()
        ENGLISH_CALL_REGEX.find(cleaned)?.let { m ->
            val target = m.groupValues[1]
                .replace(FILLER_WORDS_REGEX, "")
                .trim()
            if (target.isNotBlank() && !isGenericCallWord(target)) return target
        }
        HINGLISH_CALL_REGEX.find(cleaned)?.let { m ->
            val target = m.groupValues[1].trim()
            if (target.isNotBlank() && !isGenericCallWord(target)) return target
        }
        if (lower.startsWith("call ") && cleaned.length > 5) {
            val candidate = cleaned.substring(5).trim()
            if (!isGenericCallWord(candidate)) return candidate
        }
        return null
    }

    private fun isGenericCallWord(word: String): Boolean {
        val lower = word.lowercase().trim()
        return lower in setOf("the", "this", "a", "call", "band", "cut", "uthao", "hold", "resume")
    }

    private fun matchesAny(text: String, phrases: List<String>): Boolean =
        phrases.any { phrase ->
            text == phrase || text.contains(phrase)
        }
}
