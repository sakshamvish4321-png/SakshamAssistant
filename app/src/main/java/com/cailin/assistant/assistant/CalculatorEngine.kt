package com.cailin.assistant.assistant

import kotlin.math.abs

/**
 * Safe deterministic arithmetic calculator for instant during-call calculations
 * without interrupting the call or launching external apps.
 */
object CalculatorEngine {

    data class CalcResult(
        val ok: Boolean,
        val formatted: String,
        val value: Double = 0.0,
        val error: String = ""
    )

    fun evaluate(rawExpression: String): CalcResult {
        val normalized = rawExpression
            .replace("×", "*")
            .replace("x", "*")
            .replace("÷", "/")
            .replace(",", "")
            .replace(Regex("[^0-9.+\\-*/()%\\s]"), "")
            .trim()

        if (normalized.isEmpty()) {
            return CalcResult(false, "", error = "No valid math expression found.")
        }

        return runCatching {
            val parser = Parser(normalized)
            val value = parser.parseExpression()
            parser.expectEnd()
            if (value.isNaN() || value.isInfinite()) {
                CalcResult(false, "", error = "Result is undefined.")
            } else {
                val formatted = formatNumber(value)
                CalcResult(true, formatted, value)
            }
        }.getOrElse {
            CalcResult(false, "", error = it.message ?: "Invalid expression.")
        }
    }

    private fun formatNumber(value: Double): String {
        val rounded = value.toLong()
        return if (abs(value - rounded.toDouble()) < 1e-9) {
            rounded.toString()
        } else {
            "%.4f".format(value).trimEnd('0').trimEnd('.')
        }
    }

    private class Parser(private val src: String) {
        private var pos = 0

        fun expectEnd() {
            skipWhitespace()
            if (pos < src.length) {
                throw IllegalArgumentException("Unexpected token '${src[pos]}'")
            }
        }

        fun parseExpression(): Double {
            var left = parseTerm()
            while (true) {
                skipWhitespace()
                left = when {
                    match('+') -> left + parseTerm()
                    match('-') -> left - parseTerm()
                    else -> return left
                }
            }
        }

        private fun parseTerm(): Double {
            var left = parseFactor()
            while (true) {
                skipWhitespace()
                left = when {
                    match('*') -> left * parseFactor()
                    match('/') -> {
                        val denom = parseFactor()
                        if (denom == 0.0) throw ArithmeticException("Division by zero")
                        left / denom
                    }
                    match('%') -> {
                        val denom = parseFactor()
                        if (denom == 0.0) throw ArithmeticException("Modulo by zero")
                        left % denom
                    }
                    else -> return left
                }
            }
        }

        private fun parseFactor(): Double {
            skipWhitespace()
            if (match('+')) return parseFactor()
            if (match('-')) return -parseFactor()
            if (match('(')) {
                val inner = parseExpression()
                skipWhitespace()
                if (!match(')')) throw IllegalArgumentException("Missing closing ')'")
                return inner
            }
            val start = pos
            while (pos < src.length && (src[pos].isDigit() || src[pos] == '.')) {
                pos++
            }
            if (start == pos) throw IllegalArgumentException("Expected number")
            return src.substring(start, pos).toDouble()
        }

        private fun skipWhitespace() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        private fun match(ch: Char): Boolean {
            if (pos < src.length && src[pos] == ch) {
                pos++
                return true
            }
            return false
        }
    }
}
