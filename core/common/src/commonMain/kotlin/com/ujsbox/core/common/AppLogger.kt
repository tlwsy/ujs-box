package com.ujsbox.core.common

/** Drop the whole message on secret-bearing input, including multi-line headers, JSON and query strings. */
object AppLogger {
    private val sensitive = Regex("cookie|token|password|passwd|authorization|ticket|session|castgc|pwd(?:default)?encryptsalt|execution|\\blt\\b|captcha|username|student[_-]?id", RegexOption.IGNORE_CASE)
    fun redact(message: String): String = if (sensitive.containsMatchIn(message)) "[REDACTED]" else message
    fun info(message: String) { platformLog(redact(message)) }
}
internal expect fun platformLog(message: String)
