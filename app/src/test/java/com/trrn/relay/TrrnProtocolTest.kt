package com.trrn.relay

import com.trrn.relay.protocol.BackoffCalculator
import com.trrn.relay.protocol.EmergencyGuard
import com.trrn.relay.protocol.ImaAdpcmCodec
import com.trrn.relay.protocol.PinRateLimiter
import com.trrn.relay.protocol.ReplayWindow
import com.trrn.relay.protocol.SmsDedupeCache
import com.trrn.relay.protocol.TrrnConstants
import com.trrn.relay.protocol.UdpAudioCipher
import com.trrn.relay.protocol.VoiceBoostProcessor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.math.sin

class TrrnProtocolTest {
    @Test
    fun emergencyNumbersAreBlocked() {
        assertTrue(EmergencyGuard.isEmergencyNumber("911"))
        assertTrue(EmergencyGuard.isEmergencyNumber("112"))
        assertTrue(EmergencyGuard.isEmergencyNumber("999"))
        assertFalse(EmergencyGuard.isEmergencyNumber("+14155550199"))
    }

    @Test
    fun exponentialBackoffScalesAndCaps() {
        assertEquals(1000L, BackoffCalculator.nextDelayMs(0))
        assertEquals(2000L, BackoffCalculator.nextDelayMs(1))
        assertEquals(4000L, BackoffCalculator.nextDelayMs(2))
        assertEquals(30000L, BackoffCalculator.nextDelayMs(6))
    }

    @Test
    fun udpAudioCipherRoundTripsPcmFrame() {
        val cipher = UdpAudioCipher("tok_test_secret_123")
        val pcm = ByteArray(TrrnConstants.PCM_BYTES_PER_FRAME) { (it % 127).toByte() }
        val packet = cipher.encryptFrame(pcm, 7, 1000, compressAdpcm = false)
        val decrypted = cipher.decryptFrame(packet, packet.size)
        assertNotNull(decrypted)
        assertEquals(7, decrypted!!.first)
        assertArrayEquals(pcm, decrypted.second)
    }

    @Test
    fun udpAudioCipherCompressesAndRoundTripsAdpcmFrame() {
        val cipher = UdpAudioCipher("tok_adpcm_secret_456")
        val pcm = ByteArray(TrrnConstants.PCM_BYTES_PER_FRAME)
        for (i in 0 until TrrnConstants.SAMPLES_PER_FRAME) {
            val sample = (sin(i * 0.15) * 12000.0).toInt().toShort()
            pcm[i * 2] = (sample.toInt() and 0xFF).toByte()
            pcm[i * 2 + 1] = ((sample.toInt() ushr 8) and 0xFF).toByte()
        }
        val packet = cipher.encryptFrame(pcm, 1, 1000, compressAdpcm = true, useOpus = false)
        assertEquals("ADPCM flag byte should be 0x03", 0x03.toByte(), packet[3])
        assertTrue("ADPCM packet should be far smaller than raw PCM", packet.size < 250)
        val decrypted = cipher.decryptFrame(packet, packet.size)
        assertNotNull(decrypted)
        assertEquals(TrrnConstants.PCM_BYTES_PER_FRAME, decrypted!!.second.size)
    }

    @Test
    fun udpAudioCipherCompressesAndRoundTripsOpusFrame() {
        val cipher = UdpAudioCipher("tok_opus_secret_789")
        val pcm = ByteArray(TrrnConstants.PCM_BYTES_PER_FRAME)
        for (i in 0 until TrrnConstants.SAMPLES_PER_FRAME) {
            val sample = (sin(i * 0.15) * 12000.0).toInt().toShort()
            pcm[i * 2] = (sample.toInt() and 0xFF).toByte()
            pcm[i * 2 + 1] = ((sample.toInt() ushr 8) and 0xFF).toByte()
        }
        // Encode a couple of frames so Opus stabilizes bitrate/frame size
        var lastPacket: ByteArray? = null
        for (seq in 1..3) {
            val packet = cipher.encryptFrame(pcm, seq, seq * 20, compressAdpcm = true, useOpus = true)
            assertEquals("Opus flag byte should be 0x05", 0x05.toByte(), packet[3])
            val decrypted = cipher.decryptFrame(packet, packet.size)
            assertNotNull("Opus frame $seq must decrypt and decode cleanly", decrypted)
            assertEquals(seq, decrypted!!.first)
            assertEquals(TrrnConstants.PCM_BYTES_PER_FRAME, decrypted.second.size)
            lastPacket = packet
        }
        assertTrue("Opus packet should be compact (< 160 bytes)", lastPacket!!.size < 160)
    }

    @Test
    fun udpAudioCipherRejectsPlaintextAndReplayPackets() {
        val cipher = UdpAudioCipher("tok_sec_789")
        val fakePlaintext = ByteBuffer.allocate(TrrnConstants.UDP_HEADER_SIZE + TrrnConstants.GCM_NONCE_SIZE + 32)
            .putShort(TrrnConstants.UDP_MAGIC)
            .put(TrrnConstants.PROTOCOL_VERSION.toByte())
            .put(0x00.toByte()) // plaintext flag MUST be rejected
            .putInt(1)
            .putInt(100)
            .array()
        assertNull(cipher.decryptFrame(fakePlaintext, fakePlaintext.size))

        val pcm = ByteArray(TrrnConstants.PCM_BYTES_PER_FRAME)
        val valid = cipher.encryptFrame(pcm, 42, 2000, compressAdpcm = false)
        assertNotNull(cipher.decryptFrame(valid, valid.size))
        assertNull("Replayed packet must be rejected", cipher.decryptFrame(valid, valid.size))
    }

