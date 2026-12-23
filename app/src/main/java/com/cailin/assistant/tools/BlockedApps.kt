package com.cailin.assistant.tools

/**
 * Code-enforced safety policies for sensitive apps, secrets, card numbers, and risky actions.
 */
object BlockedApps {

    private val blockedKeywords = listOf(
        "bank", "banking", "pay", "paypal", "paytm", "phonepe", "gpay", "tez",
        "wallet", "upi", "bhim", "cred", "stripe", "venmo", "cashapp", "zelle",
        "crypto", "coinbase", "binance", "metamask", "trustwallet",
        "authenticator", "authy", "totp", "2fa", "bitwarden", "1password",
        "lastpass", "dashlane", "keepass", "password", "passkey", "keychain"
    )

    private val blockedPackagesExact = setOf(
        "com.google.android.apps.walletnfcrel",
        "com.google.android.apps.nbu.paisa.user",
        "com.phonepe.app",
        "net.one97.paytm",
        "com.dreamplug.androidapp",
        "com.google.android.apps.authenticator2",
        "com.authy.authy",
        "com.x8bit.bitwarden",
        "com.agilebits.onepassword",
        "com.lastpass.lpandroid",
        "keepass2android.keepass2android"
    )

    private val sensitiveFieldKeywords = listOf(
        "password", "passcode", "pin", "cvv", "cvc", "security code", "card number"
    )

    private val riskyTapLabels = listOf(
        "confirm payment", "place order", "checkout", "purchase",
        "transfer", "send", "post", "publish", "pay", "buy",
        "order", "book", "delete", "remove", "unsend"
    )

    fun isBlockedPackage(pkg: String): Boolean {
        val lower = pkg.trim().lowercase()
        if (lower.isEmpty()) return false
        if (lower in blockedPackagesExact) return true
        return blockedKeywords.any { lower.contains(it) }
    }

    fun isBlockedAppName(name: String): Boolean {
        val lower = name.trim().lowercase()
        if (lower.isEmpty()) return false
        return blockedKeywords.any { lower.contains(it) }
    }

    fun isSensitiveLabel(label: String): Boolean {
        val lower = label.trim().lowercase()
        return sensitiveFieldKeywords.any { kw ->
            val regex = Regex("\\b${Regex.escape(kw)}\\b")
            regex.containsMatchIn(lower)
        }
    }

    fun isRiskyTapLabel(label: String): Boolean {
        val lower = label.trim().lowercase()
        return riskyTapLabels.any { phrase ->
            val regex = Regex("\\b${Regex.escape(phrase)}\\b")
            regex.containsMatchIn(lower)
        }
    }

    /**
     * Detects 13-19 digit payment card numbers using the Luhn checksum.
     */
    fun containsLuhnCardNumber(text: String): Boolean {
        val candidateRegex = Regex("(?:\\d[ -]?){12,22}\\d")
        for (match in candidateRegex.findAll(text)) {
            val digits = match.value.filter { it.isDigit() }
            if (digits.length in 13..19 && passesLuhn(digits)) {
                return true
            }
        }
        return false
    }

    private fun passesLuhn(digits: String): Boolean {
        var sum = 0
        var doubleNext = false
        for (i in digits.length - 1 downTo 0) {
            var d = digits[i] - '0'
            if (doubleNext) {
                d *= 2
                if (d > 9) d -= 9
            }
            sum += d
            doubleNext = !doubleNext
        }
        return sum % 10 == 0
    }
}
