package com.trrn.relay.protocol

import android.net.Uri
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object TrrnConstants {
    const val WS_PORT = 47800
    const val UDP_PORT = 47804
    const val UDP_DISCOVERY_PORT = 47805
    const val SCREEN_MIRROR_PORT = 47806
    const val MDNS_SERVICE_TYPE = "_trrn._tcp."
    const val PROTOCOL_VERSION = 1

    const val SAMPLE_RATE_HZ = 16000
    const val CHANNELS = 1
    const val FRAME_DURATION_MS = 20
    const val SAMPLES_PER_FRAME = 320
    const val PCM_BYTES_PER_FRAME = 640

    const val UDP_MAGIC: Short = 0x5452 // "TR"
    const val UDP_HEADER_SIZE = 12
    const val GCM_NONCE_SIZE = 12
    const val GCM_TAG_BITS = 128
}

enum class AppRole {
    GATEWAY,
    TERMINAL
}

enum class CallState {
    IDLE,
    DIALING,
    RINGING,
    ACTIVE,
    ENDED,
    FAILED
}

enum class AudioHalStatus {
    SUPPORTED,
    UNSUPPORTED_TELEPHONY_SINK,
    UNSUPPORTED_VOICE_CALL_SOURCE,
    NO_ROOT_PRIVILEGE
}

@Serializable
data class SimSlotInfo(
    val slotIndex: Int,
    val label: String,
    val carrier: String,
    val ready: Boolean,
    val signalBars: Int, // 0..4 Android signal bars
    val networkType: String = "",
    val accountId: String? = null
)

@Serializable
data class ContactEntry(
    val id: String,
    val name: String,
    val phone: String
)

@Serializable
data class CallLogEntry(
    val id: String,
    val number: String,
    val simSlot: Int = 0,
    val callType: String = "outgoing", // "incoming", "outgoing", "missed", "rejected"
    val durationSec: Int = 0,
    val timestampMs: Long = 0L,
    val timestamp: String = ""
)

@Serializable
data class SmsMessageEntry(
    val id: String,
    val address: String,
    val body: String,
    val direction: String, // "in" or "out"
    val timestamp: Long,
    val simSlot: Int = 0,
    val status: String = "sent", // "sending", "sent", "failed"
    val error: String? = null,
    val requestId: String? = null
)

@Serializable
data class PairingPayload(
    val deviceId: String,
    val deviceName: String,
    val ip: String,
    val port: Int,
    val token: String,
    val pin: String,
    val protocolVersion: Int = TrrnConstants.PROTOCOL_VERSION
) {
    fun toUriString(): String {
        return Uri.Builder()
            .scheme("trrn")
            .authority("pair")
            .appendQueryParameter("id", deviceId)
            .appendQueryParameter("name", deviceName)
            .appendQueryParameter("ip", ip)
            .appendQueryParameter("port", port.toString())
            .appendQueryParameter("token", token)
            .appendQueryParameter("pin", pin)
            .appendQueryParameter("v", protocolVersion.toString())
            .build()
            .toString()
    }

    companion object {
        fun parseUri(raw: String): Result<PairingPayload> {
            return runCatching {
                val uri = Uri.parse(raw.trim())
                require(uri.scheme == "trrn" && uri.host == "pair") {
                    "Unsupported QR scheme. Expected trrn://pair"
                }
                val id = uri.getQueryParameter("id").orEmpty()
                val ip = uri.getQueryParameter("ip").orEmpty()
                val token = uri.getQueryParameter("token").orEmpty()
                val pin = uri.getQueryParameter("pin").orEmpty()
                val port = uri.getQueryParameter("port")?.toIntOrNull() ?: TrrnConstants.WS_PORT
                val version = uri.getQueryParameter("v")?.toIntOrNull() ?: TrrnConstants.PROTOCOL_VERSION
                val name = uri.getQueryParameter("name") ?: "Trrn Gateway"
                require(id.isNotBlank() && ip.isNotBlank() && token.isNotBlank()) {
                    "Missing required pairing fields (id, ip, token)"
                }
                require(pin.matches(Regex("^\\d{6}$"))) {
                    "Invalid 6-digit pairing PIN"
                }
                PairingPayload(id, name, ip, port, token, pin, version)
            }
        }
    }
}

