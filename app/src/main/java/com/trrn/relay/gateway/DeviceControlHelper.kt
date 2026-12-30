package com.trrn.relay.gateway

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.RingtoneManager
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicBoolean

data class DeviceControlSnapshot(
    val mobileDataEnabled: Boolean,
    val dataSimSlot: Int,
    val hotspotEnabled: Boolean,
    val wifiEnabled: Boolean,
    val bluetoothEnabled: Boolean,
    val airplaneModeEnabled: Boolean,
    val flashlightEnabled: Boolean,
    val ringerMode: String, // "normal", "vibrate", "silent"
    val batteryPercent: Int,
    val batteryCharging: Boolean,
    val screenOn: Boolean,
    val message: String? = null,
    val ringVolume: Int = 0,
    val ringMaxVolume: Int = 7,
    val mediaVolume: Int = 0,
    val mediaMaxVolume: Int = 15,
    val alarmVolume: Int = 0,
    val alarmMaxVolume: Int = 7,
    val callVolume: Int = 0,
    val callMaxVolume: Int = 7
)

/**
 * Executes real Android device controls (using privileged APIs + TrrnRootBridge UID 0 app_process
 * + root shell fallbacks) and verifies the actual post-toggle state for the iPhone Control tab.
 */
object DeviceControlHelper {
    private val torchEnabled = AtomicBoolean(false)
    private val torchCallbackRegistered = AtomicBoolean(false)
    @Volatile private var cachedTorchCameraId: String? = null

