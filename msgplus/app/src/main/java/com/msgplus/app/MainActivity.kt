package com.msgplus.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.msgplus.app.notify.NotificationActionReceiver
import com.msgplus.app.notify.NotificationEngine
import com.msgplus.app.ui.InboxScreen
import com.msgplus.app.ui.LockedChatsScreen
import com.msgplus.app.ui.MsgPlusTheme
import com.msgplus.app.ui.OnboardingScreen
import com.msgplus.app.ui.SettingsScreen
import com.msgplus.app.ui.ThreadScreen
import com.msgplus.app.util.BiometricAuthHelper
import com.msgplus.app.util.DefaultSmsHelper
import com.msgplus.app.util.ThreadKeyHelper

private sealed class AppRoute {
    data object Onboarding : AppRoute()
    data object Inbox : AppRoute()
    data object Settings : AppRoute()
    data object LockedFolder : AppRoute()
    data class Thread(val address: String, val isNewCompose: Boolean = false, val fromLocked: Boolean = false) : AppRoute()
}

class MainActivity : FragmentActivity() {

    private lateinit var app: MsgPlusApp
    private var currentRoute by mutableStateOf<AppRoute>(AppRoute.Inbox)
    private var hasSmsPerm by mutableStateOf(false)
    private var hasContactsPerm by mutableStateOf(false)
    private var hasPhonePerm by mutableStateOf(false)
    private var hasNotifPerm by mutableStateOf(false)
    private var lockedFolderUnlocked by mutableStateOf(false)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshPermissionFlags()
        app.repository.refreshEnvironmentState()
    }

    private val defaultSmsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        app.repository.refreshEnvironmentState()
        val nowDefault = DefaultSmsHelper.isDefaultSmsApp(this)
        Toast.makeText(
            this,
            if (nowDefault) "Msg+ is now your default SMS app" else "Default SMS not changed",
            Toast.LENGTH_SHORT
        ).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = application as MsgPlusApp
        enableEdgeToEdge()
        refreshPermissionFlags()

        val onboardingDone = app.preferences.state.value.onboardingDone
        currentRoute = if (!onboardingDone && !hasSmsPerm) AppRoute.Onboarding else AppRoute.Inbox

        // Auto-relock private chats when app moves to background
        lifecycle.addObserver(LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshPermissionFlags()
                app.repository.refreshEnvironmentState()
            } else if (event == Lifecycle.Event.ON_STOP) {
                if (lockedFolderUnlocked) {
                    lockedFolderUnlocked = false
                    val route = currentRoute
                    if (route is AppRoute.LockedFolder || (route is AppRoute.Thread && route.fromLocked)) {
                        currentRoute = AppRoute.Inbox
                    }
                }
            }
        })

        handleLaunchIntent(intent)

        setContent {
            val settings by app.preferences.state.collectAsState()
            val allMessages by app.repository.messages.collectAsState()
            val contacts by app.repository.contacts.collectAsState()
            val simSlots by app.repository.simSlots.collectAsState()
            val latestOtp by app.repository.latestOtp.collectAsState()
            val isDefaultSms by app.repository.isDefaultSms.collectAsState()

            val inboxThreads = remember(allMessages, settings.pinnedKeys, settings.lockedKeys, settings.blockedKeys, settings.manualUnreadKeys, contacts) {
                app.repository.buildThreads(lockedOnly = false)
            }
            val lockedThreads = remember(allMessages, settings.pinnedKeys, settings.lockedKeys, settings.blockedKeys, settings.manualUnreadKeys, contacts) {
                app.repository.buildThreads(lockedOnly = true)
            }

            // Track open thread for notification clearing
            LaunchedEffect(currentRoute) {
                val route = currentRoute
                if (route is AppRoute.Thread && !route.isNewCompose) {
                    val key = ThreadKeyHelper.threadMatchKey(route.address)
                    app.repository.setActiveThreadKey(key)
                    app.repository.markThreadReadAsync(key)
                } else {
                    app.repository.setActiveThreadKey(null)
                }
            }

            MsgPlusTheme(
                themeMode = settings.themeMode,
                accentTheme = settings.accentTheme
            ) {
                when (val route = currentRoute) {
                    AppRoute.Onboarding -> {
                        OnboardingScreen(
                            isDefaultSms = isDefaultSms,
                            hasSmsPermission = hasSmsPerm,
                            hasContactsPermission = hasContactsPerm,
                            hasPhonePermission = hasPhonePerm,
                            hasNotificationPermission = hasNotifPerm,
                            onRequestPermissions = { requestAllPermissions() },
                            onRequestDefaultSms = { requestDefaultSmsRole() },
                            onContinue = {
                                app.preferences.setOnboardingDone(true)
                                currentRoute = AppRoute.Inbox
                            }
                        )
                    }

                    AppRoute.Inbox -> {
                        InboxScreen(
                            threads = inboxThreads,
                            lockedCount = lockedThreads.size,
                            latestOtp = latestOtp,
                            isDefaultSms = isDefaultSms,
                            emojiStore = app.emojiStore,
                            onOpenThread = { addr ->
                                currentRoute = AppRoute.Thread(address = addr)
                            },
                            onComposeNew = {
                                currentRoute = AppRoute.Thread(address = "", isNewCompose = true)
                            },
                            onOpenSettings = {
                                currentRoute = AppRoute.Settings
                            },
                            onOpenLockedChats = {
                                openLockedChatsWithAuth()
                            },
                            onRequestDefaultSms = { requestDefaultSmsRole() },
                            onCopyOtp = { code ->
                                NotificationActionReceiver.copySensitiveText(this, "OTP Code", code)
                                Toast.makeText(this, "Copied $code", Toast.LENGTH_SHORT).show()
                            },
                            onDismissOtp = { app.repository.dismissLatestOtp() },
                            onToggleRead = { thread ->
                                if (thread.unreadCount > 0) {
                                    app.repository.markThreadReadAsync(thread.threadKey)
                                } else {
                                    app.repository.markThreadUnreadAsync(thread.threadKey)
                                }
                            },
                            onTogglePin = { thread ->
                                val pinned = app.preferences.togglePin(thread.threadKey)
                                Toast.makeText(this, if (pinned) "Chat pinned" else "Chat unpinned", Toast.LENGTH_SHORT).show()
                            },
                            onToggleLock = { thread ->
                                val locked = app.preferences.toggleLock(thread.threadKey)
                                Toast.makeText(
                                    this,
                                    if (locked) "Chat locked. Pull down to reveal." else "Chat unlocked",
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                            onToggleBlock = { thread ->
                                if (thread.isBlocked) {
                                    app.preferences.unblock(thread.threadKey)
                                    Toast.makeText(this, "Sender unblocked", Toast.LENGTH_SHORT).show()
                                } else {
                                    app.preferences.block(thread.threadKey, thread.displayName)
                                    Toast.makeText(this, "Sender blocked", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onCallAddress = { addr -> openSystemDialer(addr) },
                            onDeleteThread = { thread ->
                                app.repository.deleteThreadAsync(thread.threadKey) { ok ->
                                    runOnUiThread {
                                        if (!ok && !isDefaultSms) {
                                            Toast.makeText(this, "Set Msg+ as default SMS app to delete threads", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            },
                            matchesSearch = { thread, q ->
                                if (thread.displayName.contains(q, ignoreCase = true) ||
                                    thread.address.contains(q, ignoreCase = true)
                                ) {
                                    true
                                } else {
                                    allMessages.any {
                                        ThreadKeyHelper.threadMatchKey(it.address) == thread.threadKey &&
                                            it.body.contains(q, ignoreCase = true)
                                    }
                                }
                            }
                        )
                    }

                    AppRoute.LockedFolder -> {
                        BackHandler {
                            lockedFolderUnlocked = false
                            currentRoute = AppRoute.Inbox
                        }
                        LockedChatsScreen(
                            threads = lockedThreads,
                            emojiStore = app.emojiStore,
                            onBack = {
                                lockedFolderUnlocked = false
                                currentRoute = AppRoute.Inbox
                            },
                            onOpenThread = { addr ->
                                currentRoute = AppRoute.Thread(address = addr, fromLocked = true)
                            },
                            onUnlockThread = { thread ->
                                app.preferences.toggleLock(thread.threadKey)
                                Toast.makeText(this, "Chat unlocked", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }

                    is AppRoute.Thread -> {
                        val key = ThreadKeyHelper.threadMatchKey(route.address)
                        val threadMsgs = remember(allMessages, key) {
                            if (route.isNewCompose && key.isEmpty()) emptyList()
                            else app.repository.messagesForThread(key)
                        }
                        val displayName = app.repository.contactNameFor(route.address) ?: route.address
                        BackHandler {
                            currentRoute = if (route.fromLocked) AppRoute.LockedFolder else AppRoute.Inbox
                        }
                        ThreadScreen(
                            initialAddress = route.address,
                            isNewCompose = route.isNewCompose,
                            displayName = displayName,
                            messages = threadMsgs,
                            contacts = contacts,
                            simSlots = simSlots,
                            emojiStore = app.emojiStore,
                            recentEmojis = settings.recentEmojis,
                            initialDraft = remember(key) { app.preferences.getDraft(key) },
                            isPinned = settings.pinnedKeys.contains(key),
                            isLocked = settings.lockedKeys.contains(key),
                            isBlocked = settings.blockedKeys.contains(key),
                            onSaveDraft = { k, text -> app.preferences.saveDraft(k, text) },
                            onRecordRecentEmoji = { app.preferences.recordRecentEmoji(it) },
                            onBack = {
                                currentRoute = if (route.fromLocked) AppRoute.LockedFolder else AppRoute.Inbox
                            },
                            onSendMessage = { recipient, body, sim ->
                                app.repository.sendSmsAsync(recipient, body, sim.subscriptionId, sim.slotIndex) { ok ->
                                    if (!ok) {
                                        runOnUiThread {
                                            Toast.makeText(this, "Could not send message", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            },
                            onRetryMessage = { msg ->
                                app.repository.retrySmsAsync(msg.id, msg.address, msg.body, msg.subscriptionId)
                            },
                            onDeleteMessage = { msg ->
                                app.repository.deleteMessageAsync(msg.id) { ok ->
                                    if (!ok && !isDefaultSms) {
                                        runOnUiThread {
                                            Toast.makeText(this, "Set Msg+ as default SMS app to delete", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            },
                            onCopyText = { label, text ->
                                NotificationActionReceiver.copySensitiveText(this, label, text)
                                Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
                            },
                            onCallAddress = { addr -> openSystemDialer(addr) },
                            onTogglePin = {
                                if (key.isNotEmpty()) {
                                    val pinned = app.preferences.togglePin(key)
                                    Toast.makeText(this, if (pinned) "Pinned" else "Unpinned", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onToggleLock = {
                                if (key.isNotEmpty()) {
                                    val locked = app.preferences.toggleLock(key)
                                    Toast.makeText(this, if (locked) "Chat locked" else "Chat unlocked", Toast.LENGTH_SHORT).show()
                                    if (locked && !route.fromLocked) currentRoute = AppRoute.Inbox
                                }
                            },
                            onToggleBlock = {
                                if (key.isNotEmpty()) {
                                    if (settings.blockedKeys.contains(key)) {
                                        app.preferences.unblock(key)
                                        Toast.makeText(this, "Unblocked", Toast.LENGTH_SHORT).show()
                                    } else {
                                        app.preferences.block(key, displayName)
                                        Toast.makeText(this, "Blocked", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            onDeleteThread = {
                                if (key.isNotEmpty()) {
                                    app.repository.deleteThreadAsync(key) { ok ->
                                        runOnUiThread {
                                            if (ok) currentRoute = AppRoute.Inbox
                                            else Toast.makeText(this, "Set Msg+ as default SMS app to delete", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            },
                            onForwardTo = { recipient, body ->
                                app.repository.sendSmsAsync(recipient, body)
                                Toast.makeText(this, "Forwarded to $recipient", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }

                    AppRoute.Settings -> {
                        BackHandler { currentRoute = AppRoute.Inbox }
                        SettingsScreen(
                            settings = settings,
                            isDefaultSms = isDefaultSms,
                            hasNotificationPermission = hasNotifPerm,
                            onBack = { currentRoute = AppRoute.Inbox },
                            onRequestDefaultSms = { requestDefaultSmsRole() },
                            onRequestNotifications = { requestAllPermissions() },
                            onSetThemeMode = { app.preferences.setThemeMode(it) },
                            onSetAccentTheme = { app.preferences.setAccentTheme(it) },
                            onSetSmsTone = { app.preferences.setSmsTonePreset(it) },
                            onSetAutoCopyOtp = { app.preferences.setAutoCopyOtp(it) },
                            onSetShowNotifications = { app.preferences.setShowNotifications(it) },
                            onUnblock = { app.preferences.unblock(it) }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleLaunchIntent(intent)
    }

    private fun handleLaunchIntent(intent: Intent?) {
        intent ?: return
        if (intent.getBooleanExtra(NotificationEngine.EXTRA_LOCKED, false)) {
            NotificationEngine.clearLockedNotification(this)
            openLockedChatsWithAuth()
            return
        }
        val extraAddr = intent.getStringExtra(NotificationEngine.EXTRA_ADDRESS)
        if (!extraAddr.isNullOrBlank()) {
            currentRoute = AppRoute.Thread(address = extraAddr)
            return
        }
        when (intent.action) {
            Intent.ACTION_SENDTO, Intent.ACTION_SEND, Intent.ACTION_VIEW -> {
                val uriRecipient = ThreadKeyHelper.extractUriRecipient(intent.dataString)
                if (uriRecipient.isNotBlank()) {
                    currentRoute = AppRoute.Thread(address = uriRecipient)
                }
            }
        }
    }

    private fun openLockedChatsWithAuth() {
        BiometricAuthHelper.authenticate(this) { success, error ->
            if (success) {
                lockedFolderUnlocked = true
                currentRoute = AppRoute.LockedFolder
            } else if (!error.isNullOrBlank()) {
                Toast.makeText(this, error, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun refreshPermissionFlags() {
        hasSmsPerm = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) ==
            PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED
        hasContactsPerm = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
        hasPhonePerm = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED
        hasNotifPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun requestAllPermissions() {
        val perms = buildList {
            add(Manifest.permission.READ_SMS)
            add(Manifest.permission.SEND_SMS)
            add(Manifest.permission.RECEIVE_SMS)
            add(Manifest.permission.READ_CONTACTS)
            add(Manifest.permission.READ_PHONE_STATE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
        permissionLauncher.launch(perms)
    }

    private fun requestDefaultSmsRole() {
        val intent = DefaultSmsHelper.createRequestDefaultIntent(this)
        if (intent != null) {
            try {
                defaultSmsLauncher.launch(intent)
            } catch (_: Throwable) {
                Toast.makeText(this, "Unable to open Default SMS chooser", Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(this, "Msg+ is already your default SMS app", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openSystemDialer(address: String) {
        val clean = ThreadKeyHelper.sanitizePhoneDial(address)
        if (clean.isEmpty()) return
        try {
            startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$clean")))
        } catch (_: Throwable) {
            Toast.makeText(this, "No dialer app available", Toast.LENGTH_SHORT).show()
        }
    }
}