@Serializable
data class DiscoveredGateway(
    val deviceId: String,
    val deviceName: String,
    val ip: String,
    val port: Int = TrrnConstants.WS_PORT,
    val udpPort: Int = TrrnConstants.UDP_PORT,
    val protocolVersion: Int = TrrnConstants.PROTOCOL_VERSION,
    val simCarrier: String = "Unknown",
    val audioHalStatus: String = AudioHalStatus.SUPPORTED.name
)

@Serializable
data class SignalingEnvelope(
    val type: String,
    val protocolVersion: Int = TrrnConstants.PROTOCOL_VERSION,
    val deviceId: String? = null,
    val deviceName: String? = null,
    val role: String? = null,
    val token: String? = null,
    val pin: String? = null,
    val sessionToken: String? = null,
    val number: String? = null,
    val simSlot: Int? = null,
    val requestId: String? = null,
    val state: String? = null,
    val reason: String? = null,
    val code: String? = null,
    val message: String? = null,
    val udpPort: Int? = null,
    val sampleRate: Int? = null,
    val channels: Int? = null,
    val frameDurationMs: Int? = null,
    val encrypted: Boolean? = null,
    val seq: Long? = null,
    val timestamp: Long? = null,
    val from: String? = null,
    val to: String? = null,
    val body: String? = null,
    val preview: String? = null,
    val success: Boolean? = null,
    val contacts: List<ContactEntry>? = null,
    val messages: List<SmsMessageEntry>? = null,
    val smsMessage: SmsMessageEntry? = null,
    val callLogs: List<CallLogEntry>? = null,
    val direction: String? = null, // "in" or "out"
    val ussdCode: String? = null,
    val canReply: Boolean? = null,
    val canCancel: Boolean? = null,
    val ssid: String? = null,
    val simReady: Boolean? = null,
    val simCarrier: String? = null,
    val simSlots: List<SimSlotInfo>? = null,
    val activeSimSlot: Int? = null,
    val rootGranted: Boolean? = null,
    val captureAudioOutput: Boolean? = null,
    val modifyAudioRouting: Boolean? = null,
    val audioHalStatus: String? = null,
    val audioDiagnostic: String? = null,
    val localIp: String? = null,
    val knownAddresses: List<String>? = null,
    val connectedTerminals: Int? = null,
    val activeNumber: String? = null,
    val sinceTimestamp: Long? = null,
    val isDelta: Boolean? = null,
    val dtmfDigit: String? = null,
    val isOnHold: Boolean? = null,
    val waitingNumber: String? = null,
    val waitingRequestId: String? = null,
    val waitingSimSlot: Int? = null,
    val recording: Boolean? = null,
    val recordingId: String? = null,
    val recordings: List<CallRecordingEntry>? = null,
    val recordingBase64: String? = null,
    val deliveryStatus: String? = null, // "sent", "delivered", "failed"
    val messageId: String? = null,
    val blockedNumber: String? = null,
    val blockedNumbers: List<String>? = null,
    val codec: String? = null, // "opus", "adpcm", or "pcm"
    val udpSessionKey: String? = null,
    val securityHardened: Boolean? = null,
    val mobileDataEnabled: Boolean? = null,
    val dataSimSlot: Int? = null,
    val hotspotEnabled: Boolean? = null,
    val hotspotSsid: String? = null,
    val hotspotPassword: String? = null,
    val wifiEnabled: Boolean? = null,
    val bluetoothEnabled: Boolean? = null,
    val airplaneModeEnabled: Boolean? = null,
    val flashlightEnabled: Boolean? = null,
    val ringerMode: String? = null,
    val batteryPercent: Int? = null,
    val batteryCharging: Boolean? = null,
    val screenOn: Boolean? = null,
    val controlAction: String? = null,
    val controlValue: String? = null,
    val screenQuality: String? = null, // "smooth", "balanced", "saver"
    val mirrorActive: Boolean? = null,
    val mirrorPort: Int? = null,
    val screenWidth: Int? = null,
    val screenHeight: Int? = null,
    val touchAction: String? = null, // "tap", "swipe", "long_press"
    val touchX: Double? = null,
    val touchY: Double? = null,
    val touchEndX: Double? = null,
    val touchEndY: Double? = null,
    val touchDurationMs: Int? = null,
    val keyAction: String? = null,
    val inputText: String? = null,
    val appVersionName: String? = null,
    val appVersionCode: Long? = null,
    val apkFileName: String? = null,
    val apkPackageName: String? = null,
    val apkSizeBytes: Long? = null,
    val apkSha256: String? = null,
    val apkProgress: Double? = null,
    val captureTag: String? = null,
    val diagInCall: Boolean? = null,
    val diagChunkIndex: Int? = null,
    val diagTotalChunks: Int? = null,
    val diagChunkData: String? = null,
    val diagTotalBytes: Int? = null,
    val diagModel: String? = null,
    val diagMutedSpeakerCount: Int? = null,
    val diagMutedMicCount: Int? = null,
    val diagCallState: String? = null,
    val voiceBoostPercent: Int? = null,
    val hotspotBand: String? = null, // "5ghz", "2.4ghz", "auto", "off"
    val wifiSsid: String? = null,
    val wifiPassword: String? = null,
    val wifiNetworks: List<WifiNetworkEntry>? = null,
    val internetSource: String? = null, // "wifi", "mobile_data", "none"
    val ringVolume: Int? = null,
    val ringMaxVolume: Int? = null,
    val mediaVolume: Int? = null,
    val mediaMaxVolume: Int? = null,
    val alarmVolume: Int? = null,
    val alarmMaxVolume: Int? = null,
    val callVolume: Int? = null,
    val callMaxVolume: Int? = null
)

