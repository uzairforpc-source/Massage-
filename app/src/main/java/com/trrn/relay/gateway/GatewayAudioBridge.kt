package com.trrn.relay.gateway

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Process
import androidx.core.content.ContextCompat
import com.trrn.relay.protocol.AudioHalStatus
import com.trrn.relay.protocol.TrrnConstants
import com.trrn.relay.protocol.VoiceBoostProcessor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class AudioCapabilityReport(
    val rootBinaryPresent: Boolean,
    val hasCaptureAudioOutput: Boolean,
    val hasModifyAudioRouting: Boolean,
    val telephonyOutputDevice: AudioDeviceInfo?,
    val halStatus: AudioHalStatus,
    val diagnosticMessage: String
)

/**
 * Gateway-side cellular audio bridge with bounded jitter smoothing:
 * - Captures cellular downlink/ringback audio using VOICE_CALL with VOICE_DOWNLINK fallback.
 * - Injects Actor iPhone mic PCM into AudioDeviceInfo.TYPE_TELEPHONY using USAGE_MEDIA first
 *   (so STREAM_VOICE_CALL = 0 never multiplies uplink voice by 0.0!) with USAGE_VOICE_COMMUNICATION
 *   fallback, sets PERFORMANCE_MODE_NONE (compatible with incall_music mixPorts), forces
 *   DEVICE_OUT_TELEPHONY_TX volume index to MAX, verifies routedDevice == TYPE_TELEPHONY after
 *   playback starts so audio never leaks to the speaker, and logs exact uplink health stats.
 */