    private fun ensureTorchCallback(context: Context) {
        if (!torchCallbackRegistered.compareAndSet(false, true)) return
        runCatching {
            val cm = context.getSystemService(CameraManager::class.java) ?: return
            cm.registerTorchCallback(object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                    if (cachedTorchCameraId == null || cachedTorchCameraId == cameraId) {
                        torchEnabled.set(enabled)
                    }
                }
            }, Handler(Looper.getMainLooper()))
        }
    }

    private fun resolveTorchCameraId(context: Context): String? {
        cachedTorchCameraId?.let { return it }
        return runCatching {
            val cm = context.getSystemService(CameraManager::class.java) ?: return null
            val chosen = cm.cameraIdList.firstOrNull { id ->
                val chars = cm.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val lensFacing = chars.get(CameraCharacteristics.LENS_FACING)
                hasFlash && lensFacing == CameraCharacteristics.LENS_FACING_BACK
            } ?: cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            cachedTorchCameraId = chosen
            chosen
        }.getOrNull()
    }

    @SuppressLint("MissingPermission")
    fun getState(context: Context, statusMessage: String? = null): DeviceControlSnapshot {
        ensureTorchCallback(context)
        val appCtx = context.applicationContext

        // Battery
        val batteryIntent = runCatching {
            appCtx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) ((level * 100) / scale).coerceIn(0, 100) else -1
        val bStatus = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = bStatus == BatteryManager.BATTERY_STATUS_CHARGING || bStatus == BatteryManager.BATTERY_STATUS_FULL

        // Airplane mode
        val airplane = runCatching {
            Settings.Global.getInt(appCtx.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        }.getOrDefault(false)

        // Default data SIM slot
        val dataSlot = resolveActiveDataSimSlot(appCtx)

        // Mobile data (real TelephonyManager state first, then settings fallback)
        val mobileData = resolveMobileDataEnabled(appCtx, dataSlot)

        // Wi-Fi
        val wifiMgr = appCtx.getSystemService(WifiManager::class.java)
        val wifiOn = runCatching { wifiMgr?.isWifiEnabled == true }.getOrDefault(false)

        // Hotspot (live SoftAP interface check first)
        val hotspotOn = resolveHotspotEnabled(wifiMgr)

        // Bluetooth
        val btMgr = appCtx.getSystemService(BluetoothManager::class.java)
        val btOn = runCatching { btMgr?.adapter?.isEnabled == true }.getOrDefault(false)

        // Ringer mode (account for DND / zen_mode when Android sets Silent)
        val am = appCtx.getSystemService(AudioManager::class.java)
        val zenMode = runCatching { Settings.Global.getInt(appCtx.contentResolver, "zen_mode", 0) }.getOrDefault(0)
        val ringer = when (am?.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "silent"
            AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
            else -> if (zenMode > 0) "silent" else "normal"
        }

        // Screen interactive state
        val pm = appCtx.getSystemService(PowerManager::class.java)
        val screenOn = runCatching { pm?.isInteractive == true }.getOrDefault(true)

        // Stream volumes (Ring, Media, Alarm, Call)
        val ringMax = (am?.getStreamMaxVolume(AudioManager.STREAM_RING) ?: 7).coerceAtLeast(1)
        val ringVol = (am?.getStreamVolume(AudioManager.STREAM_RING) ?: 0).coerceIn(0, ringMax)
        val mediaMax = (am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15).coerceAtLeast(1)
        val mediaVol = (am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0).coerceIn(0, mediaMax)
        val alarmMax = (am?.getStreamMaxVolume(AudioManager.STREAM_ALARM) ?: 7).coerceAtLeast(1)
        val alarmVol = (am?.getStreamVolume(AudioManager.STREAM_ALARM) ?: 0).coerceIn(0, alarmMax)
        val callMax = (am?.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL) ?: 7).coerceAtLeast(1)
        val callVol = (am?.getStreamVolume(AudioManager.STREAM_VOICE_CALL) ?: 0).coerceIn(0, callMax)

        return DeviceControlSnapshot(
            mobileDataEnabled = mobileData,
            dataSimSlot = dataSlot,
            hotspotEnabled = hotspotOn,
            wifiEnabled = wifiOn,
            bluetoothEnabled = btOn,
            airplaneModeEnabled = airplane,
            flashlightEnabled = torchEnabled.get(),
            ringerMode = ringer,
            batteryPercent = batteryPct,
            batteryCharging = charging,
            screenOn = screenOn,
            message = statusMessage,
            ringVolume = ringVol,
            ringMaxVolume = ringMax,
            mediaVolume = mediaVol,
            mediaMaxVolume = mediaMax,
            alarmVolume = alarmVol,
            alarmMaxVolume = alarmMax,
            callVolume = callVol,
            callMaxVolume = callMax
        )
    }

    @SuppressLint("MissingPermission")
    fun executeAction(context: Context, action: String, value: String?): Pair<Boolean, String> {
        ensureTorchCallback(context)
        val appCtx = context.applicationContext
        val boolVal = value?.equals("true", ignoreCase = true) == true
        return when (action.lowercase()) {
            "mobile_data" -> executeMobileDataToggle(appCtx, boolVal)
            "data_sim" -> executeDataSimSwitch(appCtx, (value?.toIntOrNull() ?: 0).coerceIn(0, 1))
            "hotspot" -> {
                toggleHotspot(appCtx, boolVal)
                Thread.sleep(500L)
                val verified = resolveHotspotEnabled(appCtx.getSystemService(WifiManager::class.java))
                if (verified == boolVal) {
                    true to (if (verified) "Hotspot turned ON" else "Hotspot turned OFF")
                } else {
                    val savedPass = com.trrn.relay.data.AppPreferences(appCtx).getHotspotPassword()
                    if (boolVal && savedPass.length < 8) {
                        false to "Set a hotspot password (8+ characters) before enabling Hotspot."
                    } else {
                        false to "Hotspot toggle blocked by ROM — open Hotspot settings on Android."
                    }
                }
            }
            "wifi" -> {
                val cmd = if (boolVal) {
                    "cmd wifi set-wifi-enabled enabled 2>/dev/null || svc wifi enable"
                } else {
                    "cmd wifi set-wifi-enabled disabled 2>/dev/null || svc wifi disable"
                }
                val ok = runRoot(cmd)
                Thread.sleep(350L)
                val verified = runCatching { appCtx.getSystemService(WifiManager::class.java)?.isWifiEnabled == true }.getOrDefault(false)
                if (verified == boolVal) true to (if (verified) "Wi-Fi turned ON" else "Wi-Fi turned OFF")
                else if (ok) false to "Wi-Fi command ran, but Android kept it ${if (verified) "ON" else "OFF"}."
                else false to "Root permission needed to toggle Wi-Fi."
            }
            "bluetooth" -> {
                val cmd = if (boolVal) {
                    "cmd bluetooth_manager enable 2>/dev/null || svc bluetooth enable"
                } else {
                    "cmd bluetooth_manager disable 2>/dev/null || svc bluetooth disable"
                }
                val ok = runRoot(cmd)
                Thread.sleep(350L)
                val verified = runCatching { appCtx.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true }.getOrDefault(false)
                if (verified == boolVal) true to (if (verified) "Bluetooth turned ON" else "Bluetooth turned OFF")
                else if (ok) false to "Bluetooth command ran, but Android kept it ${if (verified) "ON" else "OFF"}."
                else false to "Root permission needed to toggle Bluetooth."
            }
            "airplane_mode" -> {
                val cmd = if (boolVal) {
                    "cmd connectivity airplane-mode enable 2>/dev/null || (settings put global airplane_mode_on 1 && am broadcast -a android.intent.action.AIRPLANE_MODE --ez state true)"
                } else {
                    "cmd connectivity airplane-mode disable 2>/dev/null || (settings put global airplane_mode_on 0 && am broadcast -a android.intent.action.AIRPLANE_MODE --ez state false)"
                }
                val ok = runRoot(cmd)
                Thread.sleep(350L)
                val verified = runCatching { Settings.Global.getInt(appCtx.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1 }.getOrDefault(false)
                if (verified == boolVal) true to (if (verified) "Airplane mode ON" else "Airplane mode OFF")
                else if (ok) false to "Airplane mode command ran, but Android kept it ${if (verified) "ON" else "OFF"}."
                else false to "Could not toggle Airplane mode."
            }
            "flashlight" -> {
                val camId = resolveTorchCameraId(appCtx)
                if (camId == null) {
                    false to "Flashlight not available."
                } else {
                    val ok = runCatching {
                        val cm = appCtx.getSystemService(CameraManager::class.java) ?: return@runCatching false
                        cm.setTorchMode(camId, boolVal)
                        torchEnabled.set(boolVal)
                        true
                    }.getOrDefault(false)
                    if (ok) true to (if (boolVal) "Flashlight ON" else "Flashlight OFF")
                    else false to "Could not toggle flashlight."
                }
            }
            "ringer_mode" -> {
                val am = appCtx.getSystemService(AudioManager::class.java)
                val targetName = when (value?.lowercase()) {
                    "silent" -> "silent"
                    "vibrate" -> "vibrate"
                    else -> "normal"
                }
                val targetMode = when (targetName) {
                    "silent" -> AudioManager.RINGER_MODE_SILENT
                    "vibrate" -> AudioManager.RINGER_MODE_VIBRATE
                    else -> AudioManager.RINGER_MODE_NORMAL
                }
                val rootCmd = when (targetMode) {
                    AudioManager.RINGER_MODE_SILENT ->
                        "cmd audio set-ringer-mode 0 2>/dev/null || settings put global mode_ringer 0; " +
                            "cmd notification set_dnd alarms 2>/dev/null || settings put global zen_mode 3"
                    AudioManager.RINGER_MODE_VIBRATE ->
                        "cmd notification set_dnd off 2>/dev/null || true; settings put global zen_mode 0; " +
                            "cmd audio set-ringer-mode 1 2>/dev/null || true; settings put global mode_ringer 1"
                    else ->
                        "cmd notification set_dnd off 2>/dev/null || true; settings put global zen_mode 0; " +
                            "cmd audio set-ringer-mode 2 2>/dev/null || true; settings put global mode_ringer 2"
                }
                runRoot(rootCmd)
                runCatching {
                    am?.ringerMode = targetMode
                    if (targetMode == AudioManager.RINGER_MODE_NORMAL && am != null) {
                        val curVol = am.getStreamVolume(AudioManager.STREAM_RING)
                        if (curVol <= 0) {
                            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_RING)
                            am.setStreamVolume(AudioManager.STREAM_RING, ((maxVol * 3) / 5).coerceAtLeast(1), 0)
                        }
                    }
                }
                Thread.sleep(150L)
                val zenAfter = runCatching { Settings.Global.getInt(appCtx.contentResolver, "zen_mode", 0) }.getOrDefault(0)
                val actualMode = am?.ringerMode
                val directMatch = when (targetMode) {
                    AudioManager.RINGER_MODE_SILENT -> actualMode == AudioManager.RINGER_MODE_SILENT || zenAfter > 0
                    AudioManager.RINGER_MODE_VIBRATE -> actualMode == AudioManager.RINGER_MODE_VIBRATE && zenAfter == 0
                    else -> actualMode == AudioManager.RINGER_MODE_NORMAL && zenAfter == 0
                }
                if (directMatch) {
                    true to "Ringer set to $targetName."
                } else {
                    false to "Root or Do Not Disturb permission needed to change ringer mode."
                }
            }
            "find_phone" -> {
                playFindMyPhoneAlert(appCtx)
                true to "Ringing & vibrating Android phone for 4 seconds."
            }
            "screen_lock" -> {
                val ok = runRoot("input keyevent 223")
                if (ok) true to "Android screen locked."
                else false to "Root permission needed to lock screen."
            }
            "screen_wake" -> {
                val ok = runRoot("input keyevent 224")
                if (ok) true to "Android screen turned ON."
                else false to "Root permission needed to wake screen."
            }
            "set_volume" -> executeSetVolume(appCtx, value.orEmpty())
            else -> false to "Unknown control action: $action"
        }
    }

    private fun executeSetVolume(appCtx: Context, rawValue: String): Pair<Boolean, String> {
        val parts = rawValue.split(":")
        val streamName = parts.getOrNull(0)?.trim()?.lowercase().orEmpty()
        val levelArg = parts.getOrNull(1)?.trim()?.toIntOrNull()
            ?: return false to "Invalid volume value."
        val (streamType, cmdStream, label) = when (streamName) {
            "ring" -> Triple(AudioManager.STREAM_RING, 2, "Ring")
            "media", "music" -> Triple(AudioManager.STREAM_MUSIC, 3, "Media")
            "alarm" -> Triple(AudioManager.STREAM_ALARM, 4, "Alarm")
            "call", "voice" -> Triple(AudioManager.STREAM_VOICE_CALL, 0, "Call")
            else -> return false to "Unknown volume stream: $streamName"
        }
        val am = appCtx.getSystemService(AudioManager::class.java)
            ?: return false to "Audio service unavailable."
        val maxVol = am.getStreamMaxVolume(streamType).coerceAtLeast(1)
        val clamped = levelArg.coerceIn(0, maxVol)
        var applied = runCatching {
            if (streamType == AudioManager.STREAM_RING && clamped > 0 && am.ringerMode != AudioManager.RINGER_MODE_NORMAL) {
                am.ringerMode = AudioManager.RINGER_MODE_NORMAL
            }
            am.setStreamVolume(streamType, clamped, 0)
            true
        }.getOrDefault(false)
        val actualAfter = runCatching { am.getStreamVolume(streamType) }.getOrDefault(-1)
        if (!applied || actualAfter != clamped) {
            runRoot("cmd media_session volume --stream $cmdStream --set $clamped 2>/dev/null || true")
            applied = true
        }
        val finalVol = runCatching { am.getStreamVolume(streamType) }.getOrDefault(clamped)
        return applied to "$label volume set to $finalVol/$maxVol"
    }

    @SuppressLint("MissingPermission")
    private fun executeMobileDataToggle(appCtx: Context, enable: Boolean): Pair<Boolean, String> {
        val dataSlot = resolveActiveDataSimSlot(appCtx)
        val subId = findSubIdForSlot(appCtx, dataSlot) ?: SubscriptionManager.getDefaultDataSubscriptionId()
        val valInt = if (enable) 1 else 0
        val verb = if (enable) "enable" else "disable"

        // 1. Privileged direct API (works when granted MODIFY_PHONE_STATE)
        if (subId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
            runCatching {
                val tm = appCtx.getSystemService(TelephonyManager::class.java)?.createForSubscriptionId(subId)
                val mReason = tm?.javaClass?.getMethod(
                    "setDataEnabledForReason",
                    Int::class.javaPrimitiveType,
                    Boolean::class.javaPrimitiveType
                )
                if (mReason != null) {
                    mReason.invoke(tm, 0, enable)
                } else {
                    val m = tm?.javaClass?.getMethod("setDataEnabled", Boolean::class.javaPrimitiveType)
                    m?.invoke(tm, enable)
                }
            }
        }

        // 2. Privileged UID 0 ITelephony binder call via TrrnRootBridge (works across Android 8-15 & MediaTek!)
        val bridgeOk = if (subId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
            TrrnRootBridgeClient.setMobileDataEnabled(appCtx, subId, enable).first
        } else {
            false
        }

        // 3. Canonical Android 14 shell commands + global settings mirror (MTK reads both mobile_data & mobile_data<subId>)
        val cmd = buildString {
            append("cmd phone data $verb 2>/dev/null || true; ")
            append("svc data $verb 2>/dev/null || true; ")
            append("settings put global mobile_data $valInt 2>/dev/null || true")
            if (subId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                append("; settings put global mobile_data$subId $valInt 2>/dev/null || true")
            }
            // Mirror per-slot setting on dual-SIM ROMs
            if (dataSlot in 0..1) {
                append("; settings put global mobile_data_slot$dataSlot $valInt 2>/dev/null || true")
            }
        }
        val shellOk = runRoot(cmd)

        // Wait briefly for baseband/TelephonyRegistry to reflect the real toggle
        Thread.sleep(450L)
        val actual = resolveMobileDataEnabled(appCtx, dataSlot)
        return if (actual == enable) {
            true to (if (enable) "Mobile data turned ON" else "Mobile data turned OFF")
        } else if (bridgeOk || shellOk) {
            // Re-check once more in case MediaTek RIL takes an extra beat
            Thread.sleep(400L)
            val recheck = resolveMobileDataEnabled(appCtx, dataSlot)
            if (recheck == enable) {
                true to (if (enable) "Mobile data turned ON" else "Mobile data turned OFF")
            } else {
                false to "Mobile data command ran, but Android kept it ${if (recheck) "ON" else "OFF"}."
            }
        } else {
            false to "Root permission needed to toggle mobile data."
        }
    }

    @SuppressLint("MissingPermission")
    private fun executeDataSimSwitch(appCtx: Context, slot: Int): Pair<Boolean, String> {
        val subId = findSubIdForSlot(appCtx, slot)
            ?: return false to "SIM ${slot + 1} is not ready."

        // Preserve whether mobile data was ON before switching SIM so toggling SIM doesn't lose data state
        val curSlot = resolveActiveDataSimSlot(appCtx)
        val wasDataOn = resolveMobileDataEnabled(appCtx, curSlot)

        // 1. Privileged UID 0 ISub.setDefaultDataSubId(subId) — the REAL switch on Android 8-15 & MediaTek!
        val (bridgeOk, bridgeOut) = TrrnRootBridgeClient.setDefaultDataSubId(appCtx, subId)

        // 2. Also attempt in-process reflection if app holds MODIFY_PHONE_STATE
        val reflectOk = runCatching {
            val sm = appCtx.getSystemService(SubscriptionManager::class.java) ?: return@runCatching false
            val m = sm.javaClass.getMethod("setDefaultDataSubId", Int::class.javaPrimitiveType)
            m.invoke(sm, subId)
            true
        }.getOrDefault(false)

        // 3. Mirror global settings keys used by MediaTek/Transsion Settings UI
        val otherSubId = findSubIdForSlot(appCtx, if (slot == 0) 1 else 0)
        val cmd = buildString {
            append("settings put global multi_sim_data_call $subId 2>/dev/null || true; ")
            append("settings put global multi_sim_data_call_sub $subId 2>/dev/null || true; ")
            append("settings put global multi_sim_data_slot $slot 2>/dev/null || true")
            if (wasDataOn) {
                append("; settings put global mobile_data$subId 1 2>/dev/null || true; ")
                append("settings put global mobile_data 1 2>/dev/null || true; ")
                append("cmd phone data enable 2>/dev/null || true")
                if (otherSubId != null && otherSubId != subId) {
                    append("; settings put global mobile_data$otherSubId 0 2>/dev/null || true")
                }
            }
        }
        val shellOk = runRoot(cmd)

        // Allow SubscriptionController to propagate the new default data subId
        Thread.sleep(500L)
        var verifiedSlot = resolveActiveDataSimSlot(appCtx)
        if (verifiedSlot != slot) {
            Thread.sleep(450L)
            verifiedSlot = resolveActiveDataSimSlot(appCtx)
        }
        return if (verifiedSlot == slot) {
            true to "Switched data SIM to SIM ${slot + 1}."
        } else if (bridgeOk || reflectOk || shellOk) {
            false to "Data SIM switch requested (${bridgeOut.ifBlank { "check root" }}), still on SIM ${verifiedSlot + 1}."
        } else {
            false to "Could not switch data SIM (root required)."
        }
    }

    @SuppressLint("MissingPermission")
    private fun findSubIdForSlot(context: Context, slot: Int): Int? {
        return runCatching {
            val sm = context.getSystemService(SubscriptionManager::class.java) ?: return null
            val info = sm.activeSubscriptionInfoList.orEmpty().firstOrNull { it.simSlotIndex == slot }
            info?.subscriptionId
        }.getOrNull()
    }

    @SuppressLint("MissingPermission")
    private fun resolveActiveDataSimSlot(context: Context): Int {
        return runCatching {
            val sm = context.getSystemService(SubscriptionManager::class.java)
            val defaultSub = SubscriptionManager.getDefaultDataSubscriptionId()
            if (defaultSub != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                val slot = sm?.activeSubscriptionInfoList.orEmpty()
                    .firstOrNull { it.subscriptionId == defaultSub }?.simSlotIndex
                if (slot != null && slot in 0..1) return slot
            }
            val raw = Settings.Global.getInt(context.contentResolver, "multi_sim_data_call", -1)
            if (raw >= 0) {
                val slot = sm?.activeSubscriptionInfoList.orEmpty()
                    .firstOrNull { it.subscriptionId == raw }?.simSlotIndex
                if (slot != null && slot in 0..1) return slot
            }
            val rawSlot = Settings.Global.getInt(context.contentResolver, "multi_sim_data_slot", -1)
            if (rawSlot in 0..1) return rawSlot
            0
        }.getOrDefault(0)
    }

    @SuppressLint("MissingPermission")
    private fun resolveMobileDataEnabled(context: Context, dataSlot: Int): Boolean {
        val subId = findSubIdForSlot(context, dataSlot) ?: SubscriptionManager.getDefaultDataSubscriptionId()
        // 1. Authoritative TelephonyManager check for the active data subscription
        if (subId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
            val tmState = runCatching {
                val tm = context.getSystemService(TelephonyManager::class.java)?.createForSubscriptionId(subId)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    tm?.isDataEnabled
                } else {
                    val m = tm?.javaClass?.getMethod("getDataEnabled")
                    m?.invoke(tm) as? Boolean
                }
            }.getOrNull()
            if (tmState != null) return tmState

            val bySub = runCatching {
                Settings.Global.getInt(context.contentResolver, "mobile_data$subId", -1)
            }.getOrDefault(-1)
            if (bySub == 0 || bySub == 1) return bySub == 1
        }
        return runCatching {
            Settings.Global.getInt(context.contentResolver, "mobile_data", 0) == 1
        }.getOrDefault(false)
    }

    private fun resolveHotspotEnabled(wifiMgr: WifiManager?): Boolean {
        if (ActualChecklistHelper.isHotspotActive()) return true

        val viaReflection = runCatching {
            val m = wifiMgr?.javaClass?.getMethod("isWifiApEnabled")
            m?.invoke(wifiMgr) as? Boolean
        }.getOrNull()
        if (viaReflection == true) return true

        val viaState = runCatching {
            val m = wifiMgr?.javaClass?.getMethod("getWifiApState")
            val state = m?.invoke(wifiMgr) as? Int ?: return@runCatching null
            state == 12 || state == 13
        }.getOrNull()
        if (viaState == true) return true

        val out = runRootOutput("dumpsys wifi | grep -m 1 -E 'SoftApManager|curState=Started|mSoftApState' || true")
        return out.contains("Started", ignoreCase = true) || out.contains("ENABLED", ignoreCase = true)
    }

    private fun toggleHotspot(context: Context, enable: Boolean): Boolean {
        if (enable) {
            // 1. Privileged UID 0 app_process bridge (configures 5 GHz preferred with 2.4 GHz fallback + removes timeout)
            if (TrrnRootBridgeClient.setHotspot(context, true, band = "auto")) {
                Thread.sleep(700L)
                if (ActualChecklistHelper.isHotspotActive()) return true
            }
            // 2. Canonical Android 11-15 tethering shell command (preserves user SSID/password + NAT)
            val tetherCmd =
                "settings put global soft_ap_timeout_enabled 0 2>/dev/null || true; " +
                    "settings put secure soft_ap_timeout_enabled 0 2>/dev/null || true; " +
                    "cmd connectivity start-tethering wifi 2>/dev/null"
            if (runRoot(tetherCmd)) {
                Thread.sleep(700L)
                if (ActualChecklistHelper.isHotspotActive()) return true
            }
            // 3. SoftAP fallback using saved SSID/password (never open a passwordless hotspot)
            val prefs = com.trrn.relay.data.AppPreferences(context)
            val savedSsid = prefs.getHotspotSsid().ifBlank { "SimpleCall-Hotspot" }.replace("'", "'\"'\"'")
            val rawPass = prefs.getHotspotPassword()
            if (rawPass.length < 8) {
                return false
            }
            val savedPass = rawPass.replace("'", "'\"'\"'")
            val softAp5 = "cmd wifi start-softap '$savedSsid' wpa2 '$savedPass' -b 5 2>/dev/null || true"
            val out5 = runRootOutput(softAp5)
            if (out5.contains("started", ignoreCase = true) || out5.contains("success", ignoreCase = true) || ActualChecklistHelper.isHotspotActive()) {
                return true
            }
            val softApCmd = "cmd wifi start-softap '$savedSsid' wpa2 '$savedPass' 2>/dev/null || true"
            val out = runRootOutput(softApCmd)
            return out.contains("started", ignoreCase = true) || out.contains("success", ignoreCase = true) || ActualChecklistHelper.isHotspotActive()
        } else {
            val ok = runRoot("cmd connectivity stop-tethering wifi 2>/dev/null; cmd wifi stop-softap 2>/dev/null")
            val bridgeOk = TrrnRootBridgeClient.setHotspot(context, false, band = "auto")
            return ok || bridgeOk
        }
    }

    private fun playFindMyPhoneAlert(context: Context) {
        val mainHandler = Handler(Looper.getMainLooper())
        mainHandler.post {
            runCatching {
                val am = context.getSystemService(AudioManager::class.java)
                val maxAlarm = am?.getStreamMaxVolume(AudioManager.STREAM_ALARM) ?: 10
                val prevAlarm = am?.getStreamVolume(AudioManager.STREAM_ALARM) ?: maxAlarm
                am?.setStreamVolume(AudioManager.STREAM_ALARM, maxAlarm, 0)

                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                val ringtone = RingtoneManager.getRingtone(context, uri)
                ringtone?.play()

                val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    context.getSystemService(VibratorManager::class.java)?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    context.getSystemService(Vibrator::class.java)
                }
                vibrator?.vibrate(
                    VibrationEffect.createWaveform(longArrayOf(0L, 450L, 200L, 450L, 200L, 450L, 200L, 450L), -1)
                )

                mainHandler.postDelayed({
                    runCatching { ringtone?.stop() }
                    runCatching { vibrator?.cancel() }
                    runCatching { am?.setStreamVolume(AudioManager.STREAM_ALARM, prevAlarm, 0) }
                }, 4000L)
            }
        }
    }

    private fun runRoot(command: String): Boolean {
        if (!RootShell.hasRoot()) return false
        return RootShell.exec(command, timeoutMs = 8_000L).ok
    }

    private fun runRootOutput(command: String): String {
        if (!RootShell.hasRoot()) return ""
        return RootShell.exec(command, timeoutMs = 8_000L).output
    }
}
