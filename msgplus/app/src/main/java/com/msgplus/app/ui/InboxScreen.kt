package com.msgplus.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MarkEmailRead
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.msgplus.app.emoji.WhatsAppEmojiStore
import com.msgplus.app.model.DetectedOtp
import com.msgplus.app.model.SmsThread
import com.msgplus.app.util.SmsReplyFormatter
import com.msgplus.app.util.ThreadKeyHelper

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(
    threads: List<SmsThread>,
    lockedCount: Int,
    latestOtp: DetectedOtp?,
    isDefaultSms: Boolean,
    emojiStore: WhatsAppEmojiStore,
    onOpenThread: (String) -> Unit,
    onComposeNew: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLockedChats: () -> Unit,
    onRequestDefaultSms: () -> Unit,
    onCopyOtp: (String) -> Unit,
    onDismissOtp: () -> Unit,
    onToggleRead: (SmsThread) -> Unit,
    onTogglePin: (SmsThread) -> Unit,
    onToggleLock: (SmsThread) -> Unit,
    onToggleBlock: (SmsThread) -> Unit,
    onCallAddress: (String) -> Unit,
    onDeleteThread: (SmsThread) -> Unit,
    matchesSearch: (SmsThread, String) -> Boolean
) {
    val palette = LocalMsgPalette.current
    val haptics = LocalHapticFeedback.current
    val listState = rememberLazyListState()

    var searchQuery by remember { mutableStateOf("") }
    var otpOnly by remember { mutableStateOf(false) }
    var showLockedRow by remember { mutableStateOf(false) }
    var pullAccumulated by remember { mutableFloatStateOf(0f) }
    var contextThread by remember { mutableStateOf<SmsThread?>(null) }
    var deleteConfirmThread by remember { mutableStateOf<SmsThread?>(null) }
    var copiedOtpId by remember { mutableStateOf<String?>(null) }

    val filtered = remember(threads, searchQuery, otpOnly) {
        val base = if (otpOnly) threads.filter { it.hasOtp } else threads
        val q = searchQuery.trim()
        if (q.isEmpty()) base else base.filter { matchesSearch(it, q) }
    }

    LaunchedEffect(lockedCount) {
        if (lockedCount == 0) showLockedRow = false
    }

    // Pull-down-from-very-top gesture reveals hidden Locked Chats row
    val nestedScroll = remember(lockedCount) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val atTop = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
                if (lockedCount > 0 && atTop && available.y > 0f && source == NestedScrollSource.UserInput) {
                    pullAccumulated += available.y
                    if (pullAccumulated > 150f && !showLockedRow) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        showLockedRow = true
                    }
                } else if (available.y < -12f) {
                    pullAccumulated = 0f
                    if (showLockedRow) showLockedRow = false
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                pullAccumulated = 0f
                return Velocity.Zero
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.surface)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Header (Google Messages style)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Msg+",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = palette.accent,
                    letterSpacing = (-0.5).sp
                )
                Spacer(modifier = Modifier.weight(1f))

                // All / OTPs filter chip
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(palette.surfaceAlt)
                        .padding(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterTabChip("All", !otpOnly) { otpOnly = false }
                    FilterTabChip("OTPs", otpOnly) { otpOnly = true }
                }

                IconButton(onClick = onOpenSettings) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = "Settings",
                        tint = palette.textPrimary
                    )
                }
            }

            // Default SMS banner if not yet default
            if (!isDefaultSms) {
                Surface(
                    color = palette.accentSoft,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Set Msg+ as default SMS app for full features",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.accentDeep,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onRequestDefaultSms) {
                            Text("Set default", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = palette.accent)
                        }
                    }
                }
            }

            // Dismissible smart OTP detection banner
            if (latestOtp != null) {
                Surface(
                    color = palette.surfaceAlt,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.Shield, contentDescription = null, tint = palette.accentDeep, modifier = Modifier.size(22.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${latestOtp.brand} OTP ",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.textPrimary
                                )
                                Text(
                                    latestOtp.code,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    color = palette.accentDeep
                                )
                            }
                            Text(
                                if (copiedOtpId == latestOtp.id || latestOtp.copiedAutomatically) {
                                    "Copied to clipboard — ready to paste"
                                } else {
                                    "Tap Copy to use this code"
                                },
                                fontSize = 11.sp,
                                color = palette.textSecondary
                            )
                        }
                        Button(
                            onClick = {
                                onCopyOtp(latestOtp.code)
                                copiedOtpId = latestOtp.id
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text(
                                if (copiedOtpId == latestOtp.id) "Copied" else "Copy",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                        IconButton(onClick = onDismissOtp, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Filled.Close, contentDescription = "Dismiss", tint = palette.textSecondary, modifier = Modifier.size(16.dp))
                        }
                    }
                }
                HorizontalDivider(color = palette.divider)
            }

            // Thread list
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .nestedScroll(nestedScroll),
                contentPadding = PaddingValues(bottom = 84.dp)
            ) {
                item(key = "locked_row") {
                    AnimatedVisibility(
                        visible = showLockedRow && lockedCount > 0,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showLockedRow = false
                                        onOpenLockedChats()
                                    }
                                    .padding(horizontal = 18.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .background(palette.accentSoft),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Filled.Lock,
                                        contentDescription = "Locked chats",
                                        tint = palette.accentDeep,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(14.dp))
                                Text(
                                    "Locked chats",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.textPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    "$lockedCount",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.textSecondary
                                )
                            }
                            HorizontalDivider(color = palette.divider, modifier = Modifier.padding(start = 76.dp, end = 16.dp))
                        }
                    }
                }

                if (filtered.isEmpty()) {
                    item(key = "empty") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 32.dp, vertical = 64.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = when {
                                    otpOnly -> "No Verification Codes"
                                    searchQuery.isNotBlank() -> "No Matching Messages"
                                    else -> "No Messages Yet"
                                },
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = when {
                                    otpOnly -> "Incoming banking, wallet, and login OTPs appear here."
                                    searchQuery.isNotBlank() -> "Try another contact name, phone number, or keyword."
                                    lockedCount > 0 -> "Pull down firmly from the top to reveal Locked chats."
                                    else -> "Tap the compose button below to start a conversation."
                                },
                                fontSize = 13.sp,
                                color = palette.textSecondary
                            )
                        }
                    }
                } else {
                    items(filtered, key = { it.threadKey }) { thread ->
                        ThreadRowItem(
                            thread = thread,
                            emojiStore = emojiStore,
                            onClick = { onOpenThread(thread.address) },
                            onLongClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                contextThread = thread
                            }
                        )
                    }
                }
            }

            // Persistent Bottom Search Bar
            Surface(
                color = palette.surface,
                shadowElevation = 4.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(palette.surfaceAlt)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.Search, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(modifier = Modifier.weight(1f)) {
                        if (searchQuery.isEmpty()) {
                            Text("Search number, contact, or message", fontSize = 14.sp, color = palette.textSecondary)
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(color = palette.textPrimary, fontSize = 14.sp),
                            cursorBrush = SolidColor(palette.accent),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "Clear",
                            tint = palette.textSecondary,
                            modifier = Modifier
                                .size(18.dp)
                                .clickable { searchQuery = "" }
                        )
                    }
                }
            }
        }

        // Compose FAB above bottom search bar
        FloatingActionButton(
            onClick = onComposeNew,
            containerColor = palette.accent,
            contentColor = Color.White,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 72.dp)
        ) {
            Icon(Icons.Filled.Edit, contentDescription = "New message")
        }

        // Long-press context sheet
        contextThread?.let { thread ->
            val canCall = ThreadKeyHelper.isDialableAddress(thread.address)
            ModalBottomSheet(
                onDismissRequest = { contextThread = null },
                containerColor = palette.card
            ) {
                Column(modifier = Modifier.padding(bottom = 24.dp)) {
                    Text(
                        text = thread.displayName,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = palette.textPrimary,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                    )
                    HorizontalDivider(color = palette.divider)
                    ListItem(
                        headlineContent = { Text(if (thread.unreadCount > 0) "Mark as Read" else "Mark as Unread") },
                        leadingContent = {
                            Icon(
                                if (thread.unreadCount > 0) Icons.Outlined.MarkEmailRead else Icons.Outlined.MarkEmailUnread,
                                contentDescription = null
                            )
                        },
                        modifier = Modifier.clickable {
                            onToggleRead(thread)
                            contextThread = null
                        }
                    )
                    ListItem(
                        headlineContent = { Text(if (thread.isPinned) "Unpin Chat" else "Pin Chat") },
                        leadingContent = { Icon(Icons.Outlined.PushPin, contentDescription = null) },
                        modifier = Modifier.clickable {
                            onTogglePin(thread)
                            contextThread = null
                        }
                    )
                    if (canCall) {
                        ListItem(
                            headlineContent = { Text("Call") },
                            leadingContent = { Icon(Icons.Outlined.Call, contentDescription = null) },
                            modifier = Modifier.clickable {
                                onCallAddress(thread.address)
                                contextThread = null
                            }
                        )
                    }
                    ListItem(
                        headlineContent = { Text(if (thread.isLocked) "Unlock Chat" else "Lock Chat") },
                        leadingContent = {
                            Icon(if (thread.isLocked) Icons.Outlined.LockOpen else Icons.Outlined.Lock, contentDescription = null)
                        },
                        modifier = Modifier.clickable {
                            onToggleLock(thread)
                            contextThread = null
                        }
                    )
                    ListItem(
                        headlineContent = { Text(if (thread.isBlocked) "Unblock Sender" else "Block Sender") },
                        leadingContent = { Icon(Icons.Outlined.Block, contentDescription = null) },
                        modifier = Modifier.clickable {
                            onToggleBlock(thread)
                            contextThread = null
                        }
                    )
                    ListItem(
                        headlineContent = { Text("Delete Thread", color = Color(0xFFD93025)) },
                        leadingContent = { Icon(Icons.Outlined.Delete, contentDescription = null, tint = Color(0xFFD93025)) },
                        modifier = Modifier.clickable {
                            deleteConfirmThread = thread
                            contextThread = null
                        }
                    )
                }
            }
        }

        deleteConfirmThread?.let { thread ->
            AlertDialog(
                onDismissRequest = { deleteConfirmThread = null },
                title = { Text("Delete conversation?") },
                text = { Text("Delete all messages with ${thread.displayName}? This cannot be undone.") },
                confirmButton = {
                    TextButton(onClick = {
                        onDeleteThread(thread)
                        deleteConfirmThread = null
                    }) {
                        Text("Delete", color = Color(0xFFD93025), fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { deleteConfirmThread = null }) {
                        Text("Cancel")
                    }
                }
            )
        }
    }
}

