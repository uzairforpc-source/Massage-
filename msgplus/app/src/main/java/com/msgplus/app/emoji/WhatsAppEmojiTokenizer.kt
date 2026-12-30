package com.msgplus.app.emoji

/**
 * Pure Kotlin longest-match-first Unicode emoji tokenizer.
 * Recognizes multi-codepoint ZWJ emojis, Fitzpatrick skin-tone modifiers, variation selectors
 * (U+FE0F / U+FE0E), keycap sequences, and regional indicator flags so every emoji sent by any
 * Android/iOS device resolves cleanly to its WhatsApp-style bitmap tile.
 */
sealed class EmojiTextSegment {
    data class Plain(val text: String) : EmojiTextSegment()
    data class Emoji(val raw: String, val lookupKey: String) : EmojiTextSegment()
}

object WhatsAppEmojiTokenizer {

    /**
     * Strips U+FE0F/U+FE0E variation selectors so both qualified ("❤️" = U+2764 U+FE0F)
     * and unqualified ("❤" = U+2764) incoming Android SMS emojis hit the exact same tile.
     */
    fun normalizeKey(emoji: String): String {
        val sb = StringBuilder(emoji.length)
        var i = 0
        while (i < emoji.length) {
            val cp = emoji.codePointAt(i)
            if (cp != 0xFE0F && cp != 0xFE0E) {
                sb.appendCodePoint(cp)
            }
            i += Character.charCount(cp)
        }
        return sb.toString()
    }

    /**
     * Tokenizes [text] using [knownKeys] (normalized emoji strings present in the catalog).
     * Scans with a bounded greedy longest-match window so ZWJ family/profession sequences
     * and skin-toned emojis never split prematurely into separate icons.
     */
    fun tokenize(text: String, knownKeys: Set<String>, maxCharLen: Int = 28): List<EmojiTextSegment> {
        if (text.isEmpty() || knownKeys.isEmpty()) {
            return if (text.isEmpty()) emptyList() else listOf(EmojiTextSegment.Plain(text))
        }

        val result = ArrayList<EmojiTextSegment>()
        val plainBuf = StringBuilder()
        var i = 0
        val len = text.length

        fun flushPlain() {
            if (plainBuf.isNotEmpty()) {
                result.add(EmojiTextSegment.Plain(plainBuf.toString()))
                plainBuf.setLength(0)
            }
        }

        while (i < len) {
            val cp = text.codePointAt(i)
            // Fast path: plain ASCII letters/digits/spaces (except keycap starters '#','*','0'..'9')
            val isKeycapStarter = cp == '#'.code || cp == '*'.code || cp in '0'.code..'9'.code
            if (cp < 0x80 && !isKeycapStarter) {
                plainBuf.append(cp.toChar())
                i += 1
                continue
            }

            // Collect valid UTF-16 boundary end indices up to maxCharLen from i
            var matchedEnd = -1
            var matchedKey = ""
            var cursor = i
            val limit = minOf(len, i + maxCharLen)
            val normBuf = StringBuilder()

            while (cursor < limit) {
                val c = text.codePointAt(cursor)
                val nextCursor = cursor + Character.charCount(c)
                if (c != 0xFE0F && c != 0xFE0E) {
                    normBuf.appendCodePoint(c)
                }
                val candidateKey = normBuf.toString()
                if (candidateKey.isNotEmpty() && knownKeys.contains(candidateKey)) {
                    // If a trailing FE0F immediately follows, absorb it into the raw slice
                    var absorbEnd = nextCursor
                    while (absorbEnd < len) {
                        val trail = text.codePointAt(absorbEnd)
                        if (trail == 0xFE0F || trail == 0xFE0E) {
                            absorbEnd += Character.charCount(trail)
                        } else {
                            break
                        }
                    }
                    matchedEnd = absorbEnd
                    matchedKey = candidateKey
                }
                cursor = nextCursor
                // Stop early if next char is plain space or newline or basic ASCII letter
                if (cursor < limit) {
                    val peek = text.codePointAt(cursor)
                    if (peek < 0x80 && peek != '#'.code && peek != '*'.code && peek !in '0'.code..'9'.code) {
                        break
                    }
                }
            }

            if (matchedEnd > i) {
                flushPlain()
                result.add(EmojiTextSegment.Emoji(text.substring(i, matchedEnd), matchedKey))
                i = matchedEnd
            } else {
                plainBuf.appendCodePoint(cp)
                i += Character.charCount(cp)
            }
        }
        flushPlain()
        return result
    }

    /**
     * Returns true if the entire trimmed text consists solely of 1..3 WhatsApp emojis
     * (so single-emoji messages can render larger, just like WhatsApp!).
     */
    fun isEmojiOnly(text: String, knownKeys: Set<String>, maxCount: Int = 3): Int {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || knownKeys.isEmpty()) return 0
        val segments = tokenize(trimmed, knownKeys)
        var emojiCount = 0
        for (seg in segments) {
            when (seg) {
                is EmojiTextSegment.Emoji -> emojiCount++
                is EmojiTextSegment.Plain -> if (seg.text.isNotBlank()) return 0
            }
        }
        return if (emojiCount in 1..maxCount) emojiCount else 0
    }
}
