package com.trrn.relay.gateway

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Root-backed battery guard that forcefully pauses and restricts non-essential third-party
 * background apps while keeping everything required for Simple Call, hotspot/Wi-Fi bridging,
 * system calling/telephony, system SMS/messaging, launcher, keyboard, and root management alive.
 */
class BackgroundBatteryGuard(
    private val context: Context,
    private val scope: CoroutineScope,
    private val isMirrorRunning: () -> Boolean,
    private val isCallBusy: () -> Boolean,
    private val onLog: (String) -> Unit
) {
    private val enforcing = AtomicBoolean(false)
    private var periodicJob: Job? = null
    private var pendingOnceJob: Job? = null

    fun start() {
        periodicJob?.cancel()
        periodicJob = scope.launch(Dispatchers.IO) {
            delay(INITIAL_DELAY_MS)
            while (isActive) {
                enforceOnce(requireScreenOff = true, reason = "periodic")
                delay(PERIODIC_INTERVAL_MS)
            }
        }
    }

    fun enforceSoon(delayMs: Long = 1_800L, requireScreenOff: Boolean = false, reason: String = "mirror-exit") {
        pendingOnceJob?.cancel()
        pendingOnceJob = scope.launch(Dispatchers.IO) {
            if (delayMs > 0L) delay(delayMs)
            enforceOnce(requireScreenOff = requireScreenOff, reason = reason)
        }
    }

    fun stop() {
        periodicJob?.cancel()
        periodicJob = null
        pendingOnceJob?.cancel()
        pendingOnceJob = null
    }

    private fun enforceOnce(requireScreenOff: Boolean, reason: String) {
        if (isMirrorRunning() || isCallBusy()) return
        val pm = context.getSystemService(PowerManager::class.java)
        val screenInteractive = pm?.isInteractive == true
        if (requireScreenOff && screenInteractive) return
        if (!RootShell.hasRoot()) return
        if (!enforcing.compareAndSet(false, true)) return

        try {
            val ownPkg = context.packageName
            // Always keep global cached apps freezer enabled to suspend non-exempt apps,
            // while explicitly keeping our own package exempt and active.
            RootShell.exec(
                buildString {
                    append("dumpsys deviceidle whitelist +$ownPkg >/dev/null 2>&1 || true; ")
                    append("am set-standby-bucket $ownPkg active >/dev/null 2>&1 || true; ")
                    append("cmd appops set $ownPkg START_FOREGROUND allow >/dev/null 2>&1 || true; ")
                    append("cmd appops set $ownPkg RUN_IN_BACKGROUND allow >/dev/null 2>&1 || true; ")
                    append("cmd appops set $ownPkg RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1 || true; ")
                    append("settings put global cached_apps_freezer enabled >/dev/null 2>&1 || true; ")
                    append("device_config put activity_manager_native_boot use_freezer true >/dev/null 2>&1 || true")
                },
                timeoutMs = 6_000L
            )

            // Re-check live state before pausing user apps
            if (isMirrorRunning() || isCallBusy()) return

            val allowlist = buildAllowlist(ownPkg, includeForegroundActivity = screenInteractive)
            val thirdPartyRes = RootShell.exec("pm list packages -3", timeoutMs = 8_000L)
            if (!thirdPartyRes.ok) return

            val targets = thirdPartyRes.output
                .lineSequence()
                .map { line -> line.trim().removePrefix("package:").trim() }
                .filter { pkg -> VALID_PACKAGE_REGEX.matches(pkg) }
                .filterNot { pkg -> isProtectedPackage(pkg, allowlist) }
                .distinct()
                .toList()

            if (targets.isEmpty()) return

            var pausedCount = 0
            for (chunk in targets.chunked(BATCH_SIZE)) {
                if (isMirrorRunning() || isCallBusy()) return
                val cmd = buildString {
                    for (pkg in chunk) {
                        append("am set-standby-bucket $pkg restricted >/dev/null 2>&1 || true; ")
                        append("cmd appops set $pkg RUN_IN_BACKGROUND ignore >/dev/null 2>&1 || true; ")
                        append("cmd appops set $pkg RUN_ANY_IN_BACKGROUND ignore >/dev/null 2>&1 || true; ")
                        append("am force-stop $pkg >/dev/null 2>&1 || true; ")
                    }
                }
                val res = RootShell.exec(cmd, timeoutMs = 20_000L)
                if (res.ok) {
                    pausedCount += chunk.size
                }
            }

            if (pausedCount > 0) {
                onLog("Battery Guard ($reason): paused $pausedCount background apps (hotspot, calling, SMS & Simple Call kept active).")
            }
        } catch (_: Throwable) {
        } finally {
            enforcing.set(false)
        }
    }

    private fun buildAllowlist(ownPkg: String, includeForegroundActivity: Boolean): Set<String> {
        val allowed = HashSet<String>(PROTECTED_EXACT_PACKAGES.size + 16)
        allowed.addAll(PROTECTED_EXACT_PACKAGES)
        allowed.add(ownPkg.lowercase())

        runCatching { Telephony.Sms.getDefaultSmsPackage(context) }
            .getOrNull()
            ?.trim()
            ?.lowercase()
            ?.takeIf { VALID_PACKAGE_REGEX.matches(it) }
            ?.let { allowed.add(it) }

        runCatching { context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage }
            .getOrNull()
            ?.trim()
            ?.lowercase()
            ?.takeIf { VALID_PACKAGE_REGEX.matches(it) }
            ?.let { allowed.add(it) }

        runCatching {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val resolves = queryHomeLaunchers(context.packageManager, homeIntent)
            resolves.forEach { info ->
                val pkg = info.activityInfo?.packageName?.trim()?.lowercase()
                if (pkg != null && VALID_PACKAGE_REGEX.matches(pkg)) {
                    allowed.add(pkg)
                }
            }
        }

        runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
                ?.substringBefore('/')
                ?.trim()
                ?.lowercase()
                ?.takeIf { VALID_PACKAGE_REGEX.matches(it) }
                ?.let { allowed.add(it) }
        }

        if (includeForegroundActivity) {
            resolveForegroundPackage()?.let { allowed.add(it.lowercase()) }
        }

        return allowed
    }

    @Suppress("DEPRECATION")
    private fun queryHomeLaunchers(
        pm: PackageManager,
        homeIntent: Intent
    ): List<android.content.pm.ResolveInfo> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(homeIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            pm.queryIntentActivities(homeIntent, 0)
        }

    private fun resolveForegroundPackage(): String? {
        val res = RootShell.exec(
            "dumpsys activity activities 2>/dev/null | grep -E 'topResumedActivity|mResumedActivity|ResumedActivity' | head -n 3",
            timeoutMs = 3_000L
        )
        if (!res.ok) return null
        val match = COMPONENT_PKG_REGEX.find(res.output) ?: return null
        val pkg = match.groupValues[1].trim()
        return if (VALID_PACKAGE_REGEX.matches(pkg)) pkg else null
    }

    private fun isProtectedPackage(pkg: String, allowlist: Set<String>): Boolean {
        val lower = pkg.lowercase()
        if (lower in allowlist) return true
        if (PROTECTED_PREFIXES.any { lower.startsWith(it) }) return true
        val tokens = lower.split('.')
        return tokens.any { it in PROTECTED_TOKENS }
    }

    companion object {
        private const val INITIAL_DELAY_MS = 10_000L
        private const val PERIODIC_INTERVAL_MS = 10L * 60L * 1000L
        private const val BATCH_SIZE = 25

        private val VALID_PACKAGE_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
        private val COMPONENT_PKG_REGEX = Regex("([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+)/")

        private val PROTECTED_EXACT_PACKAGES = setOf(
            "android",
            "com.trrn.relay",
            "com.android.phone",
            "com.android.server.telecom",
            "com.android.dialer",
            "com.google.android.dialer",
            "com.android.incallui",
            "com.android.mms",
            "com.android.mms.service",
            "com.android.messaging",
            "com.google.android.apps.messaging",
            "com.android.stk",
            "com.android.systemui",
            "com.android.settings",
            "com.android.bluetooth",
            "com.android.shell",
            "com.android.networkstack",
            "com.google.android.networkstack",
            "com.android.wifi",
            "com.google.android.wifi",
            "com.android.tethering",
            "com.google.android.ims",
            "com.google.android.gms",
            "com.topjohnwu.magisk",
            "me.weishu.kernelsu",
            "me.bmax.apatch",
            "eu.chainfire.supersu"
        )

        private val PROTECTED_PREFIXES = listOf(
            "com.android.providers.",
            "com.android.networkstack.",
            "com.google.android.networkstack.",
            "com.android.wifi.",
            "com.google.android.wifi.",
            "com.android.tethering.",
            "com.android.inputmethod.",
            "com.google.android.inputmethod.",
            "com.mediatek.ims",
            "com.mediatek.telephony",
            "org.codeaurora.ims"
        )

        private val PROTECTED_TOKENS = setOf(
            "wifi",
            "hotspot",
            "softap",
            "tether",
            "tethering",
            "networkstack",
            "dialer",
            "telecom",
            "telephony",
            "incallui",
            "mms",
            "sms",
            "messaging",
            "messages",
            "phone",
            "ims",
            "ril",
            "stk",
            "carrierconfig",
            "cellbroadcast",
            "bluetooth",
            "systemui",
            "settings",
            "launcher",
            "inputmethod",
            "magisk",
            "kernelsu",
            "apatch",
            "supersu"
        )
    }
}