@Composable
fun LockedChatsScreen(
    threads: List<SmsThread>,
    emojiStore: WhatsAppEmojiStore,
    onBack: () -> Unit,
    onOpenThread: (String) -> Unit,
    onUnlockThread: (SmsThread) -> Unit
) {
    val palette = LocalMsgPalette.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.surface)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = palette.textPrimary)
            }
            Icon(Icons.Filled.Lock, contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Locked Chats", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
        }
        HorizontalDivider(color = palette.divider)

        if (threads.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No locked chats.", color = palette.textSecondary, fontSize = 14.sp)
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(threads, key = { it.threadKey }) { thread ->
                    ThreadRowItem(
                        thread = thread,
                        emojiStore = emojiStore,
                        onClick = { onOpenThread(thread.address) },
                        onLongClick = { onUnlockThread(thread) }
                    )
                }
            }
        }
    }
}

@Composable
private fun FilterTabChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalMsgPalette.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(15.dp))
            .background(if (selected) palette.accent else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) Color.White else palette.textSecondary
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ThreadRowItem(
    thread: SmsThread,
    emojiStore: WhatsAppEmojiStore,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val palette = LocalMsgPalette.current
    val isUnread = thread.unreadCount > 0
    val preview = remember(thread.latest.body) { SmsReplyFormatter.plainPreviewText(thread.latest.body) }
    val timeLabel = remember(thread.latest.timestampMs) {
        ThreadKeyHelper.formatThreadTimestamp(thread.latest.timestampMs)
    }
    val initials = remember(thread.displayName) { ThreadKeyHelper.initialsFor(thread.displayName) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isUnread) palette.accentSoft.copy(alpha = 0.45f) else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(palette.accent.copy(alpha = if (isUnread) 0.28f else 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = initials,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.accentDeep
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = thread.displayName,
                        fontSize = 16.sp,
                        fontWeight = if (isUnread) FontWeight.Bold else FontWeight.SemiBold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (thread.isPinned) {
                        Spacer(modifier = Modifier.width(5.dp))
                        Icon(
                            Icons.Filled.PushPin,
                            contentDescription = "Pinned",
                            tint = palette.accent,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    if (thread.isBlocked) {
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            "BLOCKED",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFD93025)
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = timeLabel,
                        fontSize = 12.sp,
                        fontWeight = if (isUnread) FontWeight.Bold else FontWeight.Normal,
                        color = if (isUnread) palette.accentDeep else palette.textSecondary
                    )
                }

                Spacer(modifier = Modifier.height(3.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    WhatsAppEmojiText(
                        text = preview.replace('\n', ' '),
                        emojiStore = emojiStore,
                        style = TextStyle(
                            fontSize = 14.sp,
                            fontWeight = if (isUnread) FontWeight.Medium else FontWeight.Normal
                        ),
                        color = if (isUnread) palette.textPrimary else palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "SIM ${thread.latest.simSlot + 1}",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.textSecondary
                    )
                    if (isUnread) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(palette.accent)
                        )
                    }
                }
            }
        }
        HorizontalDivider(
            color = palette.divider,
            modifier = Modifier.padding(start = 76.dp, end = 16.dp)
        )
    }
}