    @Test
    fun imaAdpcmMatches4To1Size() {
        val pcm = ByteArray(TrrnConstants.PCM_BYTES_PER_FRAME)
        val encoded = ImaAdpcmCodec.encode(pcm)
        assertEquals(164, encoded.size)
        val decoded = ImaAdpcmCodec.decode(encoded)
        assertEquals(TrrnConstants.PCM_BYTES_PER_FRAME, decoded.size)
    }

    @Test
    fun replayWindowAcceptsOutOfOrderAndRejectsDupes() {
        val rw = ReplayWindow(64)
        assertTrue(rw.accept(10))
        assertTrue(rw.accept(8))
        assertFalse(rw.accept(10))
        assertFalse(rw.accept(8))
        assertTrue(rw.accept(12))
        assertTrue(rw.accept(11))
        assertFalse(rw.accept(11))
    }

    @Test
    fun pinRateLimiterLocksOutAfterRepeatedFailures() {
        val limiter = PinRateLimiter(maxFreeAttempts = 3, baseLockoutMs = 15_000L, maxLockoutMs = 60_000L)
        assertEquals(0L, limiter.recordFailure("192.168.1.5", 1000L))
        assertEquals(0L, limiter.recordFailure("192.168.1.5", 2000L))
        assertTrue(limiter.recordFailure("192.168.1.5", 3000L) >= 15_000L)
        assertTrue(limiter.remainingLockoutMs("192.168.1.5", 4000L) > 0L)
        limiter.recordSuccess("192.168.1.5")
        assertEquals(0L, limiter.remainingLockoutMs("192.168.1.5", 4000L))
    }

    @Test
    fun smsDedupeCacheHandlesMultipleSenders() {
        val cache = SmsDedupeCache(maxEntries = 16, windowMs = 5_000L)
        assertFalse(cache.isDuplicate("+923001111111", "OTP 1234", 1000L))
        assertFalse(cache.isDuplicate("+923002222222", "Hello", 1100L))
        assertTrue(cache.isDuplicate("+923001111111", "OTP 1234", 2000L))
        assertFalse(cache.isDuplicate("+923001111111", "OTP 1234", 7000L))
    }

    @Test
    fun voiceBoostDefaultsTo160AndLimitsWithoutOverflow() {
        assertEquals(160, VoiceBoostProcessor.DEFAULT_PERCENT)
        assertEquals(100, VoiceBoostProcessor.clampPercent(50))
        assertEquals(200, VoiceBoostProcessor.clampPercent(250))

        // 100% leaves frame untouched
        val quiet = ByteArray(4)
        quiet[0] = (1000 and 0xFF).toByte()
        quiet[1] = ((1000 ushr 8) and 0xFF).toByte()
        quiet[2] = (-1000 and 0xFF).toByte()
        quiet[3] = ((-1000 ushr 8) and 0xFF).toByte()
        val untouched = quiet.copyOf()
        VoiceBoostProcessor.applyInPlace(untouched, 100)
        assertArrayEquals(quiet, untouched)

        // 160% gives ~1.6x linear boost on normal speech levels
        val boosted = quiet.copyOf()
        VoiceBoostProcessor.applyInPlace(boosted, 160)
        val pos = ((boosted[1].toInt() shl 8) or (boosted[0].toInt() and 0xFF)).toShort().toInt()
        val neg = ((boosted[3].toInt() shl 8) or (boosted[2].toInt() and 0xFF)).toShort().toInt()
        assertEquals(1600, pos)
        assertEquals(-1600, neg)

        // Max peaks stay smoothly limited below Int16 ceiling without wrap-around
        val peakPos = VoiceBoostProcessor.boostSample(32767, 1.6)
        val peakNeg = VoiceBoostProcessor.boostSample(-32767, 1.6)
        assertTrue("Positive peak should stay safely limited", peakPos in 28000..32767)
        assertTrue("Negative peak should stay safely limited", peakNeg in -32767..-28000)
    }

    @Test
    fun volumeHotspotDetectorHandlesBothButtonsAndThreeSecondHold() {
        val detector = com.trrn.relay.protocol.VolumeHotspotDetector()
        // Both buttons pressed within 450ms triggers BOTH_BUTTONS
        assertNull(detector.onVolumeUp(true, 1_000L))
        assertEquals(
            com.trrn.relay.protocol.VolumeHotspotTrigger.BOTH_BUTTONS,
            detector.onVolumeDown(true, 1_250L)
        )
        // Release both
        assertNull(detector.onVolumeUp(false, 1_400L))
        assertNull(detector.onVolumeDown(false, 1_400L))

        // Early release of Volume Down cancels 3s hold
        assertNull(detector.onVolumeDown(true, 5_000L))
        assertNull(detector.checkHold(7_500L))
        assertNull(detector.onVolumeDown(false, 7_600L))
        assertNull(detector.checkHold(9_000L))

        // Continuous 3s hold triggers VOLUME_DOWN_HOLD once
        assertNull(detector.onVolumeDown(true, 10_000L))
        assertNull(detector.checkHold(12_999L))
        assertEquals(
            com.trrn.relay.protocol.VolumeHotspotTrigger.VOLUME_DOWN_HOLD,
            detector.checkHold(13_000L)
        )
        assertNull(detector.checkHold(15_000L))
    }
}
