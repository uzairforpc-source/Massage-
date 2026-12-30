package com.msgplus.app

import com.msgplus.app.emoji.EmojiTextSegment
import com.msgplus.app.emoji.WhatsAppEmojiTokenizer
import com.msgplus.app.util.OtpExtractor
import com.msgplus.app.util.SmsReplyFormatter
import com.msgplus.app.util.ThreadKeyHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MsgPlusCoreTest {

    @Test
    fun threadKeyNormalizesPakistaniAndInternationalNumbers() {
        val a = ThreadKeyHelper.threadMatchKey("+92 300 1234567")
        val b = ThreadKeyHelper.threadMatchKey("03001234567")
        val c = ThreadKeyHelper.threadMatchKey("00923001234567")
        assertEquals(a, b)
        assertEquals(b, c)
    }

    @Test
    fun threadKeyHandlesAlphanumericAndShortCodes() {
        assertEquals("alpha:jazzcash", ThreadKeyHelper.threadMatchKey("JazzCash"))
        assertEquals("alpha:jazzcash", ThreadKeyHelper.threadMatchKey("jazzcash"))
        assertEquals("short:8558", ThreadKeyHelper.threadMatchKey("8558"))
        assertFalse(ThreadKeyHelper.isDialableAddress("JazzCash"))
        assertTrue(ThreadKeyHelper.isDialableAddress("+923001234567"))
    }

    @Test
    fun otpExtractorDetectsBanksAndRejectsAmounts() {
        assertEquals("482913", OtpExtractor.extractCode("Your JazzCash OTP is 482913. Do not share.", "JazzCash"))
        assertEquals("JazzCash", OtpExtractor.brandName("JazzCash", "Your OTP is 482913"))
        assertEquals("901234", OtpExtractor.extractCode("G-901234 is your Google verification code.", "Google"))
        assertEquals("554433", OtpExtractor.extractCode("Use code 554-433 to sign in to Meezan.", "8558"))
        assertNull(OtpExtractor.extractCode("You paid Rs. 5000.00 to merchant.", "HBL"))
        assertNull(OtpExtractor.extractCode("Meet me at 5pm tomorrow.", "+923001234567"))
    }

    @Test
    fun quotedReplyFormatterRoundTripsAndGuardsOrdinaryQuotes() {
        val formatted = SmsReplyFormatter.formatQuotedSmsBody("Hello there", "Sounds great!")
        val parsed = SmsReplyFormatter.parseQuotedSmsBody(formatted)
        assertNotNull(parsed)
        assertEquals("Hello there", parsed?.quote)
        assertEquals("Sounds great!", parsed?.reply)
        assertEquals("Sounds great!", SmsReplyFormatter.plainPreviewText(formatted))

        // Ordinary English inside curly quotes must NOT be mis-parsed as quoted reply
        assertNull(SmsReplyFormatter.parseQuotedSmsBody("\u201CHello\u201D\n\nNice meeting you."))
    }

    @Test
    fun emojiTokenizerMatchesVariationSelectorsSkinTonesAndZwj() {
        val known = setOf(
            WhatsAppEmojiTokenizer.normalizeKey("❤️"),
            WhatsAppEmojiTokenizer.normalizeKey("👍"),
            WhatsAppEmojiTokenizer.normalizeKey("👍🏽"),
            WhatsAppEmojiTokenizer.normalizeKey("😂"),
            WhatsAppEmojiTokenizer.normalizeKey("🇵🇰"),
            WhatsAppEmojiTokenizer.normalizeKey("👨‍👩‍👧‍👦")
        )

        // Incoming unqualified heart from older Android phone matches qualified key
        val segs = WhatsAppEmojiTokenizer.tokenize("Hi ❤👍🏽! 🇵🇰", known)
        val emojis = segs.filterIsInstance<EmojiTextSegment.Emoji>()
        assertEquals(3, emojis.size)
        assertEquals(WhatsAppEmojiTokenizer.normalizeKey("❤️"), emojis[0].lookupKey)
        assertEquals(WhatsAppEmojiTokenizer.normalizeKey("👍🏽"), emojis[1].lookupKey)
        assertEquals(WhatsAppEmojiTokenizer.normalizeKey("🇵🇰"), emojis[2].lookupKey)

        // Emoji-only detection
        assertEquals(2, WhatsAppEmojiTokenizer.isEmojiOnly("😂😂", known))
        assertEquals(1, WhatsAppEmojiTokenizer.isEmojiOnly("👨‍👩‍👧‍👦", known))
        assertEquals(0, WhatsAppEmojiTokenizer.isEmojiOnly("Hi 😂", known))
    }

    @Test
    fun uriRecipientExtractionHandlesSmsSchemes() {
        assertEquals("+923001234567", ThreadKeyHelper.extractUriRecipient("smsto:+923001234567?body=hi"))
        assertEquals("03001234567", ThreadKeyHelper.extractUriRecipient("sms:03001234567"))
        assertEquals("JazzCash", ThreadKeyHelper.extractUriRecipient("smsto:JazzCash"))
    }
}
