package com.trrn.relay.gateway

import android.content.Context
import android.net.wifi.WifiManager
import com.trrn.relay.data.AppPreferences
import com.trrn.relay.protocol.WifiNetworkEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * True-Bond Hotspot & Wi-Fi Bridge Manager (Root):
 * 1. Keeps Android SoftAP hotspot ALWAYS ON so the iPhone stays bonded over the lowest-latency link.
 * 2. Prefers 5 GHz hotspot for calling and automatically falls back to 2.4 GHz if hardware/driver
 *    refuses concurrent 5 GHz SoftAP + Wi-Fi client (STA) mode.
 * 3. Never turns Wi-Fi OFF because the iPhone is on Hotspot, and never turns Hotspot OFF when
 *    Android connects to an external Wi-Fi network.
 * 4. Scans, connects, and disconnects Android's external Wi-Fi via root and keeps NAT/tethering
 *    forwarding active so internet flows Wi-Fi -> Hotspot -> iPhone (falling back to Mobile Data).
 */
class SmartNetworkManager(
    private val context: Context,
    private val prefs: AppPreferences,
    private val isActorConnected: () -> Boolean,
    private val isConnectedViaHotspot: () -> Boolean = { false },
    private val isInActiveCall: () -> Boolean = { false },
    private val onStatusChanged: (String) -> Unit,
    private val onLog: (String) -> Unit
) {
    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private var monitorJob: Job? = null
    private val hotspotActive = AtomicBoolean(false)
    private val forcedHotspotPinUntilOtherNetwork = AtomicBoolean(false)
    @Volatile private var forcedHotspotUntilMs = 0L
    @Volatile private var activeHotspotBand: String = "5ghz"
    @Volatile private var preferredHotspotBand: String = "auto"
    private var lastHotspotRetryMs = 0L
    private var lastBridgeCheckMs = 0L
    private var softApTimeoutDisabled = false
    @Volatile private var cachedRootSsid: String? = null
    @Volatile private var lastSsidNetworkEpoch: Int = -1
    @Volatile private var lastRootSsidCheckMs: Long = 0L
    @Volatile private var lastCredReadMs: Long = 0L
    @Volatile private var cachedHotspotCreds: Pair<String, String>? = null
    private val wakeSignal = AtomicBoolean(false)
    private val networkEpoch = AtomicInteger(0)
    private val pendingOnData5GhzSwitch = AtomicBoolean(false)
    @Volatile private var onDataSinceMs: Long = 0L
    @Volatile private var lastDataBandSwitchAttemptMs: Long = 0L
    @Volatile private var lastBandConfigWritten: String = ""
    @Volatile private var dataSession5GhzDone: Boolean = false
    @Volatile private var explicitBandSwitchPending: Boolean = false

    fun onNetworkChanged() {
        networkEpoch.incrementAndGet()
        cachedRootSsid = null
        lastRootSsidCheckMs = 0L
        wakeSignal.set(true)
    }

    fun onCallEnded() {
        if (pendingOnData5GhzSwitch.get()) {
            wakeSignal.set(true)
        }
    }

    fun onActorDisconnected() {
        lastHotspotRetryMs = 0L
        wakeSignal.set(true)
    }

    fun forceHotspotForUser(reason: String = "Volume button") {
        val now = System.currentTimeMillis()
        forcedHotspotUntilMs = now + FORCED_HOTSPOT_WAIT_MS
        forcedHotspotPinUntilOtherNetwork.set(true)
        lastHotspotRetryMs = 0L
        onLog("$reason — ensuring always-on Hotspot is active (${preferredHotspotBand.uppercase()} preferred).")
        updateStatus("Ensuring Hotspot ON (${preferredHotspotBand.uppercase()})...")
        wakeSignal.set(true)
    }

    @Volatile
    var currentStatusNote: String = "True-Bond Hotspot ready"
        private set

    fun isFallbackHotspotActive(): Boolean = hotspotActive.get()

    fun isHotspotForcedPinned(): Boolean = forcedHotspotPinUntilOtherNetwork.get()

    fun getActiveHotspotBand(): String {
        if (!ActualChecklistHelper.isHotspotActive()) return "off"
        val detected = detectActiveHotspotBand()
        if (detected.isNotBlank()) {
            activeHotspotBand = detected
        }
        return activeHotspotBand
    }

    fun getPreferredHotspotBand(): String = preferredHotspotBand

    fun setPreferredHotspotBand(band: String) {
        val clean = when (band.lowercase()) {
            "2.4", "2g", "2ghz", "2.4ghz" -> "2.4ghz"
            "5", "5g", "5ghz" -> "5ghz"
            else -> "auto"
        }
        preferredHotspotBand = clean
        dataSession5GhzDone = false
        lastDataBandSwitchAttemptMs = 0L
        lastBandConfigWritten = ""
        explicitBandSwitchPending = true
        lastHotspotRetryMs = 0L
        wakeSignal.set(true)
    }

    fun getInternetSource(): String {
        val wifiSsid = readCurrentWifiSsid()
        if (!wifiSsid.isNullOrBlank() && wifiManager?.isWifiEnabled == true) {
            return "wifi"
        }
        val dataOn = runCatching {
            val snap = DeviceControlHelper.getState(context)
            snap.mobileDataEnabled
        }.getOrDefault(false)
        return if (dataOn) "mobile_data" else "none"
    }

    fun getEffectiveHotspotCredentials(forceRefresh: Boolean = false): Pair<String, String> {
        val now = System.currentTimeMillis()
        val cached = cachedHotspotCreds
        if (!forceRefresh && cached != null && now - lastCredReadMs < 60_000L) {
            return cached
        }
        lastCredReadMs = now
        val savedSsid = prefs.getHotspotSsid()
        val savedPass = prefs.getHotspotPassword()
        val fromSystem = readSystemHotspotCredentials()
        val result = if (fromSystem != null && fromSystem.first.isNotBlank()) {
            if (fromSystem.first != savedSsid || fromSystem.second != savedPass) {
                prefs.setHotspotSsid(fromSystem.first)
                if (fromSystem.second.isNotBlank()) {
                    prefs.setHotspotPassword(fromSystem.second)
                }
            }
            fromSystem
        } else {
            savedSsid to savedPass
        }
        cachedHotspotCreds = result
        return result
    }

    fun scanWifiNetworks(): List<WifiNetworkEntry> {
        if (!RootShell.hasRoot()) return emptyList()
        if (wifiManager?.isWifiEnabled != true) {
            return emptyList()
        }
        return runCatching {
            val currentSsid = readCurrentWifiSsid().orEmpty()
            val savedSet = readSavedWifiSsids().map { it.lowercase() }.toSet()
            runSu("cmd wifi start-scan 2>/dev/null || true")
            runCatching { Thread.sleep(1_100L) }
            val raw = runSu("cmd wifi list-scan-results 2>/dev/null || true")
            val bySsid = LinkedHashMap<String, WifiNetworkEntry>()
            for (line in raw.lines()) {
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("BSSID") || trimmed.startsWith("-----")) continue
                // Format: BSSID   Frequency   RSSI   Age(sec)   SSID   Flags
                val m = Regex("""^([0-9a-fA-F:]{17})\s+(\d+)\s+(-?\d+)\s+[\d.]+\s+(.*?)\s*(\[.*)?$""").find(trimmed)
                if (m != null) {
                    val freq = m.groupValues[2].toIntOrNull() ?: 0
                    val rssi = m.groupValues[3].toIntOrNull() ?: -100
                    val ssid = m.groupValues[4].trim().removeSurrounding("\"")
                    val flags = m.groupValues[5].uppercase()
                    if (ssid.isBlank() || ssid.equals("<unknown ssid>", true)) continue
                    val securityType = when {
                        flags.contains("SAE") || flags.contains("WPA3") -> "wpa3"
                        flags.contains("WPA") || flags.contains("PSK") || flags.contains("WEP") -> "wpa2"
                        else -> "open"
                    }
                    val bars = rssiToBars(rssi)
                    val entry = WifiNetworkEntry(
                        ssid = ssid,
                        signalLevel = bars,
                        rssi = rssi,
                        secured = securityType != "open",
                        securityType = securityType,
                        connected = currentSsid.isNotBlank() && ssid.equals(currentSsid, ignoreCase = true),
                        saved = savedSet.contains(ssid.lowercase()),
                        frequencyMhz = freq
                    )
                    val existing = bySsid[ssid.lowercase()]
                    if (existing == null || entry.rssi > existing.rssi) {
                        bySsid[ssid.lowercase()] = entry
                    }
                }
            }
            if (currentSsid.isNotBlank() && !bySsid.containsKey(currentSsid.lowercase())) {
                bySsid[currentSsid.lowercase()] = WifiNetworkEntry(
                    ssid = currentSsid,
                    signalLevel = 4,
                    rssi = -50,
                    secured = true,
                    securityType = "wpa2",
                    connected = true,
                    saved = true,
                    frequencyMhz = 0
                )
            }
            bySsid.values.sortedWith(
                compareByDescending<WifiNetworkEntry> { it.connected }
                    .thenByDescending { it.saved }
                    .thenByDescending { it.rssi }
            ).take(25)
        }.getOrDefault(emptyList())
    }

    fun connectToWifi(ssid: String, password: String?, securityType: String = "wpa2"): Pair<Boolean, String> {
        val cleanSsid = ssid.trim()
        if (cleanSsid.isEmpty()) return false to "Invalid Wi-Fi name."
        if (!RootShell.hasRoot()) return false to "Root permission required to connect Android Wi-Fi."

        ensureWifiEnabledViaRoot()
        runCatching { Thread.sleep(450L) }

        val safeSsid = shQuote(cleanSsid)
        val cleanPass = password?.trim().orEmpty()
        val ok = if (cleanPass.isNotEmpty()) {
            val sec = when (securityType.lowercase()) {
                "wpa3" -> "wpa3"
                "open" -> "open"
                else -> "wpa2"
            }
            val cmd = if (sec == "open") {
                "cmd wifi connect-network $safeSsid open 2>&1"
            } else {
                "cmd wifi connect-network $safeSsid $sec ${shQuote(cleanPass)} 2>&1"
            }
            val out = runSu(cmd)
            !out.contains("error", true) && !out.contains("failed", true) && !out.contains("usage", true)
        } else {
            forceConnectSavedOrOpenWifiViaRoot(cleanSsid)
        }

        if (!ok) {
            return false to "Could not connect to $cleanSsid. Check password and try again."
        }

        // Wait briefly for association, then verify Hotspot bond stayed alive and refresh bridge NAT.
        var connected = false
        for (i in 0 until 6) {
            runCatching { Thread.sleep(500L) }
            onNetworkChanged()
            val cur = readCurrentWifiSsid()
            if (!cur.isNullOrBlank() && cur.equals(cleanSsid, ignoreCase = true)) {
                connected = true
                break
            }
        }

        prefs.rememberSharedWifiSsid(cleanSsid)
        if (!ActualChecklistHelper.isHotspotActive() && !isInActiveCall()) {
            val (hsSsid, hsPass) = getEffectiveHotspotCredentials()
            // Hardware may have rejected 5 GHz concurrent with STA — auto-fallback to 2.4 GHz
            onLog("Hotspot dropped after joining Wi-Fi $cleanSsid — restoring Hotspot (5 GHz -> 2.4 GHz fallback)...")
            enableHotspotPrefer5GhzWithFallback(hsSsid, hsPass)
        }
        ensureInternetBridgeRules()
        val bandLabel = getActiveHotspotBand().uppercase()
        return if (connected) {
            true to "Connected Android to $cleanSsid (Hotspot $bandLabel active)."
        } else {
            true to "Connecting Android to $cleanSsid (Hotspot $bandLabel active)."
        }
    }

    fun disconnectWifi(): Pair<Boolean, String> {
        if (!RootShell.hasRoot()) return false to "Root permission required."
        runSu("cmd wifi disconnect 2>/dev/null || wpa_cli -i wlan0 disconnect 2>/dev/null || true")
        cachedRootSsid = null
        onNetworkChanged()
        ensureInternetBridgeRules()
        return true to "Disconnected Android Wi-Fi (Hotspot stays ON)."
    }

    fun start(scope: CoroutineScope) {
        if (monitorJob?.isActive == true) return
        monitorJob = scope.launch(Dispatchers.IO) {
            delay(800L)
            disableOsSoftApTimeout()
            val (initSsid, _) = getEffectiveHotspotCredentials(forceRefresh = true)
            val initialHotspot = ActualChecklistHelper.isHotspotActive()
            hotspotActive.set(initialHotspot)
            if (initialHotspot) {
                activeHotspotBand = detectActiveHotspotBand().ifBlank { "5ghz" }
                ensureInternetBridgeRules()
                updateStatus("True-Bond Hotspot ON ($initSsid · ${activeHotspotBand.uppercase()})")
            }

            while (isActive) {
                wakeSignal.set(false)
                if (!prefs.isAutoNetworkRecoveryEnabled()) {
                    sleepInterruptibly(8_000L)
                    continue
                }

                if (!softApTimeoutDisabled) {
                    disableOsSoftApTimeout()
                }

                val now = System.currentTimeMillis()
                val osHotspotNow = ActualChecklistHelper.isHotspotActive()
                hotspotActive.set(osHotspotNow)

                // TRUE-BOND MODEL:
                // Never turn Wi-Fi OFF when connected over Hotspot, and never turn Hotspot OFF when Wi-Fi is connected.
                if (osHotspotNow) {
                    val wifiSsid = readCurrentWifiSsid()
                    val detectedBand = detectActiveHotspotBand()
                    val band = detectedBand.ifBlank { activeHotspotBand }
                    activeHotspotBand = band
                    reconcileHotspotBandForConnection(wifiSsid, detectedBand, now)
                    val (hsSsid, _) = getEffectiveHotspotCredentials()
                    if (now - lastBridgeCheckMs > 18_000L) {
                        lastBridgeCheckMs = now
                        ensureInternetBridgeRules()
                    }
                    val srcLabel = if (!wifiSsid.isNullOrBlank()) "Wi-Fi: $wifiSsid" else "Mobile Data / Standby"
                    if (isActorConnected()) {
                        updateStatus("Bonded ($hsSsid · ${band.uppercase()}) · $srcLabel")
                    } else {
                        updateStatus("Hotspot ON ($hsSsid · ${band.uppercase()}) · Waiting for iPhone")
                    }
                    sleepInterruptibly(6_000L)
                    continue
                }

                // Do not disturb radios during an active phone call
                if (isInActiveCall()) {
                    sleepInterruptibly(3_000L)
                    continue
                }

                if (now - lastHotspotRetryMs > HOTSPOT_RETRY_COOLDOWN_MS) {
                    val (hsSsid, hsPass) = getEffectiveHotspotCredentials()
                    onLog("True-Bond: starting always-on Hotspot ($hsSsid, ${preferredHotspotBand.uppercase()} preferred)...")
                    updateStatus("Starting Hotspot ($hsSsid)...")
                    val ok = enableHotspotPrefer5GhzWithFallback(hsSsid, hsPass)
                    lastHotspotRetryMs = System.currentTimeMillis()
                    if (ok) {
                        hotspotActive.set(true)
                        ensureInternetBridgeRules()
                        updateStatus("Hotspot ON ($hsSsid · ${activeHotspotBand.uppercase()})")
                    } else {
                        updateStatus("Retrying Hotspot ON ($hsSsid)...")
                    }
                }

                sleepInterruptibly(3_000L)
            }
        }
    }

    fun stop() {
        monitorJob?.cancel()
        monitorJob = null
    }

    private suspend fun sleepInterruptibly(totalMs: Long) {
        var elapsed = 0L
        while (elapsed < totalMs && !wakeSignal.get()) {
            val step = minOf(500L, totalMs - elapsed)
            delay(step)
            elapsed += step
        }
    }

    private fun enableHotspotPrefer5GhzWithFallback(ssid: String, password: String): Boolean {
        disableOsSoftApTimeout()
        val tryOrder = when (preferredHotspotBand) {
            "2.4ghz" -> listOf("2.4", "5")
            "5ghz" -> listOf("5", "2.4")
            else -> listOf("5", "auto", "2.4")
        }
        for (band in tryOrder) {
            val bandLabel = if (band == "5") "5ghz" else if (band == "2.4") "2.4ghz" else "auto"
            val ok = tryEnableHotspotOnBand(ssid, password, band)
            if (ok) {
                val actual = detectActiveHotspotBand().ifBlank { bandLabel }
                activeHotspotBand = actual
                if (band == "2.4" && preferredHotspotBand != "2.4ghz") {
                    onLog("5 GHz SoftAP unavailable concurrently — auto-fallback to 2.4 GHz active.")
                } else {
                    onLog("Always-on Hotspot active on ${actual.uppercase()}.")
                }
                return true
            }
            if (band == "5") {
                onLog("5 GHz Hotspot start failed — trying automatic/2.4 GHz fallback...")
            }
        }
        return false
    }

    private fun tryEnableHotspotOnBand(ssid: String, password: String, band: String): Boolean {
        val safeSsid = shQuote(ssid)
        val safePass = shQuote(password)
        val cliBand = if (band == "5") "5" else "2"

        // 1. Root app_process bridge sets SoftApConfiguration band (5 GHz or 2.4 GHz) + starts tethering with NAT
        if (TrrnRootBridgeClient.setHotspot(context, true, band = band)) {
            if (waitForHotspotUp("", timeoutMs = 2_000L)) {
                return true
            }
        }

        // 2. Canonical Android 11-15 tethering shell command (preserves NAT upstream Wi-Fi/Cellular bridging)
        val tetherOut = runSu("cmd connectivity start-tethering wifi 2>/dev/null")
        if (waitForHotspotUp(tetherOut, timeoutMs = 1_800L)) {
            return true
        }

        // 3. Explicit SoftAP fallback with requested band (-b 5 or -b 2) when WPA2 passphrase exists
        if (password.length >= 8) {
            val softApOut = runSu("cmd wifi start-softap $safeSsid wpa2 $safePass -b $cliBand 2>/dev/null || cmd wifi start-softap $safeSsid wpa2 $safePass 2>/dev/null")
            if (waitForHotspotUp(softApOut, timeoutMs = 1_800L)) {
                return true
            }
        }
        return false
    }

    private fun reconcileHotspotBandForConnection(wifiSsid: String?, detectedBand: String, now: Long) {
        if (!RootShell.hasRoot()) return
        val onWifiSta = !wifiSsid.isNullOrBlank() && wifiManager?.isWifiEnabled == true
        val internetSource = if (onWifiSta) "wifi" else getInternetSource()
        val onMobileDataOnly = !onWifiSta && (internetSource == "mobile_data" || wifiManager?.isWifiEnabled != true)

        if (onMobileDataOnly) {
            if (onDataSinceMs == 0L) onDataSinceMs = now
            // Respect explicit 2.4 GHz lock from the user.
            if (preferredHotspotBand == "2.4ghz") {
                if (lastBandConfigWritten != "2.4") {
                    if (TrrnRootBridgeClient.setHotspotBandOnly(context, "2.4")) {
                        lastBandConfigWritten = "2.4"
                    }
                }
                if (explicitBandSwitchPending && detectedBand == "5ghz" && !isInActiveCall() &&
                    now - lastDataBandSwitchAttemptMs >= BAND_SWITCH_COOLDOWN_MS
                ) {
                    lastDataBandSwitchAttemptMs = now
                    explicitBandSwitchPending = false
                    switchHotspotToBandSafely("2.4")
                }
                return
            }

            // Always persist SoftApConfiguration = 5 GHz while on Mobile Data (zero disconnect).
            if (lastBandConfigWritten != "5") {
                if (TrrnRootBridgeClient.setHotspotBandOnly(context, "5")) {
                    lastBandConfigWritten = "5"
                }
            }

            // Already running on 5 GHz: keep untouched with zero disconnect!
            if (detectedBand == "5ghz") {
                dataSession5GhzDone = true
                pendingOnData5GhzSwitch.set(false)
                explicitBandSwitchPending = false
                return
            }

            // Never restart if frequency could not be positively detected as 2.4 GHz.
            if (detectedBand != "2.4ghz") return

            // Wait brief debounce so Wi-Fi roaming/flicker never causes an unnecessary band switch.
            if (!explicitBandSwitchPending && now - onDataSinceMs < ON_DATA_5GHZ_DEBOUNCE_MS) return

            // Never drop an active call; defer until onCallEnded().
            if (isInActiveCall()) {
                if (pendingOnData5GhzSwitch.compareAndSet(false, true)) {
                    onLog("On Mobile Data — deferring Hotspot 5 GHz upgrade until call ends.")
                }
                return
            }

            val shouldSwitch = !dataSession5GhzDone || pendingOnData5GhzSwitch.get() || explicitBandSwitchPending
            if (shouldSwitch && now - lastDataBandSwitchAttemptMs >= BAND_SWITCH_COOLDOWN_MS) {
                lastDataBandSwitchAttemptMs = now
                dataSession5GhzDone = true
                pendingOnData5GhzSwitch.set(false)
                explicitBandSwitchPending = false
                onLog("On Mobile Data — switching Hotspot from 2.4 GHz to 5 GHz (brief reconnect; skipped when already on 5 GHz or during calls)...")
                switchHotspotToBandSafely("5")
            }
            return
        }

        // Connected to external Wi-Fi STA: reset mobile-data session markers.
        onDataSinceMs = 0L
        dataSession5GhzDone = false
        pendingOnData5GhzSwitch.set(false)

        val desiredCfgBand = when (preferredHotspotBand) {
            "5ghz" -> "5"
            "2.4ghz" -> "2.4"
            else -> "auto"
        }
        if (lastBandConfigWritten != desiredCfgBand) {
            if (TrrnRootBridgeClient.setHotspotBandOnly(context, desiredCfgBand)) {
                lastBandConfigWritten = desiredCfgBand
            }
        }

        // Only force a live restart while on Wi-Fi if the user explicitly tapped 5 GHz / 2.4 GHz.
        if (explicitBandSwitchPending && desiredCfgBand != "auto") {
            val expectedBand = if (desiredCfgBand == "5") "5ghz" else "2.4ghz"
            if (detectedBand == expectedBand) {
                explicitBandSwitchPending = false
                return
            }
            if (!isInActiveCall() && detectedBand.isNotBlank() &&
                now - lastDataBandSwitchAttemptMs >= BAND_SWITCH_COOLDOWN_MS
            ) {
                lastDataBandSwitchAttemptMs = now
                explicitBandSwitchPending = false
                onLog("Applying requested Hotspot band ($expectedBand)...")
                switchHotspotToBandSafely(desiredCfgBand)
            }
        }
    }

    private fun switchHotspotToBandSafely(targetBand: String): Boolean {
        val ok = TrrnRootBridgeClient.switchHotspotBand(context, targetBand)
        if (ok && waitForHotspotUp("", timeoutMs = 3_500L)) {
            runCatching { Thread.sleep(600L) }
            val actual = detectActiveHotspotBand()
            if (actual.isNotBlank()) {
                activeHotspotBand = actual
            }
            ensureInternetBridgeRules()
            if (targetBand == "5" && actual == "5ghz") {
                onLog("Hotspot upgraded to 5 GHz successfully.")
                return true
            }
            if (targetBand == "2.4" && actual == "2.4ghz") {
                onLog("Hotspot switched to 2.4 GHz successfully.")
                return true
            }
            if (actual.isNotBlank()) {
                onLog("Hotspot running on ${actual.uppercase()} after band switch request ($targetBand).")
                return true
            }
        }
        // Fallback so the user is never left without the hotspot bond if 5 GHz was rejected by the driver.
        val (hsSsid, hsPass) = getEffectiveHotspotCredentials()
        onLog("Band switch to $targetBand GHz did not complete — restoring Hotspot bond (auto fallback)...")
        val restored = enableHotspotPrefer5GhzWithFallback(hsSsid, hsPass)
        if (restored) {
            ensureInternetBridgeRules()
        }
        return restored
    }

    /**
     * Ensures Linux forwarding allows hotspot clients (iPhone) to reach internet via active Wi-Fi (wlan0)
     * first, falling back to Android mobile data (rmnet/ccmni) when Wi-Fi is off/unavailable.
     * Also cleans up stale `wlan1` FORWARD rules left behind when the real SoftAP interface is `ap0`.
     */
    private fun ensureInternetBridgeRules() {
        if (!RootShell.hasRoot()) return
        val cmd = """
            echo 1 > /proc/sys/net/ipv4/ip_forward 2>/dev/null || true
            if ! ip -o -4 addr show wlan1 2>/dev/null | grep -q 'inet '; then
              while iptables -D FORWARD -i wlan1 -j ACCEPT 2>/dev/null; do :; done
              while iptables -D FORWARD -o wlan1 -m state --state RELATED,ESTABLISHED -j ACCEPT 2>/dev/null; do :; done
            fi
            AP_IF=$(ip -o -4 addr show 2>/dev/null | awk '/inet /{print $2}' | sed 's/@.*//' | grep -E '^(ap[0-9]|ap_br_|swlan|softap)' | head -n1)
            if [ -z "${'$'}AP_IF" ]; then
              PROP_IF=$(getprop ro.vendor.wifi.sap.interface 2>/dev/null)
              [ -z "${'$'}PROP_IF" ] && PROP_IF=$(getprop wifi.tethering.interface 2>/dev/null)
              if [ -n "${'$'}PROP_IF" ] && ip -o -4 addr show "${'$'}PROP_IF" 2>/dev/null | grep -q 'inet '; then
                AP_IF="${'$'}PROP_IF"
              fi
            fi
            if [ -z "${'$'}AP_IF" ] && ip -o -4 addr show wlan1 2>/dev/null | grep -q 'inet '; then
              AP_IF="wlan1"
            fi
            if [ -n "${'$'}AP_IF" ]; then
              iptables -C FORWARD -i "${'$'}AP_IF" -j ACCEPT 2>/dev/null || iptables -I FORWARD 1 -i "${'$'}AP_IF" -j ACCEPT 2>/dev/null || true
              iptables -C FORWARD -o "${'$'}AP_IF" -m state --state RELATED,ESTABLISHED -j ACCEPT 2>/dev/null || iptables -I FORWARD 1 -o "${'$'}AP_IF" -m state --state RELATED,ESTABLISHED -j ACCEPT 2>/dev/null || true
              if ip -o -4 addr show wlan0 2>/dev/null | grep -q 'inet '; then
                iptables -t nat -C POSTROUTING -o wlan0 -j MASQUERADE 2>/dev/null || iptables -t nat -A POSTROUTING -o wlan0 -j MASQUERADE 2>/dev/null || true
              fi
              for MOB_IF in $(ip -o -4 addr show 2>/dev/null | awk '/inet /{print $2}' | sed 's/@.*//' | grep -E '^(rmnet|ccmni)' | sort -u); do
                iptables -t nat -C POSTROUTING -o "${'$'}MOB_IF" -j MASQUERADE 2>/dev/null || iptables -t nat -A POSTROUTING -o "${'$'}MOB_IF" -j MASQUERADE 2>/dev/null || true
              done
            fi
        """.trimIndent()
        runSu(cmd)
    }

    /**
     * Collects a complete read-only Wi-Fi / SoftAP / DBS / STA+AP concurrency compatibility report.
     * Passwords/PSKs are automatically redacted so the report is safe to share.
     */
    fun buildWifiTechDiagnosticsReport(): String {
        val sb = StringBuilder()
        val hasRoot = RootShell.hasRoot()
        fun runDiag(cmd: String, timeoutMs: Long = 10_000L): String {
            if (!hasRoot) return "(root unavailable)"
            val out = RootShell.exec(cmd, timeoutMs = timeoutMs).output.trim()
            return if (out.isEmpty()) "(empty)" else redactSecrets(out)
        }

        val iwListRaw = if (hasRoot) RootShell.exec("which iw >/dev/null 2>&1 && iw list 2>&1 || echo '(iw binary not found)'", timeoutMs = 10_000L).output else "(root unavailable)"
        val iwCombos = Regex("""valid interface combinations:[\s\S]*?(?=\n\t\S|\z)""", RegexOption.IGNORE_CASE)
            .find(iwListRaw)?.value?.trim().orEmpty()
        val maxChannels = Regex("""#channels\s*<=\s*(\d+)""").findAll(iwCombos)
            .mapNotNull { it.groupValues[1].toIntOrNull() }.maxOrNull()
        val supportsApStaCombo = iwCombos.contains("AP", ignoreCase = true) && iwCombos.contains("managed", ignoreCase = true)
        val dumpsysWifiSummary = runDiag(
            "dumpsys wifi 2>/dev/null | grep -iE 'is5GhzBandSupported|is6GhzBandSupported|isBridged|isStaApConcurrency|SoftApCapability|SoftApInfo|mSoftApState|curState=Started|mFrequency|frequency=|sta\\+ap|dbs|concurrency|maxNumberOfClients|supportedFeature|CountryCode' | head -n 120"
        )
        val verdict = when {
            !hasRoot -> "UNKNOWN (root unavailable)"
            maxChannels != null && maxChannels >= 2 && supportsApStaCombo ->
                "LIKELY YES — Kernel reports #channels <= $maxChannels with managed(STA)+AP combination (True 2.4+5 GHz DBS possible!)"
            maxChannels == 1 && supportsApStaCombo ->
                "SINGLE-BAND ONLY — Kernel reports #channels <= 1 with managed(STA)+AP (must share one band/channel; Auto 5->2.4 recommended)"
            iwListRaw.contains("not found", ignoreCase = true) ->
                "NEEDS DUMPSYS CHECK — `iw` binary missing on ROM; check SoftApCapability & vendor driver section below"
            else ->
                "UNCLEAR — Inspect `valid interface combinations`, `dumpsys wifi`, and `dmesg` sections below"
        }

        sb.appendLine("================================================================")
        sb.appendLine("  SIMPLE CALL — WI-FI / HOTSPOT / DBS COMPATIBILITY REPORT")
        sb.appendLine("================================================================")
        sb.appendLine("Generated (UTC ms): ${System.currentTimeMillis()}")
        sb.appendLine("Root Available: $hasRoot")
        sb.appendLine("Active Hotspot Band: ${getActiveHotspotBand().uppercase()}")
        sb.appendLine("Preferred Hotspot Band: ${preferredHotspotBand.uppercase()}")
        sb.appendLine("Connected Wi-Fi SSID: ${readCurrentWifiSsid() ?: "(none)"}")
        sb.appendLine("Internet Source: ${getInternetSource()}")
        sb.appendLine("VERDICT: $verdict")
        sb.appendLine()

        sb.appendLine("--- 1. DEVICE & PLATFORM INFO ---")
        sb.appendLine(runDiag(
            "echo \"model=$(getprop ro.product.model) device=$(getprop ro.product.device) mfr=$(getprop ro.product.manufacturer)\"; " +
                "echo \"platform=$(getprop ro.board.platform) hw=$(getprop ro.hardware) boot_hw=$(getprop ro.boot.hardware)\"; " +
                "echo \"android=$(getprop ro.build.version.release) sdk=$(getprop ro.build.version.sdk) build=$(getprop ro.build.display.id)\"; " +
                "uname -a"
        ))
        sb.appendLine()

        sb.appendLine("--- 2. LIVE INTERFACES, FREQUENCIES & CHANNELS (`iw dev` / `ip`) ---")
        sb.appendLine("[iw dev]")
        sb.appendLine(runDiag("which iw >/dev/null 2>&1 && iw dev 2>&1 || echo '(iw not found)'"))
        sb.appendLine("[ip addr show (wifi/ap/rmnet/ccmni)]")
        sb.appendLine(runDiag("ip -o addr show 2>/dev/null | grep -E 'wlan|ap|swlan|softap|p2p|rmnet|ccmni' || ip -o addr show"))
        sb.appendLine("[ip route show table all (main/default)]")
        sb.appendLine(runDiag("ip route show table main; echo '--- ip rule ---'; ip rule show"))
        sb.appendLine()

        sb.appendLine("--- 3. PHY INTERFACE COMBINATIONS & BANDS (`iw list`) ---")
        sb.appendLine(redactSecrets(iwListRaw).take(22_000))
        sb.appendLine()

        sb.appendLine("--- 4. ANDROID WIFI FRAMEWORK CONCURRENCY & SOFTAP CAPABILITIES ---")
        sb.appendLine(dumpsysWifiSummary)
        sb.appendLine("[cmd wifi status]")
        sb.appendLine(runDiag("cmd wifi status 2>&1"))
        sb.appendLine("[cmd wifi get-country-code / features]")
        sb.appendLine(runDiag("cmd wifi get-country-code 2>&1; cmd wifi get-softap-supported-features 2>&1 || true"))
        sb.appendLine("[WifiConfigStoreSoftAp.xml (REDACTED)]")
        sb.appendLine(runDiag(
            "cat /data/misc/apexdata/com.android.wifi/WifiConfigStoreSoftAp.xml 2>/dev/null || " +
                "cat /data/misc/wifi/WifiConfigStoreSoftAp.xml 2>/dev/null || echo '(not found)'"
        ))
        sb.appendLine()

        sb.appendLine("--- 5. TETHERING, FORWARDING & NAT RULES ---")
        sb.appendLine("ip_forward=${runDiag("cat /proc/sys/net/ipv4/ip_forward 2>/dev/null")}")
        sb.appendLine("[iptables FORWARD]")
        sb.appendLine(runDiag("iptables -L FORWARD -n -v 2>&1 | head -n 40"))
        sb.appendLine("[iptables nat POSTROUTING]")
        sb.appendLine(runDiag("iptables -t nat -L POSTROUTING -n -v 2>&1 | head -n 40"))
        sb.appendLine("[dumpsys tethering (summary)]")
        sb.appendLine(runDiag("dumpsys tethering 2>/dev/null | head -n 100"))
        sb.appendLine()

        sb.appendLine("--- 6. WIFI DRIVER, MODULES, CONSYS & PROPERTIES ---")
        sb.appendLine("[lsmod]")
        sb.appendLine(runDiag("lsmod 2>/dev/null | grep -iE 'wlan|wifi|mt|wmt|conn|bt|cfg80211|mac80211' || lsmod 2>/dev/null | head -n 50"))
        sb.appendLine("[getprop wifi/wlan/consys/dbs/softap]")
        sb.appendLine(runDiag("getprop | grep -iE 'wifi|wlan|softap|tether|consys|mt66|wmt|dbs|sap|ap_band|mediatek\\.wcn|chip' | head -n 140"))
        sb.appendLine("[/vendor/etc/wifi files]")
        sb.appendLine(runDiag("ls -la /vendor/etc/wifi /vendor/firmware/wifi /odm/etc/wifi 2>/dev/null | head -n 80"))
        sb.appendLine("[dmesg wifi/dbs/softap (recent)]")
        sb.appendLine(runDiag("dmesg 2>/dev/null | grep -iE 'wlan|mt66|wmt|consys|softap|ap0|swlan|dbs|scc|mcc|concurrent|5ghz|freq|sap|cfg80211' | tail -n 120"))
        sb.appendLine()

        sb.appendLine("--- 7. SOFTAP / WIFI CONCURRENCY OVERLAY FLAGS (dumpsys wifi full grep) ---")
        sb.appendLine(runDiag(
            "dumpsys wifi 2>/dev/null | grep -iE 'config_wifi|SoftAp|dual_band|multi_ap|bridged|concurrency|dbs|channel|band|allowed|5GHz|2\\.4GHz|WifiChip|IWifi' | head -n 160"
        ))
        sb.appendLine()
        sb.appendLine("--- END OF WI-FI TECH REPORT ---")
        return sb.toString()
    }

    private fun redactSecrets(text: String): String {
        var out = text
        out = Regex("""(<string\s+name="(?:Passphrase|PreSharedKey)">)[^<]*(</string>)""", RegexOption.IGNORE_CASE)
            .replace(out) { "${it.groupValues[1]}[REDACTED]${it.groupValues[2]}" }
        out = Regex("""(?i)(passphrase|presharedkey|password|psk)\s*([=:])\s*"?[^"\n\r,} ]+"?""")
            .replace(out) { "${it.groupValues[1]}${it.groupValues[2]}[REDACTED]" }
        return out
    }

    private fun detectActiveHotspotBand(): String {
        if (!RootShell.hasRoot()) return ""
        // Query SoftApInfoMap specifically so wlan0's STA Frequency is never misread as the hotspot band.
        val softApOut = runSu("dumpsys wifi 2>/dev/null | grep -E 'mCurrentSoftApInfoMap|SoftApInfo\\{' | tail -n 10 || true")
        val softApFreq = Regex("""frequency[=:\s]+(\d{4})""", RegexOption.IGNORE_CASE)
            .findAll(softApOut).lastOrNull()?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (softApFreq != null) {
            return if (softApFreq >= 4900) "5ghz" else "2.4ghz"
        }
        val iwOut = runSu("command -v iw >/dev/null 2>&1 && iw dev 2>/dev/null | grep -A 8 -E 'Interface (ap|swlan|softap)' | head -n 16 || true")
        val iwFreq = Regex("""\((\d{4})\s*MHz\)""", RegexOption.IGNORE_CASE).find(iwOut)?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (iwFreq != null) {
            return if (iwFreq >= 4900) "5ghz" else "2.4ghz"
        }
        return ""
    }

    private fun readSavedWifiSsids(): List<String> {
        val out = runSu("cmd wifi list-networks 2>/dev/null || true")
        val result = mutableListOf<String>()
        for (line in out.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("Network Id")) continue
            val parts = trimmed.split(Regex("\\s{2,}|\\t"))
            val ssid = parts.getOrNull(1)?.trim()?.removeSurrounding("\"")
            if (!ssid.isNullOrBlank()) result.add(ssid)
        }
        return result
    }

    private fun disableOsSoftApTimeout() {
        if (!RootShell.hasRoot()) return
        runSu(
            "settings put global soft_ap_timeout_enabled 0 2>/dev/null || true; " +
                "settings put secure soft_ap_timeout_enabled 0 2>/dev/null || true; " +
                "settings put system soft_ap_timeout_enabled 0 2>/dev/null || true; " +
                "settings put global wifi_ap_timeout_setting 0 2>/dev/null || true; " +
                "settings put secure wifi_ap_timeout_setting 0 2>/dev/null || true; " +
                "settings put global wifi_hotspot_auto_turn_off 0 2>/dev/null || true; " +
                "settings put secure wifi_hotspot_auto_turn_off 0 2>/dev/null || true; " +
                "settings put global softap_auto_shutdown 0 2>/dev/null || true; " +
                "settings put secure softap_auto_shutdown 0 2>/dev/null || true; " +
                "settings put global tether_auto_shutdown 0 2>/dev/null || true; " +
                "settings put global wifi_softap_timeout 0 2>/dev/null || true; " +
                "for f in /data/misc/apexdata/com.android.wifi/WifiConfigStoreSoftAp.xml /data/misc/wifi/WifiConfigStoreSoftAp.xml; do " +
                "  if [ -f \"\$f\" ]; then " +
                "    sed -i 's/name=\"AutoShutdownEnabled\" value=\"true\"/name=\"AutoShutdownEnabled\" value=\"false\"/g' \"\$f\" 2>/dev/null || true; " +
                "  fi; " +
                "done"
        )
        softApTimeoutDisabled = true
    }

    fun readCurrentWifiSsid(): String? {
        val fromApi = runCatching {
            @Suppress("DEPRECATION")
            val info = wifiManager?.connectionInfo
            info?.ssid?.trim()?.removeSurrounding("\"")?.takeIf {
                it.isNotBlank() && !it.equals("<unknown ssid>", ignoreCase = true) && it != "0x"
            }
        }.getOrNull()
        if (!fromApi.isNullOrBlank()) {
            cachedRootSsid = fromApi
            lastSsidNetworkEpoch = networkEpoch.get()
            return fromApi
        }

        val epoch = networkEpoch.get()
        val nowMs = System.currentTimeMillis()
        if (lastSsidNetworkEpoch == epoch && (cachedRootSsid != null || nowMs - lastRootSsidCheckMs < 15_000L)) {
            return cachedRootSsid
        }
        if (wifiManager?.isWifiEnabled != true) {
            cachedRootSsid = null
            lastSsidNetworkEpoch = epoch
            lastRootSsidCheckMs = nowMs
            return null
        }

        val fromRoot = runCatching {
            val out = runSu("cmd wifi status 2>/dev/null || dumpsys wifi 2>/dev/null | grep -m1 'SSID:'")
            val regex = Regex("""SSID:\s*"?([^",\n\r]+)"?""")
            regex.find(out)?.groupValues?.getOrNull(1)
                ?.trim()
                ?.removeSurrounding("\"")
                ?.takeIf { it.isNotBlank() && !it.equals("<unknown ssid>", ignoreCase = true) }
        }.getOrNull()
        cachedRootSsid = fromRoot
        lastSsidNetworkEpoch = epoch
        lastRootSsidCheckMs = nowMs
        return fromRoot
    }

    private fun readSystemHotspotCredentials(): Pair<String, String>? {
        if (!RootShell.hasRoot()) return null
        return runCatching {
            val xml = runSu(
                "cat /data/misc/apexdata/com.android.wifi/WifiConfigStoreSoftAp.xml 2>/dev/null || " +
                    "cat /data/misc/wifi/WifiConfigStoreSoftAp.xml 2>/dev/null || true"
            )
            if (xml.isNotBlank()) {
                val ssid = Regex("""<string\s+name="SSID">([^<]+)</string>""")
                    .find(xml)?.groupValues?.getOrNull(1)?.trim()
                val pass = Regex("""<string\s+name="(?:Passphrase|PreSharedKey)">([^<]*)</string>""")
                    .find(xml)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                if (!ssid.isNullOrBlank()) {
                    return@runCatching decodeXmlEntities(ssid) to decodeXmlEntities(pass)
                }
            }
            val dump = runSu("dumpsys wifi 2>/dev/null | grep -A 12 -E 'mSoftApConfig|SoftApConfiguration' | head -n 20")
            if (dump.isNotBlank()) {
                val ssid = Regex("""(?:mSsid|SSID)\s*[=:]\s*"?([^",\n\r}]+)"?""")
                    .find(dump)?.groupValues?.getOrNull(1)?.trim()
                val pass = Regex("""(?:mPassphrase|Passphrase|mPreSharedKey)\s*[=:]\s*"?([^",\n\r}]+)"?""")
                    .find(dump)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                if (!ssid.isNullOrBlank() && !ssid.equals("null", ignoreCase = true)) {
                    val cleanPass = if (pass.equals("null", ignoreCase = true)) "" else pass
                    return@runCatching ssid to cleanPass
                }
            }
            null
        }.getOrNull()
    }

    private fun decodeXmlEntities(raw: String): String {
        return raw
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
    }

    private fun ensureWifiEnabledViaRoot() {
        runSu("cmd wifi set-wifi-enabled enabled 2>/dev/null || svc wifi enable 2>/dev/null")
    }

    private fun forceConnectSavedOrOpenWifiViaRoot(ssid: String): Boolean {
        val safeSsid = shQuote(ssid)
        val listOut = runSu("cmd wifi list-networks 2>/dev/null")
        val tokenRegex = Regex("(?i)(?:^|\\s|\")" + Regex.escape(ssid) + "(?:\\s|\"|$)")
        val netId = listOut.lines().firstOrNull { line ->
            tokenRegex.containsMatchIn(line)
        }?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.takeIf { it.all(Char::isDigit) }

        if (netId != null) {
            val out = runSu(
                "wpa_cli -i wlan0 enable_network $netId 2>/dev/null && wpa_cli -i wlan0 select_network $netId 2>/dev/null"
            )
            if (out.contains("OK", ignoreCase = true)) {
                return true
            }
        }
        val res = runSu("cmd wifi connect-network $safeSsid open 2>/dev/null")
        return res.isNotBlank() && !res.contains("error", ignoreCase = true) && !res.contains("usage", ignoreCase = true)
    }

    private fun waitForHotspotUp(startOutput: String, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            if (verifyHotspotUp(startOutput)) return true
            if (System.currentTimeMillis() >= deadline) return false
            Thread.sleep(300L)
        }
    }

    private fun verifyHotspotUp(startOutput: String): Boolean {
        if (ActualChecklistHelper.isHotspotActive()) return true
        val status = runSu(
            "ip addr show 2>/dev/null | grep -E 'ap[0-9]|wlan1|swlan[0-9]|softap'; " +
                "dumpsys tethering 2>/dev/null | grep -m 3 -E 'Active|tethered|ap0|wlan1|swlan0' || true; " +
                "dumpsys wifi 2>/dev/null | grep -m 2 -E 'mSoftApState|curState=Started' || true"
        )
        return Regex("""\b(ap\d+|wlan1|swlan\d+|softap)\b""", RegexOption.IGNORE_CASE).containsMatchIn(status) ||
            status.contains("curState=Started", ignoreCase = true) ||
            status.contains("TETHERING_STATE_TETHERED", ignoreCase = true) ||
            startOutput.contains("started", ignoreCase = true) ||
            startOutput.contains("success", ignoreCase = true)
    }

    private fun rssiToBars(rssi: Int): Int = when {
        rssi >= -55 -> 4
        rssi >= -67 -> 3
        rssi >= -78 -> 2
        rssi >= -88 -> 1
        else -> 0
    }

    private fun shQuote(s: String): String = "'" + s.replace("'", "'\"'\"'") + "'"

    private fun updateStatus(note: String) {
        currentStatusNote = note
        onStatusChanged(note)
    }

    private fun runSu(command: String): String {
        if (!RootShell.hasRoot()) return ""
        return RootShell.exec(command, timeoutMs = 8_000L).output
    }

    companion object {
        private const val HOTSPOT_RETRY_COOLDOWN_MS = 2_500L
        private const val FORCED_HOTSPOT_WAIT_MS = 5 * 60 * 1_000L
        private const val ON_DATA_5GHZ_DEBOUNCE_MS = 3_000L
        private const val BAND_SWITCH_COOLDOWN_MS = 30_000L
    }
}