@Serializable
data class WifiNetworkEntry(
    val ssid: String,
    val signalLevel: Int = 0, // 0..4 bars
    val rssi: Int = -100,
    val secured: Boolean = true,
    val securityType: String = "wpa2", // "open", "wpa2", "wpa3"
    val connected: Boolean = false,
    val saved: Boolean = false,
    val frequencyMhz: Int = 0
)

@Serializable
data class CallRecordingEntry(
    val id: String,
    val number: String,
    val direction: String = "out",
    val durationSec: Int = 0,
    val sizeBytes: Long = 0L,
    val timestampMs: Long = 0L
)

object TrrnJson {
    val codec = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun encode(envelope: SignalingEnvelope): String = codec.encodeToString(envelope)
    fun decode(raw: String): SignalingEnvelope = codec.decodeFromString(raw)
}

object EmergencyGuard {
    private val emergencyNumbers = setOf(
        "911", "112", "999", "000", "110", "111", "118", "119",
        "100", "101", "102", "103", "104", "108", "190", "192", "193",
        "995", "997", "998"
    )

    fun sanitize(raw: String): String = raw.replace(Regex("[^\\d+*#]"), "")

    fun isUssdCode(raw: String): Boolean {
        val cleaned = sanitize(raw)
        return cleaned.length >= 3 && Regex("^[#*][\\d*#]+#$").matches(cleaned)
    }

    fun isEmergencyNumber(raw: String): Boolean {
        val digits = raw.replace(Regex("[^\\d]"), "")
        if (digits.isEmpty()) return false
        if (digits in emergencyNumbers) return true
        if (digits.length <= 5 && (digits.endsWith("911") || digits.endsWith("112") || digits.endsWith("999"))) {
            val prefix = digits.dropLast(3)
            return prefix in setOf("", "0", "1", "9", "01", "00")
        }
        return false
    }
}

object BackoffCalculator {
    fun nextDelayMs(attempt: Int, baseMs: Long = 1000L, maxMs: Long = 30000L): Long {
        val shift = attempt.coerceIn(0, 10)
        return (baseMs shl shift).coerceAtMost(maxMs)
    }
}

enum class UdpDirection(val label: String) {
    GATEWAY_TO_TERMINAL("g2t"),
    TERMINAL_TO_GATEWAY("t2g")
}

