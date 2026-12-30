package com.msgplus.app.util

import java.util.Locale

object OtpExtractor {
    private val otpKeywords = listOf(
        "otp", "one time password", "one-time password", "one time pin", "one-time pin",
        "verification code", "verify code", "security code", "auth code", "login code",
        "passcode", "mpin", "tpin", "pin is", "code is", "code:", "otp:", "otp is",
        "confirmation code", "reset code", "secret code", "access code", "validation code",
        "transaction code", "2fa", "two-factor", "do not share", "never share", "don't share",
        "expires in", "valid for", "enter code", "use code", "verification", "verify your"
    )

    private val knownBrands = listOf(
        "jazzcash" to "JazzCash",
        "jazz cash" to "JazzCash",
        "easypaisa" to "Easypaisa",
        "easy paisa" to "Easypaisa",
        "sadapay" to "SadaPay",
        "nayapay" to "NayaPay",
        "meezan" to "Meezan Bank",
        "hbl" to "HBL",
        "ubl" to "UBL",
        "alfalah" to "Bank Alfalah",
        "mcb" to "MCB",
        "allied" to "ABL",
        "abl" to "ABL",
        "askari" to "Askari Bank",
        "faysal" to "Faysal Bank",
        "bop" to "Bank of Punjab",
        "js bank" to "JS Bank",
        "jsbank" to "JS Bank",
        "zindigi" to "Zindigi",
        "upaisa" to "UPaisa",
        "konnect" to "HBL Konnect",
        "standard chartered" to "Standard Chartered",
        "habibmetro" to "HabibMetro",
        "soneri" to "Soneri Bank",
        "raast" to "Raast",
        "whatsapp" to "WhatsApp",
        "telegram" to "Telegram",
        "google" to "Google",
        "apple" to "Apple",
        "daraz" to "Daraz",
        "foodpanda" to "foodpanda",
        "careem" to "Careem",
        "uber" to "Uber",
        "indrive" to "inDrive",
        "binance" to "Binance",
        "payoneer" to "Payoneer",
        "wise" to "Wise",
        "facebook" to "Facebook",
        "instagram" to "Instagram",
        "tiktok" to "TikTok",
        "microsoft" to "Microsoft",
        "amazon" to "Amazon",
        "netflix" to "Netflix"
    )

    private val explicitPatterns = listOf(
        Regex("""(?i)(?:otp|one[\s-]?time[\s-]?(?:password|pin|code)|verification\s+code|security\s+code|login\s+code|passcode|auth\s+code|confirmation\s+code|secret\s+code|code|pin)\s*(?:is|:|-|for\s+[^:\d]{1,32}is|for\s+[^:\d]{1,32}:)?\s*([0-9]{3}[\s-][0-9]{3}|[0-9]{4,8})\b"""),
        Regex("""(?i)\b([0-9]{3}[\s-][0-9]{3}|[0-9]{4,8})\s+is\s+(?:your|the)\s+(?:otp|one[\s-]?time|verification|security|login|auth|secret|confirmation|access)?\s*(?:code|pin|password|otp)"""),
        Regex("""(?i)\buse\s+([0-9]{3}[\s-][0-9]{3}|[0-9]{4,8})\s+(?:as|to)"""),
        Regex("""(?i)\bg-([0-9]{6})\b""")
    )

    private val fallbackDigitsRegex = Regex("""\b([0-9]{4,8})\b""")

    fun extractCode(body: String, sender: String = ""): String? {
        val lowerBody = body.lowercase(Locale.ROOT)
        val lowerSender = sender.lowercase(Locale.ROOT)
        val hasKeyword = otpKeywords.any { lowerBody.contains(it) }
        val digitCount = sender.count { it.isDigit() }
        val isShortCode = digitCount in 3..6 && !sender.startsWith("+")
        val isKnownSender = knownBrands.any { lowerSender.contains(it.first) || lowerBody.contains(it.first) }

        if (!hasKeyword && !(isKnownSender && lowerBody.contains("code")) && !(isShortCode && lowerBody.contains("pin"))) {
            return null
        }

        for (regex in explicitPatterns) {
            val match = regex.find(body) ?: continue
            val group = match.groups[1] ?: continue
            val digits = group.value.filter { it.isDigit() }
            if (isPlausibleOtp(digits, body, group.range)) {
                return digits
            }
        }

        if (hasKeyword) {
            for (match in fallbackDigitsRegex.findAll(body)) {
                val group = match.groups[1] ?: continue
                val digits = group.value
                if (isPlausibleOtp(digits, body, group.range)) {
                    return digits
                }
            }
        }

        return null
    }

    fun brandName(sender: String, body: String): String {
        val lowerSender = sender.lowercase(Locale.ROOT)
        val lowerBody = body.lowercase(Locale.ROOT)
        knownBrands.firstOrNull { lowerSender.contains(it.first) }?.let { return it.second }
        knownBrands.firstOrNull { lowerBody.contains(it.first) }?.let { return it.second }
        val clean = sender.trim()
        return clean.ifEmpty { "Verification" }
    }

    private fun isPlausibleOtp(digits: String, fullText: String, range: IntRange): Boolean {
        if (digits.length !in 4..8) return false
        val start = range.first
        val endExclusive = range.last + 1

        if (digits.length == 4) {
            val year = digits.toIntOrNull()
            if (year != null && year in 2019..2035) {
                val before = fullText.substring(maxOf(0, start - 2), start)
                if (before.contains('/') || before.contains('-')) return false
            }
        }

        val prefix = fullText.substring(maxOf(0, start - 7), start).lowercase(Locale.ROOT)
        if (prefix.endsWith("rs.") || prefix.endsWith("rs ") || prefix.endsWith("pkr ") || prefix.endsWith("pkr")) {
            return false
        }
        if (prefix.endsWith("****") || prefix.endsWith("xxxx") || prefix.endsWith("ending ")) {
            return false
        }

        if (endExclusive < fullText.length) {
            val next = fullText[endExclusive]
            if (next == '%' || next == '/') return false
            if (next == '.' && endExclusive + 1 < fullText.length && fullText[endExclusive + 1].isDigit()) {
                return false
            }
        }
        return true
    }
}
