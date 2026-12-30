package com.msgplus.app.util

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object ThreadKeyHelper {

    fun threadMatchKey(rawAddress: String): String {
        val trimmed = rawAddress.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.any { it.isLetter() }) {
            return "alpha:${trimmed.lowercase(Locale.ROOT)}"
        }
        val digits = trimmed.filter { it.isDigit() }
        if (digits.isEmpty()) return "raw:${trimmed.lowercase(Locale.ROOT)}"
        if (digits.length <= 6) {
            return "short:$digits"
        }
        // Normalize Pakistani +92 / 0092 / 0 numbers and general international trailing 10 digits
        val normalized = when {
            digits.startsWith("0092") && digits.length >= 13 -> digits.drop(4)
            digits.startsWith("92") && digits.length >= 12 -> digits.drop(2)
            digits.startsWith("0") && digits.length >= 10 -> digits.drop(1)
            else -> digits
        }
        return if (normalized.length > 10) normalized.takeLast(10) else normalized
    }

    fun sanitizePhoneDial(raw: String): String =
        raw.filter { it in "0123456789+*#" }

    fun sanitizeSmsRecipient(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.any { it.isLetter() }) {
            return trimmed.filterNot { it.isISOControl() }.trim()
        }
        val cleaned = sanitizePhoneDial(trimmed)
        return cleaned.ifEmpty { trimmed }
    }

    fun isDialableAddress(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isLetter() }) return false
        return trimmed.count { it.isDigit() } >= 3
    }

    fun extractUriRecipient(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val withoutScheme = raw
            .substringAfter(":", raw)
            .substringBefore("?")
            .trim()
        return try {
            java.net.URLDecoder.decode(withoutScheme, "UTF-8")
                .split(",", ";")
                .firstOrNull()
                ?.trim()
                .orEmpty()
        } catch (_: Throwable) {
            withoutScheme
        }
    }

    fun initialsFor(name: String): String {
        val clean = name.trim()
        if (clean.isEmpty()) return "?"
        val words = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val letters = words.mapNotNull { w -> w.firstOrNull { it.isLetter() } }
        return when {
            letters.size >= 2 -> "${letters[0]}${letters[1]}".uppercase(Locale.ROOT)
            letters.size == 1 -> letters[0].uppercaseChar().toString()
            else -> "#"
        }
    }

    fun formatThreadTimestamp(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (timestampMs <= 0L) return ""
        val calNow = Calendar.getInstance().apply { timeInMillis = nowMs }
        val calMsg = Calendar.getInstance().apply { timeInMillis = timestampMs }
        val sameYear = calNow.get(Calendar.YEAR) == calMsg.get(Calendar.YEAR)
        val sameDay = sameYear && calNow.get(Calendar.DAY_OF_YEAR) == calMsg.get(Calendar.DAY_OF_YEAR)
        if (sameDay) {
            return SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(timestampMs))
        }
        val yesterday = Calendar.getInstance().apply {
            timeInMillis = nowMs
            add(Calendar.DAY_OF_YEAR, -1)
        }
        if (yesterday.get(Calendar.YEAR) == calMsg.get(Calendar.YEAR) &&
            yesterday.get(Calendar.DAY_OF_YEAR) == calMsg.get(Calendar.DAY_OF_YEAR)
        ) {
            return "Yesterday"
        }
        val diffDays = ((nowMs - timestampMs) / 86_400_000L)
        if (diffDays in 0..6) {
            return SimpleDateFormat("EEE", Locale.getDefault()).format(Date(timestampMs))
        }
        val pattern = if (sameYear) "MMM d" else "d/M/yy"
        return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(timestampMs))
    }

    fun formatDaySeparator(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (timestampMs <= 0L) return ""
        val calNow = Calendar.getInstance().apply { timeInMillis = nowMs }
        val calMsg = Calendar.getInstance().apply { timeInMillis = timestampMs }
        val sameYear = calNow.get(Calendar.YEAR) == calMsg.get(Calendar.YEAR)
        if (sameYear && calNow.get(Calendar.DAY_OF_YEAR) == calMsg.get(Calendar.DAY_OF_YEAR)) {
            return "Today"
        }
        val yesterday = Calendar.getInstance().apply {
            timeInMillis = nowMs
            add(Calendar.DAY_OF_YEAR, -1)
        }
        if (yesterday.get(Calendar.YEAR) == calMsg.get(Calendar.YEAR) &&
            yesterday.get(Calendar.DAY_OF_YEAR) == calMsg.get(Calendar.DAY_OF_YEAR)
        ) {
            return "Yesterday"
        }
        val pattern = if (sameYear) "EEEE, MMM d" else "MMM d, yyyy"
        return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(timestampMs))
    }

    fun formatMessageTime(timestampMs: Long): String {
        if (timestampMs <= 0L) return ""
        return SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(timestampMs))
    }

    fun isSameDay(aMs: Long, bMs: Long): Boolean {
        val ca = Calendar.getInstance().apply { timeInMillis = aMs }
        val cb = Calendar.getInstance().apply { timeInMillis = bMs }
        return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR) &&
            ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR)
    }
}
