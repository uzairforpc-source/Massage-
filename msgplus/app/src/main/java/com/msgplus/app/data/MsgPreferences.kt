package com.msgplus.app.data

import android.content.Context
import android.content.SharedPreferences
import com.msgplus.app.model.AppAccentTheme
import com.msgplus.app.model.AppThemeMode
import com.msgplus.app.model.SmsTonePreset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class MsgSettingsState(
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val accentTheme: AppAccentTheme = AppAccentTheme.OCEAN_BLUE,
    val smsTonePreset: SmsTonePreset = SmsTonePreset.GLASS,
    val autoCopyOtp: Boolean = true,
    val showNotifications: Boolean = true,
    val pinnedKeys: Set<String> = emptySet(),
    val lockedKeys: Set<String> = emptySet(),
    val blockedKeys: Set<String> = emptySet(),
    val blockedDisplayMap: Map<String, String> = emptyMap(),
    val manualUnreadKeys: Set<String> = emptySet(),
    val recentEmojis: List<String> = DEFAULT_RECENTS,
    val onboardingDone: Boolean = false
) {
    companion object {
        val DEFAULT_RECENTS = listOf(
            "😂", "❤️", "👍", "😭", "🙏", "🔥", "😊", "🥰",
            "😍", "🤣", "✨", "👌", "🤝", "🎉", "💯", "🙌"
        )
    }
}

class MsgPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(readState())
    val state: StateFlow<MsgSettingsState> = _state.asStateFlow()

    private fun readState(): MsgSettingsState {
        val recentsRaw = prefs.getString(KEY_RECENT_EMOJIS, null)
        val recents = if (recentsRaw.isNullOrBlank()) {
            MsgSettingsState.DEFAULT_RECENTS
        } else {
            recentsRaw.split(EMOJI_SEP).filter { it.isNotEmpty() }.ifEmpty {
                MsgSettingsState.DEFAULT_RECENTS
            }
        }
        val blockedDisplay = mutableMapOf<String, String>()
        prefs.getStringSet(KEY_BLOCKED_DISPLAY, emptySet()).orEmpty().forEach { entry ->
            val idx = entry.indexOf('|')
            if (idx > 0 && idx < entry.lastIndex) {
                blockedDisplay[entry.substring(0, idx)] = entry.substring(idx + 1)
            }
        }
        return MsgSettingsState(
            themeMode = AppThemeMode.fromKey(prefs.getString(KEY_THEME_MODE, AppThemeMode.SYSTEM.key)),
            accentTheme = AppAccentTheme.fromKey(prefs.getString(KEY_ACCENT_THEME, AppAccentTheme.OCEAN_BLUE.key)),
            smsTonePreset = SmsTonePreset.fromKey(prefs.getString(KEY_SMS_TONE, SmsTonePreset.GLASS.key)),
            autoCopyOtp = prefs.getBoolean(KEY_AUTO_COPY_OTP, true),
            showNotifications = prefs.getBoolean(KEY_SHOW_NOTIFICATIONS, true),
            pinnedKeys = prefs.getStringSet(KEY_PINNED, emptySet()).orEmpty().toSet(),
            lockedKeys = prefs.getStringSet(KEY_LOCKED, emptySet()).orEmpty().toSet(),
            blockedKeys = prefs.getStringSet(KEY_BLOCKED, emptySet()).orEmpty().toSet(),
            blockedDisplayMap = blockedDisplay,
            manualUnreadKeys = prefs.getStringSet(KEY_MANUAL_UNREAD, emptySet()).orEmpty().toSet(),
            recentEmojis = recents,
            onboardingDone = prefs.getBoolean(KEY_ONBOARDING_DONE, false)
        )
    }

    fun setThemeMode(mode: AppThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.key).apply()
        _state.value = _state.value.copy(themeMode = mode)
    }

    fun setAccentTheme(theme: AppAccentTheme) {
        prefs.edit().putString(KEY_ACCENT_THEME, theme.key).apply()
        _state.value = _state.value.copy(accentTheme = theme)
    }

    fun setSmsTonePreset(preset: SmsTonePreset) {
        prefs.edit().putString(KEY_SMS_TONE, preset.key).apply()
        _state.value = _state.value.copy(smsTonePreset = preset)
    }

    fun setAutoCopyOtp(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_COPY_OTP, enabled).apply()
        _state.value = _state.value.copy(autoCopyOtp = enabled)
    }

    fun setShowNotifications(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_NOTIFICATIONS, enabled).apply()
        _state.value = _state.value.copy(showNotifications = enabled)
    }

    fun setOnboardingDone(done: Boolean) {
        prefs.edit().putBoolean(KEY_ONBOARDING_DONE, done).apply()
        _state.value = _state.value.copy(onboardingDone = done)
    }

    fun togglePin(threadKey: String): Boolean {
        if (threadKey.isEmpty()) return false
        val next = _state.value.pinnedKeys.toMutableSet()
        val pinned = if (next.contains(threadKey)) {
            next.remove(threadKey)
            false
        } else {
            next.add(threadKey)
            true
        }
        prefs.edit().putStringSet(KEY_PINNED, next).apply()
        _state.value = _state.value.copy(pinnedKeys = next)
        return pinned
    }

    fun toggleLock(threadKey: String): Boolean {
        if (threadKey.isEmpty()) return false
        val next = _state.value.lockedKeys.toMutableSet()
        val locked = if (next.contains(threadKey)) {
            next.remove(threadKey)
            false
        } else {
            next.add(threadKey)
            true
        }
        prefs.edit().putStringSet(KEY_LOCKED, next).apply()
        _state.value = _state.value.copy(lockedKeys = next)
        return locked
    }

    fun block(threadKey: String, displayAddress: String) {
        if (threadKey.isEmpty()) return
        val nextKeys = _state.value.blockedKeys.toMutableSet().apply { add(threadKey) }
        val nextMap = _state.value.blockedDisplayMap.toMutableMap().apply { put(threadKey, displayAddress) }
        val encoded = nextMap.map { "${it.key}|${it.value}" }.toSet()
        prefs.edit()
            .putStringSet(KEY_BLOCKED, nextKeys)
            .putStringSet(KEY_BLOCKED_DISPLAY, encoded)
            .apply()
        _state.value = _state.value.copy(blockedKeys = nextKeys, blockedDisplayMap = nextMap)
    }

    fun unblock(threadKey: String) {
        val nextKeys = _state.value.blockedKeys.toMutableSet().apply { remove(threadKey) }
        val nextMap = _state.value.blockedDisplayMap.toMutableMap().apply { remove(threadKey) }
        val encoded = nextMap.map { "${it.key}|${it.value}" }.toSet()
        prefs.edit()
            .putStringSet(KEY_BLOCKED, nextKeys)
            .putStringSet(KEY_BLOCKED_DISPLAY, encoded)
            .apply()
        _state.value = _state.value.copy(blockedKeys = nextKeys, blockedDisplayMap = nextMap)
    }

    fun setManualUnread(threadKey: String, unread: Boolean) {
        if (threadKey.isEmpty()) return
        val next = _state.value.manualUnreadKeys.toMutableSet()
        if (unread) next.add(threadKey) else next.remove(threadKey)
        prefs.edit().putStringSet(KEY_MANUAL_UNREAD, next).apply()
        _state.value = _state.value.copy(manualUnreadKeys = next)
    }

    fun recordRecentEmoji(emoji: String) {
        if (emoji.isEmpty()) return
        val next = buildList {
            add(emoji)
            _state.value.recentEmojis.forEach { if (it != emoji) add(it) }
        }.take(40)
        prefs.edit().putString(KEY_RECENT_EMOJIS, next.joinToString(EMOJI_SEP)).apply()
        _state.value = _state.value.copy(recentEmojis = next)
    }

    fun saveDraft(threadKey: String, text: String) {
        if (threadKey.isEmpty()) return
        if (text.isBlank()) {
            prefs.edit().remove(KEY_DRAFT_PREFIX + threadKey).apply()
        } else {
            prefs.edit().putString(KEY_DRAFT_PREFIX + threadKey, text).apply()
        }
    }

    fun getDraft(threadKey: String): String {
        if (threadKey.isEmpty()) return ""
        return prefs.getString(KEY_DRAFT_PREFIX + threadKey, "").orEmpty()
    }

    fun isThreadLocked(threadKey: String): Boolean = _state.value.lockedKeys.contains(threadKey)
    fun isThreadBlocked(threadKey: String): Boolean = _state.value.blockedKeys.contains(threadKey)
    fun isThreadPinned(threadKey: String): Boolean = _state.value.pinnedKeys.contains(threadKey)

    companion object {
        private const val PREFS_NAME = "msgplus_prefs"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_ACCENT_THEME = "accent_theme"
        private const val KEY_SMS_TONE = "sms_tone"
        private const val KEY_AUTO_COPY_OTP = "auto_copy_otp"
        private const val KEY_SHOW_NOTIFICATIONS = "show_notifications"
        private const val KEY_PINNED = "pinned_keys"
        private const val KEY_LOCKED = "locked_keys"
        private const val KEY_BLOCKED = "blocked_keys"
        private const val KEY_BLOCKED_DISPLAY = "blocked_display"
        private const val KEY_MANUAL_UNREAD = "manual_unread"
        private const val KEY_RECENT_EMOJIS = "recent_emojis"
        private const val KEY_ONBOARDING_DONE = "onboarding_done"
        private const val KEY_DRAFT_PREFIX = "draft_"
        private const val EMOJI_SEP = "\u001F"
    }
}