class GatewayAudioBridge(
    private val context: Context,
    private val onDiagnostic: (String) -> Unit
) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val running = AtomicBoolean(false)
    private var captureJob: Job? = null
    private var playbackJob: Job? = null
    private var audioRecord: AudioRecord? = null
    @Volatile private var audioTrack: AudioTrack? = null
    @Volatile private var incallMusicEnabledSet: Boolean = false
    @Volatile private var uplinkUsesVoiceStream: Boolean = false
    private val uplinkQueue = ArrayBlockingQueue<ByteArray>(12) // 240ms hard ceiling for burst Wi-Fi tolerance
    private val reorderLock = Any()
    private val reorderSlots = HashMap<Int, ByteArray>()
    private var hasExpectedSeq: Boolean = false
    private var expectedSeq: Int = 0
    private var lastRxArrivalNs: Long = 0L
    private var smoothedJitterMs: Double = 8.0
    @Volatile private var adaptivePrebufferFrames: Int = 3 // 2..5 frames (40..100ms)
    @Volatile private var adaptiveMaxQueueFrames: Int = 8  // 6..12 frames (120..240ms)
    @Volatile private var adaptiveReorderCap: Int = 3      // 2..6 slots (40..120ms)
    private var dcPrevIn: Float = 0f
    private var dcPrevOut: Float = 0f
    private var lastUplinkSample: Int = 0
    @Volatile private var uplinkHadUnderrun: Boolean = false
    @Volatile var voiceBoostPercent: Int = VoiceBoostProcessor.DEFAULT_PERCENT
    private val txFrameCount = AtomicLong(0)
    private val rxFrameCount = AtomicLong(0)
    private val nonZeroTxFrames = AtomicLong(0)
    private val nonZeroRxFrames = AtomicLong(0)
    private val writtenUplinkFrames = AtomicLong(0)
    private val writeErrorCount = AtomicLong(0)
    private val consecutiveZeroFrames = AtomicLong(0)
    private val silentWarningLogged = AtomicBoolean(false)
    private val writeErrorLogged = AtomicBoolean(false)
    private val routeVerified = AtomicBoolean(false)
    private val consecutiveLeakChecks = AtomicLong(0)
    private val droppedNoTrackLogged = AtomicBoolean(false)

    fun inspectCapabilities(): AudioCapabilityReport {
        val hasCapture = ContextCompat.checkSelfPermission(
            context,
            "android.permission.CAPTURE_AUDIO_OUTPUT"
        ) == PackageManager.PERMISSION_GRANTED
        val hasRouting = ContextCompat.checkSelfPermission(
            context,
            "android.permission.MODIFY_AUDIO_ROUTING"
        ) == PackageManager.PERMISSION_GRANTED

        val rootPresent = listOf(
            "/system/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/data/adb/magisk"
        ).any { java.io.File(it).exists() }

        val telephonySink = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            ?.firstOrNull { it.type == AudioDeviceInfo.TYPE_TELEPHONY }

        val status = when {
            !hasCapture || !hasRouting -> AudioHalStatus.NO_ROOT_PRIVILEGE
            telephonySink == null -> AudioHalStatus.UNSUPPORTED_TELEPHONY_SINK
            else -> AudioHalStatus.SUPPORTED
        }

        val diagnostic = when (status) {
            AudioHalStatus.SUPPORTED ->
                "HAL ready: VOICE_CALL capture permitted and TYPE_TELEPHONY sink (${telephonySink?.productName}) present."
            AudioHalStatus.UNSUPPORTED_TELEPHONY_SINK ->
                "Device HAL did not expose AudioDeviceInfo.TYPE_TELEPHONY output device. Uplink audio injection is device-dependent and unavailable on this HAL."
            AudioHalStatus.UNSUPPORTED_VOICE_CALL_SOURCE ->
                "Audio HAL rejected VOICE_CALL / VOICE_DOWNLINK capture source."
            AudioHalStatus.NO_ROOT_PRIVILEGE ->
                "Privileged permissions CAPTURE_AUDIO_OUTPUT / MODIFY_AUDIO_ROUTING not granted. Enable/update Simple Call System Power Module v3.0.0 in Magisk and reboot."
        }

        return AudioCapabilityReport(
            rootBinaryPresent = rootPresent,
            hasCaptureAudioOutput = hasCapture,
            hasModifyAudioRouting = hasRouting,
            telephonyOutputDevice = telephonySink,
            halStatus = status,
            diagnosticMessage = diagnostic
        )
    }

    @SuppressLint("MissingPermission")
    fun startBridge(
        scope: CoroutineScope,
        preferDownlinkFirst: Boolean = true,
        onCapturedPcmFrame: (ByteArray) -> Unit
    ): AudioCapabilityReport {
        stopBridge()
        val report = inspectCapabilities()
        onDiagnostic("Audio bridge capability check: ${report.halStatus} — ${report.diagnosticMessage}")

        if (report.halStatus == AudioHalStatus.NO_ROOT_PRIVILEGE) {
            return report
        }

        // 1. Setup AudioTrack routed to TYPE_TELEPHONY for smooth low-latency uplink injection (80ms buffer)
        val minTrackBuf = AudioTrack.getMinBufferSize(
            TrrnConstants.SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(TrrnConstants.PCM_BYTES_PER_FRAME * 4)

        if (report.telephonyOutputDevice != null) {
            // Enable Qualcomm incall_music path (harmless no-op on MTK/Samsung)
            runCatching {
                audioManager?.setParameters("incall_music_enabled=true")
                incallMusicEnabledSet = true
            }
            // Ensure DEVICE_OUT_TELEPHONY_TX volume is MAX for both STREAM_MUSIC and STREAM_VOICE_CALL
            // without touching EARPIECE, SPEAKER, or HEADPHONE volumes.
            boostTelephonyTxDeviceVolume()

            // Try USAGE_MEDIA first so STREAM_VOICE_CALL=0 never silences iPhone mic uplink;
            // fall back to USAGE_VOICE_COMMUNICATION if this HAL requires it for Telephony Tx.
            val usageCandidates = listOf(
                AudioAttributes.USAGE_MEDIA to "USAGE_MEDIA",
                AudioAttributes.USAGE_VOICE_COMMUNICATION to "USAGE_VOICE_COMMUNICATION"
            )
            var createdTrack: AudioTrack? = null
            for ((usage, usageLabel) in usageCandidates) {
                val track = runCatching {
                    AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(usage)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setSampleRate(TrrnConstants.SAMPLE_RATE_HZ)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .build()
                        )
                        .setBufferSizeInBytes(minTrackBuf)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_NONE)
                        .build()
                }.getOrNull() ?: continue

                val routed = track.setPreferredDevice(report.telephonyOutputDevice)
                if (!routed) {
                    onDiagnostic("WARN: setPreferredDevice(TYPE_TELEPHONY) rejected $usageLabel — trying next.")
                    runCatching { track.release() }
                    continue
                }
                runCatching { track.setVolume(1.0f) }
                runCatching { track.play() }
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    onDiagnostic("WARN: AudioTrack($usageLabel) did not enter PLAYING state — trying next.")
                    runCatching { track.release() }
                    continue
                }
                // Some MediaTek HALs reset DEVICE_OUT_TELEPHONY_TX gain right after play()
                boostTelephonyTxDeviceVolume()
                // Write one zero-PCM silence frame (inaudible even on speaker) so AudioFlinger
                // settles routing to TYPE_TELEPHONY before reading routedDevice.
                val primeSilence = ByteArray(TrrnConstants.PCM_BYTES_PER_FRAME)
                runCatching { track.write(primeSilence, 0, primeSilence.size, AudioTrack.WRITE_NON_BLOCKING) }
                val immediateRoute = runCatching { track.routedDevice?.type }.getOrNull()
                if (immediateRoute == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER || immediateRoute == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) {
                    onDiagnostic("WARN: AudioTrack($usageLabel) routed immediately to physical type=$immediateRoute — aborting candidate to block speaker burst.")
                    runCatching { track.release() }
                    continue
                }
                val musicVol = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: -1
                uplinkUsesVoiceStream = (usage == AudioAttributes.USAGE_VOICE_COMMUNICATION)
                onDiagnostic("Uplink AudioTrack ready: $usageLabel -> TYPE_TELEPHONY (id=${report.telephonyOutputDevice.id}, buf=${minTrackBuf}B, musicVol=$musicVol).")
                createdTrack = track
                break
            }
            if (createdTrack != null) {
                audioTrack = createdTrack
            } else {
                uplinkUsesVoiceStream = false
                onDiagnostic("WARN: Could not route any AudioTrack to TYPE_TELEPHONY (if AudioPolicy says 'modify phone state not allowed', install System Power Module v3.0.0 and reboot).")
            }
        } else {
            onDiagnostic("WARN: Skipping TYPE_TELEPHONY AudioTrack injection; HAL does not expose telephony output sink.")
        }

        // 2. Setup AudioRecord for VOICE_CALL -> VOICE_DOWNLINK fallback (80ms buffer)
        val minRecBuf = AudioRecord.getMinBufferSize(
            TrrnConstants.SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(TrrnConstants.PCM_BYTES_PER_FRAME * 4)

        val candidateSources = if (preferDownlinkFirst) {
            listOf(
                MediaRecorder.AudioSource.VOICE_DOWNLINK,
                MediaRecorder.AudioSource.VOICE_CALL
            )
        } else {
            listOf(
                MediaRecorder.AudioSource.VOICE_CALL,
                MediaRecorder.AudioSource.VOICE_DOWNLINK
            )
        }

        var initializedRecord: AudioRecord? = null
        for (source in candidateSources) {
            val rec = runCatching {
                AudioRecord(
                    source,
                    TrrnConstants.SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minRecBuf
                )
            }.getOrNull()

            if (rec != null && rec.state == AudioRecord.STATE_INITIALIZED) {
                initializedRecord = rec
                onDiagnostic("AudioRecord initialized using source=$source (16kHz mono 20ms).")
                break
            } else {
                rec?.release()
                onDiagnostic("AudioRecord source=$source failed to initialize on this device HAL.")
            }
        }

        if (initializedRecord == null) {
            onDiagnostic("ERROR: Both VOICE_CALL and VOICE_DOWNLINK capture failed. Downlink audio unavailable.")
            releaseUplinkTrack()
            return report.copy(
                halStatus = AudioHalStatus.UNSUPPORTED_VOICE_CALL_SOURCE,
                diagnosticMessage = "HAL rejected VOICE_CALL and VOICE_DOWNLINK AudioRecord sources."
            )
        }

        audioRecord = initializedRecord
        uplinkQueue.clear()
        synchronized(reorderLock) {
            reorderSlots.clear()
            hasExpectedSeq = false
            expectedSeq = 0
            lastRxArrivalNs = 0L
            smoothedJitterMs = 8.0
            applyAdaptiveProfileLocked()
        }
        dcPrevIn = 0f
        dcPrevOut = 0f
        lastUplinkSample = 0
        uplinkHadUnderrun = false
        txFrameCount.set(0)
        rxFrameCount.set(0)
        nonZeroTxFrames.set(0)
        nonZeroRxFrames.set(0)
        writtenUplinkFrames.set(0)
        writeErrorCount.set(0)
        consecutiveZeroFrames.set(0)
        silentWarningLogged.set(false)
        writeErrorLogged.set(false)
        routeVerified.set(false)
        consecutiveLeakChecks.set(0)
        droppedNoTrackLogged.set(false)
        running.set(true)
        runCatching { initializedRecord.startRecording() }
        if (initializedRecord.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            onDiagnostic("WARN: AudioRecord did not enter RECORDSTATE_RECORDING (state=${initializedRecord.recordingState}).")
        }

        captureJob = scope.launch(Dispatchers.IO) {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
            val frame = ByteArray(TrrnConstants.PCM_BYTES_PER_FRAME)
            var readErrLogged = false
            while (isActive && running.get()) {
                val read = initializedRecord.read(frame, 0, frame.size)
                if (read == frame.size) {
                    removeDcOffsetInPlace(frame)
                    VoiceBoostProcessor.applyInPlace(frame, voiceBoostPercent)
                    val n = txFrameCount.incrementAndGet()
                    if (n == 1L) {
                        onDiagnostic("Capturing cellular call/ringback audio — streaming to Actor phone.")
                    }
                    if (hasAudiblePcm(frame, threshold = 8)) {
                        nonZeroTxFrames.incrementAndGet()
                        consecutiveZeroFrames.set(0)
                        silentWarningLogged.set(false)
                    } else {
                        val zeros = consecutiveZeroFrames.incrementAndGet()
                        if (zeros == 25L && silentWarningLogged.compareAndSet(false, true)) {
                            onDiagnostic("WARN: AudioRecord returned 25 consecutive silent frames — will retry capture source.")
                        }
                    }
                    onDownlinkTap?.invoke(frame)
                    onCapturedPcmFrame(frame.copyOf())
                } else if (read < 0) {
                    if (!readErrLogged) {
                        readErrLogged = true
                        onDiagnostic("WARN: AudioRecord.read returned error=$read (state=${initializedRecord.recordingState}).")
                    }
                    kotlinx.coroutines.delay(15L)
                }
            }
        }

        // Dedicated low-latency uplink writer with continuous 20ms keepalive silence so AudioFlinger
        // (MT6789 AudioALSAPlaybackHandlerVoice) never evicts incall_music_uplink via BUFFER TIMEOUT.
        val activeTrack = audioTrack
        val expectedSink = report.telephonyOutputDevice
        if (activeTrack != null) {
            playbackJob = scope.launch(Dispatchers.IO) {
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
                val silenceFrame = ByteArray(TrrnConstants.PCM_BYTES_PER_FRAME)
                var primed = false
                var emptyPolls = 0
                while (isActive && running.get()) {
                    if (!primed) {
                        val first = uplinkQueue.poll(18L, TimeUnit.MILLISECONDS)
                        if (first == null) {
                            // Continuous silence keepalive prevents AudioFlinger BUFFER TIMEOUT during dialing/pauses
                            if (!writeUplinkChunk(activeTrack, silenceFrame, expectedSink, isKeepalive = true)) break
                            continue
                        }
                        val targetCushion = (adaptivePrebufferFrames - 1).coerceIn(1, 3)
                        var waitedMs = 0L
                        while (uplinkQueue.size < targetCushion && waitedMs < 36L && running.get()) {
                            kotlinx.coroutines.delay(10L)
                            waitedMs += 10L
                        }
                        primed = true
                        emptyPolls = 0
                        uplinkHadUnderrun = true
                        if (!writeUplinkChunk(activeTrack, first, expectedSink)) break
                        continue
                    }
                    val next = uplinkQueue.poll(20L, TimeUnit.MILLISECONDS)
                    if (next != null) {
                        emptyPolls = 0
                        if (!writeUplinkChunk(activeTrack, next, expectedSink)) break
                    } else {
                        emptyPolls++
                        if (emptyPolls == 1) {
                            val plcFrame = onConcealFrame?.invoke()
                            if (plcFrame != null && plcFrame.isNotEmpty()) {
                                if (!writeUplinkChunk(activeTrack, plcFrame, expectedSink)) break
                            } else if (lastUplinkSample != 0) {
                                val tailFrame = buildSmoothTailFrame(lastUplinkSample)
                                lastUplinkSample = 0
                                uplinkHadUnderrun = true
                                if (!writeUplinkChunk(activeTrack, tailFrame, expectedSink)) break
                            } else {
                                if (!writeUplinkChunk(activeTrack, silenceFrame, expectedSink, isKeepalive = true)) break
                            }
                        } else if (emptyPolls == 2) {
                            bumpAdaptiveJitter(6.0)
                            if (lastUplinkSample != 0) {
                                val tailFrame = buildSmoothTailFrame(lastUplinkSample)
                                lastUplinkSample = 0
                                uplinkHadUnderrun = true
                                if (!writeUplinkChunk(activeTrack, tailFrame, expectedSink)) break
                            } else {
                                if (!writeUplinkChunk(activeTrack, silenceFrame, expectedSink, isKeepalive = true)) break
                            }
                        } else {
                            // Keep feeding silence frames so AudioFlinger never drops the uplink track
                            if (!writeUplinkChunk(activeTrack, silenceFrame, expectedSink, isKeepalive = true)) break
                        }
                        if (emptyPolls >= 5) {
                            primed = false
                            emptyPolls = 0
                            uplinkHadUnderrun = true
                        }
                    }
                }
            }
        }

        return report
    }

    private fun writeUplinkChunk(
        activeTrack: AudioTrack,
        next: ByteArray,
        expectedSink: AudioDeviceInfo?,
        isKeepalive: Boolean = false
    ): Boolean {
        if (!running.get() || audioTrack !== activeTrack) return false
        val outFrame = if (!isKeepalive && uplinkHadUnderrun && next.size >= 64) {
            uplinkHadUnderrun = false
            crossfadeEdgeIn(next, lastUplinkSample, samples = 32)
        } else {
            next
        }
        if (!isKeepalive && outFrame.size >= 2) {
            val idx = outFrame.size - 2
            lastUplinkSample = ((outFrame[idx + 1].toInt() shl 8) or (outFrame[idx].toInt() and 0xFF)).toShort().toInt()
        }
        val written = runCatching {
            activeTrack.write(outFrame, 0, outFrame.size, AudioTrack.WRITE_BLOCKING)
        }.getOrElse { err ->
            if (writeErrorLogged.compareAndSet(false, true)) {
                onDiagnostic("ERROR: Uplink AudioTrack.write threw: ${err.message}")
            }
            -1
        }
        if (written < 0) {
            writeErrorCount.incrementAndGet()
            if (writeErrorLogged.compareAndSet(false, true)) {
                onDiagnostic("ERROR: Uplink AudioTrack.write returned $written (state=${activeTrack.playState}).")
            }
            return true
        }
        if (written > 0 && !isKeepalive) {
            val total = writtenUplinkFrames.incrementAndGet()
            val shouldCheckRoute = total == 1L || total == 10L || total == 25L || total == 60L || (total > 60L && total % 60L == 0L)
            if (shouldCheckRoute) {
                val actualType = runCatching { activeTrack.routedDevice?.type }.getOrNull()
                if (actualType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER || actualType == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) {
                    expectedSink?.let { runCatching { activeTrack.setPreferredDevice(it) } }
                    val afterRetry = runCatching { activeTrack.routedDevice?.type }.getOrNull()
                    if (afterRetry == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER || afterRetry == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) {
                        if (consecutiveLeakChecks.incrementAndGet() >= 3L) {
                            onDiagnostic("WARN: Uplink AudioTrack leaked to physical device type=$afterRetry — halting track to block Android speaker leak.")
                            releaseUplinkTrack()
                            return false
                        }
                    } else {
                        consecutiveLeakChecks.set(0)
                    }
                } else {
                    if (actualType != null && actualType != AudioDeviceInfo.TYPE_TELEPHONY) {
                        expectedSink?.let { runCatching { activeTrack.setPreferredDevice(it) } }
                    }
                    consecutiveLeakChecks.set(0)
                    if (total == 10L && routeVerified.compareAndSet(false, true)) {
                        onDiagnostic("Uplink verified: routedDevice=${actualType ?: "TYPE_TELEPHONY"}, nonZeroRx=${nonZeroRxFrames.get()}/${rxFrameCount.get()}.")
                    }
                }
            } else if (total == 100L) {
                onDiagnostic("Uplink health: rx=${rxFrameCount.get()}, nonZeroRx=${nonZeroRxFrames.get()}, written=$total, errs=${writeErrorCount.get()}.")
            }
        }
        return true
    }

    fun refreshUplinkVolume() {
        if (running.get() && audioTrack != null) {
            boostTelephonyTxDeviceVolume()
        }
    }

    fun isCapturing(): Boolean = running.get() && captureJob?.isActive == true

    fun isCapturingNonZero(): Boolean = isCapturing() && nonZeroTxFrames.get() > 0L

    fun hasSilentCaptureWarning(): Boolean = isCapturing() && consecutiveZeroFrames.get() >= 25L

    fun hasTelephonySink(): Boolean =
        audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            ?.any { it.type == AudioDeviceInfo.TYPE_TELEPHONY } == true

    fun isUplinkTrackActive(): Boolean = running.get() && audioTrack != null

    fun isUplinkUsingVoiceStream(): Boolean = running.get() && audioTrack != null && uplinkUsesVoiceStream

    fun writeRemoteUplinkPcm(pcmFrame: ByteArray) {
        enqueueUplinkOrdered(pcmFrame)
    }

    fun writeRemoteUplinkPcm(seq: Int, pcmFrame: ByteArray) {
        if (!running.get()) return
        if (audioTrack == null) {
            if (droppedNoTrackLogged.compareAndSet(false, true)) {
                onDiagnostic("WARN: Dropping iPhone mic packets because Android TYPE_TELEPHONY uplink AudioTrack is inactive.")
            }
            return
        }
        val ordered = mutableListOf<ByteArray>()
        val nowNs = System.nanoTime()
        synchronized(reorderLock) {
            updateAdaptiveJitterLocked(nowNs)
            if (!hasExpectedSeq) {
                hasExpectedSeq = true
                expectedSeq = seq + 1
                ordered.add(pcmFrame)
            } else {
                val delta = seq - expectedSeq
                when {
                    delta == 0 -> {
                        ordered.add(pcmFrame)
                        expectedSeq++
                        while (true) {
                            val next = reorderSlots.remove(expectedSeq) ?: break
                            ordered.add(next)
                            expectedSeq++
                        }
                    }
                    delta < 0 && delta > -40 -> {
                        return
                    }
                    delta <= -40 || delta > 40 -> {
                        reorderSlots.clear()
                        expectedSeq = seq + 1
                        ordered.add(pcmFrame)
                    }
                    else -> {
                        if (!reorderSlots.containsKey(seq)) {
                            reorderSlots[seq] = pcmFrame
                        }
                        while (reorderSlots.size > adaptiveReorderCap) {
                            val minKey = reorderSlots.keys.minOrNull() ?: break
                            val gap = minKey - expectedSeq
                            if (gap in 1..2) {
                                smoothedJitterMs = (smoothedJitterMs + 6.0).coerceAtMost(120.0)
                                applyAdaptiveProfileLocked()
                                repeat(gap) {
                                    onConcealFrame?.invoke()?.let { plc ->
                                        if (plc.isNotEmpty()) ordered.add(plc)
                                    }
                                }
                            }
                            val minFrame = reorderSlots.remove(minKey) ?: break
                            expectedSeq = minKey + 1
                            ordered.add(minFrame)
                            while (true) {
                                val next = reorderSlots.remove(expectedSeq) ?: break
                                ordered.add(next)
                                expectedSeq++
                            }
                        }
                    }
                }
            }
        }
        ordered.forEach { enqueueUplinkOrdered(it) }
    }

    private fun enqueueUplinkOrdered(pcmFrame: ByteArray) {
        if (!running.get() || audioTrack == null) return
        val n = rxFrameCount.incrementAndGet()
        if (hasAudiblePcm(pcmFrame, threshold = 12)) {
            val nz = nonZeroRxFrames.incrementAndGet()
            if (nz == 1L) {
                onDiagnostic("Receiving live voice audio from iPhone mic (first non-zero frame #$n).")
            }
        }
        if (n == 1L) {
            onDiagnostic("Receiving Actor mic UDP packets (frame=${pcmFrame.size}B).")
        } else if (n == 100L && nonZeroRxFrames.get() == 0L) {
            onDiagnostic("WARN: Received 100 iPhone mic frames but all were silent — check iPhone Microphone permission / mute.")
        }
        val boostedFrame = VoiceBoostProcessor.applyCopy(pcmFrame, voiceBoostPercent)
        onUplinkTap?.invoke(boostedFrame)
        // Adaptively cap queue depth so latency shrinks on strong Wi-Fi and relaxes on weak Wi-Fi
        val maxCap = adaptiveMaxQueueFrames.coerceIn(6, 12)
        if (uplinkQueue.size >= maxCap || !uplinkQueue.offer(boostedFrame)) {
            val targetKeep = (adaptivePrebufferFrames + 1).coerceIn(3, maxCap - 1)
            while (uplinkQueue.size > targetKeep) {
                uplinkQueue.poll()
            }
            uplinkHadUnderrun = true
            uplinkQueue.offer(boostedFrame)
        }
    }

    private fun updateAdaptiveJitterLocked(nowNs: Long) {
        if (lastRxArrivalNs > 0L) {
            val deltaMs = (nowNs - lastRxArrivalNs) / 1_000_000.0
            if (deltaMs > 0.0 && deltaMs < 250.0) {
                val instJitter = kotlin.math.abs(deltaMs - 20.0)
                val alpha = if (instJitter > smoothedJitterMs) 0.25 else 0.03
                smoothedJitterMs += alpha * (instJitter - smoothedJitterMs)
                applyAdaptiveProfileLocked()
            }
        }
        lastRxArrivalNs = nowNs
    }

    private fun bumpAdaptiveJitter(deltaMs: Double) {
        synchronized(reorderLock) {
            smoothedJitterMs = (smoothedJitterMs + deltaMs).coerceAtMost(120.0)
            applyAdaptiveProfileLocked()
        }
    }

    private fun applyAdaptiveProfileLocked() {
        when {
            smoothedJitterMs < 6.0 -> {
                adaptivePrebufferFrames = 2 // 40ms strong Wi-Fi / hotspot
                adaptiveMaxQueueFrames = 6  // 120ms
                adaptiveReorderCap = 2      // 40ms
            }
            smoothedJitterMs < 18.0 -> {
                adaptivePrebufferFrames = 3 // 60ms normal Wi-Fi
                adaptiveMaxQueueFrames = 8  // 160ms
                adaptiveReorderCap = 3      // 60ms
            }
            smoothedJitterMs < 35.0 -> {
                adaptivePrebufferFrames = 4 // 80ms weak Wi-Fi
                adaptiveMaxQueueFrames = 10 // 200ms
                adaptiveReorderCap = 4      // 80ms
            }
            else -> {
                adaptivePrebufferFrames = 5 // 100ms very weak Wi-Fi
                adaptiveMaxQueueFrames = 12 // 240ms
                adaptiveReorderCap = 6      // 120ms
            }
        }
    }

    private fun removeDcOffsetInPlace(frame: ByteArray) {
        val dcCoeff = 0.995f
        var i = 0
        while (i + 1 < frame.size) {
            val x = ((frame[i + 1].toInt() shl 8) or (frame[i].toInt() and 0xFF)).toShort().toFloat()
            val y = x - dcPrevIn + dcCoeff * dcPrevOut
            dcPrevIn = x
            dcPrevOut = y
            val clamped = y.toInt().coerceIn(-32767, 32767)
            frame[i] = (clamped and 0xFF).toByte()
            frame[i + 1] = ((clamped ushr 8) and 0xFF).toByte()
            i += 2
        }
    }

    private fun crossfadeEdgeIn(frame: ByteArray, prevSample: Int, samples: Int): ByteArray {
        val copy = frame.copyOf()
        val count = samples.coerceAtMost(copy.size / 2).coerceAtLeast(1)
        for (k in 0 until count) {
            val i = k * 2
            val s = ((copy[i + 1].toInt() shl 8) or (copy[i].toInt() and 0xFF)).toShort().toInt()
            val t = (k + 1).toFloat() / count.toFloat()
            val blended = ((1f - t) * prevSample + t * s).toInt().coerceIn(-32767, 32767)
            copy[i] = (blended and 0xFF).toByte()
            copy[i + 1] = ((blended ushr 8) and 0xFF).toByte()
        }
        return copy
    }

    private fun buildSmoothTailFrame(startSample: Int): ByteArray {
        val out = ByteArray(TrrnConstants.PCM_BYTES_PER_FRAME)
        var s = startSample.toFloat()
        var i = 0
        while (i + 1 < out.size) {
            s *= 0.96f
            val v = s.toInt().coerceIn(-32767, 32767)
            out[i] = (v and 0xFF).toByte()
            out[i + 1] = ((v ushr 8) and 0xFF).toByte()
            i += 2
        }
        return out
    }

    @Volatile var onDownlinkTap: ((ByteArray) -> Unit)? = null
    @Volatile var onUplinkTap: ((ByteArray) -> Unit)? = null
    @Volatile var onConcealFrame: (() -> ByteArray?)? = null

    private fun hasAudiblePcm(frame: ByteArray, threshold: Int): Boolean {
        var i = 0
        while (i + 1 < frame.size) {
            val sample = ((frame[i + 1].toInt() shl 8) or (frame[i].toInt() and 0xFF)).toShort().toInt()
            if (sample > threshold || sample < -threshold) {
                return true
            }
            i += 2
        }
        return false
    }

    @SuppressLint("PrivateApi")
    private fun boostTelephonyTxDeviceVolume() {
        val am = audioManager ?: return
        var inProcessOk = false
        runCatching {
            val maxMusic = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val maxVoice = am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL).coerceAtLeast(1)
            val audioSystemClass = Class.forName("android.media.AudioSystem")
            val method = audioSystemClass.getMethod(
                "setStreamVolumeIndex",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            )
            val r1 = runCatching { method.invoke(null, AudioManager.STREAM_MUSIC, maxMusic, DEVICE_OUT_TELEPHONY_TX) as? Int ?: 0 }.getOrDefault(-1)
            val r2 = runCatching { method.invoke(null, AudioManager.STREAM_VOICE_CALL, maxVoice, DEVICE_OUT_TELEPHONY_TX) as? Int ?: 0 }.getOrDefault(-1)
            inProcessOk = (r1 == 0 && r2 == 0)
        }
        if (!inProcessOk) {
            // App UID may be rejected by AudioPolicyService — boost DEVICE_OUT_TELEPHONY_TX as UID 0 root
            runCatching {
                val ok = TrrnRootBridgeClient.boostTelephonyTxVolume(context)
                if (ok) {
                    onDiagnostic("Boosted telephony TX uplink volume via root (UID 0).")
                } else {
                    onDiagnostic("WARN: Root boostTxVolume did not succeed — check Magisk/root access.")
                }
            }
        }
    }

    private fun releaseUplinkTrack() {
        val track = audioTrack
        audioTrack = null
        uplinkUsesVoiceStream = false
        runCatching {
            track?.stop()
            track?.release()
        }
        if (incallMusicEnabledSet) {
            incallMusicEnabledSet = false
            runCatching { audioManager?.setParameters("incall_music_enabled=false") }
        }
    }

    fun stopBridge() {
        running.set(false)
        txFrameCount.set(0)
        rxFrameCount.set(0)
        nonZeroTxFrames.set(0)
        nonZeroRxFrames.set(0)
        writtenUplinkFrames.set(0)
        writeErrorCount.set(0)
        consecutiveZeroFrames.set(0)
        silentWarningLogged.set(false)
        writeErrorLogged.set(false)
        routeVerified.set(false)
        consecutiveLeakChecks.set(0)
        droppedNoTrackLogged.set(false)
        uplinkQueue.clear()
        synchronized(reorderLock) {
            reorderSlots.clear()
            hasExpectedSeq = false
            expectedSeq = 0
            lastRxArrivalNs = 0L
            smoothedJitterMs = 8.0
            applyAdaptiveProfileLocked()
        }
        dcPrevIn = 0f
        dcPrevOut = 0f
        lastUplinkSample = 0
        uplinkHadUnderrun = false
        captureJob?.cancel()
        captureJob = null
        playbackJob?.cancel()
        playbackJob = null
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
        releaseUplinkTrack()
    }

    companion object {
        private const val DEVICE_OUT_TELEPHONY_TX = 0x10000
    }
}
