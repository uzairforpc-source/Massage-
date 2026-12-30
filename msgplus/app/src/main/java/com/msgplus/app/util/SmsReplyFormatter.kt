package com.msgplus.app.util

import com.msgplus.app.model.ParsedQuotedSms

object SmsReplyFormatter {
    private const val OPEN_QUOTE = '\u201C'
    private const val CLOSE_QUOTE_DELIM = "\u201D\n\n"

    fun toUnicodeItalic(text: String): String {
        val sb = StringBuilder(text.length * 2)
        for (ch in text) {
            when (ch) {
                in 'A'..'Z' -> sb.appendCodePoint(0x1D608 + (ch - 'A'))
                in 'a'..'z' -> sb.appendCodePoint(0x1D622 + (ch - 'a'))
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun fromUnicodeItalic(text: String): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            when (cp) {
                in 0x1D608..0x1D621 -> sb.append(('A'.code + (cp - 0x1D608)).toChar())
                in 0x1D622..0x1D63B -> sb.append(('a'.code + (cp - 0x1D622)).toChar())
                else -> sb.appendCodePoint(cp)
            }
            i += Character.charCount(cp)
        }
        return sb.toString()
    }

    fun parseQuotedSmsBody(body: String, knownOriginTexts: Set<String>? = null): ParsedQuotedSms? {
        val normalized = body.replace("\r\n", "\n").replace("\r", "\n").trim()
        if (!normalized.startsWith(OPEN_QUOTE)) return null
        val delimIndex = normalized.indexOf(CLOSE_QUOTE_DELIM, startIndex = 1)
        if (delimIndex <= 1) return null

        val rawQuote = normalized.substring(1, delimIndex).trim()
        val rawReply = normalized.substring(delimIndex + CLOSE_QUOTE_DELIM.length).trim()
        if (rawQuote.isEmpty() || rawReply.isEmpty()) return null

        var italicLetters = 0
        var plainAsciiLetters = 0
        var i = 0
        while (i < rawQuote.length) {
            val cp = rawQuote.codePointAt(i)
            if (cp in 0x1D608..0x1D63B) italicLetters++
            else if (cp in 'A'.code..'Z'.code || cp in 'a'.code..'z'.code) plainAsciiLetters++
            i += Character.charCount(cp)
        }

        val decodedQuote = fromUnicodeItalic(rawQuote)
        if (decodedQuote.isEmpty()) return null

        val strongItalic = italicLetters > 0 &&
            (plainAsciiLetters == 0 || italicLetters >= plainAsciiLetters * 5)
        val matchesKnown = knownOriginTexts?.contains(decodedQuote) == true
        if (!strongItalic && !matchesKnown) return null

        return ParsedQuotedSms(quote = decodedQuote, reply = rawReply)
    }

    fun plainPreviewText(body: String, knownOriginTexts: Set<String>? = null): String {
        return parseQuotedSmsBody(body, knownOriginTexts)?.reply ?: body.trim()
    }

    fun formatQuotedSmsBody(quotedText: String, replyText: String): String {
        val baseQuote = parseQuotedSmsBody(quotedText)?.reply
            ?: fromUnicodeItalic(quotedText.trim())
        val cleanQuote = baseQuote.trim()
        val cleanReply = replyText.trim()
        val italicQuote = toUnicodeItalic(cleanQuote)
        return "$OPEN_QUOTE$italicQuote$CLOSE_QUOTE_DELIM$cleanReply"
    }
}
