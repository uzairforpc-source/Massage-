package com.trrn.relay.gateway

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.trrn.relay.protocol.VolumeHotspotDetector
import com.trrn.relay.protocol.VolumeHotspotTrigger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * Watches physical volume buttons via root `getevent -ql` (works even while screen is off)
 * and invokes [onTrigger] when both volume buttons are pressed together or Volume Down
 * is held continuously for 3 seconds.
 */
class VolumeHotspotWatcher(
    private val context: Context,
    private val onLog: (String) -> Unit,
    private val onTrigger: (String) -> Unit
) {
    private var watchJob: Job? = null
    private var holdJob: Job? = null
    @Volatile private var activeProcess: java.lang.Process? = null

    fun start(scope: CoroutineScope) {
        if (watchJob?.isActive == true) return
        val detector = VolumeHotspotDetector()
        watchJob = scope.launch(Dispatchers.IO) {
            while (coroutineContext[Job]?.isActive != false) {
                if (!RootShell.hasRoot()) {
                    delay(15_000L)
                    continue
                }
                var proc: java.lang.Process? = null
                try {
                    proc = Runtime.getRuntime().exec(arrayOf("su", "-c", "getevent -ql"))
                    activeProcess = proc
                    val reader = BufferedReader(InputStreamReader(proc.inputStream))
                    while (coroutineContext[Job]?.isActive != false) {
                        val line = reader.readLine() ?: break
                        val now = SystemClock.elapsedRealtime()
                        val isUpKey = line.contains("KEY_VOLUMEUP")
                        val isDownKey = line.contains("KEY_VOLUMEDOWN")
                        if (!isUpKey && !isDownKey) continue
                        val isPress = line.contains(" DOWN")
                        val isRelease = line.contains(" UP")
                        if (!isPress && !isRelease) continue

                        val trigger = if (isUpKey) {
                            detector.onVolumeUp(isPress, now)
                        } else {
                            if (isPress) {
                                holdJob?.cancel()
                                holdJob = scope.launch(Dispatchers.IO) {
                                    delay(VolumeHotspotDetector.VOL_DOWN_HOLD_MS)
                                    val holdTrigger = detector.checkHold(SystemClock.elapsedRealtime())
                                    if (holdTrigger != null) {
                                        handleTriggered(holdTrigger)
                                    }
                                }
                            } else {
                                holdJob?.cancel()
                                holdJob = null
                            }
                            detector.onVolumeDown(isPress, now)
                        }
                        if (trigger != null) {
                            holdJob?.cancel()
                            holdJob = null
                            handleTriggered(trigger)
                        }
                    }
                } catch (_: Throwable) {
                    // Watcher restarts cleanly after brief backoff if su/getevent closes.
                } finally {
                    holdJob?.cancel()
                    holdJob = null
                    runCatching { proc?.destroy() }
                    if (activeProcess === proc) activeProcess = null
                }
                delay(4_000L)
            }
        }
    }

    fun stop() {
        holdJob?.cancel()
        holdJob = null
        watchJob?.cancel()
        watchJob = null
        runCatching { activeProcess?.destroy() }
        activeProcess = null
    }

    private fun handleTriggered(trigger: VolumeHotspotTrigger) {
        val reason = if (trigger == VolumeHotspotTrigger.BOTH_BUTTONS) {
            "Both volume buttons pressed"
        } else {
            "Volume Down held 3s"
        }
        onLog("$reason — forcing Hotspot ON for iPhone.")
        vibrateDoublePulse()
        onTrigger(reason)
    }

    private fun vibrateDoublePulse() {
        runCatching {
            val pattern = longArrayOf(0L, 65L, 70L, 95L)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                val v = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    v?.vibrate(VibrationEffect.createWaveform(pattern, -1))
                } else {
                    @Suppress("DEPRECATION")
                    v?.vibrate(pattern, -1)
                }
            }
        }
    }
}