class UdpAudioCipher(
    authToken: String,
    private val allowPlaintextFallback: Boolean = false,
    sendDirection: UdpDirection? = null,
    recvDirection: UdpDirection? = null
) {
    private val sendKey: SecretKeySpec
    private val recvKey: SecretKeySpec
    private val sessionNoncePrefix = ByteArray(4)
    private val nonceCounter = java.util.concurrent.atomic.AtomicLong(1L)
    private val replayWindow = ReplayWindow(windowSize = 64)
    private val opusCodec = OpusCodec()
    private val cipherThreadLocal = object : ThreadLocal<Cipher>() {
        override fun initialValue(): Cipher = Cipher.getInstance("AES/GCM/NoPadding")
    }

    init {
        val baseBytes = authToken.toByteArray(Charsets.UTF_8)
        sendKey = if (sendDirection != null) {
            SecretKeySpec(MessageDigest.getInstance("SHA-256").digest("$authToken:${sendDirection.label}".toByteArray(Charsets.UTF_8)), "AES")
        } else {
            SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(baseBytes), "AES")
        }
        recvKey = if (recvDirection != null) {
            SecretKeySpec(MessageDigest.getInstance("SHA-256").digest("$authToken:${recvDirection.label}".toByteArray(Charsets.UTF_8)), "AES")
        } else {
            SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(baseBytes), "AES")
        }
        SecureRandom().nextBytes(sessionNoncePrefix)
    }

    fun resetReplayWindow() {
        replayWindow.reset()
        opusCodec.reset()
    }

    fun encryptFrame(
        pcmPayload: ByteArray,
        sequence: Int,
        timestampMs: Int,
        compressAdpcm: Boolean = true,
        useOpus: Boolean = true
    ): ByteArray {
        val counter = nonceCounter.getAndIncrement()
        val nonce = ByteArray(TrrnConstants.GCM_NONCE_SIZE)
        nonce[0] = sessionNoncePrefix[0]
        nonce[1] = sessionNoncePrefix[1]
        nonce[2] = sessionNoncePrefix[2]
        nonce[3] = sessionNoncePrefix[3]
        nonce[4] = (counter ushr 56).toByte()
        nonce[5] = (counter ushr 48).toByte()
        nonce[6] = (counter ushr 40).toByte()
        nonce[7] = (counter ushr 32).toByte()
        nonce[8] = (counter ushr 24).toByte()
        nonce[9] = (counter ushr 16).toByte()
        nonce[10] = (counter ushr 8).toByte()
        nonce[11] = counter.toByte()

        val canCompress = compressAdpcm && pcmPayload.size >= 4 && (pcmPayload.size % 2 == 0)
        val opusPayload = if (useOpus && canCompress && pcmPayload.size == TrrnConstants.PCM_BYTES_PER_FRAME) {
            opusCodec.encode(pcmPayload)
        } else {
            null
        }
        val wirePayload: ByteArray
        val flags: Int
        when {
            opusPayload != null -> {
                wirePayload = opusPayload
                flags = 0x05 // bit 0 = AES-GCM, bit 2 = Opus (RFC 6716)
            }
            canCompress -> {
                wirePayload = ImaAdpcmCodec.encode(pcmPayload)
                flags = 0x03 // bit 0 = AES-GCM, bit 1 = IMA ADPCM fallback
            }
            else -> {
                wirePayload = pcmPayload
                flags = 0x01 // bit 0 = AES-GCM, raw PCM
            }
        }

        val header = ByteArray(TrrnConstants.UDP_HEADER_SIZE)
        val hdrBuf = ByteBuffer.wrap(header)
        hdrBuf.putShort(TrrnConstants.UDP_MAGIC)
        hdrBuf.put(TrrnConstants.PROTOCOL_VERSION.toByte())
        hdrBuf.put(flags.toByte())
        hdrBuf.putInt(sequence)
        hdrBuf.putInt(timestampMs)

        val cipher = cipherThreadLocal.get() ?: Cipher.getInstance("AES/GCM/NoPadding").also { cipherThreadLocal.set(it) }
        cipher.init(Cipher.ENCRYPT_MODE, sendKey, GCMParameterSpec(TrrnConstants.GCM_TAG_BITS, nonce))
        cipher.updateAAD(header)
        val ciphertextLen = cipher.getOutputSize(wirePayload.size)

        val packet = ByteArray(header.size + nonce.size + ciphertextLen)
        System.arraycopy(header, 0, packet, 0, header.size)
        System.arraycopy(nonce, 0, packet, header.size, nonce.size)
        val written = cipher.doFinal(wirePayload, 0, wirePayload.size, packet, header.size + nonce.size)
        return if (written == ciphertextLen) packet else packet.copyOf(header.size + nonce.size + written)
    }

    fun decryptFrame(packet: ByteArray, length: Int, enforceReplay: Boolean = true): Pair<Int, ByteArray>? {
        if (length < TrrnConstants.UDP_HEADER_SIZE + TrrnConstants.GCM_NONCE_SIZE + 16) return null
        val buf = ByteBuffer.wrap(packet, 0, length)
        val magic = buf.short
        val version = buf.get().toInt() and 0xFF
        val flags = buf.get().toInt() and 0xFF
        val sequence = buf.int
        buf.int // timestampMs

        if (magic != TrrnConstants.UDP_MAGIC || version != TrrnConstants.PROTOCOL_VERSION) {
            return null
        }

        // Security hardening: reject unencrypted UDP packets unless explicitly permitted for tests
        if ((flags and 0x01) == 0) {
            if (!allowPlaintextFallback) return null
            val raw = packet.copyOfRange(TrrnConstants.UDP_HEADER_SIZE, length)
            return sequence to raw
        }

        val nonceStart = TrrnConstants.UDP_HEADER_SIZE
        val encStart = nonceStart + TrrnConstants.GCM_NONCE_SIZE
        val encLen = length - encStart
        val nonce = ByteArray(TrrnConstants.GCM_NONCE_SIZE)
        System.arraycopy(packet, nonceStart, nonce, 0, TrrnConstants.GCM_NONCE_SIZE)

        val plain = runCatching {
            val cipher = cipherThreadLocal.get() ?: Cipher.getInstance("AES/GCM/NoPadding").also { cipherThreadLocal.set(it) }
            cipher.init(Cipher.DECRYPT_MODE, recvKey, GCMParameterSpec(TrrnConstants.GCM_TAG_BITS, nonce))
            cipher.updateAAD(packet, 0, TrrnConstants.UDP_HEADER_SIZE)
            cipher.doFinal(packet, encStart, encLen)
        }.getOrNull() ?: return null

        if (enforceReplay && !replayWindow.accept(sequence)) {
            return null
        }

        val pcm = when {
            (flags and 0x04) != 0 -> opusCodec.decode(plain)
            (flags and 0x02) != 0 -> ImaAdpcmCodec.decode(plain, TrrnConstants.SAMPLES_PER_FRAME)
            else -> plain
        }
        if (pcm.isEmpty()) return null
        return sequence to pcm
    }

    fun concealFrame(): ByteArray? {
        val pcm = opusCodec.decodeLossConcealment()
        return if (pcm.isEmpty()) null else pcm
    }

    companion object {
        fun deriveSessionKey(baseToken: String, sessionSalt: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$baseToken:$sessionSalt:trrn-udp-v2".toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}

/**
 * Bidirectional voice boost for 16-bit signed little-endian mono PCM.
 * Default is 160% (1.6x gain) with a soft-knee tanh limiter so voices get noticeably louder
 * for both caller and listener without harsh clipping or Int16 wrap-around.
 */
object VoiceBoostProcessor {
    const val DEFAULT_PERCENT = 160
    const val MIN_PERCENT = 100
    const val MAX_PERCENT = 200
    val PRESETS = listOf(100, 130, 160, 200)

    private const val KNEE = 0.74
    private const val CEILING = 0.98
    private const val MAX_PCM = 32767.0

    fun clampPercent(percent: Int): Int = percent.coerceIn(MIN_PERCENT, MAX_PERCENT)

    fun boostSample(sample: Int, gain: Double): Int {
        val normalized = (sample / MAX_PCM) * gain
        val absVal = kotlin.math.abs(normalized)
        val limitedAbs = if (absVal <= KNEE) {
            absVal
        } else {
            val headroom = CEILING - KNEE
            KNEE + headroom * kotlin.math.tanh((absVal - KNEE) / headroom)
        }
        val signed = if (normalized < 0.0) -limitedAbs else limitedAbs
        return kotlin.math.round(signed * MAX_PCM).toInt().coerceIn(-32767, 32767)
    }

    fun applyInPlace(pcmBytes: ByteArray, percent: Int) {
        val clamped = clampPercent(percent)
        if (clamped == 100 || pcmBytes.size < 2) return
        val gain = clamped / 100.0
        var i = 0
        while (i + 1 < pcmBytes.size) {
            val raw = ((pcmBytes[i + 1].toInt() shl 8) or (pcmBytes[i].toInt() and 0xFF)).toShort().toInt()
            val out = boostSample(raw, gain)
            pcmBytes[i] = (out and 0xFF).toByte()
            pcmBytes[i + 1] = ((out ushr 8) and 0xFF).toByte()
            i += 2
        }
    }

    fun applyCopy(pcmBytes: ByteArray, percent: Int): ByteArray {
        val clamped = clampPercent(percent)
        if (clamped == 100 || pcmBytes.size < 2) return pcmBytes
        val copy = pcmBytes.copyOf()
        applyInPlace(copy, clamped)
        return copy
    }
}

enum class VolumeHotspotTrigger {
    BOTH_BUTTONS,
    VOLUME_DOWN_HOLD
}

/**
 * Pure state machine that triggers force-hotspot ON when:
 * 1. Both Volume Up and Volume Down are pressed together within 450ms, OR
 * 2. Volume Down is held continuously for 3000ms.
 */
class VolumeHotspotDetector(
    private val bothWindowMs: Long = BOTH_BUTTONS_WINDOW_MS,
    private val volDownHoldMs: Long = VOL_DOWN_HOLD_MS,
    private val cooldownMs: Long = COOLDOWN_MS
) {
    private var volUpDown = false
    private var volDownDown = false
    private var volUpDownAtMs = -1L
    private var volDownDownAtMs = -1L
    private var holdFiredForCurrentPress = false
    private var lastTriggerAtMs = -100_000L

    fun onVolumeUp(isDown: Boolean, nowMs: Long): VolumeHotspotTrigger? {
        if (isDown) {
            if (!volUpDown) {
                volUpDown = true
                volUpDownAtMs = nowMs
                if (volDownDown && volDownDownAtMs >= 0L && (nowMs - volDownDownAtMs) <= bothWindowMs) {
                    return fire(VolumeHotspotTrigger.BOTH_BUTTONS, nowMs)
                }
            }
        } else {
            volUpDown = false
            volUpDownAtMs = -1L
        }
        return null
    }

    fun onVolumeDown(isDown: Boolean, nowMs: Long): VolumeHotspotTrigger? {
        if (isDown) {
            if (!volDownDown) {
                volDownDown = true
                volDownDownAtMs = nowMs
                holdFiredForCurrentPress = false
                if (volUpDown && volUpDownAtMs >= 0L && (nowMs - volUpDownAtMs) <= bothWindowMs) {
                    return fire(VolumeHotspotTrigger.BOTH_BUTTONS, nowMs)
                }
            }
        } else {
            volDownDown = false
            volDownDownAtMs = -1L
            holdFiredForCurrentPress = false
        }
        return null
    }

    fun checkHold(nowMs: Long): VolumeHotspotTrigger? {
        if (!volDownDown || holdFiredForCurrentPress || volDownDownAtMs < 0L) return null
        if (nowMs - volDownDownAtMs >= volDownHoldMs) {
            holdFiredForCurrentPress = true
            return fire(VolumeHotspotTrigger.VOLUME_DOWN_HOLD, nowMs)
        }
        return null
    }

    private fun fire(trigger: VolumeHotspotTrigger, nowMs: Long): VolumeHotspotTrigger? {
        if (nowMs - lastTriggerAtMs < cooldownMs) return null
        lastTriggerAtMs = nowMs
        holdFiredForCurrentPress = true
        return trigger
    }

    companion object {
        const val BOTH_BUTTONS_WINDOW_MS = 450L
        const val VOL_DOWN_HOLD_MS = 3_000L
        const val COOLDOWN_MS = 2_000L
    }
}
